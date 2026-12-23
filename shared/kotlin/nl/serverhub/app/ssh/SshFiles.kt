package nl.serverhub.app.ssh

import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.SftpException
import com.jcraft.jsch.SftpProgressMonitor
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import nl.serverhub.app.serverapi.*
import nl.serverhub.app.ssh.SshParsers.shq
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

/** Bestanden via SFTP, binnen toegestane mappen (thuismap, aangekoppelde schijven en zelf toegevoegde mappen). */
class SshFiles(private val sh: SshShell) {
    private val exec get() = sh.exec
    private var rootsCache: Pair<Long, List<FileRoot>>? = null

    /** Home + alle aangekoppelde schijven (automatisch) + door jou toegevoegde mappen. Gecachet (60 s). */
    suspend fun roots(): List<FileRoot> {
        rootsCache?.takeIf { System.currentTimeMillis() - it.first < 60_000 }?.let { return it.second }
        val h = exec.sftp { it.home }
        val skip = listOf("/var/lib/docker", "/var/lib/containers", "/snap", "/run", "/sys", "/proc", "/boot/efi")
        val mounts = SshParsers.dfAll(exec.run("df -P -B1 -T 2>/dev/null").out).filter { f -> skip.none { f.mount.startsWith(it) } && !f.mount.startsWith("/etc/") }
            .map { f -> if (f.type == "zfs") FileRoot(f.mount, f.mount, "zfs · ${human(f.used)} used") else FileRoot(f.mount, f.mount, "${f.type} · ${human(f.used)} of ${human(f.total)} (${f.percent.toInt()}%)", f.percent) }
        val extra = sh.profile.fileRoots.split(',', '\n').map { it.trim() }.filter { it.startsWith("/") && it != "/" }.distinct().map { FileRoot(it, it, "extra folder") }
        val list = (listOf(FileRoot("Home", h, "home folder")) + mounts + extra).distinctBy { it.name }
        return list.also { rootsCache = System.currentTimeMillis() to it }
    }
    private suspend fun rootPath(name: String): String = roots().firstOrNull { it.name == name }?.path ?: throw ApiException(403, "Folder '$name' is not allowed")
    private suspend fun resolve(root: String, rel: String): String = SshParsers.safeJoin(rootPath(root), rel) ?: throw ApiException(403, "Path outside the allowed folder")

    private fun explain(e: SftpException, what: String) = ApiException(e.id, when (e.id) {
        ChannelSftp.SSH_FX_PERMISSION_DENIED -> "$what: this user has no permission for it on the server."
        ChannelSftp.SSH_FX_NO_SUCH_FILE -> "$what: it no longer exists."
        else -> "$what: ${e.message}"
    })

    suspend fun list(root: String, path: String): FileListing {
        val abs = resolve(root, path)
        val entries = exec.sftp { ch ->
            try {
                var links = 0
                ch.ls(abs).filterIsInstance<ChannelSftp.LsEntry>().filter { it.filename != "." && it.filename != ".." }.map {
                    // een link naar een map moet als map te openen zijn
                    val target = if (it.attrs.isLink && links++ < 300) runCatching { ch.stat("${abs.trimEnd('/')}/${it.filename}") }.getOrNull() else null
                    FileEntry(it.filename, if (path.isEmpty()) it.filename else "$path/${it.filename}", target?.isDir ?: it.attrs.isDir, (target ?: it.attrs).size, it.attrs.mTime.toLong().and(0xFFFFFFFFL).toDouble(), it.attrs.isLink, it.attrs.permissionsString)
                }
            } catch (e: SftpException) { throw explain(e, "Cannot open this folder") }
        }
        return FileListing(root, path, entries)
    }

    suspend fun search(root: String, path: String, q: String): List<FileEntry> {
        val base = resolve(root, path); val rootP = rootPath(root).trimEnd('/')
        val pattern = "*" + q.trim().replace(Regex("([\\[\\]\\\\?*])"), "\\\\$1") + "*"
        val r = exec.run("timeout 20 find ${shq(base)} -xdev -maxdepth 8 -iname ${shq(pattern)} -printf '%y\\t%s\\t%T@\\t%p\\n' 2>/dev/null | head -n 300", timeoutMs = 25_000)
        return r.out.lineSequence().mapNotNull { l ->
            val f = l.split('\t', limit = 4); if (f.size < 4) return@mapNotNull null
            FileEntry(f[3].substringAfterLast('/'), f[3].removePrefix(rootP).trimStart('/'), f[0] == "d", f[1].toLongOrNull() ?: 0, f[2].toDoubleOrNull() ?: 0.0)
        }.toList()
    }

