package org.openfyt.collector

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        if (!Prefs.enabled(context)) return
        try {
            CaptureService.start(context)
        } catch (e: Exception) {
            Log.e("FytCollector", "boot start", e)
        }
    }
}
