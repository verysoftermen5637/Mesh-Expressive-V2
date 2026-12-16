package ru.mesh.expressive.feature.cdz

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.webkit.WebView
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import ru.mesh.expressive.feature.mo.MoRegionFeatures
import ru.mesh.expressive.ui.components.PreparedCdzImage
import ru.mesh.expressive.ui.components.formatStructuredCdzText
import ru.mesh.expressive.ui.components.prepareCdzImagesForClipboard
import java.io.File
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.abs

internal enum class CdzNavMode {
    API_COMPLETE,
    STEPPER_CLICK,
    LINK_URLS,
    NEXT_BUTTON,
    SINGLE_PAGE,
}

internal data class CdzNavStep(
    val index: Int,
    val label: String,
    val url: String = "",
    val isActive: Boolean = false,
)

internal data class CdzNavigationPlan(
    val mode: CdzNavMode,
    val provider: String,
    val steps: List<CdzNavStep>,
    val activeIndex: Int,
    val apiTaskCount: Int,
    val hasCrossOriginIframe: Boolean,
    val currentUrl: String,
    val pageTitle: String,
    val sequentialLocked: Boolean = false,
    val sequentialTotalHint: Int = 0,
)

internal data class CdzAutoCollectProgress(
    val currentStep: Int,
    val totalSteps: Int?,
    val statusText: String,
    val capturedCount: Int,
)

internal data class ObservedWebMedia(
    val url: String,
    val type: String,
    val label: String,
    val timestampMs: Long,
)

internal data class CdzCollectedStep(
    val stepNumber: Int,
    val label: String,
    val pageUrl: String,
    val tasksJson: JSONArray,
    val rawText: String,
    val images: List<PreparedCdzImage>,
    val media: List<CdzMediaAttachment>,
    val hasCrossOriginIframe: Boolean,
    val visualCaptureUsed: Boolean,
    val contentSignature: String,
)

internal data class CdzAutoCollectResult(
    val title: String,
    val provider: String,
    val pageUrl: String,
    val sections: List<CdzPdfSection>,
    val combinedText: String,
    val totalTasksCount: Int,
    val totalImagesCount: Int,
    val totalMediaCount: Int,
    val allImages: List<PreparedCdzImage>,
    val allMedia: List<CdzMediaAttachment>,
    val stepsCollected: Int,
    val stoppedEarly: Boolean,
    val sequentialLockedReason: String? = null,
    val sequentialTotalHint: Int = 0,
)

private const val MAX_AUTO_STEPS = 30
private const val MAX_SCROLL_SHOTS_PER_STEP = 4
internal const val MAX_PDF_IMAGES_PER_EXPORT = 60

private val DANGEROUS_BUTTON_PATTERNS = listOf(
    "завершить",
    "сдать",
    "отправить",
    "проверить",
    "ответить",
    "готово",
    "сохранить ответ",
    "подтвердить",
    "начать попытку",
    "начать тест",
    "повторить попытку",
    "сбросить",
    "выйти",
    "выход",
    "удалить",
    "оплатить",
    "купить",
    "finish",
    "submit",
    "complete",
    "check answer",
    "confirm",
    "logout",
    "sign out",
    "reset",
    "delete",
)

private val OBSERVED_MEDIA_EXT_REGEX = Regex(
    """\.(mp3|wav|ogg|m4a|aac|flac|opus|mp4|webm|pdf)(?:\?|#|$)""",
    RegexOption.IGNORE_CASE,
)

internal fun isDangerousActionLabel(label: String): Boolean {
    val norm = label.lowercase(Locale.ROOT).replace(Regex("""\s+"""), " ").trim()
    if (norm.isBlank()) return false
    return DANGEROUS_BUTTON_PATTERNS.any { pattern -> norm.contains(pattern) }
}

/**
 * Классифицирует сетевые запросы WebView (включая ресурсы внутри cross-origin iframe)
 * и выделяет реальные аудио/видео/PDF-материалы заданий.
 */
internal fun classifyObservedMediaUrl(url: String): Pair<String, String>? {
    val clean = url.trim()
    if (!clean.startsWith("http://") && !clean.startsWith("https://")) return null
    val low = clean.lowercase(Locale.ROOT)
    if (low.contains("google-analytics") || low.contains("mc.yandex") || low.contains("sentry") ||
        low.contains("doubleclick") || low.contains("favicon") || low.contains("/fonts/")
    ) {
        return null
    }
    val match = OBSERVED_MEDIA_EXT_REGEX.find(low) ?: return null
    val ext = match.groupValues[1].lowercase(Locale.ROOT)
    val type = when (ext) {
        "mp3", "wav", "ogg", "m4a", "aac", "flac", "opus" -> "audio"
        "mp4", "webm" -> "video"
        "pdf" -> "file"
        else -> return null
    }
    val filePart = clean.substringBefore('?').substringBefore('#').substringAfterLast('/', "")
        .take(48)
        .ifBlank { if (type == "audio") "Аудиозапись" else if (type == "video") "Видео" else "Документ PDF" }
    return type to filePart
}

internal fun decodeEvaluateJsResult(raw: String?): String? {
    if (raw == null || raw == "null" || raw == "undefined") return null
    val trimmed = raw.trim()
    if (trimmed.startsWith('"') && trimmed.endsWith('"')) {
        return runCatching { JSONArray("[$trimmed]").optString(0) }.getOrNull()
    }
    return trimmed
}

internal suspend fun evaluateJsString(
    webView: WebView,
    script: String,
    timeoutMs: Long = 5000L,
): String? = withTimeoutOrNull(timeoutMs) {
    suspendCancellableCoroutine { cont ->
        webView.post {
            runCatching {
                webView.evaluateJavascript(script) { value ->
                    if (cont.isActive) {
                        cont.resume(decodeEvaluateJsResult(value))
                    }
                }
            }.onFailure {
                if (cont.isActive) cont.resume(null)
            }
        }
    }
}

internal fun parseNavigationPlanJson(rawJson: String?): CdzNavigationPlan {
    if (rawJson.isNullOrBlank()) {
        return CdzNavigationPlan(
            mode = CdzNavMode.SINGLE_PAGE,
            provider = "ЦДЗ",
            steps = emptyList(),
            activeIndex = 0,
            apiTaskCount = 0,
            hasCrossOriginIframe = false,
            currentUrl = "",
            pageTitle = "",
        )
    }
    val obj = runCatching { JSONObject(rawJson) }.getOrNull()
        ?: return CdzNavigationPlan(
            mode = CdzNavMode.SINGLE_PAGE,
            provider = "ЦДЗ",
            steps = emptyList(),
            activeIndex = 0,
            apiTaskCount = 0,
            hasCrossOriginIframe = false,
            currentUrl = "",
            pageTitle = "",
        )
    val rawMode = obj.optString("mode", "single_page").lowercase(Locale.ROOT)
    val mode = when (rawMode) {
        "api_complete" -> CdzNavMode.API_COMPLETE
        "stepper_click" -> CdzNavMode.STEPPER_CLICK
        "link_urls" -> CdzNavMode.LINK_URLS
        "next_button" -> CdzNavMode.NEXT_BUTTON
        else -> CdzNavMode.SINGLE_PAGE
    }
    val stepsArr = obj.optJSONArray("steps") ?: JSONArray()
    val steps = buildList {
        for (i in 0 until minOf(stepsArr.length(), MAX_AUTO_STEPS)) {
            val s = stepsArr.optJSONObject(i) ?: continue
            val label = s.optString("label").trim().ifBlank { "${i + 1}" }
            if (isDangerousActionLabel(label)) continue
            add(
                CdzNavStep(
                    index = s.optInt("index", i),
                    label = label,
                    url = s.optString("url").trim(),
                    isActive = s.optBoolean("isActive", false),
                ),
            )
        }
    }
    val url = obj.optString("currentUrl").trim()
    val provider = obj.optString("provider").trim().ifBlank { MoRegionFeatures.classifyMoCdzProvider(url) }
    val sequentialLocked = obj.optBoolean("sequentialLocked", false)
    val sequentialTotalHint = obj.optInt("sequentialTotalHint", 0).coerceAtLeast(0)
    return CdzNavigationPlan(
        mode = if (sequentialLocked || ((mode == CdzNavMode.STEPPER_CLICK || mode == CdzNavMode.LINK_URLS) && steps.size < 2)) {
            CdzNavMode.SINGLE_PAGE
        } else {
            mode
        },
        provider = provider,
        steps = if (sequentialLocked) emptyList() else steps,
        activeIndex = obj.optInt("activeIndex", 0).coerceAtLeast(0),
        apiTaskCount = obj.optInt("apiTaskCount", 0).coerceAtLeast(0),
        hasCrossOriginIframe = obj.optBoolean("hasCrossOriginIframe", false),
        currentUrl = url,
        pageTitle = obj.optString("pageTitle").trim(),
        sequentialLocked = sequentialLocked,
        sequentialTotalHint = sequentialTotalHint,
    )
}

/**
 * Определяет, является ли извлечённый текст только мусором внешней оболочки
 * (например, «От учителя\n1\n2\n3\n4\n5» на Учи.ру ЦОК поверх cross-origin iframe).
 */
