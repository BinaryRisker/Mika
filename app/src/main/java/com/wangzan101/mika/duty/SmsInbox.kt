package com.wangzan101.mika.duty

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Telephony
import com.wangzan101.mika.core.duty.SmsMessage
import com.wangzan101.mika.core.duty.SmsPrivacy

/** 用户点「现在读」才读收件箱。默认关，名单空则什么都不放出。敏感短信整条丢掉。 */
object SmsInbox {
    fun digest(context: Context): List<SmsMessage> {
        val app = context.applicationContext
        val enabled = DutyRuntime.smsEnabled(app)
        val senders = DutyRuntime.smsSenders(app)
        if (!enabled || senders.isEmpty()) return emptyList()
        if (app.checkSelfPermission(Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) return emptyList()
        val found = ArrayList<SmsMessage>()
        app.contentResolver.query(
            Telephony.Sms.Inbox.CONTENT_URI,
            arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
            null, null, "${Telephony.Sms.DATE} DESC",
        )?.use { cursor ->
            val address = cursor.getColumnIndex(Telephony.Sms.ADDRESS)
            val body = cursor.getColumnIndex(Telephony.Sms.BODY)
            val date = cursor.getColumnIndex(Telephony.Sms.DATE)
            var rows = 0
            while (cursor.moveToNext() && rows < 50) {
                rows++
                found += SmsMessage(
                    sender = if (address < 0) "" else cursor.getString(address).orEmpty(),
                    text = if (body < 0) "" else cursor.getString(body).orEmpty(),
                    atMs = if (date < 0) 0L else cursor.getLong(date),
                )
            }
        }
        return SmsPrivacy.digest(found, senders, enabled = true)
    }
}
