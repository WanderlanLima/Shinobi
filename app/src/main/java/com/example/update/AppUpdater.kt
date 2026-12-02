package com.example.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/** Uma release mais nova que o build instalado. */
data class UpdateInfo(val sha: String, val apkUrl: String, val apkName: String)

/**
 * Verifica a última release do GitHub, baixa o APK e entrega ao instalador do Android.
 * O Android sempre pede a confirmação do usuário na tela de instalação.
 */
object AppUpdater {
    private const val REPO = "WanderlanLima/Shinobi"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    /**
     * SHA curto do build instalado, ou null em builds locais (sem CI).
     * O canal fica separado por tipo de build: o app estável só vê as releases "apk-" marcadas
     * como última release; o app de desenvolvimento (IS_DEV) só vê as pré-releases "dev-".
     * Assim uma release de dev nunca é oferecida ao app principal, e vice-versa.
     */
    private fun installedSha(): String? =
        BuildConfig.BUILD_SHA.takeIf { it != "dev" && it.length >= 7 }?.take(7)

    private fun tagPrefix(): String = if (BuildConfig.IS_DEV) "dev-" else "apk-"

    private fun releasesUrl(): String =
        if (BuildConfig.IS_DEV) "https://api.github.com/repos/$REPO/releases?per_page=30"
        else "https://api.github.com/repos/$REPO/releases/latest"

    /**
     * Escolhe a release do canal: a mais nova com a tag do canal (e pré-release, no caso de dev).
     * A API do GitHub não devolve a lista em ordem cronológica garantida, então a mais nova é a
     * de maior published_at (data ISO-8601 em UTC, comparável como texto).
     */
    private fun pickRelease(body: String): JSONObject? {
        if (!BuildConfig.IS_DEV) return JSONObject(body)
        val list = JSONArray(body)
        var best: JSONObject? = null
        for (i in 0 until list.length()) {
            val release = list.getJSONObject(i)
            if (!release.optBoolean("prerelease") ||
                !release.optString("tag_name").startsWith(tagPrefix())
            ) continue
            if (best == null ||
                release.optString("published_at") > best.optString("published_at")
            ) best = release
        }
        return best
    }

    /** Devolve a atualização, ou null se estiver em dia, sem release ou sem rede. */
    suspend fun checkForUpdate(): UpdateInfo? = withContext(Dispatchers.IO) {
        val current = installedSha() ?: return@withContext null
        val request = Request.Builder()
            .url(releasesUrl())
            .header("Accept", "application/vnd.github+json")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@withContext null
            val json = pickRelease(response.body?.string() ?: return@withContext null)
                ?: return@withContext null
            val sha = json.optString("tag_name").removePrefix(tagPrefix())
            if (sha.length < 7 || sha.take(7) == current) return@withContext null
            val assets = json.optJSONArray("assets") ?: return@withContext null
            for (i in 0 until assets.length()) {
                val asset = assets.getJSONObject(i)
                val name = asset.optString("name")
                if (name.endsWith(".apk")) {
                    return@withContext UpdateInfo(
                        sha = sha.take(7),
                        apkUrl = asset.getString("browser_download_url"),
                        apkName = name,
                    )
                }
            }
            null
        }
    }

    /** Baixa o APK para o cache do app. [onProgress] recebe de 0 a 1, ou fica sem valor se o tamanho for desconhecido. */
    suspend fun download(info: UpdateInfo, context: Context, onProgress: (Float) -> Unit): File =
        withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val target = File(dir, info.apkName)
            val request = Request.Builder().url(info.apkUrl).build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) error("download falhou (HTTP ${response.code})")
                val body = response.body ?: error("resposta vazia")
                val total = body.contentLength()
                body.byteStream().use { input ->
                    target.outputStream().use { out ->
                        val buffer = ByteArray(64 * 1024)
                        var read = 0L
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            read += n
                            if (total > 0) onProgress(read.toFloat() / total)
                        }
                    }
                }
            }
            target
        }

    /**
     * Abre o instalador do Android com o APK. Devolve false quando antes é preciso permitir
     * "instalar apps desconhecidos" para o jogo; nesse caso abre a tela de permissão.
     */
    fun install(context: Context, apk: File): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            val settings = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(settings)
            return false
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
        val install = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(install)
        return true
    }
}