internal fun isChromeNoiseOnlyText(text: String, stepLabels: Set<String>): Boolean {
    val cleaned = text
        .replace(Regex("""</?(?:body|html)[^>]*>""", RegexOption.IGNORE_CASE), " ")
        .trim()
    if (cleaned.isBlank()) return true
    val tokens = cleaned
        .split(Regex("""\s+"""))
        .map { it.trim() }
        .filter { it.isNotBlank() }
    if (tokens.isEmpty()) return true
    val normalizedStepLabels = stepLabels.map { it.lowercase(Locale.ROOT).trim() }.toSet()
    val nonNavTokens = tokens.filter { tok ->
        val low = tok.lowercase(Locale.ROOT)
        !Regex("""^\d{1,2}$""").matches(low) &&
            low !in normalizedStepLabels &&
            low !in setOf("от", "учителя", "задание", "задания", "назад", "далее", "выход", "меню", "урок")
    }
    return nonNavTokens.isEmpty() || (cleaned.length < 70 && nonNavTokens.size <= 3)
}

/**
 * Удаляет повторяющиеся на >=80% шагов строки-шапки/футеры сайта (при >=3 шагах),
 * сохраняя уникальные условия каждого задания.
 */
internal fun deduplicateCommonLines(stepTexts: List<String>): List<String> {
    if (stepTexts.size < 3) return stepTexts
    val lineDocCounts = HashMap<String, Int>()
    val perStepLines = stepTexts.map { txt ->
        val lines = txt.lines().map { it.trim() }.filter { it.isNotBlank() }
        lines.distinct().forEach { line ->
            lineDocCounts[line] = (lineDocCounts[line] ?: 0) + 1
        }
        lines
    }
    val threshold = ((stepTexts.size * 4) + 4) / 5 // ceil(0.8 * N)
    val boilerplate = lineDocCounts.entries
        .filter { (line, count) ->
            count >= threshold && line.length <= 90 && !line.contains('?') && !line.contains("Варианты ответа")
        }
        .map { it.key }
        .toSet()
    if (boilerplate.isEmpty()) return stepTexts
    return perStepLines.map { lines ->
        lines.filterNot { it in boilerplate }.joinToString("\n").trim()
    }
}

internal fun computeFrameFingerprint(bitmap: Bitmap, gridSize: Int = 16): LongArray {
    val w = bitmap.width
    val h = bitmap.height
    if (w <= 0 || h <= 0) return LongArray(0)
    val out = LongArray(gridSize * gridSize)
    var idx = 0
    for (gy in 0 until gridSize) {
        val y = ((gy + 0.5f) * h / gridSize).toInt().coerceIn(0, h - 1)
        for (gx in 0 until gridSize) {
            val x = ((gx + 0.5f) * w / gridSize).toInt().coerceIn(0, w - 1)
            val px = bitmap.getPixel(x, y)
            // Квантованный RGB (5 бит на канал), чтобы мелкий антиалиасинг не давал ложных отличий
            val r = (px shr 19) and 0x1F
            val g = (px shr 11) and 0x1F
            val b = (px shr 3) and 0x1F
            out[idx++] = ((r shl 10) or (g shl 5) or b).toLong()
        }
    }
    return out
}

internal fun frameDifferenceRatio(a: LongArray?, b: LongArray?): Float {
    if (a == null || b == null || a.isEmpty() || a.size != b.size) return 1f
    var diffCount = 0
    for (i in a.indices) {
        val pa = a[i]
        val pb = b[i]
        if (pa == pb) continue
        val dr = abs(((pa shr 10) and 0x1F) - ((pb shr 10) and 0x1F))
        val dg = abs(((pa shr 5) and 0x1F) - ((pb shr 5) and 0x1F))
        val db = abs((pa and 0x1F) - (pb and 0x1F))
        if (dr + dg + db >= 3) diffCount++
    }
    return diffCount.toFloat() / a.size.toFloat()
}

internal fun isBlankOrLoadingFrame(bitmap: Bitmap): Boolean {
    val fp = computeFrameFingerprint(bitmap, gridSize = 12)
    if (fp.isEmpty()) return true
    val first = fp[0]
    var sameAsCorner = 0
    for (v in fp) {
        val dr = abs(((v shr 10) and 0x1F) - ((first shr 10) and 0x1F))
        val dg = abs(((v shr 5) and 0x1F) - ((first shr 5) and 0x1F))
        val db = abs((v and 0x1F) - (first and 0x1F))
        if (dr + dg + db <= 2) sameAsCorner++
    }
    return sameAsCorner.toFloat() / fp.size.toFloat() > 0.96f
}

/**
 * JS-скрипт автодогрузки всех заданий БЦОК TestingPlayer (`Work/Get` -> `TaskContent/Get`)
 * прямо из WebView-сессии без перекликивания страниц.
 */
internal fun buildApkproFetchAllTasksJs(nonce: String): String {
    val safeNonce = JSONObject.quote(nonce)
    return """
        (function() {
            var NONCE = $safeNonce;
            function finish(count) {
                try {
                    if (window.MeshCdzBridge && typeof window.MeshCdzBridge.onPrefetchDone === 'function') {
                        window.MeshCdzBridge.onPrefetchDone(NONCE, String(count || 0));
                    }
                } catch (e) {}
            }
            try {
                var work = window.__meshCapturedWorkGet;
                var apiBase = window.__meshCapturedWorkApiBase || 'https://api-testing.academy-content.apkpro.ru/api/services/app';
                var auth = window.__meshCapturedAuthToken || '';
                if (!work || !Array.isArray(work.tasks) || work.tasks.length < 2) {
                    finish(0);
                    return;
                }
                window.__meshCapturedTestingTasks = window.__meshCapturedTestingTasks || {};
                var missing = [];
                for (var i = 0; i < work.tasks.length; i++) {
                    var wt = work.tasks[i];
                    if (!wt || !wt.contentId) continue;
                    var cid = String(wt.contentId);
                    if (!window.__meshCapturedTestingTasks[cid]) {
                        missing.push({ cid: cid, num: wt.number || (i + 1) });
                    }
                }
                if (missing.length === 0) {
                    finish(Object.keys(window.__meshCapturedTestingTasks).length);
                    return;
                }
                var headers = { 'Accept': 'application/json' };
                if (auth) headers['Authorization'] = auth;
                var jobs = missing.slice(0, 35).map(function(m) {
                    return fetch(apiBase.replace(/\/+$/, '') + '/TaskContent/Get?id=' + encodeURIComponent(m.cid), {
                        method: 'GET',
                        headers: headers,
                        credentials: 'include'
                    }).then(function(r) { return r.ok ? r.json() : null; }).then(function(j) {
                        var res = j && j.result ? j.result : j;
                        if (res && typeof res === 'object') {
                            res.__meshOrderNum = m.num;
                            window.__meshCapturedTestingTasks[m.cid] = res;
                        }
                    }).catch(function() {});
                });
                Promise.all(jobs).then(function() {
                    finish(Object.keys(window.__meshCapturedTestingTasks).length);
                }).catch(function() {
                    finish(Object.keys(window.__meshCapturedTestingTasks).length);
                });
            } catch (e) {
                finish(0);
            }
        })();
    """.trimIndent()
}

/**
 * Универсальный JS-анализатор структуры многостраничного ЦДЗ:
 * 1) Проверяет полноту уже перехваченного API (МЭШ / БЦОК / Взлёт).
 * 2) Ищет числовую панель шагов (`1 2 3 4 5`, `Задание 1..N`) — Учи.ру ЦОК, БЦОК, Взлёт, МЭШ, Skysmart, Фоксфорд, РЭШ.
 * 3) Ищет список ссылок/вкладок заданий (`/task/1`, `/task/2`, ...).
 * 4) Ищет безопасную кнопку «Далее / Следующее задание / →» с чёрным списком кнопок сдачи теста.
 */
