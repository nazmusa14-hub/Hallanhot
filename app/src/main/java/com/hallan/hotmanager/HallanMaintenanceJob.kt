package com.hallan.hotmanager

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Environment
import java.io.File

/**
 * Native Android JobScheduler periodic maintenance task.
 * Runs quietly while charging/idle to refresh the Smart SQLite Index
 * and safely remove stale `.tmp` / `.cache` / `.thumbnails` residual junk.
 */
class HallanMaintenanceJob : JobService() {
    companion object {
        const val JOB_ID = 9410
        private const val PREF_ENABLED = "auto_maintenance_enabled"

        fun isEnabled(c: Context): Boolean = U.prefs(c).getBoolean(PREF_ENABLED, false)

        fun setEnabled(c: Context, enabled: Boolean): Boolean {
            U.prefs(c).edit().putBoolean(PREF_ENABLED, enabled).apply()
            val js = c.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return false
            if (!enabled) {
                js.cancel(JOB_ID)
                return true
            }
            val info = JobInfo.Builder(JOB_ID, ComponentName(c, HallanMaintenanceJob::class.java))
                .setPeriodic(24L * 60L * 60L * 1000L)
                .setRequiresCharging(true)
                .setPersisted(true)
                .build()
            return js.schedule(info) == JobScheduler.RESULT_SUCCESS
        }

        fun cleanResidualCache(c: Context): Long {
            var freed = 0L
            // Safe internal cache cleanup
            c.cacheDir?.listFiles()?.forEach { f ->
                if (f.name.startsWith("wp_import_tmp") || f.name.endsWith(".tmp")) {
                    freed += f.length()
                    runCatching { f.deleteRecursively() }
                }
            }
            val sd = Environment.getExternalStorageDirectory()
            val thumbDir = File(sd, "DCIM/.thumbnails")
            if (thumbDir.exists()) {
                thumbDir.listFiles()?.forEach { f ->
                    if (f.isFile && System.currentTimeMillis() - f.lastModified() > 7L * 86_400_000L) {
                        freed += f.length()
                        runCatching { f.delete() }
                    }
                }
            }
            U.prefs(c).edit().putLong("last_clean_ms", System.currentTimeMillis()).putLong("last_clean_bytes", freed).apply()
            return freed
        }
    }

    override fun onStartJob(params: JobParameters?): Boolean {
        Thread {
            runCatching { cleanResidualCache(this) }
            SmartIndexDb.rebuildIndex(this, runOcr = true, maxOcrImages = 20) { _, _ ->
                jobFinished(params, false)
            }
        }.start()
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean = true
}
