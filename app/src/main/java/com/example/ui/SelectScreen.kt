package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.engine.CombatParser
import com.example.engine.SkillIconResolver
import com.example.engine.TeamPicker
import com.example.model.*
import com.example.ui.theme.*
import kotlin.math.roundToInt

fun natureToColor(nature: NatureKey): Color = when (nature) {
    NatureKey.WIND -> NatureWindColor
    NatureKey.THUNDER -> NatureThunderColor
    NatureKey.WATER -> NatureWaterColor
    NatureKey.FIRE -> NatureFireColor
    NatureKey.EARTH -> NatureEarthColor
}

@Composable
fun SelectScreen(
    roster: List<NinjaRosterEntry>,
    mode: GameMode,
    teamSize: TeamSize,
    loadingMatch: Boolean,
    loadError: String?,
    viewModel: ShinobiViewModel,
    onBackToMenu: () -> Unit,
    onOpenImport: () -> Unit,
    onConfirmTeams: (List<NinjaRosterEntry>, List<NinjaRosterEntry>) -> Unit,
) {
    var step by remember(mode, teamSize) { mutableIntStateOf(0) }
    var firstTeam by remember(mode, teamSize) { mutableStateOf<List<NinjaRosterEntry>>(emptyList()) }
    var picks by remember(mode, teamSize) { mutableStateOf<List<NinjaRosterEntry>>(emptyList()) }
    var selected by remember { mutableStateOf<NinjaRosterEntry?>(roster.firstOrNull()) }

    LaunchedEffect(roster) {
        if (selected == null && roster.isNotEmpty()) {
            selected = roster.first()
        } else if (selected != null && roster.none { it.id == selected!!.id }) {
            selected = roster.firstOrNull()
        }
    }

    val teamCount = teamSize.count
    val isSquad = teamCount > 1
    val aiBuildsTeam = isSquad && mode == GameMode.IA
    val maxCopies = TeamPicker.maxCopiesPerTeam(roster.size, teamCount)
    val teamFull = picks.size >= teamCount
    val copiesOfSelected = picks.count { it.id == selected?.id }
    val canAdd = selected != null && !teamFull && copiesOfSelected < maxCopies

    val handleBack = {
        if (!loadingMatch) {
            if (step == 1) {
                step = 0
                picks = if (isSquad) firstTeam else emptyList()
                selected = firstTeam.firstOrNull() ?: roster.firstOrNull()
            } else {
                onBackToMenu()
            }
        }
    }

    BackHandler(enabled = !loadingMatch) {
        handleBack()
    }

    val playerLabel = if (step == 0) "Jogador 1" else "Jogador 2"
    val stepTitle = when {
        isSquad && mode == GameMode.IA -> "Monte seu time (${picks.size}/$teamCount)"
        isSquad -> "$playerLabel: monte seu time (${picks.size}/$teamCount)"
        mode == GameMode.IA && step == 0 -> "Escolha seu ninja"
        mode == GameMode.IA -> "Escolha seu oponente (IA)"
        else -> "$playerLabel: escolha seu ninja"
    }

    val handleConfirm = {
        if (!loadingMatch) {
            if (isSquad) {
                if (!teamFull) {
                    if (canAdd && selected != null) {
                        picks = picks + selected!!
                    }
                } else if (aiBuildsTeam) {
                    onConfirmTeams(picks, TeamPicker.pickAiTeam(roster, teamCount))
                } else if (step == 0) {
                    firstTeam = picks
                    picks = emptyList()
                    step = 1
                } else {
                    onConfirmTeams(firstTeam, picks)
                }
            } else {
                val sel = selected
                if (sel != null) {
                    if (step == 0) {
                        firstTeam = listOf(sel)
                        picks = emptyList()
                        step = 1
                        selected = roster.firstOrNull { it.id != sel.id } ?: sel
                    } else {
                        onConfirmTeams(firstTeam, listOf(sel))
                    }
                }
            }
        }
    }

    val confirmLabel = when {
        isSquad && !teamFull -> if (canAdd) "Adicionar ao time (${picks.size + 1}/$teamCount)" else "Escolha outro ninja"
        isSquad && (aiBuildsTeam || step == 1) -> "Iniciar Batalha 3x3"
        isSquad -> "Confirmar time do Jogador 1"
        step == 1 -> "Iniciar Batalha"
        else -> "Confirmar Jogador 1"
    }
    val confirmDisabled = loadingMatch || (if (isSquad) !teamFull && !canAdd else selected == null)
    val accent = selected?.let { natureToColor(it.combat.nature) } ?: ShinobiAmber
    var showFullArt by remember { mutableStateOf(false) }

    val subtitle = when {
        step == 1 && firstTeam.isNotEmpty() ->
            "Jogador 1 confirmado: ${firstTeam.joinToString(", ") { it.name.split(" ").first() }}"
        isSquad -> "A ordem define os turnos e a prioridade na perseguição." +
            if (maxCopies > 1) " Há poucos ninjas, então é permitido repetir." else ""
        mode == GameMode.IA -> "Toque em um ninja para ver a ficha"
        else -> "Toque em um ninja para ver a ficha · turnos no mesmo aparelho"
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ShinobiBg)
    ) {
        // Brilho elemental atrás da arte
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawRect(
                brush = Brush.linearGradient(
                    colors = listOf(ShinobiBgDeep, Color(0xFF121B38), ShinobiBg),
                )
            )
            val glowCenter = Offset(size.width * 0.42f, size.height * 0.55f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(accent.copy(alpha = 0.26f), Color.Transparent),
                    center = glowCenter,
                    radius = size.maxDimension * 0.5f,
                ),
                center = glowCenter,
                radius = size.maxDimension * 0.5f,
            )
        }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
        ) {
            // paisagem em três colunas: lista, arte em destaque e ficha
            val rosterWidth = if (maxWidth >= 820.dp) 176.dp else 140.dp
            val infoWidth = (maxWidth * 0.38f).coerceIn(248.dp, 430.dp)

            Column(modifier = Modifier.fillMaxSize()) {
                SelectTopBar(
                    title = stepTitle,
                    subtitle = subtitle,
                    enabled = !loadingMatch,
                    onBack = { handleBack() },
                    onOpenImport = onOpenImport,
                )

                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    RosterRail(
                        roster = roster,
                        selectedId = selected?.id,
                        firstPickId = if (!isSquad && step == 1) firstTeam.firstOrNull()?.id else null,
                        picks = picks,
                        isSquad = isSquad,
                        enabled = !loadingMatch,
                        viewModel = viewModel,
                        onSelectNinja = { selected = it },
                        modifier = Modifier
                            .width(rosterWidth)
                            .fillMaxHeight(),
                    )

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        HeroStage(
                            ninja = selected,
                            accent = accent,
                            viewModel = viewModel,
                            onExpand = { showFullArt = true },
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                        )
                        if (isSquad) {
                            SquadSlots(
                                teamCount = teamCount,
                                picks = picks,
                                enabled = !loadingMatch,
                                viewModel = viewModel,
                                onRemovePick = { slot ->
                                    picks = picks.filterIndexed { i, _ -> i != slot }
                                },
                            )
                        }
                    }

                    InfoPanel(
                        ninja = selected,
                        roster = roster,
                        accent = accent,
                        loadError = loadError,
                        confirmLabel = confirmLabel,
                        confirmDisabled = confirmDisabled,
                        viewModel = viewModel,
                        onConfirm = { handleConfirm() },
                        modifier = Modifier
                            .width(infoWidth)
                            .fillMaxHeight(),
                    )
                }
            }
        }

        val expanded = selected
        if (showFullArt && expanded != null) {
            FullArtViewer(
                ninja = expanded,
                viewModel = viewModel,
                onClose = { showFullArt = false },
            )
        }
    }
}