internal fun buildCdzNavigationDiscoveryJs(): String {
    return """
        (function() {
            var DANGEROUS = [
                'завершить','сдать','отправить','проверить','ответить','готово',
                'сохранить ответ','подтвердить','начать попытку','начать тест',
                'повторить','сбросить','выйти','выход','удалить','оплатить','купить',
                'finish','submit','complete','check','confirm','logout','sign out','reset','delete'
            ];
            var BAD_ANCESTOR_RE = /(answer|option|variant|choice|radio|checkbox|keyboard|numpad|calc|calendar|datepicker|matrix|table-answer|dropzone|drag)/i;
            var GOOD_NAV_RE = /(nav|step|task|pager|pagin|slide|bead|lesson|card|question|progress|tab|menu|sidebar|header|topbar|list|bar|switcher|number|dot|bullet|olymp|exercise|problem|item)/i;
            var STEP_NUM_RE = /^(?:(?:задание|вопрос|задача|шаг|слайд|карточка|этап|упражнение|часть|task|step|question|problem|part)\s*)?(?:№|#)?\s*(\d{1,2})$/i;
            var NEXT_EXACT_RE = /^(?:далее|следующее|следующий|следующая|следующее\s+задание|следующий\s+вопрос|следующая\s+задача|следующий\s+шаг|след\.?|впер[её]д|к\s+следующему|next|next\s+task|next\s+question|next\s+step|→|›|»|>)$/i;

            function normText(s) {
                return String(s || '').replace(/\s+/g, ' ').trim();
            }
            function isDangerous(txt) {
                var low = normText(txt).toLowerCase();
                if (!low) return false;
                for (var i = 0; i < DANGEROUS.length; i++) {
                    if (low.indexOf(DANGEROUS[i]) !== -1) return true;
                }
                return false;
            }
            function isVisible(el) {
                if (!el || el.nodeType !== 1) return false;
                try {
                    var st = window.getComputedStyle(el);
                    if (!st || st.display === 'none' || st.visibility === 'hidden' || parseFloat(st.opacity) < 0.05) return false;
                    var r = el.getBoundingClientRect();
                    return r.width >= 12 && r.height >= 12;
                } catch (e) { return false; }
            }
            function getAllElementsDeep(root) {
                var out = [];
                function scan(scope) {
                    if (!scope || !scope.querySelectorAll) return;
                    try {
                        var nodes = scope.querySelectorAll('*');
                        for (var i = 0; i < nodes.length; i++) {
                            var n = nodes[i];
                            out.push(n);
                            if (n.shadowRoot) scan(n.shadowRoot);
                        }
                    } catch (e) {}
                }
                scan(root);
                return out;
            }
            function hasBadAncestor(el) {
                var cur = el;
                var depth = 0;
                while (cur && depth < 6) {
                    var tag = (cur.tagName || '').toLowerCase();
                    if (tag === 'table' || tag === 'tbody' || tag === 'td' || tag === 'label') {
                        if (!cur.closest || !cur.closest('nav, header, [role="tablist"], [role="navigation"]')) return true;
                    }
                    var cls = String(cur.className || '') + ' ' + String(cur.id || '');
                    if (BAD_ANCESTOR_RE.test(cls)) return true;
                    if (cur.querySelector && cur.querySelector('input[type="radio"], input[type="checkbox"]')) return true;
                    cur = cur.parentElement;
                    depth++;
                }
                return false;
            }
            function hasGoodNavAncestor(el) {
                var cur = el;
                var depth = 0;
                while (cur && depth < 6) {
                    var tag = (cur.tagName || '').toLowerCase();
                    var role = (cur.getAttribute && cur.getAttribute('role')) || '';
                    if (tag === 'nav' || tag === 'header' || tag === 'aside' || role === 'tablist' || role === 'navigation') return true;
                    var cls = String(cur.className || '') + ' ' + String(cur.id || '') + ' ' + String((cur.getAttribute && cur.getAttribute('aria-label')) || '');
                    if (GOOD_NAV_RE.test(cls)) return true;
                    cur = cur.parentElement;
                    depth++;
                }
                return false;
            }
            function isInteractiveOrStepLike(el) {
                var tag = (el.tagName || '').toLowerCase();
                if (tag === 'a' || tag === 'button') return true;
                var role = (el.getAttribute('role') || '').toLowerCase();
                if (role === 'button' || role === 'tab' || role === 'link' || role === 'menuitem') return true;
                if (el.hasAttribute('onclick') || el.hasAttribute('href') || el.hasAttribute('data-step') || el.hasAttribute('data-task') || el.hasAttribute('data-index')) return true;
                var tabIdx = el.getAttribute('tabindex');
                if (tabIdx !== null && tabIdx !== '-1') return true;
                try {
                    if (window.getComputedStyle(el).cursor === 'pointer') return true;
                } catch (e) {}
                return false;
            }
            function promoteToClickableWrapper(el, expectedText) {
                var best = el;
                var cur = el.parentElement;
                for (var up = 0; up < 3 && cur; up++) {
                    var t = normText(cur.innerText || cur.textContent);
                    if (t !== expectedText) break;
                    var r = cur.getBoundingClientRect();
                    if (r.width > 240 || r.height > 110) break;
                    if (isInteractiveOrStepLike(cur) || cur.tagName.toLowerCase() === 'li') {
                        best = cur;
                    }
                    cur = cur.parentElement;
                }
                return best;
            }
            function isStepActive(el) {
                if (!el) return false;
                var ac = (el.getAttribute('aria-current') || '').toLowerCase();
                var as = (el.getAttribute('aria-selected') || '').toLowerCase();
                if (ac && ac !== 'false') return true;
                if (as === 'true') return true;
                var cls = String(el.className || '').toLowerCase();
                if (/(active|current|selected|is-active|is-current|_active|_current|--active|--current)/.test(cls)) return true;
                var p = el.parentElement;
                if (p) {
                    var pCls = String(p.className || '').toLowerCase();
                    if (/(active|current|selected|is-active|is-current)/.test(pCls)) return true;
                }
                return false;
            }
            function getStepHref(el) {
                var a = (el.tagName || '').toLowerCase() === 'a' ? el : (el.closest ? el.closest('a[href]') : null);
                if (!a) return '';
                var raw = (a.getAttribute('href') || '').trim();
                if (!raw || raw.charAt(0) === '#' || raw.toLowerCase().indexOf('javascript:') === 0) return '';
                try {
                    return new URL(raw, window.location.href).href;
                } catch (e) { return ''; }
            }

            // 1. Проверяем cross-origin iframes и уже перехваченный API
            var crossOriginIframes = 0;
            var iframes = document.querySelectorAll('iframe');
            for (var fi = 0; fi < iframes.length; fi++) {
                try {
                    var idoc = iframes[fi].contentDocument;
                    if (!idoc || !idoc.body) crossOriginIframes++;
                } catch (err) {
                    crossOriginIframes++;
                }
            }

            var apiTaskCount = 0;
            try {
                var cj = window.__meshCapturedChallengeJson;
                if (typeof cj === 'string') cj = JSON.parse(cj);
                if (cj) {
                    var groups = cj.challenge_test_groups || cj.test_groups || cj.groups;
                    if (Array.isArray(groups)) {
                        for (var gi = 0; gi < groups.length; gi++) {
                            var gt = groups[gi] && (groups[gi].challenge_tasks || groups[gi].tasks);
                            if (Array.isArray(gt)) apiTaskCount += gt.length;
                        }
                    } else if (Array.isArray(cj.challenge_tasks || cj.tasks)) {
                        apiTaskCount = (cj.challenge_tasks || cj.tasks).length;
                    }
                }
            } catch (e) {}
            try {
                var work = window.__meshCapturedWorkGet;
                var tpMap = window.__meshCapturedTestingTasks;
                if (tpMap && typeof tpMap === 'object') {
                    var tpCount = Object.keys(tpMap).length;
                    if (work && Array.isArray(work.tasks) && work.tasks.length > 0 && tpCount >= work.tasks.length) {
                        apiTaskCount = Math.max(apiTaskCount, tpCount);
                    } else if (tpCount >= 2 && !work) {
                        apiTaskCount = Math.max(apiTaskCount, tpCount);
                    }
                }
            } catch (e) {}

            // Если в API уже >= 2 полных задания и нет cross-origin iframe, сразу отдаём API_COMPLETE
            if (apiTaskCount >= 2 && crossOriginIframes === 0) {
                return JSON.stringify({
                    mode: 'api_complete',
                    provider: '',
                    steps: [],
                    activeIndex: 0,
                    apiTaskCount: apiTaskCount,
                    hasCrossOriginIframe: false,
                    currentUrl: window.location.href || '',
                    pageTitle: document.title || ''
                });
            }

            // 2. Поиск числового Stepper (`1 2 3 4 5` / `Задание 1..N`)
            var allEls = getAllElementsDeep(document);
            var numCandidates = [];
            var seenCand = [];
            for (var i = 0; i < allEls.length; i++) {
                var el = allEls[i];
                var tag = (el.tagName || '').toLowerCase();
                if (tag === 'script' || tag === 'style' || tag === 'svg' || tag === 'path' || tag === 'option' || tag === 'input' || tag === 'textarea') continue;
                if (!isVisible(el)) continue;
                var r = el.getBoundingClientRect();
                if (r.width > 240 || r.height > 110) continue;
                var txt = normText(el.innerText || el.textContent);
                if (!txt || txt.length > 24) continue;
                var m = txt.match(STEP_NUM_RE);
                if (!m) continue;
                var numVal = parseInt(m[1], 10);
                if (!(numVal >= 1 && numVal <= 40)) continue;
                if (hasBadAncestor(el)) continue;
                var target = promoteToClickableWrapper(el, txt);
                if (seenCand.indexOf(target) !== -1) continue;
                if (!isInteractiveOrStepLike(target) && !hasGoodNavAncestor(target)) continue;
                seenCand.push(target);
                numCandidates.push({
                    el: target,
                    num: numVal,
                    label: txt,
                    rect: target.getBoundingClientRect(),
                    href: getStepHref(target)
                });
            }

            // Группируем кандидатов по общему контейнеру (глубина 1..4)
            var containerMap = [];
            function addToContainer(container, cand) {
                if (!container || container === document.body || container === document.documentElement) return;
                for (var ci = 0; ci < containerMap.length; ci++) {
                    if (containerMap[ci].node === container) {
                        containerMap[ci].items.push(cand);
                        return;
                    }
                }
                containerMap.push({ node: container, items: [cand] });
            }
            for (var ni = 0; ni < numCandidates.length; ni++) {
                var c = numCandidates[ni];
                var anc = c.el.parentElement;
                for (var d = 0; d < 4 && anc; d++) {
                    addToContainer(anc, c);
                    anc = anc.parentElement;
                }
            }

            var bestGroup = null;
            var bestScore = -999;
            for (var gi2 = 0; gi2 < containerMap.length; gi2++) {
                var grp = containerMap[gi2];
                // Оставляем уникальные номера (берём первый на каждый номер)
                var byNum = {};
                var unique = [];
                for (var k = 0; k < grp.items.length; k++) {
                    var it = grp.items[k];
                    if (!byNum[it.num]) {
                        byNum[it.num] = it;
                        unique.push(it);
                    }
                }
                if (unique.length < 2 || unique.length > 35) continue;
                unique.sort(function(a, b) { return a.num - b.num; });
                if (unique[0].num !== 1) continue;
                // Проверяем последовательность (1, 2, ... без гигантских пропусков)
                var maxNum = unique[unique.length - 1].num;
                if (maxNum > unique.length + 2) continue;

                var score = unique.length * 4;
                if (hasGoodNavAncestor(grp.node)) score += 38;
                // Проверка выравнивания в строку или столбец
                var sameRow = true;
                var sameCol = true;
                var baseTop = unique[0].rect.top;
                var baseLeft = unique[0].rect.left;
                var activeFound = false;
                var interactiveCount = 0;
                for (var u = 0; u < unique.length; u++) {
                    if (Math.abs(unique[u].rect.top - baseTop) > 22) sameRow = false;
                    if (Math.abs(unique[u].rect.left - baseLeft) > 26) sameCol = false;
                    if (isStepActive(unique[u].el)) activeFound = true;
                    if (isInteractiveOrStepLike(unique[u].el)) interactiveCount++;
                }
                if (sameRow || sameCol) score += 28;
                if (baseTop < 260 || baseTop > (window.innerHeight - 170) || baseLeft < 240) score += 20;
                if (activeFound) score += 24;
                if (interactiveCount === unique.length) score += 16;
                var distinctHrefs = {};
                var hrefCount = 0;
                for (var hu = 0; hu < unique.length; hu++) {
                    if (unique[hu].href && !distinctHrefs[unique[hu].href]) {
                        distinctHrefs[unique[hu].href] = true;
                        hrefCount++;
                    }
                }
                if (hrefCount >= 2) score += 22;
                // Предпочитаем более тесный контейнер при равном числе элементов
                var cRect = grp.node.getBoundingClientRect();
                if (cRect.height < 140 || cRect.width < 280) score += 10;

                if (score > bestScore) {
                    bestScore = score;
                    bestGroup = { items: unique, hrefCount: hrefCount };
                }
            }

            if (bestGroup && bestScore >= 25) {
                // Проверяем, не является ли stepper чисто декоративным серверным индикатором прогресса
                // (например, «Цифровой учитель» 01math: <form method="post"> + input[name="current_task_id"]
                // и ссылки <a href="javascript:void(0)"> без JS-обработчиков клика).
                function hasFrameworkOrJsClick(el) {
                    var cur = el;
                    for (var depth = 0; depth < 3 && cur; depth++) {
                        if (cur.onclick || cur.getAttribute('onclick') || cur.getAttribute('ng-click')) return true;
                        var keys = Object.keys(cur);
                        for (var ki = 0; ki < keys.length; ki++) {
                            var k = keys[ki];
                            if (k.indexOf('__reactProps') === 0 || k.indexOf('__reactEventHandlers') === 0 || k.indexOf('__vue') === 0) {
                                return true;
                            }
                        }
                        cur = cur.parentElement;
                    }
                    return false;
                }
                var is01MathServerForm = (window.location.href || '').toLowerCase().indexOf('/01math/') !== -1 ||
                    !!document.querySelector('form[method="post"] input[name="current_task_id"], input[name="force_finish_task"]');
                var voidLinkCount = 0;
                var jsHandlerCount = 0;
                for (var chk = 0; chk < bestGroup.items.length; chk++) {
                    var cEl = bestGroup.items[chk].el;
                    var aNode = ((cEl.tagName || '').toLowerCase() === 'a') ? cEl : (cEl.querySelector ? cEl.querySelector('a') : null);
                    var rawHref = aNode ? (aNode.getAttribute('href') || '').trim().toLowerCase() : '';
                    if (rawHref === 'javascript:void(0)' || rawHref === 'javascript:;' || rawHref === '#') {
                        voidLinkCount++;
                    }
                    if (hasFrameworkOrJsClick(cEl) || (aNode && hasFrameworkOrJsClick(aNode))) {
                        jsHandlerCount++;
                    }
                }
                var isReadOnlyProgressIndicator = is01MathServerForm ||
                    (voidLinkCount >= bestGroup.items.length && jsHandlerCount === 0 && bestGroup.hrefCount === 0);

                if (isReadOnlyProgressIndicator) {
                    return JSON.stringify({
                        mode: 'single_page',
                        provider: '',
                        steps: [],
                        activeIndex: 0,
                        apiTaskCount: apiTaskCount,
                        hasCrossOriginIframe: crossOriginIframes > 0,
                        currentUrl: window.location.href || '',
                        pageTitle: document.title || '',
                        sequentialLocked: true,
                        sequentialTotalHint: bestGroup.items.length
                    });
                }

                // Очищаем старые маркеры
                try {
                    var oldMarked = document.querySelectorAll('[data-mesh-step-idx]');
                    for (var om = 0; om < oldMarked.length; om++) oldMarked[om].removeAttribute('data-mesh-step-idx');
                } catch (e) {}

                var stepsOut = [];
                var activeIdx = 0;
                for (var s = 0; s < bestGroup.items.length; s++) {
                    var stItem = bestGroup.items[s];
                    var active = isStepActive(stItem.el);
                    if (active) activeIdx = s;
                    try { stItem.el.setAttribute('data-mesh-step-idx', String(s)); } catch (e) {}
                    stepsOut.push({
                        index: s,
                        label: stItem.label,
                        url: stItem.href || '',
                        isActive: active
                    });
                }
                var allHaveDistinctUrls = bestGroup.hrefCount >= bestGroup.items.length && bestGroup.items.length >= 2;
                return JSON.stringify({
                    mode: allHaveDistinctUrls ? 'link_urls' : 'stepper_click',
                    provider: '',
                    steps: stepsOut,
                    activeIndex: activeIdx,
                    apiTaskCount: apiTaskCount,
                    hasCrossOriginIframe: crossOriginIframes > 0,
                    currentUrl: window.location.href || '',
                    pageTitle: document.title || '',
                    sequentialLocked: false,
                    sequentialTotalHint: stepsOut.length
                });
            }

            // 3. Поиск списка именованных ссылок/вкладок заданий (Взлёт, ЯКласс, РЭШ, Фоксфорд)
            var navContainers = document.querySelectorAll('nav, aside, [role="tablist"], [role="navigation"], [class*="sidebar"], [class*="Sidebar"], [class*="task-list"], [class*="TaskList"], [class*="tasks"], [class*="Tasks"], [class*="stepper"], [class*="Stepper"], [class*="lesson"], [class*="Lesson"], [class*="olymp"]');
            var bestLinkList = null;
            for (var nc = 0; nc < navContainers.length; nc++) {
                var box = navContainers[nc];
                if (!isVisible(box)) continue;
                var anchors = box.querySelectorAll('a[href], [role="tab"], button');
                var validLinks = [];
                var seenUrls = {};
                for (var ai = 0; ai < anchors.length; ai++) {
                    var a = anchors[ai];
                    if (!isVisible(a)) continue;
                    var aTxt = normText(a.innerText || a.textContent);
                    if (!aTxt || aTxt.length > 90 || isDangerous(aTxt)) continue;
                    var href = getStepHref(a);
                    var looksLikeTaskHref = href && /(\/(task|tasks|question|questions|problem|problems|exercise|exercises|step|steps|card|cards|slide|slides|unit|item|part|page|zadanie)\b|[?&](task|step|question|page|item|id)=)/i.test(href);
                    var looksLikeTaskText = /(задание|задача|вопрос|упражнение|карточка|часть|шаг|этап|тур|task|problem|question|step|part)\s*\d*/i.test(aTxt);
                    if (looksLikeTaskHref || looksLikeTaskText) {
                        if (href && seenUrls[href]) continue;
                        if (href) seenUrls[href] = true;
                        validLinks.push({ el: a, label: aTxt, url: href, active: isStepActive(a) || (href && href === window.location.href) });
                    }
                }
                if (validLinks.length >= 2 && validLinks.length <= 30) {
                    if (!bestLinkList || validLinks.length > bestLinkList.length) {
                        bestLinkList = validLinks;
                    }
                }
            }
            if (bestLinkList) {
                var linkSteps = [];
                var linkActive = 0;
                var urlReadyCount = 0;
                for (var li = 0; li < bestLinkList.length; li++) {
                    var item = bestLinkList[li];
                    if (item.active) linkActive = li;
                    if (item.url) urlReadyCount++;
                    try { item.el.setAttribute('data-mesh-step-idx', String(li)); } catch (e) {}
                    linkSteps.push({
                        index: li,
                        label: item.label,
                        url: item.url || '',
                        isActive: item.active
                    });
                }
                return JSON.stringify({
                    mode: (urlReadyCount >= bestLinkList.length) ? 'link_urls' : 'stepper_click',
                    provider: '',
                    steps: linkSteps,
                    activeIndex: linkActive,
                    apiTaskCount: apiTaskCount,
                    hasCrossOriginIframe: crossOriginIframes > 0,
                    currentUrl: window.location.href || '',
                    pageTitle: document.title || ''
                });
            }

            // 4. Поиск безопасной кнопки «Далее / Следующее задание / →»
            var nextFound = false;
            var btnEls = document.querySelectorAll('button, a, [role="button"], [class*="next"], [class*="Next"]');
            for (var bi = 0; bi < btnEls.length; bi++) {
                var b = btnEls[bi];
                if (!isVisible(b) || b.disabled || b.getAttribute('aria-disabled') === 'true') continue;
                var bTxt = normText(b.innerText || b.textContent);
                var bAria = normText(b.getAttribute('aria-label') || b.getAttribute('title') || '');
                if (isDangerous(bTxt) || isDangerous(bAria)) continue;
                if (NEXT_EXACT_RE.test(bTxt) || NEXT_EXACT_RE.test(bAria)) {
                    nextFound = true;
                    break;
                }
            }

            return JSON.stringify({
                mode: nextFound ? 'next_button' : 'single_page',
                provider: '',
                steps: [],
                activeIndex: 0,
                apiTaskCount: apiTaskCount,
                hasCrossOriginIframe: crossOriginIframes > 0,
                currentUrl: window.location.href || '',
                pageTitle: document.title || ''
            });
        })();
    """.trimIndent()
}

