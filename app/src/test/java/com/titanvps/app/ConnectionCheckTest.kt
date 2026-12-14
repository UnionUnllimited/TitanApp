package com.titanvps.app

import com.titanvps.app.core.ConnectionCheck
import com.titanvps.app.core.ExitCountry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConnectionCheckTest {

    @Test
    fun addressAndCountryComeFromTheSameBrowserLeaksReport() {
        val html = """
            <span data-iso_code="US" class="flag-container"></span>
            <span class="flag-container" id="client-ipv4" data-ip="203.0.113.7" data-iso_code="fi">
                <img alt="FI"><span class="flag-text wball">203.0.113.7</span>
            </span>
            <span id="lookup-flag" data-iso_code="FI"></span>
        """
        assertEquals(ExitCountry("203.0.113.7", "FI"), ExitCountry.parse(html))
    }

    @Test
    fun ipv6AndTheLocationRow() {
        val html = "<span data-ip='2001:db8::1' id='client-ipv6'></span><span id='lookup-flag' data-iso_code='NL'></span>"
        assertEquals(ExitCountry("2001:db8::1", "NL"), ExitCountry.parse(html))
    }

    @Test
    fun noCountryGuessForUnknownOrMissingLocation() {
        for (code in listOf("", "ZZ", "USA", "??")) {
            val html = "<span id='client-ipv4' data-ip='192.0.2.1' data-iso_code='$code'></span>"
            assertEquals(ExitCountry("192.0.2.1", null), ExitCountry.parse(html))
        }
    }

    @Test
    fun unrelatedPageOrInvalidIpDoesNotConfirmTheExit() {
        assertNull(ExitCountry.parse("<html>Unavailable</html>"))
        assertNull(ExitCountry.parse("<span id='lookup-flag' data-iso_code='US'></span>"))
        for (invalid in listOf("", "example.org", "999.1.1.1", "1:2:3", "127.0.0.1:8080")) {
            assertNull(ExitCountry.parse("<span id='client-ipv4' data-ip='$invalid' data-iso_code='DE'></span>"))
        }
    }

    @Test
    fun medianOfTheSamples() {
        // The last one without an answer (1.5 s) doesn't move it.
        assertEquals(64L, ConnectionCheck.median(listOf(64, 61, 1500)))
        // Of two, the upper one (as iOS): a slow answer isn't hidden by a quick one.
        assertEquals(80L, ConnectionCheck.median(listOf(80, 60)))
        assertEquals(42L, ConnectionCheck.median(listOf(42)))
        assertNull(ConnectionCheck.median(emptyList()))
    }

    /** [ConnectionCheck.warmLatency] asking [answers] in turn; [asked]: how many it took. */
    private class Script(vararg answers: ConnectionCheck.Answer) {
        private val left = ArrayDeque(answers.toList())
        var asked = 0

        fun latency(): Long? = ConnectionCheck.warmLatency {
            asked++
            left.removeFirst()
        }
    }

    private fun ms(ms: Long) = ConnectionCheck.Answer.Ms(ms)

    @Test
    fun threeWarmAnswers() {
        val script = Script(ms(60), ms(80), ms(70), ms(10))
        assertEquals(70L, script.latency())
        assertEquals(3, script.asked)
    }

    @Test
    fun aTimeoutIsSlowAndEndsIt() {
        // [80, no answer within 1.5 s, 85]: not a green 82, and 85 is never asked for.
        val script = Script(ms(80), ConnectionCheck.Answer.TimedOut, ms(85))
        val latency = script.latency()!!
        assertEquals(ConnectionCheck.SAMPLE_TIMEOUT_MS, latency)
        assertEquals(2, script.asked)
        assertEquals(ConnectionCheck.Latency.SLOW, ConnectionCheck.latencyOf(latency))
        assertEquals(ConnectionCheck.SAMPLE_TIMEOUT_MS, Script(ConnectionCheck.Answer.TimedOut).latency())
    }

    @Test
    fun aLostConnectionEndsItWithWhatCame() {
        val script = Script(ms(80), ConnectionCheck.Answer.Lost, ms(85))
        assertEquals(80L, script.latency())
        assertEquals(2, script.asked)
        assertNull(Script(ConnectionCheck.Answer.Lost).latency())
    }

    @Test
    fun aNewConnectionIsNeverWarm() {
        // Answered or timed out: needing a new connection loses the warm one, it isn't slow.
        assertEquals(ConnectionCheck.Answer.Lost, ConnectionCheck.answered(ms(40), newConnection = true))
        assertEquals(ConnectionCheck.Answer.Lost, ConnectionCheck.answered(ConnectionCheck.Answer.TimedOut, newConnection = true))
        assertEquals(ms(40), ConnectionCheck.answered(ms(40), newConnection = false))
        assertEquals(ConnectionCheck.Answer.TimedOut, ConnectionCheck.answered(ConnectionCheck.Answer.TimedOut, newConnection = false))
    }

    @Test
    fun latencyShownCalmly() {
        assertEquals(ConnectionCheck.Latency.FAST, ConnectionCheck.latencyOf(1))
        assertEquals(ConnectionCheck.Latency.FAST, ConnectionCheck.latencyOf(119))
        assertEquals(ConnectionCheck.Latency.NORMAL, ConnectionCheck.latencyOf(120))
        assertEquals(ConnectionCheck.Latency.NORMAL, ConnectionCheck.latencyOf(299))
        // From 300 ms a word instead of the number.
        assertEquals(ConnectionCheck.Latency.SLOW, ConnectionCheck.latencyOf(300))
        assertEquals(ConnectionCheck.Latency.SLOW, ConnectionCheck.latencyOf(1575))
    }
}
