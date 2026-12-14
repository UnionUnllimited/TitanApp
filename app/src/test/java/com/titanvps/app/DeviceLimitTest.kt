package com.titanvps.app

import com.titanvps.app.data.AccountApi
import com.titanvps.app.data.DeviceHelp
import com.titanvps.app.data.DeviceIssue
import com.titanvps.app.data.DeviceUsage
import com.titanvps.app.data.SubscriptionErrors
import com.titanvps.app.data.SubscriptionInfo
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceLimitTest {
    @Test
    fun shortKeysDoNotIncludeTheQueryOrFragment() {
        assertEquals("abcd-0123_X", AccountApi.uuidOf("https://sub.example/sub/abcd-0123_X/?view=1#test"))
        assertNull(AccountApi.uuidOf("https://sub.example/sub/"))
    }

    @Test
    fun serverCountIncludesDevicesNotInThePreview() {
        val info = AccountApi.parse(JSONObject(
            """{"devices":{"enabled":true,"count":3,"limit":3,"items":[{"model":"PC"}]}}"""
        ))
        assertEquals(1, info.devices.size)
        val usage = checkNotNull(info.usage)
        assertEquals("3 из 3", usage.label)
        assertTrue(usage.full)
        assertEquals(0, usage.free)
        assertEquals(0, DeviceUsage(4, 3).free)
    }

    @Test
    fun missingLimitFallsBackToSubscriptionButZeroIsRespected() {
        val json = JSONObject("""{"subscription":{"limitIp":4},"devices":{"enabled":true,"items":[{},{}]}}""")
        assertEquals(DeviceUsage(2, 4), AccountApi.parse(json).usage)
        json.getJSONObject("devices").put("limit", 0).put("count", -1)
        val usage = checkNotNull(AccountApi.parse(json).usage)
        assertEquals(2, usage.count)
        assertNull(usage.free)
        assertFalse(usage.full)
        json.getJSONObject("devices").put("enabled", false)
        assertNull(AccountApi.parse(json).usage)
        assertNull(AccountApi.parse(JSONObject()).usage)
    }

    @Test
    fun distinguishesCapacityFromOtherFailures() {
        for (text in listOf("⚠ Превышен лимит устройств", "Достигнут лимит подключённых устройств",
            "Превышено допустимое количество устройств", "HWID_LIMIT_EXCEEDED", "Device limit reached")) {
            assertEquals(text, DeviceIssue.LIMIT, DeviceIssue.from(text))
        }
        for (text in listOf("Превышен лимит трафика", "Подписка истекла", "Нет соединения", "Заблокирован")) {
            assertNull(DeviceIssue.from(text))
        }
        assertEquals(DeviceIssue.EMPTY, DeviceIssue.from(SubscriptionErrors.unusable(SubscriptionInfo(), "")))
        assertEquals(DeviceIssue.UNSUPPORTED, DeviceIssue.from(SubscriptionErrors.stub(listOf("Приложение не поддерживается"))))
    }

    @Test
    fun realServersAndRetryArePreserved() {
        val denied = "Превышен лимит устройств"
        assertNull(SubscriptionErrors.stub(listOf(denied, "Германия")))
        assertEquals(denied, SubscriptionErrors.stub(listOf("Не поддерживается", denied)))
        assertNull(DeviceHelp.hint(null, DeviceUsage(2, 3)))
        assertTrue(DeviceHelp.hint(DeviceIssue.LIMIT, DeviceUsage(2, 3))!!.contains("свободное место"))
    }
}
