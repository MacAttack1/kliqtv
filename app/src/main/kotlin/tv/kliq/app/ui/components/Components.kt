package tv.kliq.app.ui.components

import tv.kliq.app.ui.util.tr
import kotlinx.coroutines.flow.drop
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreInterceptKeyBeforeSoftKeyboard
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import tv.kliq.app.ui.util.awaitFrame
import tv.kliq.app.ui.theme.Kliq
import tv.kliq.app.ui.theme.Shapes
import tv.kliq.app.ui.theme.Space

/** Secondary text colour, which flips with the surface when it takes focus. */
val LocalMutedColor = compositionLocalOf { Color.Unspecified }
val mutedColor: Color @Composable get() = LocalMutedColor.current.takeIf { it != Color.Unspecified } ?: Kliq.colors.muted

/**
 * The one interactive surface. Focus fills it with a light plate and marks its leading edge with the
 * brand's tick. No scaling or shadow, both of which cost frames on weak GPUs.
 */
@Composable
fun KSurface(
    onClick: () -> Unit, modifier: Modifier = Modifier, onLongClick: (() -> Unit)? = null, selected: Boolean = false, enabled: Boolean = true,
    shape: Shape = Shapes.medium, color: Color = Color.Transparent, contentColor: Color = Kliq.colors.text, tick: Boolean = true, role: Role = Role.Button, forceFocused: Boolean = false, memo: String? = null, outline: Boolean = false, content: @Composable BoxScope.() -> Unit,
) {
    val c = Kliq.colors
    val source = remember { MutableInteractionSource() }
    // Not collectIsFocusedAsState: focus given on a new screen's first frame arrives before it listens, and the highlight is lost.
    var hasFocus by remember { mutableStateOf(false) }; val focused = hasFocus || forceFocused
    val fill = if (focused) c.focus else if (selected && color == Color.Transparent) c.raised else color
    val foreground = if (focused) c.onFocus else if (enabled) contentColor else c.muted
    CompositionLocalProvider(LocalContentColor provides foreground, LocalMutedColor provides if (focused) c.onFocusMuted else if (color == c.accent) c.onAccent else c.muted) {
        Box(
            modifier.focusMemo(memo).onFocusChanged { hasFocus = it.isFocused }.clip(shape).background(fill)
                .drawWithContent { drawContent(); if (tick && (focused || selected)) tick(c.accent); if (outline && focused) drawOutline(shape.createOutline(size, layoutDirection, this), c.focus, style = androidx.compose.ui.graphics.drawscope.Stroke(6.dp.toPx())) }
                .semantics { this.role = role; if (selected) this.selected = true }
                .then(if (onLongClick != null) Modifier.onPreviewKeyEvent { if (it.key == Key.Menu && it.type == KeyEventType.KeyUp) { onLongClick(); true } else false } else Modifier)
                .then(if (enabled) Modifier.okKey(onLongClick, onClick) else Modifier)
                .combinedClickable(source, if (Kliq.form.isTv) null else androidx.compose.material3.ripple(), enabled = enabled, onLongClick = onLongClick, onClick = onClick),
            content = content,
        )
    }
}

/**
 * OK on a remote. A click needs the press to begin here: while OK is still held, a menu that has just opened gets the
 * repeats and the release, and must not take them for a click on its first line. Holding acts on Android's own long press.
 */
