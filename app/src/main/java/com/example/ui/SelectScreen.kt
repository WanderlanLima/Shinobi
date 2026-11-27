package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.engine.CombatParser
import com.example.engine.TeamPicker
import com.example.model.*
import com.example.ui.theme.*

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

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ShinobiBg)
    ) {
        // Dynamic elemental glow backdrop
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawRect(
                brush = Brush.linearGradient(
                    colors = listOf(ShinobiBgDeep, Color(0xFF121B38), ShinobiBg),
                )
            )
            if (selected != null) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(accent.copy(alpha = 0.22f), Color.Transparent),
                        center = Offset(size.width * 0.28f, size.height * 0.58f),
                        radius = size.maxDimension * 0.58f,
                    ),
                    center = Offset(size.width * 0.28f, size.height * 0.58f),
                    radius = size.maxDimension * 0.58f,
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
        ) {
            // Top Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ShinobiBg.copy(alpha = 0.8f))
                    .border(width = 1.dp, color = ShinobiBorder.copy(alpha = 0.8f))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("select_back_button")
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(enabled = !loadingMatch) { handleBack() },
                        shape = RoundedCornerShape(10.dp),
                        color = ShinobiSurface,
                        border = BorderStroke(1.dp, ShinobiBorderLight),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                                contentDescription = "Voltar",
                                tint = ShinobiTextPrimary,
                            )
                        }
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stepTitle,
                            style = MaterialTheme.typography.headlineMedium,
                            color = ShinobiAmberLight,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (step == 1 && firstTeam.isNotEmpty()) {
                            Text(
                                text = "Jogador 1 confirmado: ${firstTeam.joinToString(", ") { it.name.split(" ").first() }}",
                                style = MaterialTheme.typography.labelMedium,
                                color = ShinobiTextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        } else if (aiBuildsTeam) {
                            Text(
                                text = "A IA escolhe o time dela ao iniciar",
                                style = MaterialTheme.typography.labelMedium,
                                color = ShinobiTextMuted,
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                Surface(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("select_import_button")
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(enabled = !loadingMatch) { onOpenImport() },
                    shape = RoundedCornerShape(10.dp),
                    color = ShinobiSurface,
                    border = BorderStroke(1.dp, ShinobiBorderLight),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Upload,
                            contentDescription = "Importar Ninja",
                            tint = ShinobiTextSecondary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "Importar Ninja",
                            style = MaterialTheme.typography.labelMedium,
                            color = ShinobiTextPrimary,
                        )
                    }
                }
            }

            // Main Split Workspace
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(14.dp)
            ) {
                val containerWidth = maxWidth
                val isWide = containerWidth >= 640.dp

                if (isWide) {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        ShowcasePanel(
                            selected = selected,
                            accent = accent,
                            viewModel = viewModel,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        )
                        RosterAndConfirmPanel(
                            roster = roster,
                            selected = selected,
                            picks = picks,
                            firstTeam = firstTeam,
                            step = step,
                            isSquad = isSquad,
                            teamCount = teamCount,
                            maxCopies = maxCopies,
                            loadingMatch = loadingMatch,
                            loadError = loadError,
                            confirmLabel = confirmLabel,
                            confirmDisabled = confirmDisabled,
                            isWide = true,
                            viewModel = viewModel,
                            onSelectNinja = { selected = it },
                            onRemovePick = { slot -> picks = picks.filterIndexed { i, _ -> i != slot } },
                            onConfirm = handleConfirm,
                            modifier = Modifier
                                .width(if (containerWidth >= 900.dp) 380.dp else 340.dp)
                                .fillMaxHeight(),
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        ShowcasePanel(
                            selected = selected,
                            accent = accent,
                            viewModel = viewModel,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                        )
                        RosterAndConfirmPanel(
                            roster = roster,
                            selected = selected,
                            picks = picks,
                            firstTeam = firstTeam,
                            step = step,
                            isSquad = isSquad,
                            teamCount = teamCount,
                            maxCopies = maxCopies,
                            loadingMatch = loadingMatch,
                            loadError = loadError,
                            confirmLabel = confirmLabel,
                            confirmDisabled = confirmDisabled,
                            isWide = false,
                            viewModel = viewModel,
                            onSelectNinja = { selected = it },
                            onRemovePick = { slot -> picks = picks.filterIndexed { i, _ -> i != slot } },
                            onConfirm = handleConfirm,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ShowcasePanel(
    selected: NinjaRosterEntry?,
    accent: Color,
    viewModel: ShinobiViewModel,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = ShinobiSurface.copy(alpha = 0.72f),
        border = BorderStroke(1.dp, ShinobiBorder),
    ) {
        if (selected == null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "Selecione um ninja na lista ao lado.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = ShinobiTextMuted,
                )
            }
            return@Surface
        }

        val artBitmap = rememberResourceBitmap(selected.previewArtRef, viewModel, maxDim = 900)

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val showcaseWide = maxWidth >= 480.dp

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                @Composable
                fun ArtBox(boxMod: Modifier) {
                    Box(
                        modifier = boxMod
                            .clip(RoundedCornerShape(10.dp))
                            .background(ShinobiBgDeep.copy(alpha = 0.65f))
                            .padding(10.dp),
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        if (artBitmap != null) {
                            Image(
                                bitmap = artBitmap,
                                contentDescription = selected.name,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            SpritePreview(
                                ninja = selected,
                                viewModel = viewModel,
                                heightDp = if (showcaseWide) 210.dp else 170.dp,
                            )
                        }
                    }
                }

                @Composable
                fun IdentityAndSkills(colMod: Modifier) {
                    Column(
                        modifier = colMod,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = selected.name,
                                style = MaterialTheme.typography.displayMedium.copy(
                                    fontSize = if (showcaseWide) 32.sp else 28.sp,
                                    lineHeight = 34.sp,
                                ),
                                color = Color.White,
                            )

                            Text(
                                text = buildAnnotatedString {
                                    withStyle(SpanStyle(color = accent, fontWeight = FontWeight.Bold)) {
                                        append(selected.combat.natureLabel)
                                    }
                                    append(" · ${selected.combat.roleLabel}")
                                    append(" · HP ${selected.combat.displayHp} (${selected.combat.maxHp} Arena)")
                                    append(" · ATK ${selected.combat.displayAtk}")
                                    append(" · DEF ${selected.combat.displayDef}")
                                    if (!selected.formatLabel.isNullOrBlank()) {
                                        append(" · ${selected.formatLabel}")
                                    }
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = ShinobiTextSecondary,
                            )
                        }

                        // Skills Breakdown
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(width = 1.dp, color = ShinobiBorder.copy(alpha = 0.85f), shape = RoundedCornerShape(10.dp))
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Surface(
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(8.dp),
                                    color = ShinobiBgDeep.copy(alpha = 0.72f),
                                ) {
                                    Column(modifier = Modifier.padding(10.dp)) {
                                        Text(
                                            text = "${selected.combat.attack.slotLabel}: ${selected.combat.attack.name}",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = ShinobiAmberLight,
                                        )
                                        val fx = selected.combat.attack.statusEffects.joinToString(", ") { it.label }
                                        Text(
                                            text = "Causa ${CombatParser.CHASE_STATE_LABELS[selected.combat.attack.causesState]}" +
                                                if (fx.isNotEmpty()) " · $fx" else "",
                                            style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                                            color = ShinobiTextMuted,
                                        )
                                    }
                                }

                                Surface(
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(8.dp),
                                    color = ShinobiBgDeep.copy(alpha = 0.72f),
                                ) {
                                    Column(modifier = Modifier.padding(10.dp)) {
                                        Text(
                                            text = "Ôgi: ${selected.combat.ultimate.name}",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = ShinobiAmberLight,
                                        )
                                        val fx = selected.combat.ultimate.statusEffects.joinToString(", ") { it.label }
                                        Text(
                                            text = "Dano ×2 · Causa ${CombatParser.CHASE_STATE_LABELS[selected.combat.ultimate.causesState]}" +
                                                if (fx.isNotEmpty()) " · $fx" else "",
                                            style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                                            color = ShinobiTextMuted,
                                        )
                                    }
                                }
                            }

                            if (selected.combat.chaseDisplayList.isNotEmpty()) {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(8.dp),
                                    color = ShinobiBgDeep.copy(alpha = 0.72f),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Text(
                                            text = "Perseguições Dinâmicas",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = ShinobiSky,
                                        )
                                        selected.combat.chaseDisplayList.forEach { ch ->
                                            Text(
                                                text = buildAnnotatedString {
                                                    withStyle(SpanStyle(color = Color.White, fontWeight = FontWeight.SemiBold)) {
                                                        append(ch.name)
                                                    }
                                                    append(" — Requer ${ch.requiresLabels.joinToString(" / ")} → Causa ${ch.causesLabel}")
                                                    if (ch.effects.isNotEmpty()) {
                                                        append(" · ${ch.effects.joinToString(", ")}")
                                                    }
                                                },
                                                style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                                                color = ShinobiTextMuted,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (showcaseWide) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        ArtBox(Modifier.size(width = 220.dp, height = 240.dp))
                        IdentityAndSkills(Modifier.weight(1f))
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        ArtBox(Modifier.fillMaxWidth().height(185.dp))
                        IdentityAndSkills(Modifier.fillMaxWidth())
                    }
                }

                // Detected roles + compact idle sprite
                if (selected.previewArtRef != null && selected.previewIdleSheetRef != null) {
                    val rolesList = listOfNotNull(
                        selected.roles.idle?.let { "idle" },
                        selected.roles.move?.let { "move" },
                        selected.roles.attack?.let { "attack" },
                        if (selected.roles.skills.isNotEmpty()) "${selected.roles.skills.size} skill(s)" else null,
                        selected.roles.ultimate?.let { "ultimate" },
                        selected.roles.chase?.let { "chase" },
                        selected.roles.hurt?.let { "hurt" },
                        selected.roles.die?.let { "die" },
                        selected.roles.win?.let { "win" },
                    ).joinToString(" · ")

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(width = 1.dp, color = ShinobiBorder.copy(alpha = 0.7f), shape = RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "Papéis detectados: $rolesList",
                            style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                            color = ShinobiTextMuted,
                            modifier = Modifier.weight(1f),
                        )
                        SpritePreview(
                            ninja = selected,
                            viewModel = viewModel,
                            heightDp = 68.dp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RosterAndConfirmPanel(
    roster: List<NinjaRosterEntry>,
    selected: NinjaRosterEntry?,
    picks: List<NinjaRosterEntry>,
    firstTeam: List<NinjaRosterEntry>,
    step: Int,
    isSquad: Boolean,
    teamCount: Int,
    maxCopies: Int,
    loadingMatch: Boolean,
    loadError: String?,
    confirmLabel: String,
    confirmDisabled: Boolean,
    isWide: Boolean,
    viewModel: ShinobiViewModel,
    onSelectNinja: (NinjaRosterEntry) -> Unit,
    onRemovePick: (Int) -> Unit,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val gridMod = if (isWide) {
            Modifier
                .weight(1f)
                .fillMaxWidth()
        } else {
            Modifier
                .fillMaxWidth()
                .heightIn(max = 210.dp)
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(if (isWide) 3 else 4),
            modifier = gridMod,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(roster, key = { it.id }) { n ->
                val isSelected = selected?.id == n.id
                val isFirst = !isSquad && step == 1 && firstTeam.firstOrNull()?.id == n.id
                val pickedCount = picks.count { it.id == n.id }
                val faceBmp = rememberResourceBitmap(n.previewFaceRef, viewModel, maxDim = 256)

                Box(
                    modifier = Modifier
                        .aspectRatio(1f)
                        .scale(if (isSelected) 1.02f else 1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(ShinobiSurfaceElevated)
                        .border(
                            width = 2.dp,
                            color = if (isSelected) ShinobiAmber else ShinobiBorderLight,
                            shape = RoundedCornerShape(12.dp),
                        )
                        .testTag("ninja_card_${n.id}")
                        .clickable(enabled = !loadingMatch) { onSelectNinja(n) },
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
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = n.name.take(2).uppercase(),
                                style = MaterialTheme.typography.titleMedium,
                                color = ShinobiTextMuted,
                            )
                        }
                    }

                    if (isSquad && pickedCount > 0) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(4.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(ShinobiAmber)
                                .padding(horizontal = 5.dp, vertical = 1.dp),
                        ) {
                            Text(
                                text = if (pickedCount > 1) "×$pickedCount" else "NO TIME",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                                color = ShinobiBgDeep,
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.88f))
                                )
                            )
                            .padding(start = 6.dp, end = 6.dp, top = 16.dp, bottom = 5.dp),
                    ) {
                        Column {
                            Text(
                                text = n.name.split(" ").first(),
                                style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (isFirst) {
                                Text(
                                    text = "P1",
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                                    color = ShinobiAmberLight,
                                )
                            }
                        }
                    }
                }
            }
        }

        if (!loadError.isNullOrBlank()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(8.dp),
                color = ShinobiRose.copy(alpha = 0.15f),
                border = BorderStroke(1.dp, ShinobiRose.copy(alpha = 0.45f)),
            ) {
                Text(
                    text = loadError,
                    style = MaterialTheme.typography.labelMedium,
                    color = Color(0xFFFECDD3),
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                )
            }
        }

        if (isSquad) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    repeat(teamCount) { slot ->
                        val pick = picks.getOrNull(slot)
                        val faceBmp = pick?.let { rememberResourceBitmap(it.previewFaceRef, viewModel, maxDim = 160) }
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .height(54.dp)
                                .testTag("squad_slot_$slot")
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(enabled = pick != null && !loadingMatch) { onRemovePick(slot) },
                            shape = RoundedCornerShape(8.dp),
                            color = if (pick != null) ShinobiSurface else ShinobiSurface.copy(alpha = 0.45f),
                            border = BorderStroke(1.dp, if (pick != null) ShinobiAmber.copy(alpha = 0.7f) else ShinobiBorderLight),
                        ) {
                            if (pick != null) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(horizontal = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    if (faceBmp != null) {
                                        Image(
                                            bitmap = faceBmp,
                                            contentDescription = pick.name,
                                            contentScale = ContentScale.Crop,
                                            alignment = Alignment.TopCenter,
                                            modifier = Modifier
                                                .size(34.dp)
                                                .clip(RoundedCornerShape(6.dp)),
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = pick.name.split(" ").first(),
                                            style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = "✕ remover",
                                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                                            color = ShinobiTextMuted,
                                        )
                                    }
                                }
                            } else {
                                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Text(
                                        text = "${slot + 1}º ninja",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = ShinobiTextMuted,
                                    )
                                }
                            }
                        }
                    }
                }
                Text(
                    text = "A ordem define os turnos e a prioridade na perseguição." +
                        if (maxCopies > 1) " Há poucos ninjas, então é permitido repetir." else "",
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 10.5.sp),
                    color = ShinobiTextMuted,
                )
            }
        }

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .testTag("select_confirm_button")
                .clip(RoundedCornerShape(12.dp))
                .clickable(enabled = !confirmDisabled) { onConfirm() },
            shape = RoundedCornerShape(12.dp),
            color = Color.Transparent,
        ) {
            Box(
                modifier = Modifier
                    .background(
                        Brush.horizontalGradient(
                            colors = if (confirmDisabled) {
                                listOf(ShinobiAmber.copy(alpha = 0.42f), ShinobiOrange.copy(alpha = 0.42f))
                            } else {
                                listOf(ShinobiAmber, ShinobiOrange)
                            }
                        )
                    )
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (loadingMatch) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = ShinobiBgDeep,
                        )
                        Text(
                            text = "Carregando sprites e efeitos...",
                            style = MaterialTheme.typography.titleMedium.copy(fontSize = 14.sp),
                            color = ShinobiBgDeep,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                } else {
                    Text(
                        text = confirmLabel,
                        style = MaterialTheme.typography.titleMedium.copy(fontSize = 14.sp),
                        color = ShinobiBgDeep,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}
