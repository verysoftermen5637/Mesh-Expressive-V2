package ru.mesh.expressive.feature.mo

import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import ru.mesh.expressive.data.local.SessionManager
import ru.mesh.expressive.data.model.HomeworkItem
import ru.mesh.expressive.data.remote.RegionConfig
import ru.mesh.expressive.data.repository.DESKTOP_WEBVIEW_UA
import ru.mesh.expressive.data.repository.buildGosuslugiOAuthLoginUrl
import ru.mesh.expressive.ui.viewmodel.MainTab
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.ceil

/**
 * Единые правила фильтрации разделов для Московской области (rgn = 50)
 * и остальных регионов: скрывает чисто московские и колледжные функции
 * там, где они не поддерживаются.
 */
object MoRegionFeatures {

    private val MOSCOW_ONLY_TABS: Set<MainTab> = setOf(
        MainTab.MEALS,
        MainTab.MOSKVENOK,
        MainTab.GIFTS,
        MainTab.SOFT_SKILLS,
        MainTab.WORKBOOK,
    )

    private val COLLEGE_ONLY_TABS: Set<MainTab> = setOf(
        MainTab.GRADEBOOK,
        MainTab.STUDENT_CARD,
    )

    fun isTabAllowedForRegion(tab: MainTab, region: RegionConfig): Boolean {
        if (!region.isCollege && tab in COLLEGE_ONLY_TABS) return false
        if (region.isRegionalFgisMesh || region.isGosuslugiProvider) {
            if (tab in MOSCOW_ONLY_TABS) return false
        }
        if (region.isGosuslugiProvider) {
            if (tab == MainTab.CIRCLES || tab == MainTab.EVENTS_FEED) return false
        }
        return true
    }

    fun classifyMoCdzProvider(url: String?): String {
        val low = url.orEmpty().lowercase(Locale.ROOT)
        return when {
            low.isBlank() -> "ЦДЗ"
            low.contains("01math") -> "Цифровой учитель (01math)"
            low.contains("academy-content.apkpro.ru") -> "БЦОК"
            low.contains("uchi.ru") -> "Учи.ру"
            low.contains("olymponline.ru") -> "Олимпиады Взлёт"
            low.contains("courses.olympmo.ru") || low.contains("olympmo.ru") -> "Курсы Взлёт"
            low.contains("gosuslugi.ru/edu-content") || low.contains("gosuslugi.ru/myschool") -> "Госуслуги ЦОК"
            low.contains("physicon") || low.contains("fizikon") || low.contains("oblakoz.ru") -> "Облако знаний"
            low.contains("yaklass.ru") -> "ЯКласс"
            low.contains("foxford.ru") -> "Фоксфорд"
            low.contains("skysmart.ru") -> "Skysmart"
            low.contains("resh.edu.ru") -> "РЭШ"
            low.contains("education.yandex.ru") -> "Яндекс Учебник"
            low.contains("mob-edu.ru") -> "МЭО"
            low.contains("prosv.ru") || low.contains("lecta.ru") -> "Просвещение"
            low.contains("uchebnik.mos.ru") -> "МЭШ ЦДЗ"
            low.contains("authedu.mosreg.ru") -> "Моя школа МО"
            else -> "Внешний ЦОК"
        }
    }

    /**
     * Рассчитывает, сколько оценок [gradeValue] подряд нужно получить, чтобы
     * поднять средний балл [currentAvg] (по [currentCount] оценкам) до [targetAvg].
     * Возвращает 0, если цель уже достигнута, или -1, если цель недостижима.
     */
    fun calculateGradesNeeded(
        currentAvg: Double,
        currentCount: Int,
        targetAvg: Double,
        gradeValue: Int = 5,
    ): Int {
        if (currentCount <= 0 || currentAvg < 0.0 || targetAvg <= 0.0) return -1
        if (currentAvg >= targetAvg) return 0
        val denom = gradeValue.toDouble() - targetAvg
        if (denom <= 0.0001) return -1
        val numerator = (targetAvg - currentAvg) * currentCount.toDouble()
        return ceil(numerator / denom).toInt().coerceAtLeast(1)
    }