@Composable
private fun SelectTopBar(
    title: String,
    subtitle: String,
    enabled: Boolean,
    onBack: () -> Unit,
    onOpenImport: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(ShinobiBg.copy(alpha = 0.85f))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .testTag("select_back_button")
                .clip(RoundedCornerShape(10.dp))
                .background(ShinobiSurface)
                .border(1.dp, ShinobiBorderLight, RoundedCornerShape(10.dp))
                .clickable(enabled = enabled) { onBack() },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                contentDescription = "Voltar",
                tint = ShinobiTextPrimary,
            )
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp),
                fontWeight = FontWeight.Bold,
                color = ShinobiAmberLight,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                color = ShinobiTextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Row(
            modifier = Modifier
                .height(48.dp)
                .testTag("select_import_button")
                .clip(RoundedCornerShape(10.dp))
                .background(ShinobiSurface)
                .border(1.dp, ShinobiAmber.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                .clickable(enabled = enabled) { onOpenImport() }
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.Upload,
                contentDescription = null,
                tint = ShinobiAmberLight,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = "Importar",
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
                fontWeight = FontWeight.SemiBold,
                color = ShinobiAmberLight,
            )
        }
    }
}

@Composable
private fun RosterRail(
    roster: List<NinjaRosterEntry>,
    selectedId: String?,
    firstPickId: String?,
    picks: List<NinjaRosterEntry>,
    isSquad: Boolean,
    enabled: Boolean,
    viewModel: ShinobiViewModel,
    onSelectNinja: (NinjaRosterEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(roster, key = { it.id }) { n ->
            val isSelected = selectedId == n.id
            val pickedCount = picks.count { it.id == n.id }
            val faceBmp = rememberResourceBitmap(n.previewFaceRef, viewModel, maxDim = 256)
            val element = natureToColor(n.combat.nature)

            Box(
                modifier = Modifier
                    .aspectRatio(0.86f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(ShinobiSurfaceElevated)
                    .border(
                        width = if (isSelected) 3.dp else 1.dp,
                        color = if (isSelected) ShinobiAmberLight else ShinobiBorderLight,
                        shape = RoundedCornerShape(10.dp),
                    )
                    .testTag("ninja_card_${n.id}")
                    .clickable(enabled = enabled) { onSelectNinja(n) },
            ) {
                if (faceBmp != null) {
                    Image(
                        bitmap = faceBmp,
                        contentDescription = n.name,
                        contentScale = ContentScale.Crop,
                        alignment = Alignment.TopCenter,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Text(
                        text = n.name.take(2).uppercase(),
                        style = MaterialTheme.typography.titleMedium,
                        color = ShinobiTextMuted,
                        modifier = Modifier.align(Alignment.Center),
                    )
                }

                // ponto com a cor do elemento
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(4.dp)
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(element)
                        .border(1.dp, Color.Black.copy(alpha = 0.6f), CircleShape),
                )

                val badge = when {
                    isSquad && pickedCount > 1 -> "×$pickedCount"
                    isSquad && pickedCount == 1 -> "TIME"
                    firstPickId == n.id -> "P1"
                    else -> null
                }
                if (badge != null) {
                    Text(
                        text = badge,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                        fontWeight = FontWeight.Bold,
                        color = ShinobiBgDeep,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(3.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(ShinobiAmber)
                            .padding(horizontal = 4.dp, vertical = 1.dp),
                    )
                }

                Text(
                    text = n.name.split(" ").first(),
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.72f))
                        .padding(horizontal = 3.dp, vertical = 2.dp),
                )
            }
        }
    }
}

