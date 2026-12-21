package com.immichframe.immichframe

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/**
 * Runs the embedded cloudflared binary:
 *  - `access tcp` exposes the Access-protected ImmichFrame server on 127.0.0.1
 *  - `tunnel run` connects this device to its own tunnel for remote ADB
 * Each process is restarted with backoff if it exits.
 */
class CloudflaredService : Service() {
    @Volatile
    private var running = false
    private val processes = ConcurrentHashMap<String, Process>()
    private val workers = mutableListOf<Thread>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startInForeground()
        val binary = File(applicationInfo.nativeLibraryDir, "libcloudflared.so")
        val specs = CloudflaredConfig.from(this).processes(binary.path)
        if (!binary.canExecute() || specs.isEmpty()) {
            Log.e(TAG, "cloudflared is not available for this device ABI or not configured")
            stopSelf()
            return
        }
        running = true
        specs.forEach { spec ->
            workers += thread(name = "cloudflared-${spec.name}", isDaemon = true) { supervise(spec) }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        running = false
        workers.forEach { it.interrupt() }
        processes.values.forEach { it.destroy() }
        super.onDestroy()
    }

    private fun supervise(spec: CloudflaredConfig.ProcessSpec) {
        var backoffMs = MIN_BACKOFF_MS
        while (running) {
            val startedAt = SystemClock.elapsedRealtime()
            try {
                val builder = ProcessBuilder(spec.args).redirectErrorStream(true)
                builder.environment().apply {
                    put("HOME", filesDir.path)
                    putAll(spec.env)
                }
                val process = builder.start()
                processes[spec.name] = process
                if (!running) process.destroy()
                process.inputStream.bufferedReader().forEachLine { Log.i(TAG, "[${spec.name}] $it") }
                Log.w(TAG, "cloudflared ${spec.name} exited with code ${process.waitFor()}")
            } catch (e: IOException) {
                Log.e(TAG, "cloudflared ${spec.name} failed", e)
            } catch (_: InterruptedException) {
                return
            }
            if (SystemClock.elapsedRealtime() - startedAt > STABLE_RUN_MS) backoffMs = MIN_BACKOFF_MS
            try {
                Thread.sleep(backoffMs)
            } catch (_: InterruptedException) {
                return
            }
            backoffMs = (backoffMs * 2).coerceAtMost(MAX_BACKOFF_MS)
        }
    }

    private fun startInForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, getString(R.string.cloudflared_channel), NotificationManager.IMPORTANCE_MIN)
            )
        }
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.immich_frame_monochrome)
            .setContentTitle(getString(R.string.cloudflared_notification))
            .setOngoing(true)
            .build()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    /** Restarts remote access after reboot and after an app update (e.g. `adb install -r`). */
    class StartReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
                start(context)
            }
        }
    }

    companion object {
        private const val TAG = "Cloudflared"
        private const val CHANNEL_ID = "cloudflared"
        private const val NOTIFICATION_ID = 7001
        private const val MIN_BACKOFF_MS = 2_000L
        private const val MAX_BACKOFF_MS = 60_000L
        private const val STABLE_RUN_MS = 60_000L

        fun start(context: Context) {
            if (!CloudflaredConfig.from(context).isEnabled) return
            try {
                ContextCompat.startForegroundService(context, Intent(context, CloudflaredService::class.java))
            } catch (e: IllegalStateException) {
                // Android 12+ blocks starting from the background; boot/update/activity starts are allowed.
                Log.w(TAG, "Could not start cloudflared service", e)
            }
        }
    }
}
