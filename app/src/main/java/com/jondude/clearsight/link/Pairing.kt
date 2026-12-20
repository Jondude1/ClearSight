package com.jondude.clearsight.link

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.jondude.clearsight.MainActivity
import com.jondude.clearsight.R
import com.jondude.clearsight.data.Store
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Pairing: the glasses ask to connect, the phone asks you, and only then do they get a token.
 * So no other app on the phone can read your notifications through the link.
 */
object Pairing {
    private const val CHANNEL = "pairing"
    private const val NOTE_ID = 8738
    private const val ACTION = "com.jondude.clearsight.PAIR"
    private const val TTL = 5 * 60_000L

    private class Ask(val at: Long, @Volatile var token: String? = null, @Volatile var denied: Boolean = false)
    private val asks = ConcurrentHashMap<String, Ask>()

    /** The request waiting for you, shown in the app as well as in the notification. */
    val waiting = MutableStateFlow<String?>(null)

    fun request(ctx: Context): String {
        val now = System.currentTimeMillis()
        asks.entries.removeIf { now - it.value.at > TTL }
        val id = UUID.randomUUID().toString()
        asks[id] = Ask(now)
        waiting.value = id
        notify(ctx, id)
        return id
    }

    /** null while waiting, "" when you said no, else the token (handed out once). */
    fun result(id: String): String? {
        val a = asks[id] ?: return ""
        if (a.denied) return ""
        val t = a.token ?: return null
        asks.remove(id)
        return t
    }

    fun answer(ctx: Context, id: String, allow: Boolean) {
        val a = asks[id] ?: return
        if (allow) a.token = Store.newToken() else a.denied = true
        if (waiting.value == id) waiting.value = null
        NotificationManagerCompat.from(ctx).cancel(NOTE_ID)
    }

    @android.annotation.SuppressLint("MissingPermission") // Checked just below for Android 13 and later.
    private fun notify(ctx: Context, id: String) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, ctx.getString(R.string.channel_pairing), NotificationManager.IMPORTANCE_HIGH))
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        fun action(allow: Boolean) = PendingIntent.getBroadcast(
            ctx, if (allow) 1 else 2,
            Intent(ctx, PairReceiver::class.java).setAction(ACTION).putExtra("id", id).putExtra("allow", allow),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val open = PendingIntent.getActivity(ctx, 3, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_clearsight)
            .setContentTitle(ctx.getString(R.string.pair_title))
            .setContentText(ctx.getString(R.string.pair_text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setTimeoutAfter(TTL)
            .addAction(0, ctx.getString(R.string.pair_allow), action(true))
            .addAction(0, ctx.getString(R.string.pair_deny), action(false))
            .build()
        NotificationManagerCompat.from(ctx).notify(NOTE_ID, n)
    }

    class PairReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != ACTION) return
            answer(context, intent.getStringExtra("id") ?: return, intent.getBooleanExtra("allow", false))
        }
    }
}
