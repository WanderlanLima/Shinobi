package com.example.ui

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.engine.NinjaLoader
import com.example.engine.rules.BalanceApplier
import com.example.engine.rules.BalanceStore
import com.example.engine.rules.BalanceTable
import com.example.sync.BalanceRepository
import com.example.engine.ShinobiAudioEngine
import com.example.importer.NinjaImporter
import com.example.importer.NinjaStorage
import com.example.model.*
import com.example.sync.NinjaCheckResult
import com.example.sync.NinjaSync
import com.example.sync.NinjaSyncResult
import com.example.sync.RemoteNinja
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MIN_LOADING_MS = 600L
private const val KEY_AI_DIFFICULTY = "ai_difficulty"

data class ShinobiAppUiState(
    val screen: GameScreen = GameScreen.MENU,
    val mode: GameMode = GameMode.IA,
    val teamSize: TeamSize = TeamSize.SOLO,
    /** Nível do computador, guardado no aparelho. */
    val aiDifficulty: AiDifficulty = AiDifficulty.NORMAL,
    val roster: List<NinjaRosterEntry> = emptyList(),
    val detectedRepoUrl: String? = null,
    val savedRepoUrl: String = "",
    /** Sincronização com o release de ninjas (roda sozinha ao abrir o app). */
    val syncBusy: Boolean = false,
    val syncMessage: String? = null,
    /** Atualização automática de ninjas em andamento: mostra a tela de atualização. */
    val ninjaDownloading: Boolean = false,
    val ninjaDownloadCurrent: RemoteNinja? = null,
    val ninjaDownloadThumb: ImageBitmap? = null,
    val ninjaDownloadIndex: Int = 0,
    val ninjaDownloadTotal: Int = 0,
    val ninjaDownloadMessage: String? = null,
    val ninjaDownloadProgress: Float = 0f,
    val loadingMatch: Boolean = false,
    /** Andamento do carregamento da partida, de 0 a 1. */
    val loadProgress: Float = 0f,
    val loadError: String? = null,
    val matchTeams: Pair<List<LoadedNinjaRuntime>, List<LoadedNinjaRuntime>>? = null,
    val matchKey: Int = 0,
    val audioMuted: Boolean = false,
)

class ShinobiViewModel(application: Application) : AndroidViewModel(application) {
    val audioEngine = ShinobiAudioEngine(application)
    private val storage = NinjaStorage(application)
    private val loader = NinjaLoader(application, storage, audioEngine)
    private val importer = NinjaImporter(application, storage, loader)
    private val sync = NinjaSync(application, importer)
    private val balance = BalanceRepository(application)

    /** Elenco como veio dos pacotes, antes da tabela de equilíbrio (para reaplicar uma tabela nova). */
    private var baseRoster: List<NinjaRosterEntry> = emptyList()
    private var balanceLoaded = false

    private val _uiState = MutableStateFlow(
        ShinobiAppUiState(
            savedRepoUrl = storage.getSavedRepoBaseUrl(),
            audioMuted = audioEngine.isMuted,
        )
    )
    val uiState: StateFlow<ShinobiAppUiState> = _uiState.asStateFlow()

    data class UiBitmapPage(
        val image: ImageBitmap,
        val sampleScaleX: Float,
    )

    private val activeRuntimes = mutableListOf<LoadedNinjaRuntime>()
    private val uiBitmapCache = object : LruCache<String, UiBitmapPage>(48) {}

    private val settingsPrefs =
        getApplication<Application>().getSharedPreferences("shinobi_settings", Context.MODE_PRIVATE)

    init {
        val savedLevel = settingsPrefs.getString(KEY_AI_DIFFICULTY, null)
        AiDifficulty.entries.firstOrNull { it.name == savedLevel }?.let { level ->
            _uiState.update { it.copy(aiDifficulty = level) }
        }
        applyOneTimeNinjaReset()
        refreshRoster()
        startNinjaSync()
    }

