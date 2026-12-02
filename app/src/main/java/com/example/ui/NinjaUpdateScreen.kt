package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.sync.RemoteNinja
import com.example.ui.theme.ShinobiAmber
import com.example.ui.theme.ShinobiAmberLight
import com.example.ui.theme.ShinobiBgDeep
import com.example.ui.theme.ShinobiGold1
import com.example.ui.theme.ShinobiOrange
import kotlin.math.roundToInt

/**
 * Tela exibida enquanto os ninjas novos do release são baixados e instalados.
 * Mostra a imagem e as informações do ninja atual, e uma barra com o progresso geral.
 * Não pede aprovação: começa sozinha ao abrir o jogo.
 */
@Composable
fun NinjaUpdateScreen(
    ninja: RemoteNinja?,
    thumbnail: ImageBitmap?,
    index: Int,
    total: Int,
    progress: Float,
    message: String?,
) {
    // o botão Voltar não interrompe a atualização no meio do caminho
    BackHandler { }

    val shown = progress.coerceIn(0f, 1f)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ShinobiBgDeep)
            .testTag("ninja_update_screen")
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
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xB3050812)),
        )

        Column(
            modifier = Modifier
                .padding(24.dp)
                .widthIn(max = 420.dp)
                .fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = if (total > 1) "Atualizando ninjas ($index de $total)" else "Atualizando ninja",
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp),
                fontWeight = FontWeight.Bold,
                color = ShinobiAmberLight,
                textAlign = TextAlign.Center,
            )

            // imagem do ninja
            Box(
                modifier = Modifier
                    .size(200.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xCC070A16))
                    .border(2.dp, ShinobiGold1.copy(alpha = 0.85f), RoundedCornerShape(16.dp))
                    .testTag("ninja_update_thumb"),
                contentAlignment = Alignment.Center,
            ) {
                if (thumbnail != null) {
                    Image(
                        bitmap = thumbnail,
                        contentDescription = ninja?.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize().padding(8.dp),
                    )
                } else {
                    Text(
                        text = ninja?.name?.firstOrNull()?.uppercase() ?: "?",
                        style = MaterialTheme.typography.displayMedium,
                        fontWeight = FontWeight.Bold,
                        color = ShinobiAmber,
                    )
                }
            }

            // informações do ninja
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = ninja?.name ?: "Preparando...",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("ninja_update_name"),
                )
                val details = listOfNotNull(
                    ninja?.let { "Versão ${it.version}" + if (it.isDev) " (DEV)" else "" },
                    ninja?.size?.takeIf { it > 0L }?.let { formatMb(it) },
                ).joinToString(" · ")
                if (details.isNotEmpty()) {
                    Text(
                        text = details,
                        style = MaterialTheme.typography.labelLarge,
                        color = Color(0xFFD6D9E6),
                    )
                }
            }

            // barra de carregamento
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(14.dp)
                    .clip(CircleShape)
                    .background(Color(0xCC070A16))
                    .border(1.dp, ShinobiGold1.copy(alpha = 0.85f), CircleShape)
                    .padding(3.dp)
                    .testTag("ninja_update_progress"),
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
                text = "${(shown * 100f).roundToInt()}%",
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 14.sp),
                fontWeight = FontWeight.Bold,
                color = Color.White,
            )
            if (!message.isNullOrBlank()) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.labelMedium,
                    color = Color(0xFFB8BED0),
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

private fun formatMb(bytes: Long): String = "%.1f MB".format(bytes / 1024.0 / 1024.0)