internal fun buildCdzClickStepJs(targetIndex: Int, targetLabel: String): String {
    val safeLabel = JSONObject.quote(targetLabel.trim())
    return """
        (function() {
            var DANGEROUS = [
                'завершить','сдать','отправить','проверить','ответить','готово',
                'подтвердить','выйти','выход','finish','submit','complete','check','confirm','logout'
            ];
            function norm(s) { return String(s || '').replace(/\s+/g, ' ').trim(); }
            function isBad(s) {
                var low = norm(s).toLowerCase();
                for (var i = 0; i < DANGEROUS.length; i++) {
                    if (low.indexOf(DANGEROUS[i]) !== -1) return true;
                }
                return false;
            }
            function triggerClick(el) {
                if (!el) return false;
                var txt = norm(el.innerText || el.textContent || el.getAttribute('aria-label') || '');
                if (isBad(txt)) return false;
                try { el.scrollIntoView({ block: 'nearest', inline: 'nearest' }); } catch (e) {}
                try {
                    el.dispatchEvent(new MouseEvent('mousedown', { bubbles: true, cancelable: true, view: window }));
                    el.dispatchEvent(new MouseEvent('mouseup', { bubbles: true, cancelable: true, view: window }));
                    el.click();
                    return true;
                } catch (e) {
                    try { el.click(); return true; } catch (e2) { return false; }
                }
            }

            var el = document.querySelector('[data-mesh-step-idx="$targetIndex"]');
            if (el && triggerClick(el)) return 'clicked_marked';

            // Если React/Vue перерисовал панель шагов — находим элемент повторно по тексту метки
            var wanted = norm($safeLabel);
            if (!wanted) return 'not_found';
            var all = document.querySelectorAll('a, button, [role="tab"], [role="button"], li, div, span');
            var candidates = [];
            for (var i = 0; i < all.length; i++) {
                var n = all[i];
                var r = n.getBoundingClientRect ? n.getBoundingClientRect() : null;
                if (!r || r.width < 12 || r.height < 12 || r.width > 240 || r.height > 110) continue;
                if (norm(n.innerText || n.textContent) !== wanted) continue;
                var tag = (n.tagName || '').toLowerCase();
                var st = null;
                try { st = window.getComputedStyle(n); } catch (e) {}
                var clickable = (tag === 'a' || tag === 'button' || n.getAttribute('role') === 'tab' || n.getAttribute('role') === 'button' || (st && st.cursor === 'pointer'));
                if (!clickable) continue;
                if (n.closest && n.closest('table, tbody, td, label')) continue;
                candidates.push({ el: n, top: r.top });
            }
            if (candidates.length > 0) {
                candidates.sort(function(a, b) { return a.top - b.top; });
                if (triggerClick(candidates[0].el)) return 'clicked_fallback';
            }
            return 'not_found';
        })();
    """.trimIndent()
}

