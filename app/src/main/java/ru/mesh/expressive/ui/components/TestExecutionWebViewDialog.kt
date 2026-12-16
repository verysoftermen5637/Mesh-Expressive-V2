package ru.mesh.expressive.ui.components

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.webkit.*
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import ru.mesh.expressive.ui.theme.ExpressiveBottomSheetShape
import ru.mesh.expressive.ui.theme.MeshExpressiveTheme
import ru.mesh.expressive.ui.theme.expressiveSheetSegmentShape
import ru.mesh.expressive.ui.viewmodel.MeshMainViewModel
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TestExecutionWebViewDialog(viewModel: MeshMainViewModel) {
    val activeUrl by viewModel.activeTestExecutionUrl.collectAsState()
    val activeTitle by viewModel.activeTestExecutionTitle.collectAsState()
    val profile by viewModel.studentProfile.collectAsState()
    val context = LocalContext.current
    val isAppDark = ru.mesh.expressive.ui.theme.LocalIsDarkTheme.current

    if (activeUrl != null) {
        val targetUrl = activeUrl!!
        var progress by remember { mutableIntStateOf(0) }
        var isPageLoading by remember { mutableStateOf(true) }
        var isCdzDarkTheme by remember(targetUrl, isAppDark) { mutableStateOf(isAppDark) }
        val isCdzDarkThemeState = rememberUpdatedState(isCdzDarkTheme)
        var webViewRef by remember { mutableStateOf<WebView?>(null) }
        var webViewInstanceKey by remember(targetUrl) { mutableIntStateOf(0) }
        var loadErrorText by remember(targetUrl) { mutableStateOf<String?>(null) }
        val coroutineScope = rememberCoroutineScope()
        val pendingNonceRef = remember { java.util.concurrent.atomic.AtomicReference<String?>(null) }
        val deferredExtractionMap = remember { java.util.concurrent.ConcurrentHashMap<String, CompletableDeferred<String?>>() }
        val deferredPrefetchMap = remember { java.util.concurrent.ConcurrentHashMap<String, CompletableDeferred<Int>>() }
        val observedWebMedia = remember(targetUrl) {
            java.util.concurrent.CopyOnWriteArrayList<ru.mesh.expressive.feature.cdz.ObservedWebMedia>()
        }
        val isPageLoadingRef = remember { java.util.concurrent.atomic.AtomicBoolean(true) }
        var pendingCdzExport by remember { mutableStateOf<PendingCdzExportData?>(null) }
        var geminiLaunchRequest by remember(targetUrl) {
            mutableStateOf<ru.mesh.expressive.feature.cdz.GeminiWebLaunchRequest?>(null)
        }
        var moreMenuExpanded by remember { mutableStateOf(false) }
        var capturedStepPages by remember(targetUrl) { mutableStateOf<List<PreparedCdzImage>>(emptyList()) }
        var autoCollectProgress by remember(targetUrl) {
            mutableStateOf<ru.mesh.expressive.feature.cdz.CdzAutoCollectProgress?>(null)
        }
        val autoCollectCancelRef = remember(targetUrl) { java.util.concurrent.atomic.AtomicBoolean(false) }

        fun launchQuickGeminiSolve() {
            val wv = webViewRef ?: return
            if (autoCollectProgress != null) return
            coroutineScope.launch {
                val eNonce = UUID.randomUUID().toString()
                val def = CompletableDeferred<String?>()
                deferredExtractionMap[eNonce] = def
                withContext(Dispatchers.Main) {
                    wv.evaluateJavascript(buildCdzExtractionJs(eNonce, maxImages = 8), null)
                }
                val rawJson = withTimeoutOrNull(4500L) { def.await() }
                deferredExtractionMap.remove(eNonce)

                val root = runCatching { JSONObject(rawJson.orEmpty()) }.getOrNull() ?: JSONObject()
                val tasksArr = root.optJSONArray("tasks")
                val rawText = root.optString("rawText", "")
                    .replace(Regex("""</?(?:body|html)[^>]*>""", RegexOption.IGNORE_CASE), "")
                    .trim()
                val title = root.optString("title").ifBlank { activeTitle.orEmpty() }.ifBlank { "ЦДЗ" }
                val tasksGson = tasksArr?.let {
                    runCatching { com.google.gson.JsonParser.parseString(it.toString()).asJsonArray }.getOrNull()
                }
                val shot = captureWebViewToPreparedImage(context, wv, 1)
                val attachments = buildList {
                    if (shot != null) add(shot.uri)
                    capturedStepPages.forEach { add(it.uri) }
                }.distinct()

                val formatted = if ((tasksArr != null && tasksArr.length() > 0) || rawText.length >= 25) {
                    formatStructuredCdzText(
                        title = title,
                        tasks = tasksGson,
                        rawText = rawText,
                        copiedImagesCount = attachments.size,
                        failedImageLinks = emptyList(),
                        includeAiPromptFooter = true,
                    )
                } else {
                    "Реши задание с прикреплённого скриншота ($title). Дай краткий и точный ответ по каждому пункту."
                }
                geminiLaunchRequest = ru.mesh.expressive.feature.cdz.GeminiWebLaunchRequest(
                    prompt = formatted,
                    attachmentUris = attachments,
                    title = "Gemini • $title",
                )
            }
        }

        fun launchFullAutoPdfExport() {
            val wv = webViewRef ?: return
            if (autoCollectProgress != null) return
            autoCollectCancelRef.set(false)
            autoCollectProgress = ru.mesh.expressive.feature.cdz.CdzAutoCollectProgress(
                currentStep = 0,
                totalSteps = null,
                statusText = "Ищем все страницы и задания ЦДЗ...",
                capturedCount = 0,
            )
            val savedManualShots = capturedStepPages
            coroutineScope.launch {
                try {
                    val result = ru.mesh.expressive.feature.cdz.runAutoMultiPageCdzCollection(
                        context = context,
                        webView = wv,
                        fallbackTitle = activeTitle.orEmpty(),
                        fallbackUrl = targetUrl,
                        observedMediaProvider = { observedWebMedia.toList() },
                        isPageLoadingProvider = { isPageLoadingRef.get() },
                        manualCaptures = savedManualShots,
                        isCancelled = { autoCollectCancelRef.get() },
                        prefetchApkproTasks = {
                            val pNonce = UUID.randomUUID().toString()
                            val def = CompletableDeferred<Int>()
                            deferredPrefetchMap[pNonce] = def
                            withContext(Dispatchers.Main) {
                                wv.evaluateJavascript(
                                    ru.mesh.expressive.feature.cdz.buildApkproFetchAllTasksJs(pNonce),
                                    null,
                                )
                            }
                            val loaded = withTimeoutOrNull(8000L) { def.await() } ?: 0
                            deferredPrefetchMap.remove(pNonce)
                            loaded
                        },
                        extractCurrentStepPayload = {
                            val eNonce = UUID.randomUUID().toString()
                            val def = CompletableDeferred<String?>()
                            deferredExtractionMap[eNonce] = def
                            withContext(Dispatchers.Main) {
                                wv.evaluateJavascript(
                                    buildCdzExtractionJs(
                                        eNonce,
                                        maxImages = ru.mesh.expressive.feature.cdz.MAX_PDF_IMAGES_PER_EXPORT,
                                    ),
                                    null,
                                )
                            }
                            val payload = withTimeoutOrNull(9500L) { def.await() }
                            deferredExtractionMap.remove(eNonce)
                            payload
                        },
                        onTemporarilySetLightForCapture = { forceLight ->
                            wv.post {
                                val effectiveDark = if (forceLight) false else isCdzDarkThemeState.value
                                wv.setBackgroundColor(
                                    if (effectiveDark) android.graphics.Color.parseColor("#121318")
                                    else android.graphics.Color.WHITE,
                                )
                                wv.evaluateJavascript(buildCdzDarkThemeJs(effectiveDark), null)
                            }
                        },
                        onProgress = { prog ->
                            autoCollectProgress = prog
                        },
                    )
                    autoCollectProgress = ru.mesh.expressive.feature.cdz.CdzAutoCollectProgress(
                        currentStep = result.stepsCollected,
                        totalSteps = result.stepsCollected.coerceAtLeast(1),
                        statusText = "Формируем единый PDF (${result.sections.size} разд., ${result.totalImagesCount} фото)...",
                        capturedCount = result.stepsCollected,
                    )
                    val resolvedTitle = result.title.ifBlank { activeTitle.orEmpty() }.ifBlank { "ЦДЗ" }
                    val subtitleMeta = buildString {
                        append(result.provider)
                        if (result.sequentialTotalHint > result.stepsCollected) {
                            append(" • задание ${result.stepsCollected} из ${result.sequentialTotalHint} (последовательная выдача)")
                        } else {
                            append(" • заданий/стр.: ${result.stepsCollected}")
                        }
                    }
                    val pdfResult = ru.mesh.expressive.feature.cdz.exportStructuredCdzToPdfAndMedia(
                        context = context,
                        title = resolvedTitle,
                        subtitleMeta = subtitleMeta,
                        sections = result.sections,
                        extraMediaAttachments = result.allMedia,
                        refererUrl = result.pageUrl.ifBlank { targetUrl },
                    )
                    capturedStepPages = emptyList()
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("ЦДЗ задания", result.combinedText))
                    val msg = buildString {
                        append("PDF готов (${pdfResult.pagesCount} стр.): ${pdfResult.pdfFileName}")
                        if (pdfResult.imagesEmbedded > 0) append(" • фото: ${pdfResult.imagesEmbedded}")
                        if (pdfResult.audioTotal > 0) append(" • аудио: ${pdfResult.audioSaved}/${pdfResult.audioTotal}")
                        if (!result.sequentialLockedReason.isNullOrBlank()) {
                            append(" • ${result.sequentialLockedReason}")
                        } else if (result.stoppedEarly) {
                            append(" (остановлено вручную)")
                        }
                    }
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                    ru.mesh.expressive.feature.cdz.shareOrOpenCdzPdf(
                        context = context,
                        shareUri = pdfResult.shareUri,
                        title = resolvedTitle,
                    )
                } catch (e: Exception) {
                    Toast.makeText(
                        context,
                        "Не удалось собрать PDF: ${e.message ?: "ошибка страницы"}",
                        Toast.LENGTH_LONG,
                    ).show()
                } finally {
                    autoCollectProgress = null
                    autoCollectCancelRef.set(false)
                }
            }
        }

        DisposableEffect(targetUrl, webViewInstanceKey) {
            onDispose {
                val wv = webViewRef
                webViewRef = null
                runCatching {
                    wv?.stopLoading()
                    (wv?.parent as? android.view.ViewGroup)?.removeView(wv)
                    wv?.destroy()
                }
            }
        }

        Dialog(
            onDismissRequest = { viewModel.closeTestExecution() },
            properties = DialogProperties(
                usePlatformDefaultWidth = false
            )
        ) {
            androidx.activity.compose.BackHandler {
                viewModel.closeTestExecution()
            }
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                containerColor = MaterialTheme.colorScheme.background.copy(alpha = 1f),
                topBar = {
                    TopAppBar(
                        title = {
                            Text(
                                text = activeTitle ?: "Выполнение задания",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontWeight = FontWeight.Bold
                            )
                        },
                        navigationIcon = {
                            ExpressiveIconButton(tooltipText = "Закрыть", onClick = { viewModel.closeTestExecution() }) {
                                Icon(Icons.Rounded.Close, contentDescription = "Закрыть")
                            }
                        },
                        actions = {
                            ExpressiveIconButton(
                                tooltipText = "Решить во встроенном Gemini",
                                enabled = autoCollectProgress == null,
                                onClick = { launchQuickGeminiSolve() },
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.AutoAwesome,
                                    contentDescription = "Решить во встроенном Gemini",
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                            ExpressiveIconButton(
                                tooltipText = if (capturedStepPages.isEmpty()) {
                                    "Скачать всё ЦДЗ в PDF (все страницы)"
                                } else {
                                    "Скачать всё ЦДЗ в PDF (+${capturedStepPages.size} ручн.)"
                                },
                                enabled = autoCollectProgress == null,
                                onClick = { launchFullAutoPdfExport() },
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Rounded.PictureAsPdf,
                                        contentDescription = "Скачать всё ЦДЗ в PDF (все страницы)",
                                    )
                                    if (capturedStepPages.isNotEmpty()) {
                                        Surface(
                                            shape = CircleShape,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .size(16.dp),
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Text(
                                                    text = capturedStepPages.size.toString(),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onPrimary,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            ExpressiveIconButton(
                                tooltipText = "Меню экспорта ИИ / PDF / кадр",
                                enabled = autoCollectProgress == null,
                                onClick = {
                                    val wv = webViewRef ?: return@ExpressiveIconButton
                                    val nonce = UUID.randomUUID().toString()
                                    pendingNonceRef.set(nonce)
                                    val js = buildCdzExtractionJs(
                                        nonce,
                                        maxImages = ru.mesh.expressive.feature.cdz.MAX_PDF_IMAGES_PER_EXPORT,
                                    )
                                    wv.evaluateJavascript(js) { _ -> }
                                },
                            ) {
                                AiCopyTasksIcon()
                            }
                            ExpressiveIconButton(tooltipText = "Обновить", onClick = {
                                if (!viewModel.refreshTestExecution()) {
                                    webViewRef?.reload()
                                }
                            }) {
                                Icon(Icons.Rounded.Refresh, contentDescription = "Обновить")
                            }
                            Box {
                                ExpressiveIconButton(
                                    tooltipText = "Ещё",
                                    onClick = { moreMenuExpanded = true },
                                ) {
                                    Icon(Icons.Rounded.MoreVert, contentDescription = "Ещё")
                                }
                                DropdownMenu(
                                    expanded = moreMenuExpanded,
                                    onDismissRequest = { moreMenuExpanded = false },
                                ) {
                                    DropdownMenuItem(
                                        leadingIcon = {
                                            Icon(
                                                imageVector = if (isCdzDarkTheme) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                                                contentDescription = null,
                                            )
                                        },
                                        text = { Text(if (isCdzDarkTheme) "Светлая тема ЦДЗ" else "Тёмная тема ЦДЗ") },
                                        onClick = {
                                            moreMenuExpanded = false
                                            isCdzDarkTheme = !isCdzDarkTheme
                                        },
                                    )
                                    DropdownMenuItem(
                                        leadingIcon = { Icon(Icons.Rounded.AutoAwesome, contentDescription = null) },
                                        text = { Text("Открыть чат Gemini") },
                                        onClick = {
                                            moreMenuExpanded = false
                                            geminiLaunchRequest = ru.mesh.expressive.feature.cdz.GeminiWebLaunchRequest(
                                                title = "Google Gemini",
                                            )
                                        },
                                    )
                                    DropdownMenuItem(
                                        leadingIcon = { Icon(Icons.Rounded.OpenInBrowser, contentDescription = null) },
                                        text = { Text("Открыть в браузере") },
                                        onClick = {
                                            moreMenuExpanded = false
                                            try {
                                                val openUrl = webViewRef?.url?.takeIf { it.startsWith("http") } ?: targetUrl
                                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(openUrl))
                                                context.startActivity(intent)
                                            } catch (_: Exception) {}
                                        },
                                    )
                                }
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surface
                        )
                    )
                }
            ) { paddingValues ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                        .background(if (isCdzDarkTheme) Color(0xFF121318) else Color.White)
                ) {
                    LaunchedEffect(isCdzDarkTheme, webViewRef) {
                        val wv = webViewRef ?: return@LaunchedEffect
                        wv.setBackgroundColor(
                            if (isCdzDarkTheme) android.graphics.Color.parseColor("#121318")
                            else android.graphics.Color.WHITE
                        )
                        wv.evaluateJavascript(buildCdzDarkThemeJs(isCdzDarkTheme), null)
                    }
                    key(targetUrl, webViewInstanceKey) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            WebView(ctx).apply {
                                webViewRef = this
                                setBackgroundColor(
                                    if (isCdzDarkThemeState.value) android.graphics.Color.parseColor("#121318")
                                    else android.graphics.Color.WHITE
                                )
                                layoutParams = android.view.ViewGroup.LayoutParams(
                                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                                    android.view.ViewGroup.LayoutParams.MATCH_PARENT
                                )

                                settings.apply {
                                    javaScriptEnabled = true
                                    domStorageEnabled = true
                                    databaseEnabled = true
                                    loadWithOverviewMode = true
                                    useWideViewPort = true
                                    allowFileAccess = false
                                    allowContentAccess = false
                                    setSupportMultipleWindows(true)
                                    javaScriptCanOpenWindowsAutomatically = true
                                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                    val cleanedDefaultUa = settings.userAgentString
                                        .replace("; wv", "")
                                        .replace("wv)", ")")
                                    val isMoRegion = runCatching {
                                        viewModel.sessionManager.getActiveRegion().isRegionalFgisMesh
                                    }.getOrDefault(false)
                                    userAgentString = ru.mesh.expressive.data.repository.effectiveWebViewUserAgent(
                                        defaultUa = cleanedDefaultUa,
                                        url = targetUrl,
                                        isMoRegion = isMoRegion,
                                    )
                                }

                                // Setup cookies strictly matching official LessonMaterial WebView
                                val cookieManager = CookieManager.getInstance()
                                cookieManager.setAcceptCookie(true)
                                cookieManager.setAcceptThirdPartyCookies(this, true)

                                addJavascriptInterface(
                                    object {
                                        @JavascriptInterface
                                        fun onTasksExtracted(nonce: String?, payloadJson: String?) {
                                            if (nonce.isNullOrBlank()) return
                                            val pendingDeferred = deferredExtractionMap.remove(nonce)
                                            if (pendingDeferred != null) {
                                                pendingDeferred.complete(payloadJson)
                                                return
                                            }
                                            val expected = pendingNonceRef.get()
                                            if (nonce != expected) return
                                            pendingNonceRef.compareAndSet(expected, null)
                                            coroutineScope.launch {
                                                val wv = webViewRef
                                                val navPlan = if (wv != null) {
                                                    val navRaw = ru.mesh.expressive.feature.cdz.evaluateJsString(
                                                        wv,
                                                        ru.mesh.expressive.feature.cdz.buildCdzNavigationDiscoveryJs(),
                                                        timeoutMs = 2500L,
                                                    )
                                                    ru.mesh.expressive.feature.cdz.parseNavigationPlanJson(navRaw)
                                                } else {
                                                    null
                                                }
                                                handleCdzExtractedPayload(
                                                    context = ctx,
                                                    rawPayloadJson = payloadJson,
                                                    fallbackTitle = activeTitle.orEmpty(),
                                                    fallbackUrl = targetUrl,
                                                    webViewRef = wv,
                                                    extraStepCaptures = capturedStepPages,
                                                    observedWebMedia = observedWebMedia.toList(),
                                                    detectedStepsCount = navPlan?.steps?.size ?: 0,
                                                    detectedNavMode = navPlan?.mode ?: ru.mesh.expressive.feature.cdz.CdzNavMode.SINGLE_PAGE,
                                                    detectedProvider = navPlan?.provider.orEmpty(),
                                                    onShowDestinationSheet = { exportData ->
                                                        pendingCdzExport = exportData
                                                    }
                                                )
                                            }
                                        }

                                        @JavascriptInterface
                                        fun onPrefetchDone(nonce: String?, countStr: String?) {
                                            if (nonce.isNullOrBlank()) return
                                            deferredPrefetchMap.remove(nonce)?.complete(countStr?.toIntOrNull() ?: 0)
                                        }
                                    },
                                    "MeshCdzBridge"
                                )

                                val token = viewModel.sessionManager.authToken?.replace("Bearer ", "")?.trim() ?: ""
                                val contingentGuid = profile.contingentGuid.trim()

                                val activeRegion = viewModel.sessionManager.getActiveRegion()
                                val cookieOps = mutableListOf<Pair<String, String>>()
                                if (token.isNotBlank()) {
                                    val rolePair = if (activeRegion.isCollege) "2:32" else "2:1"
                                    val cookieTargets = listOf(
                                        activeRegion.apiSchoolUrl,
                                        activeRegion.apiBaseUrl,
                                        "https://school.mos.ru",
                                        "https://uchebnik.mos.ru"
                                    ).distinct()
                                    val cookieList = buildList {
                                        add("aupd_token=$token")
                                        add("aupd_current_role=$rolePair")
                                        if (contingentGuid.isNotBlank()) {
                                            add("student_person_id=$contingentGuid")
                                        }
                                    }
                                    cookieTargets.forEach { targetUrlStr ->
                                        val targetHost = Uri.parse(targetUrlStr).host.orEmpty().lowercase()
                                        val cookieDomain = listOf(
                                            "mos.ru",
                                            "mosreg.ru",
                                            "tatar.ru",
                                            "admoblkaluga.ru",
                                            "05edu.ru",
                                            "72to.ru",
                                            "yanao.ru",
                                            "edu35.ru",
                                            "mso51.ru",
                                            "tvobr.ru",
                                            "edurb.ru"
                                        ).firstOrNull { root ->
                                            targetHost == root || targetHost.endsWith(".$root")
                                        }?.let { ".$it" }
                                        val domainAttr = if (cookieDomain != null) "Domain=$cookieDomain; " else ""
                                        // Очищаем auth_token и token (и с Domain, и host-only), чтобы test_player.js не уводил на /catalogue?waitingForLogin
                                        cookieOps.add(targetUrlStr to "auth_token=; Path=/; Max-Age=0")
                                        cookieOps.add(targetUrlStr to "token=; Path=/; Max-Age=0")
                                        if (domainAttr.isNotEmpty()) {
                                            cookieOps.add(targetUrlStr to "auth_token=; ${domainAttr}Path=/; Max-Age=0")
                                            cookieOps.add(targetUrlStr to "token=; ${domainAttr}Path=/; Max-Age=0")
                                        }
                                        cookieList.forEach { cookie ->
                                            cookieOps.add(targetUrlStr to "$cookie; ${domainAttr}Path=/; Secure")
                                        }
                                    }
                                }

                                webViewClient = object : WebViewClient() {
                                    override fun shouldInterceptRequest(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                    ): WebResourceResponse? {
                                        val reqUrl = request?.url?.toString()
                                        if (!reqUrl.isNullOrBlank()) {
                                            val classified = ru.mesh.expressive.feature.cdz.classifyObservedMediaUrl(reqUrl)
                                            if (classified != null && observedWebMedia.none { it.url == reqUrl }) {
                                                observedWebMedia.add(
                                                    ru.mesh.expressive.feature.cdz.ObservedWebMedia(
                                                        url = reqUrl,
                                                        type = classified.first,
                                                        label = classified.second,
                                                        timestampMs = System.currentTimeMillis(),
                                                    ),
                                                )
                                            }
                                        }
                                        return null
                                    }

                                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                        val reqUri = request?.url ?: return false
                                        val scheme = reqUri.scheme.orEmpty().lowercase()
                                        if (scheme != "http" && scheme != "https") {
                                            return try {
                                                val intent = Intent(Intent.ACTION_VIEW, reqUri).apply {
                                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                }
                                                ctx.startActivity(intent)
                                                true
                                            } catch (_: Exception) {
                                                true
                                            }
                                        }
                                        val reqUrl = reqUri.toString()
                                        val isMo = runCatching {
                                            viewModel.sessionManager.getActiveRegion().isRegionalFgisMesh
                                        }.getOrDefault(false)
                                        view?.settings?.let { s ->
                                            val desiredUa = ru.mesh.expressive.data.repository.effectiveWebViewUserAgent(
                                                defaultUa = s.userAgentString,
                                                url = reqUrl,
                                                isMoRegion = isMo,
                                            )
                                            if (s.userAgentString != desiredUa) {
                                                s.userAgentString = desiredUa
                                            }
                                        }
                                        return false
                                    }

                                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                        isPageLoading = true
                                        isPageLoadingRef.set(true)
                                        loadErrorText = null
                                        if (!url.isNullOrBlank()) {
                                            val isMo = runCatching {
                                                viewModel.sessionManager.getActiveRegion().isRegionalFgisMesh
                                            }.getOrDefault(false)
                                            view?.settings?.let { s ->
                                                val desiredUa = ru.mesh.expressive.data.repository.effectiveWebViewUserAgent(
                                                    defaultUa = s.userAgentString,
                                                    url = url,
                                                    isMoRegion = isMo,
                                                )
                                                if (s.userAgentString != desiredUa) {
                                                    s.userAgentString = desiredUa
                                                }
                                            }
                                        }
                                        view?.evaluateJavascript(buildCdzNetworkHookJs(), null)
                                        view?.evaluateJavascript(buildCdzDarkThemeJs(isCdzDarkThemeState.value), null)
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        isPageLoading = false
                                        isPageLoadingRef.set(false)
                                        runCatching { CookieManager.getInstance().flush() }
                                        view?.evaluateJavascript(buildCdzNetworkHookJs(), null)
                                        view?.evaluateJavascript(buildCdzDarkThemeJs(isCdzDarkThemeState.value), null)
                                        if (url != null && url.contains("gosuslugi.ru/edu-content", ignoreCase = true)) {
                                            view?.evaluateJavascript(
                                                ru.mesh.expressive.data.repository.buildGosuslugiQrLoginHelperJs(),
                                                null,
                                            )
                                        }
                                    }

                                    override fun onReceivedHttpError(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                        errorResponse: WebResourceResponse?
                                    ) {
                                        val status = errorResponse?.statusCode ?: 0
                                        if (status >= 400) {
                                            ru.mesh.expressive.util.RegionDiagnosticsLog.log(
                                                "CDZ_WEBVIEW",
                                                "HTTP $status on ${request?.url?.host.orEmpty()}${request?.url?.encodedPath.orEmpty()}"
                                            )
                                            if (request?.isForMainFrame == true) {
                                                isPageLoading = false
                                                loadErrorText = "Сервер МЭШ вернул HTTP $status для ${request.url.host ?: "страницы"}"
                                            }
                                        }
                                    }

                                    override fun onReceivedError(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                        error: WebResourceError?
                                    ) {
                                        if (request?.isForMainFrame == true) {
                                            isPageLoading = false
                                            val desc = error?.description?.toString().orEmpty()
                                            loadErrorText = when {
                                                desc.contains("ERR_ACCESS_DENIED", ignoreCase = true) ||
                                                    desc.contains("ERR_TIMED_OUT", ignoreCase = true) ||
                                                    desc.contains("ERR_CONNECTION", ignoreCase = true) ->
                                                    "Нет доступа к ${request.url.host ?: "серверу МЭШ"} ($desc). Если включён VPN или блокировщик сети, добавьте приложение в исключения и повторите попытку."
                                                desc.isNotBlank() ->
                                                    "Не удалось открыть страницу: $desc"
                                                else ->
                                                    "Не удалось открыть страницу (код ${error?.errorCode ?: -1})"
                                            }
                                        }
                                    }

                                    override fun onRenderProcessGone(
                                        view: WebView?,
                                        detail: RenderProcessGoneDetail?
                                    ): Boolean {
                                        ru.mesh.expressive.util.RegionDiagnosticsLog.log(
                                            "CDZ_WEBVIEW",
                                            "onRenderProcessGone didCrash=${detail?.didCrash()}"
                                        )
                                        isPageLoading = false
                                        loadErrorText = "Страница ЦДЗ закрыта системой из-за нехватки памяти. Нажмите «Повторить», чтобы открыть её снова."
                                        if (webViewRef === view) {
                                            webViewRef = null
                                        }
                                        runCatching {
                                            (view?.parent as? android.view.ViewGroup)?.removeView(view)
                                            view?.destroy()
                                        }
                                        return true
                                    }
                                }

                                webChromeClient = object : WebChromeClient() {
                                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                        progress = newProgress
                                        if (newProgress >= 100) {
                                            isPageLoading = false
                                            isPageLoadingRef.set(false)
                                        }
                                    }

                                    override fun onCreateWindow(
                                        view: WebView?,
                                        isDialog: Boolean,
                                        isUserGesture: Boolean,
                                        resultMsg: android.os.Message?
                                    ): Boolean {
                                        val mainView = view ?: return false
                                        val hitExtra = mainView.hitTestResult.extra
                                        if (!hitExtra.isNullOrBlank() &&
                                            (hitExtra.startsWith("http://") || hitExtra.startsWith("https://"))
                                        ) {
                                            mainView.loadUrl(hitExtra)
                                            return false
                                        }
                                        val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                                        val tempWebView = WebView(mainView.context)
                                        var handled = false
                                        val forwardToMain: (String?) -> Unit = { newUrl ->
                                            if (!handled && !newUrl.isNullOrBlank() && newUrl != "about:blank") {
                                                handled = true
                                                mainView.post { mainView.loadUrl(newUrl) }
                                                tempWebView.post { tempWebView.destroy() }
                                            }
                                        }
                                        tempWebView.webViewClient = object : WebViewClient() {
                                            override fun shouldOverrideUrlLoading(
                                                wv: WebView?,
                                                request: WebResourceRequest?
                                            ): Boolean {
                                                val reqUrl = request?.url?.toString()
                                                forwardToMain(reqUrl)
                                                return true
                                            }

                                            override fun onPageStarted(
                                                wv: WebView?,
                                                url: String?,
                                                favicon: Bitmap?
                                            ) {
                                                forwardToMain(url)
                                            }
                                        }
                                        transport.webView = tempWebView
                                        resultMsg.sendToTarget()
                                        return true
                                    }
                                }

                                if (cookieOps.isEmpty()) {
                                    loadUrl(targetUrl)
                                } else {
                                    var remaining = cookieOps.size
                                    var started = false
                                    val triggerLoad = {
                                        if (!started) {
                                            started = true
                                            post {
                                                runCatching {
                                                    cookieManager.flush()
                                                    loadUrl(targetUrl)
                                                }
                                            }
                                        }
                                    }
                                    cookieOps.forEach { (u, c) ->
                                        cookieManager.setCookie(u, c) {
                                            remaining -= 1
                                            if (remaining <= 0) {
                                                triggerLoad()
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    )
                    }

                    if (loadErrorText != null) {
                        Surface(
                            modifier = Modifier.fillMaxSize(),
                            color = MaterialTheme.colorScheme.surface
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(24.dp),
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = "Страница не загрузилась",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = loadErrorText!!,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(modifier = Modifier.height(16.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Button(onClick = {
                                        loadErrorText = null
                                        if (webViewRef != null) {
                                            webViewRef?.reload()
                                        } else {
                                            webViewInstanceKey++
                                        }
                                    }) {
                                        Text("Повторить")
                                    }
                                    OutlinedButton(onClick = {
                                        try {
                                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl))
                                            context.startActivity(intent)
                                        } catch (_: Exception) {}
                                    }) {
                                        Text("В браузере")
                                    }
                                }
                            }
                        }
                    }

                    if (isPageLoading && progress < 100) {
                        LinearProgressIndicator(
                            progress = { progress / 100f },
                            modifier = Modifier
                                .fillMaxWidth()
                                .align(Alignment.TopCenter),
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    autoCollectProgress?.let { prog ->
                        Surface(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            shape = RoundedCornerShape(22.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            tonalElevation = 8.dp,
                            shadowElevation = 6.dp,
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Автосбор всего ЦДЗ в PDF",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                        Text(
                                            text = prog.statusText,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    FilledTonalButton(
                                        onClick = { autoCollectCancelRef.set(true) },
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.StopCircle,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Стоп и PDF")
                                    }
                                }
                                if (prog.totalSteps != null && prog.totalSteps > 0) {
                                    LinearProgressIndicator(
                                        progress = {
                                            (prog.currentStep.toFloat() / prog.totalSteps.toFloat()).coerceIn(0f, 1f)
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                } else {
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                }
                            }
                        }
                    }
                }
            }

            pendingCdzExport?.let { exportData ->
                CdzImageDestinationSheet(
                    imagesCount = exportData.preparedImages.size,
                    mediaCount = exportData.mediaAttachments.size,
                    taskCount = exportData.taskCount,
                    detectedStepsCount = exportData.detectedStepsCount,
                    detectedNavMode = exportData.detectedNavMode,
                    detectedProvider = exportData.detectedProvider,
                    manualCapturesCount = capturedStepPages.size,
                    onDismiss = { pendingCdzExport = null },
                    onSolveInGemini = {
                        pendingCdzExport = null
                        val uris = exportData.preparedImages.map { it.uri }
                        geminiLaunchRequest = ru.mesh.expressive.feature.cdz.GeminiWebLaunchRequest(
                            prompt = exportData.formattedText,
                            attachmentUris = uris,
                            title = "Gemini • ${exportData.title.ifBlank { activeTitle.orEmpty() }.ifBlank { "ЦДЗ" }}",
                        )
                    },
                    onAutoCollectAllPagesPdf = {
                        pendingCdzExport = null
                        launchFullAutoPdfExport()
                    },
                    onCaptureManualFrame = {
                        pendingCdzExport = null
                        val wv = webViewRef ?: return@CdzImageDestinationSheet
                        coroutineScope.launch {
                            val shot = captureWebViewToPreparedImage(context, wv, capturedStepPages.size + 1)
                            if (shot != null) {
                                capturedStepPages = capturedStepPages + shot
                                Toast.makeText(
                                    context,
                                    "Кадр ${capturedStepPages.size} добавлен. Нажмите PDF в шапке для сборки",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            } else {
                                Toast.makeText(context, "Не удалось снять кадр страницы", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    onSavePdf = {
                        pendingCdzExport = null
                        capturedStepPages = emptyList()
                        coroutineScope.launch {
                            Toast.makeText(context, "Собираем PDF текущей страницы...", Toast.LENGTH_SHORT).show()
                            val resolvedPdfTitle = exportData.title.ifBlank { activeTitle.orEmpty() }.ifBlank { "ЦДЗ" }
                            val pdfResult = ru.mesh.expressive.feature.cdz.exportCdzToPdfAndMedia(
                                context = context,
                                title = resolvedPdfTitle,
                                formattedText = exportData.formattedText,
                                preparedImages = exportData.preparedImages,
                                mediaAttachments = exportData.mediaAttachments,
                                refererUrl = exportData.pageUrl.ifBlank { targetUrl },
                            )
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("ЦДЗ задания", exportData.formattedText))
                            val msg = buildString {
                                append("PDF сохранён: ${pdfResult.pdfFileName}")
                                if (pdfResult.imagesEmbedded > 0) append(" • фото: ${pdfResult.imagesEmbedded}")
                                if (pdfResult.audioTotal > 0) append(" • аудио: ${pdfResult.audioSaved}/${pdfResult.audioTotal}")
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                            ru.mesh.expressive.feature.cdz.shareOrOpenCdzPdf(
                                context = context,
                                shareUri = pdfResult.shareUri,
                                title = resolvedPdfTitle,
                            )
                        }
                    },
                    onSaveToGallery = {
                        pendingCdzExport = null
                        coroutineScope.launch {
                            val savedCount = withContext(Dispatchers.IO) {
                                saveCdzImagesToGallery(context, exportData.preparedImages)
                            }
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("ЦДЗ задания", exportData.formattedText))
                            val msg = if (savedCount > 0) {
                                "Сохранено в галерею: $savedCount фото. Текст промпта скопирован"
                            } else {
                                "Не удалось сохранить фото, текст промпта скопирован"
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                        }
                    },
                    onCopyToClipboardHistory = {
                        pendingCdzExport = null
                        coroutineScope.launch {
                            copyCdzImagesAndTextToClipboard(context, exportData)
                        }
                    },
                    onCopyTextOnly = {
                        pendingCdzExport = null
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("ЦДЗ задания", exportData.formattedText))
                        Toast.makeText(
                            context,
                            if (exportData.taskCount > 0) "Скопировано заданий: ${exportData.taskCount} (только текст)" else "Текст заданий скопирован",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                )
            }

            geminiLaunchRequest?.let { req ->
                ru.mesh.expressive.feature.cdz.GeminiWebDialog(
                    request = req,
                    onDismiss = { geminiLaunchRequest = null },
                )
            }
        }
    }
}

@Composable
fun AiCopyTasksIcon(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.size(26.dp),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Rounded.SmartToy,
            contentDescription = "Копировать задания в JSON для ИИ",
            modifier = Modifier
                .size(21.dp)
                .align(Alignment.TopStart)
        )
        Box(
            modifier = Modifier
                .size(13.dp)
                .align(Alignment.BottomEnd)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surface),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.ContentCopy,
                contentDescription = null,
                modifier = Modifier.size(9.dp)
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
fun AiCopyTasksIconPreview() {
    MaterialTheme {
        Surface(modifier = Modifier.padding(16.dp)) {
            AiCopyTasksIcon()
        }
    }
}

internal data class PreparedCdzImage(
    val uri: Uri,
    val fileName: String,
    val tag: String = "",
    val sourceUrl: String = "",
)

internal data class PendingCdzExportData(
    val formattedText: String,
    val taskCount: Int,
    val preparedImages: List<PreparedCdzImage>,
    val failedCount: Int,
    val title: String = "",
    val pageUrl: String = "",
    val mediaAttachments: List<ru.mesh.expressive.feature.cdz.CdzMediaAttachment> = emptyList(),
    val detectedStepsCount: Int = 0,
    val detectedNavMode: ru.mesh.expressive.feature.cdz.CdzNavMode = ru.mesh.expressive.feature.cdz.CdzNavMode.SINGLE_PAGE,
    val detectedProvider: String = "",
)

private val cdzImageOkHttpClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
}

private suspend fun captureWebViewToPreparedImage(
    context: Context,
    webView: WebView?,
    stepNumber: Int,
): PreparedCdzImage? = withContext(Dispatchers.Main) {
    val wv = webView ?: return@withContext null
    val w = wv.width
    val h = wv.height
    if (w <= 0 || h <= 0) return@withContext null
    runCatching {
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        wv.draw(canvas)
        withContext(Dispatchers.IO) {
            try {
                val dir = File(context.cacheDir, "cdz_images").apply { mkdirs() }
                val fileName = "cdz_step_${stepNumber}_${System.currentTimeMillis()}.png"
                val file = File(dir, fileName)
                file.outputStream().use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 95, out)
                }
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                PreparedCdzImage(uri = uri, fileName = fileName)
            } finally {
                bitmap.recycle()
            }
        }
    }.getOrNull()
}

private suspend fun handleCdzExtractedPayload(
    context: Context,
    rawPayloadJson: String?,
    fallbackTitle: String,
    fallbackUrl: String,
    webViewRef: WebView? = null,
    extraStepCaptures: List<PreparedCdzImage> = emptyList(),
    observedWebMedia: List<ru.mesh.expressive.feature.cdz.ObservedWebMedia> = emptyList(),
    detectedStepsCount: Int = 0,
    detectedNavMode: ru.mesh.expressive.feature.cdz.CdzNavMode = ru.mesh.expressive.feature.cdz.CdzNavMode.SINGLE_PAGE,
    detectedProvider: String = "",
    onShowDestinationSheet: (PendingCdzExportData) -> Unit
) {
    if (rawPayloadJson.isNullOrBlank() || rawPayloadJson == "null") {
        withContext(Dispatchers.Main) {
            Toast.makeText(context, "Не удалось извлечь задания со страницы", Toast.LENGTH_SHORT).show()
        }
        return
    }

    val root = try {
        JSONObject(rawPayloadJson)
    } catch (_: Exception) {
        withContext(Dispatchers.Main) {
            Toast.makeText(context, "Ошибка разбора данных со страницы", Toast.LENGTH_SHORT).show()
        }
        return
    }

    val tasksArr = root.optJSONArray("tasks")
    val rawText = root.optString("rawText", "")
    val hasCrossOriginIframe = root.optBoolean("hasCrossOriginIframe", false)
    if ((tasksArr == null || tasksArr.length() == 0) && rawText.isBlank() && !hasCrossOriginIframe && extraStepCaptures.isEmpty()) {
        withContext(Dispatchers.Main) {
            Toast.makeText(context, "На текущей странице задания не найдены", Toast.LENGTH_SHORT).show()
        }
        return
    }

    val imageDescriptors = root.optJSONArray("images") ?: JSONArray()
    val pageUrl = root.optString("url").ifBlank { fallbackUrl }
    val imagePrepResult = withContext(Dispatchers.IO) {
        prepareCdzImagesForClipboard(
            context = context,
            imagesArray = imageDescriptors,
            refererUrl = pageUrl,
            maxImages = ru.mesh.expressive.feature.cdz.MAX_PDF_IMAGES_PER_EXPORT,
        )
    }
    val autoCapturedShot = if (
        extraStepCaptures.isEmpty() &&
        (hasCrossOriginIframe || (imagePrepResult.prepared.isEmpty() && (tasksArr == null || tasksArr.length() == 0) && rawText.length < 320))
    ) {
        captureWebViewToPreparedImage(context, webViewRef, 1)
    } else {
        null
    }
    val preparedImages = buildList {
        addAll(extraStepCaptures)
        if (autoCapturedShot != null) add(autoCapturedShot)
        addAll(imagePrepResult.prepared)
    }

    val title = root.optString("title").ifBlank { fallbackTitle }
    val tasksGsonArray = tasksArr?.let {
        runCatching { com.google.gson.JsonParser.parseString(it.toString()).asJsonArray }.getOrNull()
    }
    val formattedText = formatStructuredCdzText(
        title = title,
        tasks = tasksGsonArray,
        rawText = rawText,
        copiedImagesCount = preparedImages.size,
        failedImageLinks = imagePrepResult.failedLinks
    )
    val taskCount = tasksArr?.length() ?: 0
    val failedCount = imagePrepResult.failedLinks.size
    val mediaArr = root.optJSONArray("media")
    val mediaByUrl = LinkedHashMap<String, ru.mesh.expressive.feature.cdz.CdzMediaAttachment>()
    if (mediaArr != null) {
        for (i in 0 until mediaArr.length()) {
            val m = mediaArr.optJSONObject(i) ?: continue
            val mUrl = m.optString("url").trim()
            if (mUrl.startsWith("http://") || mUrl.startsWith("https://")) {
                mediaByUrl.putIfAbsent(
                    mUrl,
                    ru.mesh.expressive.feature.cdz.CdzMediaAttachment(
                        url = mUrl,
                        type = m.optString("type", "audio").ifBlank { "audio" },
                        label = m.optString("label", "Медиа ${i + 1}").ifBlank { "Медиа ${i + 1}" },
                    ),
                )
            }
        }
    }
    observedWebMedia.forEach { obs ->
        mediaByUrl.putIfAbsent(
            obs.url,
            ru.mesh.expressive.feature.cdz.CdzMediaAttachment(
                url = obs.url,
                type = obs.type,
                label = obs.label,
            ),
        )
    }
    val mediaAttachments = mediaByUrl.values.toList()

    withContext(Dispatchers.Main) {
        onShowDestinationSheet(
            PendingCdzExportData(
                formattedText = formattedText,
                taskCount = taskCount,
                preparedImages = preparedImages,
                failedCount = failedCount,
                title = title,
                pageUrl = pageUrl,
                mediaAttachments = mediaAttachments,
                detectedStepsCount = detectedStepsCount,
                detectedNavMode = detectedNavMode,
                detectedProvider = detectedProvider,
            )
        )
    }
}

internal suspend fun copyCdzImagesAndTextToClipboard(
    context: Context,
    exportData: PendingCdzExportData
) {
    withContext(Dispatchers.Main) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        for (idx in exportData.preparedImages.indices) {
            val img = exportData.preparedImages[idx]
            try {
                clipboard.setPrimaryClip(
                    ClipData.newUri(context.contentResolver, "ЦДЗ изображение ${idx + 1}", img.uri)
                )
                delay(350L)
            } catch (_: Exception) {
            }
        }
        if (exportData.preparedImages.isNotEmpty()) {
            delay(350L)
        }
        clipboard.setPrimaryClip(ClipData.newPlainText("ЦДЗ задания", exportData.formattedText))

        val toastMsg = if (exportData.taskCount > 0) {
            "Скопировано заданий: ${exportData.taskCount}, фото: ${exportData.preparedImages.size}. Текст в буфере, фото — в истории буфера"
        } else {
            "Текст и фото (${exportData.preparedImages.size}) скопированы. Фото — в истории буфера"
        }
        Toast.makeText(context, toastMsg, Toast.LENGTH_LONG).show()
    }
}

internal fun saveCdzImagesToGallery(
    context: Context,
    images: List<PreparedCdzImage>
): Int {
    var saved = 0
    val resolver = context.contentResolver
    for (img in images) {
        try {
            val mime = when (img.fileName.substringAfterLast('.', "").lowercase()) {
                "jpg", "jpeg" -> "image/jpeg"
                "webp" -> "image/webp"
                else -> "image/png"
            }
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, img.fileName)
                put(MediaStore.Images.Media.MIME_TYPE, mime)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/MeshExpressive")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val outUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: continue
            resolver.openOutputStream(outUri)?.use { out ->
                resolver.openInputStream(img.uri)?.use { input ->
                    input.copyTo(out)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val doneValues = ContentValues().apply {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }
                resolver.update(outUri, doneValues, null, null)
            }
            saved++
        } catch (_: Exception) {
        }
    }
    return saved
}

@Composable
internal fun CdzImageDestinationSheet(
    imagesCount: Int,
    mediaCount: Int = 0,
    taskCount: Int,
    detectedStepsCount: Int = 0,
    detectedNavMode: ru.mesh.expressive.feature.cdz.CdzNavMode = ru.mesh.expressive.feature.cdz.CdzNavMode.SINGLE_PAGE,
    detectedProvider: String = "",
    manualCapturesCount: Int = 0,
    onDismiss: () -> Unit,
    onSolveInGemini: () -> Unit = {},
    onAutoCollectAllPagesPdf: () -> Unit = {},
    onCaptureManualFrame: () -> Unit = {},
    onSavePdf: () -> Unit,
    onSaveToGallery: () -> Unit,
    onCopyToClipboardHistory: () -> Unit,
    onCopyTextOnly: () -> Unit
) {
    androidx.activity.compose.BackHandler(onBack = onDismiss)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.52f))
            .clickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            ),
        contentAlignment = Alignment.BottomCenter
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                ),
            shape = ExpressiveBottomSheetShape,
            color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 1f),
            tonalElevation = 6.dp
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 32.dp, height = 4.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f))
                    )
                }
                CdzImageDestinationSheetContent(
                    imagesCount = imagesCount,
                    mediaCount = mediaCount,
                    taskCount = taskCount,
                    detectedStepsCount = detectedStepsCount,
                    detectedNavMode = detectedNavMode,
                    detectedProvider = detectedProvider,
                    manualCapturesCount = manualCapturesCount,
                    onSolveInGemini = onSolveInGemini,
                    onAutoCollectAllPagesPdf = onAutoCollectAllPagesPdf,
                    onCaptureManualFrame = onCaptureManualFrame,
                    onSavePdf = onSavePdf,
                    onSaveToGallery = onSaveToGallery,
                    onCopyToClipboardHistory = onCopyToClipboardHistory,
                    onCopyTextOnly = onCopyTextOnly
                )
            }
        }
    }
}

