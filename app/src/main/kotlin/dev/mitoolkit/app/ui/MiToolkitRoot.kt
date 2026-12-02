package dev.mitoolkit.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.compose.rememberNavController
import dev.mitoolkit.app.ui.components.AppOpenAnimationOverlay
import dev.mitoolkit.app.ui.navigation.MiToolkitNavHost
import dev.mitoolkit.app.ui.screens.disclaimer.DisclaimerScreen
import dev.mitoolkit.app.ui.screens.home.HomeViewModel

@Composable
fun MiToolkitRoot() {
    val viewModel: HomeViewModel = hiltViewModel()
    val disclaimerAccepted by viewModel.disclaimerAccepted.collectAsState(initial = null)
    var showIntroVideo by rememberSaveable { mutableStateOf(true) }

    Box(modifier = Modifier.fillMaxSize()) {
        when (disclaimerAccepted) {
            null -> { /* splash / loading — covered by intro video or system splash */ }
            false -> {
                DisclaimerScreen(onAccept = { viewModel.acceptDisclaimer() })
            }
            true -> {
                val navController = rememberNavController()
                MiToolkitNavHost(navController = navController)
            }
        }

        if (showIntroVideo) {
            AppOpenAnimationOverlay(onFinished = { showIntroVideo = false })
        }
    }
}
