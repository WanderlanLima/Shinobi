package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.model.NinjaRosterEntry
import com.example.model.NinjaSourceType
import com.example.ui.theme.*

@Composable
fun ImportModal(
    open: Boolean,
    state: ShinobiAppUiState,
    viewModel: ShinobiViewModel,
    onClose: () -> Unit,
) {
    if (!open) return

    var repoInput by remember(state.savedRepoUrl, open) { mutableStateOf(state.savedRepoUrl) }

    val multiFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.importDocumentUris(uris)
        }
    }

    val folderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            viewModel.importFolderTree(treeUri)
        }
    }

    val busy = state.importBusy
    val importedEntries = remember(state.roster) {
        state.roster.filter {
            it.source == NinjaSourceType.IMPORTED_PHASER || it.source == NinjaSourceType.IMPORTED_LEGACY
        }
    }
    val repoEntries = remember(state.roster) {
        state.roster.filter { it.source == NinjaSourceType.REPO }
    }

    Dialog(
        onDismissRequest = { if (!busy) onClose() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        BackHandler(enabled = !busy) {
            onClose()
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.78f))
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 680.dp)
                    .heightIn(max = 640.dp),
                shape = RoundedCornerShape(16.dp),
                color = ShinobiModalBg,
                border = BorderStroke(1.dp, ShinobiBorderLight),
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    // Header
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(width = 1.dp, color = ShinobiBorder)
                            .padding(horizontal = 18.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Importar Ninjas e Assets",
                                style = MaterialTheme.typography.headlineMedium,
                                color = ShinobiAmberLight,
                            )
                            Text(
                                text = "Formato shinobi-phaser-v1 (ZIP único ou múltiplos até 20 MB), pasta (exportada ou com vários .zip) ou legado *_completo.zip (.001/.002)",
                                style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                                color = ShinobiTextMuted,
                            )
                        }

                        Surface(
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("import_close_button")
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(enabled = !busy) { onClose() },
                            shape = RoundedCornerShape(10.dp),
                            color = ShinobiSurfaceElevated,
                            border = BorderStroke(1.dp, ShinobiBorderLight),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = "Fechar",
                                    tint = ShinobiTextSecondary,
                                )
                            }
                        }
                    }

                    // Scrollable Body
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        // Section 1: Manual Import
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                text = "1. Importação manual (armazenado localmente no aparelho)",
                                style = MaterialTheme.typography.titleMedium.copy(fontSize = 14.sp),
                                color = ShinobiTextPrimary,
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Surface(
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 56.dp)
                                        .testTag("import_zip_button")
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable(enabled = !busy) {
                                            multiFileLauncher.launch(arrayOf("*/*"))
                                        },
                                    shape = RoundedCornerShape(10.dp),
                                    color = ShinobiAmber.copy(alpha = 0.16f),
                                    border = BorderStroke(1.dp, ShinobiAmber.copy(alpha = 0.45f)),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Upload,
                                            contentDescription = "Selecionar ZIP",
                                            tint = ShinobiAmberLight,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = "Selecionar .ZIP / Partes (.001)",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = ShinobiAmberLight,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }

                                Surface(
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 56.dp)
                                        .testTag("import_folder_button")
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable(enabled = !busy) {
                                            folderLauncher.launch(null)
                                        },
                                    shape = RoundedCornerShape(10.dp),
                                    color = ShinobiSurfaceElevated,
                                    border = BorderStroke(1.dp, ShinobiBorderLight),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.CreateNewFolder,
                                            contentDescription = "Importar Pasta",
                                            tint = ShinobiTextPrimary,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = "Importar Pasta do Estúdio",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = ShinobiTextPrimary,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            }

                            Text(
                                text = "Dica: para exports divididos em vários ZIPs ou arquivos legados .zip.t0.001 + .002, selecione todos os arquivos juntos de uma só vez.",
                                style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                                color = ShinobiTextMuted,
                            )
                        }

                        // Progress
                        if (busy && state.importProgress.isNotBlank()) {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(10.dp),
                                color = ShinobiSky.copy(alpha = 0.12f),
                                border = BorderStroke(1.dp, ShinobiSky.copy(alpha = 0.35f)),
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = ShinobiSky,
                                    )
                                    Text(
                                        text = state.importProgress,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = Color(0xFFBAE6FD),
                                    )
                                }
                            }
                        }

                        // Import Reports & Warnings
                        if (state.importReports.isNotEmpty() || state.importWarnings.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = "Resultado da importação",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = ShinobiTextSecondary,
                                )
                                state.importWarnings.forEach { w ->
                                    Surface(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(8.dp),
                                        color = ShinobiAmber.copy(alpha = 0.12f),
                                        border = BorderStroke(1.dp, ShinobiAmber.copy(alpha = 0.35f)),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(10.dp),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Warning,
                                                contentDescription = null,
                                                tint = ShinobiAmberLight,
                                                modifier = Modifier.size(16.dp),
                                            )
                                            Text(
                                                text = w,
                                                style = MaterialTheme.typography.labelMedium,
                                                color = ShinobiAmberLight,
                                            )
                                        }
                                    }
                                }
                                state.importReports.forEach { r ->
                                    Surface(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (r.ok) ShinobiEmerald.copy(alpha = 0.12f) else ShinobiRose.copy(alpha = 0.12f),
                                        border = BorderStroke(1.dp, if (r.ok) ShinobiEmerald.copy(alpha = 0.35f) else ShinobiRose.copy(alpha = 0.35f)),
                                    ) {
                                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                Icon(
                                                    imageVector = if (r.ok) Icons.Filled.CheckCircle else Icons.Filled.Warning,
                                                    contentDescription = null,
                                                    tint = if (r.ok) ShinobiEmerald else ShinobiRose,
                                                    modifier = Modifier.size(16.dp),
                                                )
                                                Text(
                                                    text = buildString {
                                                        append(r.name)
                                                        if (r.ok) {
                                                            append(" · ${r.format} · ${r.animCount} anim · ${r.effectCount} fx · ${r.audioCount} sons")
                                                            if (r.videoCount > 0) append(" · ${r.videoCount} vídeo")
                                                        }
                                                    },
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = ShinobiTextPrimary,
                                                )
                                            }
                                            if (!r.error.isNullOrBlank()) {
                                                Text(
                                                    text = r.error,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = Color(0xFFFECDD3),
                                                )
                                            }
                                            r.warnings.take(4).forEach { w ->
                                                Text(
                                                    text = "• $w",
                                                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                                                    color = ShinobiAmberLight,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Section 2: Repository URL
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(width = 1.dp, color = ShinobiBorder, shape = RoundedCornerShape(10.dp))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Public,
                                        contentDescription = null,
                                        tint = ShinobiSky,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = "2. Repositório remoto (index.json)",
                                        style = MaterialTheme.typography.titleMedium.copy(fontSize = 13.5.sp),
                                        color = ShinobiTextPrimary,
                                    )
                                }
                                Text(
                                    text = "${repoEntries.size} ninja(s) ativo(s)",
                                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                                    color = ShinobiTextMuted,
                                )
                            }

                            Text(
                                text = "O jogo carrega ./assets/index.json embutido automaticamente. Você também pode informar uma URL pública (ex: GitHub Raw) com mais ninjas:",
                                style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                                color = ShinobiTextMuted,
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                OutlinedTextField(
                                    value = repoInput,
                                    onValueChange = { repoInput = it },
                                    singleLine = true,
                                    placeholder = {
                                        Text(
                                            text = "https://raw.githubusercontent.com/usuario/repo/main/assets",
                                            style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                                            color = ShinobiTextMuted,
                                        )
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("import_repo_input"),
                                    textStyle = MaterialTheme.typography.labelMedium.copy(color = ShinobiTextPrimary),
                                )

                                Button(
                                    onClick = { viewModel.syncRepoUrl(repoInput) },
                                    enabled = !busy,
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("import_sync_button"),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = ShinobiSurfaceElevated,
                                        contentColor = Color.White,
                                    ),
                                    shape = RoundedCornerShape(10.dp),
                                ) {
                                    Text("Sincronizar")
                                }
                            }

                            val statusText = state.repoStatus ?: state.detectedRepoUrl?.let { "Detectado em: $it" }
                            if (!statusText.isNullOrBlank()) {
                                Text(
                                    text = statusText,
                                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                                    color = ShinobiTextMuted,
                                )
                            }
                        }

                        // Section 3: Saved Imported Ninjas
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "Ninjas salvos neste dispositivo (${importedEntries.size})",
                                style = MaterialTheme.typography.titleMedium.copy(fontSize = 14.sp),
                                color = ShinobiTextPrimary,
                            )
                            if (importedEntries.isEmpty()) {
                                Text(
                                    text = "Nenhum ninja importado manualmente ainda. Os ninjas embutidos continuam disponíveis normalmente.",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = ShinobiTextMuted,
                                )
                            } else {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(10.dp),
                                    color = ShinobiSurface,
                                    border = BorderStroke(1.dp, ShinobiBorder),
                                ) {
                                    Column {
                                        importedEntries.forEachIndexed { idx, entry ->
                                            ImportedNinjaRow(
                                                entry = entry,
                                                busy = busy,
                                                viewModel = viewModel,
                                                onDelete = { viewModel.deleteImportedNinja(entry.id) },
                                            )
                                            if (idx < importedEntries.lastIndex) {
                                                HorizontalDivider(color = ShinobiBorder)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Footer
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(width = 1.dp, color = ShinobiBorder)
                            .padding(horizontal = 18.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        Button(
                            onClick = onClose,
                            enabled = !busy,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("import_done_button"),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ShinobiAmber,
                                contentColor = ShinobiBgDeep,
                            ),
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Text("Concluir", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ImportedNinjaRow(
    entry: NinjaRosterEntry,
    busy: Boolean,
    viewModel: ShinobiViewModel,
    onDelete: () -> Unit,
) {
    val faceBmp = rememberResourceBitmap(entry.previewFaceRef, viewModel, maxDim = 160)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(ShinobiSurfaceElevated)
                    .border(1.dp, ShinobiBorderLight, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (faceBmp != null) {
                    Image(
                        bitmap = faceBmp,
                        contentDescription = entry.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Text(
                        text = entry.name.take(2).uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = ShinobiTextMuted,
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.name,
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 14.sp),
                    color = ShinobiTextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${entry.formatLabel ?: "Importado"} · ${entry.combat.natureLabel} · ${entry.combat.roleLabel} · ${entry.combat.chasers.size} perseguição(ões)",
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                    color = ShinobiTextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        IconButton(
            onClick = onDelete,
            enabled = !busy,
            modifier = Modifier
                .size(48.dp)
                .testTag("delete_imported_${entry.id}"),
        ) {
            Icon(
                imageVector = Icons.Filled.Delete,
                contentDescription = "Remover ${entry.name}",
                tint = ShinobiRose,
            )
        }
    }
}
