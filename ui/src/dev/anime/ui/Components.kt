package dev.anime.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActionScope
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.launch

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Modifier.pressable(
    shape: Shape,
    label: String? = null,
    role: Role? = Role.Button,
    inset: Boolean = false,
    framed: Boolean = true,
    interaction: MutableInteractionSource = remember { MutableInteractionSource() },
    longClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
): Modifier {
    val tv = LocalTv.current
    val hold = remember { KeyHold() }
    return clip(shape)
        .then(if (tv && onLongClick != null) Modifier.onPreviewKeyEvent { hold.track(it, onLongClick) } else Modifier)
        .then(if (framed) Modifier.focusFrame(shape) else Modifier)
        .combinedClickable(
            interactionSource = interaction,
            indication = LocalIndication.current,
            onClickLabel = label,
            role = role,
            onLongClickLabel = longClickLabel,
            onLongClick = onLongClick,
            onClick = { if (tv && onLongClick != null && hold.wasLong()) onLongClick() else onClick() },
        )
        .then(if (inset && tv) Modifier.padding(8.dp) else Modifier)
}

/** Turns a held OK press, or the menu key, into a long click. Compose 1.7 only does that for touch. */
private class KeyHold {
    private var downAt = 0L
    private var long = false

    fun track(event: KeyEvent, onLongClick: () -> Unit): Boolean {
        val down = event.type == KeyEventType.KeyDown
        when {
            event.key == Key.Menu -> {
                if (down) onLongClick()
                return true
            }
            !event.key.isConfirm -> Unit
            down && downAt == 0L -> {
                downAt = System.currentTimeMillis()
                long = false
            }
            !down -> {
                long = downAt > 0 && System.currentTimeMillis() - downAt >= 500
                downAt = 0L
            }
        }
        return false
    }

    fun wasLong(): Boolean = long.also { long = false }
}

internal fun Modifier.bleed(horizontal: Dp): Modifier = layout { measurable, constraints ->
    val extra = horizontal.roundToPx()
    val width = constraints.maxWidth + extra * 2
    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-extra, 0) }
}

internal enum class ButtonKind { Primary, Secondary, Danger, Quiet }

