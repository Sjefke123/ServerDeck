package nl.serverhub.app.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.ui.graphics.vector.ImageVector

/** Kies-bare iconen voor apps. De sleutel wordt in AppEntry.icon opgeslagen. */
object IconCatalog {
    val all: Map<String, ImageVector> = linkedMapOf(
        "apps" to Icons.Rounded.Apps, "photo" to Icons.Rounded.PhotoLibrary, "game" to Icons.Rounded.SportsEsports,
        "ai" to Icons.Rounded.SmartToy, "bolt" to Icons.Rounded.Bolt, "code" to Icons.Rounded.Code, "dns" to Icons.Rounded.Dns,
        "folder" to Icons.Rounded.Folder, "chart" to Icons.Rounded.Insights, "public" to Icons.Rounded.Public,
        "storage" to Icons.Rounded.Storage, "terminal" to Icons.Rounded.Terminal, "cloud" to Icons.Rounded.Cloud,
        "movie" to Icons.Rounded.Movie, "music" to Icons.Rounded.MusicNote, "home" to Icons.Rounded.Home,
        "docker" to Icons.Rounded.ViewInAr, "lock" to Icons.Rounded.Lock, "shield" to Icons.Rounded.Shield,
        "gear" to Icons.Rounded.Settings, "mail" to Icons.Rounded.Mail, "book" to Icons.Rounded.MenuBook,
        "video" to Icons.Rounded.VideoLibrary, "robot" to Icons.Rounded.Memory, "flow" to Icons.Rounded.AccountTree, "media" to Icons.Rounded.PlayCircle, "network" to Icons.Rounded.Hub, "notes" to Icons.Rounded.EditNote,
    )
    fun get(name: String): ImageVector = all[name] ?: Icons.Rounded.Apps
}
