package nl.serverhub.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nl.serverhub.app.diagnostics.ErrorSink

// ---------- Laden ----------
sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Ok<T>(val value: T) : Load<T>
    data class Err(val message: String) : Load<Nothing>
}
val <T> Load<T>.orNull: T? get() = (this as? Load.Ok)?.value

class Loader<T>(private val scope: CoroutineScope, private val block: suspend () -> T) {
    var state by mutableStateOf<Load<T>>(Load.Loading); private set
    var refreshing by mutableStateOf(false); private set
    private var again = false
    /** Vanzelf verversen: overslaan als de vorige keer nog bezig is, zodat een trage server niet volloopt. */
    fun poll() { if (!refreshing) reload(true) }
    /** [silent]: de oude gegevens blijven staan tot de nieuwe er zijn. Is er al een verversing bezig, dan volgt er daarna nog één: die kan van vóór jouw wijziging zijn. */
    fun reload(silent: Boolean = state is Load.Ok) {
        if (refreshing) { again = true; return }
        if (!silent) state = Load.Loading
        refreshing = true
        scope.launch {
            try { state = Load.Ok(block()) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { ErrorSink.log("load", e.message); if (!silent || state !is Load.Ok) state = Load.Err(friendly(e)) }
            finally { refreshing = false }
            if (again) { again = false; reload(true) }
        }
    }
}
fun friendly(e: Throwable): String = e.message?.takeIf { it.isNotBlank() } ?: "Something went wrong (${e.javaClass.simpleName})."

@Composable
fun <T> rememberLoader(vararg keys: Any?, block: suspend () -> T): Loader<T> {
    val scope = rememberCoroutineScope(); val l = remember(*keys) { Loader(scope, block) }
    LaunchedEffect(l) { l.reload() }
    return l
}

@Composable
fun <T> Loader<T>.Show(content: @Composable (T) -> Unit) {
    when (val s = state) { is Load.Loading -> Loading(); is Load.Err -> ErrorBox(s.message) { reload(false) }; is Load.Ok -> content(s.value) }
}
fun <T> LazyListScope.show(l: Loader<T>, content: LazyListScope.(T) -> Unit) {
    when (val s = l.state) { is Load.Loading -> item { Loading() }; is Load.Err -> item { ErrorBox(s.message) { l.reload(false) } }; is Load.Ok -> content(s.value) }
}

@Composable fun Loading(text: String = "") = Column(Modifier.fillMaxWidth().padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.5.dp); if (text.isNotEmpty()) { Spacer(Modifier.height(12.dp)); Muted(text) }
}

