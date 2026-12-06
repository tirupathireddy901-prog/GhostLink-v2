package app.ghostlink

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

/** Android does not permit an app to silently resume MediaProjection after reboot.
 * This receiver posts a reminder so the owner can reopen GhostLink and approve sharing again.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("resume", "GhostLink reminders", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(
            context, 30, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = Notification.Builder(context, "resume")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("GhostLink is ready")
            .setContentText("Open GhostLink and approve screen sharing if you want to start a new session.")
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        nm.notify(30, notification)
    }
}
