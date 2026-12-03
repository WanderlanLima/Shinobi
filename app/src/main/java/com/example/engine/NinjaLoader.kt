package com.example.engine

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.example.importer.NinjaStorage
import com.example.importer.StoredImportedNinjaRecord
import com.example.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

class NinjaLoader(
    private val context: Context,
    private val storage: NinjaStorage,
    private val audioEngine: ShinobiAudioEngine,
) {
    companion object {
        const val TARGET_BATTLE_BODY_H = 82f

        /** Poses de referência para conferir a escala das animações (ver ScaleCalibrator). */
        private val CONSENSUS_REFERENCE_SLUGS = listOf("run", "charge", "cast", "hurt1")

        /** Limite de segurança: texturas até este tamanho cabem na GPU dos aparelhos atuais. */
        const val MAX_SHEET_DIM = 4096
        const val LOW_MEMORY_SHEET_DIM = 2048
        /** O Canvas do Android recusa desenhar bitmaps perto de 100 MB. */
        private const val MAX_BITMAP_BYTES = 90L * 1024 * 1024
        /** Redução usada só para descobrir se uma textura de efeito tem alfa pré-multiplicado. */
        private const val EFFECT_PROBE_SAMPLE = 4
        private const val FULL_QUALITY_MIN_RAM = 3_500_000_000L
        /**
         * Pixels por animação remontada de frames/ (gravada com até 12 MP na importação). A
         * perseguição fica na resolução nativa; as demais, 8 MP (32 MB); 3 MP com pouca memória.
         */
        private const val REBUILT_CHASE_PIXEL_BUDGET = 14L * 1024 * 1024
        private const val REBUILT_PIXEL_BUDGET = 8L * 1024 * 1024
        private const val REBUILT_PIXEL_BUDGET_LOW_MEMORY = 3L * 1024 * 1024
    }

    /** Resolução dos spritesheets: inteira, exceto em aparelhos com pouca memória. */
    private val sheetMaxDim: Int by lazy {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return@lazy MAX_SHEET_DIM
        val info = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        if (am.isLowRamDevice || info.totalMem in 1 until FULL_QUALITY_MIN_RAM) {
            LOW_MEMORY_SHEET_DIM
        } else {
            MAX_SHEET_DIM
        }
    }

    /**
     * Decodificações de imagem ao mesmo tempo, somando todos os ninjas que carregam juntos.
     * Usa os núcleos do aparelho sem passar de 4, para não estourar a memória no pico.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val decodeDispatcher = Dispatchers.IO.limitedParallelism(
        (Runtime.getRuntime().availableProcessors() - 1).coerceIn(2, 4)
    )

    /** O que fazer com cada pasta de animação do pacote (ver loadImportedLegacyRuntime). */
    private sealed class LegacyAnimPlan(val folder: File, val key: String) {
        class Texture(folder: File, val json: JSONObject, val pageNames: List<String>, val rebuilt: Boolean, key: String) :
            LegacyAnimPlan(folder, key)
        class Sheet(folder: File, val sheetFile: File, val jsonFile: File?, val jsonText: String?, key: String) :
            LegacyAnimPlan(folder, key)
    }

    private sealed class LegacyDecoded {
        class Pages(val pages: List<LoadedBitmapPage>) : LegacyDecoded()
        class Repacked(val anim: CompiledAnimation) : LegacyDecoded()
    }

    private class ParticleFolderResult(
        val spineId: String,
        val sheets: List<Pair<String, CompiledAnimation>>,
        val spine: LegacySpineData?,
        val bitmaps: List<Bitmap>,
    )

    /**
     * Identidade barata de um arquivo de imagem: tamanho + CRC do começo e do fim. Duas pastas com
     * o mesmo arquivo (attack/attackAction no pacote) dão a mesma chave e são decodificadas uma vez.
     */
    private fun quickFileKey(file: File): String {
        val len = file.length()
        val crc = java.util.zip.CRC32()
        runCatching {
            java.io.RandomAccessFile(file, "r").use { raf ->
                val buf = ByteArray(minOf(len, 65_536L).toInt())
                raf.readFully(buf)
                crc.update(buf)
                if (len > buf.size) {
                    raf.seek(len - buf.size)
                    raf.readFully(buf)
                    crc.update(buf)
                }
            }
        }
        return "$len-${crc.value}"
    }

    /** Uma pasta de particulas/: spritesheets de efeito e o Spine original, se houver. */
    private fun loadLegacyParticleFolder(spFolder: File): ParticleFolderResult {
        val spineId = spFolder.name
        val files = spFolder.listFiles().orEmpty()
        val bitmaps = mutableListOf<Bitmap>()
        val sheets = mutableListOf<Pair<String, CompiledAnimation>>()
        for (sj in files.filter { it.name.lowercase().endsWith("_spritesheet.json") }) {
            val animName = sj.name.removeSuffix("_spritesheet.json")
            val png = File(spFolder, "${animName}_spritesheet.png")
            if (!png.exists()) continue
            val page = decodeSampledBitmap(ResourceRef.LocalFile(png.absolutePath)) ?: continue
            bitmaps.add(page.bitmap)
            try {
                val compiled = SpriteAnimator.parseSpritesheetJson(
                    JSONObject(sj.readText()),
                    animName,
                    "particulas/$spineId",
                    listOf(png.name),
                    1f,
                )
                compiled.pages = listOf(page)
                sheets.add(animName to compiled)
            } catch (_: Exception) {
            }
        }
        var spine: LegacySpineData? = null
        val rawJson = files.firstOrNull {
            it.name.lowercase().endsWith(".json") && !it.name.lowercase().endsWith("_spritesheet.json")
        }
        val atlasFile = files.firstOrNull { it.name.lowercase().endsWith(".atlas") }
        if (rawJson != null && atlasFile != null) {
            try {
                val parsed = parseRawSpineAtlasAndJson(JSONObject(rawJson.readText()), atlasFile.readText())
                if (parsed != null) {
                    val imgByName = files.filter {
                        val low = it.name.lowercase()
                        (low.endsWith(".png") || low.endsWith(".webp")) && !low.endsWith("_spritesheet.png")
                    }.associateBy { it.name.lowercase() }
                    val pages = parsed.second.mapNotNull { pageName ->
                        val matched = imgByName[pageName.substringAfterLast('/').lowercase()] ?: return@mapNotNull null
                        decodeSampledBitmap(ResourceRef.LocalFile(matched.absolutePath), effectTexture = true)?.also {
                            bitmaps.add(it.bitmap)
                        }
                    }
                    if (pages.isNotEmpty() && pages.size == parsed.second.size) {
                        parsed.first.pages = pages
                        spine = parsed.first
                    }
                }
            } catch (_: Exception) {
            }
        }
        return ParticleFolderResult(spineId, sheets, spine, bitmaps)
    }

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private fun joinPath(base: String, rel: String): String {
        val b = base.trimEnd('/')
        val r = rel.trimStart('/')
        return if (b.isNotEmpty()) "$b/$r" else r
    }

    private fun readText(ref: ResourceRef): String? {
        return try {
            when (ref) {
                is ResourceRef.BundledAsset -> context.assets.open(ref.assetPath).bufferedReader().use { it.readText() }
                is ResourceRef.LocalFile -> File(ref.filePath).takeIf { it.exists() }?.readText()
                is ResourceRef.RemoteUrl -> {
                    val req = Request.Builder().url(ref.url).build()
                    httpClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) null else resp.body?.string()
                    }
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun readJson(ref: ResourceRef): JSONObject? {
        val text = readText(ref)?.trim() ?: return null
        if (text.isEmpty() || text.startsWith("<")) return null
        return try {
            JSONObject(text)
        } catch (_: Exception) {
            null
        }
    }

    private fun readBytes(ref: ResourceRef): ByteArray? {
        return try {
            when (ref) {
                is ResourceRef.BundledAsset -> context.assets.open(ref.assetPath).use { it.readBytes() }
                is ResourceRef.LocalFile -> File(ref.filePath).takeIf { it.exists() }?.readBytes()
                is ResourceRef.RemoteUrl -> {
                    val req = Request.Builder().url(ref.url).build()
                    httpClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) null else resp.body?.bytes()
                    }
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    fun loadUiBitmap(ref: ResourceRef, maxDim: Int = 1024): Bitmap? {
        return decodeSampledBitmap(ref, maxDim)?.bitmap
    }

    /**
     * @param effectTexture textura de partículas: detecta alfa pré-multiplicado, que o Android
     * interpretaria como alfa comum e desenharia com bordas e fumaças enegrecidas.
     */
    fun decodeSampledBitmap(
        ref: ResourceRef,
        maxDim: Int = sheetMaxDim,
        effectTexture: Boolean = false,
    ): LoadedBitmapPage? {
        return try {
            fun openStream(): InputStream? = when (ref) {
                is ResourceRef.BundledAsset -> context.assets.open(ref.assetPath)
                is ResourceRef.LocalFile -> File(ref.filePath).takeIf { it.exists() }?.inputStream()
                is ResourceRef.RemoteUrl -> readBytes(ref)?.let { ByteArrayInputStream(it) }
            }

            // For RemoteUrl, fetch bytes once so we don't hit network twice
            val cachedBytes = if (ref is ResourceRef.RemoteUrl) readBytes(ref) else null
            fun stream(): InputStream? = if (cachedBytes != null) ByteArrayInputStream(cachedBytes) else openStream()

            var natW = 0
            var natH = 0
            stream()?.use { ins ->
                val hdr = ByteArray(24)
                var read = 0
                while (read < 24) {
                    val n = ins.read(hdr, read, 24 - read)
                    if (n <= 0) break
                    read += n
                }
                if (read == 24 &&
                    hdr[0] == 0x89.toByte() && hdr[1] == 0x50.toByte() &&
                    hdr[2] == 0x4E.toByte() && hdr[3] == 0x47.toByte()
                ) {
                    natW = ((hdr[16].toInt() and 0xFF) shl 24) or
                        ((hdr[17].toInt() and 0xFF) shl 16) or
                        ((hdr[18].toInt() and 0xFF) shl 8) or
                        (hdr[19].toInt() and 0xFF)
                    natH = ((hdr[20].toInt() and 0xFF) shl 24) or
                        ((hdr[21].toInt() and 0xFF) shl 16) or
                        ((hdr[22].toInt() and 0xFF) shl 8) or
                        (hdr[23].toInt() and 0xFF)
                }
            }
            if (natW <= 0 || natH <= 0) {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                stream()?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return null
                natW = bounds.outWidth
                natH = bounds.outHeight
            }
            if (natW <= 0 || natH <= 0) return null

            var inSample = 1
            while ((natW / inSample) > maxDim || (natH / inSample) > maxDim ||
                4L * (natW / inSample) * (natH / inSample) > MAX_BITMAP_BYTES
            ) {
                inSample *= 2
            }

            fun decode(sample: Int, premultiplied: Boolean): Bitmap? {
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                    inPremultiplied = premultiplied
                }
                return stream()?.use { BitmapFactory.decodeStream(it, null, opts) }
            }

            fun decodeAt(sample: Int): Bitmap? {
                if (!effectTexture) return decode(sample, true)
                // a sonda lê uma versão reduzida da mesma imagem: o tipo de alfa é o mesmo,
                // e a textura inteira é decodificada uma única vez
                val probe = decode(if (sample > EFFECT_PROBE_SAMPLE) sample else EFFECT_PROBE_SAMPLE, false)
                val premultiplied = probe != null && isPremultipliedTexture(probe)
                probe?.recycle()
                if (premultiplied) {
                    // só muda a interpretação: os pixels gravados permanecem intactos
                    return decode(sample, false)?.also { it.isPremultiplied = true }
                }
                return decode(sample, true)
            }

            val bmp = try {
                decodeAt(inSample)
            } catch (_: OutOfMemoryError) {
                // sem memória para esta resolução: carrega pela metade em vez de fechar o jogo
                decodeAt(inSample * 2)
            } ?: return null
            LoadedBitmapPage(bitmap = bmp, naturalWidth = natW, naturalHeight = natH)
        } catch (_: Exception) {
            null
        }
    }

    private fun isPremultipliedTexture(raw: Bitmap): Boolean {
        val probe = SpineAtlas.AlphaProbe()
        val row = IntArray(raw.width)
        var y = 0
        while (y < raw.height) {
            raw.getPixels(row, 0, raw.width, 0, y, raw.width, 1)
            probe.add(row)
            y += 4
        }
        return probe.isPremultiplied
    }

    fun parseManifest(json: JSONObject): GameCharacterManifest {
        val rolesObj = json.optJSONObject("roles")
        val roles = GameCharacterRoles(
            idle = rolesObj?.optString("idle")?.takeIf { it.isNotBlank() },
            move = rolesObj?.optString("move")?.takeIf { it.isNotBlank() },
            jump = rolesObj?.optString("jump")?.takeIf { it.isNotBlank() },
            fall = rolesObj?.optString("fall")?.takeIf { it.isNotBlank() },
            attack = rolesObj?.optString("attack")?.takeIf { it.isNotBlank() },
            skills = rolesObj?.optJSONArray("skills")?.let { arr ->
                (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
            }.orEmpty(),
            ultimate = rolesObj?.optString("ultimate")?.takeIf { it.isNotBlank() },
            chase = rolesObj?.optString("chase")?.takeIf { it.isNotBlank() },
            hurt = rolesObj?.optString("hurt")?.takeIf { it.isNotBlank() },
            fly = rolesObj?.optString("fly")?.takeIf { it.isNotBlank() },
            die = rolesObj?.optString("die")?.takeIf { it.isNotBlank() },
            win = rolesObj?.optString("win")?.takeIf { it.isNotBlank() },
        )

        fun strList(arr: JSONArray?): List<String> {
            if (arr == null) return emptyList()
            return (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
        }

        val animsArr = json.optJSONArray("animations")
        val animations = if (animsArr != null) {
            (0 until animsArr.length()).mapNotNull { i ->
                val a = animsArr.optJSONObject(i) ?: return@mapNotNull null
                GameCharacterManifestAnim(
                    slug = a.optString("slug"),
                    originalName = a.optString("originalName", a.optString("slug")),
                    role = a.optString("role", ""),
                    fps = a.optInt("fps", 24),
                    frameCount = a.optInt("frameCount", 1),
                    durationMs = a.optInt("durationMs", 1000),
                    cellWidth = a.optInt("cellWidth", 160),
                    cellHeight = a.optInt("cellHeight", 160),
                    multiatlas = a.optBoolean("multiatlas", false),
                    jsonFile = a.optString("jsonFile"),
                    imageFiles = strList(a.optJSONArray("imageFiles")),
                )
            }
        } else emptyList()

        val effArr = json.optJSONArray("effects")
        val effects = if (effArr != null) {
            (0 until effArr.length()).mapNotNull { i ->
                val e = effArr.optJSONObject(i) ?: return@mapNotNull null
                GameCharacterEffectDef(
                    spineId = e.optString("spineId"),
                    originalSpineId = e.optString("originalSpineId").takeIf { it.isNotBlank() },
                    animSlug = e.optString("animSlug"),
                    originalAnim = e.optString("originalAnim").takeIf { it.isNotBlank() },
                    jsonFile = e.optString("jsonFile"),
                    imageFiles = strList(e.optJSONArray("imageFiles")),
                )
            }
        } else emptyList()

        val spArr = json.optJSONArray("legacySpineEffects")
        val legacySpine = if (spArr != null) {
            (0 until spArr.length()).mapNotNull { i ->
                val s = spArr.optJSONObject(i) ?: return@mapNotNull null
                GameCharacterLegacySpineDef(
                    spineId = s.optString("spineId"),
                    jsonFile = s.optString("jsonFile"),
                    atlasFile = s.optString("atlasFile"),
                    imageFiles = strList(s.optJSONArray("imageFiles")),
                )
            }
        } else emptyList()

        val audArr = json.optJSONArray("audio")
        val audio = if (audArr != null) {
            (0 until audArr.length()).mapNotNull { i ->
                val a = audArr.optJSONObject(i) ?: return@mapNotNull null
                GameCharacterAudioDef(
                    name = a.optString("name"),
                    originalName = a.optString("originalName").takeIf { it.isNotBlank() },
                    file = a.optString("file"),
                )
            }
        } else emptyList()

        val vidArr = json.optJSONArray("videos")
        val videos = if (vidArr != null) {
            (0 until vidArr.length()).mapNotNull { i ->
                val v = vidArr.optJSONObject(i) ?: return@mapNotNull null
                GameCharacterVideoDef(
                    name = v.optString("name"),
                    originalName = v.optString("originalName").takeIf { it.isNotBlank() },
                    file = v.optString("file"),
                )
            }
        } else emptyList()

        return GameCharacterManifest(
            schemaVersion = json.optString("schemaVersion", "shinobi-phaser-v1"),
            id = json.optString("id"),
            name = json.optString("name"),
            width = json.optInt("width", 160),
            height = json.optInt("height", 160),
            fps = json.optInt("fps", 24),
            facing = json.optString("facing", "right"),
            referenceHeightPx = json.optDouble("referenceHeightPx", Double.NaN)
                .takeIf { !it.isNaN() && it > 0.0 }?.toFloat(),
            roles = roles,
            animations = animations,
            effects = effects,
            legacySpineEffects = legacySpine,
            audio = audio,
            videos = videos,
            files = strList(json.optJSONArray("files")),
        )
    }

    fun parseRawCombatJson(json: JSONObject?): RawCombatJson? {
        if (json == null) return null
        val cp = json.optJSONObject("combatProfile")
        val bsObj = cp?.optJSONObject("baseStats")
        val baseStats = bsObj?.let {
            RawBaseStats(
                hp = if (it.has("hp")) it.optDouble("hp") else null,
                attack = if (it.has("attack")) it.optDouble("attack") else null,
                defense = if (it.has("defense")) it.optDouble("defense") else null,
                crit = if (it.has("crit")) it.optDouble("crit") else null,
            )
        }

        fun parseLinkArr(arr: JSONArray?): List<RawChaseComboLink> {
            if (arr == null) return emptyList()
            return (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                fun strs(a: JSONArray?) = if (a == null) emptyList() else (0 until a.length()).map { a.optString(it) }
                RawChaseComboLink(
                    slot = o.optString("slot").takeIf { it.isNotBlank() },
                    skillId = o.optString("skillId").takeIf { it.isNotBlank() },
                    skillName = o.optString("skillName", "Perseguição"),
                    requiresStates = strs(o.optJSONArray("requiresStates")),
                    causesStates = strs(o.optJSONArray("causesStates")),
                    appliedEffects = strs(o.optJSONArray("appliedEffects")),
                )
            }
        }

        fun parseSkill(o: JSONObject): RawSkillEntry {
            fun strs(a: JSONArray?) = if (a == null) emptyList() else (0 until a.length()).map { a.optString(it) }
            return RawSkillEntry(
                id = o.optString("id").takeIf { it.isNotBlank() },
                slotLabel = o.optString("slotLabel").takeIf { it.isNotBlank() },
                name = o.optString("name", ""),
                animKey = o.optString("animKey").takeIf { it.isNotBlank() },
                descPlain = o.optString("descPlain").takeIf { it.isNotBlank() },
                descShort = o.optString("descShort").takeIf { it.isNotBlank() },
                causesChaseStates = strs(o.optJSONArray("causesChaseStates")),
                chaseTriggers = strs(o.optJSONArray("chaseTriggers")),
                appliedEffects = strs(o.optJSONArray("appliedEffects")),
                iconFile = o.optString("iconFile").takeIf { it.isNotBlank() },
            )
        }

        val skillsMap = LinkedHashMap<String, RawSkillEntry>()
        json.optJSONObject("skills")?.let { skObj ->
            for (key in skObj.keys()) {
                skObj.optJSONObject(key)?.let { skillsMap[key] = parseSkill(it) }
            }
        }
        val passives = json.optJSONArray("passives")?.let { arr ->
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(::parseSkill) }
        }.orEmpty()

        val summary = cp?.optJSONObject("chaseComboSummary")
        return RawCombatJson(
            characterId = json.optString("characterId").takeIf { it.isNotBlank() },
            displayName = json.optString("displayName").takeIf { it.isNotBlank() },
            combatRole = cp?.optString("combatRole")?.takeIf { it.isNotBlank() },
            combatRoleLabel = cp?.optString("combatRoleLabel")?.takeIf { it.isNotBlank() },
            nature = cp?.optString("nature")?.takeIf { it.isNotBlank() },
            natureLabel = cp?.optString("natureLabel")?.takeIf { it.isNotBlank() },
            baseStats = baseStats,
            initiators = parseLinkArr(summary?.optJSONArray("initiators")),
            chasers = parseLinkArr(summary?.optJSONArray("chasers")),
            skills = skillsMap,
            passives = passives,
        )
    }

    private fun makeRef(base: String, rel: String, isRemote: Boolean, isLocalDir: Boolean): ResourceRef {
        val joined = joinPath(base, rel)
        return when {
            isRemote -> ResourceRef.RemoteUrl(joined)
            isLocalDir -> ResourceRef.LocalFile(joined)
            else -> ResourceRef.BundledAsset(joined)
        }
    }

    suspend fun loadRepoRoster(customBaseUrl: String? = null): Pair<List<NinjaRosterEntry>, String?> = withContext(Dispatchers.IO) {
        val candidates = mutableListOf("assets/index.json" to false)
        if (!customBaseUrl.isNullOrBlank()) {
            val clean = customBaseUrl.trim().trimEnd('/')
            val url = if (clean.endsWith("index.json")) clean else "$clean/index.json"
            candidates.add(url to true)
        }

        val byId = LinkedHashMap<String, NinjaRosterEntry>()
        var detectedBase: String? = null

        for ((idxLoc, isRemote) in candidates) {
            val idxRef = if (isRemote) ResourceRef.RemoteUrl(idxLoc) else ResourceRef.BundledAsset(idxLoc)
            val idxJson = readJson(idxRef) ?: continue
            val charsArr = idxJson.optJSONArray("characters") ?: continue
            if (charsArr.length() == 0) continue

            val baseRoot = idxLoc.replace(Regex("/index\\.json$", RegexOption.IGNORE_CASE), "")
            if (detectedBase == null || baseRoot != "assets") {
                detectedBase = if (isRemote) baseRoot else "./assets"
            }

            for (i in 0 until charsArr.length()) {
                val item = charsArr.optJSONObject(i) ?: continue
                val charJsonRel = item.optString("characterJson").ifBlank { "${item.optString("path")}/character.json" }
                val charJsonLoc = joinPath(baseRoot, charJsonRel)
                val charBase = charJsonLoc.replace(Regex("/character\\.json$", RegexOption.IGNORE_CASE), "")
                val manifestRef = if (isRemote) ResourceRef.RemoteUrl(charJsonLoc) else ResourceRef.BundledAsset(charJsonLoc)
                val manifestJson = readJson(manifestRef) ?: continue
                val manifest = parseManifest(manifestJson)

                val combatRef = makeRef(charBase, "combate_e_habilidades.json", isRemote, false)
                val combatJson = parseRawCombatJson(readJson(combatRef))
                val animSlugs = manifest.animations.map { it.slug }
                val roles = CombatParser.normalizeCharacterRoles(manifest.roles, animSlugs)
                val displayName = combatJson?.displayName ?: manifest.name
                val combat = CombatParser.buildDynamicCombatKit(
                    combatJson = combatJson,
                    roles = roles,
                    fallbackName = displayName,
                    availableAnims = animSlugs,
                )

                val idleSlug = roles.idle ?: manifest.animations.firstOrNull()?.slug ?: "idle"
                val idleAnim = manifest.animations.firstOrNull { it.slug == idleSlug } ?: manifest.animations.firstOrNull()
                var idleMeta: IdlePreviewMeta? = null
                var idleSheetRef: ResourceRef? = null
                if (idleAnim != null) {
                    val animJson = readJson(makeRef(charBase, idleAnim.jsonFile, isRemote, false))
                    if (animJson != null) {
                        val parsed = SpriteAnimator.parseSpritesheetJson(animJson, idleAnim.slug, "anims", idleAnim.imageFiles, 1f)
                        idleSheetRef = parsed.pageFiles.firstOrNull()?.let { makeRef(charBase, it, isRemote, false) }
                        idleMeta = IdlePreviewMeta(
                            fw = parsed.cellWidth,
                            fh = parsed.cellHeight,
                            n = parsed.frameCount,
                            cols = max(1, ceil(sqrt(parsed.frameCount.toDouble())).toInt()),
                            fps = parsed.fps,
                            durationMs = parsed.durationMs,
                            sheetWidth = parsed.sheetWidth,
                            frames = parsed.frames,
                        )
                    }
                }

                fun findRel(re: Regex) = manifest.files.firstOrNull { re.containsMatchIn(it.lowercase()) }
                val faceRel = findRel(Regex("^(artes/.*08_avatar|avatar|face|portrait).*\\.(png|webp|jpg|jpeg)$"))
                val artRel = findRel(Regex("^(artes/.*01_arte_completa|artes/.*02_meio_corpo|art).*\\.(png|webp|jpg|jpeg)$"))
                val iconRefs = SkillIconResolver.resolve(combat, manifest.files)
                    .mapValues { makeRef(charBase, it.value, isRemote, false) }

                byId[manifest.id] = NinjaRosterEntry(
                    id = manifest.id,
                    name = displayName,
                    source = NinjaSourceType.REPO,
                    facing = if (manifest.facing == "left") "left" else "right",
                    combat = combat,
                    roles = roles,
                    previewFaceRef = faceRel?.let { makeRef(charBase, it, isRemote, false) } ?: idleSheetRef,
                    previewArtRef = artRel?.let { makeRef(charBase, it, isRemote, false) },
                    previewIcoRef = iconRefs[SkillIconResolver.ULTIMATE],
                    skillIconRefs = iconRefs,
                    previewIdleSheetRef = idleSheetRef,
                    previewIdleMeta = idleMeta,
                    basePathOrUrl = charBase,
                    manifestRef = manifestRef,
                    isRemoteRepo = isRemote,
                    formatLabel = if (baseRoot == "assets") "Completo" else "Repositório",
                )
            }
        }
        byId.values.toList() to detectedBase
    }

    suspend fun loadImportedRoster(): List<NinjaRosterEntry> = withContext(Dispatchers.IO) {
        storage.listImportedNinjas().mapNotNull { rec ->
            try {
                buildEntryFromStoredRecord(rec)
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun buildEntryFromStoredRecord(rec: StoredImportedNinjaRecord): NinjaRosterEntry {
        val manifestJson = rec.manifestRelPath?.let { File(rec.rootDir, it) }?.takeIf { it.exists() }?.let {
            JSONObject(it.readText())
        }
        val manifest = manifestJson?.let(::parseManifest)
        val combatJson = rec.combatRelPath?.let { File(rec.rootDir, it) }?.takeIf { it.exists() }?.let {
            parseRawCombatJson(JSONObject(it.readText()))
        }
        val animSlugs = manifest?.animations?.map { it.slug }.orEmpty()
        val roles = if (animSlugs.isNotEmpty()) CombatParser.normalizeCharacterRoles(rec.roles, animSlugs) else rec.roles
        val combat = CombatParser.buildDynamicCombatKit(
            combatJson = combatJson,
            roles = roles,
            fallbackName = rec.name,
            availableAnims = animSlugs,
        )

        var idleMeta = rec.idleFallbackMeta
        if (rec.previewIdleJsonRel != null) {
            val f = File(rec.rootDir, rec.previewIdleJsonRel)
            if (f.exists()) {
                try {
                    val parsed = SpriteAnimator.parseSpritesheetJson(JSONObject(f.readText()), roles.idle ?: "idle", "", null, 1f)
                    idleMeta = IdlePreviewMeta(
                        fw = parsed.cellWidth,
                        fh = parsed.cellHeight,
                        n = parsed.frameCount,
                        cols = max(1, ceil(sqrt(parsed.frameCount.toDouble())).toInt()),
                        fps = parsed.fps,
                        durationMs = parsed.durationMs,
                        sheetWidth = parsed.sheetWidth,
                        frames = parsed.frames,
                    )
                } catch (_: Exception) {
                }
            }
        }

        fun localRef(rel: String?) = rel?.let { File(rec.rootDir, it) }?.takeIf { it.exists() }?.let { ResourceRef.LocalFile(it.absolutePath) }
        val savedFiles = rec.rootDir.walkTopDown().filter { it.isFile }
            .map { it.relativeTo(rec.rootDir).invariantSeparatorsPath }.toList()
        val iconRefs: Map<String, ResourceRef> = SkillIconResolver.resolve(combat, savedFiles)
            .mapValues { ResourceRef.LocalFile(File(rec.rootDir, it.value).absolutePath) }
        return NinjaRosterEntry(
            id = rec.id,
            name = rec.name,
            source = rec.source,
            facing = rec.facing,
            combat = combat,
            roles = roles,
            previewFaceRef = localRef(rec.previewFaceRel),
            previewArtRef = localRef(rec.previewArtRel),
            previewIcoRef = iconRefs[SkillIconResolver.ULTIMATE],
            skillIconRefs = iconRefs,
            previewIdleSheetRef = localRef(rec.previewIdleSheetRel),
            previewIdleMeta = idleMeta,
            localStorageDir = rec.rootDir.absolutePath,
            warnings = rec.warnings,
            importedAt = rec.importedAt,
            formatLabel = if (rec.source == NinjaSourceType.IMPORTED_PHASER) "Studio v1" else "Legado ZIP",
        )
    }

    suspend fun loadBuiltinRoster(): List<NinjaRosterEntry> = withContext(Dispatchers.IO) {
        val rosterJson = readJson(ResourceRef.BundledAsset("builtin/roster.json")) ?: return@withContext emptyList()
        val charsArr = rosterJson.optJSONArray("characters") ?: return@withContext emptyList()
        val entries = mutableListOf<NinjaRosterEntry>()
        for (i in 0 until charsArr.length()) {
            val ch = charsArr.optJSONObject(i) ?: continue
            val id = ch.optString("id").takeIf { it.isNotBlank() } ?: continue
            val name = ch.optString("name", id)
            val basePath = ch.optString("path", "builtin/$id").trimStart('/')
            val combatFile = ch.optString("combatFile").trimStart('/')
            val combatJson = if (combatFile.isNotBlank()) parseRawCombatJson(readJson(ResourceRef.BundledAsset(combatFile))) else null
            val roles = GameCharacterRoles(
                idle = "idle",
                move = "run",
                jump = "fly",
                fly = "fly",
                fall = "fall",
                attack = "atk",
                skills = listOf("atk"),
                ultimate = "atk",
                chase = "atk",
                hurt = "hurt",
                die = "die",
                win = "idle",
            )
            val isSasuke = id == "vdfno_100306"
            val combat = CombatParser.buildDynamicCombatKit(
                combatJson = combatJson,
                roles = roles,
                fallbackName = name,
                overrideMaxHp = if (isSasuke) 120 else 100,
                overrideBaseDmg = 26,
            )
            val idlePrev = ch.optJSONObject("idlePreview")
            val idleMeta = if (idlePrev != null) {
                val n = max(1, idlePrev.optInt("n", 1))
                val durSec = max(0.1, idlePrev.optDouble("dur", 1.0))
                IdlePreviewMeta(
                    fw = max(1, idlePrev.optInt("fw", 160)),
                    fh = max(1, idlePrev.optInt("fh", 160)),
                    n = n,
                    cols = max(1, idlePrev.optInt("cols", 1)),
                    fps = max(1, (n / durSec).roundToInt()),
                    durationMs = (durSec * 1000.0).roundToInt(),
                )
            } else null

            fun assetOrNull(rel: String): ResourceRef? =
                rel.trimStart('/').takeIf { it.isNotBlank() }?.let { ResourceRef.BundledAsset(it) }

            entries.add(
                NinjaRosterEntry(
                    id = id,
                    name = name,
                    source = NinjaSourceType.BUILTIN,
                    facing = "right",
                    combat = combat,
                    roles = roles,
                    previewFaceRef = assetOrNull(ch.optString("face")),
                    previewArtRef = assetOrNull(ch.optString("art")),
                    previewIcoRef = assetOrNull(ch.optString("ico")),
                    previewIdleSheetRef = assetOrNull(idlePrev?.optString("file").orEmpty()),
                    previewIdleMeta = idleMeta,
                    basePathOrUrl = basePath,
                    builtinBundleRef = assetOrNull(ch.optString("bundleFile")),
                    formatLabel = "Embutido",
                )
            )
        }
        entries
    }

    suspend fun loadFullRoster(customRepoUrl: String? = null): Pair<List<NinjaRosterEntry>, String?> {
        val builtin = loadBuiltinRoster()
        val (repoEntries, detectedUrl) = loadRepoRoster(customRepoUrl)
        val imported = loadImportedRoster()
        val byId = LinkedHashMap<String, NinjaRosterEntry>()
        for (n in builtin) byId[n.id] = n
        for (n in repoEntries) byId[n.id] = n
        for (n in imported) byId[n.id] = n
        return byId.values.toList() to detectedUrl
    }

    /** Nomes das páginas listadas em `textures` do spritesheet JSON. */
    private fun texturePageNames(json: File): List<String> = try {
        val arr = JSONObject(json.readText()).optJSONArray("textures")
        if (arr == null) emptyList() else (0 until arr.length()).mapNotNull {
            arr.optJSONObject(it)?.optString("image")?.takeIf { name -> name.isNotBlank() }
        }
    } catch (_: Exception) {
        emptyList()
    }

    /**
     * Páginas listadas em `textures`. Nas animações remontadas, o tamanho natural de cada página
     * vem do JSON (as páginas têm mais pixels que unidades da grade) e o total é reduzido, com
     * filtragem, ao orçamento de memória do aparelho.
     */
    private fun loadTexturePages(
        folder: File,
        json: JSONObject,
        pageNames: List<String>,
        rebuilt: Boolean,
        chase: Boolean,
    ): List<LoadedBitmapPage>? {
        val textures = json.optJSONArray("textures")
        val decoded = mutableListOf<LoadedBitmapPage>()
        fun fail(): List<LoadedBitmapPage>? {
            decoded.forEach { it.bitmap.recycle() }
            return null
        }
        if (!rebuilt) {
            for (name in pageNames) {
                val page = decodeSampledBitmap(ResourceRef.LocalFile(File(folder, name).absolutePath)) ?: return fail()
                decoded.add(page)
            }
            return decoded
        }
        // páginas remontadas: lê o tamanho de cada PNG (cabeçalho), divide o orçamento pela área
        val files = pageNames.map { File(folder, it) }
        val dims = files.map { pngDims(it) ?: return null }
        val budget = when {
            sheetMaxDim < MAX_SHEET_DIM -> REBUILT_PIXEL_BUDGET_LOW_MEMORY
            chase -> REBUILT_CHASE_PIXEL_BUDGET
            else -> REBUILT_PIXEL_BUDGET
        }
        val totalPx = dims.sumOf { it.first.toLong() * it.second }
        for ((i, file) in files.withIndex()) {
            val (w, h) = dims[i]
            val pageBudget = if (totalPx <= budget) Long.MAX_VALUE else budget * (w.toLong() * h) / totalPx
            val page = decodeWithinBudget(file, w, h, pageBudget) ?: return fail()
            val size = textures?.optJSONObject(i)?.optJSONObject("size")
            val natW = size?.optInt("w", 0)?.takeIf { it > 0 } ?: w
            val natH = size?.optInt("h", 0)?.takeIf { it > 0 } ?: h
            decoded.add(page.copy(naturalWidth = natW, naturalHeight = natH))
        }
        return decoded
    }

    /** Largura e altura de um PNG lidas do cabeçalho. */
    private fun pngDims(file: File): Pair<Int, Int>? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        return if (bounds.outWidth > 0 && bounds.outHeight > 0) bounds.outWidth to bounds.outHeight else null
    }

    /**
     * Decodifica a página já na menor escala por potência de 2 que ainda cabe no orçamento e
     * termina a redução com filtragem. Não decodifica o PNG inteiro para depois reduzir.
     */
    private fun decodeWithinBudget(file: File, w: Int, h: Int, maxPixels: Long): LoadedBitmapPage? {
        if (w.toLong() * h <= maxPixels) {
            return decodeSampledBitmap(ResourceRef.LocalFile(file.absolutePath))
        }
        var sample = 1
        while ((w / (sample * 2)).toLong() * (h / (sample * 2)) >= maxPixels) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inPremultiplied = true
        }
        val raw = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
        val actual = raw.width.toLong() * raw.height
        val bitmap = if (actual > maxPixels) {
            downscaleFiltered(raw, sqrt(maxPixels.toDouble() / actual).toFloat())
        } else {
            raw
        }
        return LoadedBitmapPage(bitmap = bitmap, naturalWidth = w, naturalHeight = h)
    }

    private fun isChaseFolder(name: String) = name.lowercase().startsWith("chase")

    /**
     * Identifica animações remontadas com os mesmos quadros (mesmas posições e mesmos arquivos de
     * página, byte a byte no tamanho), para carregarem as páginas uma vez só.
     */
    private fun rebuiltPagesKey(folder: File, json: JSONObject, pageNames: List<String>): String? {
        val textures = json.optJSONArray("textures") ?: return null
        val sb = StringBuilder()
        for ((i, name) in pageNames.withIndex()) {
            val file = File(folder, name)
            if (!file.exists()) return null
            sb.append(file.length()).append('|')
            val frames = textures.optJSONObject(i)?.optJSONArray("frames") ?: return null
            for (f in 0 until frames.length()) {
                val fr = frames.optJSONObject(f) ?: continue
                sb.append(fr.optJSONObject("frame")).append(fr.optJSONObject("spriteSourceSize")).append(';')
            }
        }
        // o chase tem orçamento maior: não divide páginas com animações de outro tipo
        sb.append(isChaseFolder(folder.name))
        return sb.toString()
    }

    /** Reduz em etapas de no máximo metade, para a filtragem bilinear não serrilhar. */
    private fun downscaleFiltered(source: Bitmap, factor: Float): Bitmap {
        var current = source
        var remaining = factor
        while (remaining < 1f) {
            val step = max(0.5f, remaining)
            val w = max(1, (current.width * step).roundToInt())
            val h = max(1, (current.height * step).roundToInt())
            val next = Bitmap.createScaledBitmap(current, w, h, true)
            if (next !== current) current.recycle()
            current = next
            remaining /= step
            if (remaining > 0.999f) break
        }
        return current
    }

    /** Só age quando a imagem não cabe numa textura; senão devolve null. */
    private fun loadOversizedSheet(sheet: File, json: File, slug: String): CompiledAnimation? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(sheet.absolutePath, bounds)
        val limit = sheetMaxDim
        if (bounds.outWidth <= limit && bounds.outHeight <= limit &&
            4L * bounds.outWidth * bounds.outHeight <= MAX_BITMAP_BYTES
        ) {
            return null
        }
        val parsed = try {
            SpriteAnimator.parseSpritesheetJson(
                json = JSONObject(json.readText()),
                slug = slug,
                baseDir = "animacoes/$slug",
                fallbackImageFiles = listOf(sheet.name),
                defaultWorldToPixelScale = 1f,
            )
        } catch (_: Exception) {
            return null
        }
        // 6 MP por animação (24 MB); metade em aparelhos com pouca memória
        val budget = if (limit >= MAX_SHEET_DIM) 6L * 1024 * 1024 else 3L * 1024 * 1024
        return OversizedSheet.load(sheet, parsed, budget)
    }

    /** Medições já feitas nesta execução, para a revanche carregar sem repetir a conta. */
    private val scaleFixes = java.util.concurrent.ConcurrentHashMap<String, Float>()

    /** Corrige animações em que o ninja foi reduzido mais do que o arquivo informa. */
    private fun fixShrunkenAnimations(
        ninjaId: String,
        idle: CompiledAnimation?,
        animations: Collection<CompiledAnimation>,
        cacheFile: File? = null,
    ) {
        if (idle == null || idle.frames.isEmpty()) return
        // a busca é cara: o resultado de cada animação fica salvo no ninja e não se repete nas batalhas
        val cache = cacheFile?.let { f ->
            runCatching { if (f.exists()) JSONObject(f.readText()) else JSONObject() }.getOrDefault(JSONObject())
        } ?: JSONObject()
        var cacheDirty = false
        val idleScale = max(0.05f, idle.anchor.worldToPixelScale)
        val idleSprites by lazy {
            listOfNotNull(idle.frames.first(), idle.frames[idle.frames.size / 2])
                .mapNotNull { readSprite(idle, it) }
        }
        // Poses simples exportadas na mesma escala do idle: votam quando o idle sozinho não basta
        val referencePoses by lazy {
            CONSENSUS_REFERENCE_SLUGS.mapNotNull { slug ->
                animations.firstOrNull { it.slug.equals(slug, ignoreCase = true) }
            }.filter { ref ->
                ref !== idle && ref.frames.isNotEmpty() &&
                    abs(ref.anchor.worldToPixelScale / idleScale - 1f) < 0.03f
            }.mapNotNull { ref ->
                readSprite(ref, ref.frames.first())?.let { ref to it }
            }
        }
        for (anim in animations) {
            val declared = anim.anchor.worldToPixelScale / idleScale
            // só animações exportadas reduzidas, com o ponto dos pés informado
            if (anim === idle || declared >= 0.97f || !anim.hasExplicitAnchor || anim.frames.isEmpty()) continue
            val key = "$ninjaId/${anim.slug}/${anim.anchor.worldToPixelScale}/${anim.frames.size}"
            val cacheKey = "v1|$key"
            val factor = scaleFixes[key]
                ?: cache.optDouble(cacheKey, Double.NaN).takeIf { !it.isNaN() }?.toFloat()?.also { scaleFixes[key] = it }
                ?: try {
                val count = anim.frames.size
                val picks = (listOf(0, 1, 2, count / 2) + (count - 6 until count))
                    .filter { it in 0 until count }.distinct().sorted()
                val frames = picks.mapNotNull { readSprite(anim, anim.frames[it]) }
                val idleMatch = ScaleCalibrator.measure(idleSprites, frames, declared)
                val primary = ScaleCalibrator.correction(idleMatch)
                // o idle sozinho não foi conclusivo: poses de referência votam
                val consensus = if (primary == null && ScaleCalibrator.worthConsensus(idleMatch)) {
                    ScaleCalibrator.consensusCorrection(
                        listOf(idleMatch) + referencePoses.map { (ref, sprite) ->
                            ScaleCalibrator.measureAgainst(
                                ScaleCalibrator.Reference(
                                    listOf(sprite),
                                    anim.anchor.worldToPixelScale / max(0.05f, ref.anchor.worldToPixelScale),
                                ),
                                frames,
                            )
                        },
                    )
                } else {
                    null
                }
                (primary ?: consensus ?: 1f).also {
                    scaleFixes[key] = it
                    cache.put(cacheKey, it.toDouble())
                    cacheDirty = true
                }
            } catch (_: Exception) {
                1f
            } catch (_: OutOfMemoryError) {
                1f
            }
            if (factor != 1f) {
                anim.anchor = anim.anchor.copy(worldToPixelScale = anim.anchor.worldToPixelScale * factor)
            }
        }
        if (cacheDirty && cacheFile != null) {
            runCatching { cacheFile.writeText(cache.toString()) }
        }
    }

    /** Lê um quadro em tons de cinza, no tamanho original dos pixels da animação. */
    private fun readSprite(anim: CompiledAnimation, frame: SpriteFrameRect): ScaleCalibrator.Sprite? {
        if (frame.rotated) return null
        val page = anim.pages.getOrNull(frame.pageIndex) ?: return null
        val bitmap = page.bitmap
        if (bitmap.isRecycled) return null
        val k = SpriteAnimator.getSheetScale(anim, page)
        val left = (frame.x * k).roundToInt().coerceIn(0, bitmap.width - 1)
        val top = (frame.y * k).roundToInt().coerceIn(0, bitmap.height - 1)
        val width = (frame.w * k).roundToInt().coerceIn(1, bitmap.width - left)
        val height = (frame.h * k).roundToInt().coerceIn(1, bitmap.height - top)
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, left, top, width, height)
        val box = frame.spriteSourceSize
        val gray = ScaleCalibrator.resize(ScaleCalibrator.toGray(pixels, width, height), box.w, box.h)
        return ScaleCalibrator.Sprite(gray, box.x - anim.anchor.pivotPxX, box.y - anim.anchor.pivotPxY)
    }

    private fun computeCharacterScaleFromIdle(
        idleAnim: CompiledAnimation?,
        referenceHeightPx: Float? = null,
    ): Triple<Float, Float, Float> {
        if (idleAnim == null) return Triple(0.5f, TARGET_BATTLE_BODY_H, 56f)
        val metrics = SpriteAnimator.calibrateLegacyPivotFromImage(idleAnim)
        val idleWorldScale = max(0.05f, idleAnim.anchor.worldToPixelScale)
        val refH = referenceHeightPx?.takeIf { it > 0f } ?: metrics.visibleHeight
        val visibleWorldH = max(40f, refH / idleWorldScale)
        val charWorldScale = TARGET_BATTLE_BODY_H / visibleWorldH
        val bodyWidth = ((metrics.visibleWidth / idleWorldScale) * charWorldScale).coerceIn(36f, 96f)
        return Triple(charWorldScale, TARGET_BATTLE_BODY_H, bodyWidth)
    }

    private fun registerAudioAliases(map: MutableMap<String, Int>, rawKey: String, soundId: Int) {
        val stem = rawKey.replace(Regex("^.*/"), "").replace(Regex("\\.(mp3|ogg|wav)$", RegexOption.IGNORE_CASE), "")
        map[rawKey] = soundId
        map[stem] = soundId
        map[stem.lowercase()] = soundId
        map[CombatParser.toGameSlug(stem, "sfx")] = soundId
    }

    private fun registerEffectAliases(
        map: MutableMap<String, CompiledAnimation>,
        spineId: String,
        animName: String,
        compiled: CompiledAnimation,
    ) {
        map["$spineId/$animName"] = compiled
        map["${spineId.lowercase()}/${animName.lowercase()}"] = compiled
        map["${CombatParser.toGameSlug(spineId, "effect")}/${CombatParser.toGameSlug(animName, "anim")}"] = compiled
    }

    private fun parseAnchorModeFromRawCommand(rawCommand: String?): String? {
        if (rawCommand.isNullOrBlank()) return null
        val trimmed = rawCommand.trim()
        if (trimmed.startsWith("{DISPLAY:", ignoreCase = true) ||
            Regex("\\btela\\s*=", RegexOption.IGNORE_CASE).containsMatchIn(trimmed)
        ) {
            return "screen"
        }
        if (trimmed.contains("DISPLAYONFIGHTER", ignoreCase = true)) {
            val isSelf = Regex("targets\\s*=\\s*\\[[^\\]]*[\"']self[\"']", RegexOption.IGNORE_CASE)
                .containsMatchIn(trimmed)
            return if (isSelf) "attacker" else "target"
        }
        return null
    }

    private fun enrichAnimationsWithInstructions(
        animations: MutableMap<String, CompiledAnimation>,
        instructionsJson: JSONObject?,
    ) {
        if (instructionsJson == null || animations.isEmpty()) return
        val animsArr = instructionsJson.optJSONArray("animations") ?: return

        val byAnimAnchorMap = HashMap<String, Map<Pair<String, String>, String>>()
        val byAnimEventsMap = HashMap<String, AnimationEventsTimelineMs>()
        val globalAnchorMap = HashMap<Pair<String, String>, String>()

        fun putAllAnimKeys(rawName: String, anchorMap: Map<Pair<String, String>, String>, eventsMs: AnimationEventsTimelineMs?) {
            val candidates = linkedSetOf(
                rawName.lowercase(),
                CombatParser.toGameSlug(rawName).lowercase(),
                rawName.removeSuffix("Action").lowercase(),
                CombatParser.toGameSlug(rawName.removeSuffix("Action")).lowercase(),
            )
            for (k in candidates) {
                if (k.isBlank()) continue
                if (anchorMap.isNotEmpty() && !byAnimAnchorMap.containsKey(k)) {
                    byAnimAnchorMap[k] = anchorMap
                }
                if (eventsMs != null && !byAnimEventsMap.containsKey(k)) {
                    byAnimEventsMap[k] = eventsMs
                }
            }
        }

        for (i in 0 until animsArr.length()) {
            val a = animsArr.optJSONObject(i) ?: continue
            val name = a.optString("name").trim()
            if (name.isBlank()) continue
            val anchorMap = HashMap<Pair<String, String>, String>()
            val effArr = a.optJSONArray("effects")
            if (effArr != null) {
                for (j in 0 until effArr.length()) {
                    val eff = effArr.optJSONObject(j) ?: continue
                    val mode = parseAnchorModeFromRawCommand(eff.optString("rawCommand")) ?: continue
                    val spineId = eff.optString("spineId").trim()
                    val effectAnim = eff.optString("effectAnim").trim()
                    if (spineId.isNotBlank() && effectAnim.isNotBlank()) {
                        val key = spineId.lowercase() to effectAnim.lowercase()
                        anchorMap.putIfAbsent(key, mode)
                        globalAnchorMap.putIfAbsent(key, mode)
                        val slugKey = CombatParser.toGameSlug(spineId, "effect").lowercase() to
                            CombatParser.toGameSlug(effectAnim, "anim").lowercase()
                        anchorMap.putIfAbsent(slugKey, mode)
                        globalAnchorMap.putIfAbsent(slugKey, mode)
                    }
                }
            }
            val parsedEv = a.optJSONObject("eventsMs")?.let { SpriteAnimator.normalizeEventsMs(it) }
            putAllAnimKeys(name, anchorMap, parsedEv)
        }

        for (slug in animations.keys.toList()) {
            val compiled = animations[slug] ?: continue
            val lookupKeys = listOf(
                slug.lowercase(),
                compiled.originalName.lowercase(),
                CombatParser.toGameSlug(slug).lowercase(),
                slug.removeSuffix("Action").lowercase(),
                compiled.originalName.removeSuffix("Action").lowercase(),
            )
            val animAnchorMap = lookupKeys.firstNotNullOfOrNull { byAnimAnchorMap[it] }
            val fallbackEvents = lookupKeys.firstNotNullOfOrNull { byAnimEventsMap[it] }
            val baseEvents = if (compiled.eventsMs.hits.isEmpty() && compiled.eventsMs.particles.isEmpty() && fallbackEvents != null) {
                fallbackEvents
            } else {
                compiled.eventsMs
            }

            val updatedParticles = if (baseEvents.particles.isNotEmpty()) {
                baseEvents.particles.map { pEv ->
                    if (pEv.anchorMode != "attacker") {
                        pEv
                    } else {
                        val k1 = pEv.spineId.lowercase() to pEv.effectAnim.lowercase()
                        val k2 = CombatParser.toGameSlug(pEv.spineId, "effect").lowercase() to
                            CombatParser.toGameSlug(pEv.effectAnim, "anim").lowercase()
                        val resolved = animAnchorMap?.get(k1)
                            ?: animAnchorMap?.get(k2)
                            ?: globalAnchorMap[k1]
                            ?: globalAnchorMap[k2]
                            ?: pEv.anchorMode
                        if (resolved != pEv.anchorMode) pEv.copy(anchorMode = resolved) else pEv
                    }
                }
            } else {
                baseEvents.particles
            }

            if (baseEvents !== compiled.eventsMs || updatedParticles != compiled.eventsMs.particles) {
                animations[slug] = compiled.copy(
                    eventsMs = baseEvents.copy(particles = updatedParticles)
                )
            }
        }
    }

    /** Conta os arquivos já processados para alimentar a barra de carregamento. */
    private class LoadSteps(private val total: Int, private val onProgress: (Float) -> Unit) {
        private var done = 0

        /** Chamado antes de cada arquivo: informa a fração concluída até aqui. */
        fun next() {
            onProgress((done.toFloat() / max(1, total)).coerceIn(0f, 1f))
            done++
        }
    }

    suspend fun loadNinjaForBattle(
        entry: NinjaRosterEntry,
        onProgress: (Float) -> Unit = {},
    ): LoadedNinjaRuntime = withContext(Dispatchers.IO) {
        if (entry.source == NinjaSourceType.BUILTIN) {
            return@withContext loadBuiltinRuntime(entry)
        }
        if (entry.source == NinjaSourceType.REPO) {
            return@withContext loadRepoRuntime(entry, onProgress)
        }
        val record = storage.getImportedNinjaRecord(entry.id)
            ?: throw IllegalStateException("Ninja importado \"${entry.name}\" não encontrado.")
        if (record.source == NinjaSourceType.IMPORTED_PHASER) {
            loadImportedPhaserRuntime(entry, record, onProgress)
        } else {
            loadImportedLegacyRuntime(entry, record)
        }
    }

    private fun loadBuiltinRuntime(entry: NinjaRosterEntry): LoadedNinjaRuntime {
        val baseDir = (entry.basePathOrUrl ?: "builtin/${entry.id}").trimStart('/')
        val bundleRef = entry.builtinBundleRef ?: ResourceRef.BundledAsset(joinPath(baseDir, "bundle.json"))
        val bundle = readJson(bundleRef)
            ?: throw IllegalStateException("Não foi possível carregar os assets de ${entry.name}.")

        val bitmapsToRecycle = mutableListOf<Bitmap>()
        val loadedSounds = mutableListOf<Int>()
        val animations = LinkedHashMap<String, CompiledAnimation>()
        val legacySpineEffects = LinkedHashMap<String, LegacySpineData>()
        val soundIds = LinkedHashMap<String, Int>()
        val videoRefs = LinkedHashMap<String, ResourceRef>()

        bundle.optJSONObject("anims")?.let { animsObj ->
            for (slug in animsObj.keys()) {
                val info = animsObj.optJSONObject(slug) ?: continue
                val imgRel = joinPath(baseDir, info.optString("file"))
                val anim = SpriteAnimator.buildGridCompiledAnimation(
                    slug = slug,
                    originalName = slug,
                    imageFile = imgRel,
                    fw = max(1, info.optInt("fw", 160)),
                    fh = max(1, info.optInt("fh", 160)),
                    n = max(1, info.optInt("n", 1)),
                    cols = max(1, info.optInt("cols", 1)),
                    fps = max(1, info.optInt("fps", 24)),
                    durationMs = info.optInt("durationMs", 0).takeIf { it > 0 },
                )
                decodeSampledBitmap(ResourceRef.BundledAsset(imgRel))?.let {
                    bitmapsToRecycle.add(it.bitmap)
                    anim.pages = listOf(it)
                }
                animations[slug] = anim
            }
        }

        val idleAnim = animations["idle"]
        animations.values.forEach { SpriteAnimator.calibrateLegacyPivotFromImage(it) }
        val (charWorldScale, bodyHeight, bodyWidth) = computeCharacterScaleFromIdle(idleAnim)

        bundle.optJSONObject("spineEffects")?.let { spObj ->
            for (spineId in spObj.keys()) {
                val jsonRel = joinPath(baseDir, spObj.optString(spineId))
                val spJson = readJson(ResourceRef.BundledAsset(jsonRel)) ?: continue
                val pagesArr = spJson.optJSONArray("pageFiles")
                val pageFiles = if (pagesArr != null) {
                    (0 until pagesArr.length()).map { pagesArr.optString(it) }
                } else emptyList()
                val spData = parseRawSpineAtlasAndJson(spJson, "")?.first
                if (spData != null) {
                    val pages = pageFiles.mapNotNull { pf ->
                        decodeSampledBitmap(ResourceRef.BundledAsset(joinPath(baseDir, pf)), effectTexture = true)?.also {
                            bitmapsToRecycle.add(it.bitmap)
                        }
                    }
                    spData.pages = pages
                    legacySpineEffects[spineId] = spData
                    legacySpineEffects[spineId.lowercase()] = spData
                    legacySpineEffects[CombatParser.toGameSlug(spineId, "effect")] = spData
                }
            }
        }

        bundle.optJSONObject("audio")?.let { audObj ->
            for (soundKey in audObj.keys()) {
                val rel = joinPath(baseDir, audObj.optString(soundKey))
                val sid = audioEngine.loadFromAsset(rel)
                if (sid != null && sid > 0) {
                    loadedSounds.add(sid)
                    registerAudioAliases(soundIds, soundKey, sid)
                }
            }
        }

        bundle.optString("video").takeIf { it.isNotBlank() }?.let { vidRel ->
            videoRefs["ultimate"] = ResourceRef.BundledAsset(joinPath(baseDir, vidRel))
        }

        val actionEvents = LinkedHashMap<AnimRoleKey, AnimationEventsTimelineMs>()
        bundle.optJSONObject("eventsByAction")?.let { evObj ->
            for (k in evObj.keys()) {
                val roleKey = when (k.lowercase()) {
                    "attack" -> AnimRoleKey.ATTACK
                    "skill" -> AnimRoleKey.SKILL
                    "ultimate" -> AnimRoleKey.ULTIMATE
                    "chase" -> AnimRoleKey.CHASE
                    "hurt" -> AnimRoleKey.HURT
                    else -> null
                } ?: continue
                val raw = evObj.optJSONObject(k) ?: continue
                val hitsArr = raw.optJSONArray("hits")
                val hits = if (hitsArr != null) {
                    (0 until hitsArr.length()).mapNotNull { i ->
                        val h = hitsArr.optJSONObject(i) ?: return@mapNotNull null
                        AnimationHitEvent(
                            timeMs = h.optInt("timeMs", 0),
                            spineId = h.optString("spineId"),
                            effectAnim = h.optString("effectAnim"),
                            layer = if (h.optString("layer") == "behind") "behind" else "front",
                        )
                    }
                } else emptyList()
                val partArr = raw.optJSONArray("particles")
                val parts = if (partArr != null) {
                    (0 until partArr.length()).mapNotNull { i ->
                        val p = partArr.optJSONObject(i) ?: return@mapNotNull null
                        val rawAnchor = p.optString("anchorMode", "attacker").lowercase()
                        val anchorMode = when (rawAnchor) {
                            "target", "screen", "world", "attacker" -> rawAnchor
                            else -> "attacker"
                        }
                        AnimationParticleEvent(
                            timeMs = p.optInt("timeMs", 0),
                            spineId = p.optString("spineId"),
                            effectAnim = p.optString("effectAnim"),
                            layer = if (p.optString("layer") == "behind") "behind" else "front",
                            anchorMode = anchorMode,
                        )
                    }
                } else emptyList()
                val sndArr = raw.optJSONArray("sounds")
                val snds = if (sndArr != null) {
                    (0 until sndArr.length()).mapNotNull { i ->
                        val s = sndArr.optJSONObject(i) ?: return@mapNotNull null
                        AnimationSoundEvent(
                            timeMs = s.optInt("timeMs", 0),
                            soundName = s.optString("soundName"),
                        )
                    }
                } else emptyList()
                val vidArr = raw.optJSONArray("videos")
                val vids = if (vidArr != null) {
                    (0 until vidArr.length()).mapNotNull { i ->
                        val v = vidArr.optJSONObject(i) ?: return@mapNotNull null
                        AnimationVideoEvent(
                            timeMs = v.optInt("timeMs", 0),
                            key = v.optString("key"),
                        )
                    }
                } else emptyList()
                actionEvents[roleKey] = AnimationEventsTimelineMs(hits, parts, snds, vids)
            }
        }

        return LoadedNinjaRuntime(
            entry = entry,
            facing = entry.facing,
            roles = entry.roles,
            animations = animations,
            effects = emptyMap(),
            legacySpineEffects = legacySpineEffects,
            soundIds = soundIds,
            videoRefs = videoRefs,
            actionEvents = actionEvents,
            charWorldScale = charWorldScale,
            bodyHeight = bodyHeight,
            bodyWidth = bodyWidth,
            onDispose = {
                bitmapsToRecycle.forEach { if (!it.isRecycled) it.recycle() }
                loadedSounds.forEach { audioEngine.unloadSound(it) }
            },
        )
    }

    private fun loadRepoRuntime(
        entry: NinjaRosterEntry,
        onProgress: (Float) -> Unit,
    ): LoadedNinjaRuntime {
        val charBase = entry.basePathOrUrl ?: throw IllegalStateException("Caminho inválido para ${entry.name}")
        val isRemote = entry.isRemoteRepo
        val manifestRef = entry.manifestRef ?: makeRef(charBase, "character.json", isRemote, false)
        val manifestJson = readJson(manifestRef)
            ?: throw IllegalStateException("Manifesto character.json não encontrado para ${entry.name}.")
        val manifest = parseManifest(manifestJson)

        val bitmapsToRecycle = mutableListOf<Bitmap>()
        val loadedSounds = mutableListOf<Int>()

        val steps = LoadSteps(
            manifest.animations.size + manifest.effects.size +
                manifest.legacySpineEffects.size + manifest.audio.size,
            onProgress,
        )

        val animations = LinkedHashMap<String, CompiledAnimation>()
        for (animDef in manifest.animations) {
            steps.next()
            val animJson = readJson(makeRef(charBase, animDef.jsonFile, isRemote, false)) ?: continue
            val baseDir = if (animDef.jsonFile.contains('/')) animDef.jsonFile.substringBeforeLast('/') else ""
            val compiled = SpriteAnimator.parseSpritesheetJson(animJson, animDef.slug, baseDir, animDef.imageFiles, 1f)
            val pages = compiled.pageFiles.mapNotNull { pageRel ->
                decodeSampledBitmap(makeRef(charBase, pageRel, isRemote, false))?.also {
                    bitmapsToRecycle.add(it.bitmap)
                }
            }
            compiled.pages = pages
            animations[animDef.slug] = compiled
        }
        val instructionsJson = readJson(makeRef(charBase, "animacoes_instrucoes.json", isRemote, false))
        enrichAnimationsWithInstructions(animations, instructionsJson)

        val effects = LinkedHashMap<String, CompiledAnimation>()
        for (effDef in manifest.effects) {
            steps.next()
            val effJson = readJson(makeRef(charBase, effDef.jsonFile, isRemote, false)) ?: continue
            val baseDir = if (effDef.jsonFile.contains('/')) effDef.jsonFile.substringBeforeLast('/') else ""
            val compiled = SpriteAnimator.parseSpritesheetJson(effJson, effDef.animSlug, baseDir, effDef.imageFiles, 1f)
            val pages = compiled.pageFiles.mapNotNull { pageRel ->
                decodeSampledBitmap(makeRef(charBase, pageRel, isRemote, false))?.also {
                    bitmapsToRecycle.add(it.bitmap)
                }
            }
            compiled.pages = pages
            registerEffectAliases(effects, effDef.spineId, effDef.animSlug, compiled)
            if (!effDef.originalSpineId.isNullOrBlank() && !effDef.originalAnim.isNullOrBlank()) {
                registerEffectAliases(effects, effDef.originalSpineId, effDef.originalAnim, compiled)
            }
        }

        val legacySpineEffects = LinkedHashMap<String, LegacySpineData>()
        for (spDef in manifest.legacySpineEffects) {
            steps.next()
            val spineJson = readJson(makeRef(charBase, spDef.jsonFile, isRemote, false)) ?: continue
            val atlasText = readText(makeRef(charBase, spDef.atlasFile, isRemote, false)) ?: continue
            val parsed = parseRawSpineAtlasAndJson(spineJson, atlasText) ?: continue
            val imgByName = spDef.imageFiles.associateBy { it.substringAfterLast('/').lowercase() }
            val pages = parsed.second.mapNotNull { pageName ->
                val matchedRel = imgByName[pageName.substringAfterLast('/').lowercase()] ?: return@mapNotNull null
                decodeSampledBitmap(makeRef(charBase, matchedRel, isRemote, false), effectTexture = true)?.also {
                    bitmapsToRecycle.add(it.bitmap)
                }
            }
            // página faltando deslocaria os índices e recortaria da textura errada
            if (pages.isEmpty() || pages.size != parsed.second.size) continue
            parsed.first.pages = pages
            legacySpineEffects[spDef.spineId] = parsed.first
            legacySpineEffects[spDef.spineId.lowercase()] = parsed.first
            legacySpineEffects[CombatParser.toGameSlug(spDef.spineId, "effect")] = parsed.first
        }

        val soundIds = LinkedHashMap<String, Int>()
        for (aud in manifest.audio) {
            steps.next()
            val ref = makeRef(charBase, aud.file, isRemote, false)
            val sid = when (ref) {
                is ResourceRef.BundledAsset -> audioEngine.loadFromAsset(ref.assetPath)
                is ResourceRef.LocalFile -> audioEngine.loadFromFile(ref.filePath)
                is ResourceRef.RemoteUrl -> null
            }
            if (sid != null && sid > 0) {
                loadedSounds.add(sid)
                registerAudioAliases(soundIds, aud.name, sid)
                aud.originalName?.let { registerAudioAliases(soundIds, it, sid) }
            }
        }

        val videoRefs = LinkedHashMap<String, ResourceRef>()
        for (vid in manifest.videos) {
            val ref = makeRef(charBase, vid.file, isRemote, false)
            videoRefs[vid.name] = ref
            videoRefs[vid.name.lowercase()] = ref
            vid.originalName?.let { videoRefs[it.lowercase()] = ref }
            if (!videoRefs.containsKey("ultimate")) videoRefs["ultimate"] = ref
        }

        val animSlugs = animations.keys.toList()
        val normalizedRoles = CombatParser.normalizeCharacterRoles(manifest.roles, animSlugs)
        val idleAnim = animations[normalizedRoles.idle ?: "idle"] ?: animations.values.firstOrNull()
        val (charWorldScale, bodyHeight, bodyWidth) = computeCharacterScaleFromIdle(idleAnim, manifest.referenceHeightPx)
        fixShrunkenAnimations(entry.id, idleAnim, animations.values)

        return LoadedNinjaRuntime(
            entry = entry,
            facing = if (manifest.facing == "left") "left" else "right",
            roles = normalizedRoles,
            animations = animations,
            effects = effects,
            legacySpineEffects = legacySpineEffects,
            soundIds = soundIds,
            videoRefs = videoRefs,
            charWorldScale = charWorldScale,
            bodyHeight = bodyHeight,
            bodyWidth = bodyWidth,
            onDispose = {
                bitmapsToRecycle.forEach { if (!it.isRecycled) it.recycle() }
                loadedSounds.forEach { audioEngine.unloadSound(it) }
            },
        )
    }

    private fun loadImportedPhaserRuntime(
        entry: NinjaRosterEntry,
        record: StoredImportedNinjaRecord,
        onProgress: (Float) -> Unit,
    ): LoadedNinjaRuntime {
        val manifestFile = record.manifestRelPath?.let { File(record.rootDir, it) }
            ?: throw IllegalStateException("Manifesto ausente para ${entry.name}")
        val manifest = parseManifest(JSONObject(manifestFile.readText()))
        val bitmapsToRecycle = mutableListOf<Bitmap>()
        val loadedSounds = mutableListOf<Int>()

        fun resolveLocal(rel: String): File? {
            val clean = rel.trimStart('/')
            val direct = File(record.rootDir, clean)
            if (direct.exists()) return direct
            return record.rootDir.walkTopDown().firstOrNull {
                it.isFile && it.relativeTo(record.rootDir).path.replace('\\', '/').equals(clean, ignoreCase = true)
            }
        }

        val steps = LoadSteps(
            manifest.animations.size + manifest.effects.size +
                manifest.legacySpineEffects.size + manifest.audio.size,
            onProgress,
        )

        val animations = LinkedHashMap<String, CompiledAnimation>()
        for (animDef in manifest.animations) {
            steps.next()
            val jf = resolveLocal(animDef.jsonFile) ?: continue
            val json = JSONObject(jf.readText())
            val baseDir = if (animDef.jsonFile.contains('/')) animDef.jsonFile.substringBeforeLast('/') else ""
            val compiled = SpriteAnimator.parseSpritesheetJson(json, animDef.slug, baseDir, animDef.imageFiles, 1f)
            val pages = compiled.pageFiles.mapNotNull { pageRel ->
                resolveLocal(pageRel)?.let { f ->
                    decodeSampledBitmap(ResourceRef.LocalFile(f.absolutePath))?.also {
                        bitmapsToRecycle.add(it.bitmap)
                    }
                }
            }
            compiled.pages = pages
            animations[animDef.slug] = compiled
        }
        val instructionsJson = resolveLocal("animacoes_instrucoes.json")?.let { f ->
            try { JSONObject(f.readText()) } catch (_: Exception) { null }
        }
        enrichAnimationsWithInstructions(animations, instructionsJson)

        val effects = LinkedHashMap<String, CompiledAnimation>()
        for (effDef in manifest.effects) {
            steps.next()
            val jf = resolveLocal(effDef.jsonFile) ?: continue
            val json = JSONObject(jf.readText())
            val baseDir = if (effDef.jsonFile.contains('/')) effDef.jsonFile.substringBeforeLast('/') else ""
            val compiled = SpriteAnimator.parseSpritesheetJson(json, effDef.animSlug, baseDir, effDef.imageFiles, 1f)
            val pages = compiled.pageFiles.mapNotNull { pageRel ->
                resolveLocal(pageRel)?.let { f ->
                    decodeSampledBitmap(ResourceRef.LocalFile(f.absolutePath))?.also {
                        bitmapsToRecycle.add(it.bitmap)
                    }
                }
            }
            compiled.pages = pages
            registerEffectAliases(effects, effDef.spineId, effDef.animSlug, compiled)
            if (!effDef.originalSpineId.isNullOrBlank() && !effDef.originalAnim.isNullOrBlank()) {
                registerEffectAliases(effects, effDef.originalSpineId, effDef.originalAnim, compiled)
            }
        }

        val legacySpineEffects = LinkedHashMap<String, LegacySpineData>()
        for (spDef in manifest.legacySpineEffects) {
            steps.next()
            val jf = resolveLocal(spDef.jsonFile) ?: continue
            val af = resolveLocal(spDef.atlasFile) ?: continue
            val parsed = parseRawSpineAtlasAndJson(JSONObject(jf.readText()), af.readText()) ?: continue
            val imgByName = spDef.imageFiles.associateBy { it.substringAfterLast('/').lowercase() }
            val pages = parsed.second.mapNotNull { pageName ->
                val rel = imgByName[pageName.substringAfterLast('/').lowercase()] ?: return@mapNotNull null
                resolveLocal(rel)?.let { f ->
                    decodeSampledBitmap(ResourceRef.LocalFile(f.absolutePath), effectTexture = true)?.also {
                        bitmapsToRecycle.add(it.bitmap)
                    }
                }
            }
            // página faltando deslocaria os índices e recortaria da textura errada
            if (pages.isEmpty() || pages.size != parsed.second.size) continue
            parsed.first.pages = pages
            legacySpineEffects[spDef.spineId] = parsed.first
            legacySpineEffects[spDef.spineId.lowercase()] = parsed.first
            legacySpineEffects[CombatParser.toGameSlug(spDef.spineId, "effect")] = parsed.first
        }

        val soundIds = LinkedHashMap<String, Int>()
        for (aud in manifest.audio) {
            steps.next()
            val f = resolveLocal(aud.file) ?: continue
            val sid = audioEngine.loadFromFile(f.absolutePath)
            if (sid != null && sid > 0) {
                loadedSounds.add(sid)
                registerAudioAliases(soundIds, aud.name, sid)
                aud.originalName?.let { registerAudioAliases(soundIds, it, sid) }
            }
        }

        val videoRefs = LinkedHashMap<String, ResourceRef>()
        for (vid in manifest.videos) {
            val f = resolveLocal(vid.file) ?: continue
            val ref = ResourceRef.LocalFile(f.absolutePath)
            videoRefs[vid.name] = ref
            videoRefs[vid.name.lowercase()] = ref
            vid.originalName?.let { videoRefs[it.lowercase()] = ref }
            if (!videoRefs.containsKey("ultimate")) videoRefs["ultimate"] = ref
        }

        val animSlugs = animations.keys.toList()
        val normalizedRoles = CombatParser.normalizeCharacterRoles(record.roles, animSlugs)
        val idleAnim = animations[normalizedRoles.idle ?: "idle"] ?: animations.values.firstOrNull()
        val (charWorldScale, bodyHeight, bodyWidth) = computeCharacterScaleFromIdle(idleAnim, manifest.referenceHeightPx)
        fixShrunkenAnimations(entry.id, idleAnim, animations.values, File(record.rootDir, "scale_fixes.json"))

        return LoadedNinjaRuntime(
            entry = entry,
            facing = record.facing,
            roles = normalizedRoles,
            animations = animations,
            effects = effects,
            legacySpineEffects = legacySpineEffects,
            soundIds = soundIds,
            videoRefs = videoRefs,
            charWorldScale = charWorldScale,
            bodyHeight = bodyHeight,
            bodyWidth = bodyWidth,
            onDispose = {
                bitmapsToRecycle.forEach { if (!it.isRecycled) it.recycle() }
                loadedSounds.forEach { audioEngine.unloadSound(it) }
            },
        )
    }

    private suspend fun loadImportedLegacyRuntime(
        entry: NinjaRosterEntry,
        record: StoredImportedNinjaRecord,
    ): LoadedNinjaRuntime {
        val bitmapsToRecycle = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Bitmap, Boolean>())
        val loadedSounds = mutableListOf<Int>()
        val animations = LinkedHashMap<String, CompiledAnimation>()
        val effects = LinkedHashMap<String, CompiledAnimation>()
        val legacySpineEffects = LinkedHashMap<String, LegacySpineData>()
        val soundIds = LinkedHashMap<String, Int>()
        val videoRefs = LinkedHashMap<String, ResourceRef>()

        val instructionsJson = record.instructionsRelPath?.let { File(record.rootDir, it) }
            ?.takeIf { it.exists() }?.let { JSONObject(it.readText()) }
        val insByAnim = mutableMapOf<String, JSONObject>()
        instructionsJson?.optJSONArray("animations")?.let { arr ->
            for (i in 0 until arr.length()) {
                val a = arr.optJSONObject(i) ?: continue
                val n = a.optString("name")
                if (n.isNotBlank()) {
                    insByAnim[n.lowercase()] = a
                    insByAnim[CombatParser.toGameSlug(n)] = a
                }
            }
        }

        val animDir = File(record.rootDir, "animacoes")

        // 1) Plano de cada pasta (barato: só lê os .json e o tamanho dos arquivos).
        //    Pastas com as mesmas imagens (attack/attackAction, hurt1/D_stand_behit1...) ganham a
        //    mesma chave e são decodificadas uma vez só.
        val plans = mutableListOf<LegacyAnimPlan>()
        if (animDir.exists()) {
            animDir.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name }?.forEach { folder ->
                val files = folder.listFiles().orEmpty()
                val jsonFile = files.firstOrNull { it.name.lowercase().endsWith("_spritesheet.json") }
                // sheet dividido em páginas (escala fixa, frames recortados): carrega todas as páginas
                val pageNames = jsonFile?.let { texturePageNames(it) }.orEmpty()
                val texJson = jsonFile?.takeIf { pageNames.isNotEmpty() }
                    ?.let { runCatching { JSONObject(it.readText()) }.getOrNull() }
                // remontados a partir de frames/ na importação (ver FrameSourceRebuilder)
                val rebuilt = texJson?.optJSONObject("meta")?.has(FrameSourceRebuilder.META_MARKER) == true
                if (texJson != null && (pageNames.size > 1 || rebuilt)) {
                    val key = rebuiltPagesKey(folder, texJson, pageNames)?.let { "tex|$rebuilt|$it" } ?: "tex|${folder.absolutePath}"
                    plans.add(LegacyAnimPlan.Texture(folder, texJson, pageNames, rebuilt, key))
                    return@forEach
                }
                val sheetFile = files.firstOrNull { it.name.lowercase().endsWith("_spritesheet.png") }
                    ?: files.filter { Regex(".*_spritesheet_p\\d+\\.png").matches(it.name.lowercase()) }.minByOrNull { it.name }
                    ?: return@forEach
                val jsonText = jsonFile?.let { runCatching { it.readText() }.getOrNull() }
                val key = "sheet|${quickFileKey(sheetFile)}|${jsonText?.hashCode() ?: 0}"
                plans.add(LegacyAnimPlan.Sheet(folder, sheetFile, jsonFile, jsonText, key))
            }
        }

        // 2) Decodifica as imagens em paralelo (limite global de decodificações ao mesmo tempo).
        val decodedByKey: Map<String, LegacyDecoded?> = coroutineScope {
            plans.distinctBy { it.key }.map { plan ->
                async(decodeDispatcher) {
                    plan.key to when (plan) {
                        is LegacyAnimPlan.Texture -> loadTexturePages(
                            plan.folder, plan.json, plan.pageNames, plan.rebuilt, isChaseFolder(plan.folder.name),
                        )?.let { LegacyDecoded.Pages(it) }
                        is LegacyAnimPlan.Sheet -> {
                            // grades grandes demais são reempacotadas em vez de reduzidas por inteiro
                            plan.jsonFile?.let { loadOversizedSheet(plan.sheetFile, it, plan.folder.name) }
                                ?.let { LegacyDecoded.Repacked(it) }
                                ?: decodeSampledBitmap(ResourceRef.LocalFile(plan.sheetFile.absolutePath))
                                    ?.let { LegacyDecoded.Pages(listOf(it)) }
                        }
                    }
                }
            }.awaitAll().toMap()
        }
        decodedByKey.values.forEach { d ->
            when (d) {
                is LegacyDecoded.Pages -> d.pages.forEach { bitmapsToRecycle.add(it.bitmap) }
                is LegacyDecoded.Repacked -> d.anim.pages.forEach { bitmapsToRecycle.add(it.bitmap) }
                null -> Unit
            }
        }

        // 3) Monta cada animação com as imagens já prontas.
        for (plan in plans) {
            val decoded = decodedByKey[plan.key] ?: continue
            val folder = plan.folder
            when (plan) {
                is LegacyAnimPlan.Texture -> {
                    val pages = (decoded as? LegacyDecoded.Pages)?.pages ?: continue
                    try {
                        val compiled = SpriteAnimator.parseSpritesheetJson(
                            json = plan.json,
                            slug = folder.name,
                            baseDir = "animacoes/${folder.name}",
                            fallbackImageFiles = plan.pageNames,
                            defaultWorldToPixelScale = 1f,
                        )
                        compiled.pages = pages
                        animations[folder.name] = compiled
                    } catch (_: Exception) {
                    }
                }
                is LegacyAnimPlan.Sheet -> {
                    if (decoded is LegacyDecoded.Repacked) {
                        animations[folder.name] = decoded.anim.copy(slug = folder.name, originalName = folder.name)
                        continue
                    }
                    val page = (decoded as LegacyDecoded.Pages).pages.first()
                    var compiled: CompiledAnimation? = null
                    if (plan.jsonText != null) {
                        try {
                            compiled = SpriteAnimator.parseSpritesheetJson(
                                json = JSONObject(plan.jsonText),
                                slug = folder.name,
                                baseDir = "animacoes/${folder.name}",
                                fallbackImageFiles = listOf(plan.sheetFile.name),
                                defaultWorldToPixelScale = 1f,
                            )
                            compiled.pages = listOf(page)
                        } catch (_: Exception) {
                            compiled = null
                        }
                    }
                    if (compiled == null) {
                        val ins = insByAnim[folder.name.lowercase()] ?: insByAnim[CombatParser.toGameSlug(folder.name)]
                        val durMs = ((ins?.optDouble("baseDurationSec", 1.2) ?: 1.2) * 1000.0).roundToInt()
                        val fw = minOf(page.bitmap.width, 256)
                        val fh = minOf(page.bitmap.height, 256)
                        compiled = SpriteAnimator.buildGridCompiledAnimation(
                            slug = folder.name,
                            imageFile = plan.sheetFile.name,
                            fw = fw,
                            fh = fh,
                            n = 1,
                            cols = 1,
                            fps = 24,
                            durationMs = durMs,
                        )
                        compiled.pages = listOf(page)
                    }
                    animations[folder.name] = compiled
                }
            }
        }
        enrichAnimationsWithInstructions(animations, instructionsJson)

        val animSlugs = animations.keys.toList()
        val normalizedRoles = CombatParser.normalizeCharacterRoles(record.roles, animSlugs)
        val idleAnim = animations[normalizedRoles.idle ?: "idle"] ?: animations.values.firstOrNull()
        coroutineScope {
            animations.values.filter { !it.hasExplicitAnchor }.map { anim ->
                async(decodeDispatcher) { SpriteAnimator.calibrateLegacyPivotFromImage(anim) }
            }.awaitAll()
        }
        val (charWorldScale, bodyHeight, bodyWidth) = computeCharacterScaleFromIdle(idleAnim)
        fixShrunkenAnimations(entry.id, idleAnim, animations.values, File(record.rootDir, "scale_fixes.json"))

        // Partículas: cada pasta decodificada em paralelo; o registro dos nomes é feito depois, em ordem.
        val particulasDir = File(record.rootDir, "particulas")
        val particleFolders = if (particulasDir.exists()) {
            particulasDir.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name }.orEmpty()
        } else {
            emptyList()
        }
        val particleResults = coroutineScope {
            particleFolders.map { spFolder ->
                async(decodeDispatcher) { loadLegacyParticleFolder(spFolder) }
            }.awaitAll()
        }
        for (res in particleResults) {
            res.bitmaps.forEach { bitmapsToRecycle.add(it) }
            for ((animName, compiled) in res.sheets) registerEffectAliases(effects, res.spineId, animName, compiled)
            res.spine?.let { spine ->
                legacySpineEffects[res.spineId] = spine
                legacySpineEffects[res.spineId.lowercase()] = spine
                legacySpineEffects[CombatParser.toGameSlug(res.spineId, "effect")] = spine
            }
        }

        listOf("sons", "audios", "audio").forEach { dirName ->
            val d = File(record.rootDir, dirName)
            if (d.exists()) {
                d.walkTopDown().filter {
                    it.isFile && Regex("\\.(mp3|ogg|wav)$", RegexOption.IGNORE_CASE).containsMatchIn(it.name)
                }.forEach { f ->
                    val sid = audioEngine.loadFromFile(f.absolutePath)
                    if (sid != null && sid > 0) {
                        loadedSounds.add(sid)
                        registerAudioAliases(soundIds, f.name, sid)
                    }
                }
            }
        }

        listOf("videos", "video").forEach { dirName ->
            val d = File(record.rootDir, dirName)
            if (d.exists()) {
                d.walkTopDown().filter {
                    it.isFile && Regex("\\.(mp4|webm)$", RegexOption.IGNORE_CASE).containsMatchIn(it.name)
                }.forEach { f ->
                    val stem = f.nameWithoutExtension
                    val ref = ResourceRef.LocalFile(f.absolutePath)
                    videoRefs[stem] = ref
                    videoRefs[stem.lowercase()] = ref
                    videoRefs[CombatParser.toGameSlug(stem, "video")] = ref
                    if (!videoRefs.containsKey("ultimate")) videoRefs["ultimate"] = ref
                }
            }
        }

        return LoadedNinjaRuntime(
            entry = entry,
            facing = record.facing,
            roles = normalizedRoles,
            animations = animations,
            effects = effects,
            legacySpineEffects = legacySpineEffects,
            soundIds = soundIds,
            videoRefs = videoRefs,
            charWorldScale = charWorldScale,
            bodyHeight = bodyHeight,
            bodyWidth = bodyWidth,
            onDispose = {
                bitmapsToRecycle.forEach { if (!it.isRecycled) it.recycle() }
                loadedSounds.forEach { audioEngine.unloadSound(it) }
            },
        )
    }

    fun parseRawSpineAtlasAndJson(
        spineJson: JSONObject,
        atlasText: String,
    ): Pair<LegacySpineData, List<String>>? {
        val animsJson = spineJson.optJSONObject("animations") ?: return null
        val (pageNames, atlasRegions) = SpineAtlas.parse(atlasText)
        val rg = LinkedHashMap(atlasRegions)

        val bonesArr = spineJson.optJSONArray("bones")
        val bones = mutableListOf<SpineBoneDef>()
        val bi = LinkedHashMap<String, Int>()
        if (bonesArr != null) {
            for (i in 0 until bonesArr.length()) {
                val b = bonesArr.optJSONObject(i) ?: continue
                val name = b.optString("name")
                bi[name] = bones.size
                bones.add(
                    SpineBoneDef(
                        name = name,
                        parent = b.optString("parent").takeIf { it.isNotBlank() },
                        x = b.optDouble("x", 0.0).toFloat(),
                        y = b.optDouble("y", 0.0).toFloat(),
                        rotation = b.optDouble("rotation", 0.0).toFloat(),
                        scaleX = b.optDouble("scaleX", 1.0).toFloat(),
                        scaleY = b.optDouble("scaleY", 1.0).toFloat(),
                        shearX = b.optDouble("shearX", 0.0).toFloat(),
                        shearY = b.optDouble("shearY", 0.0).toFloat(),
                    )
                )
            }
        }

        val slotsArr = spineJson.optJSONArray("slots")
        val slots = mutableListOf<SpineSlotDef>()
        if (slotsArr != null) {
            for (i in 0 until slotsArr.length()) {
                val s = slotsArr.optJSONObject(i) ?: continue
                slots.add(
                    SpineSlotDef(
                        name = s.optString("name"),
                        bone = s.optString("bone"),
                        attachment = s.optString("attachment").takeIf { it.isNotBlank() },
                        color = s.optString("color").takeIf { it.isNotBlank() },
                        blend = s.optString("blend").takeIf { it.isNotBlank() },
                    )
                )
            }
        }

        val sk = LinkedHashMap<String, MutableMap<String, SpineAttachmentDef>>()
        fun ingestSkinObj(attsObj: JSONObject?) {
            if (attsObj == null) return
            for (slotName in attsObj.keys()) {
                val slotAtts = attsObj.optJSONObject(slotName) ?: continue
                val map = sk.getOrPut(slotName) { LinkedHashMap() }
                for (attName in slotAtts.keys()) {
                    val a = slotAtts.optJSONObject(attName) ?: continue
                    map[attName] = SpineAttachmentDef(
                        path = a.optString("path").takeIf { it.isNotBlank() },
                        name = a.optString("name").takeIf { it.isNotBlank() },
                        x = a.optDouble("x", 0.0).toFloat(),
                        y = a.optDouble("y", 0.0).toFloat(),
                        rotation = a.optDouble("rotation", 0.0).toFloat(),
                        scaleX = a.optDouble("scaleX", 1.0).toFloat(),
                        scaleY = a.optDouble("scaleY", 1.0).toFloat(),
                        width = if (a.has("width")) a.optDouble("width").toFloat() else null,
                        height = if (a.has("height")) a.optDouble("height").toFloat() else null,
                        color = a.optString("color").takeIf { it.isNotBlank() },
                    )
                }
            }
        }

        val skinsAny = spineJson.opt("skins")
        if (skinsAny is JSONArray) {
            for (i in 0 until skinsAny.length()) {
                ingestSkinObj(skinsAny.optJSONObject(i)?.optJSONObject("attachments"))
            }
        } else if (skinsAny is JSONObject) {
            for (skinName in skinsAny.keys()) {
                ingestSkinObj(skinsAny.optJSONObject(skinName))
            }
        }

        fun parseKeyframes(arr: JSONArray?): List<SpineKeyframe> {
            if (arr == null) return emptyList()
            return (0 until arr.length()).mapNotNull { i ->
                val f = arr.optJSONObject(i) ?: return@mapNotNull null
                val curveVal = f.opt("curve")
                var curveType: String? = null
                var c1 = 0f; var c2 = 0f; var c3 = 1f; var c4 = 1f
                when (curveVal) {
                    is String -> if (curveVal == "stepped") curveType = "stepped" else {
                        curveType = "bezier"
                        c1 = curveVal.toFloatOrNull() ?: 0f
                    }
                    is Number -> {
                        curveType = "bezier"
                        c1 = curveVal.toFloat()
                        c2 = f.optDouble("c2", 0.0).toFloat()
                        c3 = f.optDouble("c3", 1.0).toFloat()
                        c4 = f.optDouble("c4", 1.0).toFloat()
                    }
                }
                val rgba = when {
                    f.has("color") -> EffectRenderer.parseHexRgba(f.optString("color"))
                    f.has("light") -> EffectRenderer.parseHexRgba(f.optString("light"))
                    else -> null
                }
                SpineKeyframe(
                    time = f.optDouble("time", 0.0).toFloat(),
                    curveType = curveType,
                    c1 = c1, c2 = c2, c3 = c3, c4 = c4,
                    x = if (f.has("x")) f.optDouble("x").toFloat() else null,
                    y = if (f.has("y")) f.optDouble("y").toFloat() else null,
                    angle = if (f.has("angle")) f.optDouble("angle").toFloat() else null,
                    name = if (f.has("name")) f.optString("name").takeIf { it.isNotBlank() } else null,
                    rgba = rgba,
                )
            }
        }

        val anims = LinkedHashMap<String, SpineAnimationDef>()
        val dur = LinkedHashMap<String, Float>()
        for (animName in animsJson.keys()) {
            val animData = animsJson.optJSONObject(animName) ?: continue
            var maxT = 0.45f
            val bonesMap = LinkedHashMap<String, SpineBoneTimeline>()
            animData.optJSONObject("bones")?.let { bObj ->
                for (bName in bObj.keys()) {
                    val tlObj = bObj.optJSONObject(bName) ?: continue
                    val tr = parseKeyframes(tlObj.optJSONArray("translate"))
                    val rot = parseKeyframes(tlObj.optJSONArray("rotate"))
                    val sc = parseKeyframes(tlObj.optJSONArray("scale"))
                    val sh = parseKeyframes(tlObj.optJSONArray("shear"))
                    listOf(tr, rot, sc, sh).forEach { list ->
                        list.lastOrNull()?.let { if (it.time > maxT) maxT = it.time }
                    }
                    bonesMap[bName] = SpineBoneTimeline(tr, rot, sc, sh)
                }
            }
            val slotsMap = LinkedHashMap<String, SpineSlotTimeline>()
            animData.optJSONObject("slots")?.let { sObj ->
                for (sName in sObj.keys()) {
                    val tlObj = sObj.optJSONObject(sName) ?: continue
                    val att = parseKeyframes(tlObj.optJSONArray("attachment"))
                    val col = parseKeyframes(tlObj.optJSONArray("color"))
                    val twoCol = parseKeyframes(tlObj.optJSONArray("twoColor"))
                    listOf(att, col, twoCol).forEach { list ->
                        list.lastOrNull()?.let { if (it.time > maxT) maxT = it.time }
                    }
                    slotsMap[sName] = SpineSlotTimeline(att, col, twoCol)
                }
            }
            anims[animName] = SpineAnimationDef(bonesMap, slotsMap)
            dur[animName] = maxT
        }

        val skelObj = spineJson.optJSONObject("skeleton")
        val skeletonX = skelObj?.optDouble("x", 0.0)?.toFloat() ?: 0f
        val skeletonWidth = skelObj?.optDouble("width", 0.0)?.toFloat() ?: 0f

        return LegacySpineData(
            bones = bones,
            bi = bi,
            slots = slots,
            sk = sk,
            rg = rg,
            anims = anims,
            dur = dur,
            pageFiles = pageNames,
            skeletonX = skeletonX,
            skeletonWidth = skeletonWidth,
        ) to pageNames
    }
}
