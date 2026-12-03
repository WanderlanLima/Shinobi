package com.example.ui

import androidx.compose.runtime.collectAsState

import com.example.model.AiDifficulty

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.SportsKabaddi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.GameMode
import com.example.model.NinjaRosterEntry
import com.example.model.NinjaSourceType
import com.example.model.TeamSize
import com.example.ui.theme.*

private data class EmberSeed(
    val leftFraction: Float,
    val phaseOffset: Float,
    val speedFactor: Float,
    val radiusDp: Float,
)

@Composable
fun MenuScreen(
    roster: List<NinjaRosterEntry>,
    teamSize: TeamSize,
    viewModel: ShinobiViewModel,
    onChangeTeamSize: (TeamSize) -> Unit,
    onStartMode: (GameMode) -> Unit,
) {
    val aiDifficulty = viewModel.uiState.collectAsState().value.aiDifficulty
    var showHelp by remember { mutableStateOf(false) }
    val embers = remember {
        List(14) { i ->
            EmberSeed(
                leftFraction = (6f + ((i * 7.3f) % 88f)) / 100f,
                phaseOffset = ((i * 0.7f) % 6.5f) / 6.5f,
                speedFactor = 6.5f / (5.5f + (i % 4) * 1.4f),
                radiusDp = if (i % 3 == 0) 2.5f else 1.5f,
            )
        }
    }

    val infiniteTransition = rememberInfiniteTransition(label = "menu_embers")
    val emberProgress by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 6500, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "ember_cycle",
    )

    val importedCount = roster.count {
        it.source == NinjaSourceType.IMPORTED_PHASER || it.source == NinjaSourceType.IMPORTED_LEGACY
    }
    val repoCount = roster.count { it.source == NinjaSourceType.REPO }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ShinobiBg)
    ) {
        // Atmospheric night backdrop + rising embers
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(ShinobiBgDeep, Color(0xFF111A36), Color(0xFF0D1326)),
                )
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x6B2D4C98), Color.Transparent),
                    center = Offset(size.width * 0.22f, size.height * 0.18f),
                    radius = size.maxDimension * 0.6f,
                ),
                center = Offset(size.width * 0.22f, size.height * 0.18f),
                radius = size.maxDimension * 0.6f,
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x33D97706), Color.Transparent),
                    center = Offset(size.width * 0.82f, size.height * 0.82f),
                    radius = size.maxDimension * 0.55f,
                ),
                center = Offset(size.width * 0.82f, size.height * 0.82f),
                radius = size.maxDimension * 0.55f,
            )

            for (e in embers) {
                val t = (emberProgress * e.speedFactor + e.phaseOffset) % 1f
                val y = size.height * (1.05f - t * 1.15f)
                val x = size.width * e.leftFraction + t * 28.dp.toPx()
                val alpha = when {
                    t < 0.15f -> t / 0.15f
                    t > 0.8f -> (1f - t) / 0.2f
                    else -> 1f
                }.coerceIn(0f, 1f) * 0.8f
                val r = e.radiusDp.dp.toPx()
                drawCircle(
                    color = ShinobiAmber.copy(alpha = alpha * 0.35f),
                    radius = r * 2.5f,
                    center = Offset(x, y),
                )
                drawCircle(
                    color = ShinobiAmberLight.copy(alpha = alpha),
                    radius = r,
                    center = Offset(x, y),
                )
            }
        }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
        ) {
            val isCompactHeight = maxHeight < 500.dp
            val isSideBySide = maxWidth >= 600.dp
            val spriteHeight = if (isCompactHeight) 96.dp else 130.dp

            val topPad = if (isCompactHeight) 56.dp else 64.dp
            val horizPad = if (isCompactHeight) 20.dp else 24.dp
            val botPad = if (isCompactHeight) 12.dp else 24.dp

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(start = horizPad, end = horizPad, top = topPad, bottom = botPad),
                contentAlignment = Alignment.Center,
            ) {
                if (isSideBySide) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 1152.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(if (isCompactHeight) 20.dp else 40.dp),
                    ) {
                        HeroAndCrewSection(
                            roster = roster,
                            repoCount = repoCount,
                            importedCount = importedCount,
                            viewModel = viewModel,
                            spriteHeight = spriteHeight,
                            compact = isCompactHeight,
                            modifier = Modifier.weight(1f),
                        )
                        ActionButtonsColumn(
                            teamSize = teamSize,
                            onChangeTeamSize = onChangeTeamSize,
                            aiDifficulty = aiDifficulty,
                            onChangeDifficulty = viewModel::setAiDifficulty,
                            onStartMode = onStartMode,
                            onHelp = { showHelp = true },
                            modifier = Modifier.width(if (isCompactHeight) 300.dp else 360.dp),
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(24.dp),
                    ) {
                        HeroAndCrewSection(
                            roster = roster,
                            repoCount = repoCount,
                            importedCount = importedCount,
                            viewModel = viewModel,
                            spriteHeight = spriteHeight,
                            compact = isCompactHeight,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        ActionButtonsColumn(
                            teamSize = teamSize,
                            onChangeTeamSize = onChangeTeamSize,
                            aiDifficulty = aiDifficulty,
                            onChangeDifficulty = viewModel::setAiDifficulty,
                            onStartMode = onStartMode,
                            onHelp = { showHelp = true },
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 460.dp)
                                .align(Alignment.CenterHorizontally),
                        )
                    }
                }
            }
        }

        if (showHelp) HowToPlayScreen(onClose = { showHelp = false })
    }
}

