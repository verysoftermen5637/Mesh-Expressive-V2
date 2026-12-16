package ru.mesh.expressive.data.repository

import android.content.Context
import android.webkit.CookieManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import ru.mesh.expressive.data.local.CdzCookieJar
import ru.mesh.expressive.data.local.CookieJarStore
import ru.mesh.expressive.data.local.SessionManager
import ru.mesh.expressive.feature.cdz.CdzTask
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Десктопный Chrome User-Agent для обхода мобильного ограничения портала
 * `gosuslugi.ru/edu-content/get-access`, где `ismobilejs` на телефонных
 * WebView-UA скрывает кнопку перехода в БЦОК и просит приложение «Госуслуги Моя школа».
 */
const val DESKTOP_WEBVIEW_UA: String =
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

internal fun isGosuslugiOrApkproUrl(url: String): Boolean {
    val low = url.lowercase(Locale.ROOT)
    return low.contains("gosuslugi.ru/edu-content") ||
        low.contains("gosuslugi.ru/myschool/content") ||
        low.contains("gosuslugi.ru/auth-provider") ||
        low.contains("esia.gosuslugi.ru") ||
        low.contains("academy-content.apkpro.ru") ||
        low.contains("authedu.mosreg.ru") ||
        low.contains("uchi.ru/tsok")
}

internal fun effectiveWebViewUserAgent(
    defaultUa: String,
    url: String,
    isMoRegion: Boolean = false,
): String {
    if (isMoRegion || isGosuslugiOrApkproUrl(url)) {
        return DESKTOP_WEBVIEW_UA
    }
    return defaultUa
        .replace("; wv", "")
        .replace("wv)", ")")
}

internal fun buildGosuslugiOAuthLoginUrl(returnUrl: String): String {
    val encoded = Base64.getEncoder()
        .encodeToString(returnUrl.toByteArray(StandardCharsets.UTF_8))
    return "https://www.gosuslugi.ru/auth-provider/oauth/v1/login?rUrl=$encoded"
}

internal fun buildGosuslugiQrLoginHelperJs(): String = """
    (function() {
      try {
        if (window.__meshGosuslugiLoginHelperInstalled) return;
        window.__meshGosuslugiLoginHelperInstalled = true;
        function ensureButton() {
          if (document.getElementById('mesh-gosuslugi-login-btn')) return;
          var txt = (document.body && document.body.innerText) || '';
          if (!txt || (txt.indexOf('QR') === -1 && txt.indexOf('Войдите') === -1 && txt.indexOf('Моя школа') === -1)) return;
          var btn = document.createElement('button');
          btn.id = 'mesh-gosuslugi-login-btn';
          btn.type = 'button';
          btn.textContent = 'Войти через Госуслуги';
          btn.style.cssText = 'position:fixed;bottom:16px;left:16px;right:16px;z-index:999999;padding:14px 18px;border:none;border-radius:14px;background:#0D4CD3;color:#fff;font-size:15px;font-weight:600;box-shadow:0 6px 20px rgba(0,0,0,0.3);cursor:pointer;';
          btn.onclick = function() {
            var encoded = btoa(unescape(encodeURIComponent(window.location.href)));
            window.location.href = 'https://www.gosuslugi.ru/auth-provider/oauth/v1/login?rUrl=' + encoded;
          };
          document.body.appendChild(btn);
        }
        ensureButton();
        setTimeout(ensureButton, 1200);
        setTimeout(ensureButton, 2800);
      } catch (_) {}
    })();
""".trimIndent()

class CdzGosuslugiAuthRequiredException(
    message: String,
    val loginUrl: String,
    val getAccessUrl: String,
) : Exception(message)

class CdzApkproWebOnlyException(
    message: String,
    val externalUrl: String? = null,
) : Exception(message)

/**
 * Нативный клиент ЦДЗ Московской области и ФГИС «Моя школа»:
 * `authedu.mosreg.ru/api/ej/partners/v1/homeworks/launch` ->
 * `gosuslugi.ru/edu-content/get-access` ->
 * `academy-content.apkpro.ru` (`token-auth`, `oauth2`, `my-lessons`, `testing-system/token`) ->
 * `api-testing.academy-content.apkpro.ru` (`TestingPlayer`).
 */