    /**
     * Limpeza única: apaga os ninjas instalados neste aparelho (os 4 atuais) e zera o controle de versões.
     * Depois disso, só o que for publicado de novo no release aparece na tela de escolha.
     * A flag impede que isso rode de novo nas próximas aberturas.
     */
    private fun applyOneTimeNinjaReset() {
        val syncPrefs = getApplication<Application>().getSharedPreferences("ninja_sync", Context.MODE_PRIVATE)
        if (syncPrefs.getBoolean(KEY_RESET_ALL_V1, false)) return
        storage.listImportedNinjas().forEach { storage.deleteImportedNinja(it.id) }
        syncPrefs.edit()
            .remove("installed_versions_v1")
            .putBoolean(KEY_RESET_ALL_V1, true)
            .apply()
    }

    private companion object {
        const val KEY_RESET_ALL_V1 = "reset_all_v1"
    }

    /**
     * Ao abrir o app: verifica o release e, se houver ninjas novos ou atualizados,
     * baixa todos automaticamente, sem pedir aprovação. A tela de atualização mostra o andamento.
     */
    fun startNinjaSync() {
        if (_uiState.value.syncBusy || _uiState.value.ninjaDownloading) return
        viewModelScope.launch {
            _uiState.update { it.copy(syncBusy = true, syncMessage = "Verificando ninjas...") }
            val check = try {
                sync.check()
            } catch (t: Throwable) {
                NinjaCheckResult(emptyList(), t.message ?: "erro")
            }
            _uiState.update { it.copy(syncBusy = false, syncMessage = check.error) }
            if (check.pending.isNotEmpty()) installNinjas(check.pending)
        }
    }

    /** Baixa e instala os ninjas pendentes, mostrando a tela de atualização, e recarrega o elenco. */
    private suspend fun installNinjas(ninjas: List<RemoteNinja>) {
        _uiState.update {
            it.copy(
                ninjaDownloading = true,
                ninjaDownloadCurrent = null,
                ninjaDownloadThumb = null,
                ninjaDownloadIndex = 0,
                ninjaDownloadTotal = ninjas.size,
                ninjaDownloadProgress = 0f,
                ninjaDownloadMessage = "Preparando atualização...",
            )
        }
        // miniaturas antes da instalação, para a tela mostrar a imagem de cada ninja
        val thumbs = ninjas.associate { it.id to ninjaThumbnail(it) }
        val result = try {
            sync.install(ninjas) { p ->
                _uiState.update {
                    it.copy(
                        ninjaDownloadCurrent = p.ninja,
                        ninjaDownloadThumb = thumbs[p.ninja.id],
                        ninjaDownloadIndex = p.index,
                        ninjaDownloadTotal = p.total,
                        ninjaDownloadMessage = p.message,
                        ninjaDownloadProgress = p.fraction,
                    )
                }
            }
        } catch (t: Throwable) {
            NinjaSyncResult(emptyList(), listOf(t.message ?: "erro"), 0)
        }
        if (result.updated.isNotEmpty()) {
            uiBitmapCache.evictAll()
            val (nextRoster, detected) = loader.loadFullRoster(storage.getSavedRepoBaseUrl())
            baseRoster = nextRoster
            _uiState.update {
                it.copy(roster = applyBalance(nextRoster, BalanceStore.current), detectedRepoUrl = detected)
            }
        }
        val message = when {
            result.failed.isNotEmpty() -> "Falha em: " + result.failed.joinToString("; ")
            result.updated.isNotEmpty() -> "Ninjas atualizados: " + result.updated.joinToString(", ")
            else -> null
        }
        _uiState.update {
            it.copy(
                ninjaDownloading = false,
                ninjaDownloadCurrent = null,
                ninjaDownloadThumb = null,
                ninjaDownloadMessage = null,
                syncMessage = message,
            )
        }
    }

