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
    HubCard(modifier, onClick = onOpen, accentBorder = app.favorite, contentPadding = PaddingValues(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box { AppIcon(app, 46.dp, pickable = true); StatusDot(status, Modifier.align(Alignment.TopEnd).offset(x = 3.dp, y = (-3).dp), size = 10) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(app.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(AppCatalog.subtitle(app), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onFavorite, Modifier.size(40.dp)) { Icon(if (app.favorite) Icons.Rounded.Star else Icons.Rounded.StarBorder, "Favorite", Modifier.size(22.dp), tint = if (app.favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) }
            onMenu?.invoke()
        }
    }
}

/** Compacte tegel voor de rasterweergave: logo, naam, korte regel; tik = openen. */
@Composable
fun AppTile(app: AppEntry, status: Status, onOpen: () -> Unit, onFavorite: () -> Unit, modifier: Modifier = Modifier, menu: @Composable () -> Unit) {
    HubCard(modifier, onClick = onOpen, accentBorder = app.favorite, contentPadding = PaddingValues(start = 10.dp, top = 0.dp, bottom = 10.dp, end = 0.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(30.dp)) {
            StatusDot(status, Modifier.padding(top = 4.dp), size = 8)
            Spacer(Modifier.weight(1f))
            IconButton(onFavorite, Modifier.size(30.dp)) { Icon(if (app.favorite) Icons.Rounded.Star else Icons.Rounded.StarBorder, "Favorite", Modifier.size(17.dp), tint = if (app.favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) }
            Box(Modifier.size(30.dp), contentAlignment = Alignment.Center) { menu() }
        }
        Column(Modifier.fillMaxWidth().padding(end = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            AppIcon(app, 44.dp, pickable = true)
            Spacer(Modifier.height(6.dp))
            Text(app.name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(AppCatalog.subtitle(app), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

fun appStatus(snap: nl.serverhub.app.monitoring.Snapshot, app: AppEntry): Status =
    when (snap.appHealth[app.id]) { true -> Status.OK; false -> Status.BAD; null -> Status.UNKNOWN }
