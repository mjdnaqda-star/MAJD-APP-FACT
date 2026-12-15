package com.agon.app.data

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.agon.app.BuildConfig
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * المصدر الوحيد للتحقق من هوية المطوّر الأساسي وهوية الجهاز المحلي وتشفير الجلسة.
 * بيانات الدخول معلنة في app/build.gradle.kts (BuildConfig) والتحقق هنا يستعمل
 * نفس دالة البصمة بالضبط، ولا توجد أي بيانات بديلة أو حساب مطوّر في قاعدة البيانات.
 * معرّف الجهاز يُنشأ محلياً كرمز تشفيري خاص بالتثبيت (دون استخدام IMEI أو MAC).
 */
object SecurityManager {
    private const val SALT = "wm|"
    private const val PREFS_NAME = "water_device_identity"
    private const val KEY_DEVICE_TOKEN = "install_device_token"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val SESSION_KEY_ALIAS = "wm_session_aes_key"
    private const val FALLBACK_KEY_PREFS = "water_secure_session_key"
    private const val FALLBACK_KEY_ENTRY = "aes_key_b64"
    private const val SESSION_CIPHER_PREFIX = "AESGCM1"
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BITS = 128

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

    /** تشفير حمولة الجلسة عبر AES-256-GCM بمفتاح مخزن في AndroidKeyStore (مع بديل آمن لبيئة الاختبار). */
    fun encryptSessionPayload(context: Context, plainJson: String): String {
        val key = getOrCreateAesKey(context)
        val iv = ByteArray(GCM_IV_BYTES).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val cipherBytes = cipher.doFinal(plainJson.toByteArray(Charsets.UTF_8))
        val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
        val ctB64 = Base64.encodeToString(cipherBytes, Base64.NO_WRAP)
        return "$SESSION_CIPHER_PREFIX:$ivB64:$ctB64"
    }

    /** فك تشفير حمولة الجلسة المشفرة؛ يعيد null عند التلف أو عدم صحة التوقيع. */
    fun decryptSessionPayload(context: Context, stored: String): String? = runCatching {
        val parts = stored.split(':')
        if (parts.size != 3 || parts[0] != SESSION_CIPHER_PREFIX) return@runCatching null
        val iv = Base64.decode(parts[1], Base64.NO_WRAP)
        val cipherBytes = Base64.decode(parts[2], Base64.NO_WRAP)
        val key = getOrCreateAesKey(context)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
    }.getOrNull()

    private fun getOrCreateAesKey(context: Context): SecretKey {
        val keystoreKey = runCatching {
            val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
            val existing = ks.getKey(SESSION_KEY_ALIAS, null) as? SecretKey
            if (existing != null) return@runCatching existing
            val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
            val spec = KeyGenParameterSpec.Builder(
                SESSION_KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            gen.init(spec)
            gen.generateKey()
        }.getOrNull()
        if (keystoreKey != null) return keystoreKey

        val prefs = context.getSharedPreferences(FALLBACK_KEY_PREFS, Context.MODE_PRIVATE)
        val existingB64 = prefs.getString(FALLBACK_KEY_ENTRY, null)
        if (!existingB64.isNullOrBlank()) {
            val raw = runCatching { Base64.decode(existingB64, Base64.NO_WRAP) }.getOrNull()
            if (raw != null && raw.size == 32) {
                return SecretKeySpec(raw, "AES")
            }
        }
        val keyBytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        prefs.edit().putString(FALLBACK_KEY_ENTRY, Base64.encodeToString(keyBytes, Base64.NO_WRAP)).commit()
        return SecretKeySpec(keyBytes, "AES")
    }
}
