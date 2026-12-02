package com.example.sync

import android.content.Context
import com.example.BuildConfig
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
 * O manifesto (`manifest.json`) fica no mesmo release dos pacotes `<id>_v<versão>.zip`
 * e das miniaturas `<id>_v<versão>_miniatura.png`.
 *
 * Há dois canais: `ninjas` (produção) e `ninjas-dev` (testes). O app principal lê só
 * produção. O app de desenvolvimento (IS_DEV) lê os dois: o que estiver em `ninjas-dev`
 * substitui o mesmo ninja de produção, e o resto vem de produção. Sem a release de dev,
 * o app de desenvolvimento simplesmente mostra o catálogo de produção.
 */
object NinjaReleaseConfig {
    private const val RELEASES = "https://github.com/WanderlanLima/Shinobi/releases/download"
    const val CHANNEL_PROD = "ninjas"
    const val CHANNEL_DEV = "ninjas-dev"

    fun manifestUrl(channel: String): String = "$RELEASES/$channel/manifest.json"

    /** Canais lidos por este build, do de maior prioridade para o de menor. */
    val channels: List<String> =
        if (BuildConfig.IS_DEV) listOf(CHANNEL_DEV, CHANNEL_PROD) else listOf(CHANNEL_PROD)
}

data class RemoteNinja(
    val id: String,
    val name: String,
    val file: String,
    val url: String,
    val thumbUrl: String?,
    val version: Int,
    val size: Long,
    val sha256: String?,
    /** Release de onde o pacote vem: `ninjas` ou `ninjas-dev`. */
    val channel: String = NinjaReleaseConfig.CHANNEL_PROD,
) {
    /** Identifica o pacote instalado: a mesma versão em canais diferentes é outro pacote. */
    val revision: String get() = "$channel:$version"
    val isDev: Boolean get() = channel == NinjaReleaseConfig.CHANNEL_DEV
}

/** Resultado da verificação: quais ninjas estão pendentes, sem baixar nada. */
data class NinjaCheckResult(
    val pending: List<RemoteNinja>,
    /** Preenchido quando não foi possível nem ler o catálogo (ex.: sem internet). */
    val error: String? = null,
)

/** Andamento de uma instalação: qual ninja (1 de N), a mensagem e o progresso geral de 0 a 1. */
data class NinjaInstallProgress(
    val index: Int,
    val total: Int,
    val ninja: RemoteNinja,
    val message: String,
    val fraction: Float,
)

data class NinjaSyncResult(
    val updated: List<String>,
    val failed: List<String>,
    val upToDate: Int,
    /** Preenchido quando não foi possível nem ler o catálogo (ex.: sem internet). */
    val error: String? = null,
)

/**
 * Verifica o release e instala os ninjas que o jogador escolheu. Cada ninja é gravado uma vez
 * no aparelho (já processado pelo importador), então as próximas partidas leem os dados locais.
 * Downloads interrompidos são retomados com HTTP Range a partir do `.part`.
 */
