package com.example.ui

import android.content.Context
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.view.Surface
import android.view.View
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.geometry.Offset as ComposeOffset
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.zIndex
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.engine.CombatParser
import com.example.engine.ShinobiBattleEngine
import com.example.engine.Wind
import com.example.model.*
import com.example.ui.theme.*
import kotlin.math.ceil
import kotlin.math.min

@Composable
fun BattleScreen(
    teams: Pair<List<LoadedNinjaRuntime>, List<LoadedNinjaRuntime>>,
    mode: GameMode,
    matchKey: Int,
    viewModel: ShinobiViewModel,
    onRematch: () -> Unit,
    onChangeNinjas: () -> Unit,
    onExitToMenu: () -> Unit,
) {
    val context = LocalContext.current
    val appState by viewModel.uiState.collectAsState()
    val muted = appState.audioMuted

    var uiSnapshot by remember(matchKey) { mutableStateOf<BattleUiSnapshot?>(null) }

    val engine = remember(teams, mode, matchKey) {
        ShinobiBattleEngine(
            context = context.applicationContext,
            audioEngine = viewModel.audioEngine,
            teams = teams,
            mode = mode,
            onUiUpdate = { snap -> uiSnapshot = snap },
            aiDifficulty = appState.aiDifficulty,
        )
    }

    DisposableEffect(engine) {
        onDispose {
            engine.dispose()
        }
    }

    BackHandler {
        if (uiSnapshot?.cutIn?.active == true) {
            engine.finishCutInVideo()
        } else {
            onExitToMenu()
        }
    }

    val ui = uiSnapshot
    val activeFighter = ui?.fighters?.getOrNull(ui.turnIndex)
    val canPlayerAct = ui != null && ui.phase == BattlePhase.AIM && !(mode == GameMode.IA && ui.activeTeam == 1)
    val ultReady = activeFighter != null && activeFighter.chakra >= 100 && !activeFighter.statuses.techniquesBlocked
    val ultArmed = activeFighter?.armedAction == ActionChoice.ULTIMATE
    val skillCost = activeFighter?.combat?.skill?.chakraCost ?: 40
    val skillReady = activeFighter != null &&
        activeFighter.combat.hasDistinctSkill &&
        activeFighter.chakra >= skillCost &&
        !activeFighter.statuses.techniquesBlocked
    val skillArmed = activeFighter?.armedAction == ActionChoice.SKILL

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ShinobiBg)
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        if (com.example.BuildConfig.IS_DEV) {
            DevLoadReport(
                report = appState.loadReport,
                matchKey = matchKey,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .zIndex(10f)
                    .padding(bottom = 96.dp),
            )
        }
        Column(modifier = Modifier.fillMaxSize()) {
            // Zone 1: Top HUD Strip
            if (ui != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ShinobiHudBar.copy(alpha = 0.96f))
                        .border(width = 1.dp, color = ShinobiBorder)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    // Left: Exit + Team 0 HUD
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Surface(
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("battle_exit_button")
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onExitToMenu() },
                            shape = RoundedCornerShape(10.dp),
                            color = ShinobiSurface,
                            border = BorderStroke(1.dp, ShinobiBorderLight),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ExitToApp,
                                    contentDescription = "Voltar ao menu",
                                    tint = ShinobiTextSecondary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }

                        TeamHud(
                            ui = ui,
                            team = 0,
                            viewModel = viewModel,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }

                    // Center: Round, Utilities & Wind
                    Column(
                        modifier = Modifier.padding(horizontal = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            HudUtilityButton(
                                tag = "battle_recenter_button",
                                icon = Icons.Filled.MyLocation,
                                contentDescription = "Centralizar câmera",
                                onClick = { engine.centerCameraOnActive() },
                            )
                            Text(
                                text = "${ui.round}/${ui.maxRounds}",
                                style = MaterialTheme.typography.headlineMedium.copy(
                                    fontFamily = DisplayFontFamily,
                                    fontWeight = FontWeight.Black,
                                    fontStyle = FontStyle.Italic,
                                    fontSize = 20.sp,
                                    shadow = Shadow(
                                        color = Color(0xE65A1A00),
                                        offset = Offset(0f, 2f),
                                        blurRadius = 2f,
                                    ),
                                ),
                                color = ShinobiAmber,
                                modifier = Modifier.padding(horizontal = 4.dp),
                            )
                            HudUtilityButton(
                                tag = "battle_mute_button",
                                icon = if (muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                                contentDescription = if (muted) "Ativar áudio" else "Silenciar áudio",
                                onClick = { viewModel.toggleMute() },
                            )
                        }

                    }

                    // Right: Team 1 HUD
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.CenterEnd,
                    ) {
                        TeamHud(
                            ui = ui,
                            team = 1,
                            viewModel = viewModel,
                        )
                    }
                }
            }

            // Zone 2: Battlefield Canvas & Floating HUD Overlays
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                key(matchKey) {
                    AndroidView(
                        factory = { ctx -> BattleCanvasView(ctx, engine) },
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("battle_canvas"),
                    )
                }

                // Turno e vento no topo central. É uma Row simples (e não Surface) para os
                // toques continuarem chegando ao campo de batalha.
                if (ui != null) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 6.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(ShinobiHudBar.copy(alpha = 0.72f))
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        val activeName = ui.fighters.getOrNull(ui.turnIndex)?.name?.split(" ")?.first().orEmpty()
                        Text(
                            text = "$activeName · ${ui.timerSec}s",
                            style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                            color = Color.White,
                            maxLines = 1,
                        )
                        WindKunaiIndicator(strength = ui.windStrength, angleDeg = ui.windAngleDeg)
                    }
                }

                // Toque no momento certo: durante o golpe, qualquer toque na tela conta.
                if (ui?.comboTapOpen == true) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("combo_tap_area")
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) { engine.comboTap() },
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        Text(
                            text = "Toque quando o anel ficar verde!",
                            style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp),
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF86EFAC),
                            modifier = Modifier.padding(bottom = 96.dp),
                        )
                    }
                }

                // Sky-Level Combo Banner (Top-Left)
                ui?.comboBanner?.let { banner ->
                    key(banner.key) {
                        var shown by remember { mutableStateOf(false) }
                        LaunchedEffect(Unit) { shown = true }
                        androidx.compose.animation.AnimatedVisibility(
                            visible = shown,
                            enter = slideInHorizontally(initialOffsetX = { -40 }) + fadeIn(),
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(start = 12.dp, top = 46.dp),
                        ) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = Color(0xD9180D06),
                                border = BorderStroke(1.dp, ShinobiAmber.copy(alpha = 0.45f)),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = "▼",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Black,
                                        color = ShinobiAmber,
                                    )
                                    Text(
                                        text = banner.stateLabel,
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                                        color = ShinobiAmberLight,
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(4.dp),
                                        color = Color.Black.copy(alpha = 0.55f),
                                    ) {
                                        Text(
                                            text = banner.skillName,
                                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                                            color = Color.White,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }
                                    Text(
                                        text = "${banner.comboCount} COMBO",
                                        style = MaterialTheme.typography.titleMedium.copy(
                                            fontFamily = DisplayFontFamily,
                                            fontWeight = FontWeight.Black,
                                            fontStyle = FontStyle.Italic,
                                        ),
                                        color = Color(0xFFFDE047),
                                    )
                                }
                            }
                        }
                    }
                }

                // Sky-Level HITS Counter (Top-Right)
                if (ui?.hitsVisible == true) {
                    key(ui.hitsKey) {
                        val popScale = remember { Animatable(1.45f) }
                        LaunchedEffect(Unit) {
                            popScale.animateTo(1f, animationSpec = tween(durationMillis = 180))
                        }
                        Column(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(end = 16.dp, top = 8.dp)
                                .scale(popScale.value),
                            horizontalAlignment = Alignment.End,
                        ) {
                            Text(
                                text = "${ui.hits}",
                                style = MaterialTheme.typography.displayLarge.copy(
                                    fontFamily = DisplayFontFamily,
                                    fontWeight = FontWeight.Black,
                                    fontStyle = FontStyle.Italic,
                                    fontSize = 42.sp,
                                    lineHeight = 38.sp,
                                    shadow = Shadow(
                                        color = Color(0xF2602000),
                                        offset = Offset(0f, 3f),
                                        blurRadius = 2f,
                                    ),
                                ),
                                color = ShinobiAmber,
                            )
                            Text(
                                text = "HITS",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 10.sp,
                                    letterSpacing = 1.5.sp,
                                ),
                                color = ShinobiSky,
                            )
                        }
                    }
                }
            }

            // Zone 3: Bottom Command & Ôgi Card Dock
            if (ui != null) {
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ShinobiHudBar)
                        .border(width = 1.dp, color = ShinobiBorder)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    val dockMaxWidth = maxWidth
                    val isWideDock = dockMaxWidth >= 640.dp
                    // a fila de turnos só aparece quando sobra largura além dos botões
                    val showTurnQueue = dockMaxWidth >= if ((ui.teamSize) > 1) 760.dp else 660.dp

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        // Left: Turn Queue + Movement Controls
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (showTurnQueue) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    ui.turnQueue.forEachIndexed { j, idx ->
                                        val fighter = ui.fighters.getOrNull(idx) ?: return@forEachIndexed
                                        val isCur = j == 0
                                        val faceBmp = rememberResourceBitmap(fighter.faceRef, viewModel, maxDim = 128)
                                        Box(
                                            modifier = Modifier
                                                .size(if (isCur) 30.dp else 22.dp)
                                                .alpha(if (isCur) 1f else 0.75f)
                                                .clip(CircleShape)
                                                .background(ShinobiSurface)
                                                .border(
                                                    width = if (isCur) 2.dp else 1.dp,
                                                    color = if (isCur) Color.White else ShinobiGold2,
                                                    shape = CircleShape,
                                                ),
                                        ) {
                                            if (faceBmp != null) {
                                                Image(
                                                    bitmap = faceBmp,
                                                    contentDescription = fighter.name,
                                                    contentScale = ContentScale.Crop,
                                                    alignment = Alignment.TopCenter,
                                                    modifier = Modifier.fillMaxSize(),
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            MoveHoldButton(
                                tag = "battle_move_left_button",
                                enabled = canPlayerAct,
                                icon = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                                contentDescription = "Mover para esquerda",
                                onHoldChange = { holding -> engine.setMoveDirection(if (holding) -1 else 0) },
                            )
                            MoveHoldButton(
                                tag = "battle_move_right_button",
                                enabled = canPlayerAct,
                                icon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = "Mover para direita",
                                onHoldChange = { holding -> engine.setMoveDirection(if (holding) 1 else 0) },
                            )

                            Column(
                                modifier = Modifier.width(if (isWideDock) 76.dp else 52.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Text(
                                    text = "MOVIMENTO",
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.5.sp),
                                    color = ShinobiTextMuted,
                                    maxLines = 1,
                                )
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(CircleShape)
                                        .background(ShinobiSurface)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxHeight()
                                            .fillMaxWidth(ui.moveRemainingRatio.coerceIn(0f, 1f))
                                            .background(ShinobiAmber)
                                    )
                                }
                            }
                        }

                        // Center Hint on Wide Screens
                        if (dockMaxWidth >= 900.dp) {
                            Text(
                                text = when {
                                    ui.phase == BattlePhase.AIM && canPlayerAct ->
                                        if (ui.slingZoneOnRight) {
                                            "Puxe no lado direito para mirar e solte · Arraste o lado esquerdo para ver o mapa · Pinça para zoom"
                                        } else {
                                            "Puxe no lado esquerdo para mirar e solte · Arraste o lado direito para ver o mapa · Pinça para zoom"
                                        }
                                    ui.phase == BattlePhase.AI -> "Turno do oponente em andamento..."
                                    else -> "Técnica em execução..."
                                },
                                style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                                color = ShinobiTextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 10.dp),
                            )
                        }

                        // Right: Jutsu Button + Always-Visible Horizontal Ôgi Card
                        if (activeFighter != null) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (activeFighter.combat.hasDistinctSkill) {
                                    SkillButton(
                                        fighter = activeFighter,
                                        enabled = canPlayerAct && skillReady,
                                        armed = skillArmed,
                                        ready = skillReady && canPlayerAct,
                                        skillCost = skillCost,
                                        isWideDock = isWideDock,
                                        viewModel = viewModel,
                                        onClick = { engine.selectAction(ActionChoice.SKILL) },
                                    )
                                }

                                OgiActionCard(
                                    fighter = activeFighter,
                                    enabled = canPlayerAct && ultReady,
                                    armed = ultArmed,
                                    ready = ultReady && canPlayerAct,
                                    isWideDock = isWideDock,
                                    viewModel = viewModel,
                                    onClick = { engine.selectAction(ActionChoice.ULTIMATE) },
                                )
                            }
                        }
                    }
                }
            }
        }

        // Ôgi Cut-In Overlay & MP4 Video
        val cutIn = ui?.cutIn
        if (cutIn != null && cutIn.active) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.84f))
                    .testTag("cut_in_overlay")
                    .clickable { engine.finishCutInVideo() },
                contentAlignment = Alignment.Center,
            ) {
                if (!cutIn.showVideo) {
                    val icoBmp = rememberResourceBitmap(cutIn.icoRef, viewModel, maxDim = 256)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 580.dp)
                            .background(
                                Brush.horizontalGradient(
                                    colors = listOf(ShinobiAmber, Color(0xFF381808), Color.Transparent)
                                )
                            )
                            .padding(horizontal = 24.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        if (icoBmp != null) {
                            Image(
                                bitmap = icoBmp,
                                contentDescription = cutIn.skillName,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(64.dp)
                                    .clip(CircleShape)
                                    .border(2.dp, ShinobiAmberLight, CircleShape),
                            )
                        }
                        Column {
                            Text(
                                text = "TÉCNICA ÔGI · ${cutIn.ninjaName}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 1.5.sp,
                                color = ShinobiAmberLight,
                            )
                            Text(
                                text = cutIn.skillName.uppercase(),
                                style = MaterialTheme.typography.displayMedium.copy(fontSize = 30.sp),
                                fontWeight = FontWeight.Black,
                                color = Color.White,
                            )
                        }
                    }
                } else if (cutIn.videoRef != null) {
                    CutInVideoPlayer(
                        videoRef = cutIn.videoRef,
                        muted = muted,
                        onFinished = { engine.finishCutInVideo() },
                    )
                }

                Text(
                    text = "Toque para pular",
                    style = MaterialTheme.typography.labelMedium,
                    color = ShinobiTextMuted,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(16.dp),
                )
            }
        }

        // Game Over / Victory Modal
        if (ui?.phase == BattlePhase.OVER) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.78f))
                    .padding(8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 560.dp)
                        .heightIn(max = 420.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = ShinobiModalBg,
                    border = BorderStroke(1.dp, ShinobiBorderLight),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = "Fim da Batalha",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = ShinobiAmberLight,
                        )
                        val titleText = when {
                            ui.winnerTeam == -1 -> "Empate!"
                            ui.teamSize == 1 -> {
                                val winner = ui.fighters.firstOrNull { it.team == (ui.winnerTeam ?: 0) }
                                "${winner?.name?.split(" ")?.first().orEmpty()} Venceu!"
                            }
                            mode == GameMode.IA -> if (ui.winnerTeam == 0) "Seu time venceu!" else "A IA venceu!"
                            else -> "Time ${(ui.winnerTeam ?: 0) + 1} venceu!"
                        }
                        Text(
                            text = titleText.uppercase(),
                            style = MaterialTheme.typography.displayMedium.copy(fontSize = 30.sp),
                            color = Color.White,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(top = 4.dp),
                        )

                        Spacer(modifier = Modifier.height(8.dp))

                        Row(
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            listOf(0, 1).forEach { team ->
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    ui.fighters.filter { it.team == team }.forEach { f ->
                                        Surface(
                                            modifier = Modifier.fillMaxWidth(),
                                            shape = RoundedCornerShape(8.dp),
                                            color = ShinobiBgDeep.copy(alpha = 0.8f),
                                        ) {
                                            Column(modifier = Modifier.padding(8.dp)) {
                                                Text(
                                                    text = f.name.split(" ").first() + if (f.hp <= 0) " (caiu)" else "",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (f.hp <= 0) ShinobiRose else ShinobiTextPrimary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                Text(
                                                    text = "Dano ${f.totalDamage} · Maior ${f.biggestHit}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = ShinobiTextMuted,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Button(
                                onClick = onRematch,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("battle_rematch_button"),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = ShinobiAmber,
                                    contentColor = ShinobiBgDeep,
                                ),
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Jogar Novamente", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }

                            Button(
                                onClick = onChangeNinjas,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("battle_change_ninjas_button"),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = ShinobiSurfaceElevated,
                                    contentColor = ShinobiTextPrimary,
                                ),
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Text("Trocar Ninjas", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                            }
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 44.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .testTag("battle_exit_menu_button")
                                .clickable { onExitToMenu() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "Voltar ao Menu Principal",
                                style = MaterialTheme.typography.labelMedium,
                                color = ShinobiTextMuted,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HudUtilityButton(
    tag: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .testTag(tag)
            .clip(RoundedCornerShape(8.dp))
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier.size(34.dp),
            shape = RoundedCornerShape(8.dp),
            color = ShinobiSurface,
            border = BorderStroke(1.dp, ShinobiBorderLight),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription,
                    tint = ShinobiTextSecondary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun MoveHoldButton(
    tag: String,
    enabled: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onHoldChange: (Boolean) -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }

    LaunchedEffect(enabled) {
        if (!enabled && pressed) {
            pressed = false
            onHoldChange(false)
        }
    }

    Surface(
        modifier = Modifier
            .size(48.dp)
            .alpha(if (enabled) 1f else 0.35f)
            .testTag(tag)
            .clip(CircleShape)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    pressed = true
                    onHoldChange(true)
                    waitForUpOrCancellation()
                    pressed = false
                    onHoldChange(false)
                }
            },
        shape = CircleShape,
        color = ShinobiBgDeep,
        border = BorderStroke(1.dp, if (pressed) ShinobiAmber else ShinobiBorderLight),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = ShinobiTextPrimary,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
private fun SkillButton(
    fighter: FighterHudState,
    enabled: Boolean,
    armed: Boolean,
    ready: Boolean,
    skillCost: Int,
    isWideDock: Boolean,
    viewModel: ShinobiViewModel,
    onClick: () -> Unit,
) {
    val skillIcon = rememberResourceBitmap(fighter.skillIcoRef, viewModel, maxDim = 128)
    val bgColor = when {
        armed -> ShinobiSky.copy(alpha = 0.28f)
        ready -> Color(0xFF0F1834)
        else -> ShinobiSurface.copy(alpha = 0.7f)
    }
    val borderColor = when {
        armed -> ShinobiSky
        ready -> ShinobiSky.copy(alpha = 0.6f)
        else -> ShinobiBorder
    }

    Surface(
        modifier = Modifier
            .height(if (isWideDock) 58.dp else 54.dp)
            .widthIn(min = 88.dp, max = 136.dp)
            .alpha(if (armed || ready) 1f else 0.65f)
            .testTag("battle_skill_button")
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled) { onClick() },
        shape = RoundedCornerShape(10.dp),
        color = bgColor,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                // ícone da própria técnica; o genérico só aparece se o pacote não trouxer um
                if (fighter.skillIcoRef != null && skillIcon != null) {
                    Image(
                        bitmap = skillIcon,
                        contentDescription = fighter.combat.skill.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(22.dp)
                            .clip(RoundedCornerShape(5.dp)),
                    )
                } else {
                    Icon(
                        imageVector = Icons.Filled.AutoAwesome,
                        contentDescription = "Jutsu",
                        tint = if (armed || ready) ShinobiSky else ShinobiTextMuted,
                        modifier = Modifier.size(12.dp),
                    )
                }
                Text(
                    text = "Jutsu",
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                    fontWeight = FontWeight.Bold,
                    color = if (armed) Color.White else if (ready) Color(0xFFBAE6FD) else ShinobiTextMuted,
                )
                Text(
                    text = if (armed) "ATIVO" else "${skillCost * 10}",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                    color = ShinobiSky,
                )
            }
            Text(
                text = fighter.combat.skill.name,
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 9.5.sp),
                color = ShinobiTextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun OgiActionCard(
    fighter: FighterHudState,
    enabled: Boolean,
    armed: Boolean,
    ready: Boolean,
    isWideDock: Boolean,
    viewModel: ShinobiViewModel,
    onClick: () -> Unit,
) {
    val artBmp = rememberResourceBitmap(fighter.artRef ?: fighter.faceRef, viewModel, maxDim = 256)
    val icoBmp = rememberResourceBitmap(fighter.icoRef, viewModel, maxDim = 160)

    val shimmerTransition = rememberInfiniteTransition(label = "ogi_shimmer")
    val shimmerOffset by shimmerTransition.animateFloat(
        initialValue = -1f,
        targetValue = 2f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "ogi_shimmer_x",
    )

    val grayFilter = remember {
        ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0.35f) })
    }

    Box(
        modifier = Modifier
            .height(if (isWideDock) 58.dp else 54.dp)
            .width(if (isWideDock) 244.dp else 206.dp)
            .scale(if (armed) 1.03f else 1f)
            .alpha(if (armed || ready) 1f else 0.72f)
            .clip(RoundedCornerShape(12.dp))
            .background(
                Brush.linearGradient(
                    colors = listOf(ShinobiGold1, ShinobiGold2, ShinobiGold3, Color(0xFF6B4A12)),
                )
            )
            .padding(2.dp)
            .testTag("battle_ultimate_button")
            .clickable(enabled = enabled) { onClick() },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(10.dp))
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(Color(0xFF1A1640), Color(0xFF0D0A22))
                    )
                )
                .padding(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // ícone da própria técnica; sem ícone no pacote, mostra a arte do ninja
                val ultIcon = if (fighter.icoRef != null) icoBmp else null
                val cardImage = ultIcon ?: artBmp
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(42.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(ShinobiBgDeep)
                        .border(1.dp, ShinobiAmber.copy(alpha = 0.6f), RoundedCornerShape(6.dp)),
                ) {
                    if (cardImage != null) {
                        Image(
                            bitmap = cardImage,
                            contentDescription = fighter.combat.ultimate.name,
                            contentScale = if (ultIcon != null) ContentScale.Fit else ContentScale.Crop,
                            alignment = if (ultIcon != null) Alignment.Center else Alignment.TopCenter,
                            colorFilter = if (armed || ready) null else grayFilter,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = fighter.combat.ultimate.name,
                            style = MaterialTheme.typography.labelMedium.copy(fontSize = 10.sp),
                            fontWeight = FontWeight.ExtraBold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = when {
                                armed -> "ATIVO"
                                ready -> "PRONTO"
                                else -> "ÔGI"
                            },
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.5.sp),
                            color = ShinobiAmberLight,
                            modifier = Modifier.padding(start = 4.dp),
                        )
                    }

                    val effTxt = fighter.combat.ultimate.statusEffects.firstOrNull()?.label
                    Text(
                        text = "Dano ×2 · ${CombatParser.CHASE_STATE_LABELS[fighter.combat.ultimate.causesState]}" +
                            if (!effTxt.isNullOrBlank()) " · $effTxt" else "",
                        style = MaterialTheme.typography.labelMedium.copy(fontSize = 8.5.sp),
                        color = ShinobiTextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .clip(CircleShape)
                            .background(ShinobiBgDeep)
                            .border(1.dp, ShinobiBorderLight, CircleShape),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth((fighter.chakra / 100f).coerceIn(0f, 1f))
                                .background(
                                    Brush.horizontalGradient(listOf(Color(0xFF0284C7), ShinobiSky))
                                )
                        )
                        Text(
                            text = "${fighter.chakra * 10}/1000",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 7.5.sp),
                            color = Color.White,
                            modifier = Modifier.align(Alignment.Center),
                        )
                    }
                }
            }

            if (ready && !armed) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.horizontalGradient(
                                0f to Color.Transparent,
                                (shimmerOffset - 0.25f).coerceIn(0f, 1f) to Color.Transparent,
                                shimmerOffset.coerceIn(0f, 1f) to Color.White.copy(alpha = 0.22f),
                                (shimmerOffset + 0.25f).coerceIn(0f, 1f) to Color.Transparent,
                                1f to Color.Transparent,
                            )
                        )
                )
            }
        }
    }
}

