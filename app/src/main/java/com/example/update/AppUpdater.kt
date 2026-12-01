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
     * O app de desenvolvimento (IS_DEV) não se atualiza pelas releases: senão ofereceria
     * instalar o APK principal ao lado dele.
     */
    private fun installedSha(): String? =
        if (BuildConfig.IS_DEV) null
        else BuildConfig.BUILD_SHA.takeIf { it != "dev" && it.length >= 7 }?.take(7)

    /** Devolve a atualização, ou null se estiver em dia, sem release ou sem rede. */
    suspend fun checkForUpdate(): UpdateInfo? = withContext(Dispatchers.IO) {
        val current = installedSha() ?: return@withContext null
        val request = Request.Builder()
            .url("https://api.github.com/repos/$REPO/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@withContext null
            val json = JSONObject(response.body?.string() ?: return@withContext null)
            val sha = json.optString("tag_name").removePrefix("apk-")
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
