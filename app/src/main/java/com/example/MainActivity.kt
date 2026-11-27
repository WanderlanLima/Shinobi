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
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.model.GameScreen
import com.example.ui.BattleScreen
import com.example.ui.ImportModal
import com.example.ui.MenuScreen
import com.example.ui.SelectScreen
import com.example.ui.ShinobiViewModel
import com.example.ui.theme.ShinobiArtilleryTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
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
                                onOpenImport = vm::openImportModal,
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
                                onOpenImport = vm::openImportModal,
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

                    ImportModal(
                        open = uiState.importOpen,
                        state = uiState,
                        viewModel = vm,
                        onClose = vm::closeImportModal,
                    )
                }
            }
        }
    }
}