    fun buildTomorrowDigestText(
        homeworks: List<HomeworkItem>,
        targetDate: LocalDate = LocalDate.now().plusDays(1),
    ): String {
        val iso = targetDate.format(DateTimeFormatter.ISO_LOCAL_DATE)
        val pretty = targetDate.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))
        val filtered = homeworks.filter { hw ->
            val d = hw.dueDate.ifBlank { hw.date }.take(10)
            d == iso
        }
        val list = if (filtered.isNotEmpty()) filtered else homeworks.filter { !it.isDone }.take(12)
        if (list.isEmpty()) {
            return "На $pretty невыполненных заданий нет."
        }
        val header = if (filtered.isNotEmpty()) {
            "Домашние задания на $pretty (${filtered.size} шт.):"
        } else {
            "Актуальные невыполненные ДЗ (${list.size} шт.):"
        }
        return buildString {
            appendLine(header)
            appendLine()
            list.forEachIndexed { idx, hw ->
                val doneMark = if (hw.isDone) "[✓]" else "[ ]"
                val cdzBadge = if (hw.hasDigitalTest || !hw.digitalTestUrl.isNullOrBlank()) {
                    " [${classifyMoCdzProvider(hw.digitalTestUrl)}]"
                } else {
                    ""
                }
                appendLine("${idx + 1}. $doneMark ${hw.subject}$cdzBadge")
                val desc = hw.description.replace(Regex("\\s+"), " ").trim()
                if (desc.isNotBlank()) {
                    appendLine("   $desc")
                }
            }
        }.trim()
    }
}

data class MoPortalLink(
    val title: String,
    val subtitle: String,
    val url: String,
    val badge: String,
)

data class MoSessionHealth(
    val hasMosregToken: Boolean,
    val hasGosuslugiCookies: Boolean,
    val hasApkproCookies: Boolean,
    val hasGeminiCookies: Boolean = false,
    val regionName: String,
)

data class MoServerCheckResult(
    val name: String,
    val host: String,
    val ok: Boolean,
    val httpCode: Int,
    val latencyMs: Long,
)

data class SavedPdfEntry(
    val file: File,
    val name: String,
    val sizeKb: Long,
    val modifiedAt: Long,
    val shareUri: Uri,
)

data class MoQuickNote(
    val id: String,
    val text: String,
    val done: Boolean = false,
)

