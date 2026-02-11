package com.smart.smartintervaltimer

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.media.app.NotificationCompat as MediaNotificationCompat

class TimerService : Service() {

    companion object {
        const val CHANNEL_ID = "timer_channel"
        const val NOTIFICATION_ID = 1

        const val ACTION_PAUSE = "com.timer.smartintervaltimer.PAUSE"
        const val ACTION_RESUME = "com.timer.smartintervaltimer.RESUME"
        const val ACTION_STOP = "com.timer.smartintervaltimer.STOP"

        const val EXTRA_PHASE = "phase"
        const val EXTRA_REMAINING_TIME = "remaining_time"
        const val EXTRA_TOTAL_TIME = "total_time"
        const val EXTRA_IS_PAUSED = "is_paused"
        const val EXTRA_NOTIFICATION_TEXT = "notification_text"
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    @SuppressLint("ForegroundServiceType")
    override fun onStartCommand(intent: Intent?, flags:  Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE -> {
                val broadcastIntent = Intent("TIMER_ACTION_PAUSE").apply {
                    setPackage(packageName)
                }
                sendBroadcast(broadcastIntent)
            }
            ACTION_RESUME -> {
                val broadcastIntent = Intent("TIMER_ACTION_RESUME").apply {
                    setPackage(packageName)
                }
                sendBroadcast(broadcastIntent)
            }
            ACTION_STOP -> {
                val broadcastIntent = Intent("TIMER_ACTION_STOP").apply {
                    setPackage(packageName)
                }
                sendBroadcast(broadcastIntent)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                } else {
                    @Suppress("DEPRECATION")
                    stopForeground(true)
                }
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                val phase = intent?. getStringExtra(EXTRA_PHASE) ?: "Trening"
                val remainingTime = intent?.getStringExtra(EXTRA_REMAINING_TIME) ?: "00:00"
                val totalTime = intent?.getStringExtra(EXTRA_TOTAL_TIME) ?: "00:00"
                val notificationText = intent?.getStringExtra(EXTRA_NOTIFICATION_TEXT) ?: ""
                val isPaused = intent?.getBooleanExtra(EXTRA_IS_PAUSED, false) ?: false

                val notification = buildNotification(phase, remainingTime, totalTime, notificationText, isPaused)
                startForeground(NOTIFICATION_ID, notification)
            }
        }
        return START_STICKY
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Trening Timer",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Powiadomienia treningu interwałowego"
                setShowBadge(false)
                lockscreenVisibility = Notification. VISIBILITY_PUBLIC
                enableLights(false)
                enableVibration(false)
            }
            val notificationManager = getSystemService(NotificationManager::class.java)
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(
        phase: String,
        remainingTime: String,
        totalTime: String,
        notificationText: String,
        isPaused: Boolean
    ): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPendingIntent = PendingIntent. getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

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
        val stopPendingIntent = PendingIntent. getService(
            this, 2, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent. FLAG_IMMUTABLE
        )

        val pauseResumeIcon = if (isPaused) {
            android.R.drawable.ic_media_play
        } else {
            android.R.drawable.ic_media_pause
        }
        val pauseResumeText = if (isPaused) getString(R.string.timer_action_resume) else getString(R.string.timer_action_pause)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(phase)
            .setContentText(notificationText)
            .setSubText("Smart Interval Timer")
            .setContentIntent(openPendingIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat. PRIORITY_HIGH)
            .setVisibility(NotificationCompat. VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat. CATEGORY_WORKOUT)
            .setShowWhen(false)
            .setOnlyAlertOnce(true)
            .setAutoCancel(false)
            .setColorized(true)
            .setColor(0xFF00BCD4.toInt())
            .addAction(pauseResumeIcon, pauseResumeText, pauseResumePendingIntent)
            .addAction(android.R.drawable.ic_delete, getString(R.string.timer_action_stop), stopPendingIntent)

            .setStyle(
                MediaNotificationCompat.MediaStyle()
                    .setShowActionsInCompactView(0, 1)  // Pokaż OBA przyciski w zwiniętym widoku
            )
            .build()
    }
}