@Composable
private fun CdzImageDestinationSheetContent(
    imagesCount: Int,
    mediaCount: Int = 0,
    taskCount: Int,
    detectedStepsCount: Int = 0,
    detectedNavMode: ru.mesh.expressive.feature.cdz.CdzNavMode = ru.mesh.expressive.feature.cdz.CdzNavMode.SINGLE_PAGE,
    detectedProvider: String = "",
    manualCapturesCount: Int = 0,
    onSolveInGemini: () -> Unit = {},
    onAutoCollectAllPagesPdf: () -> Unit = {},
    onCaptureManualFrame: () -> Unit = {},
    onSavePdf: () -> Unit = {},
    onSaveToGallery: () -> Unit,
    onCopyToClipboardHistory: () -> Unit,
    onCopyTextOnly: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.PictureAsPdf,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Экспорт заданий ЦДЗ",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = buildString {
                        if (detectedProvider.isNotBlank()) append("$detectedProvider • ")
                        if (detectedStepsCount > 1) {
                            append("Найдено страниц/заданий: $detectedStepsCount")
                        } else if (detectedNavMode == ru.mesh.expressive.feature.cdz.CdzNavMode.NEXT_BUTTON) {
                            append("Многостраничное ЦДЗ (кнопка «Далее»)")
                        } else if (taskCount > 0) {
                            append("Заданий: $taskCount")
                        } else {
                            append("Страница готова к экспорту")
                        }
                        if (imagesCount > 0) append(" • фото: $imagesCount")
                        if (mediaCount > 0) append(" • аудио/медиа: $mediaCount")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        val hasImgs = imagesCount > 0
        val segCount = if (hasImgs) 7 else 5
        val autoTitle = when {
            detectedStepsCount > 1 -> "Скачать ВСЁ ЦДЗ в PDF (автосбор $detectedStepsCount стр.)"
            detectedNavMode == ru.mesh.expressive.feature.cdz.CdzNavMode.NEXT_BUTTON -> "Скачать ВСЁ ЦДЗ в PDF (автопроход страниц)"
            else -> "Скачать ВСЁ ЦДЗ в PDF (полный захват + скролл)"
        }
        val autoSubtitle = when {
            detectedStepsCount > 1 -> "Автоматически пройдёт все $detectedStepsCount заданий/страниц, соберёт фото и аудио в 1 PDF"
            detectedNavMode == ru.mesh.expressive.feature.cdz.CdzNavMode.NEXT_BUTTON -> "Пройдёт все следующие страницы по кнопке «Далее» и склеит в единый PDF"
            else -> "Соберёт все задания из API/страницы с прокруткой, фото и аудио в Downloads/MeshExpressive"
        }
        var curIdx = 0
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            CdzDestinationSegmentItem(
                index = curIdx++,
                count = segCount,
                icon = Icons.Rounded.AutoAwesome,
                title = "Решить во встроенном Gemini (веб-аккаунт)",
                subtitle = "Откроет gemini.google.com с твоим Google-аккаунтом, вставит задание и подготовит скрин",
                highlighted = true,
                onClick = onSolveInGemini
            )
            CdzDestinationSegmentItem(
                index = curIdx++,
                count = segCount,
                icon = Icons.Rounded.PictureAsPdf,
                title = autoTitle,
                subtitle = autoSubtitle,
                highlighted = false,
                onClick = onAutoCollectAllPagesPdf
            )
            CdzDestinationSegmentItem(
                index = curIdx++,
                count = segCount,
                icon = Icons.Rounded.Description,
                title = if (manualCapturesCount > 0) {
                    "Скачать PDF текущей стр. (+$manualCapturesCount ручн. кадр.)"
                } else {
                    "Скачать PDF только текущей страницы"
                },
                subtitle = "Быстро сохранить только открытый экран без перехода по другим страницам",
                highlighted = false,
                onClick = onSavePdf
            )
            CdzDestinationSegmentItem(
                index = curIdx++,
                count = segCount,
                icon = Icons.Rounded.PhotoLibrary,
                title = if (manualCapturesCount > 0) {
                    "Добавить кадр вручную (+1, сейчас: $manualCapturesCount)"
                } else {
                    "Добавить кадр вручную в PDF (+1)"
                },
                subtitle = "Если нужно вручную дощёлкать нестандартную вкладку или всплывающее окно",
                highlighted = false,
                onClick = onCaptureManualFrame
            )
            if (hasImgs) {
                CdzDestinationSegmentItem(
                    index = curIdx++,
                    count = segCount,
                    icon = Icons.Rounded.PhotoLibrary,
                    title = "Сохранить фото в галерею + текст в буфер",
                    subtitle = "Фото в Pictures/MeshExpressive, удобно для любых нейросетей",
                    highlighted = false,
                    onClick = onSaveToGallery
                )
                CdzDestinationSegmentItem(
                    index = curIdx++,
                    count = segCount,
                    icon = Icons.Rounded.ContentCopy,
                    title = "В историю буфера обмена (Gboard)",
                    subtitle = "Фото по очереди в буфер, затем текст задания",
                    highlighted = false,
                    onClick = onCopyToClipboardHistory
                )
            }
            CdzDestinationSegmentItem(
                index = curIdx,
                count = segCount,
                icon = Icons.Rounded.ContentCopy,
                title = "Скопировать только текст",
                subtitle = "Без сохранения картинок и PDF на устройство",
                highlighted = false,
                onClick = onCopyTextOnly
            )
        }
    }
}

