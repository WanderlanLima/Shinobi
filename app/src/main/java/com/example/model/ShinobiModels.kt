package com.example.model

import android.graphics.Bitmap

enum class ChaseState {
    POPUP,
    LAUNCHER,
    FALL,
    BACK,
}

enum class NatureKey {
    WIND,
    THUNDER,
    WATER,
    FIRE,
    EARTH,
}

enum class AnimRoleKey {
    IDLE,
    MOVE,
    JUMP,
    FALL,
    ATTACK,
    SKILL,
    ULTIMATE,
    CHASE,
    HURT,
    FLY,
    DIE,
    WIN,
}

enum class StatusEffectKind {
    BURN,
    PARALYSIS,
    POISON,
    SEAL,
    SLOW,
    HEAL,
    SHIELD,
    /** Recebe mais dano (etapa 6). */
    SUPPRESS,
}

data class StatusEffectSpec(
    val kind: StatusEffectKind,
    val label: String,
    val turns: Int,
    val chance: Float,
    val potency: Int,
)

data class AnchorMetrics(
    val anchorX: Float,
    val anchorY: Float,
    val anchorYBottom: Float = 1f - anchorY,
    val pivotPxX: Float,
    val pivotPxY: Float,
    val worldToPixelScale: Float = 1f,
    val computedFromOpaque: Boolean = false,
    val cameraHeadroomPx: Float? = null,
)

data class AnimationHitEvent(
    val timeMs: Int,
    val spineId: String,
    val effectAnim: String,
    val layer: String = "front",
)

data class AnimationParticleEvent(
    val timeMs: Int,
    val spineId: String,
    val effectAnim: String,
    val layer: String = "front",
    val anchorMode: String = "attacker",
)

data class AnimationSoundEvent(
    val timeMs: Int,
    val soundName: String,
)

data class AnimationVideoEvent(
    val timeMs: Int,
    val key: String,
)

data class AnimationEventsTimelineMs(
    val hits: List<AnimationHitEvent> = emptyList(),
    val particles: List<AnimationParticleEvent> = emptyList(),
    val sounds: List<AnimationSoundEvent> = emptyList(),
    val videos: List<AnimationVideoEvent> = emptyList(),
)

data class FrameEmitterPoint(
    val frame: Int,
    val timeMs: Int,
    val x: Float,
    val y: Float,
    val bone: String? = null,
    val source: String? = null,
)

data class IntRectData(
    val x: Int,
    val y: Int,
    val w: Int,
    val h: Int,
)

data class IntSizeData(
    val w: Int,
    val h: Int,
)

data class SpriteFrameRect(
    val filename: String,
    val pageIndex: Int,
    val x: Int,
    val y: Int,
    val w: Int,
    val h: Int,
    val rotated: Boolean,
    val trimmed: Boolean,
    val spriteSourceSize: IntRectData,
    val sourceSize: IntSizeData,
    val pivotX: Float? = null,
    val pivotY: Float? = null,
    val durationMs: Int,
)

data class LoadedBitmapPage(
    val bitmap: Bitmap,
    val naturalWidth: Int,
    val naturalHeight: Int,
) {
    val sampleScaleX: Float
        get() = if (naturalWidth > 0) bitmap.width.toFloat() / naturalWidth.toFloat() else 1f
}

data class CompiledAnimation(
    val slug: String,
    val originalName: String,
    val fps: Int,
    val frameCount: Int,
    val durationMs: Int,
    val impactMs: List<Int>? = null,
    val cellWidth: Int,
    val cellHeight: Int,
    val sheetWidth: Int? = null,
    var anchor: AnchorMetrics,
    val hasExplicitAnchor: Boolean,
    val frames: List<SpriteFrameRect>,
    val pageFiles: List<String>,
    val eventsMs: AnimationEventsTimelineMs,
    val emitterPoints: List<FrameEmitterPoint>,
    var pages: List<LoadedBitmapPage> = emptyList(),
    val legacyCols: Int? = null,
)

