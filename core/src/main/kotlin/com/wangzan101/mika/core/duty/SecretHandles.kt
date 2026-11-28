package com.wangzan101.mika.core.duty

import com.wangzan101.mika.core.tool.ToolExecution
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** 按名字取出本机存好的脚本密钥。没有这个名字就返回 null。 */
fun interface SecretVault {
    fun get(name: String): String?
}

/**
 * 脚本参数里恰好是 `secret:<name>` 的项，在沙箱外换成存好的值。
 * 交给模型和运行记录的仍是名字。没配到这个名字就失败，不跑脚本。
 * 短于 8 个字符的值不从正文里打码。
 */
object SecretHandles {
    private val TOKEN = Regex("^secret:([a-z][a-z0-9-]{0,31})$")
    const val MIN_REDACT = 8

    fun nameOk(name: String): Boolean = name.isNotEmpty() && TOKEN.matches("secret:$name")

    fun token(name: String): String = "secret:$name"

    fun parse(arg: String): String? = TOKEN.matchEntire(arg)?.groupValues?.get(1)

    sealed interface Outcome {
        data class Ok(val process: List<String>, val shown: List<String>, val used: Map<String, String>) : Outcome
        data class Missing(val name: String) : Outcome
        data class Invalid(val token: String) : Outcome
    }

    fun resolve(args: List<String>, vault: SecretVault?): Outcome {
        val process = ArrayList<String>(args.size)
        val shown = ArrayList<String>(args.size)
        val used = linkedMapOf<String, String>()
        for (arg in args) {
            val name = parse(arg)
            if (name == null) {
                if (arg.startsWith("secret:")) return Outcome.Invalid(arg)
                process += arg
                shown += arg
                continue
            }
            val value = vault?.get(name) ?: return Outcome.Missing(name)
            process += value
            shown += token(name)
            used[name] = value
        }
        return Outcome.Ok(process, shown, used)
    }

    fun redact(text: String, used: Map<String, String>): String {
        if (used.isEmpty()) return text
        return used.entries
            .filter { it.value.length >= MIN_REDACT }
            .sortedByDescending { it.value.length }
            .fold(text) { acc, (name, value) -> acc.replace(value, token(name)) }
    }

    fun redactExecution(exec: ToolExecution, used: Map<String, String>): ToolExecution {
        if (used.isEmpty()) return exec
        return exec.with(
            content = redactObject(exec.content, used),
            record = redactObject(exec.record, used),
            observations = exec.observations.map { observation ->
                observation.copy(
                    text = redact(observation.text, used),
                    authored = observation.authored?.let { redact(it, used) },
                )
            },
        )
    }

    private fun redactObject(source: JsonObject, used: Map<String, String>): JsonObject = JsonObject(source.mapValues { (_, value) ->
        val primitive = value as? JsonPrimitive
        if (primitive != null && primitive.isString) JsonPrimitive(redact(primitive.content, used)) else value
    })
}