@Composable
private fun CdzDestinationSegmentItem(
    index: Int,
    count: Int,
    icon: ImageVector,
    title: String,
    subtitle: String,
    highlighted: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(expressiveSheetSegmentShape(index, count))
            .clickable(onClick = onClick),
        shape = expressiveSheetSegmentShape(index, count),
        color = if (highlighted) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (highlighted) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHighest
                },
                modifier = Modifier.size(38.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (highlighted) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Preview(showBackground = true, widthDp = 412, uiMode = Configuration.UI_MODE_NIGHT_NO)
@Composable
fun CdzImageDestinationSheetLightPreview() {
    MeshExpressiveTheme(darkTheme = false, dynamicColor = false, accentId = "MONOCHROME") {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            CdzImageDestinationSheetContent(
                imagesCount = 3,
                taskCount = 12,
                onSaveToGallery = {},
                onCopyToClipboardHistory = {},
                onCopyTextOnly = {}
            )
        }
    }
}

@Preview(showBackground = true, widthDp = 412, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun CdzImageDestinationSheetDarkPreview() {
    MeshExpressiveTheme(darkTheme = true, dynamicColor = false, accentId = "MONOCHROME") {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            CdzImageDestinationSheetContent(
                imagesCount = 3,
                taskCount = 12,
                onSaveToGallery = {},
                onCopyToClipboardHistory = {},
                onCopyTextOnly = {}
            )
        }
    }
}

