package ru.mesh.expressive.data.repository

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.mesh.expressive.feature.cdz.answerType
import ru.mesh.expressive.feature.cdz.selectedOptionIds
import java.util.Base64

class CdzApkproClientTest {

    @Test
    fun `isApkproOrEduContentUrl detects MO launch, gosuslugi, apkpro, and wrapped activity_url`() {
        assertTrue(
            CdzApkproClient.isApkproOrEduContentUrl(
                "https://authedu.mosreg.ru/api/ej/partners/v1/homeworks/launch?material_id=123&homework_entry_id=456",
            ),
        )
        assertTrue(
            CdzApkproClient.isApkproOrEduContentUrl(
                "https://www.gosuslugi.ru/edu-content/get-access?orderExtId=abc-123",
            ),
        )
        assertTrue(
            CdzApkproClient.isApkproOrEduContentUrl(
                "https://academy-content.apkpro.ru/lesson/11111111-2222-3333-4444-555555555555?token=tok",
            ),
        )
        assertTrue(
            CdzApkproClient.isApkproOrEduContentUrl(
                "https://school.mos.ru/launcher?activity_url=https%3A%2F%2Fwww.gosuslugi.ru%2Fedu-content%2Fget-access%3ForderExtId%3Dxyz",
            ),
        )
        assertFalse(
            CdzApkproClient.isApkproOrEduContentUrl(
                "https://uchebnik.mos.ru/exam/challenge/99999/test",
            ),
        )
    }

    @Test
    fun `effectiveWebViewUserAgent strips Mobile gate on phone UA for MO and gosuslugi`() {
        val phoneWebViewUa =
            "Mozilla/5.0 (Linux; Android 14; 23117RK66C Build/UKQ1; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/120.0.0.0 Mobile Safari/537.36"

        val forGosuslugi = effectiveWebViewUserAgent(
            defaultUa = phoneWebViewUa,
            url = "https://www.gosuslugi.ru/edu-content/get-access?orderExtId=123",
            isMoRegion = false,
        )
        assertEquals(DESKTOP_WEBVIEW_UA, forGosuslugi)
        assertFalse(forGosuslugi.contains("Mobile"))
        assertFalse(forGosuslugi.contains("Android"))

        val forMoFlag = effectiveWebViewUserAgent(
            defaultUa = phoneWebViewUa,
            url = "https://example.org",
            isMoRegion = true,
        )
        assertEquals(DESKTOP_WEBVIEW_UA, forMoFlag)

        val forRegular = effectiveWebViewUserAgent(
            defaultUa = phoneWebViewUa,
            url = "https://uchebnik.mos.ru/exam/challenge/1",
            isMoRegion = false,
        )
        assertFalse(forRegular.contains("; wv"))
        assertTrue(forRegular.contains("Mobile"))
    }

    @Test
    fun `buildGosuslugiOAuthLoginUrl encodes returnUrl as base64 rUrl`() {
        val target = "https://www.gosuslugi.ru/edu-content/get-access?orderExtId=42"
        val login = buildGosuslugiOAuthLoginUrl(target)
        assertTrue(login.startsWith("https://www.gosuslugi.ru/auth-provider/oauth/v1/login?rUrl="))
        val encoded = login.substringAfter("rUrl=")
        assertEquals(target, String(Base64.getDecoder().decode(encoded)))
    }

