package dev.micbypass.system

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.media.AudioManager
import android.os.Process
import dev.micbypass.core.FgEvent
import dev.micbypass.core.ForegroundTracker

class ForegroundMonitor(private val context: Context) {
    private val usm = context.getSystemService(UsageStatsManager::class.java)
    private val am = context.getSystemService(AudioManager::class.java)
    private var current: String? = null
    private var lastQuery = 0L

    fun hasUsageAccess(): Boolean {
        val ops = context.getSystemService(AppOpsManager::class.java)
        val mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        return if (mode == AppOpsManager.MODE_DEFAULT) {
            context.checkSelfPermission(android.Manifest.permission.PACKAGE_USAGE_STATS) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        } else {
            mode == AppOpsManager.MODE_ALLOWED
        }
    }

    fun poll(): String? {
        val now = System.currentTimeMillis()
        val from = if (lastQuery == 0L) now - BOOTSTRAP_WINDOW_MS else lastQuery - OVERLAP_MS
        val events = ArrayList<FgEvent>()
        runCatching {
            val result = usm.queryEvents(from, now)
            val e = UsageEvents.Event()
            while (result.hasNextEvent()) {
                result.getNextEvent(e)
                if (e.eventType == UsageEvents.Event.ACTIVITY_RESUMED) {
                    events += FgEvent(e.packageName, e.eventType, e.timeStamp)
                }
            }
        }
        lastQuery = now
        current = ForegroundTracker.reduce(current, events)
        return current
    }

    /** AudioRecordingConfiguration.getClientPackageName 是系统 API，只有特权调用方拿得到真实包名。 */
    fun recordingPackages(): Set<String> = am.activeRecordingConfigurations.mapNotNull {
        Reflect.call(it, "getClientPackageName").getOrNull() as? String
    }.toSet()

    private companion object {
        const val BOOTSTRAP_WINDOW_MS = 10 * 60 * 1000L
        const val OVERLAP_MS = 1000L
    }
}