@Composable
private fun TeamHud(
    ui: BattleUiSnapshot,
    team: Int,
    viewModel: ShinobiViewModel,
    modifier: Modifier = Modifier,
) {
    val focusIdx = if (team == 0) ui.focus.first else ui.focus.second
    val focused = ui.fighters.getOrNull(focusIdx) ?: return
    val isRight = team == 1

    Column(
        modifier = modifier,
        horizontalAlignment = if (isRight) Alignment.End else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        FighterTopBar(
            fighter = focused,
            active = ui.turnIndex == focused.index,
            alignRight = isRight,
            viewModel = viewModel,
        )

        if (ui.teamSize > 1) {
            val members = ui.fighters.filter { it.team == team }
            Row(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                val ordered = if (isRight) members.reversed() else members
                ordered.forEach { f ->
                    val faceBmp = rememberResourceBitmap(f.faceRef, viewModel, maxDim = 128)
                    val borderColor = when {
                        f.index == ui.turnIndex -> ShinobiAmberLight
                        isRight -> ShinobiRose.copy(alpha = 0.6f)
                        else -> ShinobiSky.copy(alpha = 0.6f)
                    }
                    Column(
                        modifier = Modifier
                            .width(40.dp)
                            .alpha(if (f.hp <= 0) 0.4f else 1f),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(22.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(ShinobiSurface)
                                .border(1.dp, borderColor, RoundedCornerShape(4.dp)),
                        ) {
                            if (faceBmp != null) {
                                Image(
                                    bitmap = faceBmp,
                                    contentDescription = f.name,
                                    contentScale = ContentScale.Crop,
                                    alignment = Alignment.TopCenter,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(ShinobiSurface)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth((f.hp.toFloat() / f.maxHp.coerceAtLeast(1)).coerceIn(0f, 1f))
                                    .background(if (isRight) ShinobiRose else ShinobiEmerald)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FighterTopBar(
    fighter: FighterHudState,
    active: Boolean,
    alignRight: Boolean,
    viewModel: ShinobiViewModel,
) {
    val faceBmp = rememberResourceBitmap(fighter.faceRef, viewModel, maxDim = 160)
    val hpFraction = (fighter.hp.toFloat() / fighter.maxHp.coerceAtLeast(1)).coerceIn(0f, 1f)
    val chakraFraction = (fighter.chakra / 100f).coerceIn(0f, 1f)

    Row(
        modifier = Modifier.widthIn(min = 155.dp, max = 238.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (!alignRight) {
            FighterAvatarCircle(faceBmp, fighter.name, active)
        }

        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val firstName = fighter.name.split(" ").first()
                if (alignRight) {
                    Text(
                        text = "Dano ${fighter.totalDamage}",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                        color = ShinobiAmberLight,
                    )
                    Text(
                        text = firstName,
                        style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Text(
                        text = firstName,
                        style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "Dano ${fighter.totalDamage}",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                        color = ShinobiAmberLight,
                    )
                }
            }

            Spacer(modifier = Modifier.height(2.dp))

            // HP Bar
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(12.dp)
                    .clip(CircleShape)
                    .background(ShinobiBgDeep)
                    .border(1.dp, ShinobiGold2, CircleShape),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(hpFraction)
                        .background(Brush.verticalGradient(listOf(ShinobiEmerald, Color(0xFF059669))))
                )
                Text(
                    text = "${fighter.hp}/${fighter.maxHp}",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.5.sp),
                    color = Color.White,
                    modifier = Modifier.align(Alignment.Center),
                )
            }

            Spacer(modifier = Modifier.height(2.dp))

            // Chakra Bar
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .clip(CircleShape)
                    .background(ShinobiBgDeep)
                    .border(1.dp, ShinobiBorderLight, CircleShape),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(chakraFraction)
                        .background(Brush.horizontalGradient(listOf(Color(0xFF0284C7), ShinobiSky)))
                )
                Text(
                    text = "${fighter.chakra * 10}/1000",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 7.5.sp),
                    color = Color.White,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
        }

        if (alignRight) {
            FighterAvatarCircle(faceBmp, fighter.name, active)
        }
    }
}

@Composable
private fun FighterAvatarCircle(
    faceBmp: androidx.compose.ui.graphics.ImageBitmap?,
    name: String,
    active: Boolean,
) {
    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(ShinobiSurface)
            .border(
                width = 2.dp,
                color = if (active) ShinobiAmberLight else ShinobiGold2,
                shape = CircleShape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (faceBmp != null) {
            Image(
                bitmap = faceBmp,
                contentDescription = name,
                contentScale = ContentScale.Crop,
                alignment = Alignment.TopCenter,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                text = name.take(2).uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = ShinobiTextMuted,
            )
        }
    }
}

@Composable
private fun CutInVideoPlayer(
    videoRef: ResourceRef,
    muted: Boolean,
    onFinished: () -> Unit,
) {
    val context = LocalContext.current
    val currentMuted by rememberUpdatedState(muted)
    val currentFinished by rememberUpdatedState(onFinished)
    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }

    LaunchedEffect(muted, mediaPlayer) {
        val vol = if (muted) 0f else 1f
        try {
            mediaPlayer?.setVolume(vol, vol)
        } catch (_: Exception) {
        }
    }

    DisposableEffect(videoRef) {
        onDispose {
            try {
                mediaPlayer?.stop()
            } catch (_: Exception) {
            }
            try {
                mediaPlayer?.release()
            } catch (_: Exception) {
            }
            mediaPlayer = null
        }
    }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            TextureView(ctx).apply {
                // MP4 não tem canal alfa: o fundo preto do vídeo é tratado como transparente.
                // Screen com preto não altera o que está por baixo, então só o brilho do raio aparece.
                setLayerType(
                    View.LAYER_TYPE_HARDWARE,
                    Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN) },
                )
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                        val mp = MediaPlayer()
                        mediaPlayer = mp
                        try {
                            when (videoRef) {
                                is ResourceRef.BundledAsset -> {
                                    context.assets.openFd(videoRef.assetPath).use { afd ->
                                        mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                                    }
                                }
                                is ResourceRef.LocalFile -> mp.setDataSource(videoRef.filePath)
                                is ResourceRef.RemoteUrl -> mp.setDataSource(videoRef.url)
                            }
                            mp.setSurface(Surface(surface))
                            mp.setOnVideoSizeChangedListener { _, vw, vh ->
                                if (vw > 0 && vh > 0 && this@apply.width > 0 && this@apply.height > 0) {
                                    val viewW = this@apply.width.toFloat()
                                    val viewH = this@apply.height.toFloat()
                                    val scale = min(viewW / vw, viewH / vh)
                                    val scaledW = vw * scale
                                    val scaledH = vh * scale
                                    val matrix = Matrix().apply {
                                        setScale(scaledW / viewW, scaledH / viewH, viewW / 2f, viewH / 2f)
                                    }
                                    setTransform(matrix)
                                }
                            }
                            mp.setOnPreparedListener { player ->
                                val vol = if (currentMuted) 0f else 1f
                                player.setVolume(vol, vol)
                                player.start()
                            }
                            mp.setOnCompletionListener {
                                currentFinished()
                            }
                            mp.setOnErrorListener { _, _, _ ->
                                currentFinished()
                                true
                            }
                            mp.prepareAsync()
                        } catch (_: Exception) {
                            currentFinished()
                        }
                    }

                    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {}

                    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                        try {
                            mediaPlayer?.release()
                        } catch (_: Exception) {
                        }
                        mediaPlayer = null
                        return true
                    }

                    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
                }
            }
        },
    )
}