    /** Miniatura do ninja (artes/08_avatar) para a tela de atualização. */
    suspend fun ninjaThumbnail(ninja: RemoteNinja): ImageBitmap? = withContext(Dispatchers.IO) {
        sync.thumbFile(ninja)?.let { file ->
            BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap()
        }
    }

    fun dismissSyncMessage() {
        if (_uiState.value.syncBusy) return
        _uiState.update { it.copy(syncMessage = null) }
    }

    private fun refCacheKey(ref: ResourceRef, maxDim: Int): String {
        val id = when (ref) {
            is ResourceRef.BundledAsset -> "a:${ref.assetPath}"
            is ResourceRef.LocalFile -> "f:${ref.filePath}"
            is ResourceRef.RemoteUrl -> "u:${ref.url}"
        }
        return "$id#$maxDim"
    }

    fun getCachedUiBitmap(ref: ResourceRef?, maxDim: Int = 768): ImageBitmap? {
        if (ref == null) return null
        return uiBitmapCache.get(refCacheKey(ref, maxDim))?.image
    }

    fun getCachedUiBitmapPage(ref: ResourceRef?, maxDim: Int = 768): UiBitmapPage? {
        if (ref == null) return null
        return uiBitmapCache.get(refCacheKey(ref, maxDim))
    }

    suspend fun loadUiBitmap(ref: ResourceRef?, maxDim: Int = 768): ImageBitmap? {
        return loadUiBitmapPage(ref, maxDim)?.image
    }

    suspend fun loadUiBitmapPage(ref: ResourceRef?, maxDim: Int = 768): UiBitmapPage? {
        if (ref == null) return null
        val key = refCacheKey(ref, maxDim)
        uiBitmapCache.get(key)?.let { return it }
        return withContext(Dispatchers.IO) {
            val page = loader.decodeSampledBitmap(ref, maxDim) ?: return@withContext null
            UiBitmapPage(
                image = page.bitmap.asImageBitmap(),
                sampleScaleX = page.sampleScaleX,
            ).also { wrapped ->
                uiBitmapCache.put(key, wrapped)
            }
        }
    }

    fun refreshRoster(overrideRepoUrl: String? = null) {
        viewModelScope.launch {
            // A tabela guardada no aparelho entra já; a da internet chega logo depois.
            if (!balanceLoaded) {
                balance.loadCached()
                balanceLoaded = true
            }
            val repoUrl = overrideRepoUrl ?: storage.getSavedRepoBaseUrl()
            val (nextRoster, detected) = loader.loadFullRoster(repoUrl)
            baseRoster = nextRoster
            _uiState.update {
                it.copy(
                    roster = applyBalance(nextRoster, BalanceStore.current),
                    detectedRepoUrl = detected,
                    savedRepoUrl = repoUrl,
                )
            }
            val before = BalanceStore.current
            val latest = balance.refresh()
            if (latest !== before) {
                _uiState.update { it.copy(roster = applyBalance(baseRoster, latest)) }
            }
        }
    }

    private fun applyBalance(roster: List<NinjaRosterEntry>, table: BalanceTable): List<NinjaRosterEntry> =
        roster.map { it.copy(combat = BalanceApplier.apply(it.combat, it.id, table)) }

    fun setAiDifficulty(level: AiDifficulty) {
        settingsPrefs.edit().putString(KEY_AI_DIFFICULTY, level.name).apply()
        _uiState.update { it.copy(aiDifficulty = level) }
    }

    fun setTeamSize(size: TeamSize) {
        _uiState.update { it.copy(teamSize = size) }
    }

    fun startMode(mode: GameMode) {
        _uiState.update {
            it.copy(
                mode = mode,
                loadError = null,
                screen = GameScreen.SELECT,
            )
        }
    }

    fun backToMenuFromSelect() {
        if (_uiState.value.loadingMatch) return
        _uiState.update { it.copy(screen = GameScreen.MENU, loadError = null) }
    }

