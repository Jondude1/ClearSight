package com.jondude.clearsight.service

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import com.jondude.clearsight.brain.CalEvent
import com.jondude.clearsight.data.Store

/** Reads the next day of your phone's calendar, so the glasses know what's next and when you're in a meeting. */
object CalendarReader {
    private var lastRead = 0L

    fun allowed(ctx: Context) =
        ctx.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    /** Refreshes [Store.events] at most once a minute unless [force]. */
    fun refresh(ctx: Context, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastRead < 60_000) return
        lastRead = now
        if (!allowed(ctx)) {
            Store.events.value = emptyList()
            return
        }
        Store.events.value = runCatching { read(ctx, now) }.getOrDefault(Store.events.value)
        Store.tickMode(now)
    }

    private fun read(ctx: Context, now: Long): List<CalEvent> {
        val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(builder, now - 3 * 3_600_000L)
        ContentUris.appendId(builder, now + 24 * 3_600_000L)
        val cols = arrayOf(
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.EVENT_LOCATION,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.AVAILABILITY,
            CalendarContract.Instances.SELF_ATTENDEE_STATUS,
        )
        val out = mutableListOf<CalEvent>()
        ctx.contentResolver.query(builder.build(), cols, null, null, "${CalendarContract.Instances.BEGIN} ASC")?.use { c ->
            while (c.moveToNext()) {
                val allDay = c.getInt(4) == 1
                val free = c.getInt(5) == CalendarContract.Events.AVAILABILITY_FREE
                val declined = c.getInt(6) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED
                if (allDay || free || declined) continue
                out += CalEvent(
                    title = c.getString(0).orEmpty().ifBlank { "Busy" },
                    begin = c.getLong(1),
                    end = c.getLong(2),
                    location = c.getString(3).orEmpty(),
                )
            }
        }
        return out
    }
}
