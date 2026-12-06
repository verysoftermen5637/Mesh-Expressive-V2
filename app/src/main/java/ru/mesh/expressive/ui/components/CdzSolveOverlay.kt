package ru.mesh.expressive.ui.components

import android.app.Application
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import ru.mesh.expressive.MeshApplication
import ru.mesh.expressive.data.repository.DESKTOP_WEBVIEW_UA
import ru.mesh.expressive.feature.cdz.CdzNativeScreen
import ru.mesh.expressive.feature.cdz.CdzSolveViewModel
import ru.mesh.expressive.ui.theme.LocalIsDarkTheme
import ru.mesh.expressive.ui.viewmodel.MeshMainViewModel

/**
 * Полноэкранный нативный решатель ЦДЗ в отдельном окне [Dialog].
 *
 * Изолирован от основного окна приложения (собственные статус-бар, хедер и инсеты),
 * рисует реальные пользовательские обои с заблюренным хедером и непрозрачными карточками.
 */
@Composable
fun CdzSolveOverlay(viewModel: MeshMainViewModel) {
    val launch by viewModel.activeCdzSolve.collectAsState()
    val current = launch ?: return

    val context = LocalContext.current
    val application = (context.applicationContext as? Application)
        ?: (MeshApplication.appContext as? Application)
        ?: return

    val wallpaperPath by viewModel.wallpaperPath.collectAsState()
    val wallpaperDim by viewModel.wallpaperDim.collectAsState()
    val wallpaperBlur by viewModel.wallpaperBlur.collectAsState()
    val isDarkTheme = LocalIsDarkTheme.current
    val hasWallpaper = !wallpaperPath.isNullOrBlank()

    val solveViewModel: CdzSolveViewModel = viewModel(
        key = "cdz-solve-${current.nonce}",
        factory = CdzSolveViewModel.Factory(
            app = application,
            sessionManager = viewModel.sessionManager,
            url = current.url,
        ),
    )

    var activeGosuslugiLoginUrl by remember(current.nonce) { mutableStateOf<String?>(null) }

    val pendingAutoWebUrl = solveViewModel.autoOpenWebUrl
    LaunchedEffect(pendingAutoWebUrl) {
        if (!pendingAutoWebUrl.isNullOrBlank()) {
            solveViewModel.consumeAutoOpenWebUrl()
            viewModel.closeCdzSolve()
            viewModel.openTestInAppBrowser(pendingAutoWebUrl, current.title)
        }
    }

    Dialog(
        onDismissRequest = { viewModel.closeCdzSolve() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        val view = LocalView.current
        if (!view.isInEditMode) {
            SideEffect {
                val window = (view.parent as? DialogWindowProvider)?.window
                if (window != null) {
                    window.setDimAmount(0f)
                    @Suppress("DEPRECATION")
                    window.statusBarColor = android.graphics.Color.TRANSPARENT
                    @Suppress("DEPRECATION")
                    window.navigationBarColor = android.graphics.Color.TRANSPARENT
                    WindowCompat.getInsetsController(window, view).apply {
                        isAppearanceLightStatusBars = !isDarkTheme
                        isAppearanceLightNavigationBars = !isDarkTheme
                    }
                }
            }
        }

        var dialogBoxSize by remember { mutableStateOf(IntSize.Zero) }
        val blurredWallpaperState = rememberBlurredWallpaperState(
            wallpaperPath = wallpaperPath,
            dimAlpha = wallpaperDim,
            blurRadius = wallpaperBlur,
            isDarkTheme = isDarkTheme,
            targetWidthPx = dialogBoxSize.width,
            targetHeightPx = dialogBoxSize.height,
        )

        CompositionLocalProvider(LocalBlurredWallpaper provides blurredWallpaperState) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        if (hasWallpaper) {
                            Color.Transparent
                        } else {
                            MaterialTheme.colorScheme.background.copy(alpha = 1f)
                        }
                    )
                    .onSizeChanged { dialogBoxSize = it },
            ) {
                if (hasWallpaper) {
                    WallpaperBackground(
                        wallpaperPath = wallpaperPath,
                        dimAlpha = wallpaperDim,
                        blurRadius = wallpaperBlur,
                        isDarkTheme = isDarkTheme,
                    )
                }
                CdzNativeScreen(
                    viewModel = solveViewModel,
                    title = current.title,
                    pageUrl = current.url,
                    hasWallpaper = hasWallpaper,
                    onClose = { viewModel.closeCdzSolve() },
                    onOpenResult = { url -> viewModel.openCdzResult(url) },
                    onOpenInBrowser = {
                        val targetBrowserUrl = solveViewModel.webFallbackUrl ?: current.url
                        viewModel.closeCdzSolve()
                        viewModel.openTestInAppBrowser(targetBrowserUrl, current.title)
                    },
                    onOpenExternalBrowser = {
                        runCatching {
                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(current.url)).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            context.startActivity(intent)
                        }
                    },
                    onAuthLogin = {
                        solveViewModel.authLoginUrl?.let { activeGosuslugiLoginUrl = it }
                    },
                )
            }
        }
    }

    activeGosuslugiLoginUrl?.let { loginUrl ->
        GosuslugiOAuthDialog(
            loginUrl = loginUrl,
            onDismiss = { activeGosuslugiLoginUrl = null },
            onAuthCompleted = {
                activeGosuslugiLoginUrl = null
                solveViewModel.openChallenge()
            },
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun GosuslugiOAuthDialog(
    loginUrl: String,
    onDismiss: () -> Unit,
    onAuthCompleted: () -> Unit,
) {
    var isLoading by remember { mutableStateOf(true) }
    var completedTriggered by remember(loginUrl) { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
        ),
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Вход через Госуслуги",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "Закрыть")
                    }
                }
                if (isLoading) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                AndroidView(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            settings.apply {
                                javaScriptEnabled = true
                                domStorageEnabled = true
                                databaseEnabled = true
                                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                userAgentString = DESKTOP_WEBVIEW_UA
                            }
                            val cm = CookieManager.getInstance()
                            cm.setAcceptCookie(true)
                            cm.setAcceptThirdPartyCookies(this, true)
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                ): Boolean {
                                    val url = request?.url?.toString() ?: return false
                                    if (!url.startsWith("http://") && !url.startsWith("https://")) {
                                        runCatching {
                                            ctx.startActivity(
                                                Intent(Intent.ACTION_VIEW, request.url)
                                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                            )
                                        }
                                        return true
                                    }
                                    return false
                                }

                                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                    isLoading = true
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    isLoading = false
                                    runCatching { cm.flush() }
                                    val low = url.orEmpty().lowercase()
                                    val finishedTarget = low.contains("gosuslugi.ru/edu-content") ||
                                        low.contains("academy-content.apkpro.ru")
                                    if (finishedTarget && !completedTriggered) {
                                        val cookieHeader = cm.getCookie("https://www.gosuslugi.ru").orEmpty()
                                        if (cookieHeader.isNotBlank()) {
                                            completedTriggered = true
                                            onAuthCompleted()
                                        }
                                    }
                                }
                            }
                            loadUrl(loginUrl)
                        }
                    },
                )
            }
        }
    }
}