internal fun buildCdzClickNextJs(): String {
    return """
        (function() {
            var DANGEROUS = [
                'завершить','сдать','отправить','проверить','ответить','готово',
                'сохранить','подтвердить','выйти','выход','finish','submit','complete','check','confirm','logout'
            ];
            var NEXT_EXACT_RE = /^(?:далее|следующее|следующий|следующая|следующее\s+задание|следующий\s+вопрос|следующая\s+задача|следующий\s+шаг|след\.?|впер[её]д|к\s+следующему|next|next\s+task|next\s+question|next\s+step|→|›|»|>)$/i;
            function norm(s) { return String(s || '').replace(/\s+/g, ' ').trim(); }
            function isBad(s) {
                var low = norm(s).toLowerCase();
                for (var i = 0; i < DANGEROUS.length; i++) {
                    if (low.indexOf(DANGEROUS[i]) !== -1) return true;
                }
                return false;
            }
            var btns = document.querySelectorAll('button, a, [role="button"], [class*="next"], [class*="Next"]');
            for (var i = 0; i < btns.length; i++) {
                var b = btns[i];
                if (!b || b.disabled || b.getAttribute('aria-disabled') === 'true') continue;
                var st = null;
                try { st = window.getComputedStyle(b); } catch (e) {}
                if (!st || st.display === 'none' || st.visibility === 'hidden' || parseFloat(st.opacity) < 0.05) continue;
                var r = b.getBoundingClientRect();
                if (r.width < 12 || r.height < 12) continue;
                var txt = norm(b.innerText || b.textContent);
                var aria = norm(b.getAttribute('aria-label') || b.getAttribute('title') || '');
                if (isBad(txt) || isBad(aria)) continue;
                if (NEXT_EXACT_RE.test(txt) || NEXT_EXACT_RE.test(aria)) {
                    try { b.scrollIntoView({ block: 'nearest' }); } catch (e) {}
                    try {
                        b.dispatchEvent(new MouseEvent('mousedown', { bubbles: true, cancelable: true, view: window }));
                        b.dispatchEvent(new MouseEvent('mouseup', { bubbles: true, cancelable: true, view: window }));
                        b.click();
                        return 'clicked';
                    } catch (e) {
                        try { b.click(); return 'clicked'; } catch (e2) {}
                    }
                }
            }
            return 'not_found';
        })();
    """.trimIndent()
}

private fun buildCdzScrollMetricsJs(): String = """
    (function() {
        var docEl = document.scrollingElement || document.documentElement || document.body;
        var best = docEl;
        var bestOverflow = Math.max(0, (docEl.scrollHeight || 0) - (docEl.clientHeight || window.innerHeight || 0));
        try {
            var all = document.querySelectorAll('main, section, article, div');
            for (var i = 0; i < all.length; i++) {
                var el = all[i];
                var ov = (el.scrollHeight || 0) - (el.clientHeight || 0);
                if (ov > bestOverflow + 120 && el.clientHeight > (window.innerHeight || 400) * 0.45) {
                    var st = window.getComputedStyle(el);
                    if (st && (st.overflowY === 'auto' || st.overflowY === 'scroll')) {
                        best = el;
                        bestOverflow = ov;
                    }
                }
            }
        } catch (e) {}
        window.__meshActiveScrollContainer = best;
        return JSON.stringify({
            scrollHeight: best.scrollHeight || 0,
            clientHeight: best.clientHeight || window.innerHeight || 0,
            scrollTop: best.scrollTop || window.scrollY || 0,
            isDoc: (best === docEl)
        });
    })();
""".trimIndent()

private fun buildCdzScrollToJs(targetY: Int): String = """
    (function() {
        var c = window.__meshActiveScrollContainer || document.scrollingElement || document.documentElement || document.body;
        try {
            if (c === document.scrollingElement || c === document.documentElement || c === document.body) {
                window.scrollTo(0, $targetY);
                c.scrollTop = $targetY;
            } else {
                c.scrollTop = $targetY;
            }
        } catch (e) {}
        return String(Math.round(c.scrollTop || window.scrollY || 0));
    })();
""".trimIndent()

private fun buildIframeSignatureJs(): String = """
    (function() {
        var parts = [window.location.href || ''];
        try {
            var curTaskInput = document.querySelector('input[name="current_task_id"]');
            if (curTaskInput && curTaskInput.value) parts.push('tid=' + curTaskInput.value);
            var activeStep = document.querySelector('[data-mesh-step-idx].active, [data-mesh-step-idx][aria-current="page"], [data-mesh-step-idx][aria-selected="true"]');
            if (activeStep) parts.push('act=' + (activeStep.getAttribute('data-mesh-step-idx') || ''));
            var ifs = document.querySelectorAll('iframe');
            for (var i = 0; i < ifs.length; i++) {
                parts.push(ifs[i].src || '');
            }
            var mainEl = document.querySelector('.task-text, main, [role="main"]') || document.body;
            if (mainEl) {
                var txt = (mainEl.innerText || mainEl.textContent || '').replace(/\s+/g, ' ').trim();
                parts.push('txt=' + txt.slice(0, 140));
            }
        } catch (e) {}
        return parts.join('|');
    })();
""".trimIndent()

private suspend fun snapshotWebViewBitmap(webView: WebView): Bitmap? = withContext(Dispatchers.Main) {
    val w = webView.width
    val h = webView.height
    if (w <= 0 || h <= 0) return@withContext null
    runCatching {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        webView.draw(canvas)
        bmp
    }.getOrNull()
}

/**
 * Сверхбыстрая миниатюра (~180x360) для перцептивного отслеживания смены шага и анти-дубликации:
 * работает ~в 30 раз быстрее и тратит ~в 30 раз меньше памяти, чем полноразмерный ARGB_8888 снимок.
 */