internal data class PreparedCdzImagesResult(
    val prepared: List<PreparedCdzImage>,
    val failedLinks: List<Pair<String, String>>
)

internal fun prepareCdzImagesForClipboard(
    context: Context,
    imagesArray: JSONArray,
    refererUrl: String,
    maxImages: Int = 48,
): PreparedCdzImagesResult {
    if (imagesArray.length() == 0) return PreparedCdzImagesResult(emptyList(), emptyList())
    val dir = File(context.cacheDir, "cdz_clipboard").apply {
        mkdirs()
        // Чистим устаревшие временные изображения (> 1 часа)
        val cutoff = System.currentTimeMillis() - 3600_000L
        listFiles()?.forEach { f -> if (f.lastModified() < cutoff) runCatching { f.delete() } }
    }

    val result = mutableListOf<PreparedCdzImage>()
    val failedLinks = mutableListOf<Pair<String, String>>()
    val cookieManager = runCatching { CookieManager.getInstance() }.getOrNull()
    val limit = minOf(imagesArray.length(), maxImages.coerceAtLeast(1))
    val stamp = System.currentTimeMillis()
    val browserUa = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

    for (i in 0 until limit) {
        val item = imagesArray.optJSONObject(i) ?: continue
        val dataUrl = item.optString("dataUrl", "")
        val url = item.optString("url", "")
        val tag = item.optString("tag", "Изображение ${i + 1}").ifBlank { "Изображение ${i + 1}" }

        var bytes: ByteArray? = null
        var ext = "png"

        if (dataUrl.startsWith("data:", ignoreCase = true) && dataUrl.contains(";base64,")) {
            val mimePart = dataUrl.substringAfter("data:").substringBefore(";base64,").lowercase()
            val b64 = dataUrl.substringAfter(";base64,").trim()
            ext = mimeToExt(mimePart)
            bytes = runCatching { Base64.decode(b64, Base64.DEFAULT) }.getOrNull()
        }

        if (bytes == null && (url.startsWith("http://") || url.startsWith("https://"))) {
            try {
                val cookies = listOfNotNull(
                    cookieManager?.getCookie(url)?.takeIf { it.isNotBlank() },
                    cookieManager?.getCookie(refererUrl)?.takeIf { it.isNotBlank() },
                    cookieManager?.getCookie("https://uchebnik.mos.ru")?.takeIf { it.isNotBlank() },
                    cookieManager?.getCookie("https://school.mos.ru")?.takeIf { it.isNotBlank() }
                ).firstOrNull()
                val reqBuilder = Request.Builder()
                    .url(url)
                    .header("Referer", refererUrl)
                    .header("User-Agent", browserUa)
                    .header("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
                if (!cookies.isNullOrBlank()) {
                    reqBuilder.header("Cookie", cookies)
                }
                cdzImageOkHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                    val contentType = resp.header("Content-Type").orEmpty().lowercase()
                    if (resp.isSuccessful && !contentType.contains("text/html")) {
                        ext = mimeToExt(contentType, fallbackUrl = url)
                        bytes = resp.body?.bytes()
                    }
                }
            } catch (_: Exception) {
            }
        }

        val finalBytes = bytes
        var saved = false
        if (finalBytes != null && finalBytes.isNotEmpty()) {
            val file = File(dir, "cdz_img_${stamp}_${i + 1}.$ext")
            try {
                file.writeBytes(finalBytes)
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                result.add(PreparedCdzImage(uri = uri, fileName = file.name, tag = tag, sourceUrl = url))
                saved = true
            } catch (_: Exception) {
            }
        }
        if (!saved && (url.startsWith("http://") || url.startsWith("https://"))) {
            failedLinks.add(tag to url)
        }
    }
    return PreparedCdzImagesResult(prepared = result, failedLinks = failedLinks)
}

private fun mimeToExt(mime: String, fallbackUrl: String = ""): String {
    return when {
        mime.contains("jpeg") || mime.contains("jpg") -> "jpg"
        mime.contains("webp") -> "webp"
        mime.contains("gif") -> "gif"
        mime.contains("png") -> "png"
        fallbackUrl.contains(".jpg", ignoreCase = true) || fallbackUrl.contains(".jpeg", ignoreCase = true) -> "jpg"
        fallbackUrl.contains(".webp", ignoreCase = true) -> "webp"
        fallbackUrl.contains(".gif", ignoreCase = true) -> "gif"
        else -> "png"
    }
}

private fun formatOptionLabel(index: Int): String {
    return if (index < 26) {
        ('a' + index).toString()
    } else {
        (index + 1).toString()
    }
}

private fun humanizeAnswerType(rawType: String): String {
    return when (rawType) {
        "answer/single" -> "Выбор одного варианта"
        "answer/multiple" -> "Выбор нескольких вариантов"
        "answer/number" -> "Числовой ответ"
        "answer/number/interval" -> "Числовой интервал"
        "answer/string" -> "Краткий текстовый ответ"
        "answer/string/multiple" -> "Несколько текстовых ответов"
        "answer/free" -> "Свободный развёрнутый ответ"
        "answer/order" -> "Установление порядка"
        "answer/order/multiple" -> "Упорядочивание по группам"
        "answer/groups" -> "Распределение по группам"
        "answer/match" -> "Сопоставление (пары)"
        "answer/match/timeline" -> "Хронология / сопоставление дат"
        "answer/match/rebus" -> "Ребус / сопоставление"
        "answer/table" -> "Заполнение таблицы"
        "answer/grid" -> "Сетка / таблица"
        "answer/inline/choice/single" -> "Выбор в тексте (выпадающие списки)"
        "answer/gap/match/text" -> "Заполнение пропусков из списка"
        "answer/gap/text/input" -> "Ввод ответа в пропуски текста"
        "answer/color/match" -> "Цветовое выделение текста"
        "answer/gap/match/text/image" -> "Сопоставление текста и изображения"
        "answer/text/line_highlighting/match" -> "Выделение фрагментов текста"
        "answer/gap/match/background/image" -> "Метки на изображении"
        "answer/gap/match/background/image/selection" -> "Выбор областей на изображении"
        else -> rawType.ifBlank { "Задание" }
    }
}

private fun com.google.gson.JsonObject.str(key: String): String {
    val el = get(key) ?: return ""
    return if (el.isJsonNull) "" else runCatching { el.asString }.getOrDefault("")
}

private fun com.google.gson.JsonObject.arr(key: String): com.google.gson.JsonArray? {
    val el = get(key) ?: return null
    return if (el.isJsonArray) el.asJsonArray else null
}

private fun com.google.gson.JsonObject.obj(key: String): com.google.gson.JsonObject? {
    val el = get(key) ?: return null
    return if (el.isJsonObject) el.asJsonObject else null
}