object MoHubDataProvider {
    private val diagClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .build()
    }

    val portals: List<MoPortalLink> = listOf(
        MoPortalLink(
            title = "Олимпиады «Взлёт»",
            subtitle = "Подмосковная олимпиада и ВсОШ онлайн + копия заданий в PDF/ИИ",
            url = "https://mo.olymponline.ru/",
            badge = "Взлёт",
        ),
        MoPortalLink(
            title = "Курсы и программы «Взлёт»",
            subtitle = "Личный кабинет ОЦ «Взлёт» МО (вход через «Моя школа»)",
            url = "https://courses.olympmo.ru/",
            badge = "ОЦ МО",
        ),
        MoPortalLink(
            title = "Библиотека ЦОК (БЦОК)",
            subtitle = "Уроки и тесты academy-content.apkpro.ru с экспортом в PDF",
            url = "https://academy-content.apkpro.ru/",
            badge = "БЦОК",
        ),
        MoPortalLink(
            title = "Учи.ру (ЦОК)",
            subtitle = "Карточки и задания Учи.ру с автосбором всех страниц в 1 PDF",
            url = "https://uchi.ru/",
            badge = "ЦОК",
        ),
        MoPortalLink(
            title = "Портал «Моя школа» МО",
            subtitle = "Веб-версия электронного дневника Московской области",
            url = "https://myschool.mosreg.ru/",
            badge = "МО",
        ),
        MoPortalLink(
            title = "Вход через Госуслуги (ЕСИА)",
            subtitle = "Обновить сессию .gosuslugi.ru для мгновенного запуска ЦДЗ МО",
            url = buildGosuslugiOAuthLoginUrl("https://www.gosuslugi.ru/edu-content/"),
            badge = "ЕСИА",
        ),
    )

    private val diagnosticTargets: List<Pair<String, String>> = listOf(
        "Моя школа МО (API)" to "https://authedu.mosreg.ru/",
        "Дневник МО (Веб)" to "https://myschool.mosreg.ru/",
        "Госуслуги ЦОК" to "https://www.gosuslugi.ru/edu-content/",
        "БЦОК (АПКПРО)" to "https://academy-content.apkpro.ru/",
        "TestingPlayer БЦОК" to "https://api-testing.academy-content.apkpro.ru/",
        "Олимпиады Взлёт" to "https://mo.olymponline.ru/",
        "Учи.ру (ЦОК)" to "https://uchi.ru/",
    )

    fun inspectSessionHealth(sessionManager: SessionManager): MoSessionHealth {
        val hasToken = !sessionManager.authToken.isNullOrBlank()
        val gosu = runCatching {
            CookieManager.getInstance().getCookie("https://www.gosuslugi.ru").orEmpty()
        }.getOrDefault("")
        val apk = runCatching {
            CookieManager.getInstance().getCookie("https://academy-content.apkpro.ru").orEmpty()
        }.getOrDefault("")
        val regionName = runCatching { sessionManager.getActiveRegion().name }.getOrDefault("Московская область")
        return MoSessionHealth(
            hasMosregToken = hasToken,
            hasGosuslugiCookies = gosu.isNotBlank(),
            hasApkproCookies = apk.isNotBlank(),
            hasGeminiCookies = ru.mesh.expressive.feature.cdz.hasGeminiWebSessionCookies(),
            regionName = regionName,
        )
    }

    suspend fun runDiagnostics(): List<MoServerCheckResult> = withContext(Dispatchers.IO) {
        diagnosticTargets.map { (label, url) ->
            val host = url.removePrefix("https://").substringBefore('/')
            val started = System.currentTimeMillis()
            try {
                val req = Request.Builder()
                    .url(url)
                    .head()
                    .header("User-Agent", DESKTOP_WEBVIEW_UA)
                    .build()
                diagClient.newCall(req).execute().use { resp ->
                    val elapsed = (System.currentTimeMillis() - started).coerceAtLeast(1L)
                    val ok = resp.code in 200..499
                    MoServerCheckResult(label, host, ok, resp.code, elapsed)
                }
            } catch (_: Exception) {
                val elapsed = (System.currentTimeMillis() - started).coerceAtLeast(1L)
                MoServerCheckResult(label, host, false, 0, elapsed)
            }
        }
    }

    fun listSavedCdzPdfs(context: Context): List<SavedPdfEntry> {
        val dir = File(context.cacheDir, "cdz_pdf")
        if (!dir.exists()) return emptyList()
        return dir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".pdf", ignoreCase = true) }
            ?.sortedByDescending { it.lastModified() }
            ?.mapNotNull { file ->
                val uri = runCatching {
                    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                }.getOrNull() ?: return@mapNotNull null
                SavedPdfEntry(
                    file = file,
                    name = file.name,
                    sizeKb = (file.length() / 1024L).coerceAtLeast(1L),
                    modifiedAt = file.lastModified(),
                    shareUri = uri,
                )
            }
            .orEmpty()
    }

    private const val NOTES_PREFS = "mo_hub_quick_notes"
    private const val NOTES_KEY = "notes_json"

    fun loadQuickNotes(context: Context): List<MoQuickNote> {
        val raw = context.getSharedPreferences(NOTES_PREFS, Context.MODE_PRIVATE)
            .getString(NOTES_KEY, null)
            .orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = org.json.JSONArray(raw)
            (0 until arr.length()).mapNotNull { idx ->
                val obj = arr.optJSONObject(idx) ?: return@mapNotNull null
                val id = obj.optString("id").trim()
                val text = obj.optString("text").trim()
                if (id.isBlank() || text.isBlank()) null
                else MoQuickNote(id = id, text = text, done = obj.optBoolean("done", false))
            }
        }.getOrDefault(emptyList())
    }

    fun saveQuickNotes(context: Context, notes: List<MoQuickNote>) {
        val arr = org.json.JSONArray()
        notes.forEach { n ->
            arr.put(
                org.json.JSONObject()
                    .put("id", n.id)
                    .put("text", n.text)
                    .put("done", n.done),
            )
        }
        context.getSharedPreferences(NOTES_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(NOTES_KEY, arr.toString())
            .apply()
    }
}
