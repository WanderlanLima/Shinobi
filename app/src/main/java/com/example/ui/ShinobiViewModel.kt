package com.example.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.engine.NinjaLoader
import com.example.engine.ShinobiAudioEngine
import com.example.importer.NinjaImporter
import com.example.importer.NinjaStorage
import com.example.model.*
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

private const val MIN_LOADING_MS = 1200L

data class ShinobiAppUiState(
    val screen: GameScreen = GameScreen.MENU,
    val mode: GameMode = GameMode.IA,
    val teamSize: TeamSize = TeamSize.SOLO,
    val roster: List<NinjaRosterEntry> = emptyList(),
    val detectedRepoUrl: String? = null,
    val savedRepoUrl: String = "",
    val importOpen: Boolean = false,
    val importBusy: Boolean = false,
    val importProgress: String = "",
    val importReports: List<ImportReportItem> = emptyList(),
    val importWarnings: List<String> = emptyList(),
    val repoStatus: String? = null,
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

    init {
        refreshRoster()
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
            val repoUrl = overrideRepoUrl ?: storage.getSavedRepoBaseUrl()
            val (nextRoster, detected) = loader.loadFullRoster(repoUrl)
            _uiState.update {
                it.copy(
                    roster = nextRoster,
                    detectedRepoUrl = detected,
                    savedRepoUrl = repoUrl,
                )
            }
        }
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

    fun openImportModal() {
        _uiState.update {
            it.copy(
                importOpen = true,
                importReports = emptyList(),
                importWarnings = emptyList(),
                repoStatus = null,
            )
        }
    }

    fun closeImportModal() {
        if (_uiState.value.importBusy) return
        _uiState.update { it.copy(importOpen = false) }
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
            disposeActiveRuntimes()
            try {
                val unique = LinkedHashMap<String, NinjaRosterEntry>()
                (team0 + team1).forEach { unique[it.id] = it }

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
                            loader.loadNinjaForBattle(entry) { report(slot, it) }
                                .also { report(slot, 1f) }
                        }
                    }.awaitAll()
                }
                val byId = loadedList.associateBy { it.entry.id }
                val rTeam0 = team0.map { byId.getValue(it.id) }
                val rTeam1 = team1.map { byId.getValue(it.id) }

                activeRuntimes.addAll(loadedList)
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
        disposeActiveRuntimes()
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

    fun importDocumentUris(uris: List<Uri>) {
        if (uris.isEmpty() || _uiState.value.importBusy) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    importBusy = true,
                    importProgress = "Preparando arquivos...",
                    importReports = emptyList(),
                    importWarnings = emptyList(),
                )
            }
            try {
                val (reports, warnings) = importer.importDocumentUris(uris) { msg ->
                    _uiState.update { it.copy(importProgress = msg) }
                }
                uiBitmapCache.evictAll()
                val (nextRoster, detected) = loader.loadFullRoster(storage.getSavedRepoBaseUrl())
                _uiState.update {
                    it.copy(
                        importBusy = false,
                        importProgress = "",
                        importReports = reports,
                        importWarnings = warnings,
                        roster = nextRoster,
                        detectedRepoUrl = detected,
                    )
                }
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        importBusy = false,
                        importProgress = "",
                        importWarnings = listOf(t.message ?: "Erro durante a importação."),
                    )
                }
            }
        }
    }

    fun importFolderTree(treeUri: Uri) {
        if (_uiState.value.importBusy) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    importBusy = true,
                    importProgress = "Lendo pasta selecionada...",
                    importReports = emptyList(),
                    importWarnings = emptyList(),
                )
            }
            try {
                val (reports, warnings) = importer.importFolderTree(treeUri) { msg ->
                    _uiState.update { it.copy(importProgress = msg) }
                }
                uiBitmapCache.evictAll()
                val (nextRoster, detected) = loader.loadFullRoster(storage.getSavedRepoBaseUrl())
                _uiState.update {
                    it.copy(
                        importBusy = false,
                        importProgress = "",
                        importReports = reports,
                        importWarnings = warnings,
                        roster = nextRoster,
                        detectedRepoUrl = detected,
                    )
                }
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        importBusy = false,
                        importProgress = "",
                        importWarnings = listOf(t.message ?: "Erro ao importar pasta."),
                    )
                }
            }
        }
    }

    fun syncRepoUrl(url: String) {
        if (_uiState.value.importBusy) return
        val clean = url.trim()
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    importBusy = true,
                    importProgress = "Verificando repositório de assets...",
                    repoStatus = null,
                )
            }
            storage.setSavedRepoBaseUrl(clean)
            val (nextRoster, detected) = loader.loadFullRoster(clean)
            val repoCount = nextRoster.count { it.source == NinjaSourceType.REPO }
            _uiState.update {
                it.copy(
                    importBusy = false,
                    importProgress = "",
                    roster = nextRoster,
                    detectedRepoUrl = detected,
                    savedRepoUrl = clean,
                    repoStatus = if (clean.isEmpty()) {
                        "Usando detecção automática (assets embutidos)."
                    } else {
                        "Repositório sincronizado ($repoCount ninja(s) ativos)."
                    },
                )
            }
        }
    }

    fun deleteImportedNinja(id: String) {
        if (_uiState.value.importBusy) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                storage.deleteImportedNinja(id)
            }
            uiBitmapCache.evictAll()
            val (nextRoster, detected) = loader.loadFullRoster(storage.getSavedRepoBaseUrl())
            _uiState.update {
                it.copy(
                    roster = nextRoster,
                    detectedRepoUrl = detected,
                )
            }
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
