package ru.mesh.expressive.feature.cdz

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import ru.mesh.expressive.ui.components.ExpressiveIconButton
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

internal const val GEMINI_WEB_URL = "https://gemini.google.com/app"

/**
 * Чистый мобильный Chrome User-Agent без маркеров `; wv` и `Version/4.0`,
 * чтобы Google Sign-In (`accounts.google.com`) и `gemini.google.com`
 * не блокировали встроенную авторизацию ошибкой `disallowed_useragent`.
 */
internal const val GEMINI_CHROME_MOBILE_UA =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

internal fun isGeminiAppUrl(url: String?): Boolean {
    val low = url.orEmpty().lowercase(Locale.ROOT)
    return low.startsWith("https://gemini.google.com")
}

internal fun isGoogleAuthUrl(url: String?): Boolean {
    val low = url.orEmpty().lowercase(Locale.ROOT)
    return low.contains("accounts.google.com") ||
        low.contains("myaccount.google.com") ||
        low.contains("consent.google.com")
}

internal fun hasGeminiWebSessionCookies(): Boolean {
    return runCatching {
        val cm = CookieManager.getInstance()
        val gCookies = cm.getCookie("https://gemini.google.com").orEmpty()
        val aCookies = cm.getCookie("https://accounts.google.com").orEmpty()
        val combined = "$gCookies; $aCookies"
        combined.contains("__Secure-1PSID") ||
            combined.contains("__Secure-3PSID") ||
            combined.contains("SID=") ||
            combined.contains("SAPISID=")
    }.getOrDefault(false)
}

/**
 * Вставляет готовый промпт задания прямо в поле ввода `gemini.google.com`
 * (Angular/Quill `<rich-textarea>` / `[contenteditable="true"]` / `<textarea>`)
 * и активирует кнопку отправки.
 */
internal fun buildGeminiInjectPromptJs(prompt: String): String {
    val safePrompt = JSONObject.quote(prompt)
    return """
        (function() {
            var text = $safePrompt;
            if (!text) return 'empty';
            var editor = document.querySelector('rich-textarea .ql-editor[contenteditable="true"]')
                || document.querySelector('div.ql-editor[contenteditable="true"]')
                || document.querySelector('rich-textarea [contenteditable="true"]')
                || document.querySelector('[role="textbox"][contenteditable="true"]')
                || document.querySelector('[contenteditable="true"]')
                || document.querySelector('textarea');
            if (!editor) return 'no_editor';
            try { editor.focus(); } catch (e) {}
            var tag = (editor.tagName || '').toLowerCase();
            if (tag === 'textarea' || tag === 'input') {
                editor.value = text;
                editor.dispatchEvent(new Event('input', { bubbles: true }));
                editor.dispatchEvent(new Event('change', { bubbles: true }));
                return 'ok';
            }
            try {
                var sel = window.getSelection();
                var range = document.createRange();
                range.selectNodeContents(editor);
                sel.removeAllRanges();
                sel.addRange(range);
                if (document.execCommand('insertText', false, text)) {
                    editor.dispatchEvent(new InputEvent('input', { bubbles: true, inputType: 'insertText', data: text }));
                    return 'ok';
                }
            } catch (e) {}
            try {
                editor.textContent = text;
                editor.dispatchEvent(new InputEvent('input', { bubbles: true, inputType: 'insertText', data: text }));
                return 'ok';
            } catch (e2) {
                return 'failed';
            }
        })();
    """.trimIndent()
}

/**
 * Программно открывает скрытый `<input type="file">` (или кнопку загрузки файлов)
 * в интерфейсе `gemini.google.com`, чтобы наш `onShowFileChooser` мгновенно
 * передал скриншот/PDF задания без ручного выбора файла.
 */