    @Test
    fun `extractOrderExtId, findLessonAndTaskIds and parseGosuslugiInternalLink work cleanly`() {
        assertEquals(
            "order-99",
            CdzApkproClient.extractOrderExtId("https://www.gosuslugi.ru/edu-content/get-access?foo=1&orderExtId=order-99"),
        )

        val lessonGuid = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"
        val taskGuid = "11111111-2222-3333-4444-555555555555"
        val (lId, tId) = CdzApkproClient.findLessonAndTaskIds(
            "https://academy-content.apkpro.ru/lesson/$lessonGuid/task/$taskGuid?token=abc",
        )
        assertEquals(lessonGuid, lId)
        assertEquals(taskGuid, tId)

        assertEquals(
            "/api/educontent/v1/redirect?id=1",
            CdzApkproClient.parseGosuslugiInternalLink(
                JSONObject().put("success", true).put("internalLink", "/api/educontent/v1/redirect?id=1"),
            ),
        )
        assertEquals(
            "/api/educontent/v1/redirect?id=2",
            CdzApkproClient.parseGosuslugiInternalLink(
                JSONObject()
                    .put("success", true)
                    .put("internalAccess", JSONArray().put(JSONObject().put("internalLink", "/api/educontent/v1/redirect?id=2"))),
            ),
        )
        assertNull(
            CdzApkproClient.parseGosuslugiInternalLink(
                JSONObject().put("success", false).put("internalLink", "/ignored"),
            ),
        )
    }

    @Test
    fun `selectTestTaskMeta prefers test playback method and requested taskUid`() {
        val videoTask = JSONObject()
            .put("uid", "vid-1")
            .put("number", "100")
            .put("eomType", JSONObject().put("taskPlaybackMethod", JSONObject().put("code", "video")))
        val testTask1 = JSONObject()
            .put("uid", "tst-1")
            .put("number", "200")
            .put("eomType", JSONObject().put("taskPlaybackMethod", JSONObject().put("code", "test")))
        val testTask2 = JSONObject()
            .put("uid", "tst-2")
            .put("number", "300")
            .put("fileList", JSONArray().put(JSONObject().put("name", "specification.xml")))

        val lesson = JSONObject().put(
            "units",
            JSONArray().put(
                JSONObject().put("tasks", JSONArray().put(videoTask).put(testTask1).put(testTask2)),
            ),
        )

        assertEquals("200", CdzApkproClient.selectTestTaskMeta(lesson, null)?.optString("number"))
        assertEquals("300", CdzApkproClient.selectTestTaskMeta(lesson, "tst-2")?.optString("number"))
    }