@Composable
internal fun AppButton(
    text: String,
    modifier: Modifier = Modifier,
    kind: ButtonKind = ButtonKind.Secondary,
    icon: ImageVector? = null,
    large: Boolean = false,
    onClick: () -> Unit,
) {
    val content = when (kind) {
        ButtonKind.Primary -> Color.Black
        ButtonKind.Danger -> Palette.Danger
        else -> Palette.Ink
    }
    val container = when (kind) {
        ButtonKind.Primary -> Palette.Ink
        ButtonKind.Secondary -> Palette.Raised
        ButtonKind.Danger -> Palette.DangerSurface
        ButtonKind.Quiet -> Color.Transparent
    }
    Row(
        modifier.heightIn(min = if (large) 48.dp else 40.dp)
            .pressable(Shapes.Pill, onClick = onClick)
            .background(container)
            .padding(horizontal = if (large) 22.dp else 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(if (large) 20.dp else 18.dp), tint = content)
        Text(text, color = content, style = type.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun AppIconButton(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    active: Boolean = false,
    container: Color = Palette.Raised,
    tint: Color = Palette.Ink,
    onClick: () -> Unit,
) {
    Box(
        modifier.size(size)
            .pressable(Shapes.Pill, onClick = onClick)
            .background(if (active) Palette.Ink else container),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, Modifier.size(20.dp), tint = if (active) Color.Black else tint)
    }
}

@Composable
internal fun Chip(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    excluded: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        modifier.heightIn(min = 36.dp)
            .semantics {
                this.selected = selected
                if (excluded) contentDescription = "$text, excluded"
            }
            .pressable(Shapes.Pill, onClick = onClick)
            .background(
                when {
                    excluded -> Palette.DangerSurface
                    selected -> Palette.Ink
                    else -> Palette.Raised
                },
            )
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = when {
                excluded -> Palette.Danger
                selected -> Color.Black
                else -> Palette.Soft
            },
            style = type.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <T> ChipChoice(
    options: List<Pair<T, String>>,
    selected: T,
    modifier: Modifier = Modifier,
    onSelect: (T) -> Unit,
) {
    ChipFlow(modifier) {
        options.forEach { (value, text) -> Chip(text, selected = value == selected) { onSelect(value) } }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChipFlow(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    FlowRow(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}

@Composable
internal fun AppTextField(
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    fieldModifier: Modifier = Modifier,
    height: Dp = 44.dp,
    icon: ImageVector? = null,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Default,
) {
    val tv = LocalTv.current
    var editing by remember { mutableStateOf(!tv) }
    var submitted by remember { mutableStateOf(false) }
    if (!editing) {
        Row(
            modifier.height(height)
                .grabFocus(submitted)
                .pressable(Shapes.Pill, label = "Edit") { editing = true }
                .background(Palette.Raised)
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) Icon(icon, null, Modifier.size(18.dp), tint = Palette.Muted)
            Text(
                value.ifEmpty { placeholder },
                color = if (value.isEmpty()) Palette.Muted else Palette.Ink,
                style = type.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        return
    }
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    var entered by remember { mutableStateOf(false) }
    val submit: KeyboardActionScope.() -> Unit = {
        defaultKeyboardAction(ImeAction.Done)
        if (tv) {
            submitted = true
            editing = false
        }
    }
    val leaveOnBlur = if (!tv) Modifier else Modifier.grabFocus().onFocusChanged {
        if (entered && !it.hasFocus) {
            submitted = false
            editing = false
        }
        entered = it.hasFocus
    }
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        interactionSource = interaction,
        textStyle = type.bodyLarge.copy(color = Palette.Ink),
        cursorBrush = SolidColor(Palette.Ink),
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = imeAction),
        keyboardActions = KeyboardActions(onDone = submit, onSearch = submit),
        modifier = modifier.then(fieldModifier).then(leaveOnBlur),
        decorationBox = { field ->
            Row(
                Modifier.height(height)
                    .clip(Shapes.Pill)
                    .background(Palette.Raised)
                    .border(1.dp, if (focused) Palette.Muted else Palette.Line, Shapes.Pill)
                    .padding(start = 16.dp, end = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (icon != null) Icon(icon, null, Modifier.size(18.dp), tint = Palette.Muted)
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) Text(placeholder, color = Palette.Muted, style = type.bodyLarge, maxLines = 1)
                    field()
                }
                if (value.isNotEmpty()) {
                    AppIconButton(AppIcons.Close, "Clear", size = 36.dp, container = Color.Transparent, tint = Palette.Muted) {
                        onValueChange("")
                    }
                }
            }
        },
    )
}

@Composable
internal fun ProgressLine(fraction: Float, modifier: Modifier = Modifier, height: Dp = 3.dp) {
    Box(modifier.fillMaxWidth().height(height).clip(Shapes.Pill).background(Color.White.copy(alpha = 0.22f))) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(height).background(Palette.Ink))
    }
}

@Composable
internal fun Spinner(modifier: Modifier = Modifier, size: Dp = 32.dp) {
    CircularProgressIndicator(
        modifier.size(size),
        color = Palette.Ink,
        trackColor = Color.White.copy(alpha = 0.18f),
        strokeWidth = 2.5.dp,
    )
}

@Composable
internal fun ScoreBadge(score: Double?, modifier: Modifier = Modifier) {
    val value = score?.takeIf { it > 0 }?.toInt() ?: return
    Row(
        modifier.clip(Shapes.Pill)
            .background(Color.Black.copy(alpha = 0.72f))
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .semantics(mergeDescendants = true) { contentDescription = "Rated $value percent" },
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(AppIcons.Star, null, Modifier.size(10.dp), tint = Palette.Ink)
        Text(value.toString(), color = Palette.Ink, style = type.labelSmall)
    }
}

@Composable
internal fun Tag(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        color = Color.Black,
        style = type.labelSmall,
        modifier = modifier.clip(Shapes.Pill).background(Palette.Ink).padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

@Composable
internal fun Poster(deps: Deps, url: String?, modifier: Modifier, shape: Shape = Shapes.Image) {
    deps.images.Image(url, modifier.clip(shape).background(Palette.Raised), ContentScale.Crop)
}

@Composable
internal fun ScreenTitle(title: String, modifier: Modifier = Modifier, detail: String? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 44.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Palette.Ink, style = type.headlineMedium)
            if (detail != null) Text(detail, color = Palette.Muted, style = type.bodySmall, modifier = Modifier.padding(top = 2.dp))
        }
        actions()
    }
}

