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
}