    @Test
    fun `convertTestingTaskToCdzTask converts Radio, OneInput, Multiple inputs, Relation and object-img`() {
        // 1. Radio + object-img + saved answer
        val radioContent = JSONObject()
            .put("question", JSONObject().put("html", "<p>Найдите медиану:</p><object-img guid=\"img-1\"/>"))
            .put("html", JSONObject().put("html", "<element-radio-group guid=\"el-r\"/>"))
            .put(
                "elements",
                JSONArray().put(
                    JSONObject()
                        .put("id", "el-r")
                        .put("type", "Radio")
                        .put(
                            "items",
                            JSONArray()
                                .put(JSONObject().put("id", "opt-a").put("text", "5"))
                                .put(JSONObject().put("id", "opt-b").put("text", "10")),
                        ),
                ),
            )
        val radioWorkTask = JSONObject()
            .put("id", 10L)
            .put("number", 1)
            .put(
                "answers",
                JSONArray().put(
                    JSONObject().put("elementId", "el-r").put("selects", JSONArray().put("opt-b")),
                ),
            )

        val (radioTask, radioPlans) = CdzApkproClient.convertTestingTaskToCdzTask(
            workTaskId = 10L,
            orderNum = 1,
            workTaskJson = radioWorkTask,
            contentJson = radioContent,
            resolveImageUrl = { guid -> if (guid == "img-1") "https://cdn.example.org/img1.png" else null },
        )

        assertEquals("answer/single", answerType(radioTask.answer))
        assertEquals(setOf("opt-b"), selectedOptionIds(radioTask.serverAnswer!!))
        assertEquals("Найдите медиану:", radioTask.question.getJSONObject(0).getString("text"))
        assertEquals("https://cdn.example.org/img1.png", radioTask.question.getJSONObject(1).getString("url"))
        assertTrue(radioPlans.single() is CdzApkproClient.ElementPlan.SingleSelect)

        // 2. Multiple OneInput elements -> answer/gap/text/input
        val multiGapContent = JSONObject()
            .put("question", JSONObject().put("html", "<p>Заполните пропуски</p>"))
            .put("html", JSONObject().put("html", "Сумма: <element-input guid=\"in-1\"/>, разность: <element-input guid=\"in-2\"/>."))
            .put(
                "elements",
                JSONArray()
                    .put(JSONObject().put("id", "in-1").put("type", "OneInput").put("textParameter", "number"))
                    .put(JSONObject().put("id", "in-2").put("type", "OneInput").put("textParameter", "number")),
            )
        val (gapTask, gapPlans) = CdzApkproClient.convertTestingTaskToCdzTask(
            workTaskId = 11L,
            orderNum = 2,
            workTaskJson = JSONObject(),
            contentJson = multiGapContent,
            resolveImageUrl = { null },
        )
        assertEquals("answer/gap/text/input", answerType(gapTask.answer))
        assertEquals(2, gapTask.answer.getJSONArray("text_position").length())
        assertTrue(gapPlans.single() is CdzApkproClient.ElementPlan.GapGroup)

        // 3. Relation -> answer/match
        val relContent = JSONObject()
            .put("question", JSONObject().put("html", "<p>Сопоставьте</p>"))
            .put(
                "elements",
                JSONArray().put(
                    JSONObject()
                        .put("id", "el-rel")
                        .put("type", "Relation")
                        .put(
                            "items",
                            JSONArray()
                                .put(JSONObject().put("id", "s1").put("text", "A").put("matching", JSONObject().put("type", "1")))
                                .put(JSONObject().put("id", "t1").put("text", "1").put("matching", JSONObject().put("type", "2"))),
                        ),
                ),
            )
        val (relTask, relPlans) = CdzApkproClient.convertTestingTaskToCdzTask(
            workTaskId = 12L,
            orderNum = 3,
            workTaskJson = JSONObject(),
            contentJson = relContent,
            resolveImageUrl = { null },
        )
        assertEquals("answer/match", answerType(relTask.answer))
        assertNotNull(relTask.answer.getJSONArray("options"))
        val matchPlan = relPlans.single() as CdzApkproClient.ElementPlan.Match
        assertTrue("s1" in matchPlan.sourceIds)
        assertTrue("t1" in matchPlan.targetIds)
    }

    @Test
    fun `CdzSessionBootstrap uses regional schoolBaseUrl and rgn for MO`() {
        val authUrl = ru.mesh.expressive.data.local.CdzSessionBootstrap.authorizeUrl(
            state = "st123",
            schoolBaseUrl = "https://authedu.mosreg.ru",
            rgn = "50",
        )
        assertTrue(authUrl.startsWith("https://authedu.mosreg.ru/v1/oauth/sudir/authorize?"))
        assertTrue(authUrl.contains("rgn%3D50"))

        val cbUrl = ru.mesh.expressive.data.local.CdzSessionBootstrap.callbackUrl(
            state = "st123",
            code = "cd456",
            rgn = "50",
        )
        assertTrue(cbUrl.contains("rgn=50"))
    }

    @Test
    fun `effectiveWebViewUserAgent uses desktop UA for uchi tsok external player`() {
        val phoneUa = "Mozilla/5.0 (Linux; Android 14; Pixel 8; wv) AppleWebKit/537.36 Chrome/124.0.0.0 Mobile Safari/537.36"
        val ua = effectiveWebViewUserAgent(
            defaultUa = phoneUa,
            url = "https://uchi.ru/tsok/api/v1/student/lessons/435/player?token=abc",
            isMoRegion = false,
        )
        assertEquals(DESKTOP_WEBVIEW_UA, ua)
    }

