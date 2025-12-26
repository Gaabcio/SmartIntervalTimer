package com.example.smartintervaltimer

import android.annotation.SuppressLint
import android.app.*
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os. IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

class TimerService : Service() {

    companion object {
        const val CHANNEL_ID = "timer_channel"
        const val NOTIFICATION_ID = 1

        const val ACTION_PAUSE = "com.example.smartintervaltimer. PAUSE"
        const val ACTION_RESUME = "com.example. smartintervaltimer.RESUME"
        const val ACTION_STOP = "com.example.smartintervaltimer.STOP"

        const val EXTRA_PHASE = "phase"
        const val EXTRA_REMAINING_TIME = "remaining_time"
        const val EXTRA_TOTAL_TIME = "total_time"
        const val EXTRA_IS_PAUSED = "is_paused"
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    @SuppressLint("ForegroundServiceType")
    override fun onStartCommand(intent: Intent?, flags: Int, startId:  Int): Int {
        when (intent?.action) {
            ACTION_PAUSE -> {
                sendBroadcast(Intent("TIMER_ACTION_PAUSE"))
            }
            ACTION_RESUME -> {
                sendBroadcast(Intent("TIMER_ACTION_RESUME"))
            }
            ACTION_STOP -> {
                sendBroadcast(Intent("TIMER_ACTION_STOP"))
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                val phase = intent?. getStringExtra(EXTRA_PHASE) ?: "Trening"
                val remainingTime = intent?.getStringExtra(EXTRA_REMAINING_TIME) ?: "00:00"
                val totalTime = intent?.getStringExtra(EXTRA_TOTAL_TIME) ?: "00:00"
                val isPaused = intent?.getBooleanExtra(EXTRA_IS_PAUSED, false) ?: false

                val notification = buildNotification(phase, remainingTime, totalTime, isPaused)
                startForeground(NOTIFICATION_ID, notification)
            }
        }
        return START_STICKY
    }

    private fun createNotificationChannel() {
        if (Build.VERSION. SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Trening Timer",
                NotificationManager. IMPORTANCE_LOW
            ).apply {
                description = "Powiadomienia treningu interwałowego"
                setShowBadge(false)
            }
            val notificationManager = getSystemService(NotificationManager::class.java)
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(
        phase: String,
        remainingTime: String,
        totalTime: String,
        isPaused: Boolean
    ): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPendingIntent = PendingIntent. getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Przyciski akcji
        val pauseResumeIntent = Intent(this, TimerService::class.java).apply {
            action = if (isPaused) ACTION_RESUME else ACTION_PAUSE
        }
        val pauseResumePendingIntent = PendingIntent.getService(
            this, 1, pauseResumeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, TimerService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this, 2, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val pauseResumeIcon = if (isPaused) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause
        val pauseResumeText = if (isPaused) "Wznów" else "Pauza"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(phase)
            .setContentText("Pozostało: $remainingTime  •  Łącznie: $totalTime")
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setOngoing(true)
            .setContentIntent(openPendingIntent)
            .addAction(pauseResumeIcon, pauseResumeText, pauseResumePendingIntent)
            .addAction(android.R.drawable. ic_delete, "Stop", stopPendingIntent)
            .setStyle(NotificationCompat.BigTextStyle()
                .bigText("$phase\nPozostało: $remainingTime\nCałkowity czas: $totalTime"))
            .setPriority(NotificationCompat. PRIORITY_LOW)
            .setVisibility(NotificationCompat. VISIBILITY_PUBLIC) // Widoczne na ekranie blokady
            .build()
    }
}