data class GameCharacterManifestAnim(
    val slug: String,
    val originalName: String,
    val role: String,
    val fps: Int,
    val frameCount: Int,
    val durationMs: Int,
    val cellWidth: Int,
    val cellHeight: Int,
    val multiatlas: Boolean,
    val jsonFile: String,
    val imageFiles: List<String>,
)

data class GameCharacterRoles(
    val idle: String? = null,
    val move: String? = null,
    val jump: String? = null,
    val fall: String? = null,
    val attack: String? = null,
    val skills: List<String> = emptyList(),
    val ultimate: String? = null,
    val chase: String? = null,
    val hurt: String? = null,
    val fly: String? = null,
    val die: String? = null,
    val win: String? = null,
)

data class GameCharacterEffectDef(
    val spineId: String,
    val originalSpineId: String? = null,
    val animSlug: String,
    val originalAnim: String? = null,
    val jsonFile: String,
    val imageFiles: List<String>,
)

data class GameCharacterLegacySpineDef(
    val spineId: String,
    val jsonFile: String,
    val atlasFile: String,
    val imageFiles: List<String>,
)

data class GameCharacterAudioDef(
    val name: String,
    val originalName: String? = null,
    val file: String,
)

data class GameCharacterVideoDef(
    val name: String,
    val originalName: String? = null,
    val file: String,
)

data class GameCharacterManifest(
    val schemaVersion: String,
    val id: String,
    val name: String,
    val width: Int,
    val height: Int,
    val fps: Int,
    val facing: String,
    val referenceHeightPx: Float? = null,
    val roles: GameCharacterRoles,
    val animations: List<GameCharacterManifestAnim>,
    val effects: List<GameCharacterEffectDef>,
    val legacySpineEffects: List<GameCharacterLegacySpineDef>,
    val audio: List<GameCharacterAudioDef>,
    val videos: List<GameCharacterVideoDef>,
    val files: List<String>,
)

data class RawSkillEntry(
    val id: String? = null,
    val slotLabel: String? = null,
    val name: String,
    val animKey: String? = null,
    val descPlain: String? = null,
    val descShort: String? = null,
    val causesChaseStates: List<String> = emptyList(),
    val chaseTriggers: List<String> = emptyList(),
    val appliedEffects: List<String> = emptyList(),
    val iconFile: String? = null,
)

data class RawChaseComboLink(
    val slot: String? = null,
    val skillId: String? = null,
    val skillName: String,
    val requiresStates: List<String> = emptyList(),
    val causesStates: List<String> = emptyList(),
    val appliedEffects: List<String> = emptyList(),
)

data class RawBaseStats(
    val hp: Double? = null,
    val attack: Double? = null,
    val defense: Double? = null,
    val crit: Double? = null,
)

data class RawCombatJson(
    val characterId: String? = null,
    val displayName: String? = null,
    val combatRole: String? = null,
    val combatRoleLabel: String? = null,
    val nature: String? = null,
    val natureLabel: String? = null,
    val baseStats: RawBaseStats? = null,
    val initiators: List<RawChaseComboLink> = emptyList(),
    val chasers: List<RawChaseComboLink> = emptyList(),
    val skills: Map<String, RawSkillEntry> = emptyMap(),
    val passives: List<RawSkillEntry> = emptyList(),
)

data class ChaseSkillSpec(
    val slot: String,
    val name: String,
    val requiresStates: List<ChaseState>,
    val causesState: ChaseState,
    val statusEffects: List<StatusEffectSpec>,
    val animSlug: String? = null,
    val iconFile: String? = null,
)

data class ActionSkillSpec(
    val slot: ActionChoice,
    val name: String,
    val slotLabel: String,
    val description: String,
    val causesState: ChaseState,
    val statusEffects: List<StatusEffectSpec>,
    val damageMultiplier: Float,
    val chakraCost: Int,
    val animSlug: String? = null,
    val iconFile: String? = null,
    /** Formato do tiro (da tabela de equilíbrio). */
    val shape: com.example.engine.rules.ShotShape = com.example.engine.rules.ShotShape.SINGLE,
)

