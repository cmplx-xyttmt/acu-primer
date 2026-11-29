package xyz.cmplx.recall

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Push notifications from the job agent (Hacksgiving piece 4). The path: the agent on the Sprite calls
 * the Worker's /api/agent/notify through the Sprites gateway; the Worker sends a Firebase Cloud
 * Messaging message to every phone that registered its token (POST /api/devices); a tap opens the
 * Jobs tab.
 *
 * When the app is in the background Android shows the notification itself, and a tap starts
 * MainActivity with the message's data (`open` = "jobs") as intent extras. In the foreground Firebase
 * hands the message to [PushService.onMessageReceived] instead, and we show it the same way.
 */
object Push {
    const val CHANNEL = "jobs"
    const val EXTRA_OPEN = "open"

    fun createChannel(context: Context) {
        val channel = NotificationChannel(CHANNEL, "Job agent", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "When the job agent finishes a scan"
        }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    /** This phone's current push token. Suspends until Firebase has one. */
    suspend fun token(): String = suspendCancellableCoroutine { cont ->
        FirebaseMessaging.getInstance().token
            .addOnSuccessListener { cont.resume(it) }
            .addOnFailureListener { cont.resumeWithException(it) }
    }

    fun show(context: Context, title: String, body: String, open: String) {
        val intent = Intent(context, MainActivity::class.java)
            .putExtra(EXTRA_OPEN, open)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val tap = PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(tap)
            .build()
        runCatching { context.getSystemService(NotificationManager::class.java).notify(1, n) }
    }
}

class PushService : FirebaseMessagingService() {
    /** Firebase gave this phone a new token: forget the one the server has, so the app sends this one. */
    override fun onNewToken(token: String) {
        Store(applicationContext).pushTokenSent = null
    }

    /** A message while the app is open (in the background Android shows it without calling this). */
    override fun onMessageReceived(message: RemoteMessage) {
        val title = message.notification?.title ?: message.data["title"] ?: "Job agent"
        val body = message.notification?.body ?: message.data["body"] ?: ""
        Push.show(applicationContext, title, body, message.data[Push.EXTRA_OPEN] ?: "jobs")
    }
}