// ---------- Tekst ----------
@Composable fun Muted(text: String, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.bodyMedium, maxLines: Int = Int.MAX_VALUE) = Text(text, modifier, color = deck.muted, style = style, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
@Composable fun Small(text: String, modifier: Modifier = Modifier, color: Color = deck.muted, maxLines: Int = Int.MAX_VALUE) = Text(text, modifier, color = color, style = MaterialTheme.typography.bodySmall, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
@Composable fun Title(text: String, modifier: Modifier = Modifier, maxLines: Int = 1) = Text(text, modifier, style = MaterialTheme.typography.titleMedium, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
@Composable fun Code(text: String, modifier: Modifier = Modifier, color: Color = deck.text, maxLines: Int = 1) = Text(text, modifier, color = color, fontFamily = monoFont, style = MaterialTheme.typography.bodySmall, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
@Composable fun Section(title: String, modifier: Modifier = Modifier, action: @Composable RowScope.() -> Unit = {}) = Row(modifier.fillMaxWidth().padding(top = 10.dp).heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = deck.muted); action()
}
@Composable fun KV(k: String, v: String, mono: Boolean = false) = Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
    Muted(k, Modifier.weight(0.38f), maxLines = 2); Text(v.ifBlank { "–" }, Modifier.weight(0.62f), fontFamily = if (mono) monoFont else null, fontWeight = FontWeight.Medium, maxLines = 12, overflow = TextOverflow.Ellipsis)
}

/** Muis erboven (computer) of vinger erop (telefoon): laat zien dat iets reageert. */
@Composable fun MutableInteractionSource.hot(): State<Boolean> { val h = collectIsHoveredAsState(); val p = collectIsPressedAsState(); return remember(this) { derivedStateOf { h.value || p.value } } }
/** Focus tonen we alleen als iemand met Tab door de app gaat, niet na een muisklik. */
@Composable fun MutableInteractionSource.keyboardFocus(): Boolean { val f by collectIsFocusedAsState(); return f && androidx.compose.ui.platform.LocalInputModeManager.current.inputMode == androidx.compose.ui.input.InputMode.Keyboard }

// ---------- Vlakken ----------
@Composable
fun Panel(modifier: Modifier = Modifier, accent: Boolean = false, onClick: (() -> Unit)? = null, padding: PaddingValues = PaddingValues(18.dp), content: @Composable ColumnScope.() -> Unit) {
    val src = remember { MutableInteractionSource() }; val hover by src.hot(); val focus = src.keyboardFocus(); val d = deck
    val live = onClick != null && (hover || focus)
    val border by animateColorAsState(if (accent) d.accent.copy(alpha = 0.55f) else if (live) d.lineStrong else d.line, tween(120)); val bg by animateColorAsState(if (live) d.cardHover else d.card, tween(120))
    val shape = RoundedCornerShape(16.dp)
    Column(modifier.clip(shape).background(bg).border(1.dp, border, shape)
        .then(if (onClick != null) Modifier.hoverable(src).pointerHoverIcon(PointerIcon.Hand).clickable(src, null, role = Role.Button, onClick = onClick) else Modifier).padding(padding), content = content)
}

@Composable fun Dot(color: Color, size: Dp = 8.dp, modifier: Modifier = Modifier) = Box(modifier.size(size).background(color, CircleShape))
@Composable fun Chip(text: String, color: Color = deck.muted, icon: ImageVector? = null, modifier: Modifier = Modifier) = Row(modifier.clip(RoundedCornerShape(50)).background(deck.soft(color)).padding(horizontal = 9.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
    if (icon != null) { Icon(icon, null, Modifier.size(13.dp), tint = color); Spacer(Modifier.width(5.dp)) }
    Text(text, color = color, style = MaterialTheme.typography.labelMedium, maxLines = 1)
}

@Composable
private fun Notice(msg: String, color: Color, icon: ImageVector, action: @Composable RowScope.() -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Row(Modifier.fillMaxWidth().clip(shape).background(deck.soft(color)).border(1.dp, color.copy(alpha = 0.3f), shape).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(18.dp), tint = color); Spacer(Modifier.width(10.dp)); Text(msg, Modifier.weight(1f)); action()
    }
}
@Composable fun ErrorBox(msg: String, onRetry: (() -> Unit)? = null) = Notice(msg, deck.bad, Icons.Rounded.ErrorOutline) { if (onRetry != null) GhostButton("Try again", onClick = onRetry) }
@Composable fun InfoBox(msg: String, action: @Composable RowScope.() -> Unit = {}) = Notice(msg, deck.accent, Icons.Rounded.Info, action)
@Composable fun WarnBox(msg: String, action: @Composable RowScope.() -> Unit = {}) = Notice(msg, deck.warn, Icons.Rounded.WarningAmber, action)

@Composable
fun Empty(icon: ImageVector, title: String, text: String, action: @Composable () -> Unit = {}) = Column(Modifier.fillMaxWidth().padding(vertical = 56.dp, horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    Box(Modifier.size(56.dp).background(deck.accentSoft, CircleShape), contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(26.dp), tint = deck.accent) }
    Spacer(Modifier.height(14.dp)); Text(title, style = MaterialTheme.typography.titleLarge); Spacer(Modifier.height(4.dp))
    Muted(text, Modifier.widthIn(max = 460.dp), LocalTextStyle.current.copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center)); Spacer(Modifier.height(16.dp)); action()
}

// ---------- Knoppen ----------
@Composable
private fun BaseButton(text: String, icon: ImageVector?, enabled: Boolean, modifier: Modifier, bg: Color, fg: Color, border: Color?, busy: Boolean, small: Boolean, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }; val hover by src.hot(); val focus = src.keyboardFocus(); val shape = RoundedCornerShape(10.dp); val on = enabled && !busy
    val tint = if (hover && on) deck.text.copy(alpha = 0.08f) else Color.Transparent
    Row(modifier.height((if (small) 30.dp else 36.dp) + if (isPhone) 7.dp else 0.dp).clip(shape).background(if (on) bg else if (bg == Color.Transparent) bg else deck.line).background(tint).then(if (border != null || focus) Modifier.border(1.dp, if (focus) deck.accent else border!!, shape) else Modifier)
        .hoverable(src).then(if (on) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier).clickable(src, null, on, role = Role.Button, onClick = onClick).padding(horizontal = if (small) 10.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        val c = if (on) fg else deck.faint
        if (busy) { CircularProgressIndicator(Modifier.size(14.dp), color = c, strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)) } else if (icon != null) { Icon(icon, null, Modifier.size(if (small) 15.dp else 17.dp), tint = c); if (text.isNotEmpty()) Spacer(Modifier.width(7.dp)) }
        Text(text, color = c, style = if (small) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}
@Composable fun PrimaryButton(text: String, icon: ImageVector? = null, enabled: Boolean = true, busy: Boolean = false, modifier: Modifier = Modifier, small: Boolean = false, onClick: () -> Unit) = BaseButton(text, icon, enabled, modifier, deck.accent, deck.onAccent, null, busy, small, onClick)
@Composable fun OutlineButton(text: String, icon: ImageVector? = null, enabled: Boolean = true, busy: Boolean = false, modifier: Modifier = Modifier, small: Boolean = false, danger: Boolean = false, onClick: () -> Unit) = BaseButton(text, icon, enabled, modifier, Color.Transparent, if (danger) deck.bad else deck.text, if (danger) deck.bad.copy(alpha = 0.45f) else deck.lineStrong, busy, small, onClick)
@Composable fun GhostButton(text: String, icon: ImageVector? = null, enabled: Boolean = true, busy: Boolean = false, modifier: Modifier = Modifier, danger: Boolean = false, onClick: () -> Unit) = BaseButton(text, icon, enabled, modifier, Color.Transparent, if (danger) deck.bad else deck.accentText, null, busy, true, onClick)
@Composable fun DangerButton(text: String, icon: ImageVector? = null, enabled: Boolean = true, onClick: () -> Unit) = BaseButton(text, icon, enabled, Modifier, deck.bad, Color.White, null, false, false, onClick)

@Composable
fun IconBtn(icon: ImageVector, tip: String, enabled: Boolean = true, tint: Color = deck.muted, size: Dp = if (isPhone) 42.dp else 34.dp, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }; val hover by src.hot(); val focus = src.keyboardFocus()
    Tip(tip) {
        Box(Modifier.size(size).clip(RoundedCornerShape(9.dp)).background(if (hover && enabled) deck.line else Color.Transparent).then(if (focus) Modifier.border(1.dp, deck.accent, RoundedCornerShape(9.dp)) else Modifier).hoverable(src)
            .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier).clickable(src, null, enabled, role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) { Icon(icon, tip, Modifier.size(if (isPhone) size * 0.5f else size * 0.56f), tint = if (enabled) tint else deck.line) }
    }
}

/** Knop met menu. */
@Composable
fun MenuBtn(icon: ImageVector = Icons.Rounded.MoreHoriz, tip: String = "More", items: @Composable ColumnScope.(close: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box { IconBtn(icon, tip) { open = true }; DeckMenu(open, { open = false }) { items { open = false } } }
}
@Composable fun DeckMenu(open: Boolean, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) = DropdownMenu(open, onDismiss, Modifier.widthIn(min = 200.dp), shape = RoundedCornerShape(12.dp), containerColor = deck.card, border = BorderStroke(1.dp, deck.lineStrong), content = content)
@Composable fun MenuRow(text: String, icon: ImageVector? = null, danger: Boolean = false, checked: Boolean? = null, enabled: Boolean = true, admin: Boolean = false, onClick: () -> Unit) = DropdownMenuItem(
    { Text(text, style = MaterialTheme.typography.bodyMedium) }, onClick, enabled = enabled, colors = MenuDefaults.itemColors(textColor = if (danger) deck.bad else deck.text, leadingIconColor = if (danger) deck.bad else deck.muted), contentPadding = PaddingValues(horizontal = 14.dp), modifier = Modifier.height(if (isPhone) 46.dp else 38.dp),
    leadingIcon = if (icon != null || checked != null) ({ if (checked != null) { if (checked) Icon(Icons.Rounded.Check, null, Modifier.size(17.dp), tint = deck.accent) else Spacer(Modifier.size(17.dp)) } else Icon(icon!!, null, Modifier.size(17.dp)) }) else null,
    trailingIcon = if (admin) ({ AdminBadge() }) else null)
/** Schildje bij acties die beheerdersrechten op de server gebruiken. */
@Composable fun AdminBadge() = Tip("Uses administrator rights (sudo) on the server") { Icon(Icons.Rounded.Shield, "Administrator rights", Modifier.size(14.dp), tint = deck.faint) }

/** Waar binnen een rij die al zijwaarts schuift. Zo'n rij in nog een schuivende rij laat Compose afbreken. */
private val LocalSideways = staticCompositionLocalOf { false }
/** Keuze uit een paar mogelijkheden; past het niet op een smal scherm, dan schuift het zijwaarts en blijft de gekozen in beeld. */
@Composable
fun Segments(labels: List<String>, selected: Int, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) {
    val slide = isPhone && !LocalSideways.current; val scroll = rememberScrollState(); var middle by remember { mutableStateOf(0) }
    if (slide) LaunchedEffect(middle, scroll.maxValue) { if (scroll.maxValue in 1 until Int.MAX_VALUE && middle > 0) scroll.animateScrollTo((middle - scroll.viewportSize / 2).coerceIn(0, scroll.maxValue)) }
    Row(modifier.then(if (slide) Modifier.horizontalScroll(scroll) else Modifier).clip(RoundedCornerShape(11.dp)).background(deck.field).border(1.dp, deck.line, RoundedCornerShape(11.dp)).padding(3.dp)) {
        labels.forEachIndexed { i, l ->
            val on = i == selected; val src = remember { MutableInteractionSource() }; val hover by src.hot(); val focus = src.keyboardFocus()
            val bg by animateColorAsState(if (on) deck.accentSoft else if (hover) deck.line else Color.Transparent, tween(120))
            Box(Modifier.then(if (on && slide) Modifier.onPlaced { middle = it.positionInParent().x.toInt() + it.size.width / 2 } else Modifier).height(if (isPhone) 34.dp else 28.dp).clip(RoundedCornerShape(8.dp)).background(bg).then(if (focus) Modifier.border(1.dp, deck.accent, RoundedCornerShape(8.dp)) else Modifier).hoverable(src).pointerHoverIcon(PointerIcon.Hand).clickable(src, null, role = Role.Tab) { onSelect(i) }.semantics { this.selected = on }.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                Text(l, color = if (on) deck.accentText else deck.muted, style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
        }
    }
}
@Composable
fun FilterPill(text: String, on: Boolean, icon: ImageVector? = null, count: Int? = null, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }; val hover by src.hot(); val focus = src.keyboardFocus(); val shape = RoundedCornerShape(50); val c = if (on) deck.accentText else deck.muted
    Row(Modifier.height(if (isPhone) 36.dp else 30.dp).clip(shape).background(if (on) deck.accentSoft else if (hover) deck.line else Color.Transparent).border(1.dp, if (on || focus) deck.accent.copy(alpha = 0.5f) else deck.line, shape).hoverable(src).pointerHoverIcon(PointerIcon.Hand).clickable(src, null, role = Role.Tab, onClick = onClick).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { Icon(icon, null, Modifier.size(15.dp), tint = c); Spacer(Modifier.width(6.dp)) }
        Text(text, color = c, style = MaterialTheme.typography.labelMedium, maxLines = 1); if (count != null) { Spacer(Modifier.width(6.dp)); Text("$count", color = deck.faint, style = MaterialTheme.typography.labelSmall) }
    }
}

// ---------- Invoer ----------
@Composable
private fun BoxedInput(value: String, onChange: (String) -> Unit, modifier: Modifier, keyboard: KeyboardType, placeholder: String, secret: Boolean, mono: Boolean, singleLine: Boolean, error: Boolean, height: Dp, icon: ImageVector?, focus: FocusRequester?, enabled: Boolean, name: String, onEnter: (() -> Unit)?, trailing: @Composable (() -> Unit)?) {
    val src = remember { MutableInteractionSource() }; val on by src.collectIsFocusedAsState(); val shape = RoundedCornerShape(10.dp)
    val style = LocalTextStyle.current.copy(color = if (enabled) deck.text else deck.faint, fontFamily = if (mono) monoFont else sansFont)
    BasicTextField(value, onChange, modifier.then(if (focus != null) Modifier.focusRequester(focus) else Modifier).semantics { contentDescription = name }
        .onPreviewKeyEvent { e -> if (onEnter != null && singleLine && e.type == KeyEventType.KeyDown && (e.key == Key.Enter || e.key == Key.NumPadEnter)) { onEnter(); true } else false },
        enabled = enabled, textStyle = style, singleLine = singleLine, keyboardOptions = KeyboardOptions(autoCorrectEnabled = keyboard == KeyboardType.Text && !mono && !secret, keyboardType = keyboard, imeAction = if (!singleLine) ImeAction.Default else if (onEnter != null) ImeAction.Done else ImeAction.Next), keyboardActions = KeyboardActions(onDone = { onEnter?.invoke() }), cursorBrush = SolidColor(deck.accent), interactionSource = src, visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        decorationBox = { inner ->
            Row(Modifier.heightIn(min = height).clip(shape).background(deck.field).border(1.dp, if (error) deck.bad else if (on) deck.accent else deck.line, shape).padding(horizontal = 12.dp, vertical = if (singleLine) 0.dp else 10.dp), verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top) {
                if (icon != null) { Icon(icon, null, Modifier.size(17.dp), tint = deck.faint); Spacer(Modifier.width(9.dp)) }
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) { if (value.isEmpty()) Text(placeholder, color = deck.faint, style = style.copy(color = deck.faint), maxLines = 1, overflow = TextOverflow.Ellipsis); inner() }
                trailing?.invoke()
            }
        })
}
/** Invoerveld met label erboven. */
@Composable
fun Field(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier.fillMaxWidth(), placeholder: String = "", secret: Boolean = false, mono: Boolean = false, error: String? = null, hint: String? = null, enabled: Boolean = true, focus: FocusRequester? = null, singleLine: Boolean = true, keyboard: KeyboardType = KeyboardType.Text, onEnter: (() -> Unit)? = null) {
    var visible by remember { mutableStateOf(false) }
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = deck.muted); Spacer(Modifier.height(5.dp))
        BoxedInput(value, onChange, Modifier.fillMaxWidth(), if (secret) KeyboardType.Password else keyboard, placeholder, secret && !visible, mono, singleLine, error != null, if (isPhone) 48.dp else 38.dp, null, focus, enabled, label, onEnter, if (secret) ({ IconBtn(if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, if (visible) "Hide" else "Show", size = 28.dp) { visible = !visible } }) else null)
        (error ?: hint)?.let { Spacer(Modifier.height(4.dp)); Small(it, color = if (error != null) deck.bad else deck.faint) }
    }
}
@Composable
fun SearchBox(value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier.width(260.dp), placeholder: String = "Search…", focus: FocusRequester? = null, onEnter: (() -> Unit)? = null) =
    BoxedInput(value, onChange, modifier, KeyboardType.Text, placeholder, false, false, true, false, if (isPhone) 44.dp else 36.dp, Icons.Rounded.Search, focus, true, placeholder, onEnter, if (value.isNotEmpty()) ({ IconBtn(Icons.Rounded.Close, "Clear", size = 24.dp) { onChange("") } }) else null)