data class SkillDisplayItem(
    val slotLabel: String,
    val name: String,
    val desc: String? = null,
    val iconFile: String? = null,
)

data class ChaseDisplayItem(
    val name: String,
    val requiresLabels: List<String>,
    val causesLabel: String,
    val effects: List<String>,
)

data class DynamicCombatKit(
    val nature: NatureKey,
    val natureLabel: String,
    val role: String,
    val roleLabel: String,
    val displayHp: Int,
    val displayAtk: Int,
    val displayDef: Int,
    val maxHp: Int,
    val baseDmg: Int,
    val critChance: Float,
    val attack: ActionSkillSpec,
    val skill: ActionSkillSpec,
    val ultimate: ActionSkillSpec,
    val chasers: List<ChaseSkillSpec>,
    val skillDisplayList: List<SkillDisplayItem>,
    val chaseDisplayList: List<ChaseDisplayItem>,
    val hasDistinctSkill: Boolean,
    val passiveDisplayList: List<SkillDisplayItem> = emptyList(),
    /** Passiva do jogo (da tabela de equilíbrio). */
    val passive: com.example.engine.rules.PassiveKey? = null,
)

enum class NinjaSourceType {
    BUILTIN,
    REPO,
    IMPORTED_PHASER,
    IMPORTED_LEGACY,
}

sealed interface ResourceRef {
    data class BundledAsset(val assetPath: String) : ResourceRef
    data class LocalFile(val filePath: String) : ResourceRef
    data class RemoteUrl(val url: String) : ResourceRef
}

data class IdlePreviewMeta(
    val fw: Int,
    val fh: Int,
    val n: Int,
    val cols: Int,
    val fps: Int,
    val durationMs: Int,
    val sheetWidth: Int? = null,
    val frames: List<SpriteFrameRect> = emptyList(),
)

data class NinjaRosterEntry(
    val id: String,
    val name: String,
    val source: NinjaSourceType,
    val facing: String, // "right" | "left"
    val combat: DynamicCombatKit,
    val roles: GameCharacterRoles,
    val previewFaceRef: ResourceRef? = null,
    val previewArtRef: ResourceRef? = null,
    val previewIcoRef: ResourceRef? = null,
    /** Ícone de cada técnica, pelas chaves de SkillIconResolver. */
    val skillIconRefs: Map<String, ResourceRef> = emptyMap(),
    val previewIdleSheetRef: ResourceRef? = null,
    val previewIdleMeta: IdlePreviewMeta? = null,
    val basePathOrUrl: String? = null,
    val manifestRef: ResourceRef? = null,
    val builtinBundleRef: ResourceRef? = null,
    val isRemoteRepo: Boolean = false,
    val localStorageDir: String? = null,
    val warnings: List<String> = emptyList(),
    val importedAt: Long? = null,
    val formatLabel: String? = null,
)

data class SpineBoneDef(
    val name: String,
    val parent: String? = null,
    val x: Float = 0f,
    val y: Float = 0f,
    val rotation: Float = 0f,
    val scaleX: Float = 1f,
    val scaleY: Float = 1f,
    val shearX: Float = 0f,
    val shearY: Float = 0f,
)

data class SpineSlotDef(
    val name: String,
    val bone: String,
    val attachment: String? = null,
    val color: String? = null,
    val blend: String? = null,
)

data class SpineRegionDef(
    val p: Int,
    val x: Int,
    val y: Int,
    val w: Int,
    val h: Int,
    val ow: Int,
    val oh: Int,
    val ox: Int,
    val oy: Int,
    val rotate: Boolean = false,
)

data class SpineAttachmentDef(
    val path: String? = null,
    val name: String? = null,
    val x: Float = 0f,
    val y: Float = 0f,
    val rotation: Float = 0f,
    val scaleX: Float = 1f,
    val scaleY: Float = 1f,
    val width: Float? = null,
    val height: Float? = null,
    val color: String? = null,
)