    suspend fun mkdir(root: String, path: String) = sh.result("create folder", "$root/$path", exec.run("mkdir -- ${shq(resolve(root, path))}"))
    suspend fun delete(root: String, path: String): ActionResult {
        if (path.isBlank() || resolve(root, path) == rootPath(root).trimEnd('/')) throw ApiException(403, "The root folder itself cannot be deleted")
        return sh.result("deleted", "$root/$path", exec.run("rm -rf -- ${shq(resolve(root, path))}", timeoutMs = 300_000))
    }
    /** Nooit overschrijven, en het ook melden: `mv -n` geeft op oudere systemen "gelukt" terwijl er niets gebeurde. */
    private fun noClobber(cmd: String, src: String, dst: String) = "if [ -e ${shq(dst)} ] || [ -L ${shq(dst)} ]; then echo 'A file or folder with that name already exists.' >&2; exit 1; fi; $cmd -n -- ${shq(src)} ${shq(dst)}"
    suspend fun rename(root: String, path: String, newName: String): ActionResult {
        if (newName.contains('/') || newName.isBlank() || newName == "." || newName == "..") throw ApiException(400, "Invalid name")
        val src = resolve(root, path)
        return sh.result("renamed", "$root/$path", exec.run(noClobber("mv", src, src.substringBeforeLast('/') + "/" + newName)))
    }
    private suspend fun into(root: String, destDir: String, src: String) = resolve(root, destDir).trimEnd('/') + "/" + src.trimEnd('/').substringAfterLast('/')
    suspend fun copy(root: String, path: String, destDir: String) = resolve(root, path).let { sh.result("copied", "$root/$path", exec.run(noClobber("cp -a", it, into(root, destDir, it)), timeoutMs = 30 * 60_000L)) }
    suspend fun move(root: String, path: String, destDir: String) = resolve(root, path).let { src ->
        val dst = into(root, destDir, src)
        if ("$dst/".startsWith("$src/")) throw ApiException(400, "A folder cannot be moved into itself")
        sh.result("moved", "$root/$path", exec.run(noClobber("mv", src, dst), timeoutMs = 30 * 60_000L))
    }

    private class Monitor(private val progress: (Long) -> Unit) : SftpProgressMonitor {
        private var n = 0L; private var last = 0L
        override fun init(op: Int, src: String?, dest: String?, max: Long) {}
        override fun count(c: Long): Boolean { n += c; val t = System.nanoTime(); if (t - last > 100_000_000) { last = t; progress(n) }; return true }
        override fun end() { progress(n) }
    }
    suspend fun download(root: String, path: String, out: File, progress: (Long) -> Unit = {}): Long {
        val abs = resolve(root, path); val part = File(out.path + ".part")
        try { exec.sftp { ch -> try { part.outputStream().use { ch.get(abs, it, Monitor(progress)) } } catch (e: SftpException) { throw explain(e, "Cannot download") } } }
        catch (e: Throwable) { part.delete(); throw e }   // geen half bestand achterlaten
        if (out.exists()) out.delete()
        check(part.renameTo(out)) { "Could not save the file" }
        return out.length()
    }
    suspend fun downloadFolder(root: String, path: String, out: File): Long {
        val abs = resolve(root, path); val part = File(out.path + ".part")
        try {
            val (exit, err) = part.outputStream().use { exec.pipe("tar -C ${shq(abs.substringBeforeLast('/').ifEmpty { "/" })} -czf - -- ${shq(abs.substringAfterLast('/'))}", null, 6 * 3600_000L, it) }
            if (exit > 1) throw ApiException(exit, err.trim().lines().lastOrNull()?.take(200) ?: "tar failed")
        } catch (e: Throwable) { part.delete(); throw e }
        if (out.exists()) out.delete()
        check(part.renameTo(out)) { "Could not save the file" }
        return out.length()
    }
    /** Eerst naast het doel zetten, dan pas vervangen: een afgebroken upload maakt een bestaand bestand niet kapot. */
    suspend fun upload(root: String, dir: String, fileName: String, file: File, progress: (Long) -> Unit = {}): ActionResult {
        if (fileName.contains('/') || fileName.isBlank() || fileName == "." || fileName == "..") throw ApiException(400, "Invalid file name")
        val folder = resolve(root, dir).trimEnd('/'); val tmp = "$folder/.${fileName.take(80)}.serverdeck-part"
        try { exec.sftp { ch -> try { file.inputStream().use { ch.put(it, tmp, Monitor(progress), ChannelSftp.OVERWRITE) } } catch (e: SftpException) { runCatching { ch.rm(tmp) }; throw explain(e, "Cannot upload here") } } }
        catch (e: ApiException) { sh.audit("upload", "$root/$dir/$fileName", false, e.message.orEmpty()); throw e }
        catch (e: Throwable) { withContext(NonCancellable) { runCatching { exec.run("rm -f -- ${shq(tmp)}", timeoutMs = 10_000) } }; throw e }   // gestopt of verbinding weg: geen half bestand achterlaten
        // een map met dezelfde naam: `mv` zou het bestand er onzichtbaar ín zetten. Bij vervangen blijven de rechten (bv. uitvoerbaar) gelijk.
        val dst = shq("$folder/$fileName")
        return sh.result("upload", "$root/$dir/$fileName", exec.run("if [ -d $dst ]; then rm -f -- ${shq(tmp)}; echo 'There is already a folder with that name.' >&2; exit 1; fi; [ -f $dst ] && chmod --reference=$dst -- ${shq(tmp)} 2>/dev/null; mv -f -- ${shq(tmp)} $dst"))
    }

