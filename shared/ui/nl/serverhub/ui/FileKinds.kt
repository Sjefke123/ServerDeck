package nl.serverhub.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.ui.graphics.vector.ImageVector
import nl.serverhub.app.serverapi.FileEntry

/** Soort bestand op grond van de naam; bepaalt het icoon en hoe het opent. */
enum class FileKind(val icon: ImageVector, private val names: String, val editable: Boolean = false) {
    IMAGE(Icons.Rounded.Image, "png jpg jpeg webp gif bmp ico heic heif"),
    VIDEO(Icons.Rounded.Movie, "mp4 mkv mov avi webm m4v"),
    AUDIO(Icons.Rounded.MusicNote, "mp3 flac ogg wav m4a opus"),
    ARCHIVE(Icons.Rounded.FolderZip, "zip gz tgz tar xz 7z rar bz2 zst"),
    PDF(Icons.Rounded.PictureAsPdf, "pdf"),
    PROGRAM(Icons.Rounded.Settings, "so bin exe deb rpm apk jar iso img qcow2 db sqlite sqlite3"),
    CODE(Icons.Rounded.Code, "yml yaml json conf ini sh py js ts kt lua html css xml toml env service cfg php sql", true),
    TEXT(Icons.Rounded.Description, "", true);

    companion object {
        private val byName = entries.flatMap { k -> k.names.split(' ').filter { it.isNotEmpty() }.map { it to k } }.toMap()
        fun of(name: String): FileKind = byName[name.substringAfterLast('.', "").lowercase()] ?: TEXT
    }
}
fun fileIcon(e: FileEntry): ImageVector = if (!e.isDir) FileKind.of(e.name).icon else if (e.link) Icons.Rounded.DriveFileMove else Icons.Rounded.Folder
