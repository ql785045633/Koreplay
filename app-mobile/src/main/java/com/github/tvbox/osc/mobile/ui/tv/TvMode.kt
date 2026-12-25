package com.github.tvbox.osc.mobile.ui.tv

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.unit.dp
import com.github.tvbox.osc.mobile.BuildConfig
import kotlinx.coroutines.launch

/**
 * TV 版（tv flavor）标记。车机/手机 universal flavor 为 false，
 * 所有 TV 适配都以此开关门控，不影响车机版行为。
 */
object TvMode {
    val enabled: Boolean = BuildConfig.TV_MODE
}

/** 遥控焦点高亮色：亮青色描边，深浅背景上都醒目（10 英尺距离可辨）。 */
private val TvFocusColor = Color(0xFF35C4FF)

/**
 * 全局焦点指示器：通过 LocalIndication 注入后，所有使用默认 indication 的
 * clickable / combinedClickable 在获得遥控焦点时画一圈高亮描边，
 * 不必逐个控件改。indication=null 的控件由 [tvFocusHighlight] 单独补。
 */
object TvFocusIndication : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        TvFocusIndicationNode(interactionSource)

    override fun equals(other: Any?): Boolean = other === this
    override fun hashCode(): Int = System.identityHashCode(this)
}

private class TvFocusIndicationNode(
    private val interactionSource: InteractionSource,
) : Modifier.Node(), DrawModifierNode {
    private var focused by mutableStateOf(false)

    override fun onAttach() {
        coroutineScope.launch {
            interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is FocusInteraction.Focus -> focused = true
                    is FocusInteraction.Unfocus -> focused = false
                    else -> Unit
                }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        if (focused) {
            val stroke = 3.dp.toPx()
            val inset = stroke / 2f
            drawRoundRect(
                color = TvFocusColor,
                topLeft = androidx.compose.ui.geometry.Offset(inset, inset),
                size = androidx.compose.ui.geometry.Size(
                    size.width - stroke,
                    size.height - stroke,
                ),
                cornerRadius = CornerRadius(10.dp.toPx(), 10.dp.toPx()),
                style = Stroke(width = stroke),
            )
            // 外发光一圈，远距离更容易定位焦点
            drawRoundRect(
                color = TvFocusColor.copy(alpha = 0.35f),
                topLeft = androidx.compose.ui.geometry.Offset(-stroke, -stroke),
                size = androidx.compose.ui.geometry.Size(
                    size.width + stroke * 2f,
                    size.height + stroke * 2f,
                ),
                cornerRadius = CornerRadius(13.dp.toPx(), 13.dp.toPx()),
                style = Stroke(width = stroke),
            )
        }
    }
}

/**
 * 海报卡等主控件的强化焦点效果：放大 + 描边。
 * 放在 clickable/combinedClickable 之前，靠 onFocusChanged 的 hasFocus 感知子节点焦点。
 * 非 TV 版原样返回，零影响。
 */
fun Modifier.tvFocusHighlight(scale: Float = 1.05f): Modifier {
    if (!TvMode.enabled) return this
    return composed {
        var focused by remember { mutableStateOf(false) }
        val animatedScale by animateFloatAsState(
            targetValue = if (focused) scale else 1f,
            label = "tvFocusScale",
        )
        this
            .onFocusChanged { focused = it.hasFocus }
            .graphicsLayer {
                scaleX = animatedScale
                scaleY = animatedScale
            }
            .then(
                if (focused) {
                    Modifier.border(3.dp, TvFocusColor, RoundedCornerShape(10.dp))
                } else {
                    Modifier
                },
            )
    }
}