/** Arte do ninja ocupando toda a coluna central, com nome, elemento e função. */
@Composable
private fun HeroStage(
    ninja: NinjaRosterEntry?,
    accent: Color,
    viewModel: ShinobiViewModel,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(
                Brush.verticalGradient(
                    listOf(accent.copy(alpha = 0.10f), accent.copy(alpha = 0.30f), ShinobiBgDeep)
                )
            )
            .border(1.5.dp, accent.copy(alpha = 0.7f), RoundedCornerShape(16.dp))
            .testTag("select_hero_art")
            .clickable(enabled = ninja != null) { onExpand() },
    ) {
        if (ninja == null) {
            Text(
                text = "Nenhum ninja disponível",
                color = ShinobiTextMuted,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.align(Alignment.Center),
            )
        } else {
            Crossfade(targetState = ninja, label = "hero_art") { shown ->
                NinjaArt(
                    ninja = shown,
                    viewModel = viewModel,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            // miniatura animada: como o ninja aparece em batalha
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp),
            ) {
                key(ninja.id) {
                    SpritePreview(ninja = ninja, viewModel = viewModel, heightDp = 64.dp)
                }
            }

            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color.Black.copy(alpha = 0.92f))
                        )
                    )
                    .padding(start = 10.dp, end = 10.dp, top = 24.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = ninja.name,
                    style = MaterialTheme.typography.headlineMedium.copy(fontSize = 20.sp, lineHeight = 22.sp),
                    fontWeight = FontWeight.Black,
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    InfoChip(text = ninja.combat.natureLabel, color = accent)
                    InfoChip(text = ninja.combat.roleLabel, color = ShinobiTextSecondary)
                }
            }
        }
    }
}