    // ---------- Tekst bekijken en bewerken ----------
    private fun decode(b: ByteArray): String {
        if (b.take(8000).any { it == 0.toByte() }) throw ApiException(415, "This is not a text file. Download it to open it.")
        return try { Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(b)).toString() } catch (_: CharacterCodingException) { throw ApiException(415, "This file is not UTF-8 text, so it cannot be edited here. Download it instead.") }
    }
    private fun tooBig(): Nothing = throw ApiException(413, "This file is too large to open here (more than 2 MB). Download it instead.")

    suspend fun readText(root: String, path: String): TextFile {
        val abs = resolve(root, path)
        return try {
            exec.sftp { ch -> val a = ch.stat(abs); if (a.size > MAX_TEXT) tooBig(); TextFile(abs, decode(ch.get(abs).use { it.readBytes() }), a.size, a.mTime.toLong()) }
        } catch (e: SftpException) { if (e.id == ChannelSftp.SSH_FX_PERMISSION_DENIED) readAdmin(abs) else throw explain(e, "Cannot open this file") }
    }
    private suspend fun readAdmin(abs: String): TextFile {
        val r = sh.sudo("LC_ALL=C stat -L -c '%s %Y' -- ${shq(abs)} && head -c ${MAX_TEXT + 1} -- ${shq(abs)} | base64 -w0")
        if (r.exit != 0) throw ApiException(r.exit, if (sh.denied(r.err)) "This user has no permission to read this file." else sh.hint(r))
        val (meta, data) = r.out.trim().split('\n', limit = 2).let { it[0] to it.getOrElse(1) { "" } }; val (size, mtime) = meta.split(' ').map { it.toLong() }
        if (size > MAX_TEXT) tooBig()
        return TextFile(abs, decode(java.util.Base64.getMimeDecoder().decode(data)), size, mtime, true)
    }
    /** Behoudt eigenaar, rechten en links. Weigert als het bestand intussen op de server veranderd is. */
    suspend fun writeText(root: String, path: String, file: TextFile, newText: String): TextFile {
        val abs = resolve(root, path); require(abs == file.path) { "Different file" }
        val tmp = exec.run("umask 077; mktemp /tmp/.serverdeck-XXXXXXXXXX").out.trim(); if (!tmp.startsWith("/tmp/.serverdeck-")) throw ApiException(500, "Could not make a temporary file on the server")
        val bytes = newText.toByteArray(); if (bytes.size > MAX_TEXT) tooBig()
        try {
            exec.sftp { ch -> ch.put(bytes.inputStream(), tmp, ChannelSftp.OVERWRITE) }
            val cmd = "LC_ALL=C; [ \"\$(stat -L -c %Y -- ${shq(abs)})\" = ${file.mtime} ] || { echo 'This file was changed on the server in the meantime. Open it again first.' >&2; exit 9; }; old=\$(mktemp) || exit 1; cat ${shq(abs)} > \"\$old\" || { rm -f -- \"\$old\"; exit 1; }; if ! cat ${shq(tmp)} > ${shq(abs)}; then cat \"\$old\" > ${shq(abs)}; rm -f -- \"\$old\"; echo 'Saving failed (is the disk full?). The file is unchanged.' >&2; exit 1; fi; rm -f -- \"\$old\"; stat -L -c %Y -- ${shq(abs)}"
            val r = if (file.admin) sh.sudo(cmd) else exec.run(cmd)
            sh.result("edited", abs, r)
            return TextFile(abs, newText, bytes.size.toLong(), r.out.trim().toLongOrNull() ?: file.mtime, file.admin)
        } finally { runCatching { exec.run("rm -f -- ${shq(tmp)}") } }
    }

    companion object {
        const val MAX_TEXT = 2_000_000
        fun human(b: Long): String { val u = arrayOf("B", "KB", "MB", "GB", "TB"); var v = b.toDouble(); var i = 0; while (v >= 1024 && i < u.size - 1) { v /= 1024; i++ }; return "%.1f %s".format(java.util.Locale.US, v, u[i]) }
    }
}
