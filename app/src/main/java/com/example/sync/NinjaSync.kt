package com.example.sync

import android.content.Context
import com.example.importer.NinjaImporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Catálogo de ninjas publicado pelo Studio em um GitHub Release.
 * O manifesto (`manifest.json`) fica no mesmo release dos pacotes `<id>_completo.zip`.
 */
object NinjaReleaseConfig {
    const val MANIFEST_URL =
        "https://github.com/WanderlanLima/Shinobi/releases/download/ninjas/manifest.json"
}

data class RemoteNinja(
    val id: String,
    val name: String,
    val file: String,
    val url: String,
    val version: Int,
    val size: Long,
    val sha256: String?,
)

data class NinjaSyncResult(
    val updated: List<String>,
    val failed: List<String>,
    val upToDate: Int,
    /** Preenchido quando não foi possível nem ler o catálogo (ex.: sem internet). */
    val error: String? = null,
)

/**
 * Baixa, confere e importa os ninjas do release. Cada ninja é gravado uma vez no aparelho
 * (já processado pelo importador), então as próximas partidas leem os dados locais.
 * Downloads interrompidos são retomados com HTTP Range a partir do `.part`.
 */
class NinjaSync(
    context: Context,
    private val importer: NinjaImporter,
) {
    private val prefs = context.getSharedPreferences("ninja_sync", Context.MODE_PRIVATE)
    private val workDir = File(context.cacheDir, "ninja_download").apply { mkdirs() }

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    suspend fun sync(onProgress: (String) -> Unit): NinjaSyncResult = withContext(Dispatchers.IO) {
        val catalog = try {
            fetchCatalog()
        } catch (e: Exception) {
            return@withContext NinjaSyncResult(
                updated = emptyList(),
                failed = emptyList(),
                upToDate = 0,
                error = "Não foi possível verificar os ninjas (${e.message ?: "sem conexão"}).",
            )
        }

        val installed = readInstalled()
        val pending = catalog.filter { installed[it.id] != it.version }
        val updated = mutableListOf<String>()
        val failed = mutableListOf<String>()

        for ((index, ninja) in pending.withIndex()) {
            try {
                onProgress("Baixando ${ninja.name} (${index + 1}/${pending.size})...")
                val zip = download(ninja, onProgress)
                onProgress("Preparando ${ninja.name}...")
                val (reports, _) = importer.importLocalFiles(listOf(zip)) { msg -> onProgress(msg) }
                zip.delete()
                val report = reports.firstOrNull()
                if (report == null || !report.ok) {
                    throw IOException(report?.error ?: "pacote não reconhecido")
                }
                installed[ninja.id] = ninja.version
                writeInstalled(installed)
                updated.add(ninja.name)
            } catch (e: Exception) {
                failed.add("${ninja.name}: ${e.message ?: "erro desconhecido"}")
            }
        }

        NinjaSyncResult(
            updated = updated,
            failed = failed,
            upToDate = catalog.size - pending.size,
        )
    }

    private fun fetchCatalog(): List<RemoteNinja> {
        val request = Request.Builder()
            .url(NinjaReleaseConfig.MANIFEST_URL)
            .header("Cache-Control", "no-cache")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val json = JSONObject(response.body?.string() ?: throw IOException("manifesto vazio"))
            val arr = json.optJSONArray("ninjas") ?: return emptyList()
            val base = NinjaReleaseConfig.MANIFEST_URL.substringBeforeLast('/') + "/"
            return (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("id").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val file = o.optString("file").takeIf { it.isNotBlank() } ?: "$id.zip"
                RemoteNinja(
                    id = id,
                    name = o.optString("name").takeIf { it.isNotBlank() } ?: id,
                    file = file,
                    url = o.optString("url").takeIf { it.isNotBlank() } ?: (base + file),
                    version = o.optInt("version", 1),
                    size = o.optLong("size", 0L),
                    sha256 = o.optString("sha256").takeIf { it.isNotBlank() }?.lowercase(),
                )
            }
        }
    }

    private fun download(ninja: RemoteNinja, onProgress: (String) -> Unit): File {
        val safeName = ninja.file.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val target = File(workDir, safeName)
        val part = File(workDir, "$safeName.part")

        var have = if (part.exists()) part.length() else 0L
        if (ninja.size > 0 && have >= ninja.size) {
            part.delete()
            have = 0L
        }

        val request = Request.Builder()
            .url(ninja.url)
            .apply { if (have > 0) header("Range", "bytes=$have-") }
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body ?: throw IOException("resposta vazia")
            // 206 = o servidor aceitou retomar; qualquer outra resposta recomeça do zero.
            val resumed = response.code == 206 && have > 0
            if (!resumed) have = 0L
            val total = if (ninja.size > 0) ninja.size else have + body.contentLength()

            var written = have
            var lastReported = -1
            FileOutputStream(part, resumed).use { out ->
                body.byteStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                        written += read
                        if (total > 0) {
                            val pct = ((written * 100) / total).toInt().coerceIn(0, 100)
                            if (pct != lastReported) {
                                lastReported = pct
                                onProgress("Baixando ${ninja.name}: $pct%")
                            }
                        }
                    }
                }
            }
        }

        if (ninja.size > 0 && part.length() != ninja.size) {
            throw IOException("download incompleto, tente novamente")
        }
        ninja.sha256?.let { expected ->
            if (sha256Of(part) != expected) {
                part.delete()
                throw IOException("arquivo corrompido (SHA-256 não confere)")
            }
        }
        if (target.exists()) target.delete()
        if (!part.renameTo(target)) throw IOException("não foi possível salvar o pacote")
        return target
    }

    private fun sha256Of(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun readInstalled(): MutableMap<String, Int> {
        val map = mutableMapOf<String, Int>()
        val raw = prefs.getString(KEY_INSTALLED, null) ?: return map
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return map
        for (key in json.keys()) map[key] = json.optInt(key, 0)
        return map
    }

    private fun writeInstalled(map: Map<String, Int>) {
        val json = JSONObject()
        map.forEach { (id, version) -> json.put(id, version) }
        prefs.edit().putString(KEY_INSTALLED, json.toString()).apply()
    }

    private companion object {
        const val KEY_INSTALLED = "installed_versions_v1"
    }
}
