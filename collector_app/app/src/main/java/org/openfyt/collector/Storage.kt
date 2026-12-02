package org.openfyt.collector

import android.content.Context
import android.os.Environment
import android.os.StatFs
import java.io.File

object Storage {
    /** Спільна тека, яку видно у файловому менеджері; інакше — тека застосунку. */
    fun baseDir(context: Context): File {
        val shared = File(Environment.getExternalStorageDirectory(), "FYTCanbus")
        if (shared.isDirectory || shared.mkdirs()) return shared
        val fallback = context.getExternalFilesDir(null)?.let { File(it, "FYTCanbus") }
            ?: File(context.filesDir, "FYTCanbus")
        fallback.mkdirs()
        return fallback
    }

    fun newSessionDir(context: Context, now: Long = System.currentTimeMillis()): File {
        val base = baseDir(context)
        val name = Core.sessionName(now)
        var dir = File(base, name)
        var suffix = 1
        while (!dir.isDirectory && !dir.mkdirs() && suffix <= 99) {
            dir = File(base, "$name-$suffix")
            suffix++
        }
        if (!dir.isDirectory) {
            val fallback = context.getExternalFilesDir(null) ?: context.filesDir
            dir = File(File(fallback, "FYTCanbus"), name)
            dir.mkdirs()
        }
        return dir
    }

    fun freeBytes(dir: File): Long = try {
        StatFs(dir.absolutePath).availableBytes
    } catch (e: Exception) {
        Long.MAX_VALUE
    }
}
