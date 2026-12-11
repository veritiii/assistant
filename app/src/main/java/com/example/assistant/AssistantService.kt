package com.example.assistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object LlmClient {
    private const val ENDPOINT = "http://192.155.98.186:8080/v1/chat/completions"
    private const val API_KEY = "мойсекрет123"

    fun chat(messages: JSONArray): String {
        val body = JSONObject()
            .put("messages", messages)
            .put("temperature", 0.1)
            .put("max_tokens", 120)
            .toString()

        val conn = URL(ENDPOINT).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.setRequestProperty("Content-Type", "application/json")
            if (API_KEY.isNotEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer $API_KEY")
            }
            conn.doOutput = true
            conn.connectTimeout = 10_000
            conn.readTimeout = 300_000
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) error("HTTP $code: $text")

            return JSONObject(text)
                .getJSONArray("choices").getJSONObject(0)
                .getJSONObject("message").getString("content")
        } finally {
            conn.disconnect()
        }
    }
}

class AgentLoop(
    private val task: String,
    private val log: (String) -> Unit,
    private val shouldStop: () -> Boolean
) {
    fun run() {
        val history = mutableListOf<String>()
        var lastResult = "пока нет"

        for (step in 1..MAX_STEPS) {
            if (shouldStop()) { log("Остановлено."); return }

            val service = AssistantService.instance
            if (service == null) {
                log("Сервис доступа выключен. Включите его в настройках.")
                return
            }

            val quick = Regex("^открой\\s+(\\S+)$", RegexOption.IGNORE_CASE).find(task.trim())
            if (quick != null) {
                val res = service.openApp(quick.groupValues[1])
                if (res.startsWith("открыл")) { log("Готово: $res"); return }
            }

            val screen = service.describeScreen()
            val userText = buildString {
                appendLine("Задача: $task")
                appendLine("Уже сделано: ${if (history.isEmpty()) "ничего" else history.takeLast(4).joinToString("; ")}")
                appendLine("Результат последнего действия: $lastResult")
                appendLine()
                append("Экран:\n$screen")
            }

            val messages = JSONArray()
                .put(JSONObject().put("role", "system").put("content", SYSTEM_PROMPT))
                .put(JSONObject().put("role", "user").put("content", userText))

            val reply = try {
                LlmClient.chat(messages)
            } catch (e: Exception) {
                log("Ошибка модели: ${e.message}. Проверьте, что llama-server запущен.")
                return
            }

            val action = parseAction(reply)
            if (action == null) {
                lastResult = "ответ не был JSON"
                log("Модель ответила не JSON: ${reply.take(120)}")
                continue
            }

            if (action.optString("action") == "done") {
                log("Готово: ${action.optString("answer")}")
                return
            }

            log("Шаг $step: $action")
            lastResult = service.execute(action)
            log("  → $lastResult")
            history.add(action.toString())
            Thread.sleep(500)
        }
        log("Достигнут лимит шагов ($MAX_STEPS).")
    }

    private fun parseAction(reply: String): JSONObject? {
        val start = reply.indexOf('{')
        val end = reply.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return try {
            JSONObject(reply.substring(start, end + 1))
        } catch (e: Exception) {
            null
        }
    }

    companion object {
        private const val MAX_STEPS = 25

        private val SYSTEM_PROMPT = """
Ты управляешь телефоном Android по поручению пользователя.
Тебе дают задачу, список уже сделанных действий и элементы текущего экрана с номерами в квадратных скобках.
Ответь ровно одним JSON-объектом без пояснений. Допустимые действия:
{"action":"open_app","app":"название как у пользователя (YouTube, Telegram), не package name. Не открывай сам ассистент."}
{"action":"tap","index":3}
{"action":"tap_text","text":"текст на экране"}
{"action":"type","text":"текст"}
{"action":"enter"}
{"action":"swipe","direction":"up"}
{"action":"back"}
{"action":"home"}
{"action":"recents"}
{"action":"wait"}
{"action":"done","answer":"короткий итог"}

Как искать:
1. Открой приложение через open_app.
2. Сделай wait, чтобы экран загрузился.
3. Найди поле поиска или лупу и нажми (tap_text "Поиск" или tap по номеру).
4. Введи запрос через type.
5. Нажми enter.
6. Сделай wait и открой первый подходящий результат через tap.

Правила:
- После каждого действия смотри новый экран. Не повторяй одно и то же действие дважды.
- Не нажимай рекламу, баннеры, подписки и оплату.
- Для чата: открой список чатов и нажми на первый чат, а не на «Поиск».
- Если не получилось, попробуй другой элемент.
- Когда задача выполнена, верни done.
""".trimIndent()
    }
}

class AssistantService : AccessibilityService() {

    data class Element(
        val label: String,
        val rect: Rect,
        val clickable: Boolean,
        val editable: Boolean
    )

    private val elements = mutableListOf<Element>()

    companion object {
        @Volatile var instance: AssistantService? = null
        private const val MAX_ELEMENTS = 40
    }

