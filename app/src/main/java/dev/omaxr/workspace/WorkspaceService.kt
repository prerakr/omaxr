package dev.omaxr.workspace

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder

/**
 * Keeps the process at foreground priority while the terminal runs, so a coding agent keeps working
 * when the immersive activity is paused (Meta requires immersive apps to pause when the system asks).
 * Whether Horizon OS honours this while paused is one of the prototype's open questions.
 */
class WorkspaceService : Service() {
  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    val nm = getSystemService(NotificationManager::class.java)
    nm.createNotificationChannel(NotificationChannel(CHANNEL, "Workspace", NotificationManager.IMPORTANCE_LOW))
    val notification =
        Notification.Builder(this, CHANNEL)
            .setContentTitle("omaxr workspace")
            .setContentText("Linux and agents are running")
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setOngoing(true)
            .build()
    startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
    return START_STICKY
  }

  companion object {
    private const val CHANNEL = "workspace"
  }
}