internal fun formatStructuredCdzText(
    title: String,
    tasks: com.google.gson.JsonArray?,
    rawText: String,
    copiedImagesCount: Int,
    failedImageLinks: List<Pair<String, String>> = emptyList(),
    includeAiPromptFooter: Boolean = true,
): String {
    val sb = StringBuilder()
    if (title.isNotBlank()) {
        sb.appendLine("Задания ЦДЗ: $title")
    } else if (includeAiPromptFooter) {
        sb.appendLine("Задания ЦДЗ")
    }
    if (copiedImagesCount > 0 && includeAiPromptFooter) {
        sb.appendLine("Изображения в буфере обмена: $copiedImagesCount шт.")
    }

    if (tasks != null && tasks.size() > 0) {
        for (i in 0 until tasks.size()) {
            val t = tasks[i]?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
            val num = t.str("number").takeIf { it.isNotBlank() } ?: (i + 1).toString()
            val groupTitle = t.str("groupTitle").trim()
            val rawType = t.str("answerType").trim()
            val typeLabel = humanizeAnswerType(rawType)

            sb.appendLine()
            sb.append("--- Задание $num [$typeLabel] ---")
            if (groupTitle.isNotBlank()) {
                sb.append(" (Блок: $groupTitle)")
            }
            sb.appendLine()

            val text = t.str("text").trim()
            if (text.isNotBlank()) {
                sb.appendLine("Условие:")
                sb.appendLine(text)
            }

            val imgTags = t.arr("imageTags")
            if (imgTags != null && imgTags.size() > 0) {
                val labels = imgTags.mapNotNull { el ->
                    if (el.isJsonNull) null else runCatching { el.asString }.getOrNull()?.takeIf { it.isNotBlank() }
                }
                if (labels.isNotEmpty()) {
                    sb.appendLine("Изображения: ${labels.joinToString(", ")}")
                }
            }

            // 1. Обычные варианты (single, multiple, order, gap/match, ...)
            val options = t.arr("options")
            if (options != null && options.size() > 0) {
                sb.appendLine("Варианты ответа:")
                for (oIdx in 0 until options.size()) {
                    val optStr = formatOptionElement(options[oIdx])
                    if (optStr.isNotBlank()) {
                        sb.appendLine("${formatOptionLabel(oIdx)}) $optStr")
                    }
                }
            }

            // 2. Сопоставление (match, timeline, rebus)
            val matching = t.obj("matching")
            if (matching != null) {
                val leftArr = matching.arr("left")
                val rightArr = matching.arr("right")
                val leftLabel = matching.str("leftLabel").ifBlank { "Левая часть" }
                val rightLabel = matching.str("rightLabel").ifBlank { "Правая часть" }
                if (leftArr != null && leftArr.size() > 0) {
                    sb.appendLine("$leftLabel:")
                    for (lIdx in 0 until leftArr.size()) {
                        val s = formatOptionElement(leftArr[lIdx])
                        if (s.isNotBlank()) sb.appendLine("${lIdx + 1}) $s")
                    }
                }
                if (rightArr != null && rightArr.size() > 0) {
                    sb.appendLine("$rightLabel:")
                    for (rIdx in 0 until rightArr.size()) {
                        val s = formatOptionElement(rightArr[rIdx])
                        if (s.isNotBlank()) sb.appendLine("${formatOptionLabel(rIdx)}) $s")
                    }
                }
            }

            // 3. Распределение по группам (answer/groups)
            val groupsObj = t.obj("groupsData")
            if (groupsObj != null) {
                val cats = groupsObj.arr("categories")
                val items = groupsObj.arr("items")
                if (cats != null && cats.size() > 0) {
                    sb.appendLine("Группы / категории:")
                    for (cIdx in 0 until cats.size()) {
                        sb.appendLine("${cIdx + 1}) ${formatOptionElement(cats[cIdx])}")
                    }
                }
                if (items != null && items.size() > 0) {
                    sb.appendLine("Элементы для распределения:")
                    for (eIdx in 0 until items.size()) {
                        sb.appendLine("${formatOptionLabel(eIdx)}) ${formatOptionElement(items[eIdx])}")
                    }
                }
            }

            // 4. Несколько последовательностей (order/multiple)
            val orderGroups = t.arr("orderGroups")
            if (orderGroups != null && orderGroups.size() > 0) {
                sb.appendLine("Группы для упорядочивания:")
                for (gIdx in 0 until orderGroups.size()) {
                    val grp = orderGroups[gIdx]?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                    val grpTitle = grp.str("title").ifBlank { "Группа ${gIdx + 1}" }
                    sb.appendLine("  $grpTitle:")
                    val gOpts = grp.arr("options")
                    if (gOpts != null) {
                        for (oIdx in 0 until gOpts.size()) {
                            sb.appendLine("  ${formatOptionLabel(oIdx)}) ${formatOptionElement(gOpts[oIdx])}")
                        }
                    }
                }
            }

            // 5. Пропуски и выпадающие списки (inline_choice, gap_match, gap_keyboard)
            val gaps = t.arr("gaps")
            if (gaps != null && gaps.size() > 0) {
                sb.appendLine("Позиции / пропуски:")
                for (gIdx in 0 until gaps.size()) {
                    val gap = gaps[gIdx]?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                    val posNum = runCatching { gap.get("positionIndex")?.asInt }.getOrNull() ?: (gIdx + 1)
                    val gOpts = gap.arr("options")
                    if (gOpts != null && gOpts.size() > 0) {
                        val rendered = (0 until gOpts.size()).mapNotNull { oIdx ->
                            val v = formatOptionElement(gOpts[oIdx])
                            if (v.isNotBlank()) "${formatOptionLabel(oIdx)}) $v" else null
                        }
                        sb.appendLine("  Пропуск $posNum: ${rendered.joinToString(" | ")}")
                    } else {
                        sb.appendLine("  Пропуск $posNum: [текстовый ввод]")
                    }
                }
            }

            // 6. Таблица / сетка (table, grid)
            val tableData = t.obj("tableData")
            if (tableData != null) {
                val rows = tableData.arr("rows")
                if (rows != null && rows.size() > 0) {
                    sb.appendLine("Таблица ответа:")
                    for (rIdx in 0 until rows.size()) {
                        val row = rows[rIdx]?.takeIf { it.isJsonArray }?.asJsonArray ?: continue
                        val cellsStr = (0 until row.size()).joinToString(" | ") { cIdx ->
                            val cEl = row[cIdx]
                            val valStr = if (cEl != null && !cEl.isJsonNull) runCatching { cEl.asString }.getOrDefault("") else ""
                            valStr.trim().ifBlank { "-" }
                        }
                        sb.appendLine("  | $cellsStr |")
                    }
                }
                val cellSelects = tableData.arr("cellOptions")
                if (cellSelects != null && cellSelects.size() > 0) {
                    sb.appendLine("Варианты для ячеек:")
                    for (sIdx in 0 until cellSelects.size()) {
                        val cs = cellSelects[sIdx]?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                        val coord = cs.str("cell").ifBlank { "#${sIdx + 1}" }
                        val optsArr = cs.arr("options") ?: continue
                        val rendered = (0 until optsArr.size()).mapNotNull { oIdx ->
                            val v = formatOptionElement(optsArr[oIdx])
                            if (v.isNotBlank()) "${formatOptionLabel(oIdx)}) $v" else null
                        }
                        if (rendered.isNotEmpty()) {
                            sb.appendLine("  Ячейка $coord: ${rendered.joinToString(" | ")}")
                        }
                    }
                }
            }

            // 7. Зоны на изображении
            val imageGaps = t.arr("imageGaps")
            if (imageGaps != null && imageGaps.size() > 0) {
                sb.appendLine("Зоны на изображении:")
                for (zIdx in 0 until imageGaps.size()) {
                    val zone = imageGaps[zIdx]?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                    val label = zone.str("label").ifBlank { "Зона ${zIdx + 1}" }
                    sb.appendLine("  $label")
                }
            }

            val inputRule = t.str("inputRule").trim()
            if (inputRule.isNotBlank() && inputRule != "no_limits") {
                sb.appendLine("Формат ввода: $inputRule")
            }
        }
    } else if (rawText.isNotBlank()) {
        sb.appendLine()
        sb.appendLine(rawText.trim())
    }

    if (failedImageLinks.isNotEmpty()) {
        sb.appendLine()
        sb.appendLine("Ссылки на изображения (не удалось прикрепить в буфер):")
        failedImageLinks.forEach { (tag, url) ->
            sb.appendLine("- $tag: $url")
        }
    }

    if (includeAiPromptFooter) {
        sb.appendLine()
        sb.appendLine("Реши все задания выше${if (copiedImagesCount > 0) " (прикреплённое изображение есть в буфере обмена — обязательно учитывай его; вставь фото из истории буфера клавиатуры)" else ""}.")
        sb.appendLine("Укажи номер каждого задания и только готовый ответ (без букв вариантов и без пояснений):")
        sb.appendLine("- для выбора одного/нескольких вариантов: 1) точный текст правильного ответа (не букву)")
        sb.appendLine("- для сопоставления/пропусков/таблицы/порядка/ввода: 2) точный готовый ответ по номерам.")
    }
    return sb.toString().trim()
}

private fun formatOptionElement(opt: com.google.gson.JsonElement?): String {
    if (opt == null || opt.isJsonNull) return ""
    return if (opt.isJsonObject) {
        val obj = opt.asJsonObject
        val text = obj.str("text").trim()
        val imgTag = obj.str("imageTag").trim()
        when {
            text.isNotBlank() && imgTag.isNotBlank() -> "$text [$imgTag]"
            text.isNotBlank() -> text
            imgTag.isNotBlank() -> "[$imgTag]"
            else -> ""
        }
    } else {
        runCatching { opt.asString }.getOrDefault("").trim()
    }
}

private fun buildCdzDarkThemeJs(enabled: Boolean): String {
    if (!enabled) {
        return """
            (function() {
                var el = document.getElementById('mesh-expressive-dark-theme');
                if (el && el.parentNode) el.parentNode.removeChild(el);
                if (document.documentElement) {
                    document.documentElement.style.colorScheme = '';
                }
            })();
        """.trimIndent()
    }
    return """
        (function() {
            var styleId = 'mesh-expressive-dark-theme';
            var css = [
                'html {',
                '  filter: invert(0.92) hue-rotate(180deg) !important;',
                '  background-color: #eceef2 !important;',
                '  color-scheme: dark !important;',
                '}',
                'img:not([src*=".svg"]):not(.katex img):not(.math img),',
                'picture, video, canvas, iframe,',
                '[style*="background-image"]:not(.katex *):not(.mjx-container *) {',
                '  filter: invert(1) hue-rotate(180deg) !important;',
                '}'
            ].join('\n');
            var el = document.getElementById(styleId);
            if (!el) {
                el = document.createElement('style');
                el.id = styleId;
                el.type = 'text/css';
                (document.head || document.documentElement).appendChild(el);
            }
            if (el.textContent !== css) {
                el.textContent = css;
            }
        })();
    """.trimIndent()
}

private fun buildCdzNetworkHookJs(): String {
    return """
        (function() {
            if (window.__meshFetchHooked) return;
            window.__meshFetchHooked = true;

            function hasChallengeTasks(obj) {
                if (!obj || typeof obj !== 'object') return false;
                if (Array.isArray(obj.challenge_test_groups) && obj.challenge_test_groups.length > 0) return true;
                if (Array.isArray(obj.test_groups) && obj.test_groups.length > 0) return true;
                if (Array.isArray(obj.groups) && obj.groups.length > 0) return true;
                if (Array.isArray(obj.challenge_tasks) && obj.challenge_tasks.length > 0) return true;
                if (Array.isArray(obj.tasks) && obj.tasks.length > 0) return true;
                return false;
            }

            function captureAuthFromHeaders(headers) {
                try {
                    if (!headers) return;
                    if (typeof headers.get === 'function') {
                        var v = headers.get('Authorization') || headers.get('authorization');
                        if (v) window.__meshCapturedAuthToken = String(v);
                    } else if (Array.isArray(headers)) {
                        for (var hi = 0; hi < headers.length; hi++) {
                            if (headers[hi] && String(headers[hi][0] || '').toLowerCase() === 'authorization' && headers[hi][1]) {
                                window.__meshCapturedAuthToken = String(headers[hi][1]);
                            }
                        }
                    } else if (typeof headers === 'object') {
                        var hKeys = Object.keys(headers);
                        for (var hk = 0; hk < hKeys.length; hk++) {
                            if (hKeys[hk].toLowerCase() === 'authorization' && headers[hKeys[hk]]) {
                                window.__meshCapturedAuthToken = String(headers[hKeys[hk]]);
                            }
                        }
                    }
                } catch (e) {}
            }

            function tryCaptureChallengePayload(url, rawText) {
                try {
                    if (!rawText || typeof rawText !== 'string') return;
                    var trimmed = rawText.trim();
                    if (trimmed.charAt(0) !== '{' && trimmed.charAt(0) !== '[') return;
                    var u = String(url || '');
                    var lowU = u.toLowerCase();
                    var parsed = JSON.parse(trimmed);

                    // 1. МЭШ challenge JSON
                    var isChallengeApi = lowU.indexOf('/webtests/exam/rest/secure/challenge/') !== -1 ||
                        lowU.indexOf('/exam/rest/secure/challenge/') !== -1 ||
                        lowU.indexOf('/challenge/') !== -1 ||
                        trimmed.indexOf('challenge_test_groups') !== -1;
                    if (isChallengeApi) {
                        var candidate = (parsed && parsed.data && hasChallengeTasks(parsed.data))
                            ? parsed.data
                            : ((parsed && parsed.payload && hasChallengeTasks(parsed.payload))
                                ? parsed.payload
                                : parsed);
                        if (hasChallengeTasks(candidate)) {
                            window.__meshCapturedChallengeJson = candidate;
                            window.__meshCapturedChallengeUrl = u;
                        }
                    }

                    // 2. БЦОК TestingPlayer: Work/Get (список всех заданий теста) и TaskContent/Get
                    var tpRes = parsed && parsed.result ? parsed.result : parsed;
                    if (lowU.indexOf('work/get') !== -1 && tpRes && typeof tpRes === 'object' && Array.isArray(tpRes.tasks) && tpRes.tasks.length > 0) {
                        window.__meshCapturedWorkGet = tpRes;
                        var baseIdx = lowU.indexOf('/work/get');
                        if (baseIdx > 0) {
                            window.__meshCapturedWorkApiBase = u.substring(0, baseIdx);
                        }
                    }
                    if (lowU.indexOf('taskcontent/get') !== -1 || (tpRes && typeof tpRes === 'object' && (tpRes.question || (Array.isArray(tpRes.elements) && tpRes.elements.length > 0)))) {
                        if (tpRes && typeof tpRes === 'object' && (tpRes.question || (Array.isArray(tpRes.elements) && tpRes.elements.length > 0))) {
                            window.__meshCapturedTestingTasks = window.__meshCapturedTestingTasks || {};
                            var idMatch = u.match(/[?&]id=([^&]+)/i);
                            var tpKey = String((idMatch && idMatch[1]) || tpRes.id || tpRes.contentId || (Object.keys(window.__meshCapturedTestingTasks).length + 1));
                            window.__meshCapturedTestingTasks[tpKey] = tpRes;
                        }
                    }

                    // 3. Олимпиады Взлёт (mo.olymponline.ru / olympmo.ru)
                    if ((lowU.indexOf('olymponline.ru') !== -1 || lowU.indexOf('olympmo.ru') !== -1) && parsed && typeof parsed === 'object') {
                        var olyTask = parsed.task || parsed;
                        if (olyTask && (olyTask.statement || olyTask.description || Array.isArray(olyTask.questions) || Array.isArray(olyTask.tasks))) {
                            window.__meshCapturedOlympTasks = window.__meshCapturedOlympTasks || {};
                            var ok = String(olyTask.id || olyTask.number || (Object.keys(window.__meshCapturedOlympTasks).length + 1));
                            window.__meshCapturedOlympTasks[ok] = olyTask;
                        }
                    }
                } catch (e) {}
            }

            function shouldCaptureUrl(u) {
                if (!u) return false;
                var low = String(u).toLowerCase();
                return low.indexOf('/challenge/') !== -1
                    || low.indexOf('taskcontent/get') !== -1
                    || low.indexOf('work/get') !== -1
                    || low.indexOf('uchi.ru') !== -1
                    || low.indexOf('olymponline.ru') !== -1
                    || low.indexOf('olympmo.ru') !== -1
                    || low.indexOf('physicon') !== -1
                    || low.indexOf('fizikon') !== -1
                    || low.indexOf('oblakoz.ru') !== -1
                    || low.indexOf('yaklass.ru') !== -1
                    || low.indexOf('foxford.ru') !== -1
                    || low.indexOf('skysmart.ru') !== -1
                    || low.indexOf('resh.edu.ru') !== -1
                    || low.indexOf('mob-edu.ru') !== -1
                    || low.indexOf('education.yandex.ru') !== -1;
            }

            if (typeof window.fetch === 'function') {
                var origFetch = window.fetch;
                window.fetch = function(input, init) {
                    var reqUrl = typeof input === 'string' ? input : (input && input.url ? input.url : '');
                    try {
                        if (init && init.headers) captureAuthFromHeaders(init.headers);
                        if (input && input.headers) captureAuthFromHeaders(input.headers);
                    } catch (e) {}
                    return origFetch.apply(this, arguments).then(function(response) {
                        try {
                            var respUrl = (response && response.url) ? response.url : reqUrl;
                            if (shouldCaptureUrl(respUrl) && response && response.clone) {
                                response.clone().text().then(function(txt) {
                                    tryCaptureChallengePayload(respUrl, txt);
                                }).catch(function() {});
                            }
                        } catch (e) {}
                        return response;
                    });
                };
            }

            if (window.XMLHttpRequest && XMLHttpRequest.prototype) {
                var origOpen = XMLHttpRequest.prototype.open;
                var origSend = XMLHttpRequest.prototype.send;
                var origSetHeader = XMLHttpRequest.prototype.setRequestHeader;
                XMLHttpRequest.prototype.open = function(method, url) {
                    this.__meshReqUrl = url ? String(url) : '';
                    return origOpen.apply(this, arguments);
                };
                if (typeof origSetHeader === 'function') {
                    XMLHttpRequest.prototype.setRequestHeader = function(name, value) {
                        try {
                            if (String(name || '').toLowerCase() === 'authorization' && value) {
                                window.__meshCapturedAuthToken = String(value);
                            }
                        } catch (e) {}
                        return origSetHeader.apply(this, arguments);
                    };
                }
                XMLHttpRequest.prototype.send = function() {
                    var xhr = this;
                    if (!xhr.__meshLoadHooked) {
                        xhr.__meshLoadHooked = true;
                        xhr.addEventListener('load', function() {
                            try {
                                var respUrl = xhr.responseURL || xhr.__meshReqUrl || '';
                                if (shouldCaptureUrl(respUrl)) {
                                    if (xhr.responseType === '' || xhr.responseType === 'text') {
                                        tryCaptureChallengePayload(respUrl, xhr.responseText);
                                    } else if (xhr.responseType === 'json' && xhr.response) {
                                        tryCaptureChallengePayload(respUrl, JSON.stringify(xhr.response));
                                    }
                                }
                            } catch (e) {}
                        });
                    }
                    return origSend.apply(this, arguments);
                };
            }
        })();
    """.trimIndent()
}

