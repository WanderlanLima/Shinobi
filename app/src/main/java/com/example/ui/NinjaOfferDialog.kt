package com.example.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.awaitPointerEvent
import androidx.compose.ui.input.pointer.awaitPointerEventScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.sync.RemoteNinja
import com.example.ui.theme.ShinobiAmber
import com.example.ui.theme.ShinobiAmberLight
import com.example.ui.theme.ShinobiOrange

/**
 * Aparece quando o jogo encontra ninjas novos no release.
 * O jogador marca quais quer baixar, ou toca em "Baixar todos".
 * "Agora não" fecha a tela; ela volta na próxima abertura do jogo.
 */
@Composable
fun NinjaOfferDialog(
    ninjas: List<RemoteNinja>,
    thumbnailLoader: suspend (RemoteNinja) -> ImageBitmap?,
    onDownload: (List<RemoteNinja>) -> Unit,
    onLater: () -> Unit,
) {
    val selected = remember(ninjas) { mutableStateListOf<String>() }
    val allSelected = ninjas.isNotEmpty() && selected.size == ninjas.size

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xCC050812))
            .testTag("ninja_offer_dialog")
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
        Column(
            modifier = Modifier
                .padding(16.dp)
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xF21A1A28))
                .border(1.dp, ShinobiAmber.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Novos ninjas disponíveis",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = ShinobiAmberLight,
            )
            Text(
                text = "Escolha quais quer baixar para o aparelho.",
                style = MaterialTheme.typography.bodyMedium,
                color = Color(0xFFD6D9E6),
            )

            // selecionar todos
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        if (allSelected) selected.clear()
                        else {
                            selected.clear()
                            selected.addAll(ninjas.map { it.id })
                        }
                    }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(
                    checked = allSelected,
                    onCheckedChange = null,
                    colors = CheckboxDefaults.colors(checkedColor = ShinobiOrange),
                )
                Spacer(Modifier.size(8.dp))
                Text(
                    text = "Selecionar todos (${ninjas.size})",
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                )
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(300.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(ninjas, key = { it.id }) { ninja ->
                    val checked = selected.contains(ninja.id)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0x66070A16))
                            .clickable {
                                if (checked) selected.remove(ninja.id) else selected.add(ninja.id)
                            }
                            .padding(8.dp)
                            .testTag("ninja_offer_item_${ninja.id}"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = null,
                            colors = CheckboxDefaults.colors(checkedColor = ShinobiOrange),
                        )
                        Spacer(Modifier.size(8.dp))
                        NinjaThumbnail(ninja = ninja, loader = thumbnailLoader)
                        Spacer(Modifier.size(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = ninja.name,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = formatSize(ninja.size),
                                style = MaterialTheme.typography.labelMedium,
                                color = Color(0xFFB8BED0),
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onLater, modifier = Modifier.testTag("ninja_offer_later")) {
                    Text("Agora não", color = Color(0xFFD6D9E6))
                }
                Button(
                    onClick = { onDownload(ninjas.filter { selected.contains(it.id) }) },
                    enabled = selected.isNotEmpty(),
                    colors = ButtonDefaults.buttonColors(containerColor = ShinobiOrange),
                    modifier = Modifier.testTag("ninja_offer_selected"),
                ) {
                    Text("Baixar selecionados (${selected.size})", fontWeight = FontWeight.Bold)
                }
                Button(
                    onClick = { onDownload(ninjas) },
                    colors = ButtonDefaults.buttonColors(containerColor = ShinobiAmber),
                    modifier = Modifier.testTag("ninja_offer_all"),
                ) {
                    Text("Baixar todos", fontWeight = FontWeight.Bold, color = Color(0xFF1A1200))
                }
            }
        }
    }
}

@Composable
private fun NinjaThumbnail(
    ninja: RemoteNinja,
    loader: suspend (RemoteNinja) -> ImageBitmap?,
) {
    var bitmap by remember(ninja.id, ninja.version) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(ninja.id, ninja.version) { bitmap = loader(ninja) }

    Box(
        modifier = Modifier
            .size(56.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFF070A16))
            .border(1.dp, ShinobiAmber.copy(alpha = 0.5f), RoundedCornerShape(8.dp)),
        contentAlignment = Alignment.Center,
    ) {
        bitmap?.let {
            Image(
                bitmap = it,
                contentDescription = ninja.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

private fun formatSize(bytes: Long): String {
    if (bytes <= 0L) return ""
    val mb = bytes / 1024.0 / 1024.0
    return "%.1f MB".format(mb)
}
