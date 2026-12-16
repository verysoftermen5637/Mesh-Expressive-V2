package ru.mesh.expressive.feature.cdz

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import ru.mesh.expressive.data.local.SessionManager
import ru.mesh.expressive.data.repository.CdzApkproClient
import ru.mesh.expressive.data.repository.CdzApkproWebOnlyException
import ru.mesh.expressive.data.repository.CdzFizikonClient
import ru.mesh.expressive.data.repository.CdzGosuslugiAuthRequiredException
import ru.mesh.expressive.data.repository.CdzSolveClient
import ru.mesh.expressive.data.repository.CdzSolveException

enum class CdzPhase { Loading, Choice, Game }

data class CdzSolveResult(val score: Int, val max: Int)

/** Завершённая попытка для списка истории. */
data class CdzHistoryEntry(
    val attemptId: Long,
    val number: Int,
    val startedAt: String,
    val completedAt: String,
    val score: Double,
    val maxScore: Double,
)

/**
 * Состояние нативного прохождения ЦДЗ (порт MESHFOSS `CdzNativeViewModel`).
 *
 * Сеть, черновики и навигация по заданиям живут здесь; Compose-экран только
 * рисует состояние и вызывает команды. Попытка создаётся только явным
 * действием пользователя («Начать»/«Продолжить»), автостарта нет.
 */
