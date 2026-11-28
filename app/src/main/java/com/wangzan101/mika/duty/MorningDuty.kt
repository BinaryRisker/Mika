package com.wangzan101.mika.duty

import android.Manifest
import android.app.AlarmManager
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import com.wangzan101.mika.core.duty.CalendarEvent
import com.wangzan101.mika.core.duty.MorningSnapshot
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 早晨安排只读今天的日历和下一个闹钟。没有日历权限时不覆盖已有快照。 */
object MorningDuty {
    private val CLOCK = DateTimeFormatter.ofPattern("H:mm")

    sealed interface Collect {
        data object Unreadable : Collect
        data class Ready(val snapshot: MorningSnapshot) : Collect
    }

    fun collect(context: Context, nowMs: Long = System.currentTimeMillis()): Collect {
        val app = context.applicationContext
        if (app.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            return Collect.Unreadable
        }
        val zone = ZoneId.systemDefault()
        val day = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        return Collect.Ready(MorningSnapshot(day.toString(), readEvents(app, zone, day), readAlarm(app, zone)))
    }

    private fun readEvents(context: Context, zone: ZoneId, day: java.time.LocalDate): List<CalendarEvent> {
        val start = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().apply {
            android.content.ContentUris.appendId(this, start)
            android.content.ContentUris.appendId(this, end)
        }.build()
        val projection = arrayOf(
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.EVENT_LOCATION,
            CalendarContract.Instances.CALENDAR_DISPLAY_NAME,
        )
        val events = ArrayList<CalendarEvent>()
        context.contentResolver.query(uri, projection, null, null, "${CalendarContract.Instances.BEGIN} ASC")?.use { cursor ->
            val title = cursor.getColumnIndex(CalendarContract.Instances.TITLE)
            val begin = cursor.getColumnIndex(CalendarContract.Instances.BEGIN)
            val finish = cursor.getColumnIndex(CalendarContract.Instances.END)
            val allDay = cursor.getColumnIndex(CalendarContract.Instances.ALL_DAY)
            val location = cursor.getColumnIndex(CalendarContract.Instances.EVENT_LOCATION)
            val calendar = cursor.getColumnIndex(CalendarContract.Instances.CALENDAR_DISPLAY_NAME)
            while (cursor.moveToNext()) {
                val wholeDay = allDay >= 0 && cursor.getInt(allDay) == 1
                events += CalendarEvent(
                    title = cursor.text(title),
                    start = if (wholeDay) "all-day" else clock(cursor.getLong(begin), zone),
                    end = if (wholeDay) "" else clock(cursor.getLong(finish), zone),
                    allDay = wholeDay,
                    location = cursor.text(location),
                    calendar = cursor.text(calendar),
                )
            }
        }
        return events
    }

    private fun readAlarm(context: Context, zone: ZoneId): String? {
        val next = context.getSystemService(AlarmManager::class.java).nextAlarmClock ?: return null
        return clock(next.triggerTime, zone)
    }

    private fun clock(ms: Long, zone: ZoneId) = Instant.ofEpochMilli(ms).atZone(zone).format(CLOCK)

    private fun android.database.Cursor.text(index: Int) = if (index < 0 || isNull(index)) "" else getString(index).orEmpty()
}
