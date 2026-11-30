package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.theme.*
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Tela exibida enquanto os sprites, efeitos e sons da partida são carregados. */
@Composable
fun LoadingScreen(
    progress: Float,
    label: String = "Preparando a batalha…",
    detail: String? = null,
) {
    // o botão Voltar não deve fechar o jogo no meio do carregamento
    BackHandler { }

    val shown by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 280),
        label = "loading_progress",
    )
    val spin = rememberInfiniteTransition(label = "shuriken_spin")
    val angle by spin.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1100, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "shuriken_angle",
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ShinobiBgDeep)
            .testTag("loading_screen")
            // consome os toques para nada ser acionado na tela que está por baixo
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent().changes.forEach { it.consume() }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(R.drawable.loading_bg),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Shuriken(
                angle = angle,
                modifier = Modifier.size(132.dp),
            )

            // Barra de carregamento
            Box(
                modifier = Modifier
                    .width(280.dp)
                    .height(14.dp)
                    .clip(CircleShape)
                    .background(Color(0xCC070A16))
                    .border(1.dp, ShinobiGold1.copy(alpha = 0.85f), CircleShape)
                    .padding(3.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(shown)
                        .clip(CircleShape)
                        .background(Brush.horizontalGradient(listOf(ShinobiOrange, ShinobiAmberLight))),
                )
            }

            Text(
                text = "$label ${(shown * 100f).roundToInt()}%",
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 14.sp),
                fontWeight = FontWeight.Bold,
                color = Color.White,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color(0xB3070A16))
                    .padding(horizontal = 14.dp, vertical = 4.dp),
            )

            if (!detail.isNullOrBlank()) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.labelMedium,
                    color = Color(0xFFD6D9E6),
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }
    }
}

/** Shuriken de quatro pontas desenhada em código, girando em torno do próprio centro. */
@Composable
private fun Shuriken(angle: Float, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val c = Offset(size.width / 2f, size.height / 2f)
        val outer = size.minDimension / 2f * 0.94f
        val waist = outer * 0.27f

        fun point(radius: Float, degrees: Float): Offset {
            val rad = degrees * PI.toFloat() / 180f
            return Offset(c.x + cos(rad) * radius, c.y + sin(rad) * radius)
        }

        // sombra circular que destaca a lâmina sobre a lua
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(0xB3050816), Color.Transparent),
                center = c,
                radius = size.minDimension / 2f,
            ),
            radius = size.minDimension / 2f,
            center = c,
        )

        rotate(degrees = angle, pivot = c) {
            for (i in 0 until 4) {
                val base = i * 90f
                val tip = point(outer, base)
                val left = point(waist, base - 45f)
                val right = point(waist, base + 45f)
                // cada ponta tem uma face clara e outra escura, para parecer metal
                val light = Path().apply {
                    moveTo(c.x, c.y)
                    lineTo(left.x, left.y)
                    lineTo(tip.x, tip.y)
                    close()
                }
                val dark = Path().apply {
                    moveTo(c.x, c.y)
                    lineTo(tip.x, tip.y)
                    lineTo(right.x, right.y)
                    close()
                }
                drawPath(light, Color(0xFFB8C2D6))
                drawPath(dark, Color(0xFF47526B))
            }
            val outline = Path().apply {
                for (i in 0 until 4) {
                    val tip = point(outer, i * 90f)
                    val valley = point(waist, i * 90f + 45f)
                    if (i == 0) moveTo(tip.x, tip.y) else lineTo(tip.x, tip.y)
                    lineTo(valley.x, valley.y)
                }
                close()
            }
            drawPath(outline, Color(0xFF0B0F1C), style = Stroke(width = 2.dp.toPx()))
        }

        // anel e furo central
        drawCircle(color = Color(0xFF1B2236), radius = outer * 0.17f, center = c)
        drawCircle(
            color = ShinobiAmberLight,
            radius = outer * 0.17f,
            center = c,
            style = Stroke(width = 2.dp.toPx()),
        )
        drawCircle(color = Color(0xFF060914), radius = outer * 0.08f, center = c)
    }
}