    fun toggleMute(): Boolean {
        val next = !audioEngine.isMuted
        audioEngine.isMuted = next
        _uiState.update { it.copy(audioMuted = next) }
        return next
    }

    fun confirmTeams(team0: List<NinjaRosterEntry>, team1: List<NinjaRosterEntry>) {
        if (_uiState.value.loadingMatch) return
        viewModelScope.launch {
            _uiState.update { it.copy(loadingMatch = true, loadProgress = 0f, loadError = null) }
            val startedAt = System.currentTimeMillis()
            try {
                val unique = LinkedHashMap<String, NinjaRosterEntry>()
                (team0 + team1).forEach { unique[it.id] = it }

                // ninjas que continuam no time já estão carregados: só descarta os que saíram
                // (e com os mesmos valores de combate: se a tabela de equilíbrio mudou, recarrega)
                val keptById = activeRuntimes
                    .filter { unique[it.entry.id]?.combat == it.entry.combat }
                    .associateBy { it.entry.id }
                activeRuntimes.filterNot { keptById[it.entry.id] === it }.forEach { it.dispose() }
                activeRuntimes.clear()
                activeRuntimes.addAll(keptById.values)

                // cada ninja informa o próprio andamento; a barra mostra a média
                val parts = FloatArray(unique.size)
                fun report(slot: Int, fraction: Float) {
                    val total = synchronized(parts) {
                        parts[slot] = fraction
                        parts.sum() / parts.size
                    }
                    _uiState.update { it.copy(loadProgress = maxOf(it.loadProgress, total * 0.98f)) }
                }

                val loadedList = withContext(Dispatchers.IO) {
                    unique.values.mapIndexed { slot, entry ->
                        async {
                            val kept = keptById[entry.id]
                            if (kept != null) {
                                report(slot, 1f)
                                kept
                            } else {
                                loader.loadNinjaForBattle(entry) { report(slot, it) }
                                    .also { report(slot, 1f) }
                            }
                        }
                    }.awaitAll()
                }
                val byId = loadedList.associateBy { it.entry.id }
                val rTeam0 = team0.map { byId.getValue(it.id) }
                val rTeam1 = team1.map { byId.getValue(it.id) }

                activeRuntimes.addAll(loadedList.filterNot { keptById[it.entry.id] === it })
                // evita que a tela pisque quando o carregamento é muito rápido
                _uiState.update { it.copy(loadProgress = 1f) }
                delay(maxOf(350L, MIN_LOADING_MS - (System.currentTimeMillis() - startedAt)))
                _uiState.update {
                    it.copy(
                        loadingMatch = false,
                        matchTeams = rTeam0 to rTeam1,
                        matchKey = it.matchKey + 1,
                        screen = GameScreen.BATTLE,
                    )
                }
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        loadingMatch = false,
                        loadError = t.message ?: "Erro ao carregar os assets dos ninjas selecionados.",
                    )
                }
            }
        }
    }

    fun rematch() {
        val current = _uiState.value.matchTeams ?: return
        _uiState.update {
            it.copy(
                matchTeams = current,
                matchKey = it.matchKey + 1,
            )
        }
    }

    fun changeNinjas() {
        // os ninjas carregados ficam: confirmTeams reaproveita os que continuam no time
        _uiState.update {
            it.copy(
                matchTeams = null,
                screen = GameScreen.SELECT,
            )
        }
    }

    fun exitToMenu() {
        disposeActiveRuntimes()
        _uiState.update {
            it.copy(
                matchTeams = null,
                screen = GameScreen.MENU,
            )
        }
    }

    private fun disposeActiveRuntimes() {
        activeRuntimes.forEach { it.dispose() }
        activeRuntimes.clear()
    }

    override fun onCleared() {
        disposeActiveRuntimes()
        audioEngine.release()
        super.onCleared()
    }
}