@Composable
internal fun EmptyState(
    title: String,
    modifier: Modifier = Modifier,
    body: String? = null,
    icon: ImageVector? = null,
    action: String? = null,
    onAction: () -> Unit = {},
) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (icon != null) {
            Box(
                Modifier.padding(bottom = 20.dp).size(64.dp).clip(Shapes.Pill).background(Palette.Raised),
                contentAlignment = Alignment.Center,
            ) { Icon(icon, null, Modifier.size(26.dp), tint = Palette.Soft) }
        }
        Text(title, color = Palette.Ink, style = type.titleLarge, textAlign = TextAlign.Center)
        if (body != null) {
            Text(
                body,
                color = Palette.Muted,
                style = type.bodyMedium,
                textAlign = TextAlign.Center,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 6.dp).widthIn(max = 420.dp),
            )
        }
        if (action != null) AppButton(action, Modifier.padding(top = 20.dp).grabFocus(), ButtonKind.Primary, onClick = onAction)
    }
}

@Composable
internal fun AppDialog(
    title: String,
    onDismiss: () -> Unit,
    maxWidth: Dp = 440.dp,
    actions: @Composable RowScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val step = with(LocalDensity.current) { 96.dp.toPx() }
    val scrollByKey = Modifier.onPreviewKeyEvent { event ->
        val delta = when (event.key) {
            Key.DirectionDown -> step
            Key.DirectionUp -> -step
            else -> return@onPreviewKeyEvent false
        }
        if (event.type == KeyEventType.KeyDown) scope.launch { scroll.animateScrollBy(delta) }
        true
    }
    DialogPanel(title, onDismiss, maxWidth) {
        Column(Modifier.weight(1f, fill = false).padding(top = 8.dp).verticalScroll(scroll), content = content)
        Row(
            Modifier.then(scrollByKey).fillMaxWidth().padding(top = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            content = actions,
        )
    }
}

@Composable
private fun DialogPanel(title: String, onDismiss: () -> Unit, maxWidth: Dp, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = Shapes.Panel,
            color = Palette.Surface,
            border = BorderStroke(1.dp, Palette.Line),
            modifier = Modifier.widthIn(max = maxWidth).fillMaxWidth(),
        ) {
            Column(Modifier.padding(24.dp)) {
                Text(title, color = Palette.Ink, style = type.titleLarge)
                content()
            }
        }
    }
}

internal class Option(val label: String, val icon: ImageVector, val danger: Boolean = false, val run: () -> Unit)

/** Everything a card can do, for remotes that cannot reach buttons inside a card. */
@Composable
internal fun OptionsDialog(title: String, options: List<Option>, onDismiss: () -> Unit) {
    DialogPanel(title, onDismiss, 380.dp) {
        Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEachIndexed { index, option ->
                AppButton(
                    option.label,
                    Modifier.fillMaxWidth().then(if (index == 0) Modifier.grabFocus() else Modifier),
                    if (option.danger) ButtonKind.Danger else ButtonKind.Secondary,
                    option.icon,
                    large = true,
                ) {
                    onDismiss()
                    option.run()
                }
            }
        }
    }
}

@Composable
internal fun ConfirmDialog(title: String, body: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AppDialog(
        title = title,
        onDismiss = onDismiss,
        actions = {
            AppButton("Cancel", Modifier.grabFocus(), ButtonKind.Quiet, onClick = onDismiss)
            AppButton(confirm, kind = ButtonKind.Danger) {
                onConfirm()
                onDismiss()
            }
        },
    ) {
        Text(body, color = Palette.Soft, style = type.bodyMedium)
    }
}

@Composable
internal fun AppMenu(expanded: Boolean, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        shape = Shapes.Card,
        containerColor = Palette.Raised,
        border = BorderStroke(1.dp, Palette.Strong),
        modifier = Modifier.widthIn(min = 200.dp),
        content = content,
    )
}