private suspend fun snapshotWebViewThumbnailFp(webView: WebView): Pair<LongArray?, Boolean> = withContext(Dispatchers.Main) {
    val w = webView.width
    val h = webView.height
    if (w <= 0 || h <= 0) return@withContext (null to false)
    val scale = (180f / w.toFloat()).coerceIn(0.10f, 0.28f)
    val tw = (w * scale).toInt().coerceAtLeast(32)
    val th = (h * scale).toInt().coerceAtLeast(32)
    runCatching {
        val bmp = Bitmap.createBitmap(tw, th, Bitmap.Config.RGB_565)
        try {
            val canvas = Canvas(bmp)
            canvas.scale(scale, scale)
            webView.draw(canvas)
            computeFrameFingerprint(bmp) to isBlankOrLoadingFrame(bmp)
        } finally {
            bmp.recycle()
        }
    }.getOrDefault(null to false)
}

private suspend fun saveBitmapAsPreparedImage(
    context: Context,
    bitmap: Bitmap,
    prefix: String,
    stepNumber: Int,
    partNumber: Int,
): PreparedCdzImage? = withContext(Dispatchers.IO) {
    runCatching {
        val dir = File(context.cacheDir, "cdz_images").apply { mkdirs() }
        val fileName = "${prefix}_${stepNumber}_p${partNumber}_${System.currentTimeMillis()}.png"
        val file = File(dir, fileName)
        file.outputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 92, out)
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        PreparedCdzImage(uri = uri, fileName = fileName)
    }.getOrNull()
}

/**
 * Снимает текущее задание целиком: если страница длиннее одного экрана и прокручивается,
 * делает серию кадров сверху вниз (до [MAX_SCROLL_SHOTS_PER_STEP] экранов) и возвращает скролл в начало.
 */
internal suspend fun captureWebViewStepWithScroll(
    context: Context,
    webView: WebView,
    stepNumber: Int,
    maxScreens: Int = MAX_SCROLL_SHOTS_PER_STEP,
): List<PreparedCdzImage> {
    val results = mutableListOf<PreparedCdzImage>()
    val metricsRaw = if (maxScreens > 1) {
        evaluateJsString(webView, buildCdzScrollMetricsJs(), timeoutMs = 1500L)
    } else {
        null
    }
    val metrics = runCatching { JSONObject(metricsRaw.orEmpty()) }.getOrNull()
    val scrollHeight = metrics?.optInt("scrollHeight", 0) ?: 0
    val clientHeight = metrics?.optInt("clientHeight", 0) ?: 0
    val origScrollTop = metrics?.optInt("scrollTop", 0) ?: 0

    if (origScrollTop > 10) {
        evaluateJsString(webView, buildCdzScrollToJs(0), timeoutMs = 1000L)
        delay(140L)
    }

    var lastFp: LongArray? = null
    val firstBmp = snapshotWebViewBitmap(webView)
    if (firstBmp != null) {
        try {
            lastFp = computeFrameFingerprint(firstBmp)
            saveBitmapAsPreparedImage(context, firstBmp, "cdz_step", stepNumber, 1)?.let { results += it }
        } finally {
            firstBmp.recycle()
        }
    }

    if (maxScreens > 1 && clientHeight > 120 && scrollHeight > clientHeight + 130) {
        val stepPx = (clientHeight * 0.82f).toInt().coerceAtLeast(180)
        val maxY = (scrollHeight - clientHeight).coerceAtLeast(0)
        var currentY = 0
        var part = 1
        while (currentY < maxY - 40 && part < maxScreens) {
            val nextY = (currentY + stepPx).coerceAtMost(maxY)
            val actualRaw = evaluateJsString(webView, buildCdzScrollToJs(nextY), timeoutMs = 1000L)
            val actualY = actualRaw?.toIntOrNull() ?: nextY
            if (actualY <= currentY + 25) break
            currentY = actualY
            delay(180L)

            val bmp = snapshotWebViewBitmap(webView) ?: break
            try {
                val fp = computeFrameFingerprint(bmp)
                if (frameDifferenceRatio(lastFp, fp) < 0.025f) {
                    break
                }
                lastFp = fp
                part++
                saveBitmapAsPreparedImage(context, bmp, "cdz_scroll", stepNumber, part)?.let { results += it }
            } finally {
                bmp.recycle()
            }
        }
        evaluateJsString(webView, buildCdzScrollToJs(0), timeoutMs = 1000L)
    }

    return results
}

/**
 * Быстрое ожидание перехода на следующий шаг с миниатюрным fingerprint и ранним выходом:
 * - если за [noChangeAbortMs] (~1.4 с) не изменился ни DOM/URL/iframe, ни экран — сразу возвращает `false` (не тратим время и не снимаем дубль);
 * - как только контент изменился и стабилизировался — сразу возвращает `true`.
 */
private suspend fun waitForStepTransition(
    webView: WebView,
    prevFingerprint: LongArray?,
    prevSignature: String,
    isPageLoadingProvider: () -> Boolean,
    isCancelled: () -> Boolean,
    noChangeAbortMs: Long = 1450L,
    maxWaitMs: Long = 3800L,
): Boolean {
    delay(220L)
    val startedAt = System.currentTimeMillis()
    var changedAt = -1L
    var prevSampleFp: LongArray? = prevFingerprint
    var stableCount = 0

    while (System.currentTimeMillis() - startedAt < maxWaitMs) {
        if (isCancelled()) return changedAt > 0L
        if (isPageLoadingProvider()) {
            changedAt = maxOf(changedAt, System.currentTimeMillis())
            delay(180L)
            continue
        }
        val curSig = evaluateJsString(webView, buildIframeSignatureJs(), timeoutMs = 900L).orEmpty()
        val (curFp, blank) = snapshotWebViewThumbnailFp(webView)

        val visualChanged = frameDifferenceRatio(prevFingerprint, curFp) >= 0.022f
        val sigChanged = curSig.isNotBlank() && prevSignature.isNotBlank() && curSig != prevSignature
        if (changedAt < 0L && (visualChanged || sigChanged)) {
            changedAt = System.currentTimeMillis()
        }

        // Если за noChangeAbortMs ни подпись DOM/URL/iframe, ни экран не изменились — клик не сработал
        if (changedAt < 0L && (System.currentTimeMillis() - startedAt >= noChangeAbortMs)) {
            return false
        }

        if (changedAt > 0L && !blank) {
            val deltaFromPrevSample = frameDifferenceRatio(prevSampleFp, curFp)
            if (deltaFromPrevSample < 0.012f) {
                stableCount++
            } else {
                stableCount = 0
            }
            if (stableCount >= 1 && (System.currentTimeMillis() - changedAt >= 260L)) {
                return true
            }
            if (System.currentTimeMillis() - changedAt >= 1400L) {
                return true
            }
        }

        prevSampleFp = curFp
        delay(180L)
    }
    return changedAt > 0L
}

/**
 * Главный оркестратор автоматического многостраничного сбора ЦДЗ в единый PDF.
 * Работает в Kotlin-корутине, поэтому переживает и SPA-переключения (Учи.ру, БЦОК, Skysmart, Фоксфорд),
 * и полные перезагрузки страниц (Взлёт, ЯКласс, РЭШ), и cross-origin iframe.
 */