class NinjaSync(
    context: Context,
    private val importer: NinjaImporter,
) {
    private val prefs = context.getSharedPreferences("ninja_sync", Context.MODE_PRIVATE)
    private val workDir = File(context.cacheDir, "ninja_download").apply { mkdirs() }
    private val thumbDir = File(context.cacheDir, "ninja_thumbs").apply { mkdirs() }

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    /** Lê o catálogo e devolve só os ninjas novos ou atualizados. Não baixa pacotes. */
    suspend fun check(): NinjaCheckResult = withContext(Dispatchers.IO) {
        try {
            val catalog = fetchCatalog()
            val installed = readInstalled()
            NinjaCheckResult(pending = catalog.filter { installed[it.id] != it.revision })
        } catch (e: Exception) {
            NinjaCheckResult(
                pending = emptyList(),
                error = "Não foi possível verificar os ninjas (${e.message ?: "sem conexão"}).",
            )
        }
    }

    /**
     * Baixa e instala os ninjas escolhidos, um por vez.
     * `onProgress` recebe a mensagem e o andamento geral de 0 a 1.
     */
    suspend fun install(
        ninjas: List<RemoteNinja>,
        onProgress: (NinjaInstallProgress) -> Unit,
    ): NinjaSyncResult = withContext(Dispatchers.IO) {
        val installed = readInstalled()
        val updated = mutableListOf<String>()
        val failed = mutableListOf<String>()
        val total = ninjas.size.coerceAtLeast(1)

        for ((index, ninja) in ninjas.withIndex()) {
            val base = index.toFloat() / total
            val slice = 1f / total
            fun report(message: String, fraction: Float) =
                onProgress(NinjaInstallProgress(index + 1, ninjas.size, ninja, message, fraction))
            try {
                report("Baixando ${ninja.name}", base)
                val zip = download(ninja) { pct ->
                    report("Baixando ${ninja.name}: $pct%", base + slice * 0.7f * pct / 100f)
                }
                report("Preparando ${ninja.name}...", base + slice * 0.8f)
                val (reports, _) = importer.importLocalFiles(listOf(zip)) { msg ->
                    report(msg, base + slice * 0.9f)
                }
                zip.delete()
                val report = reports.firstOrNull()
                if (report == null || !report.ok) {
                    throw IOException(report?.error ?: "pacote não reconhecido")
                }
                installed[ninja.id] = ninja.revision
                writeInstalled(installed)
                updated.add(ninja.name)
            } catch (e: Exception) {
                failed.add("${ninja.name}: ${e.message ?: "erro desconhecido"}")
            }
        }

        NinjaSyncResult(updated = updated, failed = failed, upToDate = 0)
    }

    /**
     * Miniatura do ninja (artes/08_avatar do pacote). Fica em cache por versão,
     * então só é baixada uma vez. Devolve null se não for possível obtê-la.
     */
    fun thumbFile(ninja: RemoteNinja): File? {
        val url = ninja.thumbUrl ?: return null
        val target = File(thumbDir, "${ninja.channel}_${ninja.id}_v${ninja.version}.png")
        if (target.exists() && target.length() > 0) return target
        return try {
            val request = Request.Builder().url(url).build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val bytes = response.body?.bytes() ?: return null
                val part = File(thumbDir, "${target.name}.part")
                part.writeBytes(bytes)
                part.renameTo(target)
            }
            target.takeIf { it.exists() && it.length() > 0 }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Junta os canais deste build. Um ninja aparece uma vez só, vindo do canal de maior
     * prioridade que o tenha. Um canal sem release (404) é ignorado; o de produção é obrigatório.
     */
    private fun fetchCatalog(): List<RemoteNinja> {
        val byId = LinkedHashMap<String, RemoteNinja>()
        for (channel in NinjaReleaseConfig.channels) {
            val required = channel == NinjaReleaseConfig.CHANNEL_PROD
            val entries = fetchChannel(channel, required) ?: continue
            for (ninja in entries) byId.putIfAbsent(ninja.id, ninja)
        }
        return byId.values.toList()
    }

    private fun fetchChannel(channel: String, required: Boolean): List<RemoteNinja>? {
        val manifestUrl = NinjaReleaseConfig.manifestUrl(channel)
        val request = Request.Builder()
            .url(manifestUrl)
            .header("Cache-Control", "no-cache")
            .build()
        client.newCall(request).execute().use { response ->
            if (response.code == 404 && !required) return null
            if (!response.isSuccessful) throw IOException("HTTP ${response.code} em $channel")
            val json = JSONObject(response.body?.string() ?: throw IOException("manifesto vazio"))
            val arr = json.optJSONArray("ninjas") ?: return emptyList()
            val base = manifestUrl.substringBeforeLast('/') + "/"
            return (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("id").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val file = o.optString("file").takeIf { it.isNotBlank() } ?: "$id.zip"
                RemoteNinja(
                    id = id,
                    name = o.optString("name").takeIf { it.isNotBlank() } ?: id,
                    file = file,
                    url = o.optString("url").takeIf { it.isNotBlank() } ?: (base + file),
                    thumbUrl = o.optString("thumb").takeIf { it.isNotBlank() }?.let { base + it },
                    version = o.optInt("version", 1),
                    size = o.optLong("size", 0L),
                    sha256 = o.optString("sha256").takeIf { it.isNotBlank() }?.lowercase(),
                    channel = channel,
                )
            }
        }
    }

    private fun download(ninja: RemoteNinja, onPercent: (Int) -> Unit): File {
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
                                onPercent(pct)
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

    /**
     * Pacote instalado de cada ninja, como "canal:versão". Instalações antigas só guardavam
     * a versão (sempre do canal de produção) e são lidas como "ninjas:<versão>".
     */
    private fun readInstalled(): MutableMap<String, String> {
        val map = mutableMapOf<String, String>()
        prefs.getString(KEY_INSTALLED, null)
            ?.let { raw -> runCatching { JSONObject(raw) }.getOrNull() }
            ?.let { json -> for (key in json.keys()) map[key] = json.optString(key) }
        if (map.isNotEmpty()) return map
        prefs.getString(KEY_INSTALLED_V1, null)
            ?.let { raw -> runCatching { JSONObject(raw) }.getOrNull() }
            ?.let { json ->
                for (key in json.keys()) {
                    map[key] = "${NinjaReleaseConfig.CHANNEL_PROD}:${json.optInt(key, 0)}"
                }
            }
        return map
    }

    private fun writeInstalled(map: Map<String, String>) {
        val json = JSONObject()
        map.forEach { (id, revision) -> json.put(id, revision) }
        prefs.edit().putString(KEY_INSTALLED, json.toString()).apply()
    }

    private companion object {
        const val KEY_INSTALLED = "installed_revisions_v2"
        const val KEY_INSTALLED_V1 = "installed_versions_v1"
    }
}