    @Test
    fun `CdzPdfExporter sanitizes filenames and collects audio and video attachments`() {
        assertEquals(
            "Алгебра_Тест_1_МО",
            ru.mesh.expressive.feature.cdz.sanitizePdfFileName("Алгебра: Тест №1 / МО?"),
        )
        val task = ru.mesh.expressive.feature.cdz.CdzTask(
            id = 1L,
            group = 0,
            order = 1,
            type = "answer/single",
            question = JSONArray()
                .put(
                    JSONObject()
                        .put("type", "content/atomic")
                        .put("atomic_type", "audio")
                        .put("url", "https://cdn.example.org/listening_1.mp3")
                        .put("description", "Аудирование"),
                )
                .put(
                    JSONObject()
                        .put("type", "content/text")
                        .put("text", "См. также https://cdn.example.org/extra.wav"),
                ),
            answer = JSONObject(),
            serverAnswer = null,
        )
        val media = ru.mesh.expressive.feature.cdz.collectCdzAudioAndMedia(listOf(task))
        assertEquals(2, media.size)
        assertEquals("audio", media[0].type)
        assertEquals("https://cdn.example.org/listening_1.mp3", media[0].url)
        assertEquals("https://cdn.example.org/extra.wav", media[1].url)
    }

    @Test
    fun `MoRegionFeatures hides Moscow-only tabs in MO and classifies CDZ providers`() {
        val mo = ru.mesh.expressive.data.remote.RegionRegistry.findById(50)
        val moscow = ru.mesh.expressive.data.remote.RegionRegistry.findById(
            ru.mesh.expressive.data.remote.RegionRegistry.REGION_MOSCOW,
        )

        // В МО вырезаны чисто московские и колледжные вкладки
        assertFalse(ru.mesh.expressive.feature.mo.MoRegionFeatures.isTabAllowedForRegion(ru.mesh.expressive.ui.viewmodel.MainTab.MEALS, mo))
        assertFalse(ru.mesh.expressive.feature.mo.MoRegionFeatures.isTabAllowedForRegion(ru.mesh.expressive.ui.viewmodel.MainTab.MOSKVENOK, mo))
        assertFalse(ru.mesh.expressive.feature.mo.MoRegionFeatures.isTabAllowedForRegion(ru.mesh.expressive.ui.viewmodel.MainTab.GIFTS, mo))
        assertFalse(ru.mesh.expressive.feature.mo.MoRegionFeatures.isTabAllowedForRegion(ru.mesh.expressive.ui.viewmodel.MainTab.SOFT_SKILLS, mo))
        assertFalse(ru.mesh.expressive.feature.mo.MoRegionFeatures.isTabAllowedForRegion(ru.mesh.expressive.ui.viewmodel.MainTab.WORKBOOK, mo))
        assertTrue(ru.mesh.expressive.feature.mo.MoRegionFeatures.isTabAllowedForRegion(ru.mesh.expressive.ui.viewmodel.MainTab.MO_HUB, mo))
        assertTrue(ru.mesh.expressive.feature.mo.MoRegionFeatures.isTabAllowedForRegion(ru.mesh.expressive.ui.viewmodel.MainTab.VZLET_OLYMPIADS, mo))
        assertTrue(ru.mesh.expressive.feature.mo.MoRegionFeatures.isTabAllowedForRegion(ru.mesh.expressive.ui.viewmodel.MainTab.MOSKVENOK, moscow))

        // Классификатор ЦДЗ МО
        assertEquals("Учи.ру", ru.mesh.expressive.feature.mo.MoRegionFeatures.classifyMoCdzProvider("https://uchi.ru/tsok/api/v1/student/lessons/435/player"))
        assertEquals("БЦОК", ru.mesh.expressive.feature.mo.MoRegionFeatures.classifyMoCdzProvider("https://academy-content.apkpro.ru/lesson/1"))
        assertEquals("Олимпиады Взлёт", ru.mesh.expressive.feature.mo.MoRegionFeatures.classifyMoCdzProvider("https://mo.olymponline.ru/"))

        // Калькулятор целевой оценки МО
        assertEquals(0, ru.mesh.expressive.feature.mo.MoRegionFeatures.calculateGradesNeeded(4.6, 10, 4.5, 5))
        assertEquals(5, ru.mesh.expressive.feature.mo.MoRegionFeatures.calculateGradesNeeded(4.2, 8, 4.5, 5))
    }

