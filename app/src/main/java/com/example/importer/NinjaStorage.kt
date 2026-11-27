package com.example.importer

import android.content.Context
import com.example.model.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class StoredImportedNinjaRecord(
    val id: String,
    val name: String,
    val source: NinjaSourceType,
    val facing: String,
    val roles: GameCharacterRoles,
    val rootDir: File,
    val manifestRelPath: String? = null,
    val combatRelPath: String? = null,
    val instructionsRelPath: String? = null,
    val previewFaceRel: String? = null,
    val previewArtRel: String? = null,
    val previewIcoRel: String? = null,
    val previewIdleSheetRel: String? = null,
    val previewIdleJsonRel: String? = null,
    val idleFallbackMeta: IdlePreviewMeta? = null,
    val warnings: List<String> = emptyList(),
    val importedAt: Long = 0L,
)

class NinjaStorage(private val context: Context) {

    private val prefs = context.getSharedPreferences("shinobi_artillery_prefs", Context.MODE_PRIVATE)
    private val baseDir: File
        get() = File(context.filesDir, "imported_ninjas").apply { mkdirs() }

    private val indexFile: File
        get() = File(baseDir, "imported_roster.json")

    fun getSavedRepoBaseUrl(): String = prefs.getString("repo_base_url", "") ?: ""

    fun setSavedRepoBaseUrl(url: String) {
        prefs.edit().putString("repo_base_url", url.trim()).apply()
    }

    fun getNinjaDir(ninjaId: String): File {
        val safe = ninjaId.replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
        return File(baseDir, safe).apply { mkdirs() }
    }