    override fun onServiceConnected() {
        instance = this
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    fun describeScreen(): String {
        elements.clear()
        val root = rootInActiveWindow ?: return "экран недоступен"
        if (root.packageName?.toString() == packageName) {
            return "Открыт экран самого ассистента. Не нажимай его кнопки. Выполни задачу через open_app."
        }
        collect(root)
        val lines = elements.take(MAX_ELEMENTS).mapIndexed { i, e ->
            val kind = when {
                e.editable -> " (поле ввода)"
                e.clickable -> " (кнопка)"
                else -> ""
            }
            "[$i] ${e.label}$kind"
        }
        return "Приложение: ${root.packageName}\n" + lines.joinToString("\n")
    }

    private fun collect(node: AccessibilityNodeInfo) {
        if (elements.size > 300) return
        if (!node.isVisibleToUser) return

        val text = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        val label = text.ifEmpty { desc }.take(80)
        if (label.isNotEmpty()) {
            val rect = Rect()
            node.getBoundsInScreen(rect)
            if (rect.width() > 0 && rect.height() > 0) {
                val editable = node.className?.contains("EditText") == true
                elements.add(Element(label, rect, node.isClickable, editable))
            }
        }
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { collect(it) }
        }
    }

    fun execute(action: JSONObject): String = when (action.optString("action")) {
        "open_app" -> openApp(action.optString("app"))
        "tap" -> {
            val index = action.optInt("index", -1)
            tapElement(elements.getOrNull(index), "номер $index")
        }
        "tap_text" -> {
            val q = action.optString("text").trim().lowercase()
            if (q.isEmpty()) "пустой текст"
            else {
                val matches = elements.filter { it.label.lowercase().contains(q) }
                val el = matches.firstOrNull { it.clickable } ?: matches.firstOrNull()
                tapElement(el, "текст '$q'")
            }
        }
        "type" -> typeText(action.optString("text"))
        "enter" -> pressEnter()
        "swipe" -> swipe(action.optString("direction"))
        "back" -> { performGlobalAction(GLOBAL_ACTION_BACK); "назад" }
        "home" -> { performGlobalAction(GLOBAL_ACTION_HOME); "домой" }
        "recents" -> { performGlobalAction(GLOBAL_ACTION_RECENTS); "недавние" }
        "wait" -> { Thread.sleep(1200); "подождал" }
        else -> "неизвестное действие"
    }

    private fun tapElement(el: Element?, what: String): String {
        if (el == null) return "не найден элемент: $what"
        val x = el.rect.exactCenterX()
        val y = el.rect.exactCenterY()
        val path = Path().apply {
            moveTo(x, y)
            lineTo(x + 1f, y)
        }
        dispatch(path, 50)
        return "нажал: ${el.label}"
    }

    private fun swipe(direction: String): String {
        val dm = resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()
        val cx = w / 2
        val cy = h / 2
        val path = Path()
        when (direction) {
            "up" -> { path.moveTo(cx, h * 0.75f); path.lineTo(cx, h * 0.25f) }
            "down" -> { path.moveTo(cx, h * 0.25f); path.lineTo(cx, h * 0.75f) }
            "left" -> { path.moveTo(w * 0.8f, cy); path.lineTo(w * 0.2f, cy) }
            "right" -> { path.moveTo(w * 0.2f, cy); path.lineTo(w * 0.8f, cy) }
            else -> return "неизвестное направление: $direction"
        }
        dispatch(path, 300)
        return "свайп $direction"
    }

    private fun typeText(text: String): String {
        val node = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: return "нет активного поля ввода"
        val current = node.text?.toString().orEmpty()
        val args = Bundle().apply {
            putCharSequence(
                AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                current + text
            )
        }
        return if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            "ввёл текст"
        } else {
            "не удалось ввести текст"
        }
    }

    private fun pressEnter(): String {
        val root = rootInActiveWindow ?: return "экран недоступен"
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            val action = AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id
            val node = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (node != null && node.performAction(action)) return "нажал кнопку поиска"
        }
        val searchBtn = elements.firstOrNull {
            val l = it.label.lowercase()
            it.clickable && (l.contains("поиск") || l.contains("search") || l.contains("найти"))
        }
        if (searchBtn != null) return tapElement(searchBtn, "поиск")
        return "не удалось нажать поиск"
    }

    fun openApp(name: String): String {
        val aliases = mapOf(
            "тг" to "telegram", "телеграм" to "telegram", "телеграмм" to "telegram",
            "вк" to "vk", "вконтакте" to "vk",
            "ютуб" to "youtube",
            "инста" to "instagram", "инстаграм" to "instagram",
            "вотсап" to "whatsapp", "вацап" to "whatsapp",
            "тт" to "tiktok", "тикток" to "tiktok",
            "озон" to "ozon",
            "вб" to "wildberries", "вайлдберриз" to "wildberries"
        )
        val raw = name.trim().lowercase()
        if (raw.isEmpty()) return "не указано имя приложения"
        if (raw == packageName || raw.contains("assistant") || raw.contains("ассистент")) {
            return "это сам ассистент, открывать его не нужно"
        }
        val q = aliases[raw] ?: raw
        val pm = packageManager
        val launchers = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0
        )
        val info = launchers.firstOrNull { it.loadLabel(pm).toString().lowercase() == q }
            ?: launchers.firstOrNull { it.activityInfo.packageName.lowercase() == q }
            ?: launchers.firstOrNull { it.loadLabel(pm).toString().lowercase().contains(q) }
            ?: launchers.firstOrNull { it.activityInfo.packageName.lowercase().contains(q) }
            ?: return "приложение не найдено: $name"
        val intent = pm.getLaunchIntentForPackage(info.activityInfo.packageName)
            ?: return "нельзя открыть: $name"
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(intent)
        return "открыл ${info.loadLabel(pm)}"
    }

    private fun dispatch(path: Path, duration: Long) {
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, duration))
            .build()
        dispatchGesture(gesture, null, null)
    }
}
