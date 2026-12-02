package org.openfyt.collector

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class CoreTest {

    @Test
    fun sessionNameIsDeterministicInUtc() {
        val epoch = 1767323045000L // 2026-01-02T03:04:05Z
        assertEquals("session-20260102-030405", Core.sessionName(epoch, TimeZone.getTimeZone("UTC")))
    }

    @Test
    fun logFileNameIsPadded() {
        assertEquals("logcat-0001.txt", Core.logFileName(1))
        assertEquals("logcat-0042.txt", Core.logFileName(42))
    }

    @Test
    fun markerLineHasBothClocks() {
        assertEquals("#MARK 1767323045000 123456789 VOL_UP",
            Core.markerLine(1767323045000L, 123456789L, "vol_up"))
    }

    @Test
    fun markerNameIsSanitized() {
        assertEquals("DOOR_FL", Core.markerName(" door fl "))
        assertEquals("UNKNOWN", Core.markerName("***"))
        assertEquals("IGN_ON_2", Core.markerName("ign-on/2"))
    }

    @Test
    fun jsonEscapeHandlesQuotesAndControlChars() {
        assertEquals("a\\\"b\\\\c\\nd\\te",
            Core.jsonEscape("a\"b\\c\nd\te"))
        assertEquals("\\u0001", Core.jsonEscape("\u0001"))
    }

    @Test
    fun propFilterKeepsBuildAndFytKeys() {
        assertTrue(Core.isAllowedProp("ro.build.display.id"))
        assertTrue(Core.isAllowedProp("ro.fytmanufacturer"))
        assertTrue(Core.isAllowedProp("persist.syu.isshowouttemp"))
    }

    @Test
    fun propFilterDropsIdentifiers() {
        assertFalse(Core.isAllowedProp("ro.boot.serialno"))
        assertFalse(Core.isAllowedProp("ro.boot.wifimacaddr"))
        assertFalse(Core.isAllowedProp("ro.serialno"))
        assertFalse(Core.isAllowedProp("gsm.sim.operator.alpha"))
        assertFalse(Core.isAllowedProp(""))
    }

    @Test
    fun rotationTriggersOnLimit() {
        assertFalse(Core.shouldRotate(Core.MAX_LOG_BYTES - 1))
        assertTrue(Core.shouldRotate(Core.MAX_LOG_BYTES))
        assertTrue(Core.shouldRotate(1, 1))
    }

    @Test
    fun diskGuardKeepsMargin() {
        assertTrue(Core.hasRoom(Core.MIN_FREE_BYTES))
        assertFalse(Core.hasRoom(Core.MIN_FREE_BYTES - 1))
    }

    @Test
    fun megabytesAreFormatted() {
        assertEquals("1.0 МБ", Core.formatMegabytes(1024L * 1024L))
        assertEquals("0.5 МБ", Core.formatMegabytes(512L * 1024L))
    }

    @Test
    fun adbCommandsSetAndClearPort() {
        assertEquals(
            "setprop service.adb.tcp.port 5555; stop adbd; start adbd",
            Core.adbCommand(true)
        )
        assertEquals(
            "setprop service.adb.tcp.port 0; stop adbd; start adbd",
            Core.adbCommand(false)
        )
    }

    @Test
    fun adbAddressHasPort() {
        assertEquals("192.0.2.5:5555", Core.adbAddress("192.0.2.5"))
        assertEquals("198.51.100.2:5037", Core.adbAddress("198.51.100.2", 5037))
    }

    @Test
    fun ipv4Validation() {
        assertTrue(Core.isIpv4("203.0.113.7"))
        assertTrue(Core.isIpv4("0.0.0.0"))
        assertTrue(Core.isIpv4("255.255.255.255")) // public-guard: allow
        assertFalse(Core.isIpv4("256.1.1.1"))
        assertFalse(Core.isIpv4("192.168.1"))
        assertFalse(Core.isIpv4("fe80::1"))
        assertFalse(Core.isIpv4("999999999999.1.1.1"))
        assertFalse(Core.isIpv4(""))
    }

    @Test
    fun ipv4PrefersWlanAndSkipsLoopback() {
        val list = listOf(
            "lo" to listOf("127.0.0.1"),
            "eth0" to listOf("198.51.100.3"),
            "wlan0" to listOf("fe80::1", "203.0.113.7")
        )
        assertEquals("203.0.113.7", Core.pickIpv4(list))
        assertEquals("198.51.100.3", Core.pickIpv4(list.filter { it.first != "wlan0" }))
        assertEquals(null, Core.pickIpv4(listOf("lo" to listOf("127.0.0.1"))))
        assertEquals(null, Core.pickIpv4(emptyList()))
    }

    @Test
    fun parseIpAddrOutput() {
        val out = """
            1: lo    inet 127.0.0.1/8 scope host lo\       valid_lft forever preferred_lft forever
            12: eth0@if3    inet 198.51.100.3/24 brd 198.51.100.255 scope global eth0
            31: wlan0    inet 203.0.113.7/24 brd 203.0.113.255 scope global wlan0\       valid_lft forever
            garbage line
        """.trimIndent()
        val parsed = Core.parseIpAddr(out)
        assertEquals(
            listOf("lo" to listOf("127.0.0.1"), "eth0" to listOf("198.51.100.3"), "wlan0" to listOf("203.0.113.7")),
            parsed
        )
        assertEquals("203.0.113.7", Core.pickIpv4(parsed))
        assertEquals(emptyList<Pair<String, List<String>>>(), Core.parseIpAddr(""))
    }

    @Test
    fun userStopKeepsReasonAfterInterruptedRead() {
        assertEquals(Core.STOP_BY_USER, Core.stopReasonAfterError(false, Core.STOP_BY_USER, "read interrupted"))
    }

    @Test
    fun errorWhileRunningIsReported() {
        assertEquals("помилка: broken pipe", Core.stopReasonAfterError(true, null, "broken pipe"))
        assertEquals("помилка: x", Core.stopReasonAfterError(false, null, "x"))
    }
}
