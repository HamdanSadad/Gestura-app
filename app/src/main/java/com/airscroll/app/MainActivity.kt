package com.airscroll.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import com.airscroll.app.ui.AdditionalGesturesScreen
import com.airscroll.app.ui.MainScreen
import com.airscroll.app.ui.MainViewModel
import com.airscroll.app.ui.TutorialScreen
import com.airscroll.app.ui.VoiceControlScreen
import com.airscroll.app.ui.theme.AirScrollTheme

private enum class AppRoute {
    HOME,
    ADDITIONAL_GESTURES,
    VOICE_CONTROL,
    TUTORIAL
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val app = application as AirScrollApp

        setContent {
            AirScrollTheme {
                val mainViewModel: MainViewModel = viewModel(
                    factory = MainViewModel.Factory(app.settingsRepository)
                )
                var currentRoute by rememberSaveable { mutableStateOf(AppRoute.HOME) }

                BackHandler(enabled = currentRoute != AppRoute.HOME) {
                    currentRoute = AppRoute.HOME
                }

                when (currentRoute) {
                    AppRoute.HOME -> MainScreen(
                        viewModel = mainViewModel,
                        onOpenAdditionalGestures = {
                            currentRoute = AppRoute.ADDITIONAL_GESTURES
                        },
                        onOpenVoiceControl = {
                            currentRoute = AppRoute.VOICE_CONTROL
                        },
                        onOpenTutorial = {
                            currentRoute = AppRoute.TUTORIAL
                        }
                    )

                    AppRoute.ADDITIONAL_GESTURES -> AdditionalGesturesScreen(
                        viewModel = mainViewModel,
                        onNavigateBack = { currentRoute = AppRoute.HOME }
                    )

                    AppRoute.VOICE_CONTROL -> VoiceControlScreen(
                        viewModel = mainViewModel,
                        onNavigateBack = { currentRoute = AppRoute.HOME }
                    )

                    AppRoute.TUTORIAL -> TutorialScreen(
                        onNavigateBack = { currentRoute = AppRoute.HOME },
                        onOpenGestureCamera = { currentRoute = AppRoute.ADDITIONAL_GESTURES },
                        onOpenVoiceControl = { currentRoute = AppRoute.VOICE_CONTROL }
                    )
                }
            }
        }
    }
}
