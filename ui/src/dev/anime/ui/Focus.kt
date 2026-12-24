package dev.anime.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.relocation.BringIntoViewResponder
import androidx.compose.foundation.relocation.bringIntoViewResponder
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

internal val LocalTv = staticCompositionLocalOf { false }

internal val LocalFocusMemory = staticCompositionLocalOf<FocusMemory?> { null }

internal val Key.isConfirm: Boolean
    get() = this == Key.DirectionCenter || this == Key.Enter || this == Key.NumPadEnter

internal class FocusMemory {
    val items = HashMap<String, FocusRequester>()
    var last: String? = null
    var first: String? = null

    fun target(): FocusRequester? = items[last] ?: items[first]
}

@Composable
internal fun Modifier.remembersFocus(key: String, first: Boolean = false): Modifier {
    val memory = LocalFocusMemory.current
    if (memory == null || !LocalTv.current) return this
    val requester = remember(key) { FocusRequester() }
    DisposableEffect(memory, key, first) {
        memory.items[key] = requester
        if (first) memory.first = key
        onDispose { if (memory.items[key] === requester) memory.items.remove(key) }
    }
    return focusRequester(requester).onFocusChanged { if (it.hasFocus) memory.last = key }
}

@Composable
internal fun Modifier.grabFocus(enabled: Boolean = true): Modifier {
    if (!LocalTv.current) return this
    val requester = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(enabled) {
        var attempts = 0
        while (enabled && !focused && attempts++ < 20) {
            withFrameNanos {}
            runCatching { requester.requestFocus() }
        }
    }
    return focusRequester(requester).onFocusChanged { focused = it.hasFocus }
}

/** Keeps the remote inside a group: only [exits] lead out, and coming in lands on [enter]. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun Modifier.focusZone(exits: List<FocusDirection>, enter: () -> FocusRequester? = { null }): Modifier {
    if (!LocalTv.current) return this
    val arrows = listOf(FocusDirection.Up, FocusDirection.Down, FocusDirection.Left, FocusDirection.Right)
    return focusProperties {
        this.enter = { enter() ?: FocusRequester.Default }
        this.exit = { if (it in arrows && it !in exits) FocusRequester.Cancel else FocusRequester.Default }
    }.focusGroup()
}

@Composable
internal fun Modifier.focusFrame(shape: Shape): Modifier {
    var focused by remember { mutableStateOf(false) }
    val shown = focused && LocalKeyboardUse.current
    return onFocusChanged { focused = it.hasFocus }.then(
        if (shown) {
            Modifier.border(3.dp, Palette.Ink, shape).border(5.dp, Color.Black, shape).background(Palette.Strong, shape)
        } else {
            Modifier
        },
    )
}

/** Scrolls [above] into view together with the focused child, so a banner is not cut off by its own buttons. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Modifier.revealsAbove(above: Dp): Modifier {
    if (!LocalTv.current) return this
    val extra = with(LocalDensity.current) { above.toPx() }
    val responder = remember(extra) {
        object : BringIntoViewResponder {
            override fun calculateRectForParent(localRect: Rect): Rect = localRect.copy(top = localRect.top - extra)
            override suspend fun bringChildIntoView(localRect: () -> Rect?) = Unit
        }
    }
    return bringIntoViewResponder(responder)
}

/** Moves focus into the screen: the remembered item first, then the screen's main action, then anything focusable. */
internal suspend fun FocusMemory.settle(content: FocusRequester, settled: () -> Boolean) {
    repeat(2) { withFrameNanos {} }
    repeat(60) { attempt ->
        if (settled()) return
        val target = items[last]
            ?: items[first].takeIf { last == null || attempt >= 6 }
            ?: content.takeIf { attempt >= 12 }
        if (target != null) {
            runCatching { target.requestFocus() }
            withFrameNanos {}
            if (settled()) return
        }
        delay(50)
    }
}
