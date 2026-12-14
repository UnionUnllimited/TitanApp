package com.titanvps.app.data

import org.json.JSONObject

/** Device counts are advisory. A device that already has a slot can still use the key at capacity. */
data class DeviceUsage(val count: Int, val limit: Int) {
    val free: Int? get() = limit.takeIf { it > 0 }?.let { (it - count).coerceAtLeast(0) }
    val full: Boolean get() = free == 0
    val label: String get() = if (limit > 0) "$count из $limit" else "$count"
    val summary: String get() = when (val n = free) {
        null -> "Привязано устройств: $count"
        0 -> "Занято $label · Свободных мест нет"
        else -> "Занято $label · Свободно: $n"
    }

    companion object {
        // Some responses include only the most recent devices. An explicit zero limit has no cap.
        fun limitOf(root: JSONObject): Int {
            val fallback = root.optJSONObject("subscription")?.optInt("limitIp") ?: 0
            return (root.optJSONObject("devices")?.optInt("limit", fallback) ?: fallback).coerceAtLeast(0)
        }

        fun countOf(devices: JSONObject?, listed: Int): Int =
            (devices?.optInt("count", listed) ?: listed).coerceAtLeast(listed)
    }
}

/** Only an explicit refusal can identify a full subscription. Empty replies are inconclusive. */
enum class DeviceIssue {
    LIMIT, EMPTY, UNSUPPORTED;

    companion object {
        const val EMPTY_REPLY = "Сервер не прислал настройки. Проверьте лимит устройств и срок подписки."
        const val LIMIT_REPLY = "Достигнут лимит устройств"
        private val limitText = Regex(
            """лимит(?:а)?(?: на)? (?:число |количество |подключение )?(?:подключ[её]нных |привязанных )?устройств|""" +
                """(?:превышено|достигнуто) (?:максимальное |допустимое )?(?:число|количество) устройств|""" +
                """слишком много устройств|(?:hwid|device[s]?) limit (?:reached|exceeded)|too many devices|maximum number of devices""",
        )

        fun from(text: String?): DeviceIssue? {
            val raw = text?.trim() ?: return null
            if (raw == EMPTY_REPLY) return EMPTY
            val s = raw.lowercase().replace(Regex("""[\s_\-\u00a0]+"""), " ")
            return when {
                "заблокирован" in s || "истекл" in s || "неактивн" in s -> null
                limitText.containsMatchIn(s) -> LIMIT
                "не поддерживается" in s -> UNSUPPORTED
                else -> null
            }
        }
    }
}

/** Created only for a deliberate lookup or a failed key. No key or device list in saved state. */
class DeviceHelp(
    val issue: DeviceIssue?,
    val lookup: (suspend () -> AccountApi.Info?)?,
    val retry: (() -> Unit)?,
) {
    companion object {
        const val MANAGE = "Докупить места или убрать устройство"
        const val BUY = "В боте нажмите «Расширить лимит устройств». Выберите новый лимит, проверьте сумму и подтвердите оплату."
        const val REMOVE = "В боте откройте «Мои устройства», выберите старое устройство и нажмите «Удалить». Уберите с него ключ, чтобы оно не заняло место снова."
        const val WITHOUT_KEY = "Каждое новое устройство занимает место в подписке. Вставьте ключ и снова откройте этот экран, чтобы посмотреть свой лимит."
        const val UNAVAILABLE = "Не удалось узнать число мест. Попробуйте обновить список или откройте «Мои устройства» в боте."

        fun hint(issue: DeviceIssue?, usage: DeviceUsage?): String? = when {
            issue == DeviceIssue.UNSUPPORTED -> "Сервер сообщил, что приложение не поддерживается. Проверьте свободные места. Если они есть, обратитесь в поддержку."
            issue == DeviceIssue.EMPTY && usage?.full != true -> EMPTY_HINT
            issue == DeviceIssue.LIMIT && usage?.free?.let { it > 0 } == true -> "Теперь есть свободное место. Попробуйте ещё раз."
            usage?.full == true || issue == DeviceIssue.LIMIT ->
                "Чтобы подключить новое устройство, освободите место или увеличьте лимит."
            else -> null
        }
        private const val EMPTY_HINT = "Сервер не прислал настройки. Проверьте свободные места и срок подписки."
    }
}
