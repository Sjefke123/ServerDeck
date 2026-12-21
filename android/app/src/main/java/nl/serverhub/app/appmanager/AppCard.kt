package nl.serverhub.app.appmanager

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import nl.serverhub.app.model.*
import nl.serverhub.app.ui.*

@Composable
fun AppCard(
    app: AppEntry, status: Status, onOpen: () -> Unit, onFavorite: () -> Unit, modifier: Modifier = Modifier,
    onMenu: (@Composable () -> Unit)? = null,
) {
    HubCard(modifier, onClick = onOpen, accentBorder = app.favorite) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(46.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                Icon(IconCatalog.get(app.icon), null, tint = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(app.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, false))
                    Spacer(Modifier.width(8.dp)); StatusDot(status)
                }
                Text(app.description.ifBlank { app.url }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(app.category.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
            IconButton(onFavorite) { Icon(if (app.favorite) Icons.Rounded.Star else Icons.Rounded.StarBorder, "Favorite", tint = if (app.favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) }
            FilledTonalButton(onOpen, contentPadding = PaddingValues(horizontal = 14.dp)) { Text("Open") }
            onMenu?.invoke()
        }
    }
}

fun appStatus(snap: nl.serverhub.app.monitoring.Snapshot, app: AppEntry): Status =
    when (snap.appHealth[app.id]) { true -> Status.OK; false -> Status.BAD; null -> Status.UNKNOWN }
