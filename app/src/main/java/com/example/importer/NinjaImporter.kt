package com.example.importer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.example.engine.CombatParser
import com.example.engine.NinjaLoader
import com.example.engine.OversizedSheet
import com.example.engine.SpriteAnimator
import com.example.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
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

    /** Largura e altura de um PNG lidas do cabeçalho, sem decodificar a imagem. */
    private fun readPngSize(file: File): Pair<Int, Int>? = try {
        file.inputStream().use { ins ->
            val hdr = ByteArray(24)
            if (ins.read(hdr) != 24 || hdr[0] != 0x89.toByte() || hdr[1] != 0x50.toByte()) return@use null
            fun int32(at: Int) = ((hdr[at].toInt() and 0xFF) shl 24) or ((hdr[at + 1].toInt() and 0xFF) shl 16) or
                ((hdr[at + 2].toInt() and 0xFF) shl 8) or (hdr[at + 3].toInt() and 0xFF)
            int32(16) to int32(20)
        }
    } catch (_: Exception) {
        null
    }

    /** Sheets acima disto são reempacotados em páginas, não convertidos inteiros (cabem na memória do aparelho). */
    private val WEBP_WHOLE_MAX_PIXELS = 16_000_000L
    /** Lado das páginas do reempacotamento (igual ao PAGE_SIDE do OversizedSheet). */
    private val REPACK_PAGE_SIDE = 2048

    @Suppress("DEPRECATION")
    private fun writeWebp(bitmap: Bitmap, target: File): Boolean = try {
        val format = if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSLESS else Bitmap.CompressFormat.WEBP
        val ok = FileOutputStream(target).use { bitmap.compress(format, 100, it) }
        if (!ok) target.delete()
        ok
    } catch (_: Exception) {
        target.delete()
        false
    } catch (_: OutOfMemoryError) {
        target.delete()
        false
    }

    /**
     * Converte um `<anim>_spritesheet.png` em WebP sem perda. Quando o reempacotamento não se aplica,
     * o sheet inteiro é convertido (se couber). Devolve os nomes dos arquivos gerados, ou null para manter o PNG.
     * Reempacotado, o JSON passa a usar `textures` com um item por página.
     */
    private fun sheetToWebp(png: File, json: File, slug: String): List<String>? {
        val outDir = png.parentFile ?: return null
        val stem = png.name.dropLast(4)
        val originalJson = try { JSONObject(json.readText()) } catch (_: Exception) { return null }
        val parsed = try {
            SpriteAnimator.parseSpritesheetJson(originalJson, slug, "", listOf(png.name), 1f)
        } catch (_: Exception) {
            return null
        }

        // OversizedSheet reduz tudo se algum quadro não couber numa página de 2048 px: aqui isso não pode acontecer
        val fitsPage = parsed.cellWidth < REPACK_PAGE_SIDE && parsed.cellHeight < REPACK_PAGE_SIDE
        val repacked = if (fitsPage) OversizedSheet.load(png, parsed, Long.MAX_VALUE / 4) else null
        if (repacked != null) {
            val pageNames = repacked.pages.indices.map { "${stem}_p$it.webp" }
            repacked.pages.forEachIndexed { i, page ->
                if (!writeWebp(page.bitmap, File(outDir, pageNames[i]))) return null
            }
            val pageFrames = repacked.pages.indices.map { JSONArray() }
            repacked.frames.forEach { f ->
                val obj = JSONObject()
                obj.put("filename", f.filename)
                obj.put("frame", JSONObject().put("x", f.x).put("y", f.y).put("w", f.w).put("h", f.h))
                obj.put("rotated", false)
                obj.put("trimmed", f.trimmed)
                obj.put("spriteSourceSize", JSONObject()
                    .put("x", f.spriteSourceSize.x).put("y", f.spriteSourceSize.y)
                    .put("w", f.spriteSourceSize.w).put("h", f.spriteSourceSize.h))
                obj.put("sourceSize", JSONObject().put("w", f.sourceSize.w).put("h", f.sourceSize.h))
                f.pivotX?.let { px -> obj.put("pivot", JSONObject().put("x", px.toDouble()).put("y", (f.pivotY ?: 0f).toDouble())) }
                obj.put("duration", f.durationMs)
                pageFrames[f.pageIndex].put(obj)
            }
            val textures = JSONArray()
            pageNames.forEachIndexed { i, name ->
                textures.put(JSONObject().put("image", name).put("frames", pageFrames[i]))
            }
            val out = JSONObject()
            originalJson.optJSONObject("meta")?.let { out.put("meta", it) }
            originalJson.optJSONObject("animations")?.let { out.put("animations", it) }
            out.put("textures", textures)
            json.writeText(out.toString())
            png.delete()
            return pageNames
        }

        val size = readPngSize(png) ?: return null
        if (size.first.toLong() * size.second > WEBP_WHOLE_MAX_PIXELS) return null
        val bitmap = BitmapFactory.decodeFile(png.absolutePath) ?: return null
        val webpName = "$stem.webp"
        val ok = try { writeWebp(bitmap, File(outDir, webpName)) } finally { bitmap.recycle() }
        if (!ok) return null
        originalJson.optJSONObject("meta")?.put("image", webpName)
        json.writeText(originalJson.toString())
        png.delete()
        return listOf(webpName)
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

        // Sheets grandes podem ter sido reduzidos pelo Studio sem o arquivo declarar isso (meta.scale
        // continua "1"). Os frames/ trazem o tamanho nativo: a diferença vira worldToPixelScale,
        // para o ninja não sair menor na perseguição.
        for ((_, info) in animBuckets) {
            val rel = info.jsonRel ?: continue
            val nativeSize = info.frameRels.firstOrNull()?.second?.let { readPngSize(it) } ?: continue
            runCatching {
                val target = File(destDir, rel)
                val json = JSONObject(target.readText())
                val meta = json.optJSONObject("meta") ?: return@runCatching
                val grid = meta.optJSONObject("grid") ?: return@runCatching
                val cellW = grid.optInt("cellWidth", 0)
                val cellH = grid.optInt("cellHeight", 0)
                if (cellW <= 0 || cellH <= 0 || nativeSize.first <= 0 || nativeSize.second <= 0) return@runCatching
                val kW = cellW.toFloat() / nativeSize.first
                val kH = cellH.toFloat() / nativeSize.second
                if (kW >= 0.97f || kW < 0.05f || abs(kW - kH) > 0.03f) return@runCatching
                val anchor = meta.optJSONObject("anchor") ?: JSONObject().also { meta.put("anchor", it) }
                anchor.put("worldToPixelScale", anchor.optDouble("worldToPixelScale", 1.0) * kW)
                target.writeText(json.toString())
            }
        }

        // Sheets PNG viram WebP sem perda: menos bytes para ler e decodificar a cada batalha
        for ((folder, info) in animBuckets) {
            val rel = info.sheetRel ?: continue
            val jsonRel = info.jsonRel ?: continue
            if (!rel.lowercase().endsWith("_spritesheet.png")) continue
            val png = File(destDir, rel)
            val json = File(destDir, jsonRel)
            if (!png.exists() || !json.exists()) continue
            val names = sheetToWebp(png, json, folder) ?: continue
            val parent = rel.substringBeforeLast('/', "")
            val newRels = names.map { if (parent.isEmpty()) it else "$parent/$it" }
            savedRels.remove(rel)
            savedRels.addAll(newRels)
            info.sheetRel = newRels.first()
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
