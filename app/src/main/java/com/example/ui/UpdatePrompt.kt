package com.example.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.update.AppUpdater
import com.example.update.UpdateInfo
import kotlinx.coroutines.launch

/**
 * Consulta a última release ao abrir o jogo. Se houver uma nova, pergunta ao jogador;
 * ao confirmar, baixa o APK e abre o instalador do Android.
 */
@Composable
fun UpdatePrompt() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var update by remember { mutableStateOf<UpdateInfo?>(null) }
    var dismissed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(-1f) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        update = try {
            AppUpdater.checkForUpdate()
        } catch (_: Exception) {
            null // sem rede ou API indisponível: o jogo segue normalmente
        }
    }

    val pending = update ?: return
    if (dismissed) return

    AlertDialog(
        onDismissRequest = { if (!busy) dismissed = true },
        title = { Text("Nova versão disponível") },
        text = {
            Column {
                Text("Uma atualização do jogo (versão ${pending.sha}) está disponível. Deseja atualizar agora?")
                if (busy) {
                    LinearProgressIndicator(
                        progress = { progress.coerceAtLeast(0f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp),
                    )
                }
                error?.let { Text(it, modifier = Modifier.padding(top = 8.dp)) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy,
                onClick = {
                    busy = true
                    error = null
                    scope.launch {
                        try {
                            val apk = AppUpdater.download(pending, context) { progress = it }
                            if (AppUpdater.install(context, apk)) {
                                dismissed = true
                            } else {
                                busy = false
                                error = "Permita a instalação deste app e toque em Atualizar de novo."
                            }
                        } catch (e: Exception) {
                            busy = false
                            error = "Não foi possível baixar a atualização: ${e.message}"
                        }
                    }
                },
            ) { Text("Atualizar") }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = { dismissed = true }) { Text("Depois") }
        },
    )
}