@Composable
fun CheckRow(text: String, on: Boolean, enabled: Boolean = true, hint: String? = null, trailing: @Composable (() -> Unit)? = null, onChange: (Boolean) -> Unit) {
    val src = remember { MutableInteractionSource() }; val hover by src.hot()
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (hover && enabled) deck.cardHover else Color.Transparent).hoverable(src).clickable(src, null, enabled, role = Role.Checkbox) { onChange(!on) }.padding(horizontal = 8.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        val shape = RoundedCornerShape(5.dp)
        Box(Modifier.size(18.dp).clip(shape).background(if (on) deck.accent else Color.Transparent).border(1.5.dp, if (on) deck.accent else deck.lineStrong, shape), contentAlignment = Alignment.Center) { if (on) Icon(Icons.Rounded.Check, null, Modifier.size(14.dp), tint = deck.onAccent) }
        Spacer(Modifier.width(11.dp)); Column(Modifier.weight(1f)) { Text(text, color = if (enabled) deck.text else deck.faint); if (hint != null) Small(hint) }; trailing?.invoke()
    }
}
@Composable
fun SwitchRow(text: String, on: Boolean, hint: String? = null, enabled: Boolean = true, onChange: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(enabled = enabled, role = Role.Switch) { onChange(!on) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) { Text(text, color = if (enabled) deck.text else deck.faint, fontWeight = FontWeight.Medium); if (hint != null) Small(hint) }
    Spacer(Modifier.width(16.dp)); val x by animateFloatAsState(if (on) 1f else 0f, tween(140))
    Box(Modifier.size(38.dp, 22.dp).clip(CircleShape).background(if (on) deck.accent else deck.line).border(1.dp, if (on) deck.accent else deck.lineStrong, CircleShape).padding(3.dp)) { Box(Modifier.offset(x = 16.dp * x).size(16.dp).background(if (on) deck.onAccent else deck.muted, CircleShape)) }
}

