package org.openfyt.collector

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class CaptureService : Service() {

    companion object {
        const val ACTION_START = "org.openfyt.collector.action.START"
        const val ACTION_STOP = "org.openfyt.collector.action.STOP"
        const val ACTION_MARKER = "org.openfyt.collector.action.MARKER"
        const val ACTION_ADB_ON = "org.openfyt.collector.action.ADB_ON"
        const val ACTION_ADB_OFF = "org.openfyt.collector.action.ADB_OFF"
        const val EXTRA_MARKER = "marker"

        private const val CHANNEL_ID = "capture"
        private const val NOTIFICATION_ID = 1
        private const val TAG = "FytCollector"
        private const val LOGCAT_CMD = "logcat -v threadtime -b all"

        @Volatile
        var running = false
            private set

        @Volatile
        var stateText = "зупинено"
            private set

        @Volatile
        var sessionPath: String? = null
            private set

        @Volatile
        var bytesWritten = 0L
            private set

        @Volatile
        var rootAvailable: Boolean? = null
            private set

        @Volatile
        var adbEnabled = false
            private set

        @Volatile
        var adbText = "ADB вимкнено"
            private set

        @Volatile
        var adbBusy = false
            private set

        fun start(context: Context) {
            val intent = Intent(context, CaptureService::class.java).setAction(ACTION_START)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.startService(Intent(context, CaptureService::class.java).setAction(ACTION_STOP))
        }

        fun marker(context: Context, name: String) {
            context.startService(Intent(context, CaptureService::class.java)
                .setAction(ACTION_MARKER).putExtra(EXTRA_MARKER, name))
        }

        fun adbOn(context: Context) {
            context.startService(Intent(context, CaptureService::class.java).setAction(ACTION_ADB_ON))
        }

        fun adbOff(context: Context) {
            context.startService(Intent(context, CaptureService::class.java).setAction(ACTION_ADB_OFF))
        }
    }

    private var worker: Thread? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var ticker: Handler? = null
    private var sessionDir: File? = null
    private var startedAt = ""
    private var stopReason = "невідомо"
    private var logIndex = 1
    private var logOut: BufferedWriter? = null
    private var logBytes = 0L
    private var process: Process? = null

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Запис CAN-логів", NotificationManager.IMPORTANCE_LOW)
        )
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stopCapture(Core.STOP_BY_USER)
            ACTION_MARKER -> {
                if (running) {
                    addMarker(intent.getStringExtra(EXTRA_MARKER) ?: "MARK")
                } else {
                    stopSelf()
                    return START_NOT_STICKY
                }
            }
            ACTION_ADB_ON -> {
                setAdb(true)
                return START_NOT_STICKY
            }
            ACTION_ADB_OFF -> {
                setAdb(false)
                return START_NOT_STICKY
            }
            else -> {
                if (!running) startCapture() else notifyState()
            }
        }
        return START_STICKY
    }

    private fun startCapture() {
        if (running) return
        running = true
        stateText = "запуск"
        Prefs.setEnabled(this, true)
        startForeground(NOTIFICATION_ID, buildNotification())
        acquireWakeLock()
        worker = thread(name = "capture") { captureLoop() }
        ticker = Handler(Looper.getMainLooper()).also { handler ->
            val task = object : Runnable {
                override fun run() {
                    if (running) {
                        notifyState()
                        handler.postDelayed(this, 5_000)
                    }
                }
            }
            handler.postDelayed(task, 5_000)
        }
    }

    private fun stopCapture(reason: String) {
        if (!running) {
            stopSelf()
            return
        }
        stopReason = reason
        running = false
        stateText = "зупинка"
        Prefs.setEnabled(this, false)
        try {
            process?.destroy()
        } catch (e: Exception) {
            Log.w(TAG, "destroy logcat", e)
        }
        notifyState()
    }

    private fun captureLoop() {
        val dir = Storage.newSessionDir(this)
        sessionDir = dir
        sessionPath = dir.absolutePath
        startedAt = timeStamp()
        logIndex = 1
        writeStatus(dir, "старт: ${dir.absolutePath}")
        try {
            logOut = openLog(dir)
            logBytes = 0
            bytesWritten = 0
            writeProps(dir)
            copyOem(dir)
            rootAvailable = probeRoot()
            stateText = if (rootAvailable == true) "запис (root)" else "запис (без root)"
            writeStatus(dir, "root=${rootAvailable}")

            val command = if (rootAvailable == true) {
                arrayOf("su", "-c", LOGCAT_CMD)
            } else {
                arrayOf("logcat", "-v", "threadtime", "-b", "all")
            }
            val proc = ProcessBuilder(*command).redirectErrorStream(true).start()
            process = proc
            val reader = BufferedReader(InputStreamReader(proc.inputStream))
            var flushCounter = 0
            var spaceCounter = 0
            while (running) {
                val line = reader.readLine() ?: break
                appendLine(line)
                flushCounter++
                if (flushCounter >= 100) {
                    logOut?.flush()
                    flushCounter = 0
                }
                spaceCounter++
                if (spaceCounter >= 2_000) {
                    spaceCounter = 0
                    if (!Core.hasRoom(Storage.freeBytes(dir))) {
                        stopReason = "мало місця на диску"
                        break
                    }
                }
            }
            if (running) stopReason = "logcat завершився"
        } catch (e: Exception) {
            val wasRunning = running
            stopReason = Core.stopReasonAfterError(wasRunning, stopReason, e.message)
            if (wasRunning) Log.e(TAG, "capture failed", e)
        } finally {
            finishSession(dir)
        }
    }

    private fun finishSession(dir: File) {
        running = false
        try {
            logOut?.flush()
            logOut?.close()
        } catch (e: Exception) {
            Log.w(TAG, "close log", e)
        }
        logOut = null
        writeStatus(dir, "зупинено: $stopReason")
        writeManifest(dir)
        stateText = "зупинено: $stopReason"
        releaseWakeLock()
        ticker?.removeCallbacksAndMessages(null)
        ticker = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun appendLine(line: String) {
        var out = logOut ?: return
        val dir = sessionDir ?: return
        if (Core.shouldRotate(logBytes)) {
            out.flush()
            out.close()
            logIndex++
            logBytes = 0
            out = openLog(dir)
            logOut = out
        }
        val data = line + "\n"
        try {
            out.write(data)
        } catch (e: Exception) {
            stopReason = "помилка запису: ${e.message}"
            running = false
            return
        }
        val size = data.toByteArray(Charsets.UTF_8).size
        logBytes += size
        bytesWritten += size
    }

    private fun openLog(dir: File): BufferedWriter =
        BufferedWriter(
            OutputStreamWriter(
                FileOutputStream(File(dir, Core.logFileName(logIndex)), true),
                Charsets.UTF_8
            ),
            64 * 1024
        )

    private fun probeRoot(): Boolean {
        return try {
            val proc = ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start()
            val finished = proc.waitFor(6, TimeUnit.SECONDS)
            val out = proc.inputStream.bufferedReader().use { it.readText() }
            if (!finished) {
                proc.destroy()
                return false
            }
            proc.exitValue() == 0 && out.contains("uid=0")
        } catch (e: Exception) {
            Log.w(TAG, "su недоступний", e)
            false
        }
    }

    /** Вмикає або вимикає ADB по TCP. Порт не зберігається між завантаженнями. */
    private fun setAdb(enable: Boolean) {
        if (adbBusy) return
        adbBusy = true
        adbText = if (enable) "ADB: вмикаю…" else "ADB: вимикаю…"
        notifyState()
        thread(name = "adb") {
            val expected = if (enable) Core.ADB_PORT.toString() else "0"
            val output = runRootOutput("${Core.adbCommand(enable)}; getprop service.adb.tcp.port")
            val reported = output?.lineSequence()
                ?.map { it.trim() }
                ?.lastOrNull { it.isNotEmpty() }
            val applied = reported == expected
            val ip = if (enable && applied) localIpv4() else null
            adbEnabled = enable && applied
            adbText = when {
                !applied -> "ADB: не вдалось (потрібен root)"
                !enable -> "ADB вимкнено"
                ip == null -> "ADB увімкнено, IP не визначено"
                else -> "ADB: ${Core.adbAddress(ip)}"
            }
            sessionDir?.let { dir ->
                writeStatus(dir, "adb " + when {
                    adbEnabled -> "on ${ip ?: "?"}:${Core.ADB_PORT}"
                    enable -> "не вдалось увімкнути"
                    else -> "off"
                })
            }
            adbBusy = false
            notifyState()
            if (!running) stopSelf()
        }
    }

    /** Виконує команду від root і повертає її вивід; null — якщо root недоступний. */
    private fun runRootOutput(command: String): String? = try {
        val proc = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
        val finished = proc.waitFor(20, TimeUnit.SECONDS)
        if (!finished) {
            proc.destroy()
            null
        } else {
            proc.inputStream.bufferedReader().use { it.readText() }
        }
    } catch (e: Exception) {
        Log.w(TAG, "root command", e)
        null
    }

    /**
     * IP ГП. Без дозволу INTERNET getNetworkInterfaces() повертає null,
     * тому основне джерело — `ip -4 -o addr show` через root.
     */
    private fun localIpv4(): String? {
        val viaJava = try {
            val interfaces: java.util.Enumeration<NetworkInterface>? =
                NetworkInterface.getNetworkInterfaces()
            interfaces?.toList().orEmpty()
                .filter { it.isUp }
                .map { nif ->
                    nif.name to nif.inetAddresses.toList()
                        .filterIsInstance<Inet4Address>()
                        .map { it.hostAddress ?: "" }
                }
                .let { Core.pickIpv4(it) }
        } catch (e: Exception) {
            Log.w(TAG, "interfaces", e)
            null
        }
        if (viaJava != null) return viaJava
        val output = runRootOutput("ip -4 -o addr show") ?: return null
        return Core.pickIpv4(Core.parseIpAddr(output))
    }

    private fun writeProps(dir: File) {
        try {
            val proc = ProcessBuilder("getprop").redirectErrorStream(true).start()
            val lines = proc.inputStream.bufferedReader().use { it.readLines() }
            proc.waitFor()
            val kept = lines.filter { line ->
                val key = line.trim().removePrefix("[").substringBefore("]")
                Core.isAllowedProp(key)
            }
            File(dir, "props.txt").writeText(kept.joinToString("\n").plus("\n"), Charsets.UTF_8)
        } catch (e: Exception) {
            writeStatus(dir, "getprop: ${e.message}")
        }
    }

    private fun copyOem(dir: File) {
        val target = File(dir, "oem")
        target.mkdirs()
        for (name in listOf("fyt.prop", "config.txt")) {
            val source = File("/oem/app/$name")
            try {
                if (source.isFile && source.canRead()) {
                    source.copyTo(File(target, name), overwrite = true)
                }
            } catch (e: Exception) {
                writeStatus(dir, "oem/$name: ${e.message}")
            }
        }
    }

    private fun addMarker(rawName: String) {
        val dir = sessionDir ?: return
        if (!running) return
        val line = Core.markerLine(
            System.currentTimeMillis(),
            SystemClock.elapsedRealtimeNanos(),
            rawName
        )
        try {
            synchronized(this) {
                File(dir, "markers.txt").appendText(line + "\n", Charsets.UTF_8)
            }
        } catch (e: Exception) {
            Log.w(TAG, "marker", e)
        }
    }

    private fun writeStatus(dir: File, message: String) {
        try {
            File(dir, "status.txt").appendText("${timeStamp()} $message\n", Charsets.UTF_8)
        } catch (e: Exception) {
            Log.w(TAG, "status", e)
        }
    }

    private fun timeStamp(): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US).format(Date())

    private fun writeManifest(dir: File) {
        try {
            val device = readDeviceProps(dir)
            val version = try {
                packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
            } catch (e: Exception) {
                "?"
            }
            val sb = StringBuilder()
            sb.append("{\n")
            sb.append("  \"schema\": ${Core.SCHEMA_VERSION},\n")
            sb.append("  \"app\": {\"package\": \"${Core.jsonEscape(packageName)}\", ")
            sb.append("\"version\": \"${Core.jsonEscape(version)}\"},\n")
            sb.append("  \"session\": {\n")
            sb.append("    \"started_at\": \"${Core.jsonEscape(startedAt)}\",\n")
            sb.append("    \"ended_at\": \"${Core.jsonEscape(timeStamp())}\",\n")
            sb.append("    \"stop_reason\": \"${Core.jsonEscape(stopReason)}\",\n")
            sb.append("    \"root\": ${rootAvailable ?: false},\n")
            sb.append("    \"command\": \"${Core.jsonEscape(if (rootAvailable == true) "su -c $LOGCAT_CMD" else LOGCAT_CMD)}\"\n")
            sb.append("  },\n")
            sb.append("  \"device\": {")
            sb.append(device.joinToString(",\n    ") { (k, v) ->
                "\n    \"${Core.jsonEscape(k)}\": \"${Core.jsonEscape(v)}\""
            })
            if (device.isNotEmpty()) sb.append("\n  ")
            sb.append("},\n")
            val files = collectFiles(dir)
            sb.append("  \"files\": [")
            sb.append(files.joinToString(",\n    ") { file ->
                "\n    {\"path\": \"${Core.jsonEscape(file.relativeTo(dir).path)}\", " +
                    "\"bytes\": ${file.length()}, \"sha256\": \"${sha256(file)}\"}"
            })
            if (files.isNotEmpty()) sb.append("\n  ")
            sb.append("]\n")
            sb.append("}\n")
            File(dir, "manifest.json").writeText(sb.toString(), Charsets.UTF_8)
        } catch (e: Exception) {
            Log.e(TAG, "manifest", e)
            writeStatus(dir, "manifest: ${e.message}")
        }
    }

    private fun readDeviceProps(dir: File): List<Pair<String, String>> {
        val props = File(dir, "props.txt")
        if (!props.isFile) return emptyList()
        return try {
            props.readLines().mapNotNull { line ->
                val key = line.trim().removePrefix("[").substringBefore("]").trim()
                val value = line.substringAfter("]: [", "").removeSuffix("]").trim()
                if (key.isEmpty() || value.isEmpty()) null else key to value
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun collectFiles(dir: File): List<File> =
        dir.walkTopDown()
            .filter { it.isFile && it.name != "manifest.json" }
            .sortedBy { it.relativeTo(dir).path }
            .toList()

    private fun sha256(file: File): String = try {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    } catch (e: Exception) {
        ""
    }

    @SuppressLint("WakelockTimeout")
    private fun acquireWakeLock() {
        val manager = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = manager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fytcollector:capture").apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, CaptureService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIcon = Icon.createWithResource(this, android.R.drawable.ic_delete)
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("FYT Canbus Collector")
            .setContentText("$stateText · ${Core.formatMegabytes(bytesWritten)}")
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(stopIcon, "Стоп", stop).build())
            .build()
    }

    private fun notifyState() {
        try {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.notify(NOTIFICATION_ID, buildNotification())
        } catch (e: Exception) {
            Log.w(TAG, "notify", e)
        }
    }
}
