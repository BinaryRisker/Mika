package com.wangzan101.mika.duty

import android.content.Context
import android.util.Base64
import com.wangzan101.mika.core.duty.SecretHandles
import com.wangzan101.mika.core.duty.SecretVault
import com.wangzan101.mika.settings.KeystoreKeyCipher
import org.json.JSONObject

/**
 * 脚本密钥只存在这台手机的密钥库里。名字可以列出来，值保存后再也不显示。
 * 脚本在沙箱外拿到值；模型和运行记录只看见 secret:名字。
 */
class ScriptSecretStore(context: Context) : SecretVault {
    private val prefs = context.applicationContext.getSharedPreferences(DutyRuntime.PREFS, Context.MODE_PRIVATE)
    private val cipher by lazy { KeystoreKeyCipher(ALIAS) }

    override fun get(name: String): String? {
        val raw = read()[name] ?: return null
        return runCatching {
            String(cipher.decrypt(Base64.decode(raw, Base64.NO_WRAP)), Charsets.UTF_8)
        }.getOrNull()
    }

    fun names(): Set<String> = read().keys

    fun put(name: String, value: String): Boolean {
        if (!SecretHandles.nameOk(name) || value.isEmpty()) return false
        val encoded = Base64.encodeToString(cipher.encrypt(value.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        val next = read().toMutableMap()
        next[name] = encoded
        prefs.edit().putString(KEY, JSONObject(next as Map<*, *>).toString()).apply()
        return true
    }

    fun remove(name: String) {
        val next = read().toMutableMap()
        if (next.remove(name) == null) return
        prefs.edit().putString(KEY, JSONObject(next as Map<*, *>).toString()).apply()
    }

    private fun read(): Map<String, String> {
        val raw = prefs.getString(KEY, null) ?: return emptyMap()
        return runCatching {
            val json = JSONObject(raw)
            json.keys().asSequence().associateWith { json.getString(it) }
        }.getOrDefault(emptyMap())
    }

    private companion object {
        const val KEY = "script_secrets"
        const val ALIAS = "mika-script-secrets"
    }
}
