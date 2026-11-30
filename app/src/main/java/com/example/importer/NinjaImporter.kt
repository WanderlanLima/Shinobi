package com.example.importer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.example.engine.CombatParser
import com.example.engine.FrameSourceRebuilder
import com.example.engine.NinjaLoader
import com.example.engine.SpriteAnimator
import com.example.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

class NinjaImporter(
    private val context: Context,
    private val storage: NinjaStorage,
    private val loader: NinjaLoader,
) {
    private fun queryDisplayName(uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return c.getString(idx) ?: "arquivo"
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "arquivo"
    }

    suspend fun importDocumentUris(
        uris: List<Uri>,
        onProgress: (String) -> Unit,
    ): Pair<List<ImportReportItem>, List<String>> = withContext(Dispatchers.IO) {
        val sources = uris.map { uri ->
            ImportSource(queryDisplayName(uri)) { context.contentResolver.openInputStream(uri) }
        }
        importSources(sources, onProgress)
    }

    private fun importSources(
        sources: List<ImportSource>,
        onProgress: (String) -> Unit,
    ): Pair<List<ImportReportItem>, List<String>> {
        val results = mutableListOf<ImportReportItem>()
        val tempStage = File(context.cacheDir, "ninja_import_${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            val expander = ArchiveExpander(tempStage, onProgress)
            expander.expand(sources)
            expander.errors.forEach { (path, message) ->
                results.add(
                    ImportReportItem(path, path.substringAfterLast('/'), "shinobi-phaser-v1", 0, 0, 0, 0, emptyList(), false, message)
                )
            }
            processExtractedTree(expander.files, onProgress, results)
            return results to expander.warnings
        } finally {
            tempStage.deleteRecursively()
        }
    }

    suspend fun importFolderTree(
        treeUri: Uri,
        onProgress: (String) -> Unit,
    ): Pair<List<ImportReportItem>, List<String>> = withContext(Dispatchers.IO) {
        try {
            onProgress("Lendo pasta selecionada...")
            val sources = mutableListOf<ImportSource>()
            fun walkDir(docId: String, relPrefix: String) {
                val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
                val projection = arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                )
                context.contentResolver.query(childrenUri, projection, null, null, null)?.use { c ->
                    val idCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    while (c.moveToNext()) {
                        val childId = c.getString(idCol)
                        val name = c.getString(nameCol) ?: continue
                        val mime = c.getString(mimeCol) ?: ""
                        val rel = if (relPrefix.isEmpty()) name else "$relPrefix/$name"
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            walkDir(childId, rel)
                        } else if (!rel.endsWith(".gif", ignoreCase = true)) {
                            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                            sources.add(ImportSource(rel) { context.contentResolver.openInputStream(docUri) })
                        }
                    }
                }
            }
            walkDir(DocumentsContract.getTreeDocumentId(treeUri), "")
            // ZIPs e partes divididas encontrados na pasta são extraídos antes da busca.
            importSources(sources, onProgress)
        } catch (e: Exception) {
            listOf(
                ImportReportItem("folder", "Pasta", "shinobi-phaser-v1", 0, 0, 0, 0, emptyList(), false, e.message ?: "Erro ao ler pasta")
            ) to emptyList()
        }
    }

    private fun processExtractedTree(
        virtualPaths: Map<String, File>,
        onProgress: (String) -> Unit,
        results: MutableList<ImportReportItem>,
    ) {
        val phaserRoots = linkedSetOf<String>()
        for (p in virtualPaths.keys) {
            if (p == "character.json" || p.endsWith("/character.json")) {
                phaserRoots.add(p.removeSuffix("character.json").trimEnd('/'))
            }
        }
        // Arquivos de um ninja que esteja numa subpasta de outro não pertencem ao de cima.
        fun ownFiles(root: String, roots: Set<String>): Map<String, File> {
            val others = roots.filter { it != root && it.isNotEmpty() && (root.isEmpty() || it.startsWith("$root/")) }
            return virtualPaths.filterKeys { path -> others.none { path.startsWith("$it/") } }
        }

        for (root in phaserRoots) {
            try {
                results.add(importPhaserCharacter(root, ownFiles(root, phaserRoots), onProgress))
            } catch (e: Exception) {
                results.add(ImportReportItem(root.ifBlank { "character" }, root.ifBlank { "Ninja" }, "shinobi-phaser-v1", 0, 0, 0, 0, emptyList(), false, e.message ?: "Erro"))
            }
        }

        val legacyRoots = linkedSetOf<String>()
        for (p in virtualPaths.keys) {
            val suffix = when {
                p == "animacoes_instrucoes.json" || p.endsWith("/animacoes_instrucoes.json") -> "animacoes_instrucoes.json"
                p == "combate_e_habilidades.json" || p.endsWith("/combate_e_habilidades.json") -> "combate_e_habilidades.json"
                else -> null
            } ?: continue
            val root = p.removeSuffix(suffix).trimEnd('/')
            if (!phaserRoots.contains(root)) legacyRoots.add(root)
        }
        for (root in legacyRoots) {
            try {
                results.add(importLegacyCharacter(root, ownFiles(root, phaserRoots + legacyRoots), onProgress))
            } catch (e: Exception) {
                results.add(ImportReportItem(root.ifBlank { "legado" }, root.ifBlank { "Pacote Legado" }, "completo-legado", 0, 0, 0, 0, emptyList(), false, e.message ?: "Erro"))
            }
        }

        if (results.isEmpty()) {
            results.add(
                ImportReportItem(
                    "unknown",
                    "Pacote selecionado",
                    "shinobi-phaser-v1",
                    0, 0, 0, 0,
                    emptyList(),
                    false,
                    "Nenhum character.json (shinobi-phaser-v1) ou pacote *_completo.zip válido foi encontrado nos arquivos selecionados. " +
                        describeFound(virtualPaths.keys),
                )
            )
        }
    }

    /** Diagnóstico mostrado quando nada importável é encontrado. */
    private fun describeFound(paths: Collection<String>): String {
        if (paths.isEmpty()) return "Nenhum arquivo foi lido."
        val sample = paths.take(6).joinToString(", ")
        return "Arquivos lidos: ${paths.size} (ex.: $sample)."
    }

    private fun generateAutoFaceFile(sheetFile: File, destFile: File, frame0Rect: IntRectData?): Boolean {
        return try {
            val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
            val sheet = BitmapFactory.decodeFile(sheetFile.absolutePath, opts) ?: return false
            val fx = (frame0Rect?.x ?: 0).coerceIn(0, max(0, sheet.width - 1))
            val fy = (frame0Rect?.y ?: 0).coerceIn(0, max(0, sheet.height - 1))
            val fw = (frame0Rect?.w ?: sheet.width).coerceIn(1, sheet.width - fx)
            val fh = (frame0Rect?.h ?: sheet.height).coerceIn(1, sheet.height - fy)
            val frameBmp = Bitmap.createBitmap(sheet, fx, fy, fw, fh)
            sheet.recycle()

            val pixels = IntArray(fw * fh)
            frameBmp.getPixels(pixels, 0, fw, 0, 0, fw, fh)
            var y0 = -1
            var y1 = fh - 1
            for (y in 0 until fh) {
                for (x in 0 until fw) {
                    if (((pixels[y * fw + x] ushr 24) and 0xFF) > 35) {
                        if (y0 < 0) y0 = y
                        y1 = y
                        break
                    }
                }
            }
            if (y0 < 0) y0 = 0
            val bodyH = max(24, y1 - y0)
            val bandA = (y0 + bodyH * 0.05f).toInt()
            val bandB = minOf(fh, ceil(y0 + bodyH * 0.28f).toInt())
            var sumX = 0f
            var cnt = 0
            for (y in bandA until bandB) {
                for (x in 0 until fw) {
                    if (((pixels[y * fw + x] ushr 24) and 0xFF) > 35) {
                        sumX += x
                        cnt++
                    }
                }
            }
            val cx = if (cnt > 0) sumX / cnt else fw / 2f
            val cropSize = max(36f, bodyH * 0.34f).roundToInt()
            val sx = (cx - cropSize / 2f).roundToInt().coerceIn(0, max(0, fw - cropSize))
            val sy = max(0f, y0 + bodyH * 0.02f).roundToInt().coerceIn(0, max(0, fh - cropSize))
            val cw = minOf(cropSize, fw - sx)
            val ch = minOf(cropSize, fh - sy)

            val out = Bitmap.createBitmap(156, 156, Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            c.drawBitmap(
                frameBmp,
                android.graphics.Rect(sx, sy, sx + cw, sy + ch),
                android.graphics.Rect(0, 0, 156, 156),
                null,
            )
            frameBmp.recycle()
            destFile.parentFile?.mkdirs()
            FileOutputStream(destFile).use { fos ->
                out.compress(Bitmap.CompressFormat.WEBP_LOSSY, 88, fos)
            }
            out.recycle()
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun importPhaserCharacter(
        charRoot: String,
        virtualPaths: Map<String, File>,
        onProgress: (String) -> Unit,
    ): ImportReportItem {
        val prefix = if (charRoot.isNotEmpty()) "${charRoot.trimEnd('/')}/" else ""
        val manifestFile = virtualPaths["${prefix}character.json"]
            ?: throw IllegalStateException("character.json não encontrado")
        val manifestJson = JSONObject(manifestFile.readText())
        val manifest = loader.parseManifest(manifestJson)
        if (manifest.schemaVersion != "shinobi-phaser-v1") {
            throw IllegalStateException("Schema não suportado: ${manifest.schemaVersion}")
        }
        val ninjaId = manifest.id.ifBlank { CombatParser.toGameSlug(manifest.name, "ninja") }
        val warnings = mutableListOf<String>()
        onProgress("Importando ${manifest.name} (shinobi-phaser-v1)...")

        val destDir = storage.getNinjaDir(ninjaId)
        destDir.deleteRecursively()
        destDir.mkdirs()

        val relFiles = mutableListOf<String>()
        for ((fullPath, srcFile) in virtualPaths) {
            if (!fullPath.startsWith(prefix)) continue
            val rel = fullPath.removePrefix(prefix)
            if (rel.isBlank() || rel.endsWith("/") || rel.endsWith(".gif", ignoreCase = true)) continue
            val dst = File(destDir, rel)
            dst.parentFile?.mkdirs()
            srcFile.copyTo(dst, overwrite = true)
            relFiles.add(rel)
        }

        val combatRel = relFiles.firstOrNull { it.equals("combate_e_habilidades.json", ignoreCase = true) }
        val combatJson = combatRel?.let {
            try {
                loader.parseRawCombatJson(JSONObject(File(destDir, it).readText()))
            } catch (_: Exception) {
                warnings.add("combate_e_habilidades.json inválido; usando perfil padrão.")
                null
            }
        } ?: run {
            warnings.add("Sem combate_e_habilidades.json; combos derivados com valores padrão.")
            null
        }
        val insRel = relFiles.firstOrNull { it.equals("animacoes_instrucoes.json", ignoreCase = true) }

        fun findRel(re: Regex) = relFiles.firstOrNull { re.containsMatchIn(it.lowercase()) }
        var faceRel = findRel(Regex("^(artes/.*08_avatar|avatar|face|portrait).*\\.(png|webp|jpg|jpeg)$"))
        val artRel = findRel(Regex("^(artes/.*01_arte_completa|artes/.*02_meio_corpo|art|full).*\\.(png|webp|jpg|jpeg)$"))
        val icoRel = findRel(Regex("^(icones_skills/.*(unique|esoter|ogi|03_)|ico|icon).*\\.(png|webp|jpg|jpeg)$"))

        val idleSlug = manifest.roles.idle ?: manifest.animations.firstOrNull()?.slug ?: "idle"
        val idleAnimEntry = manifest.animations.firstOrNull { it.slug == idleSlug } ?: manifest.animations.firstOrNull()
        val idleJsonRel = idleAnimEntry?.jsonFile
        val idleSheetRel = idleAnimEntry?.imageFiles?.firstOrNull()

        if (faceRel == null && idleSheetRel != null) {
            val sheetFile = File(destDir, idleSheetRel)
            if (sheetFile.exists()) {
                var frame0: IntRectData? = null
                if (idleJsonRel != null) {
                    val jf = File(destDir, idleJsonRel)
                    if (jf.exists()) {
                        try {
                            val parsed = SpriteAnimator.parseSpritesheetJson(JSONObject(jf.readText()), idleSlug, "anims", idleAnimEntry.imageFiles)
                            parsed.frames.firstOrNull()?.let { f -> frame0 = IntRectData(f.x, f.y, f.w, f.h) }
                        } catch (_: Exception) {
                        }
                    }
                }
                val autoRel = "_generated/face.webp"
                if (generateAutoFaceFile(sheetFile, File(destDir, autoRel), frame0)) {
                    faceRel = autoRel
                }
            }
        }

        val animSlugs = manifest.animations.map { it.slug }
        val roles = CombatParser.normalizeCharacterRoles(manifest.roles, animSlugs)
        for (a in manifest.animations) {
            for (img in a.imageFiles) {
                if (!File(destDir, img).exists()) {
                    warnings.add("Página de textura ausente: $img (selecione todos os ZIPs divididos juntos).")
                }
            }
        }

        val displayName = combatJson?.displayName ?: manifest.name.ifBlank { ninjaId }
        CombatParser.buildDynamicCombatKit(combatJson, roles, displayName, availableAnims = animSlugs)

        storage.saveImportedNinjaRecord(
            StoredImportedNinjaRecord(
                id = ninjaId,
                name = displayName,
                source = NinjaSourceType.IMPORTED_PHASER,
                facing = if (manifest.facing == "left") "left" else "right",
                roles = roles,
                rootDir = destDir,
                manifestRelPath = "character.json",
                combatRelPath = combatRel,
                instructionsRelPath = insRel,
                previewFaceRel = faceRel,
                previewArtRel = artRel,
                previewIcoRel = icoRel,
                previewIdleSheetRel = idleSheetRel,
                previewIdleJsonRel = idleJsonRel,
                warnings = warnings,
                importedAt = System.currentTimeMillis(),
            )
        )

        return ImportReportItem(
            id = ninjaId,
            name = displayName,
            format = "shinobi-phaser-v1",
            animCount = manifest.animations.size,
            effectCount = manifest.effects.size,
            audioCount = manifest.audio.size,
            videoCount = manifest.videos.size,
            warnings = warnings,
            ok = true,
        )
    }

    private fun importLegacyCharacter(
        rootPrefix: String,
        virtualPaths: Map<String, File>,
        onProgress: (String) -> Unit,
    ): ImportReportItem {
        val prefix = if (rootPrefix.isNotEmpty()) "${rootPrefix.trimEnd('/')}/" else ""
        val insSrc = virtualPaths["${prefix}animacoes_instrucoes.json"]
        val cmbSrc = virtualPaths["${prefix}combate_e_habilidades.json"]
        if (insSrc == null && cmbSrc == null) {
            throw IllegalStateException("Faltam animacoes_instrucoes.json e combate_e_habilidades.json no pacote legado.")
        }
        val insJson = insSrc?.let { JSONObject(it.readText()) }
        val combatJson = cmbSrc?.let { loader.parseRawCombatJson(JSONObject(it.readText())) }
        val rawId = combatJson?.characterId ?: insJson?.optString("characterId")?.takeIf { it.isNotBlank() }
            ?: CombatParser.toGameSlug(combatJson?.displayName ?: "ninja_legado")
        val ninjaId = CombatParser.toGameSlug(rawId, "ninja")
        val ninjaName = combatJson?.displayName ?: insJson?.optString("displayName")?.takeIf { it.isNotBlank() } ?: rawId
        val warnings = mutableListOf<String>()
        onProgress("Importando $ninjaName (pacote completo legado)...")

        val destDir = storage.getNinjaDir(ninjaId)
        destDir.deleteRecursively()
        destDir.mkdirs()

        insSrc?.copyTo(File(destDir, "animacoes_instrucoes.json"), overwrite = true)
        cmbSrc?.copyTo(File(destDir, "combate_e_habilidades.json"), overwrite = true)

        class LegacyAnimBucket(var sheetRel: String? = null, var jsonRel: String? = null, val frameRels: MutableList<Pair<String, File>> = mutableListOf())
        val animBuckets = LinkedHashMap<String, LegacyAnimBucket>()
        var audioCount = 0
        var videoCount = 0
        var effectCount = 0
        val savedRels = mutableListOf<String>()

        for ((fullPath, srcFile) in virtualPaths) {
            if (!fullPath.startsWith(prefix)) continue
            val rel = fullPath.removePrefix(prefix)
            if (rel.isBlank() || rel.endsWith("/")) continue
            val low = rel.lowercase()

            val animMatch = Regex("^animacoes/([^/]+)/(.+)$", RegexOption.IGNORE_CASE).find(rel)
            if (animMatch != null) {
                val folder = animMatch.groupValues[1]
                val sub = animMatch.groupValues[2]
                val bucket = animBuckets.getOrPut(folder) { LegacyAnimBucket() }
                if (sub.lowercase().endsWith("_spritesheet.png")) {
                    bucket.sheetRel = rel
                    srcFile.copyTo(File(destDir, rel).apply { parentFile?.mkdirs() }, overwrite = true)
                    savedRels.add(rel)
                } else if (Regex("_spritesheet_p\\d+\\.png$", RegexOption.IGNORE_CASE).containsMatchIn(sub)) {
                    // sheet dividido em páginas: a primeira vira a referência do pacote
                    if (bucket.sheetRel == null) bucket.sheetRel = rel
                    srcFile.copyTo(File(destDir, rel).apply { parentFile?.mkdirs() }, overwrite = true)
                    savedRels.add(rel)
                } else if (sub.lowercase().endsWith("_spritesheet.json")) {
                    bucket.jsonRel = rel
                    srcFile.copyTo(File(destDir, rel).apply { parentFile?.mkdirs() }, overwrite = true)
                    savedRels.add(rel)
                } else if (Regex("^frames/.+\\.png$", RegexOption.IGNORE_CASE).containsMatchIn(sub)) {
                    bucket.frameRels.add(rel to srcFile)
                }
                continue
            }

            if (low.startsWith("particulas/") && (low.endsWith(".png") || low.endsWith(".webp") || low.endsWith(".json") || low.endsWith(".atlas"))) {
                srcFile.copyTo(File(destDir, rel).apply { parentFile?.mkdirs() }, overwrite = true)
                savedRels.add(rel)
                if (low.endsWith(".json")) effectCount++
                continue
            }

            if ((low.startsWith("sons/") || low.startsWith("audios/") || low.startsWith("audio/")) && Regex("\\.(mp3|ogg|wav)$").containsMatchIn(low)) {
                srcFile.copyTo(File(destDir, rel).apply { parentFile?.mkdirs() }, overwrite = true)
                savedRels.add(rel)
                audioCount++
                continue
            }

            if ((low.startsWith("videos/") || low.startsWith("video/")) && Regex("\\.(mp4|webm)$").containsMatchIn(low)) {
                srcFile.copyTo(File(destDir, rel).apply { parentFile?.mkdirs() }, overwrite = true)
                savedRels.add(rel)
                videoCount++
                continue
            }

            if ((low.startsWith("artes/") || low.startsWith("icones_skills/")) && Regex("\\.(png|webp|jpg|jpeg)$").containsMatchIn(low)) {
                srcFile.copyTo(File(destDir, rel).apply { parentFile?.mkdirs() }, overwrite = true)
                savedRels.add(rel)
            }
        }

        for ((folder, info) in animBuckets) {
            if (info.sheetRel == null && info.frameRels.isNotEmpty()) {
                info.frameRels.sortBy { it.first }
                val f0 = info.frameRels.first().second
                val synthRel = "animacoes/$folder/${folder}_spritesheet.png"
                f0.copyTo(File(destDir, synthRel).apply { parentFile?.mkdirs() }, overwrite = true)
                savedRels.add(synthRel)
                info.sheetRel = synthRel
                warnings.add("Animação \"$folder\" sem spritesheet completo (usando frame inicial).")
            }
        }

        // Sheets grandes chegam reduzidos pelo Studio sem o JSON declarar (meta.scale "1"): o ninja
        // ficava menor na perseguição. Os frames/ nativos dão a escala exata e a resolução cheia.
        for ((folder, info) in animBuckets) {
            val rel = info.sheetRel ?: continue
            val jsonRel = info.jsonRel ?: continue
            if (info.frameRels.isEmpty() || !rel.lowercase().endsWith("_spritesheet.png")) continue
            onProgress("Restaurando resolução de \"$folder\" ($ninjaName)...")
            val outcome = FrameSourceRebuilder.process(
                sheet = File(destDir, rel),
                json = File(destDir, jsonRel),
                frameFiles = info.frameRels.map { it.second },
                slug = folder,
            )
            if (outcome is FrameSourceRebuilder.Outcome.Rebuilt) {
                val parent = rel.substringBeforeLast('/', "")
                val newRels = outcome.pageNames.map { if (parent.isEmpty()) it else "$parent/$it" }
                savedRels.remove(rel)
                savedRels.addAll(newRels)
                info.sheetRel = newRels.first()
            }
        }

        val animNames = animBuckets.filter { it.value.sheetRel != null }.keys.toList()
        if (animNames.isEmpty()) {
            throw IllegalStateException("Nenhuma animação válida encontrada em animacoes/ no pacote legado.")
        }

        val roles = CombatParser.normalizeCharacterRoles(null, animNames)
        val idleFolder = roles.idle ?: animNames.first()
        val idleInfo = animBuckets[idleFolder]

        fun findRel(re: Regex) = savedRels.firstOrNull { re.containsMatchIn(it.lowercase()) }
        var faceRel = findRel(Regex("^artes/08_avatar|^artes/.*avatar|^artes/03_retrato"))
        val artRel = findRel(Regex("^artes/01_arte_completa|^artes/02_meio_corpo"))
        val icoRel = findRel(Regex("^icones_skills/.*(03_|unique|esoter|ogi)|^icones_skills/"))

        var idleFallback: IdlePreviewMeta? = null
        if (idleInfo?.sheetRel != null) {
            val sheetFile = File(destDir, idleInfo.sheetRel!!)
            if (sheetFile.exists()) {
                var frame0: IntRectData? = null
                if (idleInfo.jsonRel != null) {
                    val jf = File(destDir, idleInfo.jsonRel!!)
                    if (jf.exists()) {
                        try {
                            val parsed = SpriteAnimator.parseSpritesheetJson(JSONObject(jf.readText()), idleFolder, "animacoes/$idleFolder", listOf(idleInfo.sheetRel!!))
                            parsed.frames.firstOrNull()?.let { f -> frame0 = IntRectData(f.x, f.y, f.w, f.h) }
                            idleFallback = IdlePreviewMeta(
                                fw = parsed.cellWidth,
                                fh = parsed.cellHeight,
                                n = parsed.frameCount,
                                cols = max(1, ceil(sqrt(parsed.frameCount.toDouble())).toInt()),
                                fps = parsed.fps,
                                durationMs = parsed.durationMs,
                            )
                        } catch (_: Exception) {
                        }
                    }
                }
                if (faceRel == null) {
                    val autoRel = "_generated/face.webp"
                    if (generateAutoFaceFile(sheetFile, File(destDir, autoRel), frame0)) {
                        faceRel = autoRel
                    }
                }
            }
        }

        if (effectCount == 0) warnings.add("Sem efeitos pré-renderizados em particulas/.")
        CombatParser.buildDynamicCombatKit(combatJson, roles, ninjaName, availableAnims = animNames)

        storage.saveImportedNinjaRecord(
            StoredImportedNinjaRecord(
                id = ninjaId,
                name = ninjaName,
                source = NinjaSourceType.IMPORTED_LEGACY,
                facing = "right",
                roles = roles,
                rootDir = destDir,
                combatRelPath = if (cmbSrc != null) "combate_e_habilidades.json" else null,
                instructionsRelPath = if (insSrc != null) "animacoes_instrucoes.json" else null,
                previewFaceRel = faceRel,
                previewArtRel = artRel,
                previewIcoRel = icoRel,
                previewIdleSheetRel = idleInfo?.sheetRel,
                previewIdleJsonRel = idleInfo?.jsonRel,
                idleFallbackMeta = idleFallback,
                warnings = warnings,
                importedAt = System.currentTimeMillis(),
            )
        )

        return ImportReportItem(
            id = ninjaId,
            name = ninjaName,
            format = "completo-legado",
            animCount = animNames.size,
            effectCount = effectCount,
            audioCount = audioCount,
            videoCount = videoCount,
            warnings = warnings,
            ok = true,
        )
    }
}