    @Test
    fun `CdzMultiPageCollector parses stepper and link plans, blocks dangerous buttons, and filters chrome noise`() {
        // 1. Парсинг Stepper-плана (Учи.ру ЦОК 1..5 с фильтрацией опасной кнопки «Завершить»)
        val rawPlan = JSONObject()
            .put("mode", "stepper_click")
            .put("currentUrl", "https://uchi.ru/tsok/api/v1/student/lessons/435/player?token=abc")
            .put("pageTitle", "Алгебра: квадратные уравнения")
            .put("activeIndex", 0)
            .put("hasCrossOriginIframe", true)
            .put(
                "steps",
                JSONArray()
                    .put(JSONObject().put("index", 0).put("label", "1").put("isActive", true))
                    .put(JSONObject().put("index", 1).put("label", "2").put("isActive", false))
                    .put(JSONObject().put("index", 2).put("label", "3").put("isActive", false))
                    .put(JSONObject().put("index", 3).put("label", "Завершить тест").put("isActive", false)),
            )
            .toString()

        val plan = ru.mesh.expressive.feature.cdz.parseNavigationPlanJson(rawPlan)
        assertEquals(ru.mesh.expressive.feature.cdz.CdzNavMode.STEPPER_CLICK, plan.mode)
        assertEquals("Учи.ру", plan.provider)
        assertEquals(3, plan.steps.size)
        assertTrue(plan.hasCrossOriginIframe)

        // 2. Чёрный список опасных кнопок
        assertTrue(ru.mesh.expressive.feature.cdz.isDangerousActionLabel("Завершить и сдать"))
        assertTrue(ru.mesh.expressive.feature.cdz.isDangerousActionLabel("Проверить ответ"))
        assertTrue(ru.mesh.expressive.feature.cdz.isDangerousActionLabel("Submit test"))
        assertFalse(ru.mesh.expressive.feature.cdz.isDangerousActionLabel("Следующее задание"))
        assertFalse(ru.mesh.expressive.feature.cdz.isDangerousActionLabel("Далее"))

        // 3. Классификатор сетевых медиа из shouldInterceptRequest (включая cross-origin iframe)
        val mp3 = ru.mesh.expressive.feature.cdz.classifyObservedMediaUrl("https://cdn.uchi.ru/audio/task_2_en.mp3?v=1")
        assertNotNull(mp3)
        assertEquals("audio", mp3!!.first)
        assertEquals("task_2_en.mp3", mp3.second)
        val pdf = ru.mesh.expressive.feature.cdz.classifyObservedMediaUrl("https://mo.olymponline.ru/files/statement.pdf")
        assertNotNull(pdf)
        assertEquals("file", pdf!!.first)
        assertNull(ru.mesh.expressive.feature.cdz.classifyObservedMediaUrl("https://mc.yandex.ru/watch/track.mp3"))

        // 4. Фильтрация шума навигационной оболочки Учи.ру и дедупликация шапок сайта
        assertTrue(
            ru.mesh.expressive.feature.cdz.isChromeNoiseOnlyText(
                "От учителя\n1\n2\n3\n4\n5\n</body> </html>",
                setOf("1", "2", "3", "4", "5"),
            ),
        )
        assertFalse(
            ru.mesh.expressive.feature.cdz.isChromeNoiseOnlyText(
                "Решите квадратное уравнение x^2 - 5x + 6 = 0 и найдите сумму его корней.",
                setOf("1", "2", "3"),
            ),
        )

        val cleanedSteps = ru.mesh.expressive.feature.cdz.deduplicateCommonLines(
            listOf(
                "Олимпиада Взлёт\nПрофиль ученика\nЗадача 1: Найдите площадь треугольника ABC.",
                "Олимпиада Взлёт\nПрофиль ученика\nЗадача 2: Докажите неравенство Коши.",
                "Олимпиада Взлёт\nПрофиль ученика\nЗадача 3: Решите систему уравнений.",
            ),
        )
        assertEquals("Задача 1: Найдите площадь треугольника ABC.", cleanedSteps[0])
        assertEquals("Задача 2: Докажите неравенство Коши.", cleanedSteps[1])
        assertEquals("Задача 3: Решите систему уравнений.", cleanedSteps[2])

        // 5. Сборка многостраничного результата из 3 шагов и 2 API-заданий
        val multiSteps = listOf(
            ru.mesh.expressive.feature.cdz.CdzCollectedStep(
                stepNumber = 1,
                label = "1",
                pageUrl = "https://uchi.ru/tsok/1",
                tasksJson = JSONArray(),
                rawText = "",
                images = emptyList(),
                media = emptyList(),
                hasCrossOriginIframe = true,
                visualCaptureUsed = true,
                contentSignature = "s1",
            ),
            ru.mesh.expressive.feature.cdz.CdzCollectedStep(
                stepNumber = 2,
                label = "2",
                pageUrl = "https://uchi.ru/tsok/2",
                tasksJson = JSONArray(),
                rawText = "",
                images = emptyList(),
                media = listOf(ru.mesh.expressive.feature.cdz.CdzMediaAttachment("https://cdn.uchi.ru/a2.mp3", "audio", "Аудио 2")),
                hasCrossOriginIframe = true,
                visualCaptureUsed = true,
                contentSignature = "s2",
            ),
        )
        val combined = ru.mesh.expressive.feature.cdz.buildCombinedCdzResult(
            title = "Английский язык",
            provider = "Учи.ру",
            pageUrl = "https://uchi.ru/tsok/1",
            steps = multiSteps,
        )
        assertEquals(2, combined.sections.size)
        assertEquals("Задание 1 из 2", combined.sections[0].title)
        assertEquals("Задание 2 из 2", combined.sections[1].title)
        assertEquals(1, combined.totalMediaCount)

        // 6. Извлечение <object-audio> и <audio src> из HTML БЦОК
        val audioBlocks = JSONArray()
        CdzApkproClient.appendHtmlBlocks(
            html = """<p>Прослушайте запись</p><object-audio guid="aud-1"/><audio src="https://cdn.apkpro.ru/track.mp3"></audio>""",
            target = audioBlocks,
            resolveImageUrl = { g -> if (g == "aud-1") "https://cdn.apkpro.ru/aud1.mp3" else null },
        )
        val audioUrls = (0 until audioBlocks.length())
            .mapNotNull { audioBlocks.optJSONObject(it) }
            .filter { it.optString("atomic_type") == "audio" }
            .map { it.optString("url") }
        assertEquals(listOf("https://cdn.apkpro.ru/aud1.mp3", "https://cdn.apkpro.ru/track.mp3"), audioUrls)

        // 7. Распознавание последовательного серверного тренажёра «Цифровой учитель (01math)» без дублей
        assertEquals(
            "Цифровой учитель (01math)",
            ru.mesh.expressive.feature.mo.MoRegionFeatures.classifyMoCdzProvider(
                "https://school.mos.ru/01math/maths/lesson?lesson_key=card-123",
            ),
        )
        val lockedPlan = ru.mesh.expressive.feature.cdz.parseNavigationPlanJson(
            JSONObject()
                .put("mode", "single_page")
                .put("currentUrl", "https://school.mos.ru/01math/maths/lesson?lesson_key=card-123")
                .put("pageTitle", "Цифровой учитель. Математика - Урок")
                .put("sequentialLocked", true)
                .put("sequentialTotalHint", 4)
                .toString(),
        )
        assertEquals(ru.mesh.expressive.feature.cdz.CdzNavMode.SINGLE_PAGE, lockedPlan.mode)
        assertEquals("Цифровой учитель (01math)", lockedPlan.provider)
        assertTrue(lockedPlan.sequentialLocked)
        assertEquals(4, lockedPlan.sequentialTotalHint)
    }