data class SpineKeyframe(
    val time: Float = 0f,
    val curveType: String? = null, // null=linear, "stepped", "bezier"
    val c1: Float = 0f,
    val c2: Float = 0f,
    val c3: Float = 1f,
    val c4: Float = 1f,
    val x: Float? = null,
    val y: Float? = null,
    val angle: Float? = null,
    val name: String? = null,
    val rgba: FloatArray? = null,
)

data class SpineBoneTimeline(
    val translate: List<SpineKeyframe> = emptyList(),
    val rotate: List<SpineKeyframe> = emptyList(),
    val scale: List<SpineKeyframe> = emptyList(),
    val shear: List<SpineKeyframe> = emptyList(),
)

data class SpineSlotTimeline(
    val attachment: List<SpineKeyframe> = emptyList(),
    val color: List<SpineKeyframe> = emptyList(),
    val twoColorLight: List<SpineKeyframe> = emptyList(),
)

data class SpineAnimationDef(
    val bones: Map<String, SpineBoneTimeline> = emptyMap(),
    val slots: Map<String, SpineSlotTimeline> = emptyMap(),
)

data class LegacySpineData(
    val bones: List<SpineBoneDef>,
    val bi: Map<String, Int>,
    val slots: List<SpineSlotDef>,
    val sk: Map<String, Map<String, SpineAttachmentDef>>,
    val rg: Map<String, SpineRegionDef>,
    val anims: Map<String, SpineAnimationDef>,
    val dur: Map<String, Float>,
    val pageFiles: List<String>,
    var pages: List<LoadedBitmapPage> = emptyList(),
    val skeletonX: Float = 0f,
    val skeletonWidth: Float = 0f,
)

class LoadedNinjaRuntime(
    val entry: NinjaRosterEntry,
    val facing: String,
    val roles: GameCharacterRoles,
    val animations: Map<String, CompiledAnimation>,
    val effects: Map<String, CompiledAnimation>,
    val legacySpineEffects: Map<String, LegacySpineData>,
    val soundIds: Map<String, Int>,
    val videoRefs: Map<String, ResourceRef>,
    val actionEvents: Map<AnimRoleKey, AnimationEventsTimelineMs> = emptyMap(),
    val charWorldScale: Float,
    val bodyHeight: Float,
    val bodyWidth: Float,
    private val onDispose: () -> Unit,
) {
    fun dispose() = onDispose()

    /**
     * O mesmo ninja carregado, com outro [NinjaRosterEntry] (ex.: a tabela de equilíbrio mudou
     * a vida ou os efeitos). As imagens e os sons são os mesmos: não recarrega nada.
     */
    fun withEntry(newEntry: NinjaRosterEntry) = LoadedNinjaRuntime(
        entry = newEntry,
        facing = facing,
        roles = roles,
        animations = animations,
        effects = effects,
        legacySpineEffects = legacySpineEffects,
        soundIds = soundIds,
        videoRefs = videoRefs,
        actionEvents = actionEvents,
        charWorldScale = charWorldScale,
        bodyHeight = bodyHeight,
        bodyWidth = bodyWidth,
        onDispose = onDispose,
    )

    /** Memória das imagens deste ninja (para o limite dos ninjas guardados entre partidas). */
    val memoryBytes: Long by lazy {
        val seen = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<android.graphics.Bitmap, Boolean>())
        animations.values.forEach { a -> a.pages.forEach { seen.add(it.bitmap) } }
        effects.values.forEach { a -> a.pages.forEach { seen.add(it.bitmap) } }
        legacySpineEffects.values.forEach { a -> a.pages.forEach { seen.add(it.bitmap) } }
        seen.sumOf { if (it.isRecycled) 0L else it.allocationByteCount.toLong() }
    }
}