internal suspend fun runAutoMultiPageCdzCollection(
    context: Context,
    webView: WebView,
    fallbackTitle: String,
    fallbackUrl: String,
    observedMediaProvider: () -> List<ObservedWebMedia>,
    isPageLoadingProvider: () -> Boolean,
    manualCaptures: List<PreparedCdzImage>,
    isCancelled: () -> Boolean,
    prefetchApkproTasks: suspend () -> Int,
    extractCurrentStepPayload: suspend () -> String?,
    onTemporarilySetLightForCapture: (Boolean) -> Unit,
    onProgress: (CdzAutoCollectProgress) -> Unit,
): CdzAutoCollectResult {
    val startUrl = withContext(Dispatchers.Main) { webView.url?.takeIf { it.startsWith("http") } } ?: fallbackUrl
    var stoppedEarly = false

    // Временно отключаем CSS-инверсию тёмной темы, чтобы скриншоты в PDF были на чистом белом фоне
    onTemporarilySetLightForCapture(true)
    delay(120L)

    return try {
        onProgress(CdzAutoCollectProgress(0, null, "Анализируем задания и навигацию...", 0))

        // 1. Если это БЦОК TestingPlayer — догружаем все задания через API без кликов
        runCatching { prefetchApkproTasks() }

        // 2. Обнаруживаем структуру многостраничности
        val navRaw = evaluateJsString(webView, buildCdzNavigationDiscoveryJs(), timeoutMs = 3500L)
        val plan = parseNavigationPlanJson(navRaw)
        val stepLabelSet = plan.steps.map { it.label }.toSet()
        val resolvedProvider = plan.provider.ifBlank { MoRegionFeatures.classifyMoCdzProvider(startUrl) }
        val collectedSteps = mutableListOf<CdzCollectedStep>()
        val seenSignatures = LinkedHashSet<String>()
        var sequentialLockedReason: String? = if (plan.sequentialLocked) {
            "Эта платформа открывает следующее задание только после ответа на текущее"
        } else {
            null
        }
        var sequentialTotalHint = plan.sequentialTotalHint

        suspend fun collectSingleStep(
            stepNumber: Int,
            stepLabel: String,
            stepStartTs: Long,
            includePriorMedia: Boolean,
            singleScreenOnly: Boolean = false,
            forceVisualSnapshot: Boolean = false,
        ): CdzCollectedStep? {
            val rawJson = extractCurrentStepPayload()
            val root = runCatching { JSONObject(rawJson.orEmpty()) }.getOrNull() ?: JSONObject()
            val tasksArr = root.optJSONArray("tasks") ?: JSONArray()
            val rawText = root.optString("rawText", "")
                .replace(Regex("""</?(?:body|html)[^>]*>""", RegexOption.IGNORE_CASE), "")
                .trim()
            val pageUrl = root.optString("url").ifBlank {
                withContext(Dispatchers.Main) { webView.url.orEmpty() }.ifBlank { startUrl }
            }
            val hasCrossOriginIframe = root.optBoolean("hasCrossOriginIframe", plan.hasCrossOriginIframe)

            val imageDescriptors = root.optJSONArray("images") ?: JSONArray()
            val imgPrep = withContext(Dispatchers.IO) {
                prepareCdzImagesForClipboard(
                    context = context,
                    imagesArray = imageDescriptors,
                    refererUrl = pageUrl,
                    maxImages = MAX_PDF_IMAGES_PER_EXPORT,
                )
            }

            // Собираем DOM-медиа + перехваченные через shouldInterceptRequest (включая cross-origin iframe!)
            val mediaMap = LinkedHashMap<String, CdzMediaAttachment>()
            val mediaArr = root.optJSONArray("media")
            if (mediaArr != null) {
                for (i in 0 until mediaArr.length()) {
                    val m = mediaArr.optJSONObject(i) ?: continue
                    val u = m.optString("url").trim()
                    if (u.startsWith("http://") || u.startsWith("https://")) {
                        mediaMap.putIfAbsent(
                            u,
                            CdzMediaAttachment(
                                url = u,
                                type = m.optString("type", "audio").ifBlank { "audio" },
                                label = m.optString("label", "Медиа ${i + 1}").ifBlank { "Медиа ${i + 1}" },
                            ),
                        )
                    }
                }
            }
            val observedCutoff = if (includePriorMedia) 0L else (stepStartTs - 1500L)
            observedMediaProvider()
                .filter { it.timestampMs >= observedCutoff }
                .forEach { obs ->
                    mediaMap.putIfAbsent(
                        obs.url,
                        CdzMediaAttachment(
                            url = obs.url,
                            type = obs.type,
                            label = "Задание $stepNumber: ${obs.label}",
                        ),
                    )
                }

            val noiseOnly = isChromeNoiseOnlyText(rawText, stepLabelSet)
            val needsVisualCapture = forceVisualSnapshot ||
                hasCrossOriginIframe ||
                (tasksArr.length() == 0 && (noiseOnly || rawText.length < 420 || imgPrep.prepared.isEmpty()))

            val visualShots = if (needsVisualCapture) {
                captureWebViewStepWithScroll(
                    context = context,
                    webView = webView,
                    stepNumber = stepNumber,
                    maxScreens = if (singleScreenOnly) 1 else MAX_SCROLL_SHOTS_PER_STEP,
                )
            } else {
                emptyList()
            }

            val stepImages = buildList {
                addAll(visualShots)
                addAll(imgPrep.prepared)
            }

            val cleanTextForStep = if (tasksArr.length() > 0) {
                ""
            } else if (hasCrossOriginIframe && noiseOnly) {
                ""
            } else {
                rawText
            }

            val firstTaskSnippet = tasksArr.optJSONObject(0)?.optString("text").orEmpty().take(160)
            val sig = buildString {
                append(pageUrl.substringBefore('#'))
                append('|')
                append(tasksArr.length())
                append('|')
                append(firstTaskSnippet)
                append('|')
                append(cleanTextForStep.take(180))
            }

            return CdzCollectedStep(
                stepNumber = stepNumber,
                label = stepLabel,
                pageUrl = pageUrl,
                tasksJson = tasksArr,
                rawText = cleanTextForStep,
                images = stepImages,
                media = mediaMap.values.toList(),
                hasCrossOriginIframe = hasCrossOriginIframe,
                visualCaptureUsed = visualShots.isNotEmpty(),
                contentSignature = sig,
            )
        }

        when (plan.mode) {
            CdzNavMode.API_COMPLETE -> {
                onProgress(CdzAutoCollectProgress(1, 1, "Выгружаем все ${plan.apiTaskCount} заданий из API...", 0))
                collectSingleStep(1, "Все задания", System.currentTimeMillis(), includePriorMedia = true)?.let {
                    collectedSteps += it
                }
            }

            CdzNavMode.STEPPER_CLICK -> {
                val steps = plan.steps.take(MAX_AUTO_STEPS)
                val originalIndex = plan.activeIndex.coerceIn(0, (steps.size - 1).coerceAtLeast(0))
                var lastCollectedFp: LongArray? = null
                var consecutiveNoChange = 0

                for (i in steps.indices) {
                    if (isCancelled()) {
                        stoppedEarly = true
                        break
                    }
                    val step = steps[i]
                    onProgress(
                        CdzAutoCollectProgress(
                            currentStep = i + 1,
                            totalSteps = steps.size,
                            statusText = "Собираем задание ${i + 1} из ${steps.size} ($resolvedProvider)...",
                            capturedCount = collectedSteps.size,
                        ),
                    )
                    val stepStartTs = System.currentTimeMillis()
                    val shouldClick = !(i == 0 && step.isActive)
                    if (shouldClick) {
                        val (prevFp, _) = snapshotWebViewThumbnailFp(webView)
                        val prevSig = evaluateJsString(webView, buildIframeSignatureJs(), timeoutMs = 1000L).orEmpty()
                        evaluateJsString(webView, buildCdzClickStepJs(step.index, step.label), timeoutMs = 2000L)
                        val transitioned = waitForStepTransition(
                            webView = webView,
                            prevFingerprint = prevFp,
                            prevSignature = prevSig,
                            isPageLoadingProvider = isPageLoadingProvider,
                            isCancelled = isCancelled,
                        )
                        if (!transitioned) {
                            consecutiveNoChange++
                            // Если первый же переход с задания 1 на 2 не сработал — платформа не даёт листать без ответа
                            if (collectedSteps.isNotEmpty() && (i <= 1 || consecutiveNoChange >= 2)) {
                                sequentialLockedReason = "Эта платформа открывает следующее задание только после ответа на текущее"
                                sequentialTotalHint = maxOf(sequentialTotalHint, steps.size)
                                break
                            }
                            continue
                        }
                        consecutiveNoChange = 0
                    }
                    if (isCancelled()) {
                        stoppedEarly = true
                        break
                    }
                    val (curStepFp, _) = snapshotWebViewThumbnailFp(webView)
                    val collected = collectSingleStep(
                        stepNumber = i + 1,
                        stepLabel = step.label,
                        stepStartTs = stepStartTs,
                        includePriorMedia = (i == 0),
                    )
                    if (collected != null) {
                        val isDuplicateFrame = lastCollectedFp != null &&
                            frameDifferenceRatio(lastCollectedFp, curStepFp) < 0.015f &&
                            collected.contentSignature in seenSignatures
                        if (isDuplicateFrame) {
                            sequentialLockedReason = "Следующее задание закрыто до ответа на текущее"
                            sequentialTotalHint = maxOf(sequentialTotalHint, steps.size)
                            break
                        }
                        seenSignatures += collected.contentSignature
                        lastCollectedFp = curStepFp
                        collectedSteps += collected
                    }
                }

                // Возвращаем пользователя на исходный шаг, если переключились на другие шаги
                if (!stoppedEarly && collectedSteps.size > 1 && originalIndex in steps.indices) {
                    val orig = steps[originalIndex]
                    runCatching {
                        evaluateJsString(webView, buildCdzClickStepJs(orig.index, orig.label), timeoutMs = 1500L)
                    }
                }
            }

            CdzNavMode.LINK_URLS -> {
                val steps = plan.steps.filter { it.url.startsWith("http") }.take(MAX_AUTO_STEPS)
                for (i in steps.indices) {
                    if (isCancelled()) {
                        stoppedEarly = true
                        break
                    }
                    val step = steps[i]
                    onProgress(
                        CdzAutoCollectProgress(
                            currentStep = i + 1,
                            totalSteps = steps.size,
                            statusText = "Открываем страницу ${i + 1} из ${steps.size} ($resolvedProvider)...",
                            capturedCount = collectedSteps.size,
                        ),
                    )
                    val stepStartTs = System.currentTimeMillis()
                    val curUrlNow = withContext(Dispatchers.Main) { webView.url.orEmpty() }
                    if (curUrlNow != step.url) {
                        val (prevFp, _) = snapshotWebViewThumbnailFp(webView)
                        val prevSig = evaluateJsString(webView, buildIframeSignatureJs(), timeoutMs = 1000L).orEmpty()
                        withContext(Dispatchers.Main) { webView.loadUrl(step.url) }
                        waitForStepTransition(
                            webView = webView,
                            prevFingerprint = prevFp,
                            prevSignature = prevSig,
                            isPageLoadingProvider = isPageLoadingProvider,
                            isCancelled = isCancelled,
                            noChangeAbortMs = 2400L,
                        )
                    }
                    if (isCancelled()) {
                        stoppedEarly = true
                        break
                    }
                    collectSingleStep(
                        stepNumber = i + 1,
                        stepLabel = step.label,
                        stepStartTs = stepStartTs,
                        includePriorMedia = (i == 0),
                    )?.let { collected ->
                        collectedSteps += collected
                    }
                }
                if (!stoppedEarly && startUrl.startsWith("http")) {
                    withContext(Dispatchers.Main) {
                        if (webView.url != startUrl) webView.loadUrl(startUrl)
                    }
                }
            }

            CdzNavMode.NEXT_BUTTON -> {
                for (stepNum in 1..25) {
                    if (isCancelled()) {
                        stoppedEarly = true
                        break
                    }
                    onProgress(
                        CdzAutoCollectProgress(
                            currentStep = stepNum,
                            totalSteps = null,
                            statusText = "Собираем страницу $stepNum ($resolvedProvider)...",
                            capturedCount = collectedSteps.size,
                        ),
                    )
                    val stepStartTs = System.currentTimeMillis()
                    val collected = collectSingleStep(
                        stepNumber = stepNum,
                        stepLabel = "$stepNum",
                        stepStartTs = stepStartTs,
                        includePriorMedia = (stepNum == 1),
                    )
                    if (collected != null) {
                        if (stepNum > 1 && collected.contentSignature in seenSignatures) {
                            break
                        }
                        seenSignatures += collected.contentSignature
                        collectedSteps += collected
                    }

                    val (prevFp, _) = snapshotWebViewThumbnailFp(webView)
                    val prevSig = evaluateJsString(webView, buildIframeSignatureJs(), timeoutMs = 1000L).orEmpty()
                    val clickRes = evaluateJsString(webView, buildCdzClickNextJs(), timeoutMs = 1800L)
                    if (clickRes != "clicked") break

                    val changed = waitForStepTransition(
                        webView = webView,
                        prevFingerprint = prevFp,
                        prevSignature = prevSig,
                        isPageLoadingProvider = isPageLoadingProvider,
                        isCancelled = isCancelled,
                    )
                    if (!changed) break
                }
            }

            CdzNavMode.SINGLE_PAGE -> {
                onProgress(CdzAutoCollectProgress(1, 1, "Мгновенно собираем задание ($resolvedProvider)...", 0))
                collectSingleStep(
                    stepNumber = 1,
                    stepLabel = "1",
                    stepStartTs = System.currentTimeMillis(),
                    includePriorMedia = true,
                    singleScreenOnly = plan.sequentialLocked,
                    forceVisualSnapshot = plan.sequentialLocked,
                )?.let {
                    collectedSteps += it
                }
            }
        }

        val resolvedTitle = plan.pageTitle.ifBlank { fallbackTitle }.ifBlank { "ЦДЗ ($resolvedProvider)" }
        buildCombinedCdzResult(
            title = resolvedTitle,
            provider = resolvedProvider,
            pageUrl = startUrl,
            steps = collectedSteps,
            manualCaptures = manualCaptures,
            stoppedEarly = stoppedEarly,
            sequentialLockedReason = sequentialLockedReason,
            sequentialTotalHint = sequentialTotalHint,
        )
    } finally {
        onTemporarilySetLightForCapture(false)
    }
}

