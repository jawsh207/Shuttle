package app.shuttle.assistant.llm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import app.shuttle.assistant.MainActivity
import app.shuttle.assistant.R

/**
 * Keeps Shuttle running while the model writes an answer, so the answer finishes (and is
 * saved to its chat) even after the app is closed or the user switches apps. Android may stop
 * a closed app's work at any moment; a foreground service with a quiet "Answering…"
 * notification tells it not to.
 *
 * Started and stopped by the assistant as the model starts and finishes. On Android 14+ it's
 * a "short service" (no extra permission, a few minutes at most, which is plenty for an
 * answer); the work itself runs where it always did ([LocalModel]'s thread).
 */
class AnswerService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Answering", NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle("Shuttle is answering…")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        runCatching {
            if (Build.VERSION.SDK_INT >= 34) startForeground(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE)
            else startForeground(ID, notification)
        }.onFailure { stopSelf() }
        return START_NOT_STICKY
    }

    // A short service's time is up: the answer keeps going, just without the notification.
    override fun onTimeout(startId: Int) {
        stopSelf()
    }

    companion object {
        private const val CHANNEL = "answering"
        private const val ID = 7

        fun start(context: Context) {
            runCatching { context.startForegroundService(Intent(context, AnswerService::class.java)) }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, AnswerService::class.java)) }
        }
    }
}
