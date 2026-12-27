package com.neuroflow.app.feature.hyperfocus.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.neuroflow.app.feature.hyperfocus.data.HyperFocusDataStore
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class UnlockTimerService : Service() {

    @Inject
    lateinit var hyperFocusDataStore: HyperFocusDataStore

    @Inject
    lateinit var hyperFocusManager: dagger.Lazy<com.neuroflow.app.feature.hyperfocus.domain.HyperFocusManager>

    private val serviceScope = CoroutineScope(Dispatchers.IO)
    private var pollingJob: Job? = null

    private val notificationManager by lazy {
        getSystemService(NOTIFICATION_SERVICE) as NotificationManager
    }

    companion object {
        const val ACTION_UNLOCK_EXPIRED = "com.neuroflow.app.UNLOCK_EXPIRED"
        private const val CHANNEL_ID = "hyperfocus_timer"
        private const val CHANNEL_NAME = "Hyper Focus Timer"
        private const val NOTIFICATION_ID = 2001
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    buildNotification("Pass active"),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(NOTIFICATION_ID, buildNotification("Pass active"))
            }
        } catch (e: Throwable) {
            Log.w("UnlockTimerService", "Unable to enter foreground on this OS state", e)
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        pollingJob?.cancel()
        pollingJob = serviceScope.launch {
            while (true) {
                delay(1_000L) // Check every second for accurate expiry
                val now = System.currentTimeMillis()
                val prefs = hyperFocusDataStore.current()
                val breakExpiresAt = prefs.activeBreakPassExpiresAtMillis
                val singlePassExpiresAt = prefs.activePassExpiresAt
                val isBreakPass = breakExpiresAt != null && breakExpiresAt > now
                val isSinglePass = singlePassExpiresAt != null && singlePassExpiresAt > now

                if (!isBreakPass && !isSinglePass) {
                    // Finalize break accumulation / clear spent pass and re-block immediately
                    runCatching { hyperFocusManager.get().expirePassIfDue(now) }
                    runCatching { hyperFocusManager.get().resyncSuspension(true) }
                    sendBroadcast(Intent(ACTION_UNLOCK_EXPIRED).setPackage(packageName))
                    stopSelf()
                    break
                } else {
                    val activeDeadline = if (isBreakPass) breakExpiresAt!! else singlePassExpiresAt!!
                    val remainingMillis = (activeDeadline - now).coerceAtLeast(0L)
                    val minutes = (remainingMillis / 60_000).toInt()
                    val seconds = ((remainingMillis % 60_000) / 1_000).toInt()
                    val text = if (isBreakPass) {
                        "Recharge break — ${minutes}m ${seconds}s remaining"
                    } else {
                        "One app open — ${minutes}m ${seconds}s remaining"
                    }
                    notificationManager.notify(NOTIFICATION_ID, buildNotification(text))
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        val channel = NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_LOW)
        notificationManager.createNotificationChannel(channel)
    }

    private fun buildNotification(text: String) =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Hyper Focus")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setOngoing(true)
            .build()
}