@Composable
private fun NinjaArt(
    ninja: NinjaRosterEntry,
    viewModel: ShinobiViewModel,
    modifier: Modifier = Modifier,
) {
    val artBmp = rememberResourceBitmap(ninja.previewArtRef, viewModel, maxDim = 1024)
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        if (artBmp != null) {
            Image(
                bitmap = artBmp,
                contentDescription = ninja.name,
                contentScale = ContentScale.Fit,
                alignment = Alignment.BottomCenter,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            SpritePreview(ninja = ninja, viewModel = viewModel, heightDp = 170.dp)
        }
    }
}

@Composable
private fun FullArtViewer(
    ninja: NinjaRosterEntry,
    viewModel: ShinobiViewModel,
    onClose: () -> Unit,
) {
    BackHandler { onClose() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.94f))
            .clickable { onClose() }
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(8.dp),
    ) {
        NinjaArt(ninja = ninja, viewModel = viewModel, modifier = Modifier.fillMaxSize())
        Text(
            text = "${ninja.name} · toque para fechar",
            style = MaterialTheme.typography.labelMedium,
            color = Color.White,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .background(Color.Black.copy(alpha = 0.7f))
                .padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun InfoChip(text: String, color: Color) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
        fontWeight = FontWeight.Bold,
        color = color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color.Black.copy(alpha = 0.6f))
            .border(1.dp, color.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

private enum class InfoTab(val label: String) {
    SKILLS("Técnicas"),
    CHASES("Combos"),
    PASSIVES("Passivas"),
}

/** Ficha do ninja: atributos, abas de informação e o botão de confirmação sempre visível. */
@Composable
private fun InfoPanel(
    ninja: NinjaRosterEntry?,
    roster: List<NinjaRosterEntry>,
    accent: Color,
    loadError: String?,
    confirmLabel: String,
    confirmDisabled: Boolean,
    viewModel: ShinobiViewModel,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var tab by remember { mutableStateOf(InfoTab.SKILLS) }

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(ShinobiSurface.copy(alpha = 0.94f))
            .border(1.dp, ShinobiBorderLight, RoundedCornerShape(16.dp))
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (ninja != null) {
            val kit = ninja.combat
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                // barras proporcionais ao maior valor entre os ninjas disponíveis
                StatTile("VIDA", "${kit.displayHp}", kit.displayHp, roster.maxOfOrNull { it.combat.displayHp }, ShinobiEmerald, Modifier.weight(1f))
                StatTile("ATAQUE", "${kit.displayAtk}", kit.displayAtk, roster.maxOfOrNull { it.combat.displayAtk }, ShinobiOrange, Modifier.weight(1f))
                StatTile("DEFESA", "${kit.displayDef}", kit.displayDef, roster.maxOfOrNull { it.combat.displayDef }, ShinobiSky, Modifier.weight(1f))
                val crit = (kit.critChance * 100f).roundToInt()
                val bestCrit = roster.maxOfOrNull { (it.combat.critChance * 100f).roundToInt() }
                StatTile("CRÍTICO", "$crit%", crit, bestCrit, ShinobiAmberLight, Modifier.weight(1f))
            }

            val tabs = InfoTab.values().filter { it != InfoTab.PASSIVES || kit.passiveDisplayList.isNotEmpty() }
            val activeTab = if (tab in tabs) tab else InfoTab.SKILLS
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(ShinobiBgDeep)
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                tabs.forEach { item ->
                    val on = item == activeTab
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(34.dp)
                            .testTag("info_tab_${item.name.lowercase()}")
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (on) ShinobiAmber else Color.Transparent)
                            .clickable { tab = item },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (item == InfoTab.CHASES) "${item.label} (${kit.chaseDisplayList.size})" else item.label,
                            style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
                            fontWeight = FontWeight.Bold,
                            color = if (on) ShinobiBgDeep else ShinobiTextSecondary,
                            maxLines = 1,
                        )
                    }
                }
            }

            // cada ninja e cada aba começam do topo da rolagem
            key(ninja.id, activeTab) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    when (activeTab) {
                        InfoTab.SKILLS -> SkillCards(ninja, accent, viewModel)
                        InfoTab.CHASES -> ChaseCards(ninja, viewModel)
                        InfoTab.PASSIVES -> PassiveCards(ninja, viewModel)
                    }
                }
            }
        } else {
            Spacer(modifier = Modifier.weight(1f))
        }

        if (!loadError.isNullOrBlank()) {
            Text(
                text = loadError,
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                color = Color(0xFFFECDD3),
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(ShinobiRose.copy(alpha = 0.18f))
                    .padding(horizontal = 8.dp, vertical = 5.dp),
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
                .testTag("select_confirm_button")
                .clip(RoundedCornerShape(12.dp))
                .background(
                    Brush.horizontalGradient(
                        colors = if (confirmDisabled) {
                            listOf(ShinobiAmber.copy(alpha = 0.42f), ShinobiOrange.copy(alpha = 0.42f))
                        } else {
                            listOf(ShinobiAmber, ShinobiOrange)
                        }
                    )
                )
                .clickable(enabled = !confirmDisabled) { onConfirm() }
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = confirmLabel,
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp),
                color = ShinobiBgDeep,
                fontWeight = FontWeight.Black,
                textAlign = TextAlign.Center,
                maxLines = 2,
            )
        }
    }
}