class CdzApkproClient private constructor(
    private val httpClient: OkHttpClient,
    val pageUrl: String,
    val title: String,
    val workId: Long,
    val tasks: List<CdzTask>,
    private val tpAccessToken: String,
    private val elementPlansByTaskId: Map<Long, List<ElementPlan>>,
) {

    internal sealed class ElementPlan(val elementId: String, val tpType: String) {
        class SingleSelect(elementId: String, tpType: String, val validIds: Set<String>) : ElementPlan(elementId, tpType)
        class MultiSelect(elementId: String, tpType: String, val validIds: Set<String>) : ElementPlan(elementId, tpType)
        class TextInput(elementId: String, tpType: String) : ElementPlan(elementId, tpType)
        class GapGroup(
            val gapSlots: List<GapSlot>,
        ) : ElementPlan(gapSlots.firstOrNull()?.elementId.orEmpty(), "MultiInput")
        class InlineChoiceGroup(
            val dropdownSlots: List<DropdownSlot>,
        ) : ElementPlan(dropdownSlots.firstOrNull()?.elementId.orEmpty(), "DropdownGroup")
        class Match(
            elementId: String,
            tpType: String,
            val sourceIds: Set<String>,
            val targetIds: Set<String>,
        ) : ElementPlan(elementId, tpType)
    }

    internal data class GapSlot(val slotId: String, val elementId: String, val textParameter: String)
    internal data class DropdownSlot(val slotId: String, val elementId: String, val optionIds: Set<String>)

    suspend fun sendAnswer(taskId: Long, answerJson: JSONObject) = withContext(Dispatchers.IO) {
        val plans = elementPlansByTaskId[taskId].orEmpty()
        if (plans.isEmpty()) {
            throw CdzSolveException("Не описаны элементы ответа для задания БЦОК #$taskId.")
        }

        val selectItems = mutableListOf<JSONObject>()
        val matchingItems = mutableListOf<JSONObject>()
        val answerItems = mutableListOf<JSONObject>()

        val answerType = answerJson.optString("@answer_type")
        when (val plan = plans.first()) {
            is ElementPlan.SingleSelect -> {
                val chosenId = when (answerType) {
                    "answer/single" -> answerJson.optString("id").trim()
                    "answer/inline/choice/single" -> {
                        val arr = answerJson.optJSONArray("text_position_answer")
                        arr?.optJSONObject(0)?.optString("id").orEmpty().trim()
                    }
                    else -> ""
                }
                if (chosenId.isBlank() || (plan.validIds.isNotEmpty() && chosenId !in plan.validIds)) {
                    throw CdzSolveException("Выберите вариант ответа перед сохранением.")
                }
                selectItems += JSONObject()
                    .put("elementId", plan.elementId)
                    .put("itemId", chosenId)
            }
            is ElementPlan.MultiSelect -> {
                val idsArr = answerJson.optJSONArray("ids") ?: JSONArray()
                val chosen = (0 until idsArr.length())
                    .map { idsArr.optString(it).trim() }
                    .filter { it.isNotBlank() && (plan.validIds.isEmpty() || it in plan.validIds) }
                    .distinct()
                if (chosen.isEmpty()) {
                    throw CdzSolveException("Выберите хотя бы один вариант ответа.")
                }
                chosen.forEach { itemId ->
                    selectItems += JSONObject()
                        .put("elementId", plan.elementId)
                        .put("itemId", itemId)
                }
            }
            is ElementPlan.TextInput -> {
                val rawValue = extractSingleInputText(answerJson)
                if (rawValue.isBlank()) {
                    throw CdzSolveException("Введите ответ перед сохранением.")
                }
                answerItems += JSONObject()
                    .put("elementId", plan.elementId)
                    .put("text", rawValue)
            }
            is ElementPlan.GapGroup -> {
                val posArr = answerJson.optJSONArray("text_input_answer") ?: JSONArray()
                val bySlot = LinkedHashMap<String, String>()
                for (i in 0 until posArr.length()) {
                    val obj = posArr.optJSONObject(i) ?: continue
                    val pid = obj.optString("position_id").trim()
                    val value = obj.optJSONArray("input_strings")?.optString(0).orEmpty()
                    if (pid.isNotBlank() && value.isNotBlank()) {
                        bySlot[pid] = value
                    }
                }
                if (bySlot.isEmpty()) {
                    throw CdzSolveException("Заполните поля ответа перед сохранением.")
                }
                val byElement = LinkedHashMap<String, MutableList<String>>()
                plan.gapSlots.forEach { slot ->
                    val text = bySlot[slot.slotId] ?: ""
                    byElement.getOrPut(slot.elementId) { mutableListOf() }.add(text)
                }
                byElement.forEach { (elemId, values) ->
                    values.filter { it.isNotBlank() }.forEach { v ->
                        answerItems += JSONObject()
                            .put("elementId", elemId)
                            .put("text", v)
                    }
                }
            }
            is ElementPlan.InlineChoiceGroup -> {
                val posArr = answerJson.optJSONArray("text_position_answer") ?: JSONArray()
                val bySlot = LinkedHashMap<String, String>()
                for (i in 0 until posArr.length()) {
                    val obj = posArr.optJSONObject(i) ?: continue
                    val pid = obj.optString("position_id").trim()
                    val optId = obj.optString("id").trim()
                    if (pid.isNotBlank() && optId.isNotBlank()) {
                        bySlot[pid] = optId
                    }
                }
                if (bySlot.isEmpty()) {
                    throw CdzSolveException("Выберите значения из списков перед сохранением.")
                }
                plan.dropdownSlots.forEach { slot ->
                    val chosen = bySlot[slot.slotId] ?: return@forEach
                    selectItems += JSONObject()
                        .put("elementId", slot.elementId)
                        .put("itemId", chosen)
                }
            }
            is ElementPlan.Match -> {
                val matchObj = answerJson.optJSONObject("match") ?: JSONObject()
                val keys = matchObj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val arr = matchObj.optJSONArray(key) ?: continue
                    for (i in 0 until arr.length()) {
                        val other = arr.optString(i).trim()
                        if (other.isBlank()) continue
                        val (srcId, dstId) = when {
                            key in plan.sourceIds && other in plan.targetIds -> key to other
                            key in plan.targetIds && other in plan.sourceIds -> other to key
                            else -> key to other
                        }
                        matchingItems += JSONObject()
                            .put("elementId", plan.elementId)
                            .put("sourceId", srcId)
                            .put("targetId", dstId)
                    }
                }
                if (matchingItems.isEmpty()) {
                    throw CdzSolveException("Установите хотя бы одно соответствие.")
                }
            }
        }

        val multipart = MultipartBody.Builder().setType(MultipartBody.FORM)
        selectItems.forEach { multipart.addFormDataPart("SelectItems", it.toString()) }
        matchingItems.forEach { multipart.addFormDataPart("MatchingItems", it.toString()) }
        answerItems.forEach { multipart.addFormDataPart("AnswerItems", it.toString()) }

        val req = Request.Builder()
            .url("$TESTING_API_BASE/Work/SaveAnswer?workId=$workId&taskId=$taskId")
            .post(multipart.build())
            .header("Authorization", "Bearer $tpAccessToken")
            .header("Origin", APKPRO_BASE)
            .header("Referer", "$APKPRO_BASE/")
            .header("User-Agent", DESKTOP_WEBVIEW_UA)
            .build()

        httpClient.newCall(req).execute().use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val errMsg = runCatching {
                    JSONObject(bodyStr).optJSONObject("error")?.optString("message").orEmpty()
                }.getOrDefault("")
                throw CdzSolveException(
                    errMsg.ifBlank { "Не удалось сохранить ответ БЦОК (HTTP ${resp.code})." },
                )
            }
        }
    }

    suspend fun completeAttempt(): JSONObject = withContext(Dispatchers.IO) {
        val finishReq = Request.Builder()
            .url("$TESTING_API_BASE/Work/Finish?workId=$workId")
            .post("".toRequestBody("application/json".toMediaType()))
            .header("Authorization", "Bearer $tpAccessToken")
            .header("Origin", APKPRO_BASE)
            .header("Referer", "$APKPRO_BASE/")
            .header("User-Agent", DESKTOP_WEBVIEW_UA)
            .build()
        httpClient.newCall(finishReq).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw CdzSolveException("Не удалось завершить тест БЦОК (HTTP ${resp.code}).")
            }
        }

        val resultReq = Request.Builder()
            .url("$TESTING_API_BASE/Work/GetResult?workId=$workId")
            .get()
            .header("Authorization", "Bearer $tpAccessToken")
            .header("Origin", APKPRO_BASE)
            .header("Referer", "$APKPRO_BASE/")
            .header("User-Agent", DESKTOP_WEBVIEW_UA)
            .build()
        httpClient.newCall(resultReq).execute().use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            val root = runCatching { JSONObject(bodyStr) }.getOrNull()
            val resultObj = root?.optJSONObject("result")
            if (resultObj != null) {
                return@withContext JSONObject().apply {
                    put("validAnswers", resultObj.optInt("validAnswers", 0))
                    put("inValidAnswers", resultObj.optInt("inValidAnswers", 0))
                    put("noAnswers", resultObj.optInt("noAnswers", 0))
                    put("percentMark", resultObj.optDouble("percentMark", 0.0))
                    if (!resultObj.isNull("mark")) put("mark", resultObj.opt("mark"))
                }
            }
            JSONObject()
        }
    }

    companion object {
        internal const val GOSUSLUGI_BASE = "https://www.gosuslugi.ru"
        internal const val APKPRO_BASE = "https://academy-content.apkpro.ru"
        internal const val TESTING_API_BASE = "https://api-testing.academy-content.apkpro.ru/api/services/app"

        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private val GUID_REGEX = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
        private val OBJECT_IMG_REGEX = Regex("<object-img\\b([^>]*)/?>", RegexOption.IGNORE_CASE)
        private val OBJECT_AUDIO_REGEX = Regex("<object-(?:audio|media|video)\\b([^>]*)/?>", RegexOption.IGNORE_CASE)
        private val ATTR_GUID_REGEX = Regex("""guid\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        private val IMG_SRC_REGEX = Regex("""<img\b[^>]*\bsrc\s*=\s*["']([^"']+)["'][^>]*>""", RegexOption.IGNORE_CASE)
        private val AUDIO_SRC_REGEX = Regex("""<(?:audio|source)\b[^>]*\bsrc\s*=\s*["']([^"']+)["'][^>]*>""", RegexOption.IGNORE_CASE)
        private val INPUT_TYPES = setOf("OneInput", "MultiInput", "RichText", "MultiRichText")
        private val SINGLE_SELECT_TYPES = setOf("Radio", "Dropdown", "SameDropDown")
        private val MULTI_SELECT_TYPES = setOf("Checkbox", "MultiSelect", "MultiSelectTable")
        private val MATCH_TYPES = setOf("Relation", "DragDrop", "TimeLine")

        fun isApkproOrEduContentUrl(url: String): Boolean {
            val candidates = listOfNotNull(url, CdzSolveClient.derivePageUrl(url))
            return candidates.any { cand ->
                val low = cand.lowercase(Locale.ROOT)
                low.contains("academy-content.apkpro.ru") ||
                    low.contains("gosuslugi.ru/edu-content") ||
                    low.contains("gosuslugi.ru/myschool/content") ||
                    (low.contains("mosreg.ru") && low.contains("homeworks/launch"))
            }
        }

        internal fun parseQueryParams(url: String): Map<String, String> {
            val query = runCatching { URI(url).rawQuery }.getOrNull()
                ?: url.substringAfter('?', "").substringBefore('#')
            if (query.isBlank()) return emptyMap()
            val out = LinkedHashMap<String, String>()
            query.split('&').forEach { pair ->
                if (pair.isBlank()) return@forEach
                val eq = pair.indexOf('=')
                val rawK = if (eq >= 0) pair.substring(0, eq) else pair
                val rawV = if (eq >= 0) pair.substring(eq + 1) else ""
                val k = runCatching { URLDecoder.decode(rawK, "UTF-8") }.getOrNull().orEmpty().trim()
                val v = runCatching { URLDecoder.decode(rawV, "UTF-8") }.getOrNull().orEmpty().trim()
                if (k.isNotBlank() && v.isNotBlank()) out[k] = v
            }
            return out
        }

        internal fun extractOrderExtId(url: String): String? =
            parseQueryParams(url)["orderExtId"]?.takeIf { it.isNotBlank() }

        internal fun parseGosuslugiInternalLink(responseJson: JSONObject): String? {
            if (!responseJson.optBoolean("success", true)) return null
            val direct = responseJson.optString("internalLink").trim()
            if (direct.isNotBlank()) return direct
            val arr = responseJson.optJSONArray("internalAccess") ?: return null
            for (i in 0 until arr.length()) {
                val link = arr.optJSONObject(i)?.optString("internalLink")?.trim().orEmpty()
                if (link.isNotBlank()) return link
            }
            return null
        }

        internal fun findLessonAndTaskIds(url: String): Pair<String?, String?> {
            val clean = url.substringBefore('#')
            val parsed = runCatching { URI(clean) }.getOrNull()
            val pathSegments = parsed?.path.orEmpty().split('/').filter { it.isNotBlank() }
            var lessonUid: String? = null
            var taskUid: String? = null
            for (i in pathSegments.indices) {
                val seg = pathSegments[i].lowercase(Locale.ROOT)
                val next = pathSegments.getOrNull(i + 1)
                if (next != null && GUID_REGEX.matches(next)) {
                    when (seg) {
                        "lesson", "lessons" -> if (lessonUid == null) lessonUid = next
                        "task", "tasks", "unit", "units", "material", "materials" -> if (taskUid == null) taskUid = next
                    }
                }
            }
            if (lessonUid == null) {
                val allGuids = GUID_REGEX.findAll(clean).map { it.value }.toList()
                lessonUid = allGuids.firstOrNull()
                if (taskUid == null && allGuids.size > 1) {
                    taskUid = allGuids[1]
                }
            }
            val query = parseQueryParams(clean)
            if (lessonUid == null) lessonUid = query["lessonUid"]
            if (taskUid == null) taskUid = query["taskUid"]
            return lessonUid to taskUid
        }

        internal fun selectTestTaskMeta(lessonResult: JSONObject, preferredTaskUid: String?): JSONObject? {
            val candidates = mutableListOf<JSONObject>()
            fun collectFromArray(arr: JSONArray?) {
                if (arr == null) return
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    if (item.has("tasks")) {
                        collectFromArray(item.optJSONArray("tasks"))
                    } else if (item.has("number") || item.has("eomType") || item.has("fileList")) {
                        candidates += item
                    }
                }
            }
            collectFromArray(lessonResult.optJSONArray("units"))
            collectFromArray(lessonResult.optJSONArray("tasks"))
            if (candidates.isEmpty() && (lessonResult.has("number") || lessonResult.has("eomType"))) {
                candidates += lessonResult
            }

            fun isTest(obj: JSONObject): Boolean {
                val code = obj.optJSONObject("eomType")
                    ?.optJSONObject("taskPlaybackMethod")
                    ?.optString("code")
                    .orEmpty()
                    .lowercase(Locale.ROOT)
                if (code == "test") return true
                val files = obj.optJSONArray("fileList") ?: return false
                for (i in 0 until files.length()) {
                    val f = files.optJSONObject(i) ?: continue
                    val name = (f.optString("name") + " " + f.optString("path")).lowercase(Locale.ROOT)
                    if (name.contains("specification.xml")) return true
                }
                return false
            }

            val tests = candidates.filter(::isTest)
            if (tests.isEmpty()) return null
            if (!preferredTaskUid.isNullOrBlank()) {
                tests.firstOrNull {
                    it.optString("uid").equals(preferredTaskUid, ignoreCase = true) ||
                        it.optString("id").equals(preferredTaskUid, ignoreCase = true)
                }?.let { return it }
            }
            return tests.firstOrNull()
        }

        suspend fun open(
            context: Context,
            sessionManager: SessionManager,
            startUrl: String,
        ): CdzApkproClient = withContext(Dispatchers.IO) {
            val httpClient = OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .build()

            val baseCookies = LinkedHashMap<String, String>()
            baseCookies.putAll(CookieJarStore.collect(context, sessionManager))
            val gosuslugiCookies = collectDomainCookies(
                urls = listOf(
                    "https://www.gosuslugi.ru",
                    "https://gosuslugi.ru",
                    "https://esia.gosuslugi.ru",
                ),
                fallback = baseCookies,
            )

            val launchUrl = CdzSolveClient.derivePageUrl(startUrl) ?: startUrl
            val resolvedUrl = resolveLaunchUrl(
                httpClient = httpClient,
                initialUrl = launchUrl,
                sessionManager = sessionManager,
                baseCookies = baseCookies,
                gosuslugiCookies = gosuslugiCookies,
            )

            val apkproUrl = if (isEduContentGetAccessUrl(resolvedUrl)) {
                exchangeGosuslugiOrderForApkproUrl(
                    httpClient = httpClient,
                    getAccessUrl = resolvedUrl,
                    gosuslugiCookies = gosuslugiCookies,
                )
            } else {
                resolvedUrl
            }

            if (!apkproUrl.contains("academy-content.apkpro.ru", ignoreCase = true)) {
                val host = runCatching { URI(apkproUrl).host }.getOrNull().orEmpty()
                val label = if (host.isNotBlank()) " ($host)" else ""
                throw CdzApkproWebOnlyException(
                    message = "Интерактивное задание внешнего поставщика ЦОК$label открывается во встроенном браузере.",
                    externalUrl = apkproUrl,
                )
            }

            val queryParams = parseQueryParams(apkproUrl)
            val urlToken = queryParams["token"].orEmpty()
            val cleanRedirectPath = runCatching { URI(apkproUrl).path }.getOrNull()
                ?.takeIf { it.isNotBlank() } ?: "/"
            val bearerJwt = if (urlToken.isNotBlank()) {
                authenticateApkproByToken(httpClient, urlToken, cleanRedirectPath)
            } else {
                null
            }

            val (lessonUid, taskUid) = findLessonAndTaskIds(apkproUrl)
            val lessonJson = fetchApkproLessonOrTask(httpClient, lessonUid, taskUid, bearerJwt)
            val taskMeta = selectTestTaskMeta(lessonJson, taskUid)
                ?: throw CdzApkproWebOnlyException(
                    message = "Этот материал БЦОК не является тестом. Откройте его во встроенном браузере.",
                    externalUrl = apkproUrl,
                )

            val taskNumber = taskMeta.optString("number").trim().ifBlank {
                taskMeta.optString("taskNumber").trim()
            }
            if (taskNumber.isBlank()) {
                throw CdzSolveException("Не найден номер задания БЦОК (taskNumber).")
            }

            val lessonTitle = taskMeta.optString("name").trim()
                .ifBlank { lessonJson.optString("name").trim() }
                .ifBlank { "ЦДЗ Московской области" }

            val tpToken = fetchTestingSystemToken(httpClient, taskNumber, bearerJwt)
            val tpAccessToken = authenticateTestingPlayer(httpClient, tpToken)
            val specificationId = fetchSpecificationId(httpClient, tpToken, tpAccessToken)
            val workId = createOrResumeWork(httpClient, specificationId, tpAccessToken)
            val workJson = fetchWorkGet(httpClient, workId, tpAccessToken)

            val workTasksArr = workJson.optJSONArray("tasks") ?: JSONArray()
            if (workTasksArr.length() == 0) {
                throw CdzSolveException("В тесте БЦОК не найдено ни одного задания.")
            }

            val imageUrlCache = LinkedHashMap<String, String>()
            val elementPlansByTaskId = LinkedHashMap<Long, List<ElementPlan>>()
            val cdzTasks = mutableListOf<CdzTask>()

            for (idx in 0 until workTasksArr.length()) {
                val wt = workTasksArr.optJSONObject(idx) ?: continue
                val workTaskId = wt.optLong("id", (idx + 1).toLong())
                val contentId = wt.optLong("contentId", -1L)
                val orderNum = wt.optInt("number", idx + 1)
                if (contentId <= 0L) continue

                val contentJson = fetchTaskContent(httpClient, contentId, tpAccessToken)
                val (task, plans) = convertTestingTaskToCdzTask(
                    workTaskId = workTaskId,
                    orderNum = orderNum,
                    workTaskJson = wt,
                    contentJson = contentJson,
                    resolveImageUrl = { guid ->
                        imageUrlCache.getOrPut(guid) {
                            fetchHtmlContentObjectUrl(httpClient, guid, tpAccessToken).orEmpty()
                        }.takeIf { it.isNotBlank() }
                    },
                )
                cdzTasks += task
                elementPlansByTaskId[workTaskId] = plans
            }

            if (cdzTasks.isEmpty()) {
                throw CdzSolveException("Не удалось загрузить задания теста БЦОК.")
            }

            val cleanPageUrl = apkproUrl.substringBefore("token=").trimEnd('?', '&')
            CdzApkproClient(
                httpClient = httpClient,
                pageUrl = cleanPageUrl.ifBlank { apkproUrl },
                title = lessonTitle,
                workId = workId,
                tasks = cdzTasks,
                tpAccessToken = tpAccessToken,
                elementPlansByTaskId = elementPlansByTaskId,
            )
        }

        private fun collectDomainCookies(
            urls: List<String>,
            fallback: Map<String, String>,
        ): MutableMap<String, String> {
            val jar = LinkedHashMap<String, String>()
            jar.putAll(fallback)
            runCatching {
                val cm = CookieManager.getInstance()
                urls.forEach { u ->
                    jar.putAll(CookieJarStore.parseCookieHeader(cm.getCookie(u)))
                }
            }
            return jar
        }

        private fun isEduContentGetAccessUrl(url: String): Boolean {
            val low = url.lowercase(Locale.ROOT)
            return low.contains("gosuslugi.ru/edu-content") ||
                low.contains("gosuslugi.ru/myschool/content")
        }

        private fun resolveLaunchUrl(
            httpClient: OkHttpClient,
            initialUrl: String,
            sessionManager: SessionManager,
            baseCookies: MutableMap<String, String>,
            gosuslugiCookies: MutableMap<String, String>,
        ): String {
            var current = initialUrl
            val bearer = sessionManager.authToken?.trim().orEmpty()
            repeat(10) {
                if (isEduContentGetAccessUrl(current) || current.contains("academy-content.apkpro.ru", ignoreCase = true)) {
                    return current
                }
                val isMosreg = current.contains("mosreg.ru", ignoreCase = true)
                val isGosuslugi = current.contains("gosuslugi.ru", ignoreCase = true)
                val reqBuilder = Request.Builder()
                    .url(current)
                    .get()
                    .header("User-Agent", DESKTOP_WEBVIEW_UA)
                    .header("Accept", "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8")
                if (isMosreg && bearer.isNotBlank()) {
                    reqBuilder.header("Authorization", "Bearer $bearer")
                }
                val cookieJar = if (isGosuslugi) gosuslugiCookies else baseCookies
                if (cookieJar.isNotEmpty()) {
                    reqBuilder.header("Cookie", CdzCookieJar.header(cookieJar))
                }
                httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                    CdzCookieJar.store(resp.headers("Set-Cookie"), cookieJar)
                    val location = resp.header("Location")?.trim()
                    if (resp.code in 300..399 && !location.isNullOrBlank()) {
                        current = resolveRelativeUrl(current, location)
                        return@repeat
                    }
                    if (resp.code == 401 || resp.code == 403) {
                        throw CdzSolveException("Сессия регионального дневника (МО) истекла (HTTP ${resp.code}). Перезайдите в аккаунт.")
                    }
                    if (current.contains("esia.gosuslugi.ru", ignoreCase = true)) {
                        throw CdzGosuslugiAuthRequiredException(
                            message = "Требуется вход через Госуслуги для запуска ЦДЗ Московской области.",
                            loginUrl = buildGosuslugiOAuthLoginUrl(initialUrl),
                            getAccessUrl = initialUrl,
                        )
                    }
                    val bodyText = resp.body?.string().orEmpty()
                    val linkInJson = runCatching {
                        val obj = JSONObject(bodyText)
                        obj.optString("url").ifBlank { obj.optString("launch_url") }.ifBlank { obj.optString("redirect_url") }
                    }.getOrNull()
                    if (!linkInJson.isNullOrBlank()) {
                        current = resolveRelativeUrl(current, linkInJson)
                        return@repeat
                    }
                    return current
                }
            }
            return current
        }

        private fun resolveRelativeUrl(baseUrl: String, location: String): String {
            if (location.startsWith("http://") || location.startsWith("https://")) return location
            return runCatching { URI(baseUrl).resolve(location).toString() }.getOrDefault(location)
        }

        private fun exchangeGosuslugiOrderForApkproUrl(
            httpClient: OkHttpClient,
            getAccessUrl: String,
            gosuslugiCookies: MutableMap<String, String>,
        ): String {
            val orderExtId = extractOrderExtId(getAccessUrl)
                ?: throw CdzSolveException("В ссылке Госуслуг отсутствует orderExtId.")

            if (gosuslugiCookies.isEmpty()) {
                throw CdzGosuslugiAuthRequiredException(
                    message = "Чтобы открыть ЦДЗ Московской области нативно, войдите на Госуслуги (сессия пока не сохранена).",
                    loginUrl = buildGosuslugiOAuthLoginUrl(getAccessUrl),
                    getAccessUrl = getAccessUrl,
                )
            }

            // 1. Проверяем авторизацию на Госуслугах
            val userCheckReq = Request.Builder()
                .url("$GOSUSLUGI_BASE/api/lk/v1/users/data")
                .get()
                .header("Cookie", CdzCookieJar.header(gosuslugiCookies))
                .header("User-Agent", DESKTOP_WEBVIEW_UA)
                .header("Accept", "application/json")
                .build()
            val isAuthorized = httpClient.newCall(userCheckReq).execute().use { resp ->
                CdzCookieJar.store(resp.headers("Set-Cookie"), gosuslugiCookies)
                if (!resp.isSuccessful) {
                    false
                } else {
                    val obj = runCatching { JSONObject(resp.body?.string().orEmpty()) }.getOrNull()
                    obj?.optBoolean("authorized", obj.has("person") || obj.has("userId")) == true
                }
            }
            if (!isAuthorized) {
                throw CdzGosuslugiAuthRequiredException(
                    message = "Сессия Госуслуг отсутствует или истекла. Нажмите «Войти через Госуслуги».",
                    loginUrl = buildGosuslugiOAuthLoginUrl(getAccessUrl),
                    getAccessUrl = getAccessUrl,
                )
            }

            // 2. authorizedCheckPerson -> internalLink
            val encodedOrder = URLEncoder.encode(orderExtId, "UTF-8")
            val checkPersonReq = Request.Builder()
                .url("$GOSUSLUGI_BASE/api/educontent/content-consumer/v1/authorizedCheckPerson?orderExtId=$encodedOrder")
                .post("{}".toRequestBody(JSON_MEDIA))
                .header("Cookie", CdzCookieJar.header(gosuslugiCookies))
                .header("User-Agent", DESKTOP_WEBVIEW_UA)
                .header("Origin", GOSUSLUGI_BASE)
                .header("Referer", getAccessUrl)
                .header("Accept", "application/json")
                .build()
            val internalLink = httpClient.newCall(checkPersonReq).execute().use { resp ->
                CdzCookieJar.store(resp.headers("Set-Cookie"), gosuslugiCookies)
                if (resp.code == 401 || resp.code == 403) {
                    throw CdzGosuslugiAuthRequiredException(
                        message = "Госуслуги требуют повторного входа для доступа к учебному контенту.",
                        loginUrl = buildGosuslugiOAuthLoginUrl(getAccessUrl),
                        getAccessUrl = getAccessUrl,
                    )
                }
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw CdzSolveException("Госуслуги вернули ошибку HTTP ${resp.code} при проверке доступа к ЦДЗ.")
                }
                val json = runCatching { JSONObject(body) }.getOrNull()
                    ?: throw CdzSolveException("Некорректный ответ Госуслуг при проверке доступа.")
                parseGosuslugiInternalLink(json)
                    ?: throw CdzApkproWebOnlyException(
                        message = "Госуслуги не выдали прямую ссылку на контент (возможно, нужно выбрать ребёнка или роль). Откройте во встроенном браузере.",
                        externalUrl = getAccessUrl,
                    )
            }

            // 3. internalLink -> externalLink (academy-content.apkpro.ru/...?token=...)
            val absInternal = resolveRelativeUrl(GOSUSLUGI_BASE, internalLink)
            val accessReq = Request.Builder()
                .url(absInternal)
                .get()
                .header("Cookie", CdzCookieJar.header(gosuslugiCookies))
                .header("User-Agent", DESKTOP_WEBVIEW_UA)
                .header("Referer", getAccessUrl)
                .header("Accept", "application/json")
                .build()
            return httpClient.newCall(accessReq).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw CdzSolveException("Не удалось получить ссылку БЦОК с Госуслуг (HTTP ${resp.code}).")
                }
                val json = runCatching { JSONObject(body) }.getOrNull()
                    ?: throw CdzSolveException("Некорректный ответ Госуслуг на запрос externalLink.")
                json.optString("externalLink").trim().ifBlank {
                    throw CdzSolveException("Госуслуги не вернули externalLink на БЦОК.")
                }
            }
        }

        private fun authenticateApkproByToken(
            httpClient: OkHttpClient,
            token: String,
            redirectUrl: String,
        ): String {
            val tokenAuthReq = Request.Builder()
                .url("$APKPRO_BASE/api/auth/token-auth")
                .post(JSONObject().put("token", token).toString().toRequestBody(JSON_MEDIA))
                .header("Origin", APKPRO_BASE)
                .header("Referer", "$APKPRO_BASE/")
                .header("User-Agent", DESKTOP_WEBVIEW_UA)
                .build()
            val code = httpClient.newCall(tokenAuthReq).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw CdzSolveException("Ошибка авторизации БЦОК token-auth (HTTP ${resp.code}).")
                }
                JSONObject(body).optString("code").trim().ifBlank {
                    throw CdzSolveException("БЦОК не вернул одноразовый code по token-auth.")
                }
            }

            val oauthReq = Request.Builder()
                .url("$APKPRO_BASE/api/auth/oauth2")
                .post(
                    JSONObject()
                        .put("provider", "basic")
                        .put("code", code)
                        .put("redirectUrl", redirectUrl)
                        .toString()
                        .toRequestBody(JSON_MEDIA),
                )
                .header("Origin", APKPRO_BASE)
                .header("Referer", "$APKPRO_BASE/")
                .header("User-Agent", DESKTOP_WEBVIEW_UA)
                .build()
            return httpClient.newCall(oauthReq).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw CdzSolveException("Ошибка авторизации БЦОК oauth2 (HTTP ${resp.code}).")
                }
                JSONObject(body).optString("access_token").trim().ifBlank {
                    throw CdzSolveException("БЦОК oauth2 не вернул access_token.")
                }
            }
        }

        private fun fetchApkproLessonOrTask(
            httpClient: OkHttpClient,
            lessonUid: String?,
            taskUid: String?,
            bearerJwt: String?,
        ): JSONObject {
            val urls = buildList {
                if (!lessonUid.isNullOrBlank()) {
                    add("$APKPRO_BASE/api/my-lessons/lessons/$lessonUid")
                    add("$APKPRO_BASE/api/ecl/lessons/$lessonUid")
                    add("$APKPRO_BASE/api/ecl/tasks/$lessonUid")
                }
                if (!taskUid.isNullOrBlank() && taskUid != lessonUid) {
                    add("$APKPRO_BASE/api/ecl/tasks/$taskUid")
                }
            }
            for (u in urls) {
                val req = Request.Builder()
                    .url(u)
                    .get()
                    .header("User-Agent", DESKTOP_WEBVIEW_UA)
                    .header("Accept", "application/json")
                    .apply {
                        if (!bearerJwt.isNullOrBlank() && !u.contains("/api/ecl/")) {
                            header("Authorization", "Bearer $bearerJwt")
                        }
                    }
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val text = resp.body?.string().orEmpty()
                        val parsed = runCatching { JSONObject(text) }.getOrNull()
                        if (parsed != null) return parsed
                    }
                }
            }
            throw CdzSolveException("Не удалось загрузить метаданные урока БЦОК.")
        }

        private fun fetchTestingSystemToken(
            httpClient: OkHttpClient,
            taskNumber: String,
            bearerJwt: String?,
        ): String {
            if (bearerJwt.isNullOrBlank()) {
                throw CdzSolveException("Для запуска тестирования БЦОК нужен токен сессии БЦОК.")
            }
            val url = "$APKPRO_BASE/api/testing-system/token?taskNumber=${URLEncoder.encode(taskNumber, "UTF-8")}&role=ROLE_STUDENT"
            val req = Request.Builder()
                .url(url)
                .get()
                .header("Authorization", "Bearer $bearerJwt")
                .header("Origin", APKPRO_BASE)
                .header("Referer", "$APKPRO_BASE/")
                .header("User-Agent", DESKTOP_WEBVIEW_UA)
                .build()
            return httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw CdzSolveException("БЦОК не выдал токен системы тестирования (HTTP ${resp.code}).")
                }
                JSONObject(body).optString("token").trim().ifBlank {
                    throw CdzSolveException("Пустой токен системы тестирования БЦОК.")
                }
            }
        }

        private fun authenticateTestingPlayer(httpClient: OkHttpClient, tpToken: String): String {
            val req = Request.Builder()
                .url("$TESTING_API_BASE/IntegrationMsh/Authenticate")
                .post(JSONObject.quote(tpToken).toRequestBody(JSON_MEDIA))
                .header("Origin", APKPRO_BASE)
                .header("Referer", "$APKPRO_BASE/")
                .header("User-Agent", DESKTOP_WEBVIEW_UA)
                .build()
            return httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw CdzSolveException("Ошибка авторизации TestingPlayer (HTTP ${resp.code}).")
                }
                JSONObject(body).optJSONObject("result")?.optString("accessToken")?.trim().orEmpty().ifBlank {
                    throw CdzSolveException("TestingPlayer не вернул accessToken.")
                }
            }
        }

        private fun fetchSpecificationId(
            httpClient: OkHttpClient,
            tpToken: String,
            tpAccessToken: String,
        ): Long {
            val req = Request.Builder()
                .url("$TESTING_API_BASE/IntegrationMsh/GetSpecificationId")
                .post(JSONObject.quote(tpToken).toRequestBody(JSON_MEDIA))
                .header("Authorization", "Bearer $tpAccessToken")
                .header("Origin", APKPRO_BASE)
                .header("Referer", "$APKPRO_BASE/")
                .header("User-Agent", DESKTOP_WEBVIEW_UA)
                .build()
            return httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw CdzSolveException("TestingPlayer не вернул specificationId (HTTP ${resp.code}).")
                }
                val id = JSONObject(body).optLong("result", -1L)
                if (id <= 0L) throw CdzSolveException("Некорректный specificationId: $body")
                id
            }
        }

        private fun createOrResumeWork(
            httpClient: OkHttpClient,
            specificationId: Long,
            tpAccessToken: String,
        ): Long {
            val req = Request.Builder()
                .url("$TESTING_API_BASE/Work/Create?specificationId=$specificationId")
                .post("".toRequestBody(JSON_MEDIA))
                .header("Authorization", "Bearer $tpAccessToken")
                .header("Origin", APKPRO_BASE)
                .header("Referer", "$APKPRO_BASE/")
                .header("User-Agent", DESKTOP_WEBVIEW_UA)
                .build()
            return httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                val root = runCatching { JSONObject(body) }.getOrNull()
                val created = root?.optLong("result", -1L) ?: -1L
                if (resp.isSuccessful && created > 0L) return@use created

                val existingDetails = root?.optJSONObject("error")?.optString("details")?.trim()?.toLongOrNull()
                if (existingDetails != null && existingDetails > 0L) {
                    return@use existingDetails
                }
                throw CdzSolveException(
                    root?.optJSONObject("error")?.optString("message")?.ifBlank { null }
                        ?: "Не удалось запустить работу БЦОК (HTTP ${resp.code}).",
                )
            }
        }

        private fun fetchWorkGet(
            httpClient: OkHttpClient,
            workId: Long,
            tpAccessToken: String,
        ): JSONObject {
            val req = Request.Builder()
                .url("$TESTING_API_BASE/Work/Get?workId=$workId")
                .get()
                .header("Authorization", "Bearer $tpAccessToken")
                .header("Origin", APKPRO_BASE)
                .header("Referer", "$APKPRO_BASE/")
                .header("User-Agent", DESKTOP_WEBVIEW_UA)
                .build()
            return httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw CdzSolveException("Не удалось получить список заданий БЦОК (HTTP ${resp.code}).")
                }
                JSONObject(body).optJSONObject("result")
                    ?: throw CdzSolveException("Пустой Work/Get ответ от TestingPlayer.")
            }
        }

        private fun fetchTaskContent(
            httpClient: OkHttpClient,
            contentId: Long,
            tpAccessToken: String,
        ): JSONObject {
            val req = Request.Builder()
                .url("$TESTING_API_BASE/TaskContent/Get?id=$contentId")
                .get()
                .header("Authorization", "Bearer $tpAccessToken")
                .header("Origin", APKPRO_BASE)
                .header("Referer", "$APKPRO_BASE/")
                .header("User-Agent", DESKTOP_WEBVIEW_UA)
                .build()
            return httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw CdzSolveException("Не удалось загрузить условие задания #$contentId (HTTP ${resp.code}).")
                }
                JSONObject(body).optJSONObject("result")
                    ?: throw CdzSolveException("Пустое условие задания #$contentId.")
            }
        }

        private fun fetchHtmlContentObjectUrl(
            httpClient: OkHttpClient,
            guid: String,
            tpAccessToken: String,
        ): String? {
            val req = Request.Builder()
                .url("$TESTING_API_BASE/File/GetHtmlContentObject?guid=${URLEncoder.encode(guid, "UTF-8")}")
                .get()
                .header("Authorization", "Bearer $tpAccessToken")
                .header("Origin", APKPRO_BASE)
                .header("Referer", "$APKPRO_BASE/")
                .header("User-Agent", DESKTOP_WEBVIEW_UA)
                .build()
            return httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string().orEmpty()
                val obj = runCatching { JSONObject(body) }.getOrNull() ?: return@use null
                obj.optString("result").trim().takeIf { it.startsWith("http://") || it.startsWith("https://") }
            }
        }

        internal fun convertTestingTaskToCdzTask(
            workTaskId: Long,
            orderNum: Int,
            workTaskJson: JSONObject,
            contentJson: JSONObject,
            resolveImageUrl: (String) -> String?,
        ): Pair<CdzTask, List<ElementPlan>> {
            val questionBlocks = JSONArray()
            val qHtml = contentJson.optJSONObject("question")?.optString("html").orEmpty()
            val bodyHtml = contentJson.optJSONObject("html")?.optString("html").orEmpty()
            val elementsArr = contentJson.optJSONArray("elements") ?: JSONArray()

            val elements = (0 until elementsArr.length()).mapNotNull { elementsArr.optJSONObject(it) }
            val interactiveElements = elements.filter { it.optString("type") != "HtmlContainer" }

            appendHtmlBlocks(qHtml, questionBlocks, resolveImageUrl)

            // Для одиночных input/choice-заданий текст из html также добавляем к условию
            // (убирая теги самих <element-*/>), а для inline-групп строим единый text_id = "t1".
            val isMultiInput = interactiveElements.size > 1 && interactiveElements.all { it.optString("type") in INPUT_TYPES } ||
                (interactiveElements.size == 1 && interactiveElements.first().optString("type") == "MultiInput")
            val isMultiDropdown = interactiveElements.size > 1 && interactiveElements.all { it.optString("type") in SINGLE_SELECT_TYPES }

            if (!isMultiInput && !isMultiDropdown && bodyHtml.isNotBlank()) {
                val strippedBody = stripCustomElementTags(bodyHtml)
                appendHtmlBlocks(strippedBody, questionBlocks, resolveImageUrl)
            }

            if (questionBlocks.length() == 0) {
                questionBlocks.put(
                    JSONObject().put("type", "content/text").put("text", "Задание $orderNum"),
                )
            }

            val savedAnswersByElementId = indexSavedAnswers(workTaskJson.optJSONArray("answers"))

            val plans = mutableListOf<ElementPlan>()
            val answerObj = JSONObject()
            var serverAnswer: JSONObject? = null
            val cdzType: String

            when {
                isMultiInput -> {
                    cdzType = "answer/gap/text/input"
                    val (inlineText, gapSlots, positionsArr) = buildGapInputSpec(
                        bodyHtml = bodyHtml,
                        elements = interactiveElements,
                    )
                    if (inlineText.isNotBlank()) {
                        questionBlocks.put(
                            JSONObject()
                                .put("type", "content/text")
                                .put("text_id", "t1")
                                .put("text", inlineText),
                        )
                    }
                    answerObj
                        .put("type", cdzType)
                        .put("@answer_type", cdzType)
                        .put("text_position", positionsArr)
                    plans += ElementPlan.GapGroup(gapSlots)
                    serverAnswer = buildSavedGapAnswer(gapSlots, savedAnswersByElementId)
                }

                isMultiDropdown -> {
                    cdzType = "answer/inline/choice/single"
                    val (inlineText, dropdownSlots, positionsArr) = buildInlineDropdownSpec(
                        bodyHtml = bodyHtml,
                        elements = interactiveElements,
                        resolveImageUrl = resolveImageUrl,
                    )
                    if (inlineText.isNotBlank()) {
                        questionBlocks.put(
                            JSONObject()
                                .put("type", "content/text")
                                .put("text_id", "t1")
                                .put("text", inlineText),
                        )
                    }
                    answerObj
                        .put("type", cdzType)
                        .put("@answer_type", cdzType)
                        .put("text_position", positionsArr)
                    plans += ElementPlan.InlineChoiceGroup(dropdownSlots)
                    serverAnswer = buildSavedInlineChoiceAnswer(dropdownSlots, savedAnswersByElementId)
                }

                interactiveElements.isNotEmpty() -> {
                    val el = interactiveElements.first()
                    val elemId = el.optString("id").trim()
                    val elType = el.optString("type").trim()
                    when (elType) {
                        in SINGLE_SELECT_TYPES -> {
                            cdzType = "answer/single"
                            val (optionsArr, validIds) = parseTestingOptions(el.optJSONArray("items"), resolveImageUrl)
                            answerObj
                                .put("type", cdzType)
                                .put("@answer_type", cdzType)
                                .put("options", optionsArr)
                            plans += ElementPlan.SingleSelect(elemId, elType, validIds)
                            val savedId = savedAnswersByElementId[elemId]?.selects?.firstOrNull()
                            if (!savedId.isNullOrBlank()) {
                                serverAnswer = JSONObject()
                                    .put("@answer_type", cdzType)
                                    .put("id", savedId)
                            }
                        }

                        in MULTI_SELECT_TYPES -> {
                            cdzType = "answer/multiple"
                            val (optionsArr, validIds) = parseTestingOptions(el.optJSONArray("items"), resolveImageUrl)
                            answerObj
                                .put("type", cdzType)
                                .put("@answer_type", cdzType)
                                .put("options", optionsArr)
                            plans += ElementPlan.MultiSelect(elemId, elType, validIds)
                            val savedIds = savedAnswersByElementId[elemId]?.selects.orEmpty()
                            if (savedIds.isNotEmpty()) {
                                serverAnswer = JSONObject()
                                    .put("@answer_type", cdzType)
                                    .put("ids", JSONArray(savedIds))
                            }
                        }

                        in INPUT_TYPES -> {
                            val param = el.optString("textParameter").lowercase(Locale.ROOT)
                            cdzType = when {
                                elType == "RichText" || elType == "MultiRichText" -> "answer/free"
                                param.contains("number") || param.contains("digit") || param.contains("float") -> "answer/number"
                                else -> "answer/string"
                            }
                            answerObj
                                .put("type", cdzType)
                                .put("@answer_type", cdzType)
                            plans += ElementPlan.TextInput(elemId, elType)
                            val savedText = savedAnswersByElementId[elemId]?.texts?.firstOrNull()
                            if (!savedText.isNullOrBlank()) {
                                serverAnswer = JSONObject()
                                    .put("@answer_type", cdzType)
                                    .put("string", savedText)
                            }
                        }

                        in MATCH_TYPES -> {
                            cdzType = "answer/match"
                            val (optionsArr, srcIds, dstIds) = buildMatchOptions(
                                el = el,
                                fallbackHtml = bodyHtml,
                                resolveImageUrl = resolveImageUrl,
                            )
                            answerObj
                                .put("type", cdzType)
                                .put("@answer_type", cdzType)
                                .put("options", optionsArr)
                            plans += ElementPlan.Match(elemId, elType, srcIds, dstIds)
                            val savedPairs = savedAnswersByElementId[elemId]?.matchings.orEmpty()
                            if (savedPairs.isNotEmpty()) {
                                val matchJson = JSONObject()
                                savedPairs.forEach { (src, dst) ->
                                    val arr = matchJson.optJSONArray(src) ?: JSONArray().also { matchJson.put(src, it) }
                                    arr.put(dst)
                                }
                                serverAnswer = JSONObject()
                                    .put("@answer_type", cdzType)
                                    .put("match", matchJson)
                            }
                        }

                        else -> {
                            cdzType = "answer/free"
                            answerObj.put("type", cdzType).put("@answer_type", cdzType)
                            plans += ElementPlan.TextInput(elemId, elType)
                        }
                    }
                }

                else -> {
                    cdzType = "answer/free"
                    answerObj.put("type", cdzType).put("@answer_type", cdzType)
                }
            }

            val task = CdzTask(
                id = workTaskId,
                group = 0,
                order = orderNum,
                type = cdzType,
                question = questionBlocks,
                answer = answerObj,
                serverAnswer = serverAnswer,
            )
            return task to plans
        }

        private data class SavedElementState(
            val selects: List<String> = emptyList(),
            val texts: List<String> = emptyList(),
            val matchings: List<Pair<String, String>> = emptyList(),
        )

        private fun indexSavedAnswers(answersArr: JSONArray?): Map<String, SavedElementState> {
            val map = LinkedHashMap<String, SavedElementState>()
            if (answersArr == null) return map
            for (i in 0 until answersArr.length()) {
                val obj = answersArr.optJSONObject(i) ?: continue
                val elemId = obj.optString("elementId").trim()
                if (elemId.isBlank()) continue
                val selects = mutableListOf<String>()
                obj.optJSONArray("selects")?.let { arr ->
                    for (j in 0 until arr.length()) {
                        arr.optString(j).trim().takeIf { it.isNotBlank() }?.let(selects::add)
                    }
                }
                val texts = mutableListOf<String>()
                obj.optJSONArray("answers")?.let { arr ->
                    for (j in 0 until arr.length()) {
                        val a = arr.optJSONObject(j) ?: continue
                        a.optString("text").ifBlank { a.optString("html") }.trim()
                            .takeIf { it.isNotBlank() }?.let(texts::add)
                    }
                }
                val matchings = mutableListOf<Pair<String, String>>()
                obj.optJSONArray("matchings")?.let { arr ->
                    for (j in 0 until arr.length()) {
                        val m = arr.optJSONObject(j) ?: continue
                        val s = m.optString("sourceId").trim()
                        val t = m.optString("targetId").trim()
                        if (s.isNotBlank() && t.isNotBlank()) matchings += s to t
                    }
                }
                map[elemId] = SavedElementState(selects = selects, texts = texts, matchings = matchings)
            }
            return map
        }

        private fun buildGapInputSpec(
            bodyHtml: String,
            elements: List<JSONObject>,
        ): Triple<String, List<GapSlot>, JSONArray> {
            val slots = mutableListOf<GapSlot>()
            val positionsArr = JSONArray()
            val textBuilder = StringBuilder()

            if (elements.size == 1 && elements.first().optString("type") == "MultiInput") {
                val el = elements.first()
                val elemId = el.optString("id").trim()
                val plain = htmlToReadableText(stripCustomElementTags(bodyHtml))
                if (plain.isNotBlank()) textBuilder.append(plain).append('\n')
                val count = el.optJSONArray("items")?.length()?.coerceAtLeast(1) ?: 2
                for (i in 0 until count) {
                    val slotId = "${elemId}_$i"
                    if (i > 0) textBuilder.append(" ")
                    val offset = textBuilder.length
                    textBuilder.append(" _____ ")
                    slots += GapSlot(slotId, elemId, el.optString("textParameter"))
                    positionsArr.put(
                        JSONObject()
                            .put("position_id", slotId)
                            .put("text_id", "t1")
                            .put("position", offset + 1),
                    )
                }
                return Triple(textBuilder.toString().trim(), slots, positionsArr)
            }

            // Несколько OneInput элементов — пробуем привязать по <element-input guid="..."/>
            val parts = splitHtmlAroundElementTags(bodyHtml)
            val seenGuids = HashSet<String>()
            parts.forEach { (textChunk, tagGuid) ->
                val cleanChunk = htmlToReadableText(textChunk)
                if (cleanChunk.isNotBlank()) {
                    if (textBuilder.isNotEmpty()) textBuilder.append(' ')
                    textBuilder.append(cleanChunk)
                }
                if (tagGuid != null) {
                    val matchElem = elements.firstOrNull { it.optString("id") == tagGuid }
                    if (matchElem != null && seenGuids.add(tagGuid)) {
                        val offset = textBuilder.length
                        textBuilder.append(" _____ ")
                        slots += GapSlot(tagGuid, tagGuid, matchElem.optString("textParameter"))
                        positionsArr.put(
                            JSONObject()
                                .put("position_id", tagGuid)
                                .put("text_id", "t1")
                                .put("position", offset + 1),
                        )
                    }
                }
            }
            // Если в HTML не было явных <element-input guid=.../>, добавляем оставшиеся элементы
            elements.forEach { el ->
                val guid = el.optString("id").trim()
                if (guid.isNotBlank() && seenGuids.add(guid)) {
                    if (textBuilder.isNotEmpty()) textBuilder.append('\n')
                    val offset = textBuilder.length
                    textBuilder.append(" _____ ")
                    slots += GapSlot(guid, guid, el.optString("textParameter"))
                    positionsArr.put(
                        JSONObject()
                            .put("position_id", guid)
                            .put("text_id", "t1")
                            .put("position", offset + 1),
                    )
                }
            }
            return Triple(textBuilder.toString().trim(), slots, positionsArr)
        }

        private fun buildInlineDropdownSpec(
            bodyHtml: String,
            elements: List<JSONObject>,
            resolveImageUrl: (String) -> String?,
        ): Triple<String, List<DropdownSlot>, JSONArray> {
            val slots = mutableListOf<DropdownSlot>()
            val positionsArr = JSONArray()
            val textBuilder = StringBuilder()
            val seenGuids = HashSet<String>()

            splitHtmlAroundElementTags(bodyHtml).forEach { (textChunk, tagGuid) ->
                val cleanChunk = htmlToReadableText(textChunk)
                if (cleanChunk.isNotBlank()) {
                    if (textBuilder.isNotEmpty()) textBuilder.append(' ')
                    textBuilder.append(cleanChunk)
                }
                if (tagGuid != null) {
                    val el = elements.firstOrNull { it.optString("id") == tagGuid }
                    if (el != null && seenGuids.add(tagGuid)) {
                        val (optsArr, validIds) = parseTestingOptions(el.optJSONArray("items"), resolveImageUrl)
                        val offset = textBuilder.length
                        textBuilder.append(" [выбрать] ")
                        slots += DropdownSlot(tagGuid, tagGuid, validIds)
                        positionsArr.put(
                            JSONObject()
                                .put("position_id", tagGuid)
                                .put("text_id", "t1")
                                .put("position", offset + 1)
                                .put("options", optsArr),
                        )
                    }
                }
            }
            elements.forEach { el ->
                val guid = el.optString("id").trim()
                if (guid.isNotBlank() && seenGuids.add(guid)) {
                    val (optsArr, validIds) = parseTestingOptions(el.optJSONArray("items"), resolveImageUrl)
                    if (textBuilder.isNotEmpty()) textBuilder.append('\n')
                    val offset = textBuilder.length
                    textBuilder.append(" [выбрать] ")
                    slots += DropdownSlot(guid, guid, validIds)
                    positionsArr.put(
                        JSONObject()
                            .put("position_id", guid)
                            .put("text_id", "t1")
                            .put("position", offset + 1)
                            .put("options", optsArr),
                    )
                }
            }
            return Triple(textBuilder.toString().trim(), slots, positionsArr)
        }

        private fun buildSavedGapAnswer(
            slots: List<GapSlot>,
            savedByElem: Map<String, SavedElementState>,
        ): JSONObject? {
            val arr = JSONArray()
            val consumedPerElem = HashMap<String, Int>()
            slots.forEach { slot ->
                val idx = consumedPerElem.getOrDefault(slot.elementId, 0)
                consumedPerElem[slot.elementId] = idx + 1
                val savedText = savedByElem[slot.elementId]?.texts?.getOrNull(idx).orEmpty()
                if (savedText.isNotBlank()) {
                    arr.put(
                        JSONObject()
                            .put("text_id", "t1")
                            .put("position_id", slot.slotId)
                            .put("input_strings", JSONArray().put(savedText)),
                    )
                }
            }
            return if (arr.length() == 0) {
                null
            } else {
                JSONObject()
                    .put("@answer_type", "answer/gap/text/input")
                    .put("text_input_answer", arr)
            }
        }

        private fun buildSavedInlineChoiceAnswer(
            slots: List<DropdownSlot>,
            savedByElem: Map<String, SavedElementState>,
        ): JSONObject? {
            val arr = JSONArray()
            slots.forEach { slot ->
                val selected = savedByElem[slot.elementId]?.selects?.firstOrNull().orEmpty()
                if (selected.isNotBlank()) {
                    arr.put(
                        JSONObject()
                            .put("text_id", "t1")
                            .put("position_id", slot.slotId)
                            .put("id", selected),
                    )
                }
            }
            return if (arr.length() == 0) {
                null
            } else {
                JSONObject()
                    .put("@answer_type", "answer/inline/choice/single")
                    .put("text_position_answer", arr)
            }
        }

        private fun parseTestingOptions(
            itemsArr: JSONArray?,
            resolveImageUrl: (String) -> String?,
        ): Pair<JSONArray, Set<String>> {
            val out = JSONArray()
            val ids = LinkedHashSet<String>()
            if (itemsArr == null) return out to ids
            for (i in 0 until itemsArr.length()) {
                val item = itemsArr.optJSONObject(i) ?: continue
                val id = item.optString("id").trim()
                if (id.isBlank()) continue
                ids += id
                val rawText = item.optString("text").trim()
                val itemHtml = item.optJSONObject("html")?.optString("html").orEmpty()
                val resolvedHtml = resolveImagesInText(itemHtml, resolveImageUrl)
                val displayText = rawText.ifBlank { htmlToReadableText(resolvedHtml) }.ifBlank { "Вариант ${i + 1}" }
                out.put(
                    JSONObject()
                        .put("id", id)
                        .put("text", displayText)
                        .put("type", "option_type/default"),
                )
            }
            return out to ids
        }

        private fun buildMatchOptions(
            el: JSONObject,
            fallbackHtml: String,
            resolveImageUrl: (String) -> String?,
        ): Triple<JSONArray, Set<String>, Set<String>> {
            val out = JSONArray()
            val srcIds = LinkedHashSet<String>()
            val dstIds = LinkedHashSet<String>()
            val itemsArr = el.optJSONArray("items") ?: JSONArray()
            val elHtml = el.optJSONObject("html")?.optString("html").orEmpty().ifBlank { fallbackHtml }

            for (i in 0 until itemsArr.length()) {
                val item = itemsArr.optJSONObject(i) ?: continue
                val id = item.optString("id").trim()
                if (id.isBlank()) continue
                val matchType = item.optJSONObject("matching")?.optString("type")?.trim().orEmpty()
                val rawText = item.optString("text").trim()
                val itemHtml = item.optJSONObject("html")?.optString("html").orEmpty()
                val resolvedHtml = resolveImagesInText(itemHtml, resolveImageUrl)
                val isSource = matchType == "1"
                if (isSource) srcIds += id else dstIds += id
                val label = rawText
                    .ifBlank { htmlToReadableText(resolvedHtml) }
                    .ifBlank { if (!isSource) extractDropZoneLabel(elHtml, id, i + 1) else "Элемент ${i + 1}" }
                out.put(
                    JSONObject()
                        .put("id", id)
                        .put("text", label)
                        .put("type", if (isSource) "option_type/match/source" else "option_type/default"),
                )
            }
            return Triple(out, srcIds, dstIds)
        }

        private fun extractDropZoneLabel(html: String, targetGuid: String, fallbackIndex: Int): String {
            if (html.isNotBlank() && html.contains(targetGuid)) {
                val marker = "__DROP_${targetGuid}__"
                val replaced = html.replace(
                    Regex("""<[^>]+guid\s*=\s*["']${Regex.escape(targetGuid)}["'][^>]*>(?:</[^>]+>)?""", RegexOption.IGNORE_CASE),
                    " $marker ",
                )
                val plain = htmlToReadableText(replaced)
                val idx = plain.indexOf(marker)
                if (idx >= 0) {
                    val before = plain.substring(0, idx).trim().takeLast(60).trim()
                    val after = plain.substring(idx + marker.length).trim().take(40).trim()
                    val ctx = listOf(before, "___", after).filter { it.isNotBlank() }.joinToString(" ")
                    if (ctx.isNotBlank()) return ctx
                }
            }
            return "Поле $fallbackIndex"
        }

        private fun splitHtmlAroundElementTags(html: String): List<Pair<String, String?>> {
            val tagRegex = Regex("""<element-[a-z0-9-]+\b([^>]*)(?:/>|>(?:[\s\S]*?</element-[a-z0-9-]+>))""", RegexOption.IGNORE_CASE)
            val result = mutableListOf<Pair<String, String?>>()
            var cursor = 0
            tagRegex.findAll(html).forEach { m ->
                val before = html.substring(cursor, m.range.first)
                val guid = ATTR_GUID_REGEX.find(m.groupValues[1])?.groupValues?.getOrNull(1)?.trim()
                result += before to guid
                cursor = m.range.last + 1
            }
            if (cursor < html.length) {
                result += html.substring(cursor) to null
            }
            return result
        }

        private fun stripCustomElementTags(html: String): String =
            html.replace(
                Regex("""<element-[a-z0-9-]+\b[^>]*>(?:[\s\S]*?</element-[a-z0-9-]+>)?""", RegexOption.IGNORE_CASE),
                " ",
            )

        private fun resolveImagesInText(html: String, resolveImageUrl: (String) -> String?): String {
            if (html.isBlank()) return html
            return OBJECT_IMG_REGEX.replace(html) { m ->
                val guid = ATTR_GUID_REGEX.find(m.groupValues[1])?.groupValues?.getOrNull(1)?.trim().orEmpty()
                val url = if (guid.isNotBlank()) resolveImageUrl(guid) else null
                if (!url.isNullOrBlank()) """<img src="$url"/>""" else ""
            }
        }

        internal fun appendHtmlBlocks(
            html: String,
            target: JSONArray,
            resolveImageUrl: (String) -> String?,
        ) {
            if (html.isBlank()) return
            // Извлекаем аудио/медиа-объекты БЦОК (<object-audio guid="..."/> и <audio/source src="..."/>)
            val seenAudioUrls = LinkedHashSet<String>()
            OBJECT_AUDIO_REGEX.findAll(html).forEach { m ->
                val guid = ATTR_GUID_REGEX.find(m.groupValues[1])?.groupValues?.getOrNull(1)?.trim().orEmpty()
                val resolved = if (guid.isNotBlank()) resolveImageUrl(guid) else null
                if (!resolved.isNullOrBlank() && seenAudioUrls.add(resolved)) {
                    target.put(
                        JSONObject()
                            .put("type", "content/atomic")
                            .put("atomic_type", "audio")
                            .put("url", resolved)
                            .put("description", "Аудио БЦОК"),
                    )
                }
            }
            AUDIO_SRC_REGEX.findAll(html).forEach { m ->
                val mediaUrl = m.groupValues[1].trim()
                if ((mediaUrl.startsWith("http://") || mediaUrl.startsWith("https://")) && seenAudioUrls.add(mediaUrl)) {
                    target.put(
                        JSONObject()
                            .put("type", "content/atomic")
                            .put("atomic_type", "audio")
                            .put("url", mediaUrl)
                            .put("description", "Аудиозапись задания"),
                    )
                }
            }
            val expanded = resolveImagesInText(html, resolveImageUrl)
            var cursor = 0
            IMG_SRC_REGEX.findAll(expanded).forEach { m ->
                val before = htmlToReadableText(expanded.substring(cursor, m.range.first))
                if (before.isNotBlank()) {
                    target.put(JSONObject().put("type", "content/text").put("text", before))
                }
                val imgUrl = m.groupValues[1].trim()
                if (imgUrl.startsWith("http://") || imgUrl.startsWith("https://")) {
                    target.put(
                        JSONObject()
                            .put("type", "content/atomic")
                            .put("atomic_type", "image")
                            .put("url", imgUrl)
                            .put("description", ""),
                    )
                }
                cursor = m.range.last + 1
            }
            val tail = htmlToReadableText(expanded.substring(cursor))
            if (tail.isNotBlank()) {
                target.put(JSONObject().put("type", "content/text").put("text", tail))
            }
        }

        internal fun htmlToReadableText(html: String): String {
            if (html.isBlank()) return ""
            var text = html
                .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
                .replace(Regex("</(p|div|li|tr|h[1-6])>", RegexOption.IGNORE_CASE), "\n")
                .replace(Regex("<(li)\\b[^>]*>", RegexOption.IGNORE_CASE), "• ")
                .replace(Regex("<[^>]+>"), " ")
            text = decodeBasicHtmlEntities(text)
            return text
                .lines()
                .map { it.replace(Regex("[ \\t\\u00A0]+"), " ").trim() }
                .filter { it.isNotBlank() }
                .joinToString("\n")
                .trim()
        }

        private fun decodeBasicHtmlEntities(s: String): String = s
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&mdash;", "—")
            .replace("&ndash;", "–")
            .replace("&laquo;", "«")
            .replace("&raquo;", "»")
            .replace("&minus;", "−")
            .replace("&times;", "×")

        private fun extractSingleInputText(answerJson: JSONObject): String {
            val s = answerJson.optString("string").trim()
            if (s.isNotBlank()) return s
            val num = answerJson.optString("number").trim()
            if (num.isNotBlank()) return num
            val arr = answerJson.optJSONArray("string")
            if (arr != null && arr.length() > 0) return arr.optString(0).trim()
            return ""
        }
    }
}
