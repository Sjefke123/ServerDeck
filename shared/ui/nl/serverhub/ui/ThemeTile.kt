package nl.serverhub.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** Klein voorbeeld van een thema, om uit te kiezen. */
@Composable
fun ThemeTile(t: ThemeId, on: Boolean, accent: Color, modifier: Modifier = Modifier.width(138.dp), onClick: () -> Unit) {
    val c = remember(t, accent) { deckColors(t, accent) }; val shape = RoundedCornerShape(12.dp)
    Column(modifier.clip(shape).border(if (on) 2.dp else 1.dp, if (on) deck.accent else deck.line, shape).clickable(onClick = onClick)) {
        Row(Modifier.fillMaxWidth().height(70.dp).background(c.sidebar)) {
            Column(Modifier.width(34.dp).fillMaxHeight().padding(7.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) { repeat(4) { Box(Modifier.fillMaxWidth().height(5.dp).background(if (it == 0) c.accent else c.line, CircleShape)) } }; Box(Modifier.width(1.dp).fillMaxHeight().background(c.line))
            Column(Modifier.weight(1f).padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { Box(Modifier.fillMaxWidth(0.6f).height(7.dp).background(c.text, CircleShape)); Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) { repeat(2) { Box(Modifier.weight(1f).height(32.dp).background(c.card, RoundedCornerShape(5.dp)).border(1.dp, c.line, RoundedCornerShape(5.dp)).padding(5.dp)) { Box(Modifier.fillMaxWidth(0.7f).height(4.dp).background(c.accent, CircleShape)) } } } }
        }
        Row(Modifier.fillMaxWidth().background(deck.card).padding(horizontal = 11.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) { Text(t.label, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium); if (on) Icon(Icons.Rounded.CheckCircle, null, Modifier.size(15.dp), tint = deck.accent) }
    }
}
