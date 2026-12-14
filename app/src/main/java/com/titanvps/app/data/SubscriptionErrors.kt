package com.titanvps.app.data

/**
 * Why a subscription that did answer can't be used, in words for the user: the panel's
 * own announcement, a stub entry it sends instead of servers (device limit, blocked), or
 * an empty answer. Same rules in the Windows app.
 */
object SubscriptionErrors {
    private val STUBS = listOf("не поддерживается", "заблокирован", "лимит устройств", "превышен лимит", "истекл", "неактивн")

    fun unusable(info: SubscriptionInfo, body: String): String = when {
        !info.announce.isNullOrBlank() -> info.announce.trim()
        body.isBlank() -> DeviceIssue.EMPTY_REPLY
        body.length <= 512 && DeviceIssue.from(body) == DeviceIssue.LIMIT -> DeviceIssue.LIMIT_REPLY
        else -> "Не удалось разобрать подписку. Напишите в поддержку"
    }

    /** The stub's text when every entry is one (no real server came). */
    fun stub(names: List<String>): String? {
        if (names.isEmpty()) return null
        if (!names.all { n -> STUBS.any { it in n.lowercase() } || DeviceIssue.from(n) == DeviceIssue.LIMIT }) return null
        // The instruction or unsupported-app row may precede the actual limit notice.
        return (names.firstOrNull { DeviceIssue.from(it) == DeviceIssue.LIMIT } ?: names.first()).trim()
    }
}
