package com.agon.app.data

import com.agon.app.BuildConfig
import java.security.MessageDigest

/**
 * المصدر الوحيد للتحقق من هوية المطوّر الأساسي.
 * بيانات الدخول معلنة في app/build.gradle.kts (BuildConfig) والتحقق هنا يستعمل
 * نفس دالة البصمة بالضبط، ولا توجد أي بيانات بديلة أو حساب مطوّر في قاعدة البيانات.
 */
object SecurityManager {
    private const val SALT = "wm|"

    /** SHA-256(SALT + كلمة المرور) — الدالة الوحيدة المستخدمة لتوليد البصمات. */
    fun hash(raw: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest((SALT + raw).toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }
    }

    /** نفس دالة التحقق التي يستدعيها AppViewModel.login(). */
    fun verifyPreconfiguredDeveloper(loginId: String, password: String): Boolean =
        loginId.trim() == BuildConfig.DEV_LOGIN && hash(password) == BuildConfig.DEV_PASSWORD_HASH

    /** جلسة المطوّر التي تفتح لوحة المطوّر مباشرة دون عضوية تشغيلية. */
    fun developerSession(loginId: String, password: String): Session? {
        if (!verifyPreconfiguredDeveloper(loginId, password)) return null
        val now = nowMillis()
        return Session("DEV", Role.DEVELOPER, null, now, now)
    }
}