internal fun buildGeminiTriggerUploadJs(): String = """
    (function() {
        var fileInput = document.querySelector('input[type="file"]');
        if (fileInput) {
            try { fileInput.click(); return 'file_input_clicked'; } catch (e) {}
        }
        var btns = document.querySelectorAll('button, [role="button"]');
        for (var i = 0; i < btns.length; i++) {
            var b = btns[i];
            var label = ((b.getAttribute('aria-label') || '') + ' ' + (b.innerText || '')).toLowerCase();
            if (label.indexOf('загрузить') !== -1 || label.indexOf('upload') !== -1 || label.indexOf('файл') !== -1 || label.indexOf('file') !== -1 || label.indexOf('добавить файл') !== -1 || label.indexOf('add file') !== -1) {
                try { b.click(); return 'upload_btn_clicked'; } catch (e) {}
            }
        }
        return 'not_found';
    })();
""".trimIndent()

/**
 * Извлекает текст последнего ответа Gemini на странице `gemini.google.com`
 * (для быстрого копирования или возврата JSON-скрипта в нативное ЦДЗ).
 */
internal fun buildGeminiExtractLastResponseJs(): String = """
    (function() {
        var selectors = [
            'model-response .markdown',
            'model-response message-content',
            'model-response',
            '.model-response-text',
            '[data-test-id="model-response-text"]',
            '.response-container-content .markdown'
        ];
        for (var i = 0; i < selectors.length; i++) {
            var nodes = document.querySelectorAll(selectors[i]);
            if (nodes && nodes.length > 0) {
                var last = nodes[nodes.length - 1];
                var txt = (last.innerText || last.textContent || '').trim();
                if (txt.length > 0) return txt;
            }
        }
        return '';
    })();
""".trimIndent()

internal data class GeminiWebLaunchRequest(
    val prompt: String = "",
    val attachmentUris: List<Uri> = emptyList(),
    val title: String = "Google Gemini",
    val autoReturnToScript: Boolean = false,
)

/**
 * Полноэкранный встроенный клиент Google Gemini (`gemini.google.com/app`)
 * с авторизацией через обычный Google-аккаунт пользователя (без API-ключей —
 * лимиты списываются с личного аккаунта Gemini Web).
 */
