package com.titanvps.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExitCountryTest {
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
}