/**
 * Nível do computador (etapa 7).
 * - Fácil: não leva o vento em conta, erra bastante e usa pouco as técnicas.
 * - Médio: o comportamento de antes.
 * - Difícil: lê o vento, quase não erra, mira na parte de cima do corpo (crítico) e escolhe
 *   alvos que deixam o tiro que atravessa ou de área pegar mais inimigos.
 */
enum class AiDifficulty(
    val label: String,
    val aimJitter: Float,
    val solverTries: Int,
    val readsWind: Boolean,
    val aimsHead: Boolean,
    val skillChance: Float,
    val usesShapes: Boolean,
) {
    EASY("Fácil", 0.22f, 60, false, false, 0.25f, false),
    NORMAL("Médio", 0.09f, 130, true, false, 0.45f, false),
    HARD("Difícil", 0.035f, 240, true, true, 0.7f, true),
}

enum class GameMode {
    IA,
    LOCAL,
}

enum class TeamSize(val count: Int) {
    SOLO(1),
    SQUAD(3),
}

enum class GameScreen {
    MENU,
    SELECT,
    BATTLE,
}

enum class ActionChoice {
    ATTACK,
    SKILL,
    ULTIMATE,
}

data class StatusSnapshot(
    val burn: Int = 0,
    val poison: Int = 0,
    val paralysis: Int = 0,
    val seal: Int = 0,
    val slow: Int = 0,
    val shield: Int = 0,
    val suppress: Int = 0,
    /** Não pode usar habilidade nem Ôgi neste turno (selado ou paralisado). */
    val techniquesBlocked: Boolean = false,
)

data class FighterHudState(
    val index: Int,
    val team: Int,
    val id: String,
    val name: String,
    val faceRef: ResourceRef? = null,
    val artRef: ResourceRef? = null,
    val icoRef: ResourceRef? = null,
    val skillIcoRef: ResourceRef? = null,
    val nature: NatureKey,
    val natureLabel: String,
    val roleLabel: String,
    val hp: Int,
    val maxHp: Int,
    val chakra: Int,
    val armedAction: ActionChoice,
    val totalDamage: Int,
    val biggestHit: Int,
    val statuses: StatusSnapshot,
    val combat: DynamicCombatKit,
)

data class ComboBannerState(
    val stateLabel: String,
    val skillName: String,
    val comboCount: Int,
    val key: Int,
)

data class CutInState(
    val active: Boolean,
    val showVideo: Boolean,
    val videoRef: ResourceRef? = null,
    val icoRef: ResourceRef? = null,
    val skillName: String,
    val ninjaName: String,
)

enum class BattlePhase {
    AIM,
    AI,
    FLY,
    AFTER,
    OVER,
}

data class BattleUiSnapshot(
    val turnIndex: Int,
    val activeTeam: Int,
    val teamSize: Int,
    val focus: Pair<Int, Int>,
    val turnQueue: List<Int>,
    val phase: BattlePhase,
    val round: Int,
    val maxRounds: Int,
    val timerSec: Int,
    val windStrength: Float,
    /** 0° direita, 90° baixo, 180° esquerda, 270° cima. */
    val windAngleDeg: Int,
    val hits: Int,
    val hitsKey: Int,
    val hitsVisible: Boolean,
    val comboBanner: ComboBannerState?,
    val cutIn: CutInState?,
    val fighters: List<FighterHudState>,
    val winnerTeam: Int?, // -1 draw, 0 or 1 winner
    val moveRemainingRatio: Float,
    /** Zona do estilingue na metade direita da tela (alvo à esquerda do atirador). */
    val slingZoneOnRight: Boolean = false,
    /** Toque no momento certo aberto: a tela inteira aceita o toque. */
    val comboTapOpen: Boolean = false,
)

data class ImportReportItem(
    val id: String,
    val name: String,
    val format: String,
    val animCount: Int,
    val effectCount: Int,
    val audioCount: Int,
    val videoCount: Int,
    val warnings: List<String>,
    val ok: Boolean,
    val error: String? = null,
)
