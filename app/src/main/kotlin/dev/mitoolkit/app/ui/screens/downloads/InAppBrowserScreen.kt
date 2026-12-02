package dev.mitoolkit.app.ui.screens.downloads

import android.annotation.SuppressLint
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import dev.mitoolkit.app.ui.components.MiuixBackButton
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun InAppBrowserScreen(
    onBack: () -> Unit,
    viewModel: DownloadManagerViewModel = hiltViewModel()
) {
    var loadProgress by remember { mutableIntStateOf(0) }

    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = "In-App Download Browser",
                navigationIcon = { MiuixBackButton(onClick = onBack) }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (loadProgress in 1..99) {
                LinearProgressIndicator(
                    progress = loadProgress / 100f,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    WebView(context).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        webViewClient = WebViewClient()
                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                loadProgress = newProgress
                            }
                        }
                        setDownloadListener { url, _, contentDisposition, mimeType, _ ->
                            val guessedName = URLUtil.guessFileName(url, contentDisposition, mimeType)
                            viewModel.addUrlDownload(url, guessedName)
                            onBack()
                        }
                        loadUrl("https://xiaomifirmwareupdater.com/")
                    }
                }
            )
        }
    }
}
