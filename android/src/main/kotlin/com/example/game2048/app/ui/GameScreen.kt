package com.example.game2048.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.game2048.app.ui.board.PlayScreenView

/**
 * The game screen: the board view over the window content area (below the status bar, above
 * the navigation bar), with nothing else on it. Everything on the screen, and every touch, is the
 * shared [game2048.GameScreenSession]. Back returns to setup.
 */
@Composable
fun GameScreen(controller: GameController, onExit: () -> Unit) {
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, controller) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> controller.onStart()
                Lifecycle.Event.ON_PAUSE -> controller.flush()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    BackHandler(onBack = onExit)

    // The game screen hides the status bar; the cutout area above the view and the
    // navigation bar stay black.
    val hostView = LocalView.current
    DisposableEffect(hostView) {
        val window = (hostView.context as? android.app.Activity)?.window
        val insets = window?.let { WindowCompat.getInsetsController(it, hostView) }
        insets?.hide(WindowInsetsCompat.Type.statusBars())
        onDispose { insets?.show(WindowInsetsCompat.Type.statusBars()) }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { context -> PlayScreenView(context, controller.screen, controller.gameType).also(controller::attach) },
            modifier = Modifier.fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.displayCutout).union(WindowInsets.navigationBars)),
        )
    }
    DisposableEffect(controller) {
        onDispose { controller.attach(null) }
    }
}