@Composable
internal fun MenuOption(text: String, selected: Boolean, grab: Boolean = selected, onClick: () -> Unit) {
    val opensHere = remember { grab }
    DropdownMenuItem(
        modifier = Modifier.then(if (opensHere) Modifier.grabFocus() else Modifier).focusFrame(Shapes.Image),
        text = { Text(text, color = if (selected) Palette.Ink else Palette.Soft, style = type.titleSmall) },
        trailingIcon = { if (selected) Icon(AppIcons.Check, "Selected", Modifier.size(16.dp), tint = Palette.Ink) },
        contentPadding = PaddingValues(horizontal = 16.dp),
        onClick = onClick,
    )
}

@Composable
internal fun MenuNote(text: String) {
    Text(
        text,
        color = Palette.Muted,
        style = type.labelMedium,
        modifier = Modifier.widthIn(max = 260.dp).padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
internal fun <T> SortMenu(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val label = options.firstOrNull { it.first == selected }?.second.orEmpty()
    Box {
        if (LocalWide.current) {
            AppButton(label, icon = AppIcons.Sort) { open = true }
        } else {
            AppIconButton(AppIcons.Sort, "Sort: $label", active = selected != options.first().first) { open = true }
        }
        AppMenu(open, { open = false }) {
            options.forEach { (value, text) ->
                MenuOption(text, value == selected) {
                    open = false
                    onSelect(value)
                }
            }
        }
    }
}

@Composable
internal fun Strip(modifier: Modifier = Modifier, spacing: Dp = 12.dp, content: LazyListScope.() -> Unit) {
    val state = rememberLazyListState()
    val scope = rememberCoroutineScope()
    fun page(direction: Int) {
        scope.launch {
            val target = state.firstVisibleItemIndex + direction * (state.layoutInfo.visibleItemsInfo.size - 1).coerceAtLeast(1)
            state.animateScrollToItem(target.coerceAtLeast(0))
        }
    }
    Box(modifier.fillMaxWidth()) {
        LazyRow(
            state = state,
            modifier = Modifier.fillMaxWidth().scrollFades(state),
            horizontalArrangement = Arrangement.spacedBy(spacing),
            content = content,
        )
        if (LocalWide.current && !LocalTv.current) {
            if (state.canScrollBackward) StripArrow(AppIcons.ChevronLeft, "Previous", Alignment.CenterStart, -14) { page(-1) }
            if (state.canScrollForward) StripArrow(AppIcons.ChevronRight, "Next", Alignment.CenterEnd, 14) { page(1) }
        }
    }
}

@Composable
private fun BoxScope.StripArrow(icon: ImageVector, label: String, alignment: Alignment, shift: Int, onClick: () -> Unit) {
    AppIconButton(
        icon,
        label,
        Modifier.align(alignment).offset(x = shift.dp),
        size = 40.dp,
        container = Palette.Strong,
        onClick = onClick,
    )
}

private fun Modifier.scrollFades(state: LazyListState): Modifier = this
    .graphicsLayer {
        compositingStrategy =
            if (state.canScrollBackward || state.canScrollForward) CompositingStrategy.Offscreen else CompositingStrategy.Auto
    }
    .drawWithContent {
        drawContent()
        val left = state.canScrollBackward
        val right = state.canScrollForward
        if (!left && !right) return@drawWithContent
        val edge = (32.dp.toPx() / size.width).coerceIn(0.02f, 0.35f)
        drawRect(
            Brush.horizontalGradient(
                0f to if (left) Color.Transparent else Color.Black,
                edge to Color.Black,
                1f - edge to Color.Black,
                1f to if (right) Color.Transparent else Color.Black,
            ),
            blendMode = BlendMode.DstIn,
        )
    }

@Composable
internal fun Scrim(modifier: Modifier = Modifier, vararg stops: Pair<Float, Float>) {
    Box(
        modifier.fillMaxSize().background(
            Brush.verticalGradient(*stops.map { (at, alpha) -> at to Color.Black.copy(alpha = alpha) }.toTypedArray()),
        ),
    )
}

@Composable
internal fun Skeleton(modifier: Modifier, shape: Shape = Shapes.Image) {
    val pulse by rememberInfiniteTransition().animateFloat(
        initialValue = 0.45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Reverse),
    )
    Box(modifier.graphicsLayer { alpha = pulse }.clip(shape).background(Palette.Raised))
}