// ---------- Vensters ----------
/** [scroll] = false als de inhoud zelf al een scrollende lijst is. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DeckDialog(title: String, onDismiss: () -> Unit, width: Dp = 480.dp, buttons: @Composable RowScope.() -> Unit = {}, scroll: Boolean = true, content: @Composable ColumnScope.() -> Unit) = Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false)) {
    val shape = RoundedCornerShape(18.dp)
    Column(Modifier.padding(if (isPhone) 14.dp else 24.dp).widthIn(max = width).fillMaxWidth().clip(shape).background(deck.card).border(1.dp, deck.lineStrong, shape).padding(if (isPhone) 18.dp else 22.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { Text(title, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall); IconBtn(Icons.Rounded.Close, "Close", onClick = onDismiss) }
        Spacer(Modifier.height(12.dp))
        Column(Modifier.weight(1f, fill = false).then(if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
        Spacer(Modifier.height(20.dp)); FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End), verticalArrangement = Arrangement.spacedBy(8.dp)) { buttons() }
    }
}
/** [typeToConfirm]: bij onomkeerbare acties moet dit woord overgetypt worden. */
@Composable
fun ConfirmDialog(title: String, text: String, confirm: String = "Confirm", danger: Boolean = false, typeToConfirm: String? = null, onYes: () -> Unit, onDismiss: () -> Unit) {
    var typed by remember { mutableStateOf("") }; val ok = typeToConfirm == null || typed.trim() == typeToConfirm; val yes = { if (ok) { onDismiss(); onYes() } }
    DeckDialog(title, onDismiss, 440.dp, buttons = { OutlineButton("Cancel", onClick = onDismiss); if (danger) DangerButton(confirm, enabled = ok, onClick = yes) else PrimaryButton(confirm, enabled = ok, onClick = yes) }) {
        Muted(text); if (typeToConfirm != null) Field("Type $typeToConfirm to confirm", typed, { typed = it }, onEnter = yes)
    }
}