    @Test
    fun `GeminiWebDialog uses clean Chrome UA for Google Sign-In and builds safe inject JS`() {
        val ua = ru.mesh.expressive.feature.cdz.GEMINI_CHROME_MOBILE_UA
        assertFalse(ua.contains("; wv"))
        assertFalse(ua.contains("Version/"))
        assertTrue(ua.contains("Chrome/"))

        assertTrue(ru.mesh.expressive.feature.cdz.isGeminiAppUrl("https://gemini.google.com/app"))
        assertFalse(ru.mesh.expressive.feature.cdz.isGeminiAppUrl("https://accounts.google.com/v3/signin"))
        assertTrue(ru.mesh.expressive.feature.cdz.isGoogleAuthUrl("https://accounts.google.com/v3/signin/identifier"))
        assertFalse(ru.mesh.expressive.feature.cdz.isGoogleAuthUrl("https://gemini.google.com/app"))

        val prompt = "Реши уравнение \$x^2 - 7x + 6 = 0\$\nОтвет: \"x1\", \"x2\""
        val js = ru.mesh.expressive.feature.cdz.buildGeminiInjectPromptJs(prompt)
        assertTrue(js.contains("rich-textarea"))
        assertTrue(js.contains("x^2 - 7x + 6 = 0"))
        assertTrue(js.contains("execCommand('insertText'"))

        val extractJs = ru.mesh.expressive.feature.cdz.buildGeminiExtractLastResponseJs()
        assertTrue(extractJs.contains("model-response"))
    }

