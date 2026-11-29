package com.carlife.mirror.root

import android.content.Context
import java.security.SecureRandom

/**
 * 每次安装一份的激活令牌，把 PC/root 侧的一次激活绑定到本应用。
 *
 * 应用自己生成（SecureRandom 128 bit）并存在私有存储里，只在拼好的命令里出现一次；
 * instrumentation 在 adopt 任何权限之前做常量时间比对 —— 所以不需要 `run-as`，也不需要 debug 包。
 * 故意不"用一次就换"：重启之后同一条命令依然有效，换令牌是显式操作 [regenerate]。
 *
 * 说明：命令拼装以前委托给 Java 的 `ManualAccessPolicy`，改成这里自己拼 —— Kotlin 引用那个
 * Java 类在 CI 上解析不到（javac 失败时整个类的符号对 kotlinc 不可见），自己拼既少一层耦合，
 * 又让命令格式和 shell 脚本里的字面量对得上。
 */
class ActivationToken(context: Context) {
    private val app = context.applicationContext ?: context
    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun current(): String = synchronized(LOCK) {
        prefs.getString(KEY, null)?.takeIf(::isValid) ?: store(newToken())
    }

    /** 显式换令牌：之前给出去的所有命令立刻失效。 */
    fun regenerate(): String = synchronized(LOCK) { store(newToken()) }

    /** 从未签发过令牌时返回 false —— 校对的 instrumentation 不会自己造一个。 */
    fun matches(given: String?): Boolean = tokensMatch(prefs.getString(KEY, null), given)

    /** `am instrument` 的完整参数（su/adb shell 里直接跑）。 */
    fun instrumentCommand(audio: Boolean = true): String = buildString {
        append("am instrument -w -r --no-hidden-api-checks")
        append(" -e ").append(TOKEN_ARGUMENT).append(' ').append(current())
        if (audio) append(" -e ").append(AUDIO_ARGUMENT).append(" true")
        append(' ').append(app.packageName).append('/').append(INSTRUMENTATION_CLASS)
    }

    /** 给电脑用的完整命令行。 */
    fun adbCommand(audio: Boolean = true): String = "adb -d shell " + instrumentCommand(audio)

    private fun newToken(): String {
        val random = ByteArray(TOKEN_BYTES)
        SecureRandom().nextBytes(random)
        return random.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    private fun isValid(value: String?): Boolean = value != null && TOKEN_REGEX.matches(value)

    /** 常量时间比较；任何一侧缺失或格式不对都不匹配。 */
    private fun tokensMatch(expected: String?, given: String?): Boolean {
        if (expected == null || given == null) return false
        if (!isValid(expected) || !isValid(given)) return false
        var diff = 0
        for (i in expected.indices) diff = diff or (expected[i].code xor given[i].code)
        return diff == 0
    }

    // commit() 而不是 apply()：instrumentation 会重启进程，必须在磁盘上找到它。
    private fun store(value: String): String {
        check(prefs.edit().putString(KEY, value).commit()) { "激活令牌未能写入磁盘" }
        return value
    }

    private companion object {
        const val PREFS = "headswap_activation"
        const val KEY = "token"
        const val TOKEN_BYTES = 16
        const val TOKEN_ARGUMENT = "headswap_activation_token"
        const val AUDIO_ARGUMENT = "headswap_audio"
        /** 与 AndroidManifest 里的 instrumentation 类一致。 */
        const val INSTRUMENTATION_CLASS = "com.carlife.mirror.root.AccessInstrumentation"
        val TOKEN_REGEX = Regex("[0-9a-f]{32}")
        val LOCK = Any()
    }
}