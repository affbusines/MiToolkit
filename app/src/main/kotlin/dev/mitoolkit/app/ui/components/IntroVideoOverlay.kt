package dev.mitoolkit.app.ui.components

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import dev.mitoolkit.app.R
import kotlinx.coroutines.delay

/**
 * Full-screen intro video splash shown once on app launch.
 * Uses Android's built-in [MediaPlayer] + [SurfaceView] with automatic aspect-ratio fitting,
 * a subtle Skip pill, and safety fallbacks if playback errors or stalls.
 */
@Composable
fun IntroVideoOverlay(
    onFinished: () -> Unit
) {
    val context = LocalContext.current
    val currentOnFinished by rememberUpdatedState(onFinished)
    var videoAspect by remember { mutableFloatStateOf(9f / 16f) }
    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var finished by remember { mutableStateOf(false) }

    fun triggerFinish() {
        if (!finished) {
            finished = true
            runCatching {
                mediaPlayer?.stop()
                mediaPlayer?.release()
            }
            mediaPlayer = null
            currentOnFinished()
        }
    }

    // Safety fallback in case a device decoder hangs
    LaunchedEffect(Unit) {
        delay(12_000L)
        triggerFinish()
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { mediaPlayer?.release() }
            mediaPlayer = null
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        val screenAspect = if (maxHeight.value > 0f) maxWidth.value / maxHeight.value else 9f / 16f
        val sizeModifier = if (videoAspect > screenAspect) {
            Modifier.fillMaxWidth().aspectRatio(videoAspect)
        } else {
            Modifier.fillMaxHeight().aspectRatio(videoAspect)
        }

        AndroidView(
            modifier = sizeModifier,
            factory = { ctx ->
                SurfaceView(ctx).apply {
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) {
                            if (finished) return
                            runCatching { mediaPlayer?.release() }
                            mediaPlayer = null
                            try {
                                val mp = MediaPlayer().apply {
                                    setAudioAttributes(
                                        AudioAttributes.Builder()
                                            .setUsage(AudioAttributes.USAGE_MEDIA)
                                            .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                                            .build()
                                    )
                                    val uri = Uri.parse("android.resource://${ctx.packageName}/${R.raw.intro_video}")
                                    setDataSource(ctx, uri)
                                    setDisplay(holder)
                                    setOnVideoSizeChangedListener { _, w, h ->
                                        if (w > 0 && h > 0) {
                                            videoAspect = w.toFloat() / h.toFloat()
                                        }
                                    }
                                    setOnPreparedListener { player ->
                                        player.start()
                                    }
                                    setOnCompletionListener {
                                        triggerFinish()
                                    }
                                    setOnErrorListener { _, _, _ ->
                                        triggerFinish()
                                        true
                                    }
                                    prepareAsync()
                                }
                                mediaPlayer = mp
                            } catch (_: Exception) {
                                triggerFinish()
                            }
                        }

                        override fun surfaceChanged(
                            holder: SurfaceHolder,
                            format: Int,
                            width: Int,
                            height: Int
                        ) = Unit

                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                            runCatching {
                                mediaPlayer?.setDisplay(null)
                                mediaPlayer?.release()
                            }
                            mediaPlayer = null
                        }
                    })
                }
            }
        )

        // Subtle Skip button in bottom-right corner
        Box(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding()
                .padding(20.dp),
            contentAlignment = Alignment.BottomEnd
        ) {
            Surface(
                shape = RoundedCornerShape(50),
                color = Color.Black.copy(alpha = 0.5f),
                modifier = Modifier.clickable { triggerFinish() }
            ) {
                Text(
                    text = "Skip",
                    color = Color.White.copy(alpha = 0.9f),
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
        }
    }
}
