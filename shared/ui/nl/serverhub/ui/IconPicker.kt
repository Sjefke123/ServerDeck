package nl.serverhub.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import nl.serverhub.app.model.AppEntry

/** Pictogrammen om zelf uit te kiezen. De sleutel staat in AppEntry.icon; een "!" ervoor betekent: door de gebruiker gekozen. */
object IconCatalog {
    val all: Map<String, ImageVector> = linkedMapOf(
        "apps" to Icons.Rounded.Apps, "photo" to Icons.Rounded.PhotoLibrary, "game" to Icons.Rounded.SportsEsports, "ai" to Icons.Rounded.SmartToy, "bolt" to Icons.Rounded.Bolt, "code" to Icons.Rounded.Code, "dns" to Icons.Rounded.Dns,
        "folder" to Icons.Rounded.Folder, "chart" to Icons.Rounded.Insights, "public" to Icons.Rounded.Public, "storage" to Icons.Rounded.Storage, "terminal" to Icons.Rounded.Terminal, "cloud" to Icons.Rounded.Cloud,
        "movie" to Icons.Rounded.Movie, "music" to Icons.Rounded.MusicNote, "home" to Icons.Rounded.Home, "docker" to Icons.Rounded.ViewInAr, "lock" to Icons.Rounded.Lock, "shield" to Icons.Rounded.Shield,
        "gear" to Icons.Rounded.Settings, "mail" to Icons.Rounded.Mail, "book" to Icons.Rounded.MenuBook, "video" to Icons.Rounded.VideoLibrary, "robot" to Icons.Rounded.Memory, "flow" to Icons.Rounded.AccountTree,
        "media" to Icons.Rounded.PlayCircle, "network" to Icons.Rounded.Hub, "notes" to Icons.Rounded.EditNote, "camera" to Icons.Rounded.Videocam, "download" to Icons.Rounded.Download, "calendar" to Icons.Rounded.CalendarMonth,
        "chat" to Icons.Rounded.Forum, "money" to Icons.Rounded.AccountBalanceWallet, "food" to Icons.Rounded.Restaurant, "print" to Icons.Rounded.Print, "map" to Icons.Rounded.Map, "star" to Icons.Rounded.Star, "heart" to Icons.Rounded.Favorite,
        "wifi" to Icons.Rounded.Wifi, "school" to Icons.Rounded.School, "tools" to Icons.Rounded.Build, "backup" to Icons.Rounded.Backup,
    )
    fun get(name: String): ImageVector = all[name.removePrefix("!")] ?: Icons.Rounded.Apps
    /** Alleen als de gebruiker het zelf koos; anders gaat het logo van het merk of de website voor. */
    fun chosen(a: AppEntry): ImageVector? = a.icon.takeIf { it.startsWith("!") }?.let { all[it.drop(1)] }
}

@Composable
fun SymbolTile(icon: ImageVector, name: String, size: Dp, modifier: Modifier = Modifier) = Box(modifier.size(size).clip(RoundedCornerShape(size * 0.26f)).background(deck.accentSoft), contentAlignment = Alignment.Center) { Icon(icon, name, Modifier.size(size * 0.54f), tint = deck.accentText) }

/** [onPick] krijgt de waarde voor AppEntry.icon. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun IconPicker(current: String, onDismiss: () -> Unit, onPick: (String) -> Unit) = DeckDialog("Choose an icon", onDismiss, buttons = { OutlineButton("Cancel", onClick = onDismiss) }) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { IconCatalog.all.forEach { (k, v) -> val on = current == "!$k"
        Box(Modifier.size(50.dp).clip(RoundedCornerShape(13.dp)).background(if (on) deck.accentSoft else deck.field).border(1.dp, if (on) deck.accent else Color.Transparent, RoundedCornerShape(13.dp)).clickable { onPick("!$k") }, contentAlignment = Alignment.Center) { Icon(v, k, Modifier.size(24.dp), tint = if (on) deck.accentText else deck.text) } } }
}