/** Korte melding rechtsonder. */
class Toasts(private val scope: CoroutineScope) {
    data class Toast(val id: Long, val text: String, val error: Boolean)
    val items = mutableStateListOf<Toast>(); private var n = 0L
    fun show(text: String, error: Boolean = false) {
        val t = Toast(++n, text.take(400), error); items.add(t); while (items.size > 4) items.removeAt(0)
        scope.launch { delay(if (error) 9000 else 4500); items.remove(t) }
    }
    fun error(e: Throwable) = show(friendly(e), true)
}
@Composable
fun ToastHost(t: Toasts, modifier: Modifier = Modifier) = Column(modifier.padding(20.dp).widthIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.End) {
    t.items.forEach { x -> key(x.id) {
        var shown by remember { mutableStateOf(false) }; LaunchedEffect(Unit) { shown = true }
        AnimatedVisibility(shown, enter = fadeIn(tween(160)) + slideInVertically(tween(200)) { it / 2 }) {
            val c = if (x.error) deck.bad else deck.accent; val shape = RoundedCornerShape(12.dp)
            Row(Modifier.clip(shape).background(deck.card).border(1.dp, c.copy(alpha = 0.45f), shape).padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(if (x.error) Icons.Rounded.ErrorOutline else Icons.Rounded.CheckCircle, null, Modifier.size(18.dp), tint = c); Spacer(Modifier.width(10.dp)); Text(x.text, Modifier.weight(1f, fill = false)); Spacer(Modifier.width(4.dp)); IconBtn(Icons.Rounded.Close, "Dismiss", size = 26.dp) { t.items.remove(x) }
            }
        }
    } }
}
/** Voert een actie uit en meldt het resultaat. */
fun CoroutineScope.act(t: Toasts, done: String? = null, after: () -> Unit = {}, block: suspend () -> String?) = launch {
    try { val m = block(); (done ?: m)?.let { t.show(it) } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { t.error(e) }
    after()
}

// ---------- Pagina's ----------
/** Pijl terug in de kop; null = geen (hoofdpagina of computer). */
val LocalBack = staticCompositionLocalOf<(() -> Unit)?> { null }
val sidePadding: Dp @Composable get() = if (isPhone) 16.dp else 28.dp

@Composable
private fun PageTitle(title: String, subtitle: String?) = Column { Text(title, style = if (isPhone) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineMedium, maxLines = 1, overflow = TextOverflow.Ellipsis); if (!subtitle.isNullOrBlank()) Muted(subtitle, maxLines = if (isPhone) 2 else 1, style = if (isPhone) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium) }

/** Op een smal scherm komen brede knoppen onder de titel en krijgt [search] een eigen regel; een los pictogram blijft naast de titel. */
@Composable
fun PageHeader(title: String, subtitle: String? = null, search: (@Composable (Modifier) -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    val back = LocalBack.current
    if (!isPhone) { Row(Modifier.fillMaxWidth().padding(start = 28.dp, end = 22.dp, top = 20.dp, bottom = 14.dp).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f)) { PageTitle(title, subtitle) }; Spacer(Modifier.width(12.dp)); Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) { search?.invoke(Modifier.width(230.dp)); actions() } }; return }
    androidx.compose.ui.layout.Layout({
        Row(Modifier.padding(start = if (back != null) 4.dp else 16.dp, end = 8.dp).heightIn(min = 54.dp), verticalAlignment = Alignment.CenterVertically) { if (back != null) IconBtn(Icons.Rounded.ArrowBack, "Back", tint = deck.text, onClick = back); PageTitle(title, subtitle) }
        CompositionLocalProvider(LocalSideways provides true) { Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, content = actions) }
    }, Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 10.dp)) { m, c ->
        val w = c.maxWidth; val want = m[1].maxIntrinsicWidth(androidx.compose.ui.unit.Constraints.Infinity); val inline = want <= 118.dp.roundToPx() || m[0].maxIntrinsicWidth(androidx.compose.ui.unit.Constraints.Infinity) + want <= w; val loose = c.copy(minWidth = 0, minHeight = 0)
        val act = m[1].measure(loose.copy(maxWidth = if (inline) want else w)); val head = m[0].measure(loose.copy(maxWidth = if (inline) (w - act.width).coerceAtLeast(0) else w))
        val h = if (inline) maxOf(head.height, act.height) else head.height + act.height
        layout(w, h) { head.place(0, if (inline) (h - head.height) / 2 else 0); if (inline) act.place(w - act.width, (h - act.height) / 2) else act.place(0, head.height) }
    }
    search?.invoke(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp))
}
/** Tekst links met knoppen rechts; op een smal scherm staan de knoppen eronder. */
@Composable
fun WithActions(actions: @Composable RowScope.() -> Unit, content: @Composable RowScope.() -> Unit) = if (isPhone) Column { Row(verticalAlignment = Alignment.CenterVertically, content = content); Spacer(Modifier.height(14.dp)); Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically, content = actions) }
else Row(verticalAlignment = Alignment.CenterVertically) { Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, content = content); Spacer(Modifier.width(12.dp)); Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically, content = actions) }
/** Lange lijsten worden pas opgebouwd als je erheen scrolt; ook duizenden regels blijven zo vloeiend. */
@Composable
fun ScrollList(modifier: Modifier = Modifier, state: LazyListState = rememberLazyListState(), padding: PaddingValues = PaddingValues(start = sidePadding, end = sidePadding, bottom = 28.dp), gap: Dp = 12.dp, content: LazyListScope.() -> Unit) = Box(modifier.fillMaxSize()) {
    LazyColumn(Modifier.fillMaxSize(), state, padding, verticalArrangement = Arrangement.spacedBy(gap), content = content)
    ListScrollBar(state, Modifier.align(Alignment.CenterEnd))
}
@Composable
fun Page(title: String, subtitle: String? = null, actions: @Composable RowScope.() -> Unit = {}, header: @Composable ColumnScope.() -> Unit = {}, state: LazyListState = rememberLazyListState(), gap: Dp = 12.dp, search: (@Composable (Modifier) -> Unit)? = null, content: LazyListScope.() -> Unit) = Column(Modifier.fillMaxSize()) {
    PageHeader(title, subtitle, search, actions); Column(Modifier.padding(horizontal = sidePadding)) { header() }; ScrollList(Modifier.weight(1f), state, gap = gap, content = content)
}
/** Raster dat zich aan de breedte aanpast; elke rij is een apart lijstonderdeel. */
fun <T> LazyListScope.grid(items: List<T>, columns: Int, key: (T) -> Any, gap: Dp = 12.dp, cell: @Composable (T) -> Unit) {
    val rows = items.chunked(columns.coerceAtLeast(1))
    items(rows.size, key = { i -> "row:" + rows[i].joinToString("|") { key(it).toString() } }) { i ->
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(gap)) { rows[i].forEach { Box(Modifier.weight(1f).fillMaxHeight(), propagateMinConstraints = true) { cell(it) } }; repeat(columns - rows[i].size) { Spacer(Modifier.weight(1f)) } }
    }
}
fun columnsFor(width: Dp, min: Dp, gap: Dp = 12.dp): Int = ((width + gap) / (min + gap)).toInt().coerceAtLeast(1)

