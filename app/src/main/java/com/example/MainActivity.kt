package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.model.GameScreen
import com.example.ui.BattleScreen
import com.example.ui.NinjaOfferDialog
import com.example.ui.NinjaSyncBanner
import com.example.ui.LoadingScreen
import com.example.ui.MenuScreen
import com.example.ui.SelectScreen
import com.example.ui.ShinobiViewModel
import com.example.ui.UpdatePrompt
import com.example.ui.theme.ShinobiArtilleryTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        hideSystemBars()
        setContent {
            ShinobiArtilleryTheme {
                val vm: ShinobiViewModel = viewModel()
                val uiState by vm.uiState.collectAsState()

                Box(modifier = Modifier.fillMaxSize()) {
                    when (uiState.screen) {
                        GameScreen.MENU -> {
                            MenuScreen(
                                roster = uiState.roster,
                                teamSize = uiState.teamSize,
                                viewModel = vm,
                                onChangeTeamSize = vm::setTeamSize,
                                onStartMode = vm::startMode,
                            )
                        }
                        GameScreen.SELECT -> {
                            SelectScreen(
                                roster = uiState.roster,
                                mode = uiState.mode,
                                teamSize = uiState.teamSize,
                                loadingMatch = uiState.loadingMatch,
                                loadError = uiState.loadError,
                                viewModel = vm,
                                onBackToMenu = vm::backToMenuFromSelect,
                                onConfirmTeams = vm::confirmTeams,
                            )
                        }
                        GameScreen.BATTLE -> {
                            val teams = uiState.matchTeams
                            if (teams != null) {
                                BattleScreen(
                                    teams = teams,
                                    mode = uiState.mode,
                                    matchKey = uiState.matchKey,
                                    viewModel = vm,
                                    onRematch = vm::rematch,
                                    onChangeNinjas = vm::changeNinjas,
                                    onExitToMenu = vm::exitToMenu,
                                )
                            }
                        }
                    }

                    // andamento da verificação de ninjas e avisos de erro
                    NinjaSyncBanner(
                        busy = uiState.syncBusy,
                        message = uiState.syncMessage,
                        onDismiss = vm::dismissSyncMessage,
                    )

                    // aviso de nova versão, por cima de qualquer tela
                    UpdatePrompt()

                    // ninjas novos do release: o jogador escolhe quais baixar
                    uiState.ninjaOffer?.let { offer ->
                        NinjaOfferDialog(
                            ninjas = offer,
                            thumbnailLoader = vm::ninjaThumbnail,
                            onDownload = vm::downloadNinjas,
                            onLater = vm::postponeNinjaOffer,
                        )
                    }

                    // tela de carregamento durante o download dos ninjas escolhidos
                    if (uiState.ninjaDownloading) {
                        LoadingScreen(
                            progress = uiState.ninjaDownloadProgress,
                            label = "Baixando ninjas",
                            detail = uiState.ninjaDownloadMessage,
                        )
                    }

                    // por último, para cobrir toda a tela enquanto a partida carrega
                    if (uiState.loadingMatch) {
                        LoadingScreen(progress = uiState.loadProgress)
                    }
                }
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // o sistema volta a exibir as barras ao retornar de diálogos e do seletor de arquivos
        if (hasFocus) hideSystemBars()
    }

    /** Tela cheia: as barras reaparecem por alguns instantes ao deslizar a partir da borda. */
    private fun hideSystemBars() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }
}
