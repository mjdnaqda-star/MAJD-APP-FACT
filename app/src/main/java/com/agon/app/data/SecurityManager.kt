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

    /** إزالة علامات الاتجاه الخفية وتحويل الأرقام العربية/الفارسية إلى أرقام لاتينية دون المساس بكلمة المرور. */
    fun normalizeDigits(raw: String): String {
        val stripped = raw.replace(Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2066-\\u2069\\uFEFF\\u00AD]"), "")
        val sb = StringBuilder(stripped.length)
        for (ch in stripped) {
            when (ch) {
                in '٠'..'٩' -> sb.append(('0'.code + (ch.code - '٠'.code)).toChar())
                in '۰'..'۹' -> sb.append(('0'.code + (ch.code - '۰'.code)).toChar())
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    /** تنظيف معرف الدخول من علامات الاتجاه الخفية والمسافات الطرفية مع توحيد الأرقام. */
    fun sanitizeLoginId(raw: String): String =
        normalizeDigits(raw).trim()

    /** توحيد رمز الدعوة من العلامات الخفية والمسافات والشرطات غير القياسية. */
    fun sanitizeInviteCode(raw: String): String =
        normalizeDigits(raw)
            .replace(Regex("[\\u2010-\\u2015\\u2212]"), "-")
            .replace(Regex("\\s+"), "")
            .uppercase()

    /** توحيد أرقام الهواتف بإزالة المسافات والفواصل وتحويل الأرقام العربية إلى لاتينية. */
    fun normalizePhone(raw: String): String =
        normalizeDigits(raw).trim().replace(Regex("[\\s\\-().]+"), "")

    /** الصيغ المكافئة لرقم الهاتف (مع/بدون 0 بادئ أو +967 / 00967) عند تطابق الأرقام. */
    fun phoneVariants(raw: String): Set<String> {
        val base = normalizePhone(raw)
        if (base.isBlank()) return emptySet()
        val digitsOnly = base.removePrefix("+")
        val variants = linkedSetOf(base, digitsOnly)
        if (digitsOnly.all { it.isDigit() }) {
            val withoutIntl = when {
                digitsOnly.startsWith("00967") && digitsOnly.length > 5 -> digitsOnly.removePrefix("00967")
                digitsOnly.startsWith("967") && digitsOnly.length >= 12 -> digitsOnly.removePrefix("967")
                else -> digitsOnly
            }
            val core = withoutIntl.trimStart('0')
            if (core.length >= 6) {
                variants += withoutIntl
                variants += core
                variants += "0$core"
                variants += "+967$core"
                variants += "00967$core"
            }
        }
        return variants
    }

    /** مطابقة رقم الهاتف مع مراعاة الأرقام العربية والمسافات والصفر البادئ ومفتاح الدولة. */
    fun phoneMatches(stored: String, candidate: String): Boolean {
        val a = normalizePhone(stored)
        val b = normalizePhone(candidate)
        if (a.isBlank() || b.isBlank()) return false
        if (a.equals(b, ignoreCase = true)) return true
        val va = phoneVariants(a)
        val vb = phoneVariants(b)
        return va.any { it in vb }
    }

    /** مطابقة معرف الدخول أو رقم الهاتف لحساب مستخدم (بأثر رجعي للسجلات المحفوظة أيضاً). */
    fun loginMatches(user: User, inputRaw: String): Boolean {
        val cleanInput = sanitizeLoginId(inputRaw)
        if (cleanInput.isBlank()) return false
        val cleanLogin = sanitizeLoginId(user.loginId)
        val cleanPhone = sanitizeLoginId(user.phone)
        if (cleanLogin.equals(cleanInput, ignoreCase = true) || cleanPhone.equals(cleanInput, ignoreCase = true)) {
            return true
        }
        return phoneMatches(user.phone, cleanInput) || phoneMatches(user.loginId, cleanInput)
    }

    /** نفس دالة التحقق التي يستدعيها AppViewModel.login(). */
    fun verifyPreconfiguredDeveloper(loginId: String, password: String): Boolean =
        sanitizeLoginId(loginId).equals(BuildConfig.DEV_LOGIN, ignoreCase = true) &&
            hash(password) == BuildConfig.DEV_PASSWORD_HASH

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

    /** معرّف جهاز مختصر ثابت (4 محارف Hex) لعزل تسلسل الأرقام والعدادات بين الأجهزة دون اتصال. */
    fun shortDeviceTag(deviceId: String): String {
        val clean = normalizeDigits(deviceId).trim()
        if (clean.isBlank()) return ""
        return hash(clean).take(4).uppercase()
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

    /** تشفير حمولة الجلسة عبر AES-256-GCM بمفتاح مخزن في AndroidKeyStore (مع تعافٍ تلقائي وبديل آمن عند تلف المفتاح). */
    fun encryptSessionPayload(context: Context, plainJson: String): String {
        val primaryKey = getOrCreateAesKey(context)
        val encryptedWithPrimary = runCatching { encryptWithKey(primaryKey, plainJson) }.getOrNull()
        if (encryptedWithPrimary != null) return encryptedWithPrimary

        // في حال تلف مفتاح AndroidKeyStore أو إبطاله (مثلاً بعد تغيير قفل الشاشة)، نحذف المفتاح التالف ونستخدم المفتاح المحلي الآمن
        runCatching {
            val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
            if (ks.containsAlias(SESSION_KEY_ALIAS)) ks.deleteEntry(SESSION_KEY_ALIAS)
        }
        val fallbackKey = getOrCreateFallbackAesKey(context)
        return encryptWithKey(fallbackKey, plainJson)
    }

    /** فك تشفير حمولة الجلسة المشفرة؛ يعيد null عند التلف أو عدم صحة التوقيع. */
    fun decryptSessionPayload(context: Context, stored: String): String? = runCatching {
        val parts = stored.split(':')
        if (parts.size != 3 || parts[0] != SESSION_CIPHER_PREFIX) return@runCatching null
        val iv = Base64.decode(parts[1], Base64.NO_WRAP)
        val cipherBytes = Base64.decode(parts[2], Base64.NO_WRAP)
        val primaryKey = getOrCreateAesKey(context)
        runCatching { decryptWithKey(primaryKey, iv, cipherBytes) }.getOrNull()
            ?: decryptWithKey(getOrCreateFallbackAesKey(context), iv, cipherBytes)
    }.getOrNull()

    private fun encryptWithKey(key: SecretKey, plainJson: String): String {
        val iv = ByteArray(GCM_IV_BYTES).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val cipherBytes = cipher.doFinal(plainJson.toByteArray(Charsets.UTF_8))
        val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
        val ctB64 = Base64.encodeToString(cipherBytes, Base64.NO_WRAP)
        return "$SESSION_CIPHER_PREFIX:$ivB64:$ctB64"
    }

    private fun decryptWithKey(key: SecretKey, iv: ByteArray, cipherBytes: ByteArray): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        return String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
    }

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
        return getOrCreateFallbackAesKey(context)
    }

    private fun getOrCreateFallbackAesKey(context: Context): SecretKey {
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
