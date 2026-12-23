package nl.serverhub.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import nl.serverhub.app.serverapi.*

@Composable
fun StoragePage(conn: ServerLink) {
    val app = LocalHost.current; val l = rememberLoader(conn) { conn.backend.storage() }; var path by remember { mutableStateOf("/") }; var du by remember { mutableStateOf<Load<List<DirUsage>>?>(null) }; val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }   // een nieuwe map kiezen stopt de vorige meting
    fun measure(p: String) { path = p; du = Load.Loading; job?.cancel(); job = scope.launch { du = try { Load.Ok(conn.backend.dirUsage(p.trim().ifBlank { "/" })) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { Load.Err(friendly(e)) } } }
    BoxWithConstraints(Modifier.fillMaxSize()) { val phone = isPhone; val cols = columnsFor(maxWidth - sidePadding * 2, if (phone) 300.dp else 340.dp)
        Page("Storage", l.state.orNull?.let { val (t, u) = StorageMath.totals(it.filesystems, it.pools); "${Fmt.bytes(u)} of ${Fmt.bytes(t)} in use · ${Fmt.bytes((t - u).coerceAtLeast(0))} free" }, { IconBtn(Icons.Rounded.Refresh, "Refresh") { l.reload() } }) {
            show(l) { st ->
                if (st.pools.isNotEmpty()) { item { Section("ZFS pools") }; grid(st.pools, cols, { it.name }) { p -> Panel { Row(verticalAlignment = Alignment.CenterVertically) { Ring(p.percent, 62.dp); Spacer(Modifier.width(16.dp)); Column(Modifier.weight(1f)) { Title(p.name); Muted("${Fmt.bytes(p.alloc)} of ${Fmt.bytes(p.size)}"); Small("${Fmt.bytes(p.size - p.alloc)} free") }; if (p.health.isNotBlank()) Chip(if (p.health == "ONLINE") "Healthy" else p.health, if (p.health == "ONLINE") deck.ok else deck.bad) } } } }
                val disks = st.filesystems.filter { it.type != "zfs" }; item { Section("Disks and partitions in use") }
                grid(disks, cols, { it.device + it.mount }) { f -> Panel(onClick = { measure(f.mount) }) { Row(verticalAlignment = Alignment.CenterVertically) { Ring(f.percent, 62.dp); Spacer(Modifier.width(16.dp)); Column(Modifier.weight(1f)) { Title(f.mount); Muted("${Fmt.bytes(f.used)} of ${Fmt.bytes(f.total)}"); Small("${f.device} · ${f.type}", maxLines = 1) } } } }
                val sets = st.filesystems.filter { it.type == "zfs" }.sortedByDescending { it.used }
                if (sets.isNotEmpty()) { item { Section("ZFS datasets") }; item { Panel(Modifier.fillMaxWidth(), padding = PaddingValues(8.dp)) { sets.forEach { f -> RowItem(onClick = { measure(f.mount) }) { Column(Modifier.weight(1f)) { Text(f.mount, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis); Small("shares the free space of pool ${f.device.substringBefore('/')}") }; Text(Fmt.bytes(f.used)) } } } } }
                item("du") { Panel(Modifier.fillMaxWidth()) {
                    Title("What takes up space?"); Small("Choose a disk above, or a folder on your server. $TAP a folder to look inside."); Spacer(Modifier.height(12.dp))
                    if (phone) { Field("Folder", path, { path = it }, onEnter = { measure(path) }); Spacer(Modifier.height(10.dp)) }; Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) { if (!phone) Field("Folder", path, { path = it }, Modifier.weight(1f), onEnter = { measure(path) }); if (path.trimEnd('/').isNotEmpty()) OutlineButton("Up", Icons.Rounded.ArrowUpward) { measure(path.trimEnd('/').substringBeforeLast('/').ifEmpty { "/" }) }; PrimaryButton("Measure", Icons.Rounded.DataUsage, busy = du is Load.Loading) { measure(path) } }
                    when (val d = du) { null -> {}; is Load.Loading -> Loading("Measuring. This can take a while for large folders."); is Load.Err -> { Spacer(Modifier.height(12.dp)); ErrorBox(d.message) }
                        is Load.Ok -> { Spacer(Modifier.height(12.dp)); val max = d.value.maxOfOrNull { it.size } ?: 1L; if (d.value.isEmpty()) Muted("Nothing to show: the folder is empty, does not exist, or you may not look inside.")
                            d.value.forEach { e -> RowItem(onClick = { measure(e.path) }) { Icon(Icons.Rounded.Folder, null, Modifier.size(18.dp), tint = deck.accent); Spacer(Modifier.width(11.dp)); Text(e.path, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis); if (!phone) Box(Modifier.width(150.dp)) { Bar(e.size * 100.0 / max.coerceAtLeast(1), color = deck.accent, height = 6.dp) }; Text(Fmt.bytes(e.size), Modifier.width(92.dp), textAlign = androidx.compose.ui.text.style.TextAlign.End); IconBtn(Icons.Rounded.FolderOpen, "Open in Files", size = 28.dp) { app.go(PageId.FILES, PageIntent.OpenFolder(e.path)) } } } }
                    }
                } }
                if (st.docker.isNotEmpty()) item { Panel(Modifier.fillMaxWidth()) { Title("Docker"); Spacer(Modifier.height(6.dp)); st.docker.forEach { val free = it.reclaimable.substringBefore('(').trim(); KV(it.type.lowercase().replaceFirstChar { c -> c.uppercase() }, "${Fmt.docker(it.size)} (${it.count})" + if (free.isBlank() || free == "0B") "" else " · ${Fmt.docker(free)} can be freed") } } }
                if (st.devices.isNotEmpty()) item { Panel(Modifier.fillMaxWidth()) { Title("Physical disks"); Spacer(Modifier.height(6.dp)); st.devices.filterNot { it.type == "loop" || it.size == 0L }.forEach { d -> RowItem(Modifier.padding(start = (d.depth * 22).dp)) { Icon(if (d.depth == 0) Icons.Rounded.Storage else Icons.Rounded.SubdirectoryArrowRight, null, Modifier.size(17.dp), tint = if (d.depth == 0) deck.accent else deck.faint); Spacer(Modifier.width(11.dp)); Column(Modifier.weight(1f)) { Text(d.name + (if (d.model.isNotBlank()) "  ${d.model.trim()}" else ""), maxLines = 1); Small(listOf(when (d.rotational) { true -> "hard disk"; false -> if (d.depth == 0) "SSD" else ""; null -> "" }, d.fstype, d.mountpoint).filter { it.isNotBlank() }.joinToString(" · "), maxLines = 1) }; Text(Fmt.bytes(d.size)) } } } }
            }
        }
    }
}