    @Synchronized
    fun listImportedNinjas(): List<StoredImportedNinjaRecord> {
        if (!indexFile.exists()) return emptyList()
        return try {
            val arr = JSONArray(indexFile.readText())
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("id").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val dir = File(baseDir, o.optString("dirName", id))
                if (!dir.exists()) return@mapNotNull null
                val rolesObj = o.optJSONObject("roles")
                val roles = GameCharacterRoles(
                    idle = rolesObj?.optString("idle")?.takeIf { it.isNotBlank() },
                    move = rolesObj?.optString("move")?.takeIf { it.isNotBlank() },
                    jump = rolesObj?.optString("jump")?.takeIf { it.isNotBlank() },
                    fall = rolesObj?.optString("fall")?.takeIf { it.isNotBlank() },
                    attack = rolesObj?.optString("attack")?.takeIf { it.isNotBlank() },
                    skills = rolesObj?.optJSONArray("skills")?.let { sa ->
                        (0 until sa.length()).map { sa.optString(it) }.filter { it.isNotBlank() }
                    }.orEmpty(),
                    ultimate = rolesObj?.optString("ultimate")?.takeIf { it.isNotBlank() },
                    chase = rolesObj?.optString("chase")?.takeIf { it.isNotBlank() },
                    hurt = rolesObj?.optString("hurt")?.takeIf { it.isNotBlank() },
                    fly = rolesObj?.optString("fly")?.takeIf { it.isNotBlank() },
                    die = rolesObj?.optString("die")?.takeIf { it.isNotBlank() },
                    win = rolesObj?.optString("win")?.takeIf { it.isNotBlank() },
                )
                val metaObj = o.optJSONObject("idleFallbackMeta")
                val idleFallback = metaObj?.let {
                    IdlePreviewMeta(
                        fw = it.optInt("fw", 160),
                        fh = it.optInt("fh", 160),
                        n = it.optInt("n", 1),
                        cols = it.optInt("cols", 1),
                        fps = it.optInt("fps", 24),
                        durationMs = it.optInt("durationMs", 1000),
                    )
                }
                val warningsArr = o.optJSONArray("warnings")
                val warnings = if (warningsArr != null) {
                    (0 until warningsArr.length()).map { warningsArr.optString(it) }
                } else emptyList()

                StoredImportedNinjaRecord(
                    id = id,
                    name = o.optString("name", id),
                    source = if (o.optString("source") == "IMPORTED_LEGACY") NinjaSourceType.IMPORTED_LEGACY else NinjaSourceType.IMPORTED_PHASER,
                    facing = o.optString("facing", "right"),
                    roles = roles,
                    rootDir = dir,
                    manifestRelPath = o.optString("manifestRelPath").takeIf { it.isNotBlank() },
                    combatRelPath = o.optString("combatRelPath").takeIf { it.isNotBlank() },
                    instructionsRelPath = o.optString("instructionsRelPath").takeIf { it.isNotBlank() },
                    previewFaceRel = o.optString("previewFaceRel").takeIf { it.isNotBlank() },
                    previewArtRel = o.optString("previewArtRel").takeIf { it.isNotBlank() },
                    previewIcoRel = o.optString("previewIcoRel").takeIf { it.isNotBlank() },
                    previewIdleSheetRel = o.optString("previewIdleSheetRel").takeIf { it.isNotBlank() },
                    previewIdleJsonRel = o.optString("previewIdleJsonRel").takeIf { it.isNotBlank() },
                    idleFallbackMeta = idleFallback,
                    warnings = warnings,
                    importedAt = o.optLong("importedAt", 0L),
                )
            }.sortedByDescending { it.importedAt }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun getImportedNinjaRecord(id: String): StoredImportedNinjaRecord? {
        return listImportedNinjas().firstOrNull { it.id == id }
    }

    @Synchronized
    fun saveImportedNinjaRecord(record: StoredImportedNinjaRecord) {
        val current = listImportedNinjas().filter { it.id != record.id } + record
        writeIndex(current)
    }

    @Synchronized
    fun deleteImportedNinja(id: String) {
        val current = listImportedNinjas()
        val target = current.firstOrNull { it.id == id }
        target?.rootDir?.deleteRecursively()
        writeIndex(current.filter { it.id != id })
    }

    private fun writeIndex(records: List<StoredImportedNinjaRecord>) {
        val arr = JSONArray()
        for (r in records) {
            val rolesObj = JSONObject().apply {
                put("idle", r.roles.idle ?: "")
                put("move", r.roles.move ?: "")
                put("jump", r.roles.jump ?: "")
                put("fall", r.roles.fall ?: "")
                put("attack", r.roles.attack ?: "")
                put("skills", JSONArray(r.roles.skills))
                put("ultimate", r.roles.ultimate ?: "")
                put("chase", r.roles.chase ?: "")
                put("hurt", r.roles.hurt ?: "")
                put("fly", r.roles.fly ?: "")
                put("die", r.roles.die ?: "")
                put("win", r.roles.win ?: "")
            }
            val obj = JSONObject().apply {
                put("id", r.id)
                put("name", r.name)
                put("source", r.source.name)
                put("facing", r.facing)
                put("dirName", r.rootDir.name)
                put("roles", rolesObj)
                put("manifestRelPath", r.manifestRelPath ?: "")
                put("combatRelPath", r.combatRelPath ?: "")
                put("instructionsRelPath", r.instructionsRelPath ?: "")
                put("previewFaceRel", r.previewFaceRel ?: "")
                put("previewArtRel", r.previewArtRel ?: "")
                put("previewIcoRel", r.previewIcoRel ?: "")
                put("previewIdleSheetRel", r.previewIdleSheetRel ?: "")
                put("previewIdleJsonRel", r.previewIdleJsonRel ?: "")
                put("warnings", JSONArray(r.warnings))
                put("importedAt", r.importedAt)
                r.idleFallbackMeta?.let { m ->
                    put(
                        "idleFallbackMeta",
                        JSONObject().apply {
                            put("fw", m.fw)
                            put("fh", m.fh)
                            put("n", m.n)
                            put("cols", m.cols)
                            put("fps", m.fps)
                            put("durationMs", m.durationMs)
                        }
                    )
                }
            }
            arr.put(obj)
        }
        indexFile.writeText(arr.toString())
    }
}