private fun buildCdzExtractionJs(nonce: String, maxImages: Int = 48): String {
    val safeNonce = JSONObject.quote(nonce)
    val safeMaxImages = maxImages.coerceIn(8, 60)
    return """
        (function() {
            var NONCE = $safeNonce;
            var MAX_IMAGES = $safeMaxImages;
            var DOLLAR = String.fromCharCode(36);
            var ORIGIN = window.location.origin || 'https://uchebnik.mos.ru';

            function resolveUrl(u) {
                if (!u) return '';
                var s = String(u).trim();
                if (!s) return '';
                if (s.indexOf('data:') === 0 || s.indexOf('http://') === 0 || s.indexOf('https://') === 0) return s;
                if (s.indexOf('//') === 0) return window.location.protocol + s;
                if (s.charAt(0) === '/') return ORIGIN + s;
                return ORIGIN + '/' + s;
            }

            function normalizeRichNodes(root) {
                if (!root) return;
                var katexAnns = root.querySelectorAll('annotation[encoding="application/x-tex"]');
                for (var k = 0; k < katexAnns.length; k++) {
                    var katexRoot = katexAnns[k].closest('.katex')
                        || katexAnns[k].closest('mjx-container')
                        || katexAnns[k].closest('math')
                        || katexAnns[k].parentElement;
                    var texVal = (katexAnns[k].textContent || '').trim();
                    if (katexRoot && texVal && katexRoot.parentNode) {
                        katexRoot.replaceWith(document.createTextNode(' ' + DOLLAR + texVal + DOLLAR + ' '));
                    }
                }

                var mathAriaNodes = root.querySelectorAll('.katex[aria-label], mjx-container[aria-label], [role="math"][aria-label]');
                for (var m = 0; m < mathAriaNodes.length; m++) {
                    var mNode = mathAriaNodes[m];
                    if (!mNode.parentNode) continue;
                    var mLabel = (mNode.getAttribute('aria-label') || '').trim();
                    if (mLabel) {
                        mNode.replaceWith(document.createTextNode(' ' + mLabel + ' '));
                    }
                }

                var scripts = root.querySelectorAll('sup, sub');
                for (var s = scripts.length - 1; s >= 0; s--) {
                    var node = scripts[s];
                    if (!node || !node.parentNode) continue;
                    var tag = node.tagName.toLowerCase();
                    var prefix = (tag === 'sup') ? '^' : '_';
                    var content = (node.textContent || '').replace(/\s+/g, ' ').trim();
                    if (!content) {
                        node.replaceWith(document.createTextNode(''));
                        continue;
                    }
                    var formatted = /^(?:\d+|[a-zA-Zа-яА-ЯёЁ])$/.test(content)
                        ? (prefix + content)
                        : (prefix + '(' + content + ')');
                    node.replaceWith(document.createTextNode(formatted));
                }
            }

            function stripHtml(raw) {
                if (raw === null || raw === undefined) return '';
                var str = String(raw);
                if (!str) return '';
                var div = document.createElement('div');
                div.innerHTML = str;

                normalizeRichNodes(div);

                var imgs = div.querySelectorAll('img');
                for (var i = 0; i < imgs.length; i++) {
                    var alt = imgs[i].getAttribute('data-tex') || imgs[i].getAttribute('data-latex') || imgs[i].getAttribute('alt') || '';
                    if (alt) {
                        imgs[i].replaceWith(document.createTextNode(' ' + alt + ' '));
                    }
                }
                return (div.innerText || div.textContent || '').replace(/\s+/g, ' ').trim();
            }

            var imageRegistry = [];
            var imageMap = {};
            function isIgnoredImageUrl(u) {
                if (!u) return true;
                var low = String(u).toLowerCase();
                if (low.indexOf('data:image/svg') === 0) return true;
                if (/\.svg(\?|#|$)/.test(low)) return true;
                if (/(avatar|favicon|logo|sprite|\/icons\/|userpic|profile[-_]?pic)/.test(low)) return true;
                return false;
            }
            function registerImage(rawUrl, taskNum) {
                var abs = resolveUrl(rawUrl);
                if (!abs || isIgnoredImageUrl(abs)) return '';
                if (!imageMap[abs]) {
                    var idx = imageRegistry.length + 1;
                    imageMap[abs] = { url: abs, index: idx, tag: 'Изображение ' + idx, tasks: [] };
                    imageRegistry.push(imageMap[abs]);
                }
                if (taskNum !== undefined && taskNum !== null && imageMap[abs].tasks.indexOf(taskNum) === -1) {
                    imageMap[abs].tasks.push(taskNum);
                }
                return imageMap[abs].tag;
            }

            function collectHtmlImages(rawHtml, taskNum, targetTags) {
                if (!rawHtml || String(rawHtml).indexOf('<img') === -1) return;
                var div = document.createElement('div');
                div.innerHTML = String(rawHtml);
                var imgs = div.querySelectorAll('img');
                for (var i = 0; i < imgs.length; i++) {
                    var src = imgs[i].getAttribute('src');
                    if (src && !imgs[i].getAttribute('data-tex') && !imgs[i].getAttribute('data-latex')) {
                        var tag = registerImage(src, taskNum);
                        if (tag && targetTags.indexOf(tag) === -1) targetTags.push(tag);
                    }
                }
            }

            function extractContentBlocks(blocks, taskNum, targetTags) {
                if (!Array.isArray(blocks)) return '';
                var out = [];
                for (var i = 0; i < blocks.length; i++) {
                    var b = blocks[i];
                    if (!b) continue;
                    var bType = b.type || '';
                    if (bType === 'content/math' || (!bType && (b.tex || b.latex || b.formula))) {
                        var tex = stripHtml(b.content || b.tex || b.latex || b.formula || '');
                        if (tex) out.push(DOLLAR + tex + DOLLAR);
                    } else if (bType === 'content/atomic' || b.atomic_type) {
                        var aType = (b.atomic_type || 'file').toLowerCase();
                        var mediaUrl = b.relative_url || b.url || b.file_url || b.preview_url || '';
                        var desc = stripHtml(b.description || b.title || b.name || '');
                        if (aType === 'image' && mediaUrl) {
                            var tag = registerImage(mediaUrl, taskNum);
                            if (tag && targetTags.indexOf(tag) === -1) targetTags.push(tag);
                            out.push('[' + tag + (desc ? ': ' + desc : '') + ']');
                        } else if (desc) {
                            out.push('[' + aType + ': ' + desc + ']');
                        }
                    } else if (bType === 'content/table' && b.table) {
                        out.push(formatTableObject(b.table, null, taskNum, targetTags).markdown);
                    } else if (bType === 'content/link') {
                        var lText = stripHtml(b.text || b.title || '');
                        var lUrl = b.url || '';
                        if (lText || lUrl) out.push((lText ? lText + ' ' : '') + lUrl);
                    } else {
                        var rawHtml = b.text || b.html || b.content || b.value || '';
                        collectHtmlImages(rawHtml, taskNum, targetTags);
                        var txt = stripHtml(rawHtml);
                        if (txt) out.push(txt);
                    }
                }
                return out.join(' ').trim();
            }

            function extractOptionRich(opt, taskNum, targetTags) {
                if (opt === null || opt === undefined) return { text: '', imageTag: '' };
                if (typeof opt === 'string' || typeof opt === 'number') {
                    return { text: stripHtml(opt), imageTag: '' };
                }
                var parts = [];
                var imgTag = '';

                var rawText = opt.text || opt.label || opt.title || opt.value || opt.name || opt.answer || opt.description || opt.html || opt.caption || '';
                if (rawText) {
                    collectHtmlImages(rawText, taskNum, targetTags);
                    var cleaned = stripHtml(rawText);
                    if (cleaned) parts.push(cleaned);
                }
                if (Array.isArray(opt.question_elements) && opt.question_elements.length > 0) {
                    var qElTxt = extractContentBlocks(opt.question_elements, taskNum, targetTags);
                    if (qElTxt && parts.indexOf(qElTxt) === -1) parts.push(qElTxt);
                }
                var optTex = opt.tex || opt.latex || opt.formula || opt.math || '';
                if (optTex) {
                    var cleanedTex = stripHtml(optTex);
                    if (cleanedTex && parts.indexOf(cleanedTex) === -1) parts.push(DOLLAR + cleanedTex + DOLLAR);
                }
                if (Array.isArray(opt.content) && opt.content.length > 0) {
                    var cTxt = extractContentBlocks(opt.content, taskNum, targetTags);
                    if (cTxt && parts.indexOf(cTxt) === -1) parts.push(cTxt);
                } else if (typeof opt.content === 'string') {
                    collectHtmlImages(opt.content, taskNum, targetTags);
                    var sc = stripHtml(opt.content);
                    if (sc && parts.indexOf(sc) === -1) parts.push(sc);
                }
                if (opt.date_interval) {
                    var di = opt.date_interval;
                    var fromStr = formatDateItem(di.start || di.from || di);
                    var toStr = di.end || di.to ? formatDateItem(di.end || di.to) : '';
                    var dStr = toStr ? (fromStr + ' - ' + toStr) : fromStr;
                    if (dStr) parts.push(dStr);
                }
                if (opt.atomic && opt.atomic.relative_url) {
                    imgTag = registerImage(opt.atomic.relative_url, taskNum);
                    if (imgTag && targetTags.indexOf(imgTag) === -1) targetTags.push(imgTag);
                }
                var directUrl = opt.relative_url || opt.preview_url || opt.file_url || opt.image_url || '';
                if (!imgTag && directUrl) {
                    imgTag = registerImage(directUrl, taskNum);
                    if (imgTag && targetTags.indexOf(imgTag) === -1) targetTags.push(imgTag);
                }
                if (Array.isArray(opt.files)) {
                    for (var f = 0; f < opt.files.length; f++) {
                        var fileObj = opt.files[f];
                        if (fileObj && (fileObj.relative_url || fileObj.preview_url || fileObj.file_url)) {
                            var fTag = registerImage(fileObj.relative_url || fileObj.preview_url || fileObj.file_url, taskNum);
                            if (fTag && targetTags.indexOf(fTag) === -1) targetTags.push(fTag);
                            if (!imgTag) imgTag = fTag;
                        }
                    }
                }
                return { text: parts.join(' ').trim(), imageTag: imgTag };
            }

            function formatDateItem(d) {
                if (!d || typeof d !== 'object') return '';
                var chunks = [];
                if (d.day !== null && d.day !== undefined && d.day !== '') chunks.push(String(d.day).padStart(2, '0'));
                if (d.month !== null && d.month !== undefined && d.month !== '') chunks.push(String(d.month).padStart(2, '0'));
                if (d.year !== null && d.year !== undefined && d.year !== '') chunks.push(String(d.year) + (d.before_our_era ? ' до н.э.' : ''));
                return chunks.join('.');
            }

            function formatTableObject(table, cellTypes, taskNum, targetTags) {
                if (!table || typeof table !== 'object') return { rows: [], cellOptions: [], markdown: '' };
                var rowCount = table.rows || 0;
                var colCount = table.columns || 0;
                var cells = table.cells || {};
                var rowsOut = [];
                var cellOptionsOut = [];
                var mdLines = [];

                var rowKeys = Object.keys(cells).map(Number).sort(function(a, b) { return a - b; });
                if (rowCount === 0 && rowKeys.length > 0) rowCount = rowKeys[rowKeys.length - 1] + 1;

                for (var r = 0; r < rowCount; r++) {
                    var rowCells = cells[r] || cells[String(r)] || {};
                    var colKeys = Object.keys(rowCells).map(Number).sort(function(a, b) { return a - b; });
                    var maxC = colCount || (colKeys.length > 0 ? colKeys[colKeys.length - 1] + 1 : 0);
                    var rowArr = [];
                    for (var c = 0; c < maxC; c++) {
                        var cell = rowCells[c] || rowCells[String(c)];
                        var cType = cellTypes && cellTypes[r] ? cellTypes[r][c] : '';
                        var cellText = '';
                        if (cell) {
                            if (Array.isArray(cell.content) && cell.content.length > 0) {
                                cellText = extractContentBlocks(cell.content, taskNum, targetTags);
                            }
                            var tVal = stripHtml(cell.text || cell.value || '');
                            if (tVal) cellText = cellText ? (cellText + ' ' + tVal) : tVal;
                            if (Array.isArray(cell.options) && cell.options.length > 0) {
                                var parsedOpts = cell.options.map(function(o) { return extractOptionRich(o, taskNum, targetTags); });
                                cellOptionsOut.push({ cell: '[' + (r + 1) + ':' + (c + 1) + ']', options: parsedOpts });
                                if (!cellText) cellText = '[Выбор в [' + (r + 1) + ':' + (c + 1) + ']]';
                            }
                        }
                        if (!cellText && cType === 'manual_input') {
                            cellText = '[Ввод ' + (r + 1) + ':' + (c + 1) + ']';
                        }
                        rowArr.push(cellText || '');
                    }
                    rowsOut.push(rowArr);
                    mdLines.push('| ' + rowArr.map(function(v) { return v || '-'; }).join(' | ') + ' |');
                }
                return { rows: rowsOut, cellOptions: cellOptionsOut, markdown: mdLines.join('\n') };
            }

            function injectGapMarkers(rawText, answer, gapCounter) {
                var replaced = rawText;
                if (replaced.indexOf('%%') !== -1) {
                    while (replaced.indexOf('%%') !== -1) {
                        gapCounter.count++;
                        replaced = replaced.replace('%%', '[Пропуск ' + gapCounter.count + ']');
                    }
                }
                return replaced;
            }

            function extractQuestionText(task, num, targetTags) {
                var parts = [];
                var gapCounter = { count: 0 };
                var ans = task.answer || {};
                if (Array.isArray(task.question_elements)) {
                    for (var i = 0; i < task.question_elements.length; i++) {
                        var el = task.question_elements[i];
                        if (!el) continue;
                        var elType = el.type || '';
                        if (elType === 'content/math') {
                            var mTex = stripHtml(el.content || el.tex || el.latex || el.formula || '');
                            if (mTex) parts.push(DOLLAR + mTex + DOLLAR);
                        } else if (elType === 'content/atomic' || el.atomic_type) {
                            var aType = (el.atomic_type || 'file').toLowerCase();
                            var mediaUrl = el.relative_url || el.url || el.file_url || el.preview_url || '';
                            var desc = stripHtml(el.description || el.title || el.name || '');
                            if (aType === 'image' && mediaUrl) {
                                var tag = registerImage(mediaUrl, num);
                                if (tag && targetTags.indexOf(tag) === -1) targetTags.push(tag);
                                parts.push('[' + tag + (desc ? ': ' + desc : '') + ']');
                            } else if (desc) {
                                parts.push('[' + aType + ': ' + desc + ']');
                            }
                        } else if (elType === 'content/table' && el.table) {
                            var md = formatTableObject(el.table, null, num, targetTags).markdown;
                            if (md) parts.push(md);
                        } else if (elType === 'content/link') {
                            var lt = stripHtml(el.text || el.title || '');
                            var lu = el.url || '';
                            if (lt || lu) parts.push((lt ? lt + ' ' : '') + lu);
                        } else {
                            var raw = el.text || el.html || el.value || '';
                            if (Array.isArray(el.content) && el.content.length > 0) {
                                var nested = extractContentBlocks(el.content, num, targetTags);
                                if (nested) parts.push(injectGapMarkers(nested, ans, gapCounter));
                            } else if (typeof el.content === 'string' && !raw) {
                                raw = el.content;
                            }
                            if (raw) {
                                collectHtmlImages(raw, num, targetTags);
                                var cleaned = stripHtml(raw);
                                if (cleaned) parts.push(injectGapMarkers(cleaned, ans, gapCounter));
                            }
                            var formula = el.tex || el.latex || el.formula || el.alt || '';
                            if (formula) {
                                var cf = stripHtml(formula);
                                if (cf && parts.indexOf(cf) === -1) parts.push(DOLLAR + cf + DOLLAR);
                            }
                        }
                    }
                }
                if (parts.length === 0) {
                    var fbRaw = task.text || task.question || task.description || '';
                    collectHtmlImages(fbRaw, num, targetTags);
                    var fb = stripHtml(fbRaw);
                    if (fb) parts.push(injectGapMarkers(fb, ans, gapCounter));
                }
                return parts.join('\n').trim();
            }

            function buildStructuredTask(t, idx, groupTitle) {
                var num = (t.taskNum !== undefined && t.taskNum !== null && String(t.taskNum).length > 0)
                    ? String(t.taskNum)
                    : ((t.task_order !== undefined && t.task_order !== null && Number(t.task_order) > 0)
                        ? String(t.task_order)
                        : String(idx + 1));
                var ans = t.answer || {};
                var aType = ans.type || t.answerType || '';
                var targetTags = [];

                var qText = extractQuestionText(t, num, targetTags);
                var item = {
                    number: num,
                    groupTitle: groupTitle || '',
                    answerType: aType,
                    text: qText
                };

                if (ans.text_input_rules) {
                    item.inputRule = String(ans.text_input_rules);
                }

                if (ans.background_image) {
                    var bgUrl = typeof ans.background_image === 'string'
                        ? ans.background_image
                        : (ans.background_image.relative_url || ans.background_image.url || ans.background_image.preview_url || '');
                    if (bgUrl) {
                        var bgTag = registerImage(bgUrl, num);
                        if (bgTag && targetTags.indexOf(bgTag) === -1) targetTags.push(bgTag);
                    }
                }

                var rawOpts = Array.isArray(ans.options) ? ans.options : [];
                if (aType === 'answer/match' || aType === 'answer/match/timeline' || aType === 'answer/match/rebus') {
                    var left = [];
                    var right = [];
                    for (var m = 0; m < rawOpts.length; m++) {
                        var o = rawOpts[m];
                        if (!o) continue;
                        var rich = extractOptionRich(o, num, targetTags);
                        if (o.type === 'option_type/match/source' || o.type === 'option_type/match/timeline/date') {
                            left.push(rich);
                        } else {
                            right.push(rich);
                        }
                    }
                    item.matching = {
                        leftLabel: ans.source_label || (aType === 'answer/match/timeline' ? 'Даты' : 'Левая часть'),
                        rightLabel: ans.target_label || (aType === 'answer/match/timeline' ? 'События' : 'Правая часть'),
                        left: left,
                        right: right
                    };
                } else if (aType === 'answer/groups') {
                    var cats = [];
                    var gItems = [];
                    for (var g = 0; g < rawOpts.length; g++) {
                        var go = rawOpts[g];
                        if (!go) continue;
                        var gRich = extractOptionRich(go, num, targetTags);
                        if (go.type === 'option_type/group') cats.push(gRich);
                        else gItems.push(gRich);
                    }
                    item.groupsData = { categories: cats, items: gItems };
                } else if (aType === 'answer/order/multiple' && Array.isArray(ans.group_options)) {
                    item.orderGroups = ans.group_options.map(function(grp, gi) {
                        var gTitle = stripHtml(grp.title || grp.text || grp.name || ('Группа ' + (gi + 1)));
                        var gOpts = Array.isArray(grp.options)
                            ? grp.options.map(function(o) { return extractOptionRich(o, num, targetTags); })
                            : [];
                        return { title: gTitle, options: gOpts };
                    });
                } else if (aType === 'answer/table') {
                    var tableOpt = rawOpts.find(function(o) { return o && o.table; }) || rawOpts[0];
                    if (tableOpt && tableOpt.table) {
                        item.tableData = formatTableObject(tableOpt.table, ans.cell_types, num, targetTags);
                    }
                } else if (aType === 'answer/grid' && Array.isArray(ans.cells)) {
                    var gridRowsMap = {};
                    var gridCellOpts = [];
                    for (var cIdx = 0; cIdx < ans.cells.length; cIdx++) {
                        var cell = ans.cells[cIdx];
                        if (!cell) continue;
                        var r = cell.row !== undefined ? cell.row : 0;
                        var c = cell.column !== undefined ? cell.column : 0;
                        if (!gridRowsMap[r]) gridRowsMap[r] = {};
                        var cTxt = stripHtml(cell.text || cell.value || '');
                        if (Array.isArray(cell.options) && cell.options.length > 0) {
                            gridCellOpts.push({
                                cell: '[' + (r + 1) + ':' + (c + 1) + ']',
                                options: cell.options.map(function(o) { return extractOptionRich(o, num, targetTags); })
                            });
                            if (!cTxt) cTxt = '[Выбор ' + (r + 1) + ':' + (c + 1) + ']';
                        } else if (!cTxt && cell.input_type === 'manual_input') {
                            cTxt = '[Ввод ' + (r + 1) + ':' + (c + 1) + ']';
                        }
                        gridRowsMap[r][c] = cTxt;
                    }
                    var gRowKeys = Object.keys(gridRowsMap).map(Number).sort(function(a, b) { return a - b; });
                    var gridRows = gRowKeys.map(function(rk) {
                        var ck = Object.keys(gridRowsMap[rk]).map(Number).sort(function(a, b) { return a - b; });
                        return ck.map(function(ci) { return gridRowsMap[rk][ci]; });
                    });
                    item.tableData = { rows: gridRows, cellOptions: gridCellOpts };
                } else {
                    if (rawOpts.length > 0) {
                        item.options = rawOpts.map(function(o) { return extractOptionRich(o, num, targetTags); });
                    }
                    if (Array.isArray(ans.text_position) && ans.text_position.length > 0) {
                        var sortedGaps = ans.text_position.slice().sort(function(a, b) { return (a.position || 0) - (b.position || 0); });
                        item.gaps = sortedGaps.map(function(tp, gi) {
                            var tpOpts = Array.isArray(tp.options)
                                ? tp.options.map(function(o) { return extractOptionRich(o, num, targetTags); })
                                : [];
                            return { positionIndex: gi + 1, options: tpOpts };
                        });
                    }
                    if (Array.isArray(ans.image_gaps_positions) && ans.image_gaps_positions.length > 0) {
                        item.imageGaps = ans.image_gaps_positions.map(function(zp, zi) {
                            var coords = zp.coordinates ? ('x=' + Math.round(zp.coordinates.x_coordinate || 0) + '%, y=' + Math.round(zp.coordinates.y_coordinate || 0) + '%') : '';
                            return { label: 'Зона ' + (zi + 1) + (coords ? ' (' + coords + ')' : '') };
                        });
                    }
                }

                if (targetTags.length > 0) {
                    item.imageTags = targetTags;
                }
                return item;
            }

            function collectCandidateDocsAndWindows() {
                var wins = [window];
                try {
                    var iframes = document.querySelectorAll('iframe');
                    for (var i = 0; i < iframes.length; i++) {
                        try {
                            if (iframes[i].contentWindow && iframes[i].contentDocument) {
                                wins.push(iframes[i].contentWindow);
                            }
                        } catch (e) {}
                    }
                } catch (e) {}
                return wins;
            }

            function findReduxStoreInWin(win) {
                var doc = win.document;
                if (!doc) return null;
                var root = doc.getElementById('app') || doc.getElementById('root') || doc.body;
                if (!root) return null;
                var keys = Object.keys(root);
                var startFiber = null;
                for (var i = 0; i < keys.length; i++) {
                    if (keys[i].indexOf('__reactContainer${'$'}') === 0 || keys[i].indexOf('__reactFiber${'$'}') === 0 || keys[i].indexOf('__reactInternalInstance${'$'}') === 0) {
                        startFiber = root[keys[i]];
                        break;
                    }
                }
                if (!startFiber) return null;
                if (startFiber.current && !startFiber.child) startFiber = startFiber.current;
                var queue = [startFiber];
                var visited = 0;
                while (queue.length > 0 && visited < 6000) {
                    var node = queue.shift();
                    visited++;
                    if (!node) continue;
                    var mp = node.memoizedProps;
                    if (mp) {
                        if (mp.store && typeof mp.store.getState === 'function') return mp.store;
                        if (mp.value && mp.value.store && typeof mp.value.store.getState === 'function') return mp.value.store;
                    }
                    var sn = node.stateNode;
                    if (sn && sn.store && typeof sn.store.getState === 'function') return sn.store;
                    if (node.child) queue.push(node.child);
                    if (node.sibling) queue.push(node.sibling);
                }
                return null;
            }

            function findAttemptInState(state) {
                if (!state || typeof state !== 'object') return null;
                if (state.PLAYER && state.PLAYER.challengeCurrentAttempt) return state.PLAYER.challengeCurrentAttempt;
                if (state.challengeCurrentAttempt) return state.challengeCurrentAttempt;
                if (state.challenge_test_groups || state.challenge_tasks) return state;
                var keys = Object.keys(state);
                for (var i = 0; i < keys.length; i++) {
                    var slice = state[keys[i]];
                    if (!slice || typeof slice !== 'object') continue;
                    if (slice.challengeCurrentAttempt) return slice.challengeCurrentAttempt;
                    if (slice.currentAttempt) return slice.currentAttempt;
                    if (slice.attempt && (slice.attempt.challenge_test_groups || slice.attempt.groups || slice.attempt.tasks)) return slice.attempt;
                    if (slice.challenge_test_groups || slice.challenge_tasks) return slice;
                }
                return null;
            }

            function extractTasksFromCapturedObject(obj) {
                if (!obj || typeof obj !== 'object') return [];
                var out = [];
                var groups = obj.challenge_test_groups || obj.test_groups || obj.groups;
                if (Array.isArray(groups) && groups.length > 0) {
                    var seq = 0;
                    for (var gIdx = 0; gIdx < groups.length; gIdx++) {
                        var g = groups[gIdx];
                        if (!g) continue;
                        var gTitle = g.title || g.name || '';
                        if (!gTitle && g.test_group_num !== undefined && g.test_group_num !== null) {
                            gTitle = 'Блок ' + g.test_group_num;
                        }
                        gTitle = gTitle ? stripHtml(gTitle) : '';
                        var gTasks = g.challenge_tasks || g.tasks || [];
                        if (Array.isArray(gTasks)) {
                            for (var tIdx = 0; tIdx < gTasks.length; tIdx++) {
                                var t = gTasks[tIdx];
                                if (!t) continue;
                                out.push(buildStructuredTask(t, seq, gTitle));
                                seq++;
                            }
                        }
                    }
                } else {
                    var flatTasks = obj.challenge_tasks || obj.tasks;
                    if (Array.isArray(flatTasks) && flatTasks.length > 0) {
                        for (var ti = 0; ti < flatTasks.length; ti++) {
                            if (flatTasks[ti]) out.push(buildStructuredTask(flatTasks[ti], ti, ''));
                        }
                    }
                }
                return out;
            }

            var candidateWindows = collectCandidateDocsAndWindows();
            var tasks = [];
            var source = 'none';
            for (var wi = 0; wi < candidateWindows.length && tasks.length === 0; wi++) {
                try {
                    var captured = candidateWindows[wi].__meshCapturedChallengeJson;
                    if (typeof captured === 'string') {
                        captured = JSON.parse(captured);
                    }
                    if (captured) {
                        tasks = extractTasksFromCapturedObject(captured);
                        if (tasks.length > 0) source = 'api_intercept';
                    }
                } catch (e) {}
            }

            if (tasks.length === 0) {
                for (var rwi = 0; rwi < candidateWindows.length && tasks.length === 0; rwi++) {
                    var store = findReduxStoreInWin(candidateWindows[rwi]);
                    if (store) {
                        try {
                            var state = store.getState();
                            var attempt = findAttemptInState(state);
                            if (attempt) {
                                tasks = extractTasksFromCapturedObject(attempt);
                                if (tasks.length > 0) source = 'redux';
                            }
                        } catch (e) {}
                    }
                }
            }

            if (tasks.length === 0) {
                for (var twi = 0; twi < candidateWindows.length && tasks.length === 0; twi++) {
                    try {
                        var tpMap = candidateWindows[twi].__meshCapturedTestingTasks;
                        if (tpMap && typeof tpMap === 'object') {
                            var tpKeys = Object.keys(tpMap);
                            tpKeys.sort(function(a, b) {
                                var na = Number((tpMap[a] && tpMap[a].__meshOrderNum) || 9999);
                                var nb = Number((tpMap[b] && tpMap[b].__meshOrderNum) || 9999);
                                return na - nb;
                            });
                            for (var tk = 0; tk < tpKeys.length; tk++) {
                                var tp = tpMap[tpKeys[tk]];
                                if (!tp) continue;
                                var tpNum = String(tp.__meshOrderNum || (tasks.length + 1));
                                var tpImgTags = [];
                                var qRawHtml = (tp.question && tp.question.html) || '';
                                var bodyRawHtml = (tp.html && tp.html.html) || '';
                                collectHtmlImages(qRawHtml, tpNum, tpImgTags);
                                collectHtmlImages(bodyRawHtml, tpNum, tpImgTags);
                                var qText = stripHtml(qRawHtml);
                                var bodyText = stripHtml(bodyRawHtml);
                                var combined = [qText, bodyText].filter(function(x) { return x && x.length > 0; }).join('\n');
                                var opts = [];
                                if (Array.isArray(tp.elements)) {
                                    for (var ei = 0; ei < tp.elements.length; ei++) {
                                        var items = tp.elements[ei] && tp.elements[ei].items;
                                        if (Array.isArray(items)) {
                                            for (var ii = 0; ii < items.length; ii++) {
                                                var it = items[ii];
                                                var itHtml = (it && it.html && it.html.html) || '';
                                                collectHtmlImages(itHtml, tpNum, tpImgTags);
                                                var ot = (it && it.text ? String(it.text).trim() : '') || stripHtml(itHtml);
                                                if (ot) opts.push(ot);
                                            }
                                        }
                                    }
                                }
                                if (combined || opts.length > 0 || tpImgTags.length > 0) {
                                    var tpTask = { number: tpNum, text: combined || ('Задание ' + tpNum) };
                                    if (opts.length > 0) tpTask.options = opts;
                                    if (tpImgTags.length > 0) tpTask.imageTags = tpImgTags;
                                    tasks.push(tpTask);
                                }
                            }
                            if (tasks.length > 0) source = 'testing_player_api';
                        }
                    } catch (e) {}
                }
            }

            if (tasks.length === 0) {
                for (var owi = 0; owi < candidateWindows.length && tasks.length === 0; owi++) {
                    try {
                        var olyMap = candidateWindows[owi].__meshCapturedOlympTasks;
                        if (olyMap && typeof olyMap === 'object') {
                            var olyKeys = Object.keys(olyMap);
                            for (var okIdx = 0; okIdx < olyKeys.length; okIdx++) {
                                var oly = olyMap[olyKeys[okIdx]];
                                if (!oly) continue;
                                var olyList = Array.isArray(oly.tasks) ? oly.tasks : [oly];
                                for (var oi = 0; oi < olyList.length; oi++) {
                                    var item = olyList[oi];
                                    if (!item) continue;
                                    var stHtml = item.statement || item.description || item.content || '';
                                    var stText = stripHtml(stHtml);
                                    var olyOpts = [];
                                    var qArr = Array.isArray(item.questions) ? item.questions : (Array.isArray(item.answers) ? item.answers : []);
                                    for (var qi = 0; qi < qArr.length; qi++) {
                                        var qObj = qArr[qi];
                                        if (!qObj) continue;
                                        var qLabel = stripHtml(qObj.statement || qObj.text || qObj.content || '');
                                        if (qLabel) olyOpts.push(qLabel);
                                        var vArr = Array.isArray(qObj.options) ? qObj.options : (Array.isArray(qObj.variants) ? qObj.variants : []);
                                        for (var vi = 0; vi < vArr.length; vi++) {
                                            var vTxt = stripHtml((vArr[vi] && (vArr[vi].content || vArr[vi].text || vArr[vi].value)) || vArr[vi] || '');
                                            if (vTxt) olyOpts.push(vTxt);
                                        }
                                    }
                                    if (stText || olyOpts.length > 0) {
                                        var oTask = { number: String(tasks.length + 1), text: stText || ('Задание ' + (tasks.length + 1)) };
                                        if (olyOpts.length > 0) oTask.options = olyOpts;
                                        tasks.push(oTask);
                                    }
                                }
                            }
                            if (tasks.length > 0) source = 'olymponline_api';
                        }
                    } catch (e) {}
                }
            }

            function cleanKatexTex(rawTex) {
                return String(rawTex || '')
                    .replace(/\\displaystyle\s*/g, '')
                    .replace(/\{\s*\\small\s*([.,;:!?])\s*\}/g, '$1')
                    .replace(/\s+/g, ' ')
                    .trim();
            }

            function collectDeepText(root) {
                if (!root) return '';
                var chunks = [];
                function walk(node) {
                    if (!node) return;
                    if (node.nodeType === 3) {
                        var t = (node.nodeValue || '').replace(/\s+/g, ' ').trim();
                        if (t) chunks.push(t);
                        return;
                    }
                    if (node.nodeType !== 1 && node.nodeType !== 11) return;
                    var tag = (node.tagName || '').toLowerCase();
                    if (tag === 'script') {
                        var sType = (node.getAttribute('type') || '').toLowerCase();
                        if (sType.indexOf('math/tex') !== -1) {
                            var mTex = cleanKatexTex(node.textContent || '');
                            if (mTex) chunks.push(DOLLAR + mTex + DOLLAR);
                        }
                        return;
                    }
                    if (tag === 'style' || tag === 'noscript' || tag === 'svg' || tag === 'template') return;
                    if (node.nodeType === 1) {
                        var cls = (typeof node.className === 'string') ? node.className : '';
                        // KaTeX: забираем чистый LaTeX из .katex-mathml annotation до проверки CSS и не дублируем .katex-html
                        if (/(?:^|\s)katex(?:-display)?(?:\s|$)/.test(cls)) {
                            var ann = node.querySelector('.katex-mathml annotation, annotation[encoding="application/x-tex"], annotation');
                            if (ann) {
                                var kTex = cleanKatexTex(ann.textContent || '');
                                if (kTex) {
                                    chunks.push(DOLLAR + kTex + DOLLAR);
                                    return;
                                }
                            }
                        }
                        if (tag === 'mjx-container') {
                            var mjxLabel = (node.getAttribute('aria-label') || '').trim();
                            if (mjxLabel) {
                                chunks.push(mjxLabel);
                                return;
                            }
                        }
                        if (/(?:^|\s)katex-html(?:\s|$)/.test(cls)) {
                            return;
                        }
                        try {
                            var st = window.getComputedStyle(node);
                            if (st && (st.display === 'none' || st.visibility === 'hidden')) return;
                        } catch (e) {}
                        if (tag === 'annotation') {
                            var aTex = cleanKatexTex(node.textContent || '');
                            if (aTex) chunks.push(DOLLAR + aTex + DOLLAR);
                            return;
                        }
                        if (tag === 'input' || tag === 'textarea') {
                            var inType = (node.getAttribute('type') || 'text').toLowerCase();
                            if (inType === 'hidden' || inType === 'submit' || inType === 'button' || inType === 'checkbox' || inType === 'radio') return;
                            var val = (node.value || '').trim();
                            chunks.push(val ? ('[' + val + ']') : '[___]');
                            return;
                        }
                    }
                    if (node.shadowRoot) {
                        walk(node.shadowRoot);
                    }
                    var children = node.childNodes || [];
                    for (var c = 0; c < children.length; c++) {
                        walk(children[c]);
                    }
                    if (tag === 'p' || tag === 'div' || tag === 'li' || tag === 'tr' || tag === 'br' || /^h[1-6]$/.test(tag)) {
                        chunks.push('\n');
                    }
                }
                walk(root);
                return chunks.join(' ')
                    .replace(/<\/?(?:body|html)[^>]*>/gi, '')
                    .replace(/[ \t]*\n[ \t]*/g, '\n')
                    .replace(/\n{3,}/g, '\n\n')
                    .replace(/[ \t]{2,}/g, ' ')
                    .trim();
            }

            function collectDeepNodes(root, selector) {
                var found = [];
                function scan(scope) {
                    if (!scope || !scope.querySelectorAll) return;
                    try {
                        var matched = scope.querySelectorAll(selector);
                        for (var i = 0; i < matched.length; i++) found.push(matched[i]);
                    } catch (e) {}
                    try {
                        var all = scope.querySelectorAll('*');
                        for (var j = 0; j < all.length; j++) {
                            if (all[j].shadowRoot) scan(all[j].shadowRoot);
                        }
                    } catch (e) {}
                }
                scan(root);
                return found;
            }

            var docs = [document];
            var crossOriginIframes = 0;
            try {
                for (var cw = 0; cw < candidateWindows.length; cw++) {
                    if (candidateWindows[cw] && candidateWindows[cw].document && docs.indexOf(candidateWindows[cw].document) === -1) {
                        docs.push(candidateWindows[cw].document);
                    }
                }
                var allIframes = document.querySelectorAll('iframe');
                for (var fi = 0; fi < allIframes.length; fi++) {
                    try {
                        var idoc = allIframes[fi].contentDocument;
                        if (!idoc || !idoc.body) crossOriginIframes++;
                    } catch (secErr) {
                        crossOriginIframes++;
                    }
                }
            } catch (e) {}

            if (tasks.length === 0) {
                function isUiChromeImage(im) {
                    if (!im) return true;
                    if (im.closest && im.closest('header, nav, aside, footer, [role="banner"], [role="navigation"], [class*="avatar"], [class*="Avatar"], [class*="profile"], [class*="Profile"], [class*="header"], [class*="Header"], [class*="menu"], [class*="Menu"], [class*="toolbar"], [class*="Toolbar"], [class*="icon"], [class*="Icon"], [class*="logo"], [class*="Logo"]')) {
                        return true;
                    }
                    var alt = (im.alt || '').toLowerCase();
                    if (/(аватар|avatar|профил|logo|логотип|иконк)/.test(alt)) return true;
                    return false;
                }
                var selectors = [
                    '.task.task-text',
                    '.task-text',
                    'msh-player-app-task',
                    '[class*="Msh_player_content"]',
                    '[class*="Statement"]',
                    '[class*="statement"]',
                    '[class*="TaskContent"]',
                    '[class*="TaskBody"]',
                    '[class*="OlympiadTask"]',
                    '[data-qa*="task"]',
                    '[data-testid*="question"]',
                    '[data-testid*="task"]',
                    '[class*="exercise"]',
                    '[class*="problem"]',
                    '[class*="question"]',
                    '[class*="Question"]',
                    '[class*="task-content"]',
                    '[class*="task-item"]',
                    '[class*="TaskItem"]'
                ];
                var nodes = [];
                for (var dIdx = 0; dIdx < docs.length && nodes.length === 0; dIdx++) {
                    for (var si = 0; si < selectors.length; si++) {
                        var found = collectDeepNodes(docs[dIdx], selectors[si]);
                        if (found && found.length > 0) {
                            nodes = found;
                            break;
                        }
                    }
                }
                if (nodes.length > 0) {
                    nodes.forEach(function(el, idx) {
                        var imgs = collectDeepNodes(el, 'img');
                        var tags = [];
                        for (var ii = 0; ii < imgs.length; ii++) {
                            var im = imgs[ii];
                            if (!isUiChromeImage(im) && (im.naturalWidth >= 48 && im.naturalHeight >= 48)) {
                                var tg = registerImage(im.currentSrc || im.src, idx + 1);
                                if (tg && tags.indexOf(tg) === -1) tags.push(tg);
                            }
                        }
                        var text = collectDeepText(el);
                        if (text.length >= 15 || tags.length > 0) {
                            var domTask = { number: String(tasks.length + 1), text: text };
                            if (tags.length > 0) domTask.imageTags = tags;
                            tasks.push(domTask);
                        }
                    });
                    if (tasks.length > 0) source = 'dom';
                }
                if (tasks.length === 0) {
                    for (var dIdx2 = 0; dIdx2 < docs.length; dIdx2++) {
                        var allDomImgs = collectDeepNodes(docs[dIdx2], 'img');
                        for (var di = 0; di < allDomImgs.length; di++) {
                            var dim = allDomImgs[di];
                            if (!isUiChromeImage(dim) && (dim.naturalWidth >= 48 && dim.naturalHeight >= 48) && (dim.currentSrc || dim.src)) {
                                registerImage(dim.currentSrc || dim.src, 1);
                            }
                        }
                        if (imageRegistry.length < 3) {
                            var canvases = collectDeepNodes(docs[dIdx2], 'canvas');
                            for (var ci = 0; ci < canvases.length && imageRegistry.length < 4; ci++) {
                                try {
                                    var cv = canvases[ci];
                                    if (cv.width >= 120 && cv.height >= 80) {
                                        var dataUrl = cv.toDataURL('image/png');
                                        if (dataUrl && dataUrl.length > 200) {
                                            registerImage(dataUrl, 1);
                                        }
                                    }
                                } catch (e) {}
                            }
                        }
                    }
                }
            }

            function collectAllDocsFallbackText() {
                var parts = [];
                for (var di = 0; di < docs.length; di++) {
                    try {
                        var b = docs[di].body || docs[di].documentElement;
                        var t = collectDeepText(b);
                        if (t && parts.indexOf(t) === -1) parts.push(t);
                    } catch (e) {}
                }
                return parts.join('\n\n').trim();
            }

            var mediaRegistry = [];
            var mediaSeen = {};
            function addMediaItem(rawUrl, mType, label) {
                var abs = resolveUrl(rawUrl);
                if (!abs || (abs.indexOf('http://') !== 0 && abs.indexOf('https://') !== 0)) return;
                if (mediaSeen[abs]) return;
                mediaSeen[abs] = true;
                mediaRegistry.push({ url: abs, type: mType || 'audio', label: label || ('Медиа ' + (mediaRegistry.length + 1)) });
            }
            for (var md = 0; md < docs.length; md++) {
                try {
                    var audios = collectDeepNodes(docs[md], 'audio, video');
                    for (var ai = 0; ai < audios.length; ai++) {
                        var el = audios[ai];
                        var mType = (el.tagName || '').toLowerCase() === 'video' ? 'video' : 'audio';
                        var directSrc = el.currentSrc || el.getAttribute('src') || '';
                        if (directSrc) addMediaItem(directSrc, mType, (el.getAttribute('title') || el.getAttribute('aria-label') || (mType === 'audio' ? 'Аудиозапись' : 'Видео')));
                        var sources = el.querySelectorAll ? el.querySelectorAll('source[src]') : [];
                        for (var si = 0; si < sources.length; si++) {
                            addMediaItem(sources[si].getAttribute('src'), mType, (el.getAttribute('title') || (mType === 'audio' ? 'Аудиозапись' : 'Видео')));
                        }
                    }
                    var links = collectDeepNodes(docs[md], 'a[href]');
                    for (var li = 0; li < links.length; li++) {
                        var href = links[li].getAttribute('href') || '';
                        if (/\.(mp3|wav|ogg|m4a|aac|mp4|pdf)(\?|#|$)/i.test(href)) {
                            var ext = (href.match(/\.(mp3|wav|ogg|m4a|aac|mp4|pdf)/i) || ['', 'file'])[1].toLowerCase();
                            var lt = (ext === 'mp4') ? 'video' : (ext === 'pdf' ? 'file' : 'audio');
                            addMediaItem(href, lt, (links[li].innerText || links[li].textContent || '').trim() || ('Файл .' + ext));
                        }
                    }
                } catch (e) {}
            }

            function fetchImageAsDataUrl(url) {
                var ctrl = (typeof AbortController !== 'undefined') ? new AbortController() : null;
                var timer = ctrl ? setTimeout(function() { try { ctrl.abort(); } catch (e) {} }, 5000) : null;
                var opts = ctrl ? { credentials: 'include', signal: ctrl.signal } : { credentials: 'include' };
                return fetch(url, opts).then(function(resp) {
                    if (timer) clearTimeout(timer);
                    if (!resp.ok) throw new Error('HTTP ' + resp.status);
                    return resp.blob();
                }).then(function(blob) {
                    return new Promise(function(resolve) {
                        var reader = new FileReader();
                        reader.onloadend = function() { resolve(typeof reader.result === 'string' ? reader.result : ''); };
                        reader.onerror = function() { resolve(''); };
                        reader.readAsDataURL(blob);
                    });
                }).catch(function() {
                    return new Promise(function(resolve) {
                        try {
                            var img = new Image();
                            img.crossOrigin = 'anonymous';
                            img.onload = function() {
                                try {
                                    var canvas = document.createElement('canvas');
                                    canvas.width = img.naturalWidth || img.width;
                                    canvas.height = img.naturalHeight || img.height;
                                    canvas.getContext('2d').drawImage(img, 0, 0);
                                    resolve(canvas.toDataURL('image/png'));
                                } catch (err) { resolve(''); }
                            };
                            img.onerror = function() { resolve(''); };
                            img.src = url;
                        } catch (e) { resolve(''); }
                    });
                });
            }

            var limitedImages = imageRegistry.slice(0, MAX_IMAGES);
            Promise.all(limitedImages.map(function(entry) {
                if (entry.url.indexOf('data:') === 0) {
                    return Promise.resolve({ url: entry.url, dataUrl: entry.url, tag: entry.tag, tasks: entry.tasks });
                }
                return fetchImageAsDataUrl(entry.url).then(function(dataUrl) {
                    return { url: entry.url, dataUrl: dataUrl || '', tag: entry.tag, tasks: entry.tasks };
                });
            })).then(function(resolvedImages) {
                var payload = JSON.stringify({
                    title: document.title || '',
                    url: window.location.href || '',
                    source: source,
                    tasks: tasks,
                    images: resolvedImages,
                    media: mediaRegistry,
                    hasCrossOriginIframe: crossOriginIframes > 0,
                    rawText: tasks.length === 0 ? collectAllDocsFallbackText() : ''
                });
                if (window.MeshCdzBridge && typeof window.MeshCdzBridge.onTasksExtracted === 'function') {
                    window.MeshCdzBridge.onTasksExtracted(NONCE, payload);
                }
            }).catch(function() {
                var payload = JSON.stringify({
                    title: document.title || '',
                    url: window.location.href || '',
                    source: source,
                    tasks: tasks,
                    images: limitedImages.map(function(e) { return { url: e.url, dataUrl: '', tag: e.tag, tasks: e.tasks }; }),
                    media: mediaRegistry,
                    hasCrossOriginIframe: crossOriginIframes > 0,
                    rawText: tasks.length === 0 ? collectAllDocsFallbackText() : ''
                });
                if (window.MeshCdzBridge && typeof window.MeshCdzBridge.onTasksExtracted === 'function') {
                    window.MeshCdzBridge.onTasksExtracted(NONCE, payload);
                }
            });
        })();
    """.trimIndent()
}