@Composable
private fun StatTile(
    label: String,
    value: String,
    amount: Int,
    best: Int?,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val fraction = (amount.toFloat() / (best ?: amount).coerceAtLeast(1)).coerceIn(0f, 1f)
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(ShinobiBgDeep)
            .padding(horizontal = 5.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.5.sp),
            color = ShinobiTextMuted,
            maxLines = 1,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium.copy(fontSize = 14.sp),
            fontWeight = FontWeight.Black,
            color = Color.White,
            maxLines = 1,
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(CircleShape)
                .background(ShinobiBorder),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(fraction)
                    .background(color),
            )
        }
    }
}

@Composable
private fun SkillCards(
    ninja: NinjaRosterEntry,
    accent: Color,
    viewModel: ShinobiViewModel,
) {
    val kit = ninja.combat
    val actions = buildList {
        add(kit.attack)
        if (kit.hasDistinctSkill) add(kit.skill)
        add(kit.ultimate)
    }
    actions.forEach { action ->
        val iconKey = when (action.slot) {
            ActionChoice.ATTACK -> SkillIconResolver.ATTACK
            ActionChoice.SKILL -> SkillIconResolver.SKILL
            ActionChoice.ULTIMATE -> SkillIconResolver.ULTIMATE
        }
        val isUlt = action.slot == ActionChoice.ULTIMATE
        // mesma escala de chakra exibida no HUD da batalha (0 a 1000)
        val cost = if (action.chakraCost > 0) "Chakra ${action.chakraCost * 10}" else "Sem custo"
        val details = buildList {
            add("Provoca ${CombatParser.CHASE_STATE_LABELS[action.causesState] ?: "Queda"}")
            if (action.statusEffects.isNotEmpty()) {
                add(action.statusEffects.joinToString(", ") { it.label })
            }
        }.joinToString(" · ")

        DetailCard(
            tag = action.slotLabel,
            tagColor = if (isUlt) ShinobiAmberLight else accent,
            trailing = cost,
            title = action.name,
            body = action.description,
            footer = details,
            icon = rememberSkillIcon(ninja, iconKey, viewModel),
            highlight = isUlt,
        )
    }
}

@Composable
private fun rememberSkillIcon(
    ninja: NinjaRosterEntry,
    key: String,
    viewModel: ShinobiViewModel,
): ImageBitmap? = rememberResourceBitmap(ninja.skillIconRefs[key], viewModel, maxDim = 192)

