package com.wangzan101.mika.core.duty

/** 一条短信。敏感的整条丢掉，结果里不出现，也不写「有一条被丢弃」。 */
data class SmsMessage(val sender: String, val text: String, val atMs: Long)

/**
 * 短信摘要。默认关，名单为空。验证码、密码、卡号整条丢掉。
 * 这是收件摘要，不是短信登录。
 */
object SmsPrivacy {
    private val CODE = Regex("(?i)(验证码|校验码|动态码|短信码|otp|one[- ]time|verification code)")
    private val PASSWORD = Regex("(?i)(密码|口令|password|passcode)")
    private val CARD = Regex("(?i)(卡号|银行卡|信用卡)|\\b(?:\\d[ -]?){13,19}\\b")

    fun sensitive(text: String): Boolean = CODE.containsMatchIn(text) || PASSWORD.containsMatchIn(text) || CARD.containsMatchIn(text)

    fun digest(messages: List<SmsMessage>, senders: Set<String>, enabled: Boolean): List<SmsMessage> {
        if (!enabled || senders.isEmpty()) return emptyList()
        return messages.filter { it.sender in senders && !sensitive(it.text) }
    }
}
