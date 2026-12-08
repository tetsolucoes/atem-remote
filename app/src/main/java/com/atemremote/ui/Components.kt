package com.atemremote.ui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.atemremote.atem.MeState
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

object Panel {
    val Bg = Color(0xFF0E0F11)
    val Surface = Color(0xFF17191D)
    val ButtonOff = Color(0xFF24272D)
    val Text = Color(0xFFE6E8EC)
    val TextDim = Color(0xFF9EA3AC)
    val Red = Color(0xFFE5322D)
    val Green = Color(0xFF2DB84D)
    val Amber = Color(0xFFF2A81D)
    val White = Color(0xFFEDEFF2)
    val Blue = Color(0xFF3B82F6)
}

/**
 * Botão de painel estilo hardware.
 * Dispara no TOQUE (pressionar), não ao soltar — essencial para cortes no tempo certo.
 * Com [requireLongPress], só dispara após toque longo (proteção).
 */
@Composable
fun PanelButton(
    text: String,
    litColor: Color,
    lit: Boolean,
    modifier: Modifier = Modifier,
    sub: String? = null,
    blink: Boolean = false,
    requireLongPress: Boolean = false,
    enabled: Boolean = true,
    textSize: TextUnit = 16.sp,
    indicators: List<Color> = emptyList(),
    onPress: () -> Unit,
) {
    val view = LocalView.current
    val action by rememberUpdatedState(onPress)
    var pressed by remember { mutableStateOf(false) }

    val alpha = if (blink) {
        val t = rememberInfiniteTransition(label = "blink")
        t.animateFloat(
            initialValue = 1f, targetValue = 0.3f,
            animationSpec = infiniteRepeatable(tween(380), RepeatMode.Reverse),
            label = "blinkAlpha",
        ).value
    } else 1f

    val shape = RoundedCornerShape(8.dp)
    val bg = when {
        !enabled -> Panel.ButtonOff.copy(alpha = 0.4f)
        lit -> litColor.copy(alpha = alpha)
        else -> litColor.copy(alpha = 0.10f).compositeOver(Panel.ButtonOff)
    }
    val fg = when {
        !enabled -> Panel.TextDim.copy(alpha = 0.4f)
        lit && litColor == Panel.White -> Color.Black
        lit -> Color.White
        else -> Panel.TextDim
    }
    val borderColor = when {
        pressed -> Color.White
        lit -> litColor
        else -> litColor.copy(alpha = 0.30f)
    }

    Box(
        modifier
            .clip(shape)
            .background(bg)
            .border(if (pressed) 2.dp else 1.dp, borderColor, shape)
            .pointerInput(enabled, requireLongPress) {
                if (!enabled) return@pointerInput
                val longPress: ((Offset) -> Unit)? = if (requireLongPress) {
                    { _: Offset ->
                        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        action()
                    }
                } else null
                detectTapGestures(
                    onPress = {
                        pressed = true
                        if (!requireLongPress) {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            action()
                        }
                        tryAwaitRelease()
                        pressed = false
                    },
                    onLongPress = longPress,
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text, color = fg, fontSize = textSize, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Clip,
            )
            if (!sub.isNullOrBlank()) {
                Text(
                    sub, color = fg.copy(alpha = 0.75f), fontSize = 10.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 3.dp),
                )
            }
        }
        if (indicators.isNotEmpty()) {
            Row(
                Modifier.align(Alignment.TopEnd).padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                indicators.forEach { c -> Box(Modifier.size(7.dp).clip(CircleShape).background(c)) }
            }
        }
    }
}

/**
 * T-bar vertical. A alavanca fica no fim do último curso (como no hardware):
 * cada transição vai de uma ponta à outra.
 */
@Composable
fun TBar(
    me: MeState,
    leverTop: Boolean,
    onPosition: (Int) -> Unit,
    onLeverEnd: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    val pos by rememberUpdatedState(onPosition)
    val end by rememberUpdatedState(onLeverEnd)
    var heightPx by remember { mutableFloatStateOf(1f) }
    var lever by remember(leverTop) { mutableFloatStateOf(if (leverTop) 1f else 0f) } // 1 = topo
    var dragging by remember { mutableStateOf(false) }
    var lastSent by remember { mutableIntStateOf(0) }
    var completed by remember { mutableStateOf(false) }
    val from = if (leverTop) 1f else 0f

    // Se a transição terminou por outro meio (AUTO, CUT, outro operador), encaixa a alavanca na ponta mais próxima.
    LaunchedEffect(me.inTransition, dragging, leverTop) {
        if (!me.inTransition && !dragging) {
            delay(400)
            if (abs(lever - from) > 0.001f) {
                val nearTop = lever >= 0.5f
                lever = if (nearTop) 1f else 0f
                if (nearTop != leverTop) end(nearTop)
            }
        }
    }

    Box(
        modifier
            .onSizeChanged { heightPx = it.height.toFloat().coerceAtLeast(1f) }
            .pointerInput(leverTop) {
                detectVerticalDragGestures(
                    onDragStart = {
                        dragging = true
                        completed = false
                        lastSent = (abs(lever - from) * 10000).roundToInt()
                    },
                    onDragEnd = {
                        dragging = false
                        val p = abs(lever - from)
                        if (!completed && p >= 0.97f) {
                            pos(10000); completed = true
                        }
                        if (completed) {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            end(!leverTop)
                        }
                    },
                    onDragCancel = { dragging = false },
                    onVerticalDrag = { change, dy ->
                        change.consume()
                        lever = (lever - dy / (heightPx * 0.85f)).coerceIn(0f, 1f)
                        if (!completed) {
                            val v = (abs(lever - from) * 10000).roundToInt().coerceIn(0, 10000)
                            if (v != lastSent && (abs(v - lastSent) >= 25 || v == 0 || v == 10000)) {
                                lastSent = v
                                pos(v)
                                if (v == 10000) completed = true
                            }
                        }
                    },
                )
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val trackW = w * 0.28f
            val trackX = (w - trackW) / 2f
            drawRoundRect(Color(0xFF2B2F36), Offset(trackX, 0f), Size(trackW, h), CornerRadius(10f, 10f))

            val prog = if (me.inTransition) me.handlePosition / 10000f else 0f
            if (prog > 0f) {
                val ph = h * prog
                val top = if (leverTop) 0f else h - ph
                drawRoundRect(Panel.Amber, Offset(trackX, top), Size(trackW, ph), CornerRadius(10f, 10f))
            }

            val hh = 46.dp.toPx()
            val y = (1f - lever) * (h - hh)
            drawRoundRect(Color(0xFFD5D8DE), Offset(2f, y), Size(w - 4f, hh), CornerRadius(12f, 12f))
            drawLine(Color(0x88000000), Offset(10f, y + hh / 2f), Offset(w - 10f, y + hh / 2f), strokeWidth = 4f)
        }
    }
}