/** Vento no topo: a kunai gira para a direção em que ele sopra e cresce com a intensidade. */
@Composable
private fun WindKunaiIndicator(strength: Float, angleDeg: Int) {
    val calm = strength < 0.2f
    val label = if (calm) "Vento calmo" else "Vento ${String.format("%.1f", strength)}"
    Row(
        modifier = Modifier.testTag("battle_wind_indicator"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Canvas(modifier = Modifier.size(28.dp)) {
            val color = if (calm) ShinobiTextMuted else ShinobiAmber
            val mid = size.height / 2f
            // mostrador circular, como no GunBound
            drawCircle(
                color = ShinobiTextMuted.copy(alpha = 0.55f),
                radius = size.minDimension / 2f - 0.5.dp.toPx(),
                style = Stroke(width = 1.dp.toPx()),
            )
            val share = (strength / Wind.MAX_STRENGTH).coerceIn(0f, 1f)
            val length = size.width * (0.55f + 0.3f * share)
            val left = (size.width - length) / 2f
            val half = size.height * 0.17f
            // 0° aponta para a direita e o ângulo cresce no sentido horário, igual à física
            rotate(degrees = angleDeg.toFloat()) {
                // argola
                drawCircle(
                    color = color,
                    radius = half * 0.5f,
                    center = ComposeOffset(left + half * 0.5f, mid),
                    style = Stroke(width = 1.5.dp.toPx()),
                )
                // cabo
                drawLine(
                    color = color,
                    start = ComposeOffset(left + half, mid),
                    end = ComposeOffset(left + length * 0.52f, mid),
                    strokeWidth = 2.5.dp.toPx(),
                )
                // lâmina
                val blade = Path().apply {
                    moveTo(left + length, mid)
                    lineTo(left + length * 0.62f, mid - half)
                    lineTo(left + length * 0.48f, mid)
                    lineTo(left + length * 0.62f, mid + half)
                    close()
                }
                drawPath(blade, color)
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
            color = ShinobiTextSecondary,
            maxLines = 1,
        )
    }
}

/** Shinobi DEV: quanto tempo a partida levou para carregar (some sozinho depois de alguns segundos). */
@Composable
private fun DevLoadReport(report: String?, matchKey: Int, modifier: Modifier = Modifier) {
    if (report == null) return
    var visible by remember(matchKey) { mutableStateOf(true) }
    LaunchedEffect(matchKey) {
        kotlinx.coroutines.delay(9000)
        visible = false
    }
    if (!visible) return
    Text(
        text = "DEV · $report",
        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, lineHeight = 14.sp),
        color = Color(0xFFFDE68A),
        modifier = modifier
            .background(Color(0xCC0B1020), androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}