/** Regel in een tabelachtige lijst. */
@Composable
fun RowItem(modifier: Modifier = Modifier, selected: Boolean = false, onClick: (() -> Unit)? = null, onDouble: (() -> Unit)? = null, content: @Composable RowScope.() -> Unit) {
    val src = remember { MutableInteractionSource() }; val hover by src.hot()
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (selected) deck.accentSoft else if (hover) deck.cardHover else Color.Transparent).hoverable(src)
        .then(if (onClick != null) Modifier.clickable(src, null, onClick = onClick) else Modifier).padding(horizontal = 10.dp, vertical = if (isPhone) 10.dp else 7.dp), verticalAlignment = Alignment.CenterVertically, content = content)
}

@Composable fun Bar(percent: Double, modifier: Modifier = Modifier, color: Color = levelColor(percent), height: Dp = 7.dp) {
    val p by animateFloatAsState((percent / 100).toFloat().coerceIn(0f, 1f), tween(400))
    Box(modifier.fillMaxWidth().height(height).clip(CircleShape).background(deck.line)) { Box(Modifier.fillMaxWidth(p).fillMaxHeight().clip(CircleShape).background(color)) }
}
@Composable fun levelColor(percent: Double): Color = if (percent >= 90) deck.bad else if (percent >= 75) deck.warn else deck.accent