@Composable
private fun HeroAndCrewSection(
    roster: List<NinjaRosterEntry>,
    repoCount: Int,
    importedCount: Int,
    viewModel: ShinobiViewModel,
    spriteHeight: Dp,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 14.dp),
    ) {
        val subtitleParts = buildString {
            append("Artilharia ninja por turnos · ${roster.size} ninjas disponíveis")
            if (repoCount > 0) append(" · $repoCount do repositório")
            if (importedCount > 0) append(" · $importedCount importado(s)")
        }
        Text(
            text = subtitleParts,
            style = MaterialTheme.typography.labelMedium,
            color = ShinobiAmberLight.copy(alpha = 0.9f),
        )

        val titleSize = if (compact) 36.sp else 52.sp
        val titleLine = if (compact) 33.sp else 47.sp

        Column {
            Text(
                text = "SHINOBI",
                style = TextStyle(
                    fontFamily = DisplayFontFamily,
                    fontWeight = FontWeight.Black,
                    fontSize = titleSize,
                    lineHeight = titleLine,
                    brush = Brush.verticalGradient(
                        colors = listOf(Color(0xFFFEF3C7), Color(0xFFFCD34D), Color(0xFFF97316))
                    ),
                ),
            )
            Text(
                text = "ARTILLERY",
                style = TextStyle(
                    fontFamily = DisplayFontFamily,
                    fontWeight = FontWeight.Black,
                    fontSize = titleSize,
                    lineHeight = titleLine,
                    color = Color.White,
                ),
            )
        }

        Text(
            text = "Mire por arraste, domine o vento, destrua o terreno e encadeie combos de perseguição e técnicas Ôgi sincronizadas em tempo real.",
            style = if (compact) MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, lineHeight = 16.sp) else MaterialTheme.typography.bodyLarge,
            color = ShinobiTextSecondary,
            modifier = Modifier.widthIn(max = 440.dp),
        )

        if (roster.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                roster.take(5).forEach { ninja ->
                    SpritePreview(
                        ninja = ninja,
                        viewModel = viewModel,
                        heightDp = spriteHeight,
                    )
                }
            }
        }
    }
}

