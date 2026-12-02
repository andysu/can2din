package org.openfyt.collector

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Логіка без залежностей від Android: покрита JVM-тестами. */
object Core {
    const val MAX_LOG_BYTES = 100L * 1024 * 1024
    const val MIN_FREE_BYTES = 300L * 1024 * 1024
    const val SCHEMA_VERSION = 1
    const val ADB_PORT = 5555
    const val STOP_BY_USER = "зупинено користувачем"

    private val MARKER_CLEAN = Regex("[^A-Z0-9_]+")
    private val PROP_PREFIXES = listOf(
        "ro.build.", "ro.product.", "ro.fyt", "ro.syu", "persist.syu.",
        "ro.board.", "ro.hardware", "ro.config.", "ro.revision",
        "ro.vendor.", "gsm.version.baseband", "ro.boot.hardware",
        "ro.boot.verifiedbootstate",
    )
    private val PROP_BLOCKED = listOf("serial", "mac", "android_id", "imei", "iccid")

    fun sessionName(epochMillis: Long, tz: TimeZone = TimeZone.getDefault()): String {
        val fmt = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
        fmt.timeZone = tz
        return "session-" + fmt.format(Date(epochMillis))
    }

    fun logFileName(index: Int): String = String.format(Locale.US, "logcat-%04d.txt", index)

    fun markerLine(epochMillis: Long, uptimeNanos: Long, rawName: String): String =
        "#MARK $epochMillis $uptimeNanos ${markerName(rawName)}"

    fun markerName(raw: String): String {
        val cleaned = MARKER_CLEAN.replace(raw.trim().uppercase(Locale.US), "_").trim('_')
        return if (cleaned.isEmpty()) "UNKNOWN" else cleaned
    }

    fun jsonEscape(value: String): String = buildString {
        for (c in value) {
            when (c) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (c < ' ') append(String.format(Locale.US, "\\u%04x", c.code)) else append(c)
            }
        }
    }

    fun isAllowedProp(key: String): Boolean {
        val lower = key.trim().lowercase(Locale.US)
        if (lower.isEmpty()) return false
        if (PROP_BLOCKED.any { it in lower }) return false
        return PROP_PREFIXES.any { lower.startsWith(it) }
    }

    fun shouldRotate(writtenBytes: Long, limitBytes: Long = MAX_LOG_BYTES): Boolean =
        limitBytes > 0 && writtenBytes >= limitBytes

    fun hasRoom(freeBytes: Long, minFreeBytes: Long = MIN_FREE_BYTES): Boolean =
        freeBytes >= minFreeBytes

    fun formatMegabytes(bytes: Long): String =
        String.format(Locale.US, "%.1f МБ", bytes / 1024.0 / 1024.0)

    /** Команда для root-шелла: відкрити або закрити TCP-порт adbd. */
    fun adbCommand(enable: Boolean): String =
        "setprop service.adb.tcp.port ${if (enable) ADB_PORT else 0}; stop adbd; start adbd"

    fun adbAddress(ip: String, port: Int = ADB_PORT): String = "$ip:$port"

    fun isIpv4(value: String): Boolean {
        val parts = value.trim().split(".")
        if (parts.size != 4) return false
        return parts.all { part ->
            part.isNotEmpty() && part.length <= 3 && part.all { it.isDigit() } && part.toInt() in 0..255
        }
    }

    /**
     * Адреса для підключення: спершу wlan, далі eth, далі будь-який не-loopback IPv4.
     * Чиста функція, тому покрита тестами без Android.
     */
    fun pickIpv4(interfaces: List<Pair<String, List<String>>>): String? {
        for (preferred in listOf("wlan0", "wlan1", "eth0")) {
            val found = interfaces.firstOrNull { it.first == preferred }
                ?.second?.firstOrNull { isIpv4(it) }
            if (found != null) return found.trim()
        }
        for ((name, addresses) in interfaces) {
            if (name == "lo") continue
            val found = addresses.firstOrNull { isIpv4(it) && !it.trim().startsWith("127.") }
            if (found != null) return found.trim()
        }
        return null
    }

    /**
     * Розбір виводу `ip -4 -o addr show` у пари (інтерфейс, адреси).
     * Рядок: `3: wlan0    inet 198.51.100.7/24 brd ... scope global wlan0`.
     */
    fun parseIpAddr(output: String): List<Pair<String, List<String>>> {
        val result = LinkedHashMap<String, MutableList<String>>()
        for (line in output.lineSequence()) {
            val parts = line.trim().split(Regex("\\s+"))
            val inet = parts.indexOf("inet")
            if (parts.size < 4 || inet < 2 || inet + 1 >= parts.size) continue
            val name = parts[1].removeSuffix(":").substringBefore("@")
            val address = parts[inet + 1].substringBefore("/")
            if (isIpv4(address)) result.getOrPut(name) { mutableListOf() }.add(address)
        }
        return result.map { it.key to it.value.toList() }
    }

    /**
     * Причина зупинки після винятку в циклі читання logcat.
     * Якщо запис уже зупинено (stillRunning = false), виняток — наслідок destroy() процесу
     * (напр. «read interrupted»), і причину, задану при зупинці, треба зберегти.
     */
    fun stopReasonAfterError(stillRunning: Boolean, current: String?, message: String?): String =
        if (!stillRunning && !current.isNullOrBlank()) current else "помилка: $message"
}
