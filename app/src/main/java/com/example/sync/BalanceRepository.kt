package com.example.sync

import android.content.Context
import android.util.Log
import com.example.BuildConfig
import com.example.engine.rules.BalanceStore
import com.example.engine.rules.BalanceTable
import com.example.engine.rules.BalanceTableException
import com.example.engine.rules.BalanceTableParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Baixa a tabela de equilíbrio do repositório do jogo e a mantém no aparelho.
 *
 * O app DEV lê a branch `dev`; o app principal, a `main`. Só uma tabela válida é aceita:
 * se a nova vier com erro (ou não houver internet), o app continua com a última que
 * funcionou, guardada no aparelho; sem nenhuma, usa os valores padrão.
 */
class BalanceRepository(context: Context) {
    private val cacheFile = File(context.filesDir, "balance/equilibrio.json")

    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    private val url: String
        get() {
            val branch = if (BuildConfig.IS_DEV) "dev" else "main"
            return "https://raw.githubusercontent.com/WanderlanLima/Shinobi/$branch/balance/equilibrio.json"
        }

    /** Carrega a tabela guardada no aparelho (rápido, sem internet). */
    suspend fun loadCached(): BalanceTable = withContext(Dispatchers.IO) {
        val table = cacheFile.takeIf { it.exists() }?.let { file ->
            try {
                BalanceTableParser.parse(file.readText())
            } catch (e: Exception) {
                Log.w(TAG, "Tabela guardada inválida, ignorada: ${e.message}")
                null
            }
        } ?: BalanceTable.DEFAULT
        BalanceStore.current = table
        table
    }

    /**
     * Busca a versão mais nova, espera no máximo [timeoutMs] e, se for válida, guarda e
     * passa a usá-la. Devolve a tabela em uso depois da tentativa.
     */
    suspend fun refresh(timeoutMs: Long = 4000): BalanceTable {
        val fresh = withTimeoutOrNull(timeoutMs) { withContext(Dispatchers.IO) { download() } }
        if (fresh != null) {
            val (table, text) = fresh
            withContext(Dispatchers.IO) {
                cacheFile.parentFile?.mkdirs()
                val part = File(cacheFile.parentFile, "${cacheFile.name}.part")
                part.writeText(text)
                part.renameTo(cacheFile)
            }
            BalanceStore.current = table
        }
        return BalanceStore.current
    }

    private fun download(): Pair<BalanceTable, String>? = try {
        val request = Request.Builder().url(url).header("Cache-Control", "no-cache").build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                // 404: a tabela ainda não existe nesta branch; segue com a atual.
                Log.i(TAG, "Tabela não disponível (HTTP ${response.code}).")
                null
            } else {
                val text = response.body?.string().orEmpty()
                BalanceTableParser.parse(text) to text
            }
        }
    } catch (e: BalanceTableException) {
        Log.w(TAG, "Tabela nova recusada: ${e.problems.joinToString("; ")}")
        null
    } catch (e: Exception) {
        Log.i(TAG, "Sem acesso à tabela: ${e.message}")
        null
    }

    private companion object {
        const val TAG = "BalanceRepository"
    }
}
