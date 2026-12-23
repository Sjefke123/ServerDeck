package nl.serverhub.app.files

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import nl.serverhub.app.HubHost
import nl.serverhub.app.HubLink
import nl.serverhub.app.serverapi.FileEntry
import nl.serverhub.app.serverapi.TextFile
import nl.serverhub.ui.*

/** Tekstbestand bekijken en aanpassen, op het hele scherm. */
@Composable
fun TextEditor(conn: HubLink, host: HubHost, root: String, e: FileEntry, onDownload: () -> Unit, onClose: () -> Unit) {
    val scope = rememberCoroutineScope(); var file by remember { mutableStateOf<Load<TextFile>>(Load.Loading) }; var text by remember { mutableStateOf(TextFieldValue("")) }; var saving by remember { mutableStateOf(false) }; var leave by remember { mutableStateOf(false) }; var wrap by remember { mutableStateOf(true) }
    LaunchedEffect(e.path) { file = try { Load.Ok(conn.backend.readText(root, e.path)).also { text = TextFieldValue(it.value.text, TextRange.Zero) } } catch (x: CancellationException) { throw x } catch (x: Exception) { Load.Err(friendly(x)) } }
    val f = file.orNull; val dirty = f != null && text.text != f.text; fun back() { if (dirty) leave = true else onClose() }
    fun save() { if (f == null || !dirty || saving) return; saving = true; val t = text.text; scope.launch { try { file = Load.Ok(conn.backend.writeText(root, e.path, f, t)); host.toasts.show("${e.name} saved") } catch (x: CancellationException) { throw x } catch (x: Exception) { host.toasts.error(x) }; saving = false } }
    BackHandler { back() }
    CompositionLocalProvider(LocalBack provides ::back) { Column(Modifier.fillMaxSize()) {
        PageHeader(e.name, f?.let { (if (dirty) "Not saved yet" else Fmt.bytes(it.size)) + if (it.admin) " · administrator rights" else "" }) {
            if (saving) CircularProgressIndicator(Modifier.padding(horizontal = 12.dp).size(18.dp), strokeWidth = 2.dp) else if (f != null) IconBtn(Icons.Rounded.Save, "Save", dirty, if (dirty) deck.accent else deck.faint) { save() }
            MenuBtn(Icons.Rounded.MoreVert) { close -> MenuRow("Wrap long lines", checked = wrap) { close(); wrap = !wrap }; MenuRow("Download", Icons.Rounded.Download) { close(); onDownload() } }
        }
        when (val x = file) { is Load.Loading -> Loading(); is Load.Err -> Column(Modifier.padding(sidePadding), verticalArrangement = Arrangement.spacedBy(12.dp)) { ErrorBox(x.message); OutlineButton("Download instead", Icons.Rounded.Download, onClick = onDownload) }
            is Load.Ok -> Box(Modifier.weight(1f).fillMaxWidth().background(deck.terminal)) { BasicTextField(text, { text = it }, Modifier.fillMaxSize().verticalScroll(rememberScrollState()).then(if (wrap) Modifier else Modifier.horizontalScroll(rememberScrollState())).padding(14.dp), textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = monoFont, fontFeatureSettings = PLAIN, color = TERMINAL_TEXT), cursorBrush = SolidColor(deck.accent), keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false)) } }
    } }
    if (leave) ConfirmDialog("Close without saving?", "Your changes to ${e.name} are lost.", "Close anyway", true, onYes = onClose, onDismiss = { leave = false })
}