    @Test
    fun `UltraCustomEngine presets, JSON round-trip, MESH1 share code, typography and shapes work`() {
        val presets = ru.mesh.expressive.ui.theme.ULTRA_THEME_PRESETS
        assertEquals(12, presets.size)
        assertEquals(12, presets.map { it.id }.toSet().size)

        val cyber = presets.first { it.id == "CYBERPUNK_2077" }
        val json = cyber.config.toJsonString()
        val parsed = ru.mesh.expressive.ui.theme.UltraCustomConfig.fromJsonString(json)
        assertEquals(cyber.config, parsed)

        val code = ru.mesh.expressive.ui.theme.exportUltraStyleCode(
            themeMode = cyber.themeMode,
            amoledDark = cyber.amoledDark,
            accentPresetId = cyber.accentPresetId,
            customAccentArgb = cyber.customAccentArgb ?: 0xFF00E5FF.toInt(),
            translucentCards = cyber.translucentCards,
            cardOpacity = cyber.cardOpacity,
            dockOpacity = cyber.dockOpacity,
            config = cyber.config,
        )
        assertTrue(code.startsWith("MESH1:"))
        val imported = ru.mesh.expressive.ui.theme.importUltraStyleCode(code)
        assertNotNull(imported)
        assertEquals(cyber.config, imported!!.config)
        assertEquals(cyber.accentPresetId, imported.accentPresetId)
        assertEquals(cyber.themeMode, imported.themeMode)
        assertEquals(cyber.amoledDark, imported.amoledDark)

        assertNull(ru.mesh.expressive.ui.theme.importUltraStyleCode("INVALID:abc"))

        val (randAccent, randCfg) = ru.mesh.expressive.ui.theme.randomizeUltraConfig(seed = 42L)
        assertTrue(randAccent.id.isNotBlank())
        assertTrue(randCfg.fontScale in 0.85f..1.20f)
        assertTrue(randCfg.backgroundIntensity in 0.1f..1.0f)

        val typo = ru.mesh.expressive.ui.theme.buildUltraTypography(cyber.config)
        assertNotNull(typo.bodyLarge)
        val shapes = ru.mesh.expressive.ui.theme.buildUltraShapes(cyber.config)
        assertNotNull(shapes.large)
    }
}
