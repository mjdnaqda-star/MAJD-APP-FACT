package com.agon.app.data

import android.content.Context
import android.os.Build
import com.agon.app.BuildConfig
import java.security.MessageDigest
import java.util.UUID

/**
 * المصدر الوحيد للتحقق من هوية المطوّر الأساسي وهوية الجهاز المحلي.
 * بيانات الدخول معلنة في app/build.gradle.kts (BuildConfig) والتحقق هنا يستعمل
 * نفس دالة البصمة بالضبط، ولا توجد أي بيانات بديلة أو حساب مطوّر في قاعدة البيانات.
 * معرّف الجهاز يُنشأ محلياً كرمز تشفيري خاص بالتثبيت (دون استخدام IMEI أو MAC).
 */
object SecurityManager {
    private const val SALT = "wm|"
    private const val PREFS_NAME = "water_device_identity"
    private const val KEY_DEVICE_TOKEN = "install_device_token"

    /** SHA-256(SALT + كلمة المرور) — الدالة الوحيدة المستخدمة لتوليد البصمات. */
    fun hash(raw: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest((SALT + raw).toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }
    }

    /** نفس دالة التحقق التي يستدعيها AppViewModel.login(). */
    fun verifyPreconfiguredDeveloper(loginId: String, password: String): Boolean =
        loginId.trim() == BuildConfig.DEV_LOGIN && hash(password) == BuildConfig.DEV_PASSWORD_HASH

    fun newSessionId(): String = "SID-" + UUID.randomUUID().toString().replace("-", "").take(12).uppercase()

    /** رمز جهاز موثوق خاص بالتطبيق والتثبيت (ثابت عبر تسجيل الخروج دون أذونات حساسة). */
    fun getOrCreateDeviceToken(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val existing = prefs.getString(KEY_DEVICE_TOKEN, null)
        if (!existing.isNullOrBlank()) return existing
        val generated = "DEVT-" + UUID.randomUUID().toString().replace("-", "").take(16).uppercase()
        prefs.edit().putString(KEY_DEVICE_TOKEN, generated).apply()
        return generated
    }

    fun deviceLabel(): String = listOfNotNull(
        Build.MANUFACTURER?.takeIf { it.isNotBlank() },
        Build.MODEL?.takeIf { it.isNotBlank() }
    ).joinToString(" ").ifBlank { "جهاز أندرويد" }

    /** جلسة المطوّر التي تفتح لوحة المطوّر مباشرة دون عضوية تشغيلية. */
    fun developerSession(loginId: String, password: String, deviceId: String = ""): Session? {
        if (!verifyPreconfiguredDeveloper(loginId, password)) return null
        val now = nowMillis()
        return Session(
            userId = "DEV",
            role = Role.DEVELOPER,
            activeWellId = null,
            loginAt = now,
            lastActiveAt = now,
            sessionId = newSessionId(),
            deviceId = deviceId,
            sessionGeneration = 1
        )
    }
}