@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GeminiWebDialog(
    request: GeminiWebLaunchRequest,
    onDismiss: () -> Unit,
    onApplyResponseToScript: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    var isLoading by remember { mutableStateOf(true) }
    var currentUrl by remember { mutableStateOf(GEMINI_WEB_URL) }
    var promptAutoInjected by remember(request) { mutableStateOf(false) }

    val pendingFileCallback = remember { java.util.concurrent.atomic.AtomicReference<ValueCallback<Array<Uri>>?>(null) }
    val autoAttachNextChooser = remember { AtomicBoolean(false) }

    val systemFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        val cb = pendingFileCallback.getAndSet(null)
        if (cb != null) {
            cb.onReceiveValue(if (uris.isNullOrEmpty()) null else uris.toTypedArray())
        }
    }

    fun injectPromptIntoGemini(showToast: Boolean) {
        val wv = webViewRef ?: return
        if (request.prompt.isBlank()) return
        scope.launch {
            var injected = false
            for (attempt in 0 until 4) {
                val res = evaluateJsString(wv, buildGeminiInjectPromptJs(request.prompt), timeoutMs = 2000L)
                if (res == "ok") {
                    injected = true
                    break
                }
                delay(450L)
            }
            if (showToast) {
                val msg = if (injected) {
                    "Задание вставлено в поле Gemini — нажми «Отправить»"
                } else {
                    "Войди в Google-аккаунт, а текст задания уже скопирован в буфер"
                }
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    DisposableEffect(Unit) {
        // Всегда дублируем промпт в буфер обмена как мгновенный fallback
        if (request.prompt.isNotBlank()) {
            runCatching {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Задание для Gemini", request.prompt))
            }
        }
        onDispose {
            pendingFileCallback.getAndSet(null)?.onReceiveValue(null)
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
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
        ),
    ) {
        BackHandler {
            val wv = webViewRef
            if (wv != null && wv.canGoBack() && isGoogleAuthUrl(wv.url)) {
                wv.goBack()
            } else {
                onDismiss()
            }
        }

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = request.title.ifBlank { "Google Gemini" },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = when {
                                    isGoogleAuthUrl(currentUrl) -> "Войдите в свой Google-аккаунт"
                                    request.attachmentUris.isNotEmpty() -> "Личный аккаунт Gemini • готово вложений: ${request.attachmentUris.size}"
                                    else -> "Личный аккаунт Gemini (без API)"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    navigationIcon = {
                        ExpressiveIconButton(tooltipText = "Вернуться к ЦДЗ", onClick = onDismiss) {
                            Icon(Icons.Rounded.Close, contentDescription = "Закрыть")
                        }
                    },
                    actions = {
                        ExpressiveIconButton(
                            tooltipText = "Обновить Gemini",
                            onClick = { webViewRef?.reload() },
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Обновить")
                        }
                        ExpressiveIconButton(
                            tooltipText = "Открыть в Chrome",
                            onClick = {
                                runCatching {
                                    val openUrl = webViewRef?.url?.takeIf { it.startsWith("http") } ?: GEMINI_WEB_URL
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse(openUrl))
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                    )
                                }
                            },
                        ) {
                            Icon(Icons.Rounded.OpenInBrowser, contentDescription = "В браузере")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                    ),
                )
            },
            bottomBar = {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    tonalElevation = 3.dp,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (request.prompt.isNotBlank()) {
                            FilledTonalButton(
                                onClick = { injectPromptIntoGemini(showToast = true) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Rounded.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Вставить", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        if (request.attachmentUris.isNotEmpty()) {
                            FilledTonalButton(
                                onClick = {
                                    val wv = webViewRef ?: return@FilledTonalButton
                                    autoAttachNextChooser.set(true)
                                    scope.launch {
                                        val res = evaluateJsString(wv, buildGeminiTriggerUploadJs(), timeoutMs = 2000L)
                                        if (res == "not_found") {
                                            Toast.makeText(
                                                context,
                                                "Нажми «+» в поле Gemini — скрин/PDF подставится автоматически",
                                                Toast.LENGTH_LONG,
                                            ).show()
                                        }
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Rounded.AttachFile, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Скрин/PDF", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        OutlinedButton(
                            onClick = {
                                val wv = webViewRef ?: return@OutlinedButton
                                scope.launch {
                                    val ans = evaluateJsString(wv, buildGeminiExtractLastResponseJs(), timeoutMs = 2500L).orEmpty().trim()
                                    if (ans.isBlank()) {
                                        Toast.makeText(context, "Ответ Gemini ещё не готов на странице", Toast.LENGTH_SHORT).show()
                                        return@launch
                                    }
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("Ответ Gemini", ans))
                                    if (onApplyResponseToScript != null) {
                                        onApplyResponseToScript(ans)
                                        Toast.makeText(context, "Ответ Gemini передан в автозаполнение ЦДЗ", Toast.LENGTH_SHORT).show()
                                        onDismiss()
                                    } else {
                                        Toast.makeText(context, "Последний ответ Gemini скопирован", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = if (onApplyResponseToScript != null) Icons.Rounded.AutoAwesome else Icons.Rounded.ContentCopy,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = if (onApplyResponseToScript != null) "В скрипт" else "Ответ",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            },
        ) { paddingValues ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .background(MaterialTheme.colorScheme.background),
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            webViewRef = this
                            layoutParams = android.view.ViewGroup.LayoutParams(
                                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                            settings.apply {
                                javaScriptEnabled = true
                                domStorageEnabled = true
                                databaseEnabled = true
                                useWideViewPort = true
                                loadWithOverviewMode = true
                                allowContentAccess = true
                                allowFileAccess = true
                                setSupportMultipleWindows(true)
                                javaScriptCanOpenWindowsAutomatically = true
                                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                userAgentString = GEMINI_CHROME_MOBILE_UA
                            }

                            val cookieManager = CookieManager.getInstance()
                            cookieManager.setAcceptCookie(true)
                            cookieManager.setAcceptThirdPartyCookies(this, true)

                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    requestNav: WebResourceRequest?,
                                ): Boolean {
                                    val uri = requestNav?.url ?: return false
                                    val scheme = uri.scheme.orEmpty().lowercase(Locale.ROOT)
                                    if (scheme == "http" || scheme == "https") {
                                        return false
                                    }
                                    if (scheme == "intent") {
                                        runCatching {
                                            val fallback = Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME)
                                                .getStringExtra("browser_fallback_url")
                                            if (!fallback.isNullOrBlank() && fallback.startsWith("http")) {
                                                view?.loadUrl(fallback)
                                            }
                                        }
                                        return true
                                    }
                                    return true
                                }

                                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                    isLoading = true
                                    if (!url.isNullOrBlank()) currentUrl = url
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    isLoading = false
                                    if (!url.isNullOrBlank()) currentUrl = url
                                    runCatching { CookieManager.getInstance().flush() }
                                    if (isGeminiAppUrl(url) && !promptAutoInjected && request.prompt.isNotBlank()) {
                                        promptAutoInjected = true
                                        scope.launch {
                                            delay(650L)
                                            injectPromptIntoGemini(showToast = false)
                                        }
                                    }
                                }
                            }

                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    progress = newProgress
                                    if (newProgress >= 100) isLoading = false
                                }

                                override fun onShowFileChooser(
                                    webView: WebView?,
                                    filePathCallback: ValueCallback<Array<Uri>>?,
                                    fileChooserParams: FileChooserParams?,
                                ): Boolean {
                                    if (filePathCallback == null) return false
                                    if (autoAttachNextChooser.compareAndSet(true, false) && request.attachmentUris.isNotEmpty()) {
                                        filePathCallback.onReceiveValue(request.attachmentUris.toTypedArray())
                                        Toast.makeText(
                                            context,
                                            "Прикреплено вложений ЦДЗ: ${request.attachmentUris.size}",
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                        return true
                                    }
                                    pendingFileCallback.getAndSet(null)?.onReceiveValue(null)
                                    pendingFileCallback.set(filePathCallback)
                                    runCatching {
                                        systemFilePicker.launch(arrayOf("image/*", "application/pdf", "*/*"))
                                    }.onFailure {
                                        pendingFileCallback.getAndSet(null)?.onReceiveValue(null)
                                    }
                                    return true
                                }

                                override fun onCreateWindow(
                                    view: WebView?,
                                    isDialog: Boolean,
                                    isUserGesture: Boolean,
                                    resultMsg: android.os.Message?,
                                ): Boolean {
                                    val mainView = view ?: return false
                                    val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                                    val tempWebView = WebView(mainView.context)
                                    var handled = false
                                    val forward: (String?) -> Unit = { newUrl ->
                                        if (!handled && !newUrl.isNullOrBlank() && newUrl != "about:blank") {
                                            handled = true
                                            mainView.post { mainView.loadUrl(newUrl) }
                                            tempWebView.post { tempWebView.destroy() }
                                        }
                                    }
                                    tempWebView.webViewClient = object : WebViewClient() {
                                        override fun shouldOverrideUrlLoading(wv: WebView?, req: WebResourceRequest?): Boolean {
                                            forward(req?.url?.toString())
                                            return true
                                        }

                                        override fun onPageStarted(wv: WebView?, url: String?, favicon: Bitmap?) {
                                            forward(url)
                                        }
                                    }
                                    transport.webView = tempWebView
                                    resultMsg.sendToTarget()
                                    return true
                                }
                            }

                            loadUrl(GEMINI_WEB_URL)
                        }
                    },
                )

                if (isLoading && progress < 100) {
                    LinearProgressIndicator(
                        progress = { progress / 100f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .align(Alignment.TopCenter),
                    )
                }
            }
        }
    }
}
