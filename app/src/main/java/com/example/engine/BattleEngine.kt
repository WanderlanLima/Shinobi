package com.example.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import androidx.core.content.res.ResourcesCompat
import com.example.R
import com.example.engine.rules.BalanceStore
import com.example.engine.rules.CombatRules
import com.example.engine.rules.ElementEffects
import com.example.engine.rules.PassiveKey
import com.example.engine.rules.ShotShape
import com.example.model.*
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

class ShinobiBattleEngine(
    private val context: Context,
    private val audioEngine: ShinobiAudioEngine,
    teams: Pair<List<LoadedNinjaRuntime>, List<LoadedNinjaRuntime>>,
    private val mode: GameMode,
    private val onUiUpdate: (BattleUiSnapshot) -> Unit,
    private val aiDifficulty: AiDifficulty = AiDifficulty.NORMAL,
) {
    companion object {
        const val WORLD_W = BattleGeometry.WORLD_W
        const val WORLD_H = 760
        const val GRAVITY = ProjectilePhysics.GRAVITY
        /** Altura no topo do campo coberta pela pílula de turno e vento, em dp. */
        private const val AIM_TOP_HUD_DP = 34f
        const val FIGHTER_GRAVITY = 940f
        const val MAX_ROUNDS = 50
        /** O computador prevê até 6 s de voo; cada ponto da mira mostra 0,05 s. */
        private val AI_SIM_STEPS = ProjectilePhysics.stepsFor(6f)
        private val PREVIEW_STEPS_PER_DOT = ProjectilePhysics.stepsFor(0.05f)
        /** Tiro de área que cai no chão: explosão maior que a normal (o golpe não foi usado). */
        const val AREA_MISS_RADIUS = 130f
        private const val AREA_FX_SEC = 0.45f
        private const val LINE_FX_SPACING = 60f
        /** Altura (acima/abaixo dos pés) em que o chão em chamas alcança alguém. */
        private const val FIRE_ZONE_HEIGHT = 70f
        private const val COMBO_TAP_TARGET_R = 30f
        private const val COMBO_TAP_START_EXTRA = 110f
        const val MAX_ROUNDS_TEAM = 90
        const val MAX_TEAM_CHAIN = 9
        const val SPAWN_MARGIN = BattleGeometry.SPAWN_MARGIN
        const val TURN_TIME_SEC = 30f
        const val MOVE_BUDGET = 190f
        // Janela (em unidades do mundo, relativa aos pés) analisada para localizar a explosão
        private const val PROBE_MIN_X = -120f
        private const val PROBE_MAX_X = 640f
        private const val PROBE_MIN_Y = -460f
        private const val PROBE_MAX_Y = 60f
        private const val PROBE_STEP = 4f
        private const val PROBE_BODY_REACH = 34f
    }

    private data class SimpleParticle(
        val kind: String, // "circle" | "ring" | "spark"
        var x: Float,
        var y: Float,
        val vx: Float,
        val vy: Float,
        val g: Float,
        var life: Float,
        val maxLife: Float,
        var r: Float,
        val growR: Float = 0f,
        val lineW: Float = 2.5f,
        val color: Int,
    ) {
        var curVy: Float = vy
    }

    private data class SlashBeam(
        val x: Float,
        val y: Float,
        val angle: Float,
        var life: Float,
        val maxLife: Float,
        val color: Int,
    )

    private data class DamageNumber(
        val x: Float,
        var y: Float,
        val value: String,
        var life: Float,
        val big: Boolean,
        val crit: Boolean,
        val color: Int,
    )

    private data class FloatingCallout(
        val text: String,
        val x: Float,
        val y: Float,
        var life: Float,
        val maxLife: Float,
        val color: Int,
    )

    private data class TimelineStrikeContext(
        val attackerIdx: Int,
        val targetIdx: Int,
        val actionKind: AnimRoleKey,
        val totalDamage: Int,
        val isBig: Boolean,
        val isCrit: Boolean,
        val causesState: ChaseState,
        val statusEffects: List<StatusEffectSpec>,
        val hitLabel: String,
        val hitTimestampsMs: List<Int>,
        val firedHitIndices: MutableSet<Int> = mutableSetOf(),
        var finalImpactApplied: Boolean = false,
        val comboCount: Int,
    )

    private data class ActiveTimeline(
        val events: AnimationEventsTimelineMs,
        val firedParticles: MutableSet<Int> = mutableSetOf(),
        val firedSounds: MutableSet<Int> = mutableSetOf(),
        val firedVideos: MutableSet<Int> = mutableSetOf(),
        val strike: TimelineStrikeContext? = null,
    )

    private data class ReturnTrip(
        val idx: Int,
        val fromX: Float,
        val fromY: Float = 0f,
        val toX: Float,
        var t: Float,
        val dur: Float,
    )

    private enum class DashPhase {
        APPROACH,
        STRIKE,
        CHASE_WAIT,
        CHASE_DASH,
        CHASE_STRIKE,
        RETURN,
    }

    private data class DashSequence(
        var attackerIdx: Int,
        val targetIdx: Int,
        val homes: MutableMap<Int, Float>,
        val returns: MutableList<ReturnTrip>,
        val actionChoice: ActionChoice,
        var phase: DashPhase,
        var t: Float,
        val x0: Float,
        val x1: Float,
        val dashDur: Float,
        var waitDur: Float,
        var strikeElapsed: Float,
        var strikeDur: Float,
        var xChaseStart: Float,
        var xChaseEnd: Float,
        var yChaseStart: Float = 0f,
        var yChaseEnd: Float = 0f,
        var chaseDist: Float = 60f,
        var lastCausedState: ChaseState,
        var activeChaser: ChaseSkillSpec? = null,
        val usedChaserSlots: MutableSet<String> = mutableSetOf(),
        var comboCount: Int = 1,
        /** O tiro acertou a parte de cima do corpo: o golpe sai crítico. */
        val headshot: Boolean = false,
    )

    private data class FighterEntity(
        val index: Int,
        val team: Int,
        val runtime: LoadedNinjaRuntime,
        var x: Float,
        var y: Float,
        var vx: Float = 0f,
        var vy: Float = 0f,
        var dir: Int = 1,
        var air: Boolean = false,
        var hp: Float,
        val maxHp: Int,
        var chakra: Float = 0f,
        var armedAction: ActionChoice = ActionChoice.ATTACK,
        var moveUsed: Float = 0f,
        var animSlug: String,
        var animStartMs: Long,
        var animLoop: Boolean = true,
        var lockSec: Float = 0f,
        var timeline: ActiveTimeline? = null,
        var chaseState: ChaseState? = null,
        var silhouette: Boolean = false,
        var hitFlash: Float = 0f,
        var totalDamage: Int = 0,
        var biggestHit: Int = 0,
        var burn: Int = 0,
        var poison: Int = 0,
        var paralysis: Int = 0,
        var seal: Int = 0,
        var slow: Int = 0,
        var shield: Int = 0,
        /** Suprimido: recebe mais dano. */
        var suppress: Int = 0,
        /** Turnos sem poder ser paralisado de novo. */
        var paralysisImmune: Int = 0,
        /** Estado do turno atual (fixado no começo do turno, antes de os contadores baixarem). */
        var sealedNow: Boolean = false,
        var slowedNow: Boolean = false,
        var paralyzedNow: Boolean = false,
        /** Vontade de Ferro já foi usada. */
        var ironWillUsed: Boolean = false,
    )

    private data class Projectile(
        var x: Float,
        var y: Float,
        var vx: Float,
        var vy: Float,
        val actionChoice: ActionChoice,
        val trail: MutableList<Pair<Float, Float>> = mutableListOf(),
        /** Quiques que ainda restam (tiro de Água). */
        var bouncesLeft: Int = 0,
    )

    private data class AimState(val angle: Float, val power: Float)
    private data class SlingGuide(val anchorX: Float, val anchorY: Float, val x: Float, val y: Float)
    private data class AiPlan(val angle: Float, val power: Float, var delay: Float)

    private inner class CutInPending(
        var active: Boolean,
        var showVideo: Boolean,
        val videoRef: ResourceRef?,
        val icoRef: ResourceRef?,
        val skillName: String,
        val ninjaName: String,
        val onDone: () -> Unit,
        var ribbonRunnable: Runnable? = null,
        var safetyRunnable: Runnable? = null,
    )

    private data class Star(val x: Float, val y: Float, val r: Float, val a: Float)

    private val mainHandler = Handler(Looper.getMainLooper())
    private val displayTypeface: Typeface = ResourcesCompat.getFont(context, R.font.barlow_condensed) ?: Typeface.DEFAULT_BOLD
    private val sansTypeface: Typeface = ResourcesCompat.getFont(context, R.font.plus_jakarta_sans) ?: Typeface.DEFAULT

    /** Regras de chakra e dano da tabela de equilíbrio em uso quando a batalha começou. */
    private val combatRules = CombatRules(BalanceStore.current.rules)
    private val elementRules = BalanceStore.current.rules.elements

    /** Chão em chamas deixado pelos tiros de Fogo. */
    private data class FireZone(val x: Float, val y: Float, val radius: Float, var turnsLeft: Int, var emitClock: Float = 0f)
    private val fireZones = mutableListOf<FireZone>()

    /** Lava do final da partida: [lavaTarget] é a altura do turno; [lavaLevel] sobe até ela aos poucos. */
    private var lavaTarget = WORLD_H.toFloat()
    private var lavaLevel = WORLD_H.toFloat()
    private var lavaBubbleClock = 0f

    private fun motionOf(f: FighterEntity): ProjectilePhysics.Motion =
        ElementEffects.motionFor(f.runtime.entry.combat.nature, elementRules)

    private fun advantageOf(att: FighterEntity, def: FighterEntity): Float =
        ElementEffects.advantage(att.runtime.entry.combat.nature, def.runtime.entry.combat.nature, elementRules)

    private val solidCheck: (Float, Float) -> Boolean = { x, y -> isSolid(x, y) }

    /** Toque no momento certo durante o golpe (só para quem joga, não para o computador). */
    private data class ComboTap(
        val attackerIdx: Int,
        val targetIdx: Int,
        val strikeDamage: Int,
        var t: Float = 0f,
        var resolved: Boolean = false,
    )
    private var comboTap: ComboTap? = null

    private fun isHumanControlled(f: FighterEntity): Boolean = mode != GameMode.IA || f.team == 0

    private fun openComboTap(att: FighterEntity, tg: FighterEntity, strikeDamage: Int) {
        if (!isHumanControlled(att) || tg.hp <= 0f || strikeDamage <= 0) return
        comboTap = ComboTap(att.index, tg.index, strikeDamage)
    }

    /** O jogador tocou na tela durante o golpe. */
    fun comboTap() {
        val c = comboTap ?: return
        if (c.resolved) return
        c.resolved = true
        val att = fighters[c.attackerIdx]
        val tg = fighters[c.targetIdx]
        val label = tg.y - tg.runtime.bodyHeight - 40f
        if (combatRules.isComboTapOnTime(c.t) && tg.hp > 0f) {
            val bonus = combatRules.comboTapBonusDamage(c.strikeDamage)
            tg.hp = max(0f, tg.hp - bonus)
            tg.hitFlash = 0.18f
            att.totalDamage += bonus
            dmgNumbers.add(
                DamageNumber(tg.x, tg.y - tg.runtime.bodyHeight - 20f, "+$bonus", 1.3f, true, false, Color.parseColor("#86EFAC"))
            )
            pushCallout("PERFEITO! +${(BalanceStore.current.rules.comboTapBonus * 100).roundToInt()}%", tg.x, label, Color.parseColor("#86EFAC"))
            spawnImpactSparks(tg.x, tg.y - tg.runtime.bodyHeight * 0.55f, true, att.runtime.entry.combat.nature)
            audioEngine.playSynth(SynthKind.HIT)
        } else {
            pushCallout("Fora do tempo", tg.x, label, Color.parseColor("#94A3B8"))
        }
        emitUi(true)
    }

    private fun updateComboTap(dt: Float) {
        val c = comboTap ?: return
        c.t += dt
        if (c.t > BalanceStore.current.rules.comboTapDuration + 0.12f) {
            comboTap = null
            emitUi(true)
        }
    }

    /** Anel que fecha sobre o alvo; fica verde quando o toque vale. */
    private fun drawComboTap(canvas: Canvas) {
        val c = comboTap ?: return
        if (c.resolved) return
        val dur = BalanceStore.current.rules.comboTapDuration
        if (c.t > dur) return
        val tg = fighters[c.targetIdx]
        val cx = tg.x
        val cy = tg.y - tg.runtime.bodyHeight * 0.55f
        val onTime = combatRules.isComboTapOnTime(c.t)
        strokePaint.shader = null
        strokePaint.strokeWidth = 3f
        strokePaint.color = Color.WHITE
        strokePaint.alpha = 170
        canvas.drawCircle(cx, cy, COMBO_TAP_TARGET_R, strokePaint)
        val r = COMBO_TAP_TARGET_R + (1f - c.t / dur) * COMBO_TAP_START_EXTRA
        strokePaint.strokeWidth = 6f
        strokePaint.color = Color.parseColor(if (onTime) "#4ADE80" else "#FBBF24")
        strokePaint.alpha = 235
        canvas.drawCircle(cx, cy, r, strokePaint)
        strokePaint.alpha = 255
    }

    private val statusRules = BalanceStore.current.rules.statuses
    private val passiveRules = BalanceStore.current.rules.passives

    /** Selado ou paralisado neste turno: não usa habilidade nem Ôgi. */
    private fun statusLookOf(f: FighterEntity) = BattleFx.StatusLook(
        burn = f.burn,
        poison = f.poison,
        paralyzed = f.paralysis > 0 || f.paralyzedNow,
        sealed = f.seal > 0 || f.sealedNow,
        slowed = f.slow > 0 || f.slowedNow,
        suppress = f.suppress,
        shield = f.shield,
        immune = f.paralysisImmune > 0,
        ironWillReady = f.runtime.entry.combat.passive == PassiveKey.IRON_WILL && !f.ironWillUsed,
    )

    /** Destaque no momento em que um efeito pega: anel e faíscas na cor do efeito. */
    private fun flashStatus(tg: FighterEntity, label: String) {
        val col = BattleFx.statusColor(label)
        val cy = tg.y - tg.runtime.bodyHeight * 0.5f
        particles.add(SimpleParticle("ring", tg.x, cy, 0f, 0f, 0f, 0.6f, 0.6f, 18f, 320f, 9f, col))
        particles.add(SimpleParticle("ring", tg.x, cy, 0f, 0f, 0f, 0.4f, 0.4f, 6f, 120f, 3f, Color.WHITE))
        repeat(22) {
            val a = Random.nextFloat() * (PI * 2.0).toFloat()
            val sp = 120f + Random.nextFloat() * 220f
            particles.add(SimpleParticle("spark", tg.x, cy, cos(a) * sp, sin(a) * sp, 0f, 0.35f, 0.35f, 2.4f, color = col))
        }
    }

    private fun techniquesBlocked(f: FighterEntity): Boolean = f.sealedNow || f.paralyzedNow

    /** Suprimido recebe mais dano. */
    private fun takenFactor(f: FighterEntity): Float =
        if (f.suppress > 0) 1f + statusRules.suppressExtraDamage else 1f

    /** Multiplicador total de um golpe de [att] em [def]: elemento e suprimido. */
    private fun damageFactor(att: FighterEntity, def: FighterEntity): Float = advantageOf(att, def) * takenFactor(def)

    private fun critBonusOf(f: FighterEntity): Float =
        if (f.runtime.entry.combat.passive == PassiveKey.SHARP_EYE) passiveRules.sharpEyeCritBonus else 0f

    /** Quanto o ninja pode andar neste turno. */
    private fun moveCapOf(f: FighterEntity): Float {
        if (f.paralyzedNow) return 0f
        var cap = if (f.slowedNow) MOVE_BUDGET * 0.5f else MOVE_BUDGET
        if (f.runtime.entry.combat.passive == PassiveKey.SWIFT) cap *= 1f + passiveRules.swiftMoveBonus
        return cap
    }

    private val terrainBitmap: Bitmap = Bitmap.createBitmap(WORLD_W, WORLD_H, Bitmap.Config.ARGB_8888)
    private val terrainCanvas: Canvas = Canvas(terrainBitmap)
    private val terrainMask = IntArray(WORLD_W * WORLD_H)

    private val fighters: List<FighterEntity>
    private val teamSize: Int = teams.first.size
    private var turnIndex = 0
    private var activeTeam = 0
    private val turnCursor = intArrayOf(-1, -1)
    private var focus = intArrayOf(0, min(teamSize, teams.first.size))

    private var phase = BattlePhase.AIM
    private var round = 0
    private var timerSec = TURN_TIME_SEC
    private var wind = Wind.CALM
    private var afterTimer = 0f
    private var winnerTeam: Int? = null
    private var aim: AimState? = null
    private var sling: SlingGuide? = null
    private var aiPlan: AiPlan? = null
    private var projectile: Projectile? = null
    /** Tempo do quadro ainda não simulado pelo tiro (a física anda em passos fixos). */
    private var projectileClock = 0f
    private var dash: DashSequence? = null
    private var cutInPending: CutInPending? = null

    private class CachedImpact(val offset: ImpactOffset?)
    // Por identidade: CompiledAnimation é data class grande e mutável
    private val impactCache = java.util.IdentityHashMap<CompiledAnimation, CachedImpact>()

    private val effects = mutableListOf<ActiveEffectInstance>()
    private var nextEffectId = 1
    private val particles = mutableListOf<SimpleParticle>()
    private val beams = mutableListOf<SlashBeam>()
    private val dmgNumbers = mutableListOf<DamageNumber>()
    private val callouts = mutableListOf<FloatingCallout>()
    private var shake = 0f
    private var hits = 0
    private var hitsKey = 0
    private var hitsTimer = 0f
    private var comboBanner: ComboBannerState? = null
    private var comboBannerTimer = 0f
    private var comboBannerKey = 0

    var camX = 400f
    var camY = 400f
    var camZ = 1.0f
    var camFree = false
    private var camSkyPx = 0f
    private var camZoomBeforeJump: Float? = null
    /** O jogador já ajustou o zoom com a pinça: nada mais muda o zoom por conta própria. */
    private var userZoomed = false

    private var moveDir = 0
    private var viewWidthDp = 800f
    private var viewHeightDp = 450f
    private var density = context.resources.displayMetrics.density

    private val stars = mutableListOf<Star>()
    private var nowMs = System.nanoTime() / 1_000_000L
    private var lastNowMs = nowMs
    private var lastUiEmitMs = 0L
    private var disposed = false

    // Reusable Paints
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val lavaPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val textStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
    }
    private val clearXfer = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    private val srcAtopXfer = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)

    init {
        generateTerrain()
        generateStars()
        val lineup = buildList {
            teams.first.forEach { add(it to 0) }
            teams.second.forEach { add(it to 1) }
        }
        val spawnXs = rollSpawnPositions(lineup.size)
        fighters = lineup.mapIndexed { i, (runtime, team) ->
            createFighter(i, team, runtime, spawnXs[i], if (team == 0) 1 else -1)
        }
        for (f in fighters) {
            nearestEnemy(f)?.let { foe ->
                f.dir = if (foe.x >= f.x) 1 else -1
            }
        }
        focus = intArrayOf(0, teamSize.coerceAtMost(fighters.lastIndex))
        camX = fighters[0].x + 80f
        camY = fighters[0].y - 95f
        camZ = getDefaultZoom()
        startTurn(first = true)
        emitUi(force = true)
    }

    fun updateViewportSize(widthPx: Int, heightPx: Int, densityVal: Float) {
        density = max(1f, densityVal)
        viewWidthDp = max(1f, widthPx / density)
        viewHeightDp = max(1f, heightPx / density)
        if (!userZoomed) {
            camZ = getDefaultZoom()
        }
    }

    private fun rollSpawnPositions(count: Int): List<Float> =
        BattleGeometry.spawnPositions(count, WORLD_W.toFloat(), SPAWN_MARGIN)

    private fun livingEnemies(f: FighterEntity): List<FighterEntity> = fighters.filter { it.team != f.team && it.hp > 0f }
    private fun nearestEnemy(f: FighterEntity): FighterEntity? = livingEnemies(f).minByOrNull { abs(it.x - f.x) }
    private fun teamMembers(team: Int): List<FighterEntity> = fighters.filter { it.team == team }
    private fun isTeamAlive(team: Int): Boolean = teamMembers(team).any { it.hp > 0f }
    private fun teamHpRatio(team: Int): Float {
        val members = teamMembers(team)
        val max = members.sumOf { it.maxHp }.coerceAtLeast(1)
        val cur = members.sumOf { it.hp.toDouble() }.toFloat()
        return cur / max
    }

    private fun isAiTurn(): Boolean = mode == GameMode.IA && activeTeam == 1
    private fun getMaxRounds(): Int = if (teamSize > 1) MAX_ROUNDS_TEAM else MAX_ROUNDS
    private fun isOffMap(f: FighterEntity): Boolean = f.y > WORLD_H + 70f

    private fun createFighter(
        index: Int,
        team: Int,
        runtime: LoadedNinjaRuntime,
        x: Float,
        dir: Int,
    ): FighterEntity {
        val combat = runtime.entry.combat
        val idleSlug = CombatParser.resolveRoleAnimationSlug(runtime.roles, runtime.animations.keys, AnimRoleKey.IDLE) ?: "idle"
        return FighterEntity(
            index = index,
            team = team,
            runtime = runtime,
            x = x,
            y = findGroundY(x),
            dir = dir,
            hp = combat.maxHp.toFloat(),
            maxHp = combat.maxHp,
            animSlug = idleSlug,
            animStartMs = nowMs,
            shield = if (combat.passive == PassiveKey.BARRIER) BalanceStore.current.rules.passives.barrierShield else 0,
        )
    }

    private fun generateStars() {
        stars.clear()
        for (i in 0 until 65) {
            stars.add(
                Star(
                    x = Random.nextFloat(),
                    y = Random.nextFloat() * 0.58f,
                    r = 0.7f + Random.nextFloat() * 1.5f,
                    a = 0.25f + Random.nextFloat() * 0.6f,
                )
            )
        }
    }

    private var softwareTerrain = false

    private fun generateTerrain() {
        val g = terrainCanvas
        g.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        val p1 = Random.nextFloat() * (PI * 2.0).toFloat()
        val p2 = Random.nextFloat() * (PI * 2.0).toFloat()
        fun heightAt(x: Float): Float =
            WORLD_H * 0.62f +
                sin(x / 250f + p1) * 56f +
                sin(x / 95f + p2) * 20f +
                sin(x / 36f) * 4f

        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(
            0f, WORLD_H * 0.42f, 0f, WORLD_H.toFloat(),
            intArrayOf(
                Color.parseColor("#594430"),
                Color.parseColor("#413124"),
                Color.parseColor("#29201A"),
                Color.parseColor("#171210"),
            ),
            floatArrayOf(0f, 0.28f, 0.68f, 1f),
            Shader.TileMode.CLAMP,
        )
        val path = Path().apply {
            moveTo(0f, WORLD_H.toFloat())
            var x = 0f
            while (x <= WORLD_W) {
                lineTo(x, heightAt(x))
                x += 6f
            }
            lineTo(WORLD_W.toFloat(), WORLD_H.toFloat())
            close()
        }
        g.drawPath(path, p)

        // Rock strata ellipses clipped inside terrain
        val strataPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(10, 255, 232, 195)
            xfermode = srcAtopXfer
        }
        for (i in 0 until 18) {
            val rx = Random.nextFloat() * WORLD_W
            val ry = WORLD_H * 0.55f + Random.nextFloat() * (WORLD_H * 0.42f)
            val rw = 28f + Random.nextFloat() * 70f
            val rh = 6f + Random.nextFloat() * 12f
            g.drawOval(rx - rw, ry - rh, rx + rw, ry + rh, strataPaint)
        }

        // Grass ridge
        val grassPath = Path()
        val rimPath = Path()
        var x = 0f
        while (x <= WORLD_W) {
            val hy = heightAt(x)
            if (x == 0f) {
                grassPath.moveTo(x, hy + 4f)
                rimPath.moveTo(x, hy + 1f)
            } else {
                grassPath.lineTo(x, hy + 4f)
                rimPath.lineTo(x, hy + 1f)
            }
            x += 6f
        }
        val grassPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 9f
            color = Color.parseColor("#4B8B3B")
        }
        g.drawPath(grassPath, grassPaint)

        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.5f
            color = Color.parseColor("#73B85A")
        }
        g.drawPath(rimPath, rimPaint)
        refreshTerrainMask()
        if (terrainMask.none { ((it ushr 24) and 0xFF) > 100 }) {
            softwareTerrain = true
            val solidColor = Color.parseColor("#413124")
            for (xi in 0 until WORLD_W) {
                val hy = ceil(heightAt(xi.toFloat()).toDouble()).toInt().coerceIn(0, WORLD_H)
                for (yi in hy until WORLD_H) {
                    terrainMask[yi * WORLD_W + xi] = solidColor
                }
            }
        }
    }

    private fun refreshTerrainMask() {
        terrainBitmap.getPixels(terrainMask, 0, WORLD_W, 0, 0, WORLD_W, WORLD_H)
    }

    private fun isSolid(x: Float, y: Float): Boolean {
        val xi = x.toInt()
        val yi = y.toInt()
        if (xi < 0 || xi >= WORLD_W || yi < 0 || yi >= WORLD_H) return false
        return ((terrainMask[yi * WORLD_W + xi] ushr 24) and 0xFF) > 100
    }

    private fun findGroundY(x: Float): Float {
        var y = 0f
        while (y < WORLD_H && !isSolid(x, y)) y += 1f
        return y
    }

    private fun carveCrater(x: Float, y: Float, radius: Float) {
        val erasePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = clearXfer
        }
        terrainCanvas.drawCircle(x, y, radius, erasePaint)

        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 7f
            color = Color.argb(184, 20, 12, 8)
            xfermode = srcAtopXfer
        }
        terrainCanvas.drawCircle(x, y, radius + 3f, rimPaint)
        if (softwareTerrain) {
            val r2 = radius * radius
            val x0 = max(0, floor((x - radius).toDouble()).toInt())
            val x1 = min(WORLD_W - 1, ceil((x + radius).toDouble()).toInt())
            val y0 = max(0, floor((y - radius).toDouble()).toInt())
            val y1 = min(WORLD_H - 1, ceil((y + radius).toDouble()).toInt())
            for (yi in y0..y1) {
                val dy = yi - y
                for (xi in x0..x1) {
                    val dx = xi - x
                    if (dx * dx + dy * dy <= r2) {
                        terrainMask[yi * WORLD_W + xi] = 0
                    }
                }
            }
        } else {
            refreshTerrainMask()
        }
    }

    /* ---------- Public Controls ---------- */

    fun setMoveDirection(dir: Int) {
        moveDir = dir.coerceIn(-1, 1)
    }

    fun selectAction(choice: ActionChoice) {
        val f = fighters[turnIndex]
        if (phase != BattlePhase.AIM || isAiTurn()) return
        when (choice) {
            ActionChoice.ULTIMATE -> {
                if (f.chakra < 100f || techniquesBlocked(f)) return
                f.armedAction = if (f.armedAction == ActionChoice.ULTIMATE) ActionChoice.ATTACK else ActionChoice.ULTIMATE
                audioEngine.playSynth(SynthKind.CHARGE)
            }
            ActionChoice.SKILL -> {
                val cost = f.runtime.entry.combat.skill.chakraCost
                if (f.chakra < cost || techniquesBlocked(f)) return
                f.armedAction = if (f.armedAction == ActionChoice.SKILL) ActionChoice.ATTACK else ActionChoice.SKILL
                audioEngine.playSynth(SynthKind.CHARGE)
            }
            ActionChoice.ATTACK -> f.armedAction = ActionChoice.ATTACK
        }
        emitUi(true)
    }

    fun finishCutInVideo() {
        val pending = cutInPending ?: return
        cutInPending = null
        pending.ribbonRunnable?.let { mainHandler.removeCallbacks(it) }
        pending.safetyRunnable?.let { mainHandler.removeCallbacks(it) }
        lastNowMs = System.nanoTime() / 1_000_000L
        pending.onDone()
        emitUi(true)
    }

    /** Volta a câmera para o ninja ativo, mantendo o zoom escolhido na pinça. */
    fun centerCameraOnActive() {
        camFree = false
    }

    private fun getDefaultZoom(): Float {
        val minZ = max(viewWidthDp / WORLD_W, viewHeightDp / WORLD_H)
        return min(1.12f, max(minZ, viewHeightDp / 410f))
    }

    fun dispose() {
        disposed = true
        cutInPending?.let { p ->
            p.ribbonRunnable?.let { mainHandler.removeCallbacks(it) }
            p.safetyRunnable?.let { mainHandler.removeCallbacks(it) }
        }
        cutInPending = null
        if (!terrainBitmap.isRecycled) terrainBitmap.recycle()
    }

    /* ---------- Touch Input Handlers ---------- */

    /** O jogador pode puxar o estilingue agora? */
    fun canAim(): Boolean =
        phase == BattlePhase.AIM && !isAiTurn() && cutInPending == null && fighters[turnIndex].lockSec <= 0f

    fun isInSlingZone(sxDp: Float): Boolean = SlingshotAim.isInZone(sxDp, viewWidthDp, slingZoneOnRight())

    /** A zona do estilingue fica do lado oposto ao inimigo mais próximo do atirador. */
    fun slingZoneOnRight(): Boolean {
        val active = fighters.getOrNull(turnIndex) ?: return false
        return SlingshotAim.zoneOnRight(active.x, nearestEnemy(active)?.x)
    }

    /** Número do turno; um puxão iniciado num turno não pode disparar no seguinte. */
    fun aimTurnToken(): Int = round

    /** Atualiza a mira a partir do puxão (âncora = onde o polegar encostou), em dp de tela. */
    fun updateSlingshotDp(anchorX: Float, anchorY: Float, x: Float, y: Float) {
        if (!canAim()) return
        // A câmera fica parada onde o jogador deixou: puxar a mira não move nem dá zoom
        if (sling == null) camFree = true
        sling = SlingGuide(anchorX, anchorY, x, y)
        val pull = SlingshotAim.pull(anchorX, anchorY, x, y, SlingshotAim.maxPullDp(viewHeightDp))
        // Com puxão quase nulo o ângulo é ruído: não vira o ninja
        if (pull.power > SlingshotAim.MIN_FIRE_POWER) {
            fighters[turnIndex].dir = if (cos(pull.angle) >= 0f) 1 else -1
        }
        aim = AimState(pull.angle, pull.power)
    }

    fun releaseAim(fireIfReady: Boolean) {
        val currentAim = aim
        sling = null
        if (fireIfReady && currentAim != null && currentAim.power > SlingshotAim.MIN_FIRE_POWER && canAim()) {
            fireShot()
        } else {
            aim = null
        }
    }

    fun cancelAim() {
        sling = null
        if (!isAiTurn()) aim = null
    }

    fun panCameraDp(dxDp: Float, dyDp: Float) {
        camFree = true
        camX -= dxDp / camZ
        camY -= dyDp / camZ
    }

    fun setZoom(newZoom: Float) {
        camFree = true
        userZoomed = true
        val minZ = max(viewWidthDp / WORLD_W, viewHeightDp / WORLD_H)
        camZ = newZoom.coerceIn(minZ, 2.6f)
    }

    /* ---------- Animation & Timeline ---------- */

    /**
     * Escala em que o corpo do ninja aparece agora: a mesma usada para desenhar a animação
     * em andamento. Efeitos e o alcance do impacto usam esta escala, para acompanhar o corpo.
     */
    private fun bodyScaleOf(f: FighterEntity): Float {
        val wps = getFighterAnim(f)?.anchor?.worldToPixelScale ?: 1f
        return f.runtime.charWorldScale / max(0.05f, wps)
    }

    /** Slug da animação de charge do ninja, se o pacote tiver uma. */
    private fun chargeSlugOf(f: FighterEntity): String? =
        f.runtime.animations.keys.firstOrNull { it.equals("charge", ignoreCase = true) }

    private fun getFighterAnim(f: FighterEntity, slug: String? = null): CompiledAnimation? {
        return f.runtime.animations[slug ?: f.animSlug]
            ?: f.runtime.animations[f.runtime.roles.idle ?: "idle"]
            ?: f.runtime.animations.values.firstOrNull()
    }

    private fun playFighterRole(
        f: FighterEntity,
        role: AnimRoleKey,
        loop: Boolean = false,
        lockSec: Float? = null,
        preferredSlug: String? = null,
        actionEventOverride: AnimRoleKey? = null,
        suppressTimelineEvents: Boolean = false,
        strike: TimelineStrikeContext? = null,
    ): CompiledAnimation? {
        val avail = f.runtime.animations.keys
        val slug = CombatParser.resolveRoleAnimationSlug(f.runtime.roles, avail, role, preferredSlug)
            ?: f.runtime.roles.idle ?: "idle"
        val anim = getFighterAnim(f, slug)
        f.animSlug = slug
        f.animStartMs = nowMs
        f.animLoop = loop
        val animDurSec = if (anim != null) anim.durationMs / 1000f else 0.6f
        f.lockSec = lockSec ?: if (loop) 0f else animDurSec

        val emptyEv = AnimationEventsTimelineMs()
        val baseEv = anim?.eventsMs ?: emptyEv
        val overrideEv = actionEventOverride?.let { f.runtime.actionEvents[it] }
        val hasBaseEv = baseEv.hits.isNotEmpty() || baseEv.particles.isNotEmpty() ||
            baseEv.sounds.isNotEmpty() || baseEv.videos.isNotEmpty()
        val events = when {
            suppressTimelineEvents -> emptyEv
            hasBaseEv -> baseEv
            else -> overrideEv ?: emptyEv
        }

        val finalStrike = strike?.let { st ->
            val animDurMs = max(250, anim?.durationMs ?: 700)
            var rawHits = anim?.impactMs ?: events.hits.map { it.timeMs }
            if (rawHits.isEmpty()) {
                val targetParts = events.particles.filter { it.anchorMode == "target" }
                if (targetParts.isNotEmpty()) {
                    val maxTargetMs = targetParts.maxOf { it.timeMs }
                    val extraFinisher = events.particles
                        .filter { it.anchorMode == "attacker" && it.timeMs > maxTargetMs + 120 }
                        .map { max(80, it.timeMs) }
                    rawHits = (targetParts.map { max(80, it.timeMs) } + extraFinisher).sorted()
                } else {
                    val actionParts = events.particles.filter { it.anchorMode != "screen" }
                    val minClimaxMs = max(240, (animDurMs * 0.25f).roundToInt())
                    val maxPartMs = actionParts.maxOfOrNull { it.timeMs } ?: 0
                    val lateSounds = events.sounds
                        .filter { it.timeMs >= (animDurMs * 0.30f).roundToInt() }
                        .map { it.timeMs }
                        .distinct()
                    rawHits = when {
                        actionParts.isNotEmpty() && maxPartMs >= minClimaxMs -> actionParts.map { max(80, it.timeMs) }
                        lateSounds.isNotEmpty() -> lateSounds
                        else -> listOf((animDurMs * 0.48f).roundToInt().coerceIn(240, max(280, animDurMs - 160)))
                    }
                }
            }
            val grouped = mutableListOf<Int>()
            for (ms in rawHits.sorted()) {
                if (grouped.isEmpty() || ms - grouped.last() > 40) grouped.add(ms)
            }
            // Sem impactMs no JSON, o golpe final não pode acontecer antes de a explosão aparecer,
            // senão o alvo é arremessado e ela estoura no vazio.
            val peakMs = if (anim != null && anim.impactMs == null) locateImpact(f, anim)?.timeMs else null
            if (peakMs != null && grouped.isNotEmpty() && grouped.last() < peakMs) {
                grouped[grouped.lastIndex] = peakMs
            }
            st.copy(hitTimestampsMs = grouped)
        }

        f.timeline = ActiveTimeline(events = events, strike = finalStrike)
        tickFighterTimeline(f)
        return anim
    }

    private fun getEffectDurationMs(runtime: LoadedNinjaRuntime, spineId: String, effectAnim: String): Int {
        lookupEffectSheet(runtime, spineId, effectAnim)?.let { return max(200, it.durationMs) }
        val sp = runtime.legacySpineEffects[spineId]
            ?: runtime.legacySpineEffects[spineId.lowercase()]
            ?: runtime.legacySpineEffects[CombatParser.toGameSlug(spineId, "effect")]
        val sec = if (effectAnim.isBlank()) sp?.dur?.values?.maxOrNull() else sp?.dur?.get(effectAnim)
        return if (sec != null) max(200, (sec * 1000f).roundToInt()) else 520
    }

    private fun computeStrikeDurationSec(att: FighterEntity, anim: CompiledAnimation?): Float {
        val animDurMs = anim?.durationMs ?: 650
        var maxMs = max(450, animDurMs)
        val tl = att.timeline
        val ev = tl?.events
        if (ev != null) {
            for (p in ev.particles) {
                val effDur = getEffectDurationMs(att.runtime, p.spineId, p.effectAnim)
                val capDur = if (animDurMs > 2600) effDur else min(1200, effDur)
                maxMs = max(maxMs, p.timeMs + capDur)
            }
            for (h in ev.hits) {
                maxMs = max(maxMs, h.timeMs + min(900, getEffectDurationMs(att.runtime, h.spineId, h.effectAnim)))
            }
            for (s in ev.sounds) {
                val capSound = if (animDurMs > 2600) s.timeMs + 200 else min(2200, s.timeMs + 140)
                maxMs = max(maxMs, capSound)
            }
            tl.strike?.hitTimestampsMs?.forEach { tMs ->
                maxMs = max(maxMs, tMs + 220)
            }
        }
        return (maxMs / 1000f).coerceIn(0.5f, 10.0f)
    }

    private fun lookupEffectSheet(runtime: LoadedNinjaRuntime, spineId: String, effectAnim: String): CompiledAnimation? {
        return runtime.effects["$spineId/$effectAnim"]
            ?: runtime.effects["${spineId.lowercase()}/${effectAnim.lowercase()}"]
            ?: runtime.effects["${CombatParser.toGameSlug(spineId, "effect")}/${CombatParser.toGameSlug(effectAnim, "anim")}"]
    }

    private fun spawnStudioEffect(
        owner: FighterEntity,
        spineId: String,
        effectAnim: String,
        layer: String,
        anchorMode: String,
        targetFighter: FighterEntity? = null,
    ): Boolean {
        val anchorFighter = if (anchorMode == "target" && targetFighter != null) targetFighter else owner
        val resolvedDir = if (anchorMode == "screen") 1 else owner.dir
        val resolvedFighterIdx = if (anchorMode == "world" || anchorMode == "screen") null else anchorFighter.index
        val sheet = lookupEffectSheet(owner.runtime, spineId, effectAnim)
        if (sheet != null && sheet.pages.isNotEmpty()) {
            effects.add(
                ActiveEffectInstance(
                    id = nextEffectId++,
                    kind = "spritesheet",
                    layer = layer,
                    anchorMode = anchorMode,
                    fighterIndex = resolvedFighterIdx,
                    worldX = anchorFighter.x,
                    worldY = anchorFighter.y,
                    dir = resolvedDir,
                    nativeFacing = owner.runtime.facing,
                    charWorldScale = bodyScaleOf(owner),
                    startMs = nowMs,
                    durationMs = max(120, sheet.durationMs).toLong(),
                    sheetAnim = sheet,
                )
            )
            return true
        }
        val sp = owner.runtime.legacySpineEffects[spineId]
            ?: owner.runtime.legacySpineEffects[spineId.lowercase()]
            ?: owner.runtime.legacySpineEffects[CombatParser.toGameSlug(spineId, "effect")]
        val spineAnim = sp?.let { resolveSpineAnim(it, spineId, effectAnim) }
        if (sp != null && spineAnim != null) {
            val durMs = max(180, ((sp.dur[spineAnim] ?: 0.7f) * 1000f).roundToInt()).toLong()
            effects.add(
                ActiveEffectInstance(
                    id = nextEffectId++,
                    kind = "legacy-spine",
                    layer = layer,
                    anchorMode = anchorMode,
                    fighterIndex = resolvedFighterIdx,
                    worldX = anchorFighter.x,
                    worldY = anchorFighter.y,
                    dir = resolvedDir,
                    nativeFacing = owner.runtime.facing,
                    charWorldScale = bodyScaleOf(owner),
                    startMs = nowMs,
                    durationMs = durMs,
                    spineData = sp,
                    spineAnimName = spineAnim,
                )
            )
            return true
        }
        return false
    }

    /**
     * Animação do esqueleto a tocar. Um cut-in não informa o nome: usa a animação de mesmo nome
     * do arquivo ou, na falta dela, a primeira do esqueleto.
     */
    private fun resolveSpineAnim(sp: LegacySpineData, spineId: String, effectAnim: String): String? {
        if (effectAnim.isNotBlank()) return effectAnim.takeIf { sp.anims.containsKey(it) }
        return sp.anims.keys.firstOrNull { it.equals(spineId, ignoreCase = true) } ?: sp.anims.keys.firstOrNull()
    }

    private fun playSoundByName(runtime: LoadedNinjaRuntime, soundName: String) {
        val stem = soundName.replace(Regex("\\.(mp3|ogg|wav)$", RegexOption.IGNORE_CASE), "")
        val sid = runtime.soundIds[soundName]
            ?: runtime.soundIds[stem]
            ?: runtime.soundIds[stem.lowercase()]
            ?: runtime.soundIds[CombatParser.toGameSlug(stem, "sfx")]
        audioEngine.playBuffer(sid, 0.56f)
    }

    private fun tickFighterTimeline(f: FighterEntity) {
        val tl = f.timeline ?: return
        val elapsedMs = max(0L, nowMs - f.animStartMs).toInt()

        tl.events.particles.forEachIndexed { idx, pEv ->
            if (!tl.firedParticles.contains(idx) && elapsedMs >= pEv.timeMs) {
                tl.firedParticles.add(idx)
                val targetIdx = tl.strike?.targetIdx
                spawnStudioEffect(
                    owner = f,
                    spineId = pEv.spineId,
                    effectAnim = pEv.effectAnim,
                    layer = pEv.layer,
                    anchorMode = pEv.anchorMode,
                    targetFighter = targetIdx?.let { fighters[it] },
                )
            }
        }

        tl.events.hits.forEachIndexed { idx, hEv ->
            if (!tl.firedParticles.contains(10000 + idx) && elapsedMs >= hEv.timeMs) {
                tl.firedParticles.add(10000 + idx)
                val target = tl.strike?.let { fighters[it.targetIdx] } ?: nearestEnemy(f) ?: f
                spawnStudioEffect(
                    owner = f,
                    spineId = hEv.spineId,
                    effectAnim = hEv.effectAnim,
                    layer = hEv.layer,
                    anchorMode = "target",
                    targetFighter = target,
                )
            }
        }

        tl.events.sounds.forEachIndexed { idx, sEv ->
            if (!tl.firedSounds.contains(idx) && elapsedMs >= sEv.timeMs) {
                tl.firedSounds.add(idx)
                playSoundByName(f.runtime, sEv.soundName)
            }
        }

        tl.events.videos.forEachIndexed { idx, vEv ->
            if (!tl.firedVideos.contains(idx) && elapsedMs >= vEv.timeMs) {
                tl.firedVideos.add(idx)
                if (triggerTimelineVideoCutIn(f, tl, vEv, elapsedMs)) {
                    return
                }
            }
        }

        tl.strike?.let { st ->
            val target = fighters[st.targetIdx]
            val totalBeats = max(1, st.hitTimestampsMs.size)
            st.hitTimestampsMs.forEachIndexed { beatIdx, hitMs ->
                if (!st.firedHitIndices.contains(beatIdx) && elapsedMs >= hitMs) {
                    st.firedHitIndices.add(beatIdx)
                    deliverSynchronizedHitBeat(f, target, st, totalBeats, beatIdx == totalBeats - 1)
                }
            }
        }
    }

    private fun deliverSynchronizedHitBeat(
        att: FighterEntity,
        tg: FighterEntity,
        st: TimelineStrikeContext,
        totalBeats: Int,
        isFinalBeat: Boolean,
    ) {
        val baseSlice = st.totalDamage / totalBeats
        val remainder = st.totalDamage - baseSlice * totalBeats
        var dmg = baseSlice + if (isFinalBeat) remainder else 0
        if (tg.shield > 0 && dmg > 0) {
            val absorbed = min(tg.shield, dmg)
            tg.shield -= absorbed
            dmg -= absorbed
        }
        tg.hp = max(0f, tg.hp - dmg)
        tg.hitFlash = 0.16f
        att.totalDamage += dmg
        att.biggestHit = max(att.biggestHit, st.totalDamage)

        val hitX = tg.x + (Random.nextFloat() - 0.5f) * 18f
        val hitY = tg.y - tg.runtime.bodyHeight * 0.55f

        dmgNumbers.add(
            DamageNumber(
                x = hitX,
                y = tg.y - tg.runtime.bodyHeight - 6f,
                value = "$dmg${if (st.isCrit && isFinalBeat) "!" else ""}",
                life = 1.35f,
                big = st.isBig && isFinalBeat,
                crit = st.isCrit && isFinalBeat,
                color = Color.parseColor(if (st.isCrit) "#FEF08A" else if (st.isBig) "#FDE047" else "#FBBF24"),
            )
        )

        val hitInc = if (st.actionKind == AnimRoleKey.ULTIMATE) max(3, (18f / totalBeats).roundToInt()) else 1
        addHits(hitInc)

        val nat = att.runtime.entry.combat.nature
        spawnImpactSparks(hitX, hitY, st.isBig && isFinalBeat, nat)
        particles.add(
            SimpleParticle(
                kind = "ring",
                x = tg.x,
                y = hitY,
                vx = 0f,
                vy = 0f,
                g = 0f,
                life = 0.24f,
                maxLife = 0.24f,
                r = 6f,
                growR = if (isFinalBeat) 155f else 105f,
                lineW = if (isFinalBeat) 3.5f else 2.2f,
                color = CombatParser.NATURE_COLORS_INT[nat] ?: Color.parseColor("#FDE047"),
            )
        )
        shake = max(shake, if (st.isBig && isFinalBeat) 0.52f else 0.26f)
        audioEngine.playSynth(if (st.isBig && isFinalBeat) SynthKind.BIG_HIT else SynthKind.HIT)

        if (!isFinalBeat) {
            if (!tg.air && tg.hp > 0f) {
                playFighterRole(tg, AnimRoleKey.HURT, loop = false, lockSec = 0.34f, actionEventOverride = AnimRoleKey.HURT)
            }
            return
        }

        st.finalImpactApplied = true
        val craterR = when (st.actionKind) {
            AnimRoleKey.ULTIMATE -> 82f
            AnimRoleKey.SKILL -> 62f
            AnimRoleKey.CHASE -> 32f
            else -> 48f
        }
        val groundY = findGroundY(tg.x)
        if (abs(tg.y - groundY) < 42f) {
            carveCrater(tg.x, groundY, craterR)
            spawnTerrainBurst(tg.x, groundY, true, nat)
        } else {
            spawnImpactSparks(tg.x, hitY, true, nat)
        }
        if (att.timeline?.events?.hits.isNullOrEmpty() || st.actionKind == AnimRoleKey.CHASE) {
            spawnBeams(tg.x, hitY, att.dir)
        }
        applyHitState(tg, st.causesState, att)

        val appliedLabels = mutableListOf<String>()
        // Efeitos garantidos, aplicados uma vez por golpe (no último impacto).
        for (eff in if (isFinalBeat) st.statusEffects else emptyList()) {
            if (Random.nextFloat() > eff.chance) continue
            val negative = eff.kind != StatusEffectKind.HEAL && eff.kind != StatusEffectKind.SHIELD
            if (negative && tg.hp > 0f && tg.runtime.entry.combat.passive == PassiveKey.IRON_WILL && !tg.ironWillUsed) {
                tg.ironWillUsed = true
                appliedLabels.add("Vontade de Ferro")
                continue
            }
            when (eff.kind) {
                StatusEffectKind.BURN -> { tg.burn = max(tg.burn, eff.turns); appliedLabels.add("Chamas") }
                StatusEffectKind.POISON -> { tg.poison = max(tg.poison, eff.turns); appliedLabels.add("Veneno") }
                StatusEffectKind.PARALYSIS -> if (tg.paralysisImmune > 0) {
                    appliedLabels.add("Imune à paralisia")
                } else {
                    tg.paralysis = max(tg.paralysis, eff.turns)
                    appliedLabels.add("Paralisia")
                }
                StatusEffectKind.SEAL -> { tg.seal = max(tg.seal, eff.turns); appliedLabels.add("Selado") }
                StatusEffectKind.SLOW -> { tg.slow = max(tg.slow, eff.turns); appliedLabels.add("Lento") }
                StatusEffectKind.SUPPRESS -> { tg.suppress = max(tg.suppress, eff.turns); appliedLabels.add("Suprimido") }
                StatusEffectKind.HEAL -> {
                    att.hp = min(att.maxHp.toFloat(), att.hp + eff.potency)
                    dmgNumbers.add(
                        DamageNumber(
                            x = att.x,
                            y = att.y - att.runtime.bodyHeight - 10f,
                            value = "+${eff.potency}",
                            life = 1.3f,
                            big = false,
                            crit = false,
                            color = Color.parseColor("#4ADE80"),
                        )
                    )
                    appliedLabels.add("Cura")
                }
                StatusEffectKind.SHIELD -> { tg.let { att.shield += eff.potency }; appliedLabels.add("Escudo") }
            }
        }

        if (st.actionKind == AnimRoleKey.CHASE) {
            val label = if (teamSize > 1) "${att.runtime.entry.name.split(" ")[0]} · ${st.hitLabel}" else st.hitLabel
            showComboBanner(st.causesState, label, st.comboCount)
        }

        appliedLabels.forEach { if (it != "Cura" && it != "Escudo") flashStatus(tg, it) }
        if ("Escudo" in appliedLabels) flashStatus(att, "Escudo")
        val suffix = if (appliedLabels.isNotEmpty()) " · ${appliedLabels.joinToString(" · ")}" else ""
        val prefix = when (st.actionKind) {
            AnimRoleKey.ULTIMATE -> "ÔGI · "
            AnimRoleKey.CHASE -> "PERSEGUIÇÃO · "
            AnimRoleKey.SKILL -> "JUTSU · "
            else -> ""
        }
        pushCallout(
            "$prefix${CombatParser.CHASE_STATE_LABELS[st.causesState]}$suffix",
            tg.x,
            tg.y - tg.runtime.bodyHeight * 0.85f,
            appliedLabels.firstOrNull { it != "Cura" }?.let { BattleFx.statusColor(it) }
                ?: Color.parseColor(if (st.actionKind == AnimRoleKey.CHASE) "#7DD3FC" else "#FDE047"),
        )
        emitUi(true)
    }

    private fun applyHitState(tg: FighterEntity, state: ChaseState, att: FighterEntity) {
        tg.chaseState = state
        particles.add(
            SimpleParticle(
                kind = "ring",
                x = tg.x,
                y = tg.y - tg.runtime.bodyHeight * 0.5f,
                vx = 0f,
                vy = 0f,
                g = 0f,
                life = 0.3f,
                maxLife = 0.3f,
                r = 8f,
                growR = 160f,
                lineW = 3f,
                color = Color.WHITE,
            )
        )
        val pushDir = if (att.x < tg.x) 1 else -1
        when (state) {
            ChaseState.FALL -> {
                playFighterRole(tg, AnimRoleKey.FALL, loop = false, lockSec = 1.0f, actionEventOverride = AnimRoleKey.HURT)
            }
            ChaseState.BACK -> {
                tg.vx = pushDir * 310f
                tg.vy = CombatParser.CHASE_LAUNCH_VY[ChaseState.BACK] ?: -180f
                tg.air = true
                playFighterRole(tg, AnimRoleKey.HURT, loop = false, lockSec = 0.65f, actionEventOverride = AnimRoleKey.HURT)
            }
            else -> {
                tg.vy = CombatParser.CHASE_LAUNCH_VY[state] ?: -380f
                tg.vx = pushDir * 64f
                tg.air = true
                playFighterRole(tg, AnimRoleKey.FLY, loop = true, lockSec = 0f, actionEventOverride = AnimRoleKey.HURT)
            }
        }
    }

    /* ---------- Turn & Combat Flow ---------- */

    private fun advanceTurn(first: Boolean) {
        if (!first) activeTeam = if (activeTeam == 0) 1 else 0
        val team = activeTeam
        val members = teamMembers(team)
        for (step in 1..members.size) {
            val slot = (turnCursor[team] + step) % members.size
            if (members[slot].hp > 0f) {
                turnCursor[team] = slot
                turnIndex = members[slot].index
                focus[team] = turnIndex
                break
            }
        }
        val enemyTeam = if (team == 0) 1 else 0
        if (fighters[focus[enemyTeam]].hp <= 0f) {
            teamMembers(enemyTeam).firstOrNull { it.hp > 0f }?.let { focus[enemyTeam] = it.index }
        }
    }

    private fun startTurn(first: Boolean = false) {
        advanceTurn(first)
        round++
        wind = Wind.random()
        timerSec = TURN_TIME_SEC
        camFree = false
        aim = null
        sling = null
        aiPlan = null
        val active = fighters[turnIndex]
        active.moveUsed = 0f
        active.armedAction = ActionChoice.ATTACK

        if (active.burn > 0 && active.hp > 0f) {
            active.burn--
            val dot = combatRules.burnDamagePerTurn
            active.hp = max(0f, active.hp - dot)
            pushCallout("Chamas -$dot", active.x, active.y - active.runtime.bodyHeight, Color.parseColor("#FB923C"))
            dmgNumbers.add(
                DamageNumber(active.x, active.y - active.runtime.bodyHeight - 10f, "-$dot", 1.2f, false, false, Color.parseColor("#FB923C"))
            )
        }
        if (active.poison > 0 && active.hp > 0f) {
            active.poison--
            val dot = combatRules.poisonDamagePerTurn
            active.hp = max(0f, active.hp - dot)
            pushCallout("Veneno -$dot", active.x, active.y - active.runtime.bodyHeight - 18f, Color.parseColor("#A855F7"))
        }
        applyFireZones(active)
        applyLava(active)
        // Estado do turno: fixado antes de baixar os contadores, para um efeito de 1 turno
        // valer no turno de quem o recebeu (antes, ele acabava antes de agir).
        active.slowedNow = active.slow > 0
        active.sealedNow = active.seal > 0
        active.paralyzedNow = false
        if (active.slow > 0) active.slow--
        if (active.seal > 0) active.seal--
        if (active.suppress > 0) active.suppress--
        if (active.paralysisImmune > 0) active.paralysisImmune--

        if (round > getMaxRounds()) {
            val r0 = teamHpRatio(0)
            val r1 = teamHpRatio(1)
            for (f in fighters) {
                if (r0 == r1 || f.team == (if (r0 > r1) 1 else 0)) f.hp = 0f
            }
        }
        if (active.hp <= 0f) {
            phase = BattlePhase.AFTER
            afterTimer = 1.0f
            emitUi(true)
            return
        }
        if (active.paralysis > 0) {
            active.paralysis--
            active.paralysisImmune = statusRules.paralysisImmunityTurns
            if (teamSize > 1) {
                // Em equipe: perde a vez (os aliados continuam jogando).
                pushCallout("Paralisado!", active.x, active.y - active.runtime.bodyHeight, Color.parseColor("#FDE047"))
                phase = BattlePhase.AFTER
                afterTimer = 1.1f
                emitUi(true)
                return
            }
            // 1 contra 1: não anda nem usa técnica, mas ainda atira.
            active.paralyzedNow = true
            pushCallout("Paralisado! Só pode atirar", active.x, active.y - active.runtime.bodyHeight, Color.parseColor("#FDE047"))
        }
        // Selamento bloqueia as técnicas, não o ganho de chakra.
        active.chakra = combatRules.chakraAtTurnStart(active.chakra, sealed = false)
        nearestEnemy(active)?.let { foe -> active.dir = if (foe.x >= active.x) 1 else -1 }

        if (isAiTurn()) {
            planAiShot()
        } else {
            phase = BattlePhase.AIM
        }
        emitUi(true)
    }

    private fun planAiShot() {
        phase = BattlePhase.AI
        val ai = fighters[turnIndex]
        ai.armedAction = when {
            ai.chakra >= 100f && !techniquesBlocked(ai) -> ActionChoice.ULTIMATE
            ai.runtime.entry.combat.hasDistinctSkill &&
                ai.chakra >= ai.runtime.entry.combat.skill.chakraCost &&
                !techniquesBlocked(ai) &&
                Random.nextFloat() < aiDifficulty.skillChance -> ActionChoice.SKILL
            else -> ActionChoice.ATTACK
        }
        val origin = getLaunchOrigin(ai)
        val best = livingEnemies(ai).map { target ->
            val shot = solveAiShot(origin, target)
            val reachable = shot.third < max(26f, target.runtime.bodyWidth * 0.5f)
            val wounded = 1f - target.hp / target.maxHp
            val alreadyAirborne = if (target.air) 0.15f else 0f
            // Difícil: prefere alvos em que o tiro que atravessa ou de área pega mais inimigos.
            val extraTargets = if (aiDifficulty.usesShapes) extraTargetsFor(ai, target) else 0
            val score = (if (reachable) 10f else -shot.third / 100f) + wounded * 2f + alreadyAirborne +
                extraTargets * 1.5f + Random.nextFloat() * 0.5f
            shot to score
        }.maxByOrNull { it.second }?.first ?: Triple((-PI * 0.72).toFloat(), 0.7f, 1e9f)

        val jitter = (Random.nextFloat() - 0.5f) * aiDifficulty.aimJitter
        aiPlan = AiPlan(
            angle = best.first + jitter,
            power = (best.second * (1f + jitter * 0.65f)).coerceIn(0.2f, 1f),
            delay = 1.35f,
        )
    }

    /** Quantos outros inimigos o golpe armado pegaria acertando [target] (atravessa/área). */
    private fun extraTargetsFor(ai: FighterEntity, target: FighterEntity): Int {
        val combat = ai.runtime.entry.combat
        val shape = when (ai.armedAction) {
            ActionChoice.ULTIMATE -> combat.ultimate.shape
            ActionChoice.SKILL -> combat.skill.shape
            ActionChoice.ATTACK -> combat.attack.shape
        }
        val hitY = target.y - target.runtime.bodyHeight * 0.5f
        val dir = if (target.x >= ai.x) 1 else -1
        return livingEnemies(ai).count { other ->
            other !== target && when (shape) {
                ShotShape.SINGLE -> false
                ShotShape.AREA -> BattleGeometry.inArea(target.x, hitY, bodyOf(other))
                ShotShape.LINE -> BattleGeometry.inLine(target.x, hitY, dir, bodyOf(other))
            }
        }
    }

    private fun solveAiShot(origin: Pair<Float, Float>, target: FighterEntity): Triple<Float, Float, Float> {
        val tx = target.x
        // Difícil mira na parte de cima do corpo (crítico); os outros, no meio.
        val ty = target.y - target.runtime.bodyHeight * (if (aiDifficulty.aimsHead) 0.83f else 0.5f)
        // Fácil não leva o vento em conta.
        val aiWind = if (aiDifficulty.readsWind) wind else Wind.CALM
        var bestAngle = (-PI * 0.72).toFloat()
        var bestPower = 0.7f
        var bestDist = 1e9f
        // O computador mira com a física do próprio elemento (quique, vento, velocidade).
        val motion = motionOf(fighters[turnIndex])
        for (i in 0 until aiDifficulty.solverTries) {
            val right = tx > origin.first
            val angle = if (right) {
                -(0.18f + Random.nextFloat() * 1.2f)
            } else {
                (-PI).toFloat() + (0.18f + Random.nextFloat() * 1.2f)
            }
            val power = 0.28f + Random.nextFloat() * 0.72f
            // Mesma física do tiro de verdade: o computador prevê exatamente o que vai acontecer.
            val s = ProjectilePhysics.launch(origin.first, origin.second, angle, power, motion)
            var minDist = 1e9f
            for (step in 0 until AI_SIM_STEPS) {
                val contact = ProjectilePhysics.advance(s, aiWind, motion, solidCheck)
                minDist = min(minDist, hypot(s.x - tx, s.y - ty))
                if (contact == ProjectilePhysics.Contact.LANDED || s.y > WORLD_H + 180f) break
            }
            if (minDist < bestDist) {
                bestAngle = angle
                bestPower = power
                bestDist = minDist
            }
        }
        return Triple(bestAngle, bestPower, bestDist)
    }

    private fun getLaunchOrigin(f: FighterEntity): Pair<Float, Float> {
        val slug = CombatParser.resolveRoleAnimationSlug(f.runtime.roles, f.runtime.animations.keys, AnimRoleKey.ATTACK)
        val anim = getFighterAnim(f, slug)
        val sampleMs = if (anim != null) (anim.durationMs * 0.35f).roundToInt().toLong() else 0L
        return SpriteAnimator.sampleEmitterWorldPosition(
            anim = anim,
            elapsedMs = sampleMs,
            worldX = f.x,
            worldY = f.y,
            dir = f.dir,
            nativeFacing = f.runtime.facing,
            charWorldScale = f.runtime.charWorldScale,
            bodyHeight = f.runtime.bodyHeight,
        )
    }

    private fun fireShot() {
        val currentAim = aim ?: return
        val f = fighters[turnIndex]
        f.dir = if (cos(currentAim.angle) >= 0f) 1 else -1
        val anim = playFighterRole(f, AnimRoleKey.ATTACK, loop = false, lockSec = 0.28f, suppressTimelineEvents = true)
        val origin = SpriteAnimator.sampleEmitterWorldPosition(
            anim = anim,
            elapsedMs = if (anim != null) (anim.durationMs * 0.35f).roundToInt().toLong() else 0L,
            worldX = f.x,
            worldY = f.y,
            dir = f.dir,
            nativeFacing = f.runtime.facing,
            charWorldScale = f.runtime.charWorldScale,
            bodyHeight = f.runtime.bodyHeight,
        )
        spawnMuzzleBurst(origin.first, origin.second, currentAim.angle, f.runtime.entry.combat.nature)
        audioEngine.playSynth(SynthKind.LAUNCH)
        val launch = ProjectilePhysics.launch(origin.first, origin.second, currentAim.angle, currentAim.power, motionOf(f))
        projectile = Projectile(
            x = launch.x,
            y = launch.y,
            vx = launch.vx,
            vy = launch.vy,
            actionChoice = f.armedAction,
            bouncesLeft = launch.bouncesLeft,
        )
        projectileClock = 0f
        phase = BattlePhase.FLY
        aim = null
        camFree = false
        emitUi(true)
    }

    /** O ponto (x, y) está dentro do corpo do lutador? */
    private fun isBodyHit(o: FighterEntity, x: Float, y: Float): Boolean =
        abs(x - o.x) < max(22f, o.runtime.bodyWidth * 0.45f) &&
            y > o.y - o.runtime.bodyHeight &&
            y < o.y + 4f

    private fun bodyOf(f: FighterEntity) = BattleGeometry.Body(f.x, f.y, f.runtime.bodyHeight)

    /**
     * Inimigos que o golpe pega além do alvo principal: os que estão na linha reta que segue
     * do impacto, no sentido do tiro (atravessa), ou num raio em volta do impacto (área).
     * Também desenha o alcance, para o jogador ver até onde o golpe chegou.
     */
    private fun secondaryTargets(
        att: FighterEntity,
        primary: FighterEntity,
        shape: ShotShape,
        x: Float,
        y: Float,
        flight: ProjectilePhysics.State?,
    ): List<FighterEntity> {
        val candidates = livingEnemies(att).filter { it !== primary }
        val color = CombatParser.NATURE_COLORS_INT[att.runtime.entry.combat.nature] ?: Color.WHITE
        return when (shape) {
            ShotShape.SINGLE -> emptyList()
            ShotShape.AREA -> {
                // anel que cresce até o raio da área
                particles.add(
                    SimpleParticle("ring", x, y, 0f, 0f, 0f, AREA_FX_SEC, AREA_FX_SEC, 12f,
                        BattleGeometry.AREA_RADIUS / AREA_FX_SEC, 5f, color)
                )
                shake = max(shake, 0.3f)
                candidates.filter { BattleGeometry.inArea(x, y, bodyOf(it)) }
            }
            ShotShape.LINE -> {
                val vx = flight?.vx ?: 0f
                val dir = if (abs(vx) > 1f) (if (vx > 0f) 1 else -1) else att.dir
                // rajada em linha reta até o fim do alcance
                var d = 0f
                while (d <= BattleGeometry.LINE_RANGE) {
                    spawnImpactSparks(x + d * dir, y, false, att.runtime.entry.combat.nature)
                    d += LINE_FX_SPACING
                }
                spawnBeams(x, y, dir)
                candidates.filter { BattleGeometry.inLine(x, y, dir, bodyOf(it)) }
            }
        }
    }

    /** Tiro de Fogo: o chão onde caiu (ou onde estava o alvo) fica em chamas. */
    private fun igniteGround(att: FighterEntity, x: Float, y: Float) {
        if (att.runtime.entry.combat.nature != NatureKey.FIRE) return
        if (elementRules.fireTurns <= 0 || elementRules.fireDamage <= 0) return
        // "N turnos" = N turnos de cada ninja vivo.
        val turns = elementRules.fireTurns * fighters.count { it.hp > 0f }
        fireZones.add(FireZone(x, y, elementRules.fireRadius, turns))
    }

    /** Começo do turno: queima quem está no chão em chamas e apaga as zonas que acabaram. */
    private fun applyFireZones(active: FighterEntity) {
        if (fireZones.isEmpty()) return
        val burning = active.hp > 0f && fireZones.any { z ->
            abs(active.x - z.x) < z.radius && abs(active.y - z.y) < FIRE_ZONE_HEIGHT
        }
        if (burning) {
            val dot = elementRules.fireDamage
            active.hp = max(0f, active.hp - dot)
            active.hitFlash = 0.15f
            pushCallout("Chão em chamas -$dot", active.x, active.y - active.runtime.bodyHeight - 30f, Color.parseColor("#F97316"))
            dmgNumbers.add(
                DamageNumber(active.x, active.y - active.runtime.bodyHeight - 10f, "-$dot", 1.2f, false, false, Color.parseColor("#F97316"))
            )
        }
        fireZones.forEach { it.turnsLeft-- }
        fireZones.removeAll { it.turnsLeft <= 0 }
    }

    /** Começo do turno: a lava sobe e queima quem começa o turno com os pés nela. */
    private fun applyLava(active: FighterEntity) {
        val start = BalanceStore.current.rules.lavaStartRound
        lavaTarget = combatRules.lavaLevel(round, WORLD_H.toFloat())
        val calloutY = active.y - active.runtime.bodyHeight - 46f
        when (start - round) {
            2 -> pushCallout("A lava sobe em 2 turnos!", active.x, calloutY, Color.parseColor("#FB923C"))
            1 -> pushCallout("A lava sobe no próximo turno!", active.x, calloutY, Color.parseColor("#FB923C"))
            0 -> {
                pushCallout("A LAVA ESTÁ SUBINDO!", active.x, calloutY, Color.parseColor("#EF4444"))
                shake = max(shake, 0.35f)
            }
        }
        if (active.hp > 0f && active.y >= lavaTarget) {
            val dot = combatRules.lavaDamagePerTurn
            active.hp = max(0f, active.hp - dot)
            active.hitFlash = 0.2f
            pushCallout("Lava -$dot", active.x, active.y - active.runtime.bodyHeight - 24f, Color.parseColor("#EF4444"))
            dmgNumbers.add(
                DamageNumber(active.x, active.y - active.runtime.bodyHeight - 10f, "-$dot", 1.3f, false, false, Color.parseColor("#EF4444"))
            )
        }
    }

    /** A lava sobe suave até a altura do turno e solta bolhas. */
    private fun updateLava(dt: Float) {
        lavaLevel += (lavaTarget - lavaLevel) * min(1f, dt * 1.5f)
        if (lavaLevel >= WORLD_H - 1f) return
        lavaBubbleClock -= dt
        if (lavaBubbleClock > 0f) return
        lavaBubbleClock = 0.12f
        val bx = Random.nextFloat() * WORLD_W
        particles.add(
            SimpleParticle(
                "circle", bx, lavaLevel + 6f,
                0f, -30f - Random.nextFloat() * 40f, 0f,
                0.6f, 0.6f, 2.5f + Random.nextFloat() * 3.5f,
                color = if (Random.nextBoolean()) Color.parseColor("#FDBA74") else Color.parseColor("#FDE047"),
            )
        )
    }

    private fun drawLava(canvas: Canvas, nowMs: Long) {
        if (lavaLevel >= WORLD_H - 1f) return
        val top = lavaLevel
        val t = nowMs / 1000f
        val path = Path().apply {
            moveTo(0f, WORLD_H.toFloat() + 40f)
            lineTo(0f, top)
            var x = 0f
            while (x <= WORLD_W) {
                lineTo(x, top + sin(x / 60f + t * 2.2f) * 5f + sin(x / 23f - t * 3.1f) * 2f)
                x += 12f
            }
            lineTo(WORLD_W.toFloat(), WORLD_H.toFloat() + 40f)
            close()
        }
        lavaPaint.shader = LinearGradient(
            0f, top, 0f, WORLD_H.toFloat(),
            intArrayOf(Color.parseColor("#FDBA74"), Color.parseColor("#F97316"), Color.parseColor("#B91C1C"), Color.parseColor("#450A0A")),
            floatArrayOf(0f, 0.08f, 0.45f, 1f),
            Shader.TileMode.CLAMP,
        )
        lavaPaint.alpha = 235
        canvas.drawPath(path, lavaPaint)
        // brilho na superfície
        strokePaint.shader = null
        strokePaint.color = Color.parseColor("#FEF3C7")
        strokePaint.alpha = 200
        strokePaint.strokeWidth = 3f
        val edge = Path().apply {
            moveTo(0f, top)
            var x = 0f
            while (x <= WORLD_W) {
                lineTo(x, top + sin(x / 60f + t * 2.2f) * 5f + sin(x / 23f - t * 3.1f) * 2f)
                x += 12f
            }
        }
        canvas.drawPath(edge, strokePaint)
        strokePaint.alpha = 255
    }

    /** Chamas subindo das zonas em chamas. */
    private fun updateFireZones(dt: Float) {
        for (z in fireZones) {
            z.emitClock -= dt
            if (z.emitClock > 0f) continue
            z.emitClock = 0.07f
            repeat(2) {
                val px = z.x + (Random.nextFloat() * 2f - 1f) * z.radius
                particles.add(
                    SimpleParticle(
                        "circle", px, z.y - 4f,
                        (Random.nextFloat() - 0.5f) * 30f, -60f - Random.nextFloat() * 70f, -20f,
                        0.55f, 0.55f, 3f + Random.nextFloat() * 3f,
                        color = if (Random.nextBoolean()) Color.parseColor("#F97316") else Color.parseColor("#FDE047"),
                    )
                )
            }
        }
    }

    private fun applySecondaryHit(att: FighterEntity, target: FighterEntity, damage: Int) {
        target.hp = max(0f, target.hp - damage)
        target.hitFlash = 0.15f
        att.totalDamage += damage
        spawnImpactSparks(target.x, target.y - target.runtime.bodyHeight * 0.5f, false, att.runtime.entry.combat.nature)
        dmgNumbers.add(
            DamageNumber(target.x, target.y - target.runtime.bodyHeight - 8f, "$damage", 1.2f, false, false, Color.parseColor("#FCA5A5"))
        )
        playFighterRole(target, AnimRoleKey.HURT, loop = false, lockSec = 0.45f, actionEventOverride = AnimRoleKey.HURT)
    }

    private fun onProjectileImpact(
        x: Float,
        y: Float,
        hitFighter: FighterEntity?,
        headshot: Boolean = false,
        flight: ProjectilePhysics.State? = null,
    ) {
        val att = fighters[turnIndex]
        val actionChoice = projectile?.actionChoice ?: att.armedAction
        val isUlt = hitFighter != null && actionChoice == ActionChoice.ULTIMATE && att.chakra >= 100f
        val isSkill = hitFighter != null && !isUlt && actionChoice == ActionChoice.SKILL && att.chakra >= att.runtime.entry.combat.skill.chakraCost
        val nature = att.runtime.entry.combat.nature
        projectile = null

        if (hitFighter == null) {
            // Errar não usa a técnica: vale o formato do ataque normal (área explode maior).
            val areaShot = att.runtime.entry.combat.attack.shape == ShotShape.AREA
            val earth = nature == NatureKey.EARTH
            val craterR = (if (areaShot) 48f else 34f) * (if (earth) elementRules.earthCrater else 1f)
            val splashRadius = if (areaShot) AREA_MISS_RADIUS else craterR + 34f
            carveCrater(x, y, craterR)
            igniteGround(att, x, y)
            spawnTerrainBurst(x, y, false, nature)
            shake = max(shake, 0.14f)
            for (f in fighters) {
                if (f.hp <= 0f) continue
                if (teamSize > 1 && f.team == att.team && f !== att) continue
                val dist = hypot(x - f.x, y - (f.y - f.runtime.bodyHeight * 0.5f))
                if (dist < splashRadius) {
                    val splashDmg = combatRules.splashDamage(
                        att.runtime.entry.combat.baseDmg,
                        if (f === att) 1f else damageFactor(att, f),
                    )
                    f.hp = max(0f, f.hp - splashDmg)
                    f.hitFlash = 0.15f
                    dmgNumbers.add(
                        DamageNumber(f.x, f.y - f.runtime.bodyHeight - 8f, "$splashDmg", 1.2f, false, false, Color.parseColor("#FCA5A5"))
                    )
                    playFighterRole(f, AnimRoleKey.HURT, loop = false, lockSec = 0.45f, actionEventOverride = AnimRoleKey.HURT)
                }
            }
            att.chakra = combatRules.chakraAfterMiss(att.chakra, sealed = false)
            if (att.runtime.entry.combat.passive == PassiveKey.CHAKRA_FOCUS) {
                att.chakra = min(CombatRules.CHAKRA_MAX, att.chakra + passiveRules.chakraFocusOnMiss)
            }
            pushCallout("Errou...", x, y - 16f, Color.parseColor("#CBD5E1"))
            phase = BattlePhase.AFTER
            afterTimer = 1.2f
            emitUi(true)
            return
        }

        hitFighter.hitFlash = 0.16f
        hitFighter.vx = 0f
        spawnImpactSparks(x, y, false, nature)
        shake = max(shake, 0.18f)
        audioEngine.playSynth(SynthKind.HIT)
        pushCallout(
            when {
                isUlt -> "ÔGI ATIVADO!"
                headshot -> "CRÍTICO!"
                else -> "ACERTOU!"
            },
            x,
            y - 20f,
            Color.parseColor("#FDE047"),
        )
        phase = BattlePhase.AFTER
        afterTimer = 1.3f

        val effectiveChoice = when {
            isUlt -> ActionChoice.ULTIMATE
            isSkill -> ActionChoice.SKILL
            else -> ActionChoice.ATTACK
        }
        val roleForChoice = when (effectiveChoice) {
            ActionChoice.ULTIMATE -> AnimRoleKey.ULTIMATE
            ActionChoice.SKILL -> AnimRoleKey.SKILL
            ActionChoice.ATTACK -> AnimRoleKey.ATTACK
        }
        val specForChoice = when (effectiveChoice) {
            ActionChoice.ULTIMATE -> att.runtime.entry.combat.ultimate
            ActionChoice.SKILL -> att.runtime.entry.combat.skill
            ActionChoice.ATTACK -> att.runtime.entry.combat.attack
        }
        // Atravessa / área: os outros inimigos pegos levam uma fração do golpe, já no impacto.
        val primaryNoCrit =
            combatRules.strikeDamage(att.runtime.entry.combat.baseDmg, specForChoice.damageMultiplier, isCrit = false)
        for (other in secondaryTargets(att, hitFighter, specForChoice.shape, x, y, flight)) {
            applySecondaryHit(att, other, combatRules.secondaryDamage(primaryNoCrit, damageFactor(att, other)))
        }
        igniteGround(att, hitFighter.x, hitFighter.y)
        val adv = advantageOf(att, hitFighter)
        if (adv != 1f) {
            pushCallout(
                if (adv > 1f) "VANTAGEM DE ELEMENTO" else "DESVANTAGEM DE ELEMENTO",
                x,
                y - 48f,
                Color.parseColor(if (adv > 1f) "#86EFAC" else "#94A3B8"),
            )
        }

        val stopDist = computeStrikeStopDistance(att, roleForChoice, specForChoice.animSlug)
        focus[hitFighter.team] = hitFighter.index
        val x1 = strikeStandX(hitFighter.x, att.x, stopDist)
        val dashSeq = DashSequence(
            attackerIdx = att.index,
            targetIdx = hitFighter.index,
            homes = mutableMapOf(att.index to att.x),
            returns = mutableListOf(),
            actionChoice = effectiveChoice,
            phase = DashPhase.APPROACH,
            t = 0f,
            x0 = att.x,
            x1 = x1,
            dashDur = min(0.55f, 0.18f + abs(hitFighter.x - att.x) / 3400f),
            waitDur = 0f,
            strikeElapsed = 0f,
            strikeDur = 0.8f,
            xChaseStart = att.x,
            xChaseEnd = hitFighter.x,
            lastCausedState = ChaseState.POPUP,
            headshot = headshot,
        )
        dash = dashSeq
        emitUi(true)
    }

    private fun triggerTimelineVideoCutIn(
        att: FighterEntity,
        tl: ActiveTimeline,
        vEv: AnimationVideoEvent,
        triggerElapsedMs: Int,
    ): Boolean {
        if (cutInPending != null) return false
        val combat = att.runtime.entry.combat
        val vidKey = vEv.key
        val videoRef = (if (vidKey.isNotBlank()) {
            att.runtime.videoRefs[vidKey]
                ?: att.runtime.videoRefs[vidKey.lowercase()]
                ?: att.runtime.videoRefs[CombatParser.toGameSlug(vidKey, "video")]
        } else null) ?: att.runtime.videoRefs["ultimate"] ?: att.runtime.videoRefs.values.firstOrNull()
        if (videoRef == null) return false

        val nextImpact = tl.strike?.hitTimestampsMs?.firstOrNull { it > vEv.timeMs + 1200 }
        val nextSound = tl.events.sounds.firstOrNull { it.timeMs > vEv.timeMs + 1200 }?.timeMs
        val nextHit = tl.events.hits.firstOrNull { it.timeMs > vEv.timeMs + 1200 }?.timeMs
        val nextParticle = tl.events.particles.firstOrNull { it.timeMs > vEv.timeMs + 1200 }?.timeMs
        val resumeCandidates = listOfNotNull(
            nextImpact?.minus(320),
            nextSound?.minus(240),
            nextHit?.minus(280),
            nextParticle?.minus(220),
        )
        val resumeTargetMs = resumeCandidates.minOrNull()?.coerceAtLeast(vEv.timeMs) ?: vEv.timeMs
        val skipHoldMs = (resumeTargetMs - triggerElapsedMs).coerceAtLeast(0).toLong()

        val pending = CutInPending(
            active = true,
            showVideo = true,
            videoRef = videoRef,
            icoRef = att.runtime.entry.previewIcoRef ?: att.runtime.entry.previewFaceRef,
            skillName = combat.ultimate.name,
            ninjaName = att.runtime.entry.name,
            onDone = {
                if (skipHoldMs > 0L) {
                    att.animStartMs -= skipHoldMs
                    att.lockSec = max(0f, att.lockSec - skipHoldMs / 1000f)
                    for (i in effects.indices) {
                        val eff = effects[i]
                        if (eff.fighterIndex == att.index || eff.anchorMode == "screen") {
                            effects[i] = eff.copy(startMs = eff.startMs - skipHoldMs)
                        }
                    }
                    dash?.let { d ->
                        if (d.attackerIdx == att.index && (d.phase == DashPhase.STRIKE || d.phase == DashPhase.CHASE_STRIKE)) {
                            d.strikeElapsed += skipHoldMs / 1000f
                        }
                    }
                    tl.events.sounds.forEachIndexed { idx, sEv ->
                        if (sEv.timeMs in (vEv.timeMs + 1)..resumeTargetMs) {
                            tl.firedSounds.add(idx)
                        }
                    }
                    tl.events.particles.forEachIndexed { idx, pEv ->
                        if (pEv.timeMs in (vEv.timeMs + 1)..resumeTargetMs) {
                            tl.firedParticles.add(idx)
                        }
                    }
                    tl.events.hits.forEachIndexed { idx, hEv ->
                        if (hEv.timeMs in (vEv.timeMs + 1)..resumeTargetMs) {
                            tl.firedParticles.add(10000 + idx)
                        }
                    }
                }
            },
        )
        cutInPending = pending
        val rSafety = Runnable { finishCutInVideo() }
        pending.safetyRunnable = rSafety
        mainHandler.postDelayed(rSafety, 10000L)
        emitUi(true)
        return true
    }

    private fun beginMeleeStrike(d: DashSequence, isChase: Boolean) {
        val att = fighters[d.attackerIdx]
        val tg = fighters[d.targetIdx]
        val combat = att.runtime.entry.combat
        att.dir = if (att.x <= tg.x) 1 else -1

        if (isChase && d.activeChaser != null) {
            val ch = d.activeChaser!!
            // Perseguição não é mirada: sem crítico.
            val isCrit = false
            val totalDamage = combatRules.chaseDamage(combat.baseDmg, isCrit, damageFactor(att, tg))
            openComboTap(att, tg, totalDamage)
            val anim = playFighterRole(
                att,
                AnimRoleKey.CHASE,
                loop = false,
                preferredSlug = ch.animSlug,
                actionEventOverride = AnimRoleKey.CHASE,
                strike = TimelineStrikeContext(
                    attackerIdx = d.attackerIdx,
                    targetIdx = d.targetIdx,
                    actionKind = AnimRoleKey.CHASE,
                    totalDamage = totalDamage,
                    isBig = false,
                    isCrit = isCrit,
                    causesState = ch.causesState,
                    statusEffects = ch.statusEffects,
                    hitLabel = ch.name,
                    hitTimestampsMs = emptyList(),
                    comboCount = d.comboCount,
                ),
            )
            d.lastCausedState = ch.causesState
            d.strikeElapsed = 0f
            d.strikeDur = computeStrikeDurationSec(att, anim)
            att.lockSec = d.strikeDur
            return
        }

        val spec = when (d.actionChoice) {
            ActionChoice.ULTIMATE -> combat.ultimate
            ActionChoice.SKILL -> combat.skill
            ActionChoice.ATTACK -> combat.attack
        }
        val role = when (d.actionChoice) {
            ActionChoice.ULTIMATE -> AnimRoleKey.ULTIMATE
            ActionChoice.SKILL -> AnimRoleKey.SKILL
            ActionChoice.ATTACK -> AnimRoleKey.ATTACK
        }
        when (d.actionChoice) {
            ActionChoice.ULTIMATE -> {
                att.chakra = 0f
                att.armedAction = ActionChoice.ATTACK
            }
            ActionChoice.SKILL -> {
                att.chakra = combatRules.chakraAfterSkill(att.chakra, spec.chakraCost)
                att.armedAction = ActionChoice.ATTACK
            }
            ActionChoice.ATTACK -> att.chakra = combatRules.chakraAfterAttackHit(att.chakra, sealed = false)
        }

        // Crítico pela precisão: o tiro acertou a parte de cima do corpo.
        val isCrit = d.headshot
        val totalDamage = combatRules.strikeDamage(
            combat.baseDmg, spec.damageMultiplier, isCrit, damageFactor(att, tg), critBonusOf(att),
        )
        openComboTap(att, tg, totalDamage)
        val anim = playFighterRole(
            att,
            role,
            loop = false,
            preferredSlug = spec.animSlug,
            actionEventOverride = role,
            strike = TimelineStrikeContext(
                attackerIdx = d.attackerIdx,
                targetIdx = d.targetIdx,
                actionKind = role,
                totalDamage = totalDamage,
                isBig = d.actionChoice == ActionChoice.ULTIMATE,
                isCrit = isCrit,
                causesState = spec.causesState,
                statusEffects = spec.statusEffects,
                hitLabel = spec.name,
                hitTimestampsMs = emptyList(),
                comboCount = 1,
            ),
        )
        d.lastCausedState = spec.causesState
        d.strikeElapsed = 0f
        d.strikeDur = computeStrikeDurationSec(att, anim)
        att.lockSec = d.strikeDur
        emitUi(true)
    }

    private data class ChaserCandidate(val fighter: FighterEntity, val chaser: ChaseSkillSpec, val key: String)

    private fun availableChasers(d: DashSequence): List<ChaserCandidate> {
        val tg = fighters[d.targetIdx]
        val limit = if (teamSize > 1) MAX_TEAM_CHAIN else 3
        if (tg.hp <= 0f || d.usedChaserSlots.size >= limit) return emptyList()
        val turnOwner = fighters[turnIndex]
        val out = mutableListOf<ChaserCandidate>()
        for (fighter in teamMembers(turnOwner.team)) {
            if (fighter.hp <= 0f) continue
            if (fighter !== turnOwner && fighter.paralysis > 0) continue
            if (fighter !== turnOwner && fighter.air && !d.homes.containsKey(fighter.index)) continue
            for (chaser in fighter.runtime.entry.combat.chasers) {
                val key = "${fighter.index}:${chaser.slot}:${chaser.name}"
                if (!d.usedChaserSlots.contains(key)) out.add(ChaserCandidate(fighter, chaser, key))
            }
        }
        return out
    }

    private fun findMatchingChaser(d: DashSequence): ChaserCandidate? {
        val tg = fighters[d.targetIdx]
        return availableChasers(d).firstOrNull { (_, chaser, _) ->
            (tg.chaseState != null && chaser.requiresStates.contains(tg.chaseState)) ||
                (d.lastCausedState != ChaseState.FALL && chaser.requiresStates.contains(d.lastCausedState))
        }
    }

    private fun ensureMoveAnim(f: FighterEntity) {
        val moveSlug = CombatParser.resolveRoleAnimationSlug(f.runtime.roles, f.runtime.animations.keys, AnimRoleKey.MOVE)
        if (f.animSlug != moveSlug) playFighterRole(f, AnimRoleKey.MOVE, loop = true, lockSec = 0f)
    }

    private fun computeStrikeStopDistance(
        att: FighterEntity,
        role: AnimRoleKey,
        preferredSlug: String? = null,
    ): Float {
        val animSlug = CombatParser.resolveRoleAnimationSlug(
            att.runtime.roles,
            att.runtime.animations.keys,
            role,
            preferredSlug,
        )
        val anim = getFighterAnim(att, animSlug)
        val measured = anim?.let { locateImpact(att, it) }
        if (measured != null) return measured.forward.coerceIn(40f, 520f)
        val events = anim?.eventsMs?.particles?.takeIf { it.isNotEmpty() }
            ?: att.runtime.actionEvents[role]?.particles
            ?: emptyList()
        val impactMs = anim?.impactMs.orEmpty()

        var bestReach = 0f
        for (pEv in events) {
            if (pEv.anchorMode != "attacker") continue
            val sp = att.runtime.legacySpineEffects[pEv.spineId]
                ?: att.runtime.legacySpineEffects[pEv.spineId.lowercase()]
                ?: att.runtime.legacySpineEffects[CombatParser.toGameSlug(pEv.spineId, "effect")]
                ?: continue
            val spDur = max(0.2f, sp.dur[pEv.effectAnim] ?: 0.7f)
            val fromImpact = impactMs
                .map { (it - pEv.timeMs) / 1000f }
                .filter { it in 0.04f..spDur }
            val sampleTimes = fromImpact.ifEmpty {
                listOf(0.25f, 0.45f, 0.65f, 0.80f).map { it * spDur }
            }
            val reachSpine = EffectRenderer.estimateForwardImpactReachSpineUnits(sp, pEv.effectAnim, sampleTimes)
            if (reachSpine != null) {
                val reachWorld = reachSpine * bodyScaleOf(att)
                if (reachWorld > bestReach) bestReach = reachWorld
            }
        }
        return if (bestReach > 0f) bestReach.coerceIn(60f, 300f) else 62f
    }

    /** Mede no próprio spritesheet onde a explosão da animação é desenhada. */
    private fun locateImpact(att: FighterEntity, anim: CompiledAnimation): ImpactOffset? {
        impactCache[anim]?.let { return it.offset }
        val w = ((PROBE_MAX_X - PROBE_MIN_X) / PROBE_STEP).toInt()
        val h = ((PROBE_MAX_Y - PROBE_MIN_Y) / PROBE_STEP).toInt()
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.scale(1f / PROBE_STEP, 1f / PROBE_STEP)
        canvas.translate(-PROBE_MIN_X, -PROBE_MIN_Y)
        val frames = ImpactLocator.sampleTimesMs(anim.durationMs, anim.impactMs).map { timeMs ->
            bitmap.eraseColor(Color.TRANSPARENT)
            SpriteAnimator.drawCompiledAnimationFrame(
                canvas = canvas,
                anim = anim,
                elapsedMs = timeMs.toLong(),
                loop = false,
                worldX = 0f,
                worldY = 0f,
                dir = 1,
                nativeFacing = att.runtime.facing,
                charWorldScale = att.runtime.charWorldScale,
            )
            val pixels = IntArray(w * h)
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
            ImpactFrame(pixels, w, h, timeMs)
        }
        bitmap.recycle()
        val offset = ImpactLocator.locate(
            frames = frames,
            originX = -PROBE_MIN_X / PROBE_STEP,
            originY = -PROBE_MIN_Y / PROBE_STEP,
            worldPerPixel = PROBE_STEP,
            bodyReach = PROBE_BODY_REACH,
        )
        impactCache[anim] = CachedImpact(offset)
        return offset
    }

    /** X onde o atacante para; troca de lado se o lado natural cair fora do mapa. */
    private fun strikeStandX(targetX: Float, fromX: Float, distance: Float): Float {
        val minX = 30f
        val maxX = WORLD_W - 30f
        val natural = if (targetX >= fromX) targetX - distance else targetX + distance
        if (natural in minX..maxX) return natural
        val mirrored = targetX * 2f - natural
        return if (mirrored in minX..maxX) mirrored else natural.coerceIn(minX, maxX)
    }

    /**
     * Altura dos pés do atacante. Alvo no chão: mesmo nível dos pés do alvo (é como a arte foi
     * desenhada). Alvo no ar: sobe até a explosão coincidir com o centro do corpo dele.
     */
    private fun strikeStandY(att: FighterEntity, tg: FighterEntity, standX: Float, animSlug: String?, role: AnimRoleKey): Float {
        if (!tg.air) return tg.y
        val slug = CombatParser.resolveRoleAnimationSlug(att.runtime.roles, att.runtime.animations.keys, role, animSlug)
        val impact = getFighterAnim(att, slug)?.let { locateImpact(att, it) }
            ?: return min(findGroundY(standX), tg.y)
        val aligned = tg.y - tg.runtime.bodyHeight * 0.5f - impact.vertical
        return min(aligned, max(findGroundY(standX), tg.y))
    }

    private fun computeChaseStopDistance(ally: FighterEntity, chaser: ChaseSkillSpec): Float {
        return computeStrikeStopDistance(ally, AnimRoleKey.CHASE, chaser.animSlug)
    }

    private fun queueReturn(d: DashSequence, f: FighterEntity) {
        val home = d.homes[f.index] ?: f.x
        f.silhouette = false
        f.lockSec = 0f
        d.returns.add(
            ReturnTrip(
                idx = f.index,
                fromX = f.x,
                fromY = f.y,
                toX = home,
                t = 0f,
                dur = min(0.55f, 0.18f + abs(f.x - home) / 3400f),
            )
        )
    }

    private fun updateReturns(d: DashSequence, dt: Float) {
        val tg = fighters[d.targetIdx]
        val iter = d.returns.iterator()
        while (iter.hasNext()) {
            val trip = iter.next()
            val f = fighters[trip.idx]
            trip.t += dt
            val k = min(1f, trip.t / max(0.05f, trip.dur))
            f.x = trip.fromX + (trip.toX - trip.fromX) * k
            val groundY = findGroundY(f.x)
            f.y = trip.fromY + (groundY - trip.fromY) * k
            f.dir = if (trip.toX >= trip.fromX) 1 else -1
            if (f.hp > 0f) ensureMoveAnim(f)
            if (k >= 1f) {
                f.y = groundY
                f.air = false
                f.vy = 0f
                f.lockSec = 0f
                f.dir = if (tg.x >= f.x) 1 else -1
                if (f.hp > 0f) playFighterRole(f, AnimRoleKey.IDLE, loop = true, lockSec = 0f)
                iter.remove()
            }
        }
    }

    private fun updateDash(dt: Float) {
        val d = dash ?: return
        updateReturns(d, dt)
        val att = fighters[d.attackerIdx]
        val tg = fighters[d.targetIdx]
        fun lerp(a: Float, b: Float, k: Float) = a + (b - a) * k.coerceIn(0f, 1f)

        d.t += dt
        att.silhouette = d.phase == DashPhase.CHASE_DASH || (d.phase == DashPhase.CHASE_STRIKE && d.strikeElapsed < 0.35f)

        when (d.phase) {
            DashPhase.APPROACH -> {
                att.x = lerp(d.x0, d.x1, d.t / max(0.05f, d.dashDur))
                att.y = findGroundY(att.x)
                att.dir = if (d.x1 >= d.x0) 1 else -1
                ensureMoveAnim(att)
                if (d.t >= d.dashDur) {
                    att.x = d.x1
                    val spec = when (d.actionChoice) {
                        ActionChoice.ULTIMATE -> att.runtime.entry.combat.ultimate
                        ActionChoice.SKILL -> att.runtime.entry.combat.skill
                        ActionChoice.ATTACK -> att.runtime.entry.combat.attack
                    }
                    val role = when (d.actionChoice) {
                        ActionChoice.ULTIMATE -> AnimRoleKey.ULTIMATE
                        ActionChoice.SKILL -> AnimRoleKey.SKILL
                        ActionChoice.ATTACK -> AnimRoleKey.ATTACK
                    }
                    att.y = strikeStandY(att, tg, att.x, spec.animSlug, role)
                    att.air = att.y < findGroundY(att.x) - 2f
                    att.vy = 0f
                    d.phase = DashPhase.STRIKE
                    d.t = 0f
                    beginMeleeStrike(d, false)
                }
            }
            DashPhase.STRIKE, DashPhase.CHASE_STRIKE -> {
                d.strikeElapsed += dt
                if (d.phase == DashPhase.CHASE_STRIKE) {
                    att.dir = if (att.x <= tg.x) 1 else -1
                }
                if (d.strikeElapsed >= d.strikeDur) {
                    val st = att.timeline?.strike
                    if (st != null && !st.finalImpactApplied) {
                        deliverSynchronizedHitBeat(att, tg, st, 1, true)
                    }
                    d.phase = DashPhase.CHASE_WAIT
                    d.t = 0f
                    d.waitDur = 0f
                }
            }
            DashPhase.CHASE_WAIT -> {
                d.waitDur += dt
                val next = findMatchingChaser(d)
                val waitingForFall = next == null && tg.hp > 0f && tg.air &&
                    availableChasers(d).any { it.chaser.requiresStates.contains(ChaseState.FALL) }
                if (next != null) {
                    val ally = next.fighter
                    if (ally.index != att.index) {
                        queueReturn(d, att)
                        d.returns.removeAll { it.idx == ally.index }
                        if (!d.homes.containsKey(ally.index)) d.homes[ally.index] = ally.x
                        d.attackerIdx = ally.index
                        focus[ally.team] = ally.index
                    }
                    d.usedChaserSlots.add(next.key)
                    d.activeChaser = next.chaser
                    d.comboCount++
                    d.phase = DashPhase.CHASE_DASH
                    d.t = 0f
                    d.chaseDist = computeChaseStopDistance(ally, next.chaser)
                    d.xChaseStart = ally.x
                    d.yChaseStart = ally.y
                    d.xChaseEnd = strikeStandX(tg.x, ally.x, d.chaseDist)
                    d.yChaseEnd = strikeStandY(ally, tg, d.xChaseEnd, next.chaser.animSlug, AnimRoleKey.CHASE)
                    audioEngine.playSynth(SynthKind.CHASE)
                    pushCallout("PERSEGUIÇÃO!", tg.x, tg.y - tg.runtime.bodyHeight - 24f, Color.parseColor("#7DD3FC"))
                } else if (waitingForFall && d.waitDur < 2.6f) {
                    // Wait for airborne target to touch down
                } else {
                    d.phase = DashPhase.RETURN
                    d.t = 0f
                    queueReturn(d, att)
                }
            }
            DashPhase.CHASE_DASH -> {
                d.xChaseEnd = strikeStandX(tg.x, d.xChaseStart, d.chaseDist)
                d.yChaseEnd = strikeStandY(att, tg, d.xChaseEnd, d.activeChaser?.animSlug, AnimRoleKey.CHASE)
                val k = d.t / 0.16f
                att.x = lerp(d.xChaseStart, d.xChaseEnd, k)
                att.y = lerp(d.yChaseStart, d.yChaseEnd, k)
                att.dir = if (tg.x >= att.x) 1 else -1
                att.vy = 0f
                att.vx = 0f
                ensureMoveAnim(att)
                if (d.t >= 0.16f) {
                    att.x = d.xChaseEnd
                    att.y = d.yChaseEnd
                    att.air = att.y < findGroundY(att.x) - 2f
                    att.vy = 0f
                    att.vx = 0f
                    d.phase = DashPhase.CHASE_STRIKE
                    d.t = 0f
                    beginMeleeStrike(d, true)
                }
            }
            DashPhase.RETURN -> {
                if (d.returns.isEmpty()) dash = null
            }
        }
    }

    private fun endMatch() {
        phase = BattlePhase.OVER
        val alive0 = isTeamAlive(0)
        val alive1 = isTeamAlive(1)
        winnerTeam = when {
            alive0 && !alive1 -> 0
            alive1 && !alive0 -> 1
            else -> -1
        }
        if (winnerTeam == 0 || winnerTeam == 1) {
            val winners = teamMembers(winnerTeam!!).filter { it.hp > 0f }
            winners.forEach { playFighterRole(it, AnimRoleKey.WIN, loop = true, lockSec = 0f) }
            if (winners.isNotEmpty()) focus[winnerTeam!!] = winners[0].index
            audioEngine.playSynth(SynthKind.WIN)
        }
        emitUi(true)
    }

    /* ---------- Frame Step & Render ---------- */

    fun stepAndRender(canvas: Canvas, widthPx: Int, heightPx: Int, densityVal: Float) {
        if (disposed) return
        updateViewportSize(widthPx, heightPx, densityVal)
        val wallNow = System.nanoTime() / 1_000_000L
        val wallDeltaMs = (wallNow - lastNowMs).coerceAtLeast(0L)
        lastNowMs = wallNow
        if (cutInPending == null) {
            val dt = (wallDeltaMs / 1000f).coerceIn(0.001f, 0.05f)
            nowMs += wallDeltaMs
            update(dt)
        }

        render(canvas, widthPx, heightPx)
        if (nowMs - lastUiEmitMs > 90L) {
            emitUi(false)
        }
    }

    private fun update(dt: Float) {
        if (cutInPending != null) return
        val active = fighters[turnIndex]

        val curDashGlobal = dash
        for (f in fighters) {
            if (f.hitFlash > 0f) f.hitFlash = max(0f, f.hitFlash - dt)
            tickFighterTimeline(f)
            if (f.hp <= 0f && isOffMap(f)) continue

            val holdAttackerInChase = curDashGlobal != null &&
                curDashGlobal.attackerIdx == f.index &&
                (curDashGlobal.phase == DashPhase.STRIKE ||
                    curDashGlobal.phase == DashPhase.CHASE_DASH || curDashGlobal.phase == DashPhase.CHASE_STRIKE)
            val holdTargetInChaseStrike = curDashGlobal != null &&
                curDashGlobal.targetIdx == f.index &&
                (curDashGlobal.phase == DashPhase.STRIKE || curDashGlobal.phase == DashPhase.CHASE_STRIKE) &&
                fighters[curDashGlobal.attackerIdx].timeline?.strike?.finalImpactApplied != true
            val holdInAir = holdAttackerInChase || holdTargetInChaseStrike

            if (holdInAir) {
                f.vx = 0f
                f.vy = 0f
            } else {
                if (isSolid(f.x, f.y) && f.vy >= 0f) {
                    var steps = 0
                    while (isSolid(f.x, f.y) && steps++ < 16) f.y -= 1f
                }
                if (f.vy < 0f || !isSolid(f.x, f.y + 1f)) {
                    f.vy += FIGHTER_GRAVITY * dt
                    f.y += f.vy * dt
                    f.air = true
                    if (isOffMap(f)) f.hp = 0f
                } else {
                    if (f.air) {
                        f.air = false
                        f.vx = 0f
                        spawnDust(f.x, f.y, 10)
                        if (f.chaseState == ChaseState.POPUP || f.chaseState == ChaseState.LAUNCHER) {
                            f.chaseState = ChaseState.FALL
                            playFighterRole(f, AnimRoleKey.FALL, loop = false, lockSec = 0.85f)
                        }
                    }
                    f.vy = 0f
                }

                if (abs(f.vx) > 0.5f) {
                    val nx = f.x + f.vx * dt
                    if (nx > 28f && nx < WORLD_W - 28f && !isSolid(nx, f.y - 12f)) {
                        f.x = nx
                    } else {
                        f.vx = 0f
                    }
                    f.vx *= (0.05).pow(dt.toDouble()).toFloat()
                } else {
                    f.vx = 0f
                }
            }

            if (f.hp > 0f && f.lockSec > 0f) f.lockSec = max(0f, f.lockSec - dt)

            val curDash = dash
            val isBusyInDash = curDash != null && (
                (curDash.attackerIdx == f.index && curDash.phase != DashPhase.RETURN) ||
                    curDash.returns.any { it.idx == f.index } ||
                    (curDash.targetIdx == f.index && curDash.phase != DashPhase.RETURN)
                )
            if (f.hp > 0f && !f.air && f.lockSec <= 0f && !isBusyInDash && phase != BattlePhase.OVER) {
                val avail = f.runtime.animations.keys
                val idleSlug = CombatParser.resolveRoleAnimationSlug(f.runtime.roles, avail, AnimRoleKey.IDLE) ?: "idle"
                val moveSlug = CombatParser.resolveRoleAnimationSlug(f.runtime.roles, avail, AnimRoleKey.MOVE)
                // quem está na vez fica na animação de charge em loop; os demais voltam ao idle
                val onTurn = f.index == turnIndex && (phase == BattlePhase.AIM || phase == BattlePhase.AI)
                val restSlug = (if (onTurn) chargeSlugOf(f) else null) ?: idleSlug
                if (f.animSlug != restSlug && f.animSlug != moveSlug) {
                    playFighterRole(f, AnimRoleKey.IDLE, loop = true, lockSec = 0f, preferredSlug = restSlug)
                    f.chaseState = null
                }
            }

            val dieSlug = CombatParser.resolveRoleAnimationSlug(f.runtime.roles, f.runtime.animations.keys, AnimRoleKey.DIE)
            if (f.hp <= 0f && !f.air && f.animSlug != dieSlug) {
                playFighterRole(f, AnimRoleKey.DIE, loop = false, lockSec = 0f)
            }

            if (f.burn > 0 && f.hp > 0f && Random.nextFloat() < 0.45f) {
                val r = Random.nextFloat()
                particles.add(
                    SimpleParticle(
                        kind = "circle",
                        x = f.x + (r - 0.5f) * 28f,
                        y = f.y - r * f.runtime.bodyHeight * 0.85f,
                        vx = (r - 0.5f) * 20f,
                        vy = -55f,
                        g = -80f,
                        life = 0.45f,
                        maxLife = 0.45f,
                        r = 2f + r * 3f,
                        color = Color.parseColor(if (r < 0.5f) "#FB923C" else "#FDE047"),
                    )
                )
            }
        }

        // Active fighter walking
        val moveCap = moveCapOf(active)
        val canMove = phase == BattlePhase.AIM && moveDir != 0 && !isAiTurn() &&
            active.moveUsed < moveCap && active.lockSec <= 0f && dash == null
        val activeMoveSlug = CombatParser.resolveRoleAnimationSlug(active.runtime.roles, active.runtime.animations.keys, AnimRoleKey.MOVE)
        if (canMove) {
            val speed = if (active.slowedNow) 52f else 84f
            val nx = active.x + moveDir * speed * dt
            var ny: Float? = null
            for (climb in 0..14) {
                if (!isSolid(nx, active.y - climb)) {
                    ny = active.y - climb
                    break
                }
            }
            if (ny != null && nx > 28f && nx < WORLD_W - 28f) {
                active.x = nx
                active.y = ny
                active.moveUsed += speed * dt
            }
            active.dir = moveDir
            if (active.animSlug != activeMoveSlug && !active.air) {
                playFighterRole(active, AnimRoleKey.MOVE, loop = true, lockSec = 0f)
            }
        } else if (active.animSlug == activeMoveSlug && dash == null && phase != BattlePhase.OVER) {
            playFighterRole(active, AnimRoleKey.IDLE, loop = true, lockSec = 0f)
        }

        // Turn timer & AI firing
        if (phase == BattlePhase.AIM) {
            timerSec -= dt
            if (timerSec <= 0f) startTurn(false)
        } else if (phase == BattlePhase.AI && aiPlan != null) {
            val plan = aiPlan!!
            aim = AimState(plan.angle, plan.power)
            plan.delay -= dt
            if (plan.delay <= 0f) fireShot()
        }

        // Projectile sub-stepped physics
        if (phase == BattlePhase.FLY && projectile != null) {
            val pr = projectile!!
            val state = ProjectilePhysics.State(pr.x, pr.y, pr.vx, pr.vy, pr.bouncesLeft)
            val motion = motionOf(active)
            // Passos fixos: o tempo que sobra do quadro fica para o próximo.
            projectileClock += dt
            while (projectileClock >= ProjectilePhysics.STEP) {
                if (phase != BattlePhase.FLY || projectile == null) break
                projectileClock -= ProjectilePhysics.STEP
                val contact = ProjectilePhysics.advance(state, wind, motion, solidCheck)
                pr.x = state.x
                pr.y = state.y
                pr.vx = state.vx
                pr.vy = state.vy
                pr.bouncesLeft = state.bouncesLeft
                if (contact == ProjectilePhysics.Contact.BOUNCED) {
                    // quique da Água
                    spawnImpactSparks(pr.x, pr.y, false, active.runtime.entry.combat.nature)
                    spawnDust(pr.x, pr.y, 6)
                }
                pr.trail.add(pr.x to pr.y)
                if (pr.trail.size > 30) pr.trail.removeAt(0)

                val struck = livingEnemies(active).firstOrNull { o -> isBodyHit(o, pr.x, pr.y) }
                when {
                    struck != null -> onProjectileImpact(
                        pr.x,
                        pr.y,
                        struck,
                        headshot = CombatRules.isHeadHit(
                            hitY = pr.y,
                            bodyTop = struck.y - struck.runtime.bodyHeight,
                            bodyHeight = struck.runtime.bodyHeight,
                        ),
                        flight = ProjectilePhysics.State(pr.x, pr.y, pr.vx, pr.vy),
                    )
                    contact == ProjectilePhysics.Contact.LANDED -> onProjectileImpact(pr.x, pr.y, null)
                    pr.x < -160f || pr.x > WORLD_W + 160f || pr.y > WORLD_H + 200f -> {
                        projectile = null
                        phase = BattlePhase.AFTER
                        afterTimer = 0.9f
                    }
                }
            }
            projectile?.let { spawnProjectileTrail(it, active.runtime.entry.combat.nature) }
        }

        if (dash != null) updateDash(dt)
        updateFireZones(dt)
        updateLava(dt)
        updateComboTap(dt)

        if ((phase == BattlePhase.AIM || phase == BattlePhase.AI) && active.hp <= 0f) {
            aim = null
            aiPlan = null
            phase = BattlePhase.AFTER
            afterTimer = 0.9f
        }

        if (phase == BattlePhase.AFTER) {
            afterTimer -= dt
            val settled = afterTimer <= 0f && dash == null && cutInPending == null &&
                fighters.all { f -> (f.hp <= 0f && isOffMap(f)) || (!f.air && (f.hp <= 0f || f.lockSec <= 0f)) }
            if (settled) {
                if (!isTeamAlive(0) || !isTeamAlive(1)) endMatch() else startTurn(false)
            }
        }

        // Visual FX updates
        val pIter = particles.iterator()
        while (pIter.hasNext()) {
            val p = pIter.next()
            p.curVy += p.g * dt
            p.x += p.vx * dt
            p.y += p.curVy * dt
            p.life -= dt
            if (p.kind == "ring" && p.growR > 0f) p.r += p.growR * dt
            if (p.life <= 0f) pIter.remove()
        }
        beams.removeAll { it.life -= dt; it.life <= 0f }
        dmgNumbers.removeAll { it.life -= dt; it.y -= 36f * dt; it.life <= 0f }
        callouts.removeAll { it.life -= dt; it.life <= 0f }
        effects.removeAll { nowMs - it.startMs >= it.durationMs + 40L }
        shake = max(0f, shake - dt * 1.3f)

        if (hitsTimer > 0f) {
            hitsTimer -= dt
            if (hitsTimer <= 0f) {
                hits = 0
                emitUi(true)
            }
        }
        if (comboBannerTimer > 0f) {
            comboBannerTimer -= dt
            if (comboBannerTimer <= 0f) {
                comboBanner = null
                emitUi(true)
            }
        }

        // Camera follow & clamp
        val minZ = max(viewWidthDp / WORLD_W, viewHeightDp / WORLD_H)
        var targetCamX = active.x
        var targetCamY = active.y - 95f
        val curProj = projectile
        val curDash = dash
        when {
            phase == BattlePhase.FLY && curProj != null -> {
                targetCamX = curProj.x
                targetCamY = curProj.y
            }
            curDash != null -> {
                val striker = fighters[curDash.attackerIdx]
                val tg = fighters[curDash.targetIdx]
                val from = if (abs(striker.x - tg.x) > 420f) tg else striker
                targetCamX = (from.x + tg.x) / 2f
                targetCamY = min(from.y, tg.y) - 85f
            }
            phase == BattlePhase.OVER && (winnerTeam == 0 || winnerTeam == 1) -> {
                val w = fighters[focus[winnerTeam!!]]
                targetCamX = w.x
                targetCamY = w.y - 85f
            }
        }

        // Animations with high jumps zoom out so the ninja never leaves the screen
        val jumper = fighters.firstOrNull { f ->
            f.hp > 0 && (getFighterAnim(f)?.anchor?.cameraHeadroomPx ?: 0f) > 0f
        }
        var skyTarget = 0f
        if (jumper != null) {
            val anchor = getFighterAnim(jumper)!!.anchor
            val headroom = (anchor.cameraHeadroomPx!! * jumper.runtime.charWorldScale) /
                max(0.05f, anchor.worldToPixelScale)
            val viewTop = jumper.y - headroom
            val viewBottom = jumper.y + 75f
            if (camZoomBeforeJump == null) camZoomBeforeJump = camZ
            val zoomBase = camZoomBeforeJump!!
            val fitZ = max(minZ, min(zoomBase, viewHeightDp / max(1f, viewBottom - viewTop)))
            camZ += (fitZ - camZ) * min(1f, dt * 7f)
            targetCamX = jumper.x
            targetCamY = viewBottom - viewHeightDp / 2f / fitZ
            skyTarget = max(0f, -(viewBottom - viewHeightDp / fitZ))
        } else if (camZoomBeforeJump != null) {
            val targetZ = camZoomBeforeJump!!
            camZ += (targetZ - camZ) * min(1f, dt * 4.5f)
            if (abs(targetZ - camZ) < 0.01f) {
                camZ = targetZ
                camZoomBeforeJump = null
            }
        }
        camSkyPx += (skyTarget - camSkyPx) * min(1f, dt * if (jumper != null) 9f else 4.5f)

        if (!camFree || phase == BattlePhase.FLY || curDash != null || jumper != null) {
            val lerpRate = min(1f, dt * if (phase == BattlePhase.FLY) 9f else 4.5f)
            camX += (targetCamX - camX) * lerpRate
            camY += (targetCamY - camY) * lerpRate
        }
        camZ = camZ.coerceIn(minZ, 2.6f)
        val halfW = viewWidthDp / 2f / camZ
        val halfH = viewHeightDp / 2f / camZ
        camX = camX.coerceIn(halfW, max(halfW, WORLD_W - halfW))
        camY = camY.coerceIn(halfH - camSkyPx, max(halfH - camSkyPx, WORLD_H - halfH))
    }

    private fun render(canvas: Canvas, cw: Int, ch: Int) {
        val cwF = cw.toFloat()
        val chF = ch.toFloat()

        // 1. Sky gradient
        paint.shader = LinearGradient(
            0f, 0f, 0f, chF,
            intArrayOf(Color.parseColor("#0B132B"), Color.parseColor("#1C2B54"), Color.parseColor("#314473")),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )
        paint.style = Paint.Style.FILL
        canvas.drawRect(0f, 0f, cwF, chF, paint)
        paint.shader = null

        // Stars
        for (s in stars) {
            paint.color = Color.argb((s.a * 255).roundToInt(), 226, 238, 255)
            canvas.drawCircle(s.x * cwF, s.y * chF, s.r * density, paint)
        }

        // Moon
        val moonX = cwF * 0.78f
        val moonY = chF * 0.19f
        paint.shader = RadialGradient(
            moonX, moonY, 130f * density,
            intArrayOf(Color.argb(71, 255, 248, 220), Color.argb(20, 180, 205, 255), Color.TRANSPARENT),
            floatArrayOf(0f, 0.4f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(moonX - 140f * density, moonY - 140f * density, moonX + 140f * density, moonY + 140f * density, paint)
        paint.shader = null
        paint.color = Color.parseColor("#FFF9E6")
        canvas.drawCircle(moonX, moonY, 22f * density, paint)

        // Distant mountains
        val paraX = (camX / WORLD_W - 0.5f) * 90f * density
        paint.color = Color.argb(140, 14, 22, 46)
        val mtnPath = Path().apply {
            moveTo(0f, chF)
            for (i in 0..10) {
                val mx = (i / 10f) * cwF
                val my = chF * 0.62f - sin(i * 1.15f + 0.6f) * 54f * density - cos(i * 2.1f) * 24f * density
                lineTo(mx - paraX * 0.4f, my)
            }
            lineTo(cwF, chF)
            close()
        }
        canvas.drawPath(mtnPath, paint)

        // 2. World transform
        val shk = shake * 28f * density
        val z = camZ * density
        canvas.save()
        canvas.translate(
            cwF / 2f - camX * z + (Random.nextFloat() - 0.5f) * shk,
            chF / 2f - camY * z + (Random.nextFloat() - 0.5f) * shk,
        )
        canvas.scale(z, z)

        // 3. Destructible terrain
        canvas.drawBitmap(terrainBitmap, 0f, 0f, null)

        val getFighterPos: (Int) -> Triple<Float, Float, Int>? = { idx ->
            fighters.getOrNull(idx)?.let { Triple(it.x, it.y, it.dir) }
        }

        // 4. Behind effects
        EffectRenderer.drawActiveEffectsLayer(canvas, effects, "behind", nowMs, getFighterPos)

        // 5. Fighters
        for (f in fighters) {
            if (f.hp <= 0f && isOffMap(f)) continue
            if (teamSize > 1 && f.hp > 0f) {
                paint.color = if (f.team == 0) Color.argb(87, 56, 189, 248) else Color.argb(87, 244, 63, 94)
                canvas.drawOval(f.x - 36f, f.y - 9f, f.x + 36f, f.y + 11f, paint)
            }
            paint.color = Color.argb(87, 0, 0, 0)
            canvas.drawOval(f.x - 28f, f.y - 6f, f.x + 28f, f.y + 8f, paint)

            if (f.team != activeTeam && f.hp > 0f && (phase == BattlePhase.AIM || phase == BattlePhase.AI)) {
                strokePaint.color = Color.argb(209, 255, 255, 255)
                strokePaint.strokeWidth = 2f
                canvas.drawOval(f.x - 34f, f.y - 8f, f.x + 34f, f.y + 10f, strokePaint)
            }

            val anim = getFighterAnim(f)
            if (anim != null) {
                val silColor = when {
                    f.silhouette -> Color.WHITE
                    f.hitFlash > 0f -> Color.argb(217, 255, 255, 255)
                    else -> null
                }
                SpriteAnimator.drawCompiledAnimationFrame(
                    canvas = canvas,
                    anim = anim,
                    elapsedMs = nowMs - f.animStartMs,
                    loop = f.animLoop,
                    worldX = f.x,
                    worldY = f.y + 1f,
                    dir = f.dir,
                    nativeFacing = f.runtime.facing,
                    charWorldScale = f.runtime.charWorldScale,
                    silhouetteColor = silColor,
                )
            }

            val look = statusLookOf(f)
            if (f.hp > 0f) {
                BattleFx.drawStatusOnBody(canvas, f.x, f.y, f.runtime.bodyHeight, f.runtime.bodyWidth, look, nowMs / 1000f)
            }

            if (teamSize > 1 && f.hp <= 0f) continue
            val barY = f.y - f.runtime.bodyHeight - 16f
            paint.color = Color.argb(199, 6, 10, 24)
            canvas.drawRect(f.x - 28f, barY, f.x + 28f, barY + 7f, paint)

            val hpRatio = (f.hp / max(1, f.maxHp)).coerceIn(0f, 1f)
            val teamCol = if (teamSize > 1 && f.team == 1) Color.parseColor("#FB7185") else Color.parseColor("#22C55E")
            paint.color = if (hpRatio > 0.35f) teamCol else Color.parseColor("#EF4444")
            canvas.drawRect(f.x - 26f, barY + 1.5f, f.x - 26f + 52f * hpRatio, barY + 5.5f, paint)

            if (f.index == turnIndex && phase != BattlePhase.OVER) {
                paint.color = Color.parseColor("#F59E0B")
                val tri = Path().apply {
                    moveTo(f.x - 6f, barY - 12f)
                    lineTo(f.x + 6f, barY - 12f)
                    lineTo(f.x, barY - 4f)
                    close()
                }
                canvas.drawPath(tri, paint)
            }

            if (teamSize > 1) {
                textPaint.typeface = sansTypeface
                textPaint.textSize = 11f
                textPaint.color = Color.parseColor(if (f.team == 0) "#BAE6FD" else "#FECDD3")
                canvas.drawText(f.runtime.entry.name.split(" ")[0], f.x, f.y + 20f, textPaint)
            }

            BattleFx.drawBadges(canvas, f.x, if (f.index == turnIndex) barY - 14f else barY - 3f, look, sansTypeface, nowMs / 1000f)
        }

        // 6. Front effects
        EffectRenderer.drawActiveEffectsLayer(canvas, effects, "front", nowMs, getFighterPos)

        // 6b. Lava do final da partida (na frente dos ninjas: quem está nela aparece afundado)
        drawLava(canvas, nowMs)

        // 6c. Toque no momento certo
        drawComboTap(canvas)

        // 7. Aiming trajectory preview
        val curAim = aim
        if (curAim != null && phase != BattlePhase.FLY) {
            val active = fighters[turnIndex]
            val origin = getLaunchOrigin(active)
            val previewMotion = motionOf(fighters[turnIndex])
            val preview = ProjectilePhysics.launch(origin.first, origin.second, curAim.angle, curAim.power, previewMotion)
            var previewLanded = false
            val natCol = CombatParser.NATURE_COLORS_INT[active.runtime.entry.combat.nature] ?: Color.parseColor("#F59E0B")

            strokePaint.color = natCol
            strokePaint.strokeWidth = 2f
            canvas.drawCircle(origin.first, origin.second, 7f, strokePaint)

            drawAimArc(canvas, origin.first, origin.second, curAim, natCol)

            for (i in 0 until 34) {
                if (previewLanded) break
                repeat(PREVIEW_STEPS_PER_DOT) {
                    if (!previewLanded &&
                        ProjectilePhysics.advance(preview, wind, previewMotion, solidCheck) == ProjectilePhysics.Contact.LANDED
                    ) previewLanded = true
                }
                val px = preview.x
                val py = preview.y
                val alpha = max(0.08f, 1f - i / 36f)
                paint.color = if (i % 3 == 0) natCol else Color.WHITE
                paint.alpha = (alpha * 255).roundToInt()
                canvas.drawCircle(px, py, max(1.8f, 4.2f - i * 0.08f), paint)
            }
            paint.alpha = 255
        }

        // 8. Projectile
        projectile?.let { pr ->
            BattleFx.drawProjectile(
                canvas,
                fighters[turnIndex].runtime.entry.combat.nature,
                pr.x, pr.y, pr.vx, pr.vy, pr.trail,
                nowMs / 1000f,
            )
        }

        // 9. Procedural particles & beams
        for (q in particles) {
            val a = min(1f, q.life * 2.4f)
            val alphaInt = (a * 255).roundToInt().coerceIn(0, 255)
            when (q.kind) {
                "ring" -> {
                    strokePaint.color = q.color
                    strokePaint.alpha = alphaInt
                    strokePaint.strokeWidth = q.lineW
                    canvas.drawCircle(q.x, q.y, q.r, strokePaint)
                }
                "spark" -> {
                    strokePaint.color = q.color
                    strokePaint.alpha = alphaInt
                    strokePaint.strokeWidth = q.r
                    strokePaint.strokeCap = Paint.Cap.ROUND
                    canvas.drawLine(q.x, q.y, q.x - q.vx * 0.035f, q.y - q.curVy * 0.035f, strokePaint)
                }
                else -> {
                    paint.color = q.color
                    paint.alpha = alphaInt
                    canvas.drawCircle(q.x, q.y, q.r, paint)
                }
            }
        }
        paint.alpha = 255
        strokePaint.alpha = 255

        for (b in beams) {
            canvas.save()
            canvas.translate(b.x, b.y)
            canvas.rotate((b.angle * 180.0 / PI).toFloat())
            paint.shader = LinearGradient(-160f, 0f, 160f, 0f, intArrayOf(Color.TRANSPARENT, b.color, Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
            paint.alpha = ((b.life / b.maxLife).coerceIn(0f, 1f) * 255).roundToInt()
            canvas.drawRect(-160f, -4f, 160f, 4f, paint)
            paint.shader = null
            paint.alpha = 255
            canvas.restore()
        }

        // 10. Damage numbers & callouts
        for (d in dmgNumbers) {
            val alphaInt = (min(1f, d.life * 2f) * 255).roundToInt().coerceIn(0, 255)
            val tf = Typeface.create(displayTypeface, Typeface.BOLD_ITALIC)
            val sz = if (d.big) 44f else 28f
            textStrokePaint.typeface = tf
            textStrokePaint.textSize = sz
            textStrokePaint.strokeWidth = 5f
            textStrokePaint.color = Color.parseColor("#3B1105")
            textStrokePaint.alpha = alphaInt
            canvas.drawText(d.value, d.x, d.y, textStrokePaint)

            textPaint.typeface = tf
            textPaint.textSize = sz
            textPaint.color = d.color
            textPaint.alpha = alphaInt
            canvas.drawText(d.value, d.x, d.y, textPaint)
        }

        for (c in callouts) {
            val alphaInt = (min(1f, c.life * 2f) * 255).roundToInt().coerceIn(0, 255)
            val tf = Typeface.create(displayTypeface, Typeface.BOLD)
            val floatY = c.y - (c.maxLife - c.life) * 24f
            textStrokePaint.typeface = tf
            textStrokePaint.textSize = 20f
            textStrokePaint.strokeWidth = 4f
            textStrokePaint.color = Color.argb(217, 10, 14, 30)
            textStrokePaint.alpha = alphaInt
            canvas.drawText(c.text, c.x, floatY, textStrokePaint)

            textPaint.typeface = tf
            textPaint.textSize = 20f
            textPaint.color = c.color
            textPaint.alpha = alphaInt
            canvas.drawText(c.text, c.x, floatY, textPaint)
        }
        textPaint.alpha = 255
        textStrokePaint.alpha = 255

        canvas.restore()
        EffectRenderer.drawScreenEffectsLayer(canvas, effects, nowMs, cw, ch)
        drawSlingGuide(canvas)
        drawOffscreenEnemyMarkers(canvas)
        drawSlingZoneHint(canvas)
    }

    /** Setas na borda da tela apontando para inimigos vivos fora do quadro durante a mira. */
    private fun drawOffscreenEnemyMarkers(canvas: Canvas) {
        if (phase != BattlePhase.AIM && phase != BattlePhase.AI) return
        val active = fighters.getOrNull(turnIndex) ?: return
        val margin = 18f
        val left = margin
        val right = viewWidthDp - margin
        val top = margin + AIM_TOP_HUD_DP
        val bottom = viewHeightDp - margin
        for (e in livingEnemies(active)) {
            val sx = viewWidthDp / 2f + (e.x - camX) * camZ
            val sy = viewHeightDp / 2f + (e.y - e.runtime.bodyHeight * 0.5f - camY) * camZ
            if (sx in left..right && sy in top..bottom) continue
            val mx = sx.coerceIn(left, right)
            val my = sy.coerceIn(top, bottom)
            val angle = atan2(sy - my, sx - mx).takeIf { hypot(sx - mx, sy - my) > 0.5f } ?: 0f
            val col = if (teamSize > 1 && e.team == 1) Color.parseColor("#FB7185") else Color.parseColor("#F59E0B")
            canvas.save()
            canvas.translate(mx * density, my * density)
            canvas.rotate((angle * 180.0 / PI).toFloat())
            val tip = 11f * density
            val back = 7f * density
            val tri = Path().apply {
                moveTo(tip, 0f)
                lineTo(-back, -back)
                lineTo(-back, back)
                close()
            }
            paint.color = Color.argb(200, 6, 10, 24)
            canvas.drawCircle(0f, 0f, 14f * density, paint)
            paint.color = col
            canvas.drawPath(tri, paint)
            canvas.restore()
            if (teamSize > 1) {
                textPaint.typeface = sansTypeface
                textPaint.textSize = 10f * density
                textPaint.color = Color.WHITE
                val labelY = if (my > viewHeightDp / 2f) my - 18f else my + 26f
                canvas.drawText(e.runtime.entry.name.split(" ")[0], mx * density, labelY * density, textPaint)
            }
        }
    }

    /** Lembrete discreto de onde puxar, já que o lado muda conforme a posição do alvo. */
    private fun drawSlingZoneHint(canvas: Canvas) {
        if (sling != null || !canAim()) return
        val onRight = slingZoneOnRight()
        val w = viewWidthDp * density
        val h = viewHeightDp * density
        val band = 26f * density
        val pulse = 0.55f + 0.45f * sin(nowMs / 420f)
        val edgeX = if (onRight) w else 0f
        val innerX = if (onRight) w - band else band
        paint.shader = LinearGradient(
            edgeX, 0f, innerX, 0f,
            Color.argb((70 * pulse).roundToInt(), 245, 158, 11), Color.TRANSPARENT,
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(min(edgeX, innerX), 0f, max(edgeX, innerX), h, paint)
        paint.shader = null
        textPaint.typeface = sansTypeface
        textPaint.textSize = 11f * density
        textPaint.color = Color.WHITE
        textPaint.alpha = (150 * pulse).roundToInt() + 60
        val labelX = if (onRight) w * 0.75f else w * 0.25f
        canvas.drawText(if (onRight) "PUXE AQUI ▸" else "◂ PUXE AQUI", labelX, h - 14f * density, textPaint)
        textPaint.alpha = 255
    }

    /** Arco em volta do ninja ativo: mostra ângulo (ponteiro) e força (preenchimento). */
    private fun drawAimArc(canvas: Canvas, x: Float, y: Float, current: AimState, color: Int) {
        val radius = 58f
        val degrees = (current.angle * 180.0 / PI).toFloat()
        val dirX = cos(current.angle)
        val dirY = sin(current.angle)

        // Trilho de 360° e trecho proporcional à força, centrado no ângulo de disparo
        strokePaint.color = Color.WHITE
        strokePaint.alpha = 55
        strokePaint.strokeWidth = 3f
        canvas.drawCircle(x, y, radius, strokePaint)
        val sweep = 12f + 96f * current.power
        strokePaint.color = color
        strokePaint.alpha = 255
        strokePaint.strokeWidth = 7f
        canvas.drawArc(x - radius, y - radius, x + radius, y + radius, degrees - sweep / 2f, sweep, false, strokePaint)
        strokePaint.strokeWidth = 3f
        canvas.drawLine(x + dirX * 14f, y + dirY * 14f, x + dirX * (radius + 12f), y + dirY * (radius + 12f), strokePaint)

        var elevation = (-degrees).roundToInt()
        if (elevation > 90) elevation = 180 - elevation
        if (elevation < -90) elevation = -180 - elevation
        textPaint.typeface = sansTypeface
        textPaint.textSize = 13f
        textPaint.color = Color.WHITE
        textPaint.alpha = 255
        canvas.drawText("${elevation}° · ${(current.power * 100f).roundToInt()}%", x, y + radius + 18f, textPaint)
    }

    /** Elástico desenhado sob o polegar, em coordenadas de tela. */
    private fun drawSlingGuide(canvas: Canvas) {
        val guide = sling ?: return
        val power = aim?.power ?: return
        val maxPull = SlingshotAim.maxPullDp(viewHeightDp)
        val ax = guide.anchorX * density
        val ay = guide.anchorY * density
        var dx = guide.x - guide.anchorX
        var dy = guide.y - guide.anchorY
        val length = hypot(dx, dy)
        if (length > maxPull) {
            dx *= maxPull / length
            dy *= maxPull / length
        }
        val kx = ax + dx * density
        val ky = ay + dy * density
        val ready = power > SlingshotAim.MIN_FIRE_POWER
        val accent = Color.parseColor(if (ready) "#F59E0B" else "#94A3B8")

        strokePaint.color = Color.WHITE
        strokePaint.alpha = 60
        strokePaint.strokeWidth = 1.5f * density
        canvas.drawCircle(ax, ay, maxPull * density, strokePaint)
        strokePaint.color = accent
        strokePaint.strokeWidth = 3f * density
        canvas.drawLine(ax, ay, kx, ky, strokePaint)
        canvas.drawCircle(ax, ay, 7f * density, strokePaint)
        paint.color = accent
        paint.alpha = 190
        canvas.drawCircle(kx, ky, 20f * density, paint)
        paint.alpha = 255

        textPaint.typeface = sansTypeface
        textPaint.textSize = 12f * density
        textPaint.color = Color.WHITE
        val label = if (ready) "${(power * 100f).roundToInt()}%" else "Solte para cancelar"
        // Acima do polegar, para o dedo não cobrir o número
        canvas.drawText(label, kx, ky - 34f * density, textPaint)
    }

    internal data class DebugEffectSnapshot(
        val id: Int,
        val spineAnimName: String?,
        val anchorMode: String,
        val fighterIndex: Int?,
        val worldX: Float,
        val worldY: Float,
        val startMs: Long,
        val durationMs: Long,
    )

    internal fun launchDirectStrikeForTest(
        attackerIdx: Int,
        targetIdx: Int,
        actionChoice: ActionChoice = ActionChoice.ATTACK,
    ) {
        val att = fighters[attackerIdx]
        val tg = fighters[targetIdx]
        turnIndex = attackerIdx
        activeTeam = att.team
        phase = BattlePhase.AFTER
        afterTimer = 1.3f
        val role = when (actionChoice) {
            ActionChoice.ULTIMATE -> AnimRoleKey.ULTIMATE
            ActionChoice.SKILL -> AnimRoleKey.SKILL
            ActionChoice.ATTACK -> AnimRoleKey.ATTACK
        }
        val spec = when (actionChoice) {
            ActionChoice.ULTIMATE -> att.runtime.entry.combat.ultimate
            ActionChoice.SKILL -> att.runtime.entry.combat.skill
            ActionChoice.ATTACK -> att.runtime.entry.combat.attack
        }
        if (actionChoice == ActionChoice.ULTIMATE) att.chakra = 100f
        if (actionChoice == ActionChoice.SKILL) att.chakra = max(att.chakra, spec.chakraCost.toFloat())
        val stopDist = computeStrikeStopDistance(att, role, spec.animSlug)
        val x1 = strikeStandX(tg.x, att.x, stopDist)
        dash = DashSequence(
            attackerIdx = attackerIdx,
            targetIdx = targetIdx,
            homes = mutableMapOf(attackerIdx to att.x),
            returns = mutableListOf(),
            actionChoice = actionChoice,
            phase = DashPhase.APPROACH,
            t = 0f,
            x0 = att.x,
            x1 = x1,
            dashDur = 0.1f,
            waitDur = 0f,
            strikeElapsed = 0f,
            strikeDur = 0.8f,
            xChaseStart = att.x,
            xChaseEnd = tg.x,
            lastCausedState = ChaseState.POPUP,
        )
    }

    internal fun stepSimulationForTest(dtSec: Float) {
        if (cutInPending != null) return
        nowMs += (dtSec * 1000f).roundToInt().toLong()
        lastNowMs = System.nanoTime() / 1_000_000L
        update(dtSec)
    }

    internal fun debugActiveEffects(): List<DebugEffectSnapshot> = effects.map {
        DebugEffectSnapshot(
            id = it.id,
            spineAnimName = it.spineAnimName ?: it.sheetAnim?.slug,
            anchorMode = it.anchorMode,
            fighterIndex = it.fighterIndex,
            worldX = it.worldX,
            worldY = it.worldY,
            startMs = it.startMs,
            durationMs = it.durationMs,
        )
    }

    internal fun debugRawActiveEffects(): List<ActiveEffectInstance> = effects.toList()
    internal fun debugNowMs(): Long = nowMs
    internal fun debugCutInState(): Triple<Boolean, Boolean, String?> {
        val p = cutInPending ?: return Triple(false, false, null)
        val refStr = when (val vr = p.videoRef) {
            is ResourceRef.BundledAsset -> vr.assetPath
            is ResourceRef.LocalFile -> vr.filePath
            is ResourceRef.RemoteUrl -> vr.url
            null -> null
        }
        return Triple(p.active, p.showVideo, refStr)
    }
    internal fun debugFighterAnimElapsedMs(idx: Int): Long = max(0L, nowMs - fighters[idx].animStartMs)
    internal fun debugFighterAnimSlug(idx: Int): String = fighters[idx].animSlug
    internal fun debugFighterStats(idx: Int): Pair<Float, Int> = fighters[idx].hp to fighters[idx].totalDamage
    internal fun debugStrikeStopDistance(idx: Int, role: AnimRoleKey, preferredSlug: String? = null): Float =
        computeStrikeStopDistance(fighters[idx], role, preferredSlug)

    internal fun debugBeamPositions(): List<Pair<Float, Float>> = beams.map { it.x to it.y }

    internal fun debugFighterPos(idx: Int): Triple<Float, Float, Boolean> {
        val f = fighters[idx]
        return Triple(f.x, f.y, f.air)
    }

    internal fun debugDashState(): Pair<String, Int> {
        val d = dash ?: return "NONE" to 0
        return d.phase.name to d.comboCount
    }

    internal fun debugChaserContext(): String {
        val d = dash
        val tg = d?.let { fighters[it.targetIdx] }
        val owner = fighters[turnIndex]
        val avail = d?.let { availableChasers(it).map { c -> "${c.fighter.index}:${c.chaser.slot}:${c.chaser.requiresStates}" } }
        return "turnIdx=$turnIndex team=${owner.team} tgHp=${tg?.hp}/${tg?.maxHp} tgPos=(${tg?.x},${tg?.y}) dmg=${owner.totalDamage} tgAir=${tg?.air} tgState=${tg?.chaseState} lastCaused=${d?.lastCausedState} avail=$avail"
    }

    internal fun debugLastTargetHitYCheck(): List<Triple<Float, Float, String>> = particles.map {
        Triple(it.x, it.y, it.kind)
    }

    /* ---------- Visual FX Helpers ---------- */

    private fun addHits(delta: Int) {
        hits += delta
        hitsKey++
        hitsTimer = 2.6f
    }

    private fun showComboBanner(state: ChaseState, skillName: String, comboCount: Int) {
        comboBannerKey++
        comboBanner = ComboBannerState(
            stateLabel = CombatParser.CHASE_BANNER_LABELS[state] ?: "COMBO",
            skillName = skillName,
            comboCount = comboCount,
            key = comboBannerKey,
        )
        comboBannerTimer = 2.6f
    }

    private fun pushCallout(text: String, x: Float, y: Float, color: Int) {
        callouts.add(FloatingCallout(text, x, y, 1.6f, 1.6f, color))
    }

    private fun spawnDust(x: Float, y: Float, count: Int) {
        for (i in 0 until count) {
            particles.add(
                SimpleParticle(
                    kind = "circle",
                    x = x + (Random.nextFloat() - 0.5f) * 32f,
                    y = y - 2f,
                    vx = (Random.nextFloat() - 0.5f) * 160f,
                    vy = -55f - Random.nextFloat() * 95f,
                    g = 300f,
                    life = 0.55f + Random.nextFloat() * 0.35f,
                    maxLife = 0.9f,
                    r = 2f + Random.nextFloat() * 3f,
                    color = Color.parseColor("#9A7B55"),
                )
            )
        }
    }

    private fun spawnMuzzleBurst(x: Float, y: Float, angle: Float, nature: NatureKey) {
        val col = CombatParser.NATURE_COLORS_INT[nature] ?: Color.parseColor("#F59E0B")
        particles.add(SimpleParticle("ring", x, y, 0f, 0f, 0f, 0.25f, 0.25f, 4f, 95f, 3f, col))
        for (i in 0 until 10) {
            val a = angle + (Random.nextFloat() - 0.5f) * 1.1f
            val spd = 120f + Random.nextFloat() * 210f
            particles.add(
                SimpleParticle(
                    kind = "spark",
                    x = x,
                    y = y,
                    vx = cos(a) * spd,
                    vy = sin(a) * spd,
                    g = 0f,
                    life = 0.24f,
                    maxLife = 0.24f,
                    r = 2f,
                    color = if (i % 2 == 0) Color.WHITE else col,
                )
            )
        }
    }

    private fun spawnProjectileTrail(pr: Projectile, nature: NatureKey) {
        fun rnd(span: Float) = (Random.nextFloat() - 0.5f) * span
        when (nature) {
            NatureKey.THUNDER -> if (Random.nextFloat() < 0.7f) {
                val a = Random.nextFloat() * (PI * 2.0).toFloat()
                val sp = 180f + Random.nextFloat() * 260f
                particles.add(SimpleParticle("spark", pr.x, pr.y, cos(a) * sp, sin(a) * sp, 0f, 0.12f, 0.12f, 1.6f,
                    color = if (Random.nextFloat() < 0.5f) Color.WHITE else Color.parseColor("#67E8F9")))
            }
            NatureKey.FIRE -> repeat(2) {
                // brasas subindo
                val hot = Random.nextFloat()
                particles.add(SimpleParticle("circle", pr.x + rnd(10f), pr.y + rnd(10f),
                    -pr.vx * 0.1f + rnd(40f), -pr.vy * 0.1f - 40f, -160f, 0.45f, 0.45f, 1.6f + hot * 2.6f,
                    color = Color.parseColor(if (hot < 0.33f) "#FDE047" else if (hot < 0.66f) "#F97316" else "#DC2626")))
            }
            NatureKey.WATER -> if (Random.nextFloat() < 0.8f) {
                // gotas caindo
                particles.add(SimpleParticle("circle", pr.x + rnd(12f), pr.y + rnd(12f),
                    -pr.vx * 0.08f + rnd(50f), rnd(30f), 520f, 0.5f, 0.5f, 1.8f + Random.nextFloat() * 1.8f,
                    color = Color.parseColor(if (Random.nextFloat() < 0.4f) "#E0F2FE" else "#38BDF8")))
            }
            NatureKey.WIND -> if (Random.nextFloat() < 0.6f) {
                // riscos de vento
                particles.add(SimpleParticle("spark", pr.x + rnd(26f), pr.y + rnd(26f),
                    -pr.vx * 0.9f, -pr.vy * 0.9f, 0f, 0.22f, 0.22f, 1.4f,
                    color = Color.parseColor(if (Random.nextFloat() < 0.5f) "#FFFFFF" else "#BEF264")))
            }
            NatureKey.EARTH -> if (Random.nextFloat() < 0.5f) {
                // cascalho caindo
                particles.add(SimpleParticle("circle", pr.x + rnd(10f), pr.y + rnd(10f),
                    -pr.vx * 0.05f + rnd(40f), -30f, 700f, 0.6f, 0.6f, 1.6f + Random.nextFloat() * 2f,
                    color = Color.parseColor(if (Random.nextFloat() < 0.5f) "#78716C" else "#92400E")))
            }
        }
    }

    private fun spawnTerrainBurst(x: Float, y: Float, hit: Boolean, nature: NatureKey) {
        val col = CombatParser.NATURE_COLORS_INT[nature] ?: Color.parseColor("#F59E0B")
        val r = if (hit) 76f else 36f
        particles.add(SimpleParticle("ring", x, y, 0f, 0f, 0f, 0.35f, 0.35f, 6f, r * 4.5f, if (hit) 5f else 3f, col))
        val count = if (hit) 34 else 16
        for (i in 0 until count) {
            val a = Random.nextFloat() * (PI * 2.0).toFloat()
            val s = 80f + Random.nextFloat() * (if (hit) 380f else 200f)
            particles.add(
                SimpleParticle(
                    kind = if (i % 2 == 0) "spark" else "circle",
                    x = x,
                    y = y,
                    vx = cos(a) * s,
                    vy = sin(a) * s - 60f,
                    g = 320f,
                    life = 0.45f + Random.nextFloat() * 0.4f,
                    maxLife = 0.85f,
                    r = 2f + Random.nextFloat() * 2.5f,
                    color = if (i % 3 == 0) Color.WHITE else col,
                )
            )
        }
        spawnDust(x, y, if (hit) 18 else 9)
    }

    private fun spawnImpactSparks(x: Float, y: Float, big: Boolean, nature: NatureKey) {
        val col = CombatParser.NATURE_COLORS_INT[nature] ?: Color.parseColor("#F59E0B")
        particles.add(SimpleParticle("circle", x, y, 0f, 0f, 0f, 0.14f, 0.14f, if (big) 44f else 24f, color = Color.WHITE))
        val count = if (big) 22 else 12
        for (i in 0 until count) {
            val a = Random.nextFloat() * (PI * 2.0).toFloat()
            val s = 200f + Random.nextFloat() * (if (big) 500f else 280f)
            particles.add(
                SimpleParticle(
                    kind = "spark",
                    x = x,
                    y = y,
                    vx = cos(a) * s,
                    vy = sin(a) * s,
                    g = 0f,
                    life = 0.28f + Random.nextFloat() * 0.18f,
                    maxLife = 0.46f,
                    r = 2f + Random.nextFloat() * 2f,
                    color = if (i % 2 == 0) col else Color.parseColor("#FBBF24"),
                )
            )
        }
    }

    private fun spawnBeams(x: Float, y: Float, dir: Int) {
        for (offset in listOf(-0.55f, 0.55f)) {
            beams.add(SlashBeam(x, y, offset + if (dir > 0) 0f else PI.toFloat(), 0.35f, 0.35f, Color.WHITE))
        }
    }

    /* ---------- Snapshot Emission ---------- */

    private fun toFighterHud(f: FighterEntity): FighterHudState {
        val e = f.runtime.entry
        return FighterHudState(
            index = f.index,
            team = f.team,
            id = e.id,
            name = e.name,
            faceRef = e.previewFaceRef,
            artRef = e.previewArtRef,
            icoRef = e.previewIcoRef,
            skillIcoRef = e.skillIconRefs[SkillIconResolver.SKILL],
            nature = e.combat.nature,
            natureLabel = e.combat.natureLabel,
            roleLabel = e.combat.roleLabel,
            hp = ceil(f.hp.toDouble()).toInt(),
            maxHp = f.maxHp,
            chakra = floor(f.chakra.toDouble()).toInt(),
            armedAction = f.armedAction,
            totalDamage = f.totalDamage,
            biggestHit = f.biggestHit,
            statuses = StatusSnapshot(
                f.burn, f.poison, f.paralysis, f.seal, f.slow, f.shield, f.suppress,
                techniquesBlocked = techniquesBlocked(f),
            ),
            combat = e.combat,
        )
    }

    private fun previewTurnQueue(length: Int): List<Int> {
        val queue = mutableListOf(turnIndex)
        val cursor = intArrayOf(turnCursor[0], turnCursor[1])
        var team = activeTeam
        while (queue.size < length) {
            team = if (team == 0) 1 else 0
            val members = teamMembers(team)
            var next = members[0]
            for (step in 1..members.size) {
                val slot = (cursor[team] + step) % members.size
                if (members[slot].hp > 0f) {
                    cursor[team] = slot
                    next = members[slot]
                    break
                }
            }
            queue.add(next.index)
        }
        return queue
    }

    fun emitUi(force: Boolean) {
        if (!force && nowMs - lastUiEmitMs < 90L) return
        lastUiEmitMs = nowMs
        val active = fighters[turnIndex]
        val moveCap = moveCapOf(active)
        onUiUpdate(
            BattleUiSnapshot(
                turnIndex = turnIndex,
                activeTeam = activeTeam,
                teamSize = teamSize,
                focus = focus[0] to focus[1],
                turnQueue = previewTurnQueue(3),
                phase = phase,
                round = round,
                maxRounds = getMaxRounds(),
                timerSec = max(0, ceil(timerSec.toDouble()).toInt()),
                windStrength = wind.strength,
                windAngleDeg = wind.angleDeg,
                hits = hits,
                hitsKey = hitsKey,
                hitsVisible = hitsTimer > 0f && hits > 0,
                comboBanner = comboBanner,
                cutIn = cutInPending?.let {
                    CutInState(
                        active = it.active,
                        showVideo = it.showVideo,
                        videoRef = it.videoRef,
                        icoRef = it.icoRef,
                        skillName = it.skillName,
                        ninjaName = it.ninjaName,
                    )
                },
                fighters = fighters.map(::toFighterHud),
                winnerTeam = winnerTeam,
                moveRemainingRatio = max(0f, 1f - active.moveUsed / max(1f, moveCap)),
                slingZoneOnRight = slingZoneOnRight(),
                comboTapOpen = comboTap?.let { !it.resolved } == true,
            )
        )
    }
}