fun copyText(c: androidx.compose.ui.platform.ClipboardManager, text: String) = c.setText(AnnotatedString(text))

object Fmt {
    fun bytes(b: Long): String {
        if (b < 1024) return "$b B"
        val u = arrayOf("KB", "MB", "GB", "TB", "PB"); var v = b.toDouble(); var i = -1
        while (v >= 1024 && i < u.size - 1) { v /= 1024; i++ }
        return String.format(java.util.Locale.US, if (v >= 100) "%.0f" else "%.1f", v) + " " + u[i]
    }
    /** "6.066MiB", zoals Docker het schrijft, in dezelfde vorm als de rest: "6.1 MB". */
    fun docker(size: String): String { val (n, u, i) = Regex("([0-9.]+) ?([kKMGT]?)(i?)B").matchEntire(size.trim())?.destructured ?: return size; val v = n.toDoubleOrNull() ?: return size; return bytes((v * Math.pow(if (i.isEmpty()) 1000.0 else 1024.0, " KMGT".indexOf(u.uppercase().ifEmpty { " " }).toDouble())).toLong()) }
    fun rate(bps: Double) = bytes(bps.toLong()) + "/s"
    fun percent(p: Double) = "${Math.round(p)}%"
    fun uptime(s: Long): String { val d = s / 86400; val h = (s % 86400) / 3600; val m = (s % 3600) / 60; return if (d > 0) "$d days, $h h" else if (h > 0) "$h h, $m min" else "$m min" }
    fun ago(t: Long): String { val s = (System.currentTimeMillis() - t) / 1000; return when { t <= 0 -> "never"; s < 60 -> "just now"; s < 3600 -> "${s / 60} min ago"; s < 86400 -> "${s / 3600} h ago"; s < 172800 -> "yesterday"; else -> "${s / 86400} days ago" } }
    private val DATE = java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", java.util.Locale.ENGLISH); private val TIME = java.time.format.DateTimeFormatter.ofPattern("HH:mm")
    private fun at(t: Long) = java.time.Instant.ofEpochMilli(t).atZone(java.time.ZoneId.systemDefault())
    fun date(t: Long): String = if (t <= 0) "–" else at(t).format(DATE)
    fun time(t: Long): String = at(t).format(TIME)
}