@Composable
private fun ChaseCards(ninja: NinjaRosterEntry, viewModel: ShinobiViewModel) {
    val kit = ninja.combat
    if (kit.chaseDisplayList.isEmpty()) {
        Text(
            text = "Este ninja não tem perseguições.",
            style = MaterialTheme.typography.labelMedium,
            color = ShinobiTextMuted,
        )
        return
    }
    Text(
        text = "Entram em combo quando o alvo está no estado indicado.",
        style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
        color = ShinobiTextMuted,
    )
    kit.chaseDisplayList.forEachIndexed { index, chase ->
        DetailCard(
            icon = rememberSkillIcon(ninja, SkillIconResolver.chaseKey(index), viewModel),
            tag = "Perseguição",
            tagColor = ShinobiSky,
            trailing = null,
            title = chase.name,
            body = "Ativa em: ${chase.requiresLabels.joinToString(" ou ")}",
            footer = buildList {
                add("Provoca ${chase.causesLabel}")
                if (chase.effects.isNotEmpty()) add(chase.effects.joinToString(", "))
            }.joinToString(" · "),
        )
    }
}

@Composable
private fun PassiveCards(ninja: NinjaRosterEntry, viewModel: ShinobiViewModel) {
    val kit = ninja.combat
    Text(
        text = "Texto da ficha original. A batalha ainda não aplica os efeitos passivos; " +
            "só as perseguições listadas em Combos.",
        style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
        color = ShinobiTextMuted,
    )
    kit.passiveDisplayList.forEachIndexed { index, passive ->
        DetailCard(
            icon = rememberSkillIcon(ninja, SkillIconResolver.passiveKey(index), viewModel),
            tag = passive.slotLabel,
            tagColor = ShinobiTextSecondary,
            trailing = null,
            title = passive.name,
            body = passive.desc.orEmpty(),
            footer = null,
        )
    }
}

@Composable
private fun DetailCard(
    tag: String,
    tagColor: Color,
    trailing: String?,
    title: String,
    body: String,
    footer: String?,
    icon: ImageBitmap? = null,
    highlight: Boolean = false,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(ShinobiSurfaceElevated)
            .border(
                width = 1.dp,
                color = if (highlight) ShinobiAmber.copy(alpha = 0.65f) else ShinobiBorderLight,
                shape = RoundedCornerShape(10.dp),
            )
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (icon != null) {
                Image(
                    bitmap = icon,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .border(1.5.dp, ShinobiAmberLight, CircleShape),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = tag.uppercase(),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                    fontWeight = FontWeight.Bold,
                    color = tagColor,
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 13.sp, lineHeight = 16.sp),
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                )
            }
            if (trailing != null) {
                Text(
                    text = trailing,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = ShinobiSky,
                )
            }
        }
        if (body.isNotBlank()) {
            Text(
                text = body,
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.5.sp, lineHeight = 15.sp),
                color = ShinobiTextSecondary,
            )
        }
        if (!footer.isNullOrBlank()) {
            Text(
                text = footer,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                color = ShinobiAmberLight,
            )
        }
    }
}

@Composable
private fun SquadSlots(
    teamCount: Int,
    picks: List<NinjaRosterEntry>,
    enabled: Boolean,
    viewModel: ShinobiViewModel,
    onRemovePick: (Int) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        repeat(teamCount) { slot ->
            val pick = picks.getOrNull(slot)
            val faceBmp = rememberResourceBitmap(pick?.previewFaceRef, viewModel, maxDim = 160)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(52.dp)
                    .testTag("squad_slot_$slot")
                    .clip(RoundedCornerShape(10.dp))
                    .background(ShinobiSurface.copy(alpha = if (pick != null) 1f else 0.5f))
                    .border(
                        1.dp,
                        if (pick != null) ShinobiAmber else ShinobiBorderLight,
                        RoundedCornerShape(10.dp),
                    )
                    .clickable(enabled = pick != null && enabled) { onRemovePick(slot) },
                contentAlignment = Alignment.Center,
            ) {
                if (pick == null) {
                    Text(
                        text = "${slot + 1}º ninja",
                        style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                        color = ShinobiTextMuted,
                    )
                } else {
                    if (faceBmp != null) {
                        Image(
                            bitmap = faceBmp,
                            contentDescription = pick.name,
                            contentScale = ContentScale.Crop,
                            alignment = Alignment.TopCenter,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    Text(
                        text = "${slot + 1}º ✕",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .background(Color.Black.copy(alpha = 0.75f))
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
            }
        }
    }
}