@Composable
private fun ActionButtonsColumn(
    teamSize: TeamSize,
    onChangeTeamSize: (TeamSize) -> Unit,
    aiDifficulty: AiDifficulty,
    onChangeDifficulty: (AiDifficulty) -> Unit,
    onStartMode: (GameMode) -> Unit,
    onHelp: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1v1 / 3v3 segmented selector
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(ShinobiSurface.copy(alpha = 0.9f))
                .border(1.dp, ShinobiBorderLight, RoundedCornerShape(12.dp))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            listOf(TeamSize.SOLO to "Duelo 1x1", TeamSize.SQUAD to "Equipes 3x3").forEach { (size, label) ->
                val selected = teamSize == size
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(if (selected) ShinobiAmber else Color.Transparent)
                        .testTag(if (size == TeamSize.SOLO) "team_size_1v1_button" else "team_size_3v3_button")
                        .clickable { onChangeTeamSize(size) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.titleMedium.copy(fontSize = 14.sp),
                        fontWeight = FontWeight.Bold,
                        color = if (selected) ShinobiBgDeep else ShinobiTextSecondary,
                    )
                }
            }
        }

        // Nível do computador (vale para o modo contra a IA)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(ShinobiSurface.copy(alpha = 0.9f))
                .border(1.dp, ShinobiBorderLight, RoundedCornerShape(12.dp))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            AiDifficulty.entries.forEach { level ->
                val selected = aiDifficulty == level
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 40.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(if (selected) ShinobiAmber else Color.Transparent)
                        .testTag("ai_level_${level.name.lowercase()}")
                        .clickable { onChangeDifficulty(level) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "IA ${level.label}",
                        style = MaterialTheme.typography.titleMedium.copy(fontSize = 13.sp),
                        fontWeight = FontWeight.Bold,
                        color = if (selected) ShinobiBgDeep else ShinobiTextSecondary,
                    )
                }
            }
        }

        // Player vs IA
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 60.dp)
                .testTag("mode_ia_button")
                .clip(RoundedCornerShape(12.dp))
                .clickable { onStartMode(GameMode.IA) },
            shape = RoundedCornerShape(12.dp),
            color = Color.Transparent,
            border = BorderStroke(1.dp, ShinobiAmberLight.copy(alpha = 0.5f)),
        ) {
            Row(
                modifier = Modifier
                    .background(Brush.horizontalGradient(listOf(ShinobiAmber, ShinobiOrange)))
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.SportsKabaddi,
                        contentDescription = "Player vs IA",
                        tint = ShinobiBgDeep,
                        modifier = Modifier.size(20.dp),
                    )
                    Column {
                        Text(
                            text = "Player vs IA",
                            style = MaterialTheme.typography.titleMedium,
                            color = ShinobiBgDeep,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = if (teamSize == TeamSize.SQUAD) {
                                "Monte seu trio; a IA escolhe os 3 ninjas dela"
                            } else {
                                "Batalha tática contra oponente controlado por IA"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = ShinobiBgDeep.copy(alpha = 0.8f),
                        )
                    }
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = ShinobiBgDeep,
                )
            }
        }

        // Player vs Player Local
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 60.dp)
                .testTag("mode_local_button")
                .clip(RoundedCornerShape(12.dp))
                .clickable { onStartMode(GameMode.LOCAL) },
            shape = RoundedCornerShape(12.dp),
            color = Color(0xE6151F3B),
            border = BorderStroke(1.dp, ShinobiBorderLight),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Group,
                        contentDescription = "Player vs Player Local",
                        tint = ShinobiSky,
                        modifier = Modifier.size(20.dp),
                    )
                    Column {
                        Text(
                            text = "Player vs Player Local",
                            style = MaterialTheme.typography.titleMedium,
                            color = ShinobiTextPrimary,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = if (teamSize == TeamSize.SQUAD) {
                                "Cada jogador monta um trio no mesmo dispositivo"
                            } else {
                                "Dois jogadores no mesmo dispositivo por turnos"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = ShinobiTextMuted,
                        )
                    }
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = ShinobiTextMuted,
                )
            }
        }

        // Regras do jogo
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("how_to_play_button")
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onHelp),
            shape = RoundedCornerShape(12.dp),
            color = Color.Transparent,
            border = BorderStroke(1.dp, ShinobiBorderLight),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.MenuBook,
                    contentDescription = null,
                    tint = ShinobiAmberLight,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = "Como jogar",
                    style = MaterialTheme.typography.titleMedium,
                    color = ShinobiTextPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}