internal fun buildCombinedCdzResult(
    title: String,
    provider: String,
    pageUrl: String,
    steps: List<CdzCollectedStep>,
    manualCaptures: List<PreparedCdzImage> = emptyList(),
    stoppedEarly: Boolean = false,
    sequentialLockedReason: String? = null,
    sequentialTotalHint: Int = 0,
): CdzAutoCollectResult {
    val rawTextsCleaned = deduplicateCommonLines(steps.map { it.rawText })
    val sections = mutableListOf<CdzPdfSection>()
    val allImages = mutableListOf<PreparedCdzImage>()
    val allMediaMap = LinkedHashMap<String, CdzMediaAttachment>()
    val textBuilder = StringBuilder()
    var totalTasksCount = 0

    textBuilder.appendLine("Задания ЦДЗ: $title ($provider)")
    if (steps.size > 1) {
        textBuilder.appendLine("Собрано страниц/заданий: ${steps.size}")
    }

    // Если пользователь заранее снял ручные кадры — добавим их отдельной секцией
    if (manualCaptures.isNotEmpty()) {
        allImages += manualCaptures
        sections += CdzPdfSection(
            title = "Сохранённые вручную кадры (${manualCaptures.size})",
            bodyText = "",
            images = manualCaptures,
            preferNewPage = false,
        )
    }

    steps.forEachIndexed { idx, step ->
        val cleanedRaw = rawTextsCleaned.getOrElse(idx) { step.rawText }
        step.media.forEach { m -> allMediaMap.putIfAbsent(m.url, m) }

        val hasStructuredTasks = step.tasksJson.length() > 0

        // Если на одном шаге пришло сразу много структурированных заданий (API МЭШ / БЦОК TestingPlayer / Взлёт),
        // раскладываем каждое задание в собственную секцию PDF со своими картинками рядом.
        if (steps.size == 1 && step.tasksJson.length() > 1) {
            val imagesByTag = step.images
                .filter { it.tag.isNotBlank() }
                .associateBy { it.tag }
            val assignedImageUris = LinkedHashSet<String>()

            for (tIdx in 0 until step.tasksJson.length()) {
                val tObj = step.tasksJson.optJSONObject(tIdx) ?: continue
                val singleArr = JSONArray().put(tObj)
                val gsonArr = runCatching {
                    com.google.gson.JsonParser.parseString(singleArr.toString()).asJsonArray
                }.getOrNull()
                val taskNum = tObj.optString("number").ifBlank { "${tIdx + 1}" }
                val taskImages = mutableListOf<PreparedCdzImage>()
                val tagsArr = tObj.optJSONArray("imageTags")
                if (tagsArr != null) {
                    for (ti in 0 until tagsArr.length()) {
                        val tagName = tagsArr.optString(ti).trim()
                        val matched = imagesByTag[tagName]
                        if (matched != null && assignedImageUris.add(matched.uri.toString())) {
                            taskImages += matched
                        }
                    }
                }
                val taskBody = formatStructuredCdzText(
                    title = "",
                    tasks = gsonArr,
                    rawText = "",
                    copiedImagesCount = taskImages.size,
                    failedImageLinks = emptyList(),
                    includeAiPromptFooter = false,
                )
                val header = "Задание $taskNum из ${step.tasksJson.length()}"
                sections += CdzPdfSection(
                    title = header,
                    bodyText = taskBody,
                    images = taskImages,
                    media = if (tIdx == 0) step.media else emptyList(),
                    preferNewPage = false,
                )
                totalTasksCount++
                textBuilder.appendLine()
                textBuilder.appendLine(taskBody)
            }

            // Оставшиеся непривязанные изображения (например, скриншот экрана или общие схемы)
            val leftoverImages = step.images.filter { it.uri.toString() !in assignedImageUris }
            if (leftoverImages.isNotEmpty()) {
                sections += CdzPdfSection(
                    title = "Дополнительные изображения и схемы (${leftoverImages.size})",
                    bodyText = "",
                    images = leftoverImages,
                    preferNewPage = false,
                )
            }
            allImages += step.images
            return@forEachIndexed
        }

        val stepBodyText = if (hasStructuredTasks) {
            totalTasksCount += step.tasksJson.length()
            val gsonArr = runCatching {
                com.google.gson.JsonParser.parseString(step.tasksJson.toString()).asJsonArray
            }.getOrNull()
            formatStructuredCdzText(
                title = "",
                tasks = gsonArr,
                rawText = "",
                copiedImagesCount = step.images.size,
                failedImageLinks = emptyList(),
                includeAiPromptFooter = false,
            )
        } else {
            if (cleanedRaw.isNotBlank()) totalTasksCount++
            cleanedRaw
        }

        val sectionHeader = when {
            steps.size == 1 && sequentialTotalHint > 1 -> "Текущее задание (всего на платформе: $sequentialTotalHint • $provider)"
            steps.size == 1 -> "Задание 1 ($provider)"
            else -> {
                if (Regex("""^\d+$""").matches(step.label)) {
                    "Задание ${step.label} из ${steps.size}"
                } else {
                    "Задание ${idx + 1} из ${steps.size} • ${step.label}"
                }
            }
        }

        val finalBody = if (stepBodyText.isBlank() && step.visualCaptureUsed) {
            "Интерактивное задание ($provider) — приложено в виде полного снимка экрана ниже."
        } else {
            stepBodyText
        }

        allImages += step.images
        sections += CdzPdfSection(
            title = sectionHeader,
            bodyText = finalBody,
            images = step.images,
            media = step.media,
            preferNewPage = (idx > 0 && step.visualCaptureUsed),
        )

        if (sectionHeader.isNotBlank()) {
            textBuilder.appendLine()
            textBuilder.appendLine("=== $sectionHeader ===")
        }
        if (finalBody.isNotBlank()) {
            textBuilder.appendLine(finalBody)
        }
    }

    if (sections.isEmpty()) {
        sections += CdzPdfSection(
            title = title,
            bodyText = "Не удалось извлечь содержимое страницы.",
        )
    }

    val allMedia = allMediaMap.values.toList()
    return CdzAutoCollectResult(
        title = title,
        provider = provider,
        pageUrl = pageUrl,
        sections = sections,
        combinedText = textBuilder.toString().trim(),
        totalTasksCount = maxOf(totalTasksCount, steps.size),
        totalImagesCount = allImages.size,
        totalMediaCount = allMedia.size,
        allImages = allImages,
        allMedia = allMedia,
        stepsCollected = steps.size,
        stoppedEarly = stoppedEarly,
        sequentialLockedReason = sequentialLockedReason,
        sequentialTotalHint = sequentialTotalHint,
    )
}
