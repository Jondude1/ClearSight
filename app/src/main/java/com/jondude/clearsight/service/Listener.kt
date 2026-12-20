package com.jondude.clearsight.service

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.jondude.clearsight.brain.Item
import com.jondude.clearsight.brain.Outcome
import com.jondude.clearsight.data.Store
import com.jondude.clearsight.link.LinkServer

/**
 * Reads your phone's notifications (with your permission) and hands each one to the brain.
 * Android keeps this service running, so it also keeps the link to the glasses alive.
 */
class Listener : NotificationListenerService() {

    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        LinkServer.start(this)
    }

    override fun onListenerConnected() {
        connected = true
        LinkServer.start(this)
        CalendarReader.refresh(this, force = true)
    }

    override fun onListenerDisconnected() {
        connected = false
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        CalendarReader.refresh(this)
        val item = toItem(this, sbn) ?: return
        val last = Store.latestFor(item.key)
        // Apps re-post the same notification to update a timestamp or a count; only new words count.
        if (last != null && last.text == item.text && last.title == item.title) return
        Store.add(item)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification, rankingMap: RankingMap, reason: Int) {
        when (reason) {
            // Tapped on the phone: you wanted it.
            REASON_CLICK -> Store.clearKey(sbn.key, Outcome.OPENED)
            // Swiped away on the phone: it could have waited.
            REASON_CANCEL -> Store.clearKey(sbn.key, Outcome.DISMISSED)
            REASON_CANCEL_ALL -> Store.clearKey(sbn.key, null)
            else -> Unit
        }
    }

    companion object {
        @Volatile var connected = false

        private val SKIP_CATEGORIES = setOf(
            Notification.CATEGORY_PROGRESS, Notification.CATEGORY_TRANSPORT, Notification.CATEGORY_SERVICE,
            Notification.CATEGORY_SYSTEM, Notification.CATEGORY_NAVIGATION, Notification.CATEGORY_STATUS,
        )

        fun hasAccess(ctx: Context): Boolean {
            val flat = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners").orEmpty()
            val me = ComponentName(ctx, Listener::class.java).flattenToString()
            return flat.split(':').any { it == me }
        }

        fun toItem(ctx: Context, sbn: StatusBarNotification): Item? {
            if (sbn.packageName == ctx.packageName) return null
            val n = sbn.notification ?: return null
            if (sbn.isOngoing || n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return null
            if (n.category in SKIP_CATEGORIES) return null
            val ex = n.extras ?: return null

            val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim()
            val conversation = ex.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString().orEmpty()
            var sender = title
            var text = (ex.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: ex.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()

            // Chat apps: use the newest message and who sent it.
            val messages = if (Build.VERSION.SDK_INT >= 33) {
                ex.getParcelableArray(Notification.EXTRA_MESSAGES, android.os.Parcelable::class.java)
            } else {
                @Suppress("DEPRECATION") ex.getParcelableArray(Notification.EXTRA_MESSAGES)
            }
            messages?.lastOrNull()?.let { last ->
                val b = last as? android.os.Bundle ?: return@let
                b.getCharSequence("text")?.toString()?.let { text = it }
                val person = if (Build.VERSION.SDK_INT >= 33) {
                    b.getParcelable("sender_person", android.app.Person::class.java)
                } else {
                    @Suppress("DEPRECATION") b.getParcelable("sender_person")
                }
                (person?.name ?: b.getCharSequence("sender"))?.toString()?.let { sender = it }
            }

            if (title.isBlank() && text.isBlank()) return null
            val label = runCatching {
                val pm = ctx.packageManager
                @Suppress("DEPRECATION")
                pm.getApplicationLabel(pm.getApplicationInfo(sbn.packageName, 0)).toString()
            }.getOrElse { sbn.packageName.substringAfterLast('.') }

            return Item(
                id = "${sbn.key}#${sbn.postTime}",
                key = sbn.key,
                pkg = sbn.packageName,
                appLabel = label,
                sender = sender.ifBlank { conversation },
                title = if (conversation.isNotBlank() && conversation != sender) "$sender in $conversation" else title.ifBlank { label },
                text = text.trim().take(1500),
                time = sbn.postTime,
                category = n.category,
            )
        }
    }
}