@Composable
private fun Modifier.okKey(onLong: (() -> Unit)?, onClick: () -> Unit): Modifier {
    val armed = remember { booleanArrayOf(false) }
    return onFocusChanged { if (!it.isFocused) armed[0] = false }.onPreviewKeyEvent { e ->
        if (e.key != Key.DirectionCenter && e.key != Key.Enter && e.key != Key.NumPadEnter) return@onPreviewKeyEvent false
        val n = e.nativeKeyEvent
        when {
            e.type == KeyEventType.KeyDown && n.repeatCount == 0 -> armed[0] = true
            e.type == KeyEventType.KeyDown && n.isLongPress && armed[0] && onLong != null -> { armed[0] = false; onLong() }
            e.type == KeyEventType.KeyUp && armed[0] -> { armed[0] = false; if (!n.isCanceled) onClick() }
        }
        true
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.tick(color: Color) {
    val w = 3.dp.toPx(); val inset = size.height * 0.24f
    drawRect(color, Offset(0f, inset), Size(w, size.height - inset * 2))
}

@Composable
fun KButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, primary: Boolean = false, enabled: Boolean = true, danger: Boolean = false, forceFocused: Boolean = false) {
    val c = Kliq.colors
    KSurface(onClick, modifier, enabled = enabled, tick = false, memo = text, forceFocused = forceFocused, color = if (primary && enabled) c.accent else c.raised, contentColor = if (primary) c.onAccent else if (danger) c.danger else c.text) {
        Row(Modifier.heightIn(min = if (Kliq.form.isTv) 40.dp else 48.dp).padding(horizontal = 18.dp, vertical = Space.s).align(Alignment.Center), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            if (icon != null) Icon(icon, null, Modifier.size(20.dp))
            Text(text, style = Kliq.type.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun KIconButton(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, selected: Boolean = false, size: Dp = if (Kliq.form.isTv) 40.dp else 48.dp, tint: Color = Color.Unspecified) {
    KSurface(onClick, modifier.size(size).semantics { contentDescription = label }, tick = false, selected = selected) {
        Icon(icon, null, Modifier.size(24.dp).align(Alignment.Center), tint = if (tint != Color.Unspecified && LocalContentColor.current != Kliq.colors.onFocus) tint else LocalContentColor.current)
    }
}

@Composable
fun KChip(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, onLongClick: (() -> Unit)? = null) {
    val c = Kliq.colors
    KSurface(onClick, modifier, memo = text, onLongClick = onLongClick, tick = false, shape = Shapes.small, color = if (selected) c.accent else c.raised, contentColor = if (selected) c.onAccent else c.text) {
        Row(Modifier.heightIn(min = 36.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (icon != null) Icon(icon, null, Modifier.size(18.dp))
            Text(text, style = Kliq.type.label, maxLines = 1)
        }
    }
}

/** A labelled row for settings and menus. */
@Composable
fun KRow(title: String, onClick: () -> Unit, modifier: Modifier = Modifier, detail: String? = null, icon: ImageVector? = null, value: String? = null, selected: Boolean = false, enabled: Boolean = true, onLongClick: (() -> Unit)? = null, danger: Boolean = false, trailing: @Composable (RowScope.() -> Unit)? = null) {
    KSurface(onClick, modifier.fillMaxWidth(), memo = title, onLongClick = onLongClick, selected = selected, enabled = enabled, contentColor = if (danger) Kliq.colors.danger else Kliq.colors.text) {
        Row(Modifier.heightIn(min = if (Kliq.form.isTv) 48.dp else 56.dp).padding(horizontal = Space.l, vertical = Space.s), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) { Icon(icon, null, Modifier.size(22.dp)); Spacer(Modifier.width(Space.l)) }
            Column(Modifier.weight(1f)) {
                Text(title, style = Kliq.type.item, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (detail != null) Text(detail, style = Kliq.type.small, color = mutedColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (value != null) { Spacer(Modifier.width(Space.m)); Text(value, style = Kliq.type.label, color = mutedColor, maxLines = 1) }
            if (trailing != null) { Spacer(Modifier.width(Space.m)); trailing() }
        }
    }
}

@Composable
fun KSwitchRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, detail: String? = null, enabled: Boolean = true) =
    KRow(title, { onChange(!checked) }, modifier.semantics { role = Role.Switch }, detail = detail, value = if (checked) tr("On") else tr("Off"), enabled = enabled) { SwitchMark(checked) }

@Composable
private fun SwitchMark(on: Boolean) {
    val c = Kliq.colors
    Box(Modifier.size(40.dp, 22.dp).clip(Shapes.medium).background(if (on) c.accent else c.line).padding(3.dp)) {
        Box(Modifier.size(16.dp).align(if (on) Alignment.CenterEnd else Alignment.CenterStart).clip(Shapes.small).background(if (on) c.onAccent else c.muted))
    }
}

@Composable
fun KCheckMark(checked: Boolean) {
    val c = Kliq.colors
    Box(Modifier.size(24.dp).clip(Shapes.small).background(if (checked) c.accent else Color.Transparent).border(1.5.dp, if (checked) c.accent else mutedColor, Shapes.small), Alignment.Center) {
        if (checked) Icon(KIcons.Check, null, Modifier.size(18.dp), tint = c.onAccent)
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) = Text(text, modifier.semantics { heading() }, style = Kliq.type.heading)

@Composable
fun ProgressLine(fraction: Float, modifier: Modifier = Modifier, height: Dp = 3.dp) {
    val c = Kliq.colors; val base = LocalContentColor.current.copy(alpha = 0.18f)
    Box(modifier.drawWithContent {
        val h = height.toPx(); val y = (size.height - h) / 2
        drawRect(base, Offset(0f, y), Size(size.width, h))
        drawRect(c.accent, Offset(0f, y), Size(size.width * fraction.coerceIn(0f, 1f), h))
    }.heightIn(min = height))
}

@Composable
fun Loading(modifier: Modifier = Modifier, label: String? = null) = Column(modifier, Arrangement.spacedBy(Space.m, Alignment.CenterVertically), Alignment.CenterHorizontally) {
    CircularProgressIndicator(Modifier.size(32.dp), color = Kliq.colors.accent, strokeWidth = 3.dp)
    if (label != null) Text(label, style = Kliq.type.body, color = Kliq.colors.muted)
}

/** Empty and error states: what happened, then the action that moves things on. */
@Composable
fun Notice(title: String, body: String, modifier: Modifier = Modifier, icon: ImageVector? = null, actions: @Composable (RowScope.() -> Unit)? = null) =
    Column(modifier.widthIn(max = 460.dp).padding(Space.xl), Arrangement.spacedBy(Space.s, Alignment.CenterVertically), Alignment.Start) {
        if (icon != null) Icon(icon, null, Modifier.size(32.dp), tint = Kliq.colors.accentText)
        Text(title, style = Kliq.type.title)
        Text(body, style = Kliq.type.body, color = Kliq.colors.muted)
        if (actions != null) Row(Modifier.padding(top = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.s), content = actions)
    }

@Composable
fun InlineError(text: String, modifier: Modifier = Modifier) = Row(modifier.clip(Shapes.medium).background(Kliq.colors.raised).padding(Space.m), horizontalArrangement = Arrangement.spacedBy(Space.m)) {
    Icon(KIcons.Warning, null, Modifier.size(20.dp), tint = Kliq.colors.danger)
    Text(text, style = Kliq.type.body)
}

/**
 * Text entry for touch and remote. With a remote, focus only highlights the field, and OK opens the
 * keyboard. Otherwise simply passing over a field would throw the keyboard up.
 */
@Composable
fun KTextField(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier, hint: String = "", password: Boolean = false, keyboard: KeyboardType = KeyboardType.Text, imeAction: ImeAction = ImeAction.Next, leading: ImageVector? = null, onDone: () -> Unit = {}) {
    val c = Kliq.colors; val tv = Kliq.form.isTv
    var editing by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }; var entered by remember { mutableStateOf(false) }
    val inner = remember { FocusRequester() }; val outer = remember { FocusRequester() }
    val ime = LocalSoftwareKeyboardController.current; val focus = LocalFocusManager.current
    // The field owns its text. Passing each letter through recomposition drops letters typed faster than a slow TV draws.
    val state = rememberTextFieldState(value); val echoes = remember { ArrayDeque<String>() }; val change by rememberUpdatedState(onChange)
    LaunchedEffect(state) { snapshotFlow { state.text.toString() }.drop(1).collect { echoes.addLast(it); change(it) } }
    LaunchedEffect(value) { if (value in echoes) while (echoes.removeFirst() != value) Unit else if (value != state.text.toString()) state.setTextAndPlaceCursorAtEnd(value) }
    Column(modifier, Arrangement.spacedBy(6.dp)) {
        if (label.isNotEmpty()) Text(label, style = Kliq.type.label, color = c.muted)
        val field: @Composable (Modifier) -> Unit = { m ->
            val m2 = m.fillMaxWidth().semantics { contentDescription = label.ifEmpty { hint } }; val style = Kliq.type.item.copy(color = c.text); val cursor = SolidColor(c.accentText)
            val options = KeyboardOptions(autoCorrectEnabled = false, keyboardType = if (password) KeyboardType.Password else keyboard, imeAction = imeAction)
            val action = KeyboardActionHandler { if (tv) { editing = false; ime?.hide(); outer.requestFocus() }; if (imeAction == ImeAction.Next && !tv) focus.moveFocus(androidx.compose.ui.focus.FocusDirection.Down) else if (imeAction != ImeAction.Next) { ime?.hide(); onDone() } }
            val decor = TextFieldDecorator { box -> Row(verticalAlignment = Alignment.CenterVertically) { if (leading != null) { Icon(leading, null, Modifier.size(20.dp), tint = c.muted); Spacer(Modifier.width(Space.m)) }; Box(Modifier.weight(1f)) { if (state.text.isEmpty()) Text(hint, style = Kliq.type.item, color = c.muted, maxLines = 1); box() } } }
            if (password) BasicSecureTextField(state, m2, textStyle = style, cursorBrush = cursor, keyboardOptions = options, onKeyboardAction = action, decorator = decor)
            else BasicTextField(state, m2, textStyle = style, cursorBrush = cursor, keyboardOptions = options, onKeyboardAction = action, lineLimits = TextFieldLineLimits.SingleLine, decorator = decor)
        }
        val frame = Modifier.fillMaxWidth().clip(Shapes.medium).background(c.surface).border(if (focused || editing) 2.dp else 1.dp, if (focused || editing) c.accentText else c.line, Shapes.medium)
        if (tv) Box(
            frame.focusRequester(outer).onFocusChanged { focused = it.isFocused }
                .combinedClickable(remember { MutableInteractionSource() }, null, onClick = { editing = true }).padding(horizontal = Space.l, vertical = 13.dp),
        ) {
            // While not editing the inner field cannot take focus, so the D-pad moves past it.
            // Back ends editing even while a keyboard is up, where only the "before keyboard" event still reaches the app.
            fun back(e: androidx.compose.ui.input.key.KeyEvent): Boolean { if (e.key != Key.Back || !editing) return false; if (e.type == KeyEventType.KeyUp) { ime?.hide(); outer.requestFocus() }; return true }
            field(
                Modifier.focusRequester(inner).then(if (editing) Modifier else Modifier.focusProperties { canFocus = false })
                    .onFocusChanged { if (it.isFocused) entered = true else if (entered) { entered = false; editing = false } }
                    .onPreInterceptKeyBeforeSoftKeyboard(::back).onPreviewKeyEvent(::back),
            )
            LaunchedEffect(editing) { if (editing) { awaitFrame(); inner.requestFocus(); ime?.show() } }
        } else Box(frame.onFocusChanged { focused = it.hasFocus }.padding(horizontal = Space.l, vertical = 15.dp)) { field(Modifier) }
    }
}


/** A side panel on TV and a bottom sheet on touch screens. Takes focus when it opens and gives it back. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KSheet(onDismiss: () -> Unit, title: String, scroll: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    val c = Kliq.colors
    if (Kliq.form.isTv) Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false)) {
        val first = remember { FocusRequester() }
        Box(Modifier.fillMaxHeight().fillMaxWidth(), Alignment.CenterEnd) {
            Column(Modifier.width(400.dp).fillMaxHeight().background(c.surface).padding(Space.l).focusRequester(first).focusGroup().then(if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier)) {
                Text(title, Modifier.padding(Space.l, Space.s, Space.l, Space.m).semantics { heading() }, style = Kliq.type.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                CompositionLocalProvider(LocalContentColor provides c.text) { content() }
            }
        }
        LaunchedEffect(Unit) { awaitFrame(); runCatching { first.requestFocus() } }
    } else ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = c.surface, contentColor = c.text) {
        Column((if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier).padding(horizontal = Space.s).navigationBarsPadding().imePadding().padding(bottom = Space.l)) {
            Text(title, Modifier.padding(Space.l, 0.dp, Space.l, Space.m).semantics { heading() }, style = Kliq.type.title)
            content()
        }
    }
}

@Composable
fun KDialog(onDismiss: () -> Unit, title: String, body: String? = null, confirm: String, onConfirm: () -> Unit, danger: Boolean = false, confirmEnabled: Boolean = true, content: @Composable (ColumnScope.() -> Unit)? = null) {
    val c = Kliq.colors
    Dialog(onDismiss) {
        val first = remember { FocusRequester() }
        Column(Modifier.widthIn(max = 440.dp).clip(Shapes.large).background(c.surface).padding(Space.xl).focusRequester(first).focusGroup(), Arrangement.spacedBy(Space.m)) {
            CompositionLocalProvider(LocalContentColor provides c.text) {
                Text(title, style = Kliq.type.title)
                if (body != null) Text(body, style = Kliq.type.body, color = c.muted)
                content?.invoke(this)
                Row(Modifier.align(Alignment.End).padding(top = Space.s), Arrangement.spacedBy(Space.s)) { KButton(tr("Cancel"), onDismiss); KButton(confirm, onConfirm, primary = !danger, danger = danger, enabled = confirmEnabled) }
            }
        }
        if (Kliq.form.isTv) LaunchedEffect(Unit) { awaitFrame(); runCatching { first.requestFocus() } }
    }
}

/** The brand mark: a tuner's tick and the arms of a K. */
@Composable
fun KliqMark(size: Dp, modifier: Modifier = Modifier) {
    val c = Kliq.colors
    androidx.compose.foundation.Canvas(modifier.size(size)) {
        val u = this.size.width / 40f
        drawRoundRect(c.accent, Offset(4 * u, 2 * u), Size(8 * u, 36 * u), androidx.compose.ui.geometry.CornerRadius(2 * u))
        val arms = androidx.compose.ui.graphics.Path().apply { moveTo(35 * u, 2 * u); lineTo(24.5f * u, 2 * u); lineTo(14.5f * u, 20 * u); lineTo(24.5f * u, 38 * u); lineTo(35 * u, 38 * u); lineTo(25 * u, 20 * u); close() }
        drawPath(arms, c.text)
    }
}

/** The mark stands in for the K, so the name reads as one word. */
@Composable
fun Wordmark(modifier: Modifier = Modifier, height: Dp = 28.dp) {
    val size = with(androidx.compose.ui.platform.LocalDensity.current) { (height * (0.9f / 0.686f)).toSp() }
    Row(modifier.clearAndSetSemantics { contentDescription = "KLIQ TV" }) {
        // The mark carries its own side bearing. Pull it back so the bar lines up with text below.
        KliqMark(height, Modifier.offset(x = height * -0.1f).alignBy { (it.measuredHeight * 0.95f).toInt() })
        Text("LIQ TV", Modifier.alignByBaseline(), style = Kliq.type.display.copy(fontSize = size, lineHeight = size), maxLines = 1, softWrap = false)
    }
}

val ScreenPadding: PaddingValues @Composable get() = if (Kliq.form.isTv) PaddingValues(start = Space.xl, end = 32.dp, top = 28.dp, bottom = 28.dp) else PaddingValues(horizontal = Space.l)