class CdzSolveViewModel(
    private val app: Application,
    private val sessionManager: SessionManager,
    private val startUrl: String,
) : ViewModel() {

    var phase by mutableStateOf(CdzPhase.Loading)
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var message by mutableStateOf<String?>(null)
        private set

    var attemptCount by mutableIntStateOf(0)
        private set
    var lastAttemptId by mutableStateOf<String?>(null)
        private set

    var historyVisible by mutableStateOf(false)
        private set
    var historyLoading by mutableStateOf(false)
        private set
    var historyAttempts by mutableStateOf<List<CdzHistoryEntry>>(emptyList())
        private set
    var historyError by mutableStateOf<String?>(null)
        private set

    var tasks by mutableStateOf<List<CdzTask>>(emptyList())
        private set
    var attemptId by mutableLongStateOf(0L)
        private set
    var current by mutableIntStateOf(0)
        private set

    var saved by mutableStateOf<Set<Long>>(emptySet())
        private set
    var draft by mutableStateOf<Map<Long, JSONObject>>(emptyMap())
        private set

    var result by mutableStateOf<CdzSolveResult?>(null)
        private set

    var authLoginUrl by mutableStateOf<String?>(null)
        private set
    var webFallbackUrl by mutableStateOf<String?>(null)
        private set
    var autoOpenWebUrl by mutableStateOf<String?>(null)
        private set

    fun consumeAutoOpenWebUrl() {
        autoOpenWebUrl = null
    }

    private var client: CdzSolveClient? = null
    private var fizikonClient: CdzFizikonClient? = null
    private var apkproClient: CdzApkproClient? = null
    private var challenge = ""
    private var attemptStartedAt = ""
    private val prefs = app.getSharedPreferences("cdz_drafts", Context.MODE_PRIVATE)
    private val maxPrefillAttempts = 10

    val total: Int get() = tasks.size
    val challengeCode: String get() = challenge
    val currentTask: CdzTask? get() = tasks.getOrNull(current)
    val currentAnswer: JSONObject get() = currentTask?.let { answerOf(it.id) } ?: JSONObject()
    val solvedCount: Int get() = tasks.count { isDone(it.id) }
    val hasUnsaved: Boolean get() = tasks.any { isAnswered(it.id) && it.id !in saved }

    init {
        openChallenge()
    }

    fun answerOf(taskId: Long): JSONObject = draft[taskId] ?: JSONObject()
    fun isAnswered(taskId: Long): Boolean = hasAnswer(answerOf(taskId))
    fun isSaved(taskId: Long): Boolean = taskId in saved
    fun isDone(taskId: Long): Boolean = isSaved(taskId) && isAnswered(taskId)

    fun openChallenge() {
        phase = CdzPhase.Loading
        error = null
        authLoginUrl = null
        webFallbackUrl = null
        autoOpenWebUrl = null
        viewModelScope.launch {
            busy = true
            try {
                val derivedPage = CdzSolveClient.derivePageUrl(startUrl)
                val effectiveUrl = derivedPage ?: startUrl
                val lowEffective = effectiveUrl.lowercase(java.util.Locale.ROOT)
                val isDirectExternalWebPlayer =
                    lowEffective.contains("uchi.ru/tsok") ||
                        lowEffective.contains("/01math") ||
                        lowEffective.contains("skysmart.ru") ||
                        lowEffective.contains("yaklass.ru") ||
                        lowEffective.contains("foxford.ru") ||
                        lowEffective.contains("lecta.rosuchebnik.ru") ||
                        lowEffective.contains("resh.edu.ru") ||
                        lowEffective.contains("prosv.ru") ||
                        lowEffective.contains("olymponline.ru")
                if (isDirectExternalWebPlayer) {
                    webFallbackUrl = effectiveUrl
                    autoOpenWebUrl = effectiveUrl
                    return@launch
                }
                val derivedChallenge = CdzSolveClient.challengeOf(startUrl)
                    ?: derivedPage?.let { CdzSolveClient.challengeOf(it) }
                if (derivedChallenge == null && CdzFizikonClient.isFizikonUrl(startUrl)) {
                    val fiz = CdzFizikonClient.open(app, sessionManager, startUrl)
                    fizikonClient = fiz
                    apkproClient = null
                    client = null
                    challenge = "fizikon_${fiz.sessionId}"
                    attemptId = fiz.sessionId
                    tasks = fiz.tasks
                    current = 0
                    restoreDraft()
                    phase = CdzPhase.Game
                    return@launch
                }
                if (derivedChallenge == null && CdzApkproClient.isApkproOrEduContentUrl(startUrl)) {
                    val apk = CdzApkproClient.open(app, sessionManager, startUrl)
                    apkproClient = apk
                    fizikonClient = null
                    client = null
                    challenge = "apkpro_${apk.workId}"
                    attemptId = apk.workId
                    tasks = apk.tasks
                    current = 0
                    restoreDraft()
                    phase = CdzPhase.Game
                    return@launch
                }
                val created = CdzSolveClient.create(app, sessionManager, startUrl)
                val id = CdzSolveClient.challengeOf(created.pageUrl)
                    ?: throw CdzSolveException("В ссылке запуска нет задания ЦДЗ.")
                fizikonClient = null
                apkproClient = null
                challenge = id
                client = created
                created.ensureSession()
                loadAttempts()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (authReq: CdzGosuslugiAuthRequiredException) {
                authLoginUrl = authReq.loginUrl
                error = authReq.message ?: "Войдите через Госуслуги для запуска ЦДЗ."
            } catch (webOnly: CdzApkproWebOnlyException) {
                webFallbackUrl = webOnly.externalUrl
                autoOpenWebUrl = webOnly.externalUrl
                error = webOnly.message ?: "Откройте это задание во встроенном браузере."
            } catch (failure: Exception) {
                error = failure.message ?: "Не удалось открыть ЦДЗ нативно."
            } finally {
                busy = false
            }
        }
    }

    private suspend fun loadAttempts() {
        val api = client ?: return
        // Сетевой слой — Gson; модель ЦДЗ исторически на org.json, поэтому
        // на границе явно переводим ответ в JSONObject.
        val info = JSONObject(api.challengeInfo(challenge).toString())
        attemptCount = maxOf(info.optInt("number_of_attempt", 0), readLocalAttempts().size)
        lastAttemptId = info.optString("last_attempt_id")
            .takeIf { it.isNotBlank() && it != "null" }
        phase = CdzPhase.Choice
    }

    /** Старт и продолжение — один серверный вызов, только по кнопке. */
    fun beginAttempt() {
        if (busy) return
        val api = client ?: return
        error = null
        viewModelScope.launch {
            busy = true
            try {
                val attempt = JSONObject(api.startAttempt(challenge).toString())
                attemptId = attempt.optLong("challenge_attempt_id")
                attemptStartedAt = attempt.optString("challenge_attempt_started_at")
                val parsed = parseTasks(attempt)
                if (parsed.isEmpty()) throw CdzSolveException("В попытке нет заданий.")
                tasks = parsed
                current = 0
                restoreDraft()
                phase = CdzPhase.Game
                val startedAttemptId = attemptId
                viewModelScope.launch { prefillFromPreviousAttempts(parsed, startedAttemptId) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val msg = failure.message ?: "Не удалось начать попытку."
                val shouldFallbackToWeb = msg.contains("HTTP 500") ||
                    msg.contains("HTTP 401") ||
                    msg.contains("HTTP 403") ||
                    msg.contains("HTTP 404") ||
                    msg.contains("HTTP 502") ||
                    msg.contains("HTTP 503")
                if (shouldFallbackToWeb) {
                    webFallbackUrl = startUrl
                    autoOpenWebUrl = startUrl
                }
                message = msg
            } finally {
                busy = false
            }
        }
    }

    fun selectTask(index: Int) {
        if (index in tasks.indices) current = index
    }

    /**
     * Черновик хранится только в приложении: на сервер уходит лишь
     * [saveCurrent]. Пустой ответ удаляет задание из черновика.
     */
    fun updateAnswer(taskId: Long, answer: JSONObject) {
        draft = if (!hasAnswer(answer)) {
            draft - taskId
        } else {
            draft + (taskId to answer)
        }
        if (taskId in saved) saved = saved - taskId
        persistDraft()
    }

    private fun hasActiveClient(): Boolean =
        client != null || fizikonClient != null || apkproClient != null

    private suspend fun dispatchSaveAnswer(taskId: Long, answerJson: JSONObject) {
        val apk = apkproClient
        if (apk != null) {
            apk.sendAnswer(taskId, answerJson)
            return
        }
        val fiz = fizikonClient
        if (fiz != null) {
            fiz.sendAnswer(taskId, answerJson)
            return
        }
        client!!.sendAnswer(
            taskId,
            attemptId,
            JsonParser.parseString(answerJson.toString()).asJsonObject,
        )
    }

    fun saveCurrent() {
        val task = currentTask ?: return
        if (!isAnswered(task.id)) {
            message = "Выберите ответ или введите текст"
            return
        }
        if (busy) return
        if (!hasActiveClient()) return
        val answer = answerOf(task.id)
        viewModelScope.launch {
            busy = true
            try {
                dispatchSaveAnswer(task.id, answer)
                saved = saved + task.id
                persistDraft()
                message = "Ответ сохранён на сервере"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                message = failure.message ?: "Не удалось сохранить ответ."
            } finally {
                busy = false
            }
        }
    }

    suspend fun applyAndSaveAiScriptAnswers(rawScript: String): CdzAiBatchSaveReport {
        if (!hasActiveClient()) {
            return CdzAiBatchSaveReport(
                savedCount = 0,
                totalAttempted = 0,
                warnings = emptyList(),
                fatalError = "Клиент ЦДЗ ещё не инициализирован.",
            )
        }
        if (phase != CdzPhase.Game || attemptId <= 0L || tasks.isEmpty()) {
            return CdzAiBatchSaveReport(
                savedCount = 0,
                totalAttempted = 0,
                warnings = emptyList(),
                fatalError = "Сначала начните или откройте попытку.",
            )
        }
        if (busy) {
            return CdzAiBatchSaveReport(
                savedCount = 0,
                totalAttempted = 0,
                warnings = emptyList(),
                fatalError = "Дождитесь завершения текущего запроса.",
            )
        }

        val parsed = parseAiScriptResponse(rawScript, tasks)
        if (parsed.error != null) {
            return CdzAiBatchSaveReport(
                savedCount = 0,
                totalAttempted = parsed.totalInScript,
                warnings = parsed.warnings,
                fatalError = parsed.error,
            )
        }

        val warnings = parsed.warnings.toMutableList()
        val updatedDraft = draft.toMutableMap()
        val updatedSaved = saved.toMutableSet()
        var savedCount = 0
        val taskNumberById = tasks.mapIndexed { idx, task -> task.id to (idx + 1) }.toMap()

        busy = true
        try {
            parsed.answersByTaskId.forEach { (taskId, answerJson) ->
                updatedDraft[taskId] = answerJson
                try {
                    dispatchSaveAnswer(taskId, answerJson)
                    updatedSaved += taskId
                    savedCount++
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    updatedSaved -= taskId
                    val num = taskNumberById[taskId] ?: taskId
                    warnings += "Задание $num: не удалось сохранить (${failure.message ?: "ошибка сети"})"
                }
            }
            draft = updatedDraft
            saved = updatedSaved
            persistDraft()
        } finally {
            busy = false
        }

        return CdzAiBatchSaveReport(
            savedCount = savedCount,
            totalAttempted = parsed.answersByTaskId.size,
            warnings = warnings,
        )
    }

    fun showHistory() {
        historyVisible = true
        if (historyLoading) return
        val api = client ?: return
        historyLoading = true
        historyError = null
        historyAttempts = historyEntriesFor(readLocalAttempts())
        viewModelScope.launch {
            try {
                val history = JSONObject(api.attemptHistory(challenge).toString())
                val apiAttempts = history.optJSONArray("attempts")
                val remote = mutableListOf<JSONObject>()
                if (apiAttempts != null) {
                    for (i in 0 until apiAttempts.length()) {
                        apiAttempts.optJSONObject(i)?.let { remote += it }
                    }
                }
                val merged = mergeAttempts(remote)
                writeLocalAttempts(merged)
                historyAttempts = historyEntriesFor(merged)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val local = readLocalAttempts()
                if (local.isEmpty()) {
                    historyError = failure.message ?: "Не удалось загрузить историю."
                } else {
                    historyAttempts = historyEntriesFor(local)
                }
            } finally {
                historyLoading = false
            }
        }
    }

    fun dismissHistory() {
        historyVisible = false
    }

    fun finishAttempt() {
        if (busy) return
        val api = client
        val fiz = fizikonClient
        val apk = apkproClient
        if (api == null && fiz == null && apk == null) return
        viewModelScope.launch {
            busy = true
            try {
                if (apk != null) {
                    val summary = apk.completeAttempt()
                    val valid = summary.optInt("validAnswers", -1)
                    val invalid = summary.optInt("inValidAnswers", -1)
                    val skipped = summary.optInt("noAnswers", 0)
                    val total = if (valid >= 0 && invalid >= 0) valid + invalid + skipped else tasks.size
                    result = CdzSolveResult(
                        score = valid,
                        max = total.coerceAtLeast(1),
                    )
                    return@launch
                }
                if (fiz != null) {
                    val summary = fiz.completeAttempt()
                    result = CdzSolveResult(
                        score = summary.optInt("raw", -1),
                        max = summary.optInt("max", -1),
                    )
                    return@launch
                }
                api!!.completeAttempt(challenge)
                // Локальная история не должна терять только что завершённую
                // попытку: серверный список обновляется с задержкой.
                storeLocalAttempt(
                    JSONObject()
                        .put("attempt_id", attemptId)
                        .put("attempt_num", readLocalAttempts().size + 1)
                        .put("start_attempt", attemptStartedAt)
                        .put("complete_attempt", "")
                        .put("got_score", -1)
                        .put("max_score", -1)
                )
                attemptCount = maxOf(attemptCount, readLocalAttempts().size)
                lastAttemptId = null
                val raw = try {
                    JSONObject(api.attemptResult(challenge, attemptId).toString())
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    JSONObject()
                }
                val info = raw.optJSONObject("attempt_info")
                if (info != null) storeLocalAttempt(info)
                val score = info?.optInt("got_score", -1) ?: -1
                val max = info?.optInt("max_score", -1) ?: -1
                result = CdzSolveResult(score = score, max = max)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                message = failure.message ?: "Не удалось завершить попытку."
            } finally {
                busy = false
            }
        }
    }

    fun dismissResult() {
        result = null
    }

    fun consumeMessage() {
        message = null
    }

    /**
     * Ищет верные ответы в завершённых попытках и подставляет их только в
     * пустые черновики. Ничего не отправляет на сервер.
     */
    private suspend fun prefillFromPreviousAttempts(parsed: List<CdzTask>, targetAttemptId: Long) {
        val api = client ?: return
        if (attemptId != targetAttemptId) return
        if (lastAttemptId == targetAttemptId.toString()) return
        if (attemptCount <= 0 && readLocalAttempts().isEmpty()) return

        val ids = linkedSetOf<Long>()
        readLocalAttempts().asReversed().forEach { item ->
            attemptIdOf(item).takeIf { it > 0L }?.let(ids::add)
        }
        lastAttemptId?.toLongOrNull()?.takeIf { it > 0L }?.let(ids::add)
        val history = try {
            JSONObject(api.attemptHistory(challenge).toString())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        history?.optJSONArray("attempts")?.let { attempts ->
            for (index in 0 until attempts.length()) {
                attempts.optJSONObject(index)?.let { item ->
                    attemptIdOf(item).takeIf { it > 0L }?.let(ids::add)
                }
            }
        }
        ids.remove(targetAttemptId)
        if (ids.isEmpty()) return

        val previous = mutableListOf<CdzResultTask>()
        for (id in ids.sortedDescending().take(maxPrefillAttempts)) {
            val raw = try {
                api.attemptResult(challenge, id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                continue
            }
            previous += parseResultTasks(JSONObject(raw.toString()))
            val pending = parsed.count { task ->
                task.serverAnswer == null && task.id !in saved &&
                    !hasAnswer(draft[task.id] ?: JSONObject())
            }
            if (pending == 0) break
            if (prefillAnswers(parsed, previous, draft, saved).size >= pending) break
        }

        val prefills = prefillAnswers(parsed, previous, draft, saved)
        if (prefills.isEmpty()) return
        if (attemptId != targetAttemptId) return
        val updated = draft.toMutableMap()
        var applied = 0
        prefills.forEach { (taskId, answer) ->
            if (taskId !in saved && !hasAnswer(updated[taskId] ?: JSONObject())) {
                updated[taskId] = answer
                applied++
            }
        }
        if (applied == 0) return
        draft = updated
        persistDraft()
        message = "Ответы из прошлой попытки подставлены. Проверьте и сохраните."
    }

    private fun scopeKey(): String = sessionManager.personId.toString()

    private fun historyKey(): String = "cdz_history_${scopeKey()}_$challenge"

    private fun attemptIdOf(item: JSONObject): Long = item.optLong("attempt_id", 0L)

    private fun readLocalAttempts(): List<JSONObject> {
        val raw = prefs.getString(historyKey(), null).orEmpty()
        val array = runCatching { JSONArray(raw) }.getOrDefault(JSONArray())
        return (0 until array.length()).mapNotNull { array.optJSONObject(it) }
    }

    private fun writeLocalAttempts(attempts: List<JSONObject>) {
        val array = JSONArray()
        attempts.forEach { array.put(it) }
        prefs.edit().putString(historyKey(), array.toString()).apply()
    }

    private fun storeLocalAttempt(info: JSONObject) {
        val id = attemptIdOf(info)
        if (id <= 0L) return
        val attempts = readLocalAttempts().toMutableList()
        val index = attempts.indexOfFirst { attemptIdOf(it) == id }
        if (index >= 0) attempts[index] = info else attempts += info
        writeLocalAttempts(attempts)
    }

    private fun mergeAttempts(remote: List<JSONObject>): List<JSONObject> {
        val merged = mutableListOf<JSONObject>()
        val seen = mutableSetOf<Long>()
        remote.forEach { item ->
            val id = attemptIdOf(item)
            if (id == 0L || seen.add(id)) merged += item
        }
        readLocalAttempts().forEach { item ->
            val id = attemptIdOf(item)
            if (id == 0L || seen.add(id)) merged += item
        }
        return merged
    }

    private fun historyEntriesFor(attempts: List<JSONObject>): List<CdzHistoryEntry> =
        attempts.mapNotNull { item ->
            val id = attemptIdOf(item)
            if (id <= 0L) return@mapNotNull null
            CdzHistoryEntry(
                attemptId = id,
                number = item.optInt("attempt_num", 0),
                startedAt = item.optString("start_attempt"),
                completedAt = item.optString("complete_attempt"),
                score = item.optDouble("got_score", -1.0),
                maxScore = item.optDouble("max_score", -1.0),
            )
        }

    private fun draftKey(): String =
        "cdz_draft_${scopeKey()}_${challenge}_$attemptId"

    private fun restoreDraft() {
        val raw = prefs.getString(draftKey(), null)
        val local = runCatching { JSONObject(raw.orEmpty()) }.getOrDefault(JSONObject())
        val localSaved = prefs.getString("${draftKey()}_saved", null)
            .orEmpty()
            .split(',')
            .mapNotNull { it.toLongOrNull() }
            .toSet()

        val answers = LinkedHashMap<Long, JSONObject>()
        val savedIds = linkedSetOf<Long>()
        tasks.forEach { task ->
            val localAnswer = local.optJSONObject(task.id.toString())
            when {
                localAnswer != null -> {
                    answers[task.id] = localAnswer
                    if (task.id in localSaved) savedIds += task.id
                }
                task.serverAnswer != null -> {
                    answers[task.id] = task.serverAnswer
                    savedIds += task.id
                }
            }
        }
        draft = answers
        saved = savedIds
    }

    private fun persistDraft() {
        val json = JSONObject()
        draft.forEach { (taskId, answer) -> json.put(taskId.toString(), answer) }
        prefs.edit()
            .putString(draftKey(), json.toString())
            .putString("${draftKey()}_saved", saved.joinToString(","))
            .apply()
    }

    class Factory(
        private val app: Application,
        private val sessionManager: SessionManager,
        private val url: String,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(CdzSolveViewModel::class.java))
            return CdzSolveViewModel(app, sessionManager, url) as T
        }
    }
}

data class CdzAiBatchSaveReport(
    val savedCount: Int,
    val totalAttempted: Int,
    val warnings: List<String>,
    val fatalError: String? = null,
)