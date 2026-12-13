package com.agon.app

import com.agon.app.data.Role
import com.agon.app.data.Routes
import com.agon.app.data.SecurityManager
import com.agon.app.data.hashPassword
import com.agon.app.data.landingRouteFor
import org.junit.Assert.*
import org.junit.Test

/**
 * اختبار فعلي لبيانات المطوّر عبر نفس دوال التحقق والتوجيه المستخدمة في التطبيق.
 * يُنفّذ بـ: ./gradlew testDebugUnitTest --tests com.agon.app.DeveloperLoginTest
 */
class DeveloperLoginTest {

    @Test
    fun buildConfigHashMatchesVerificationHash() {
        assertEquals(BuildConfig.DEV_PASSWORD_HASH, SecurityManager.hash("Wm#2026Dev"))
        assertEquals(BuildConfig.DEV_PASSWORD_HASH, hashPassword("Wm#2026Dev"))
        assertEquals("dev@water.sys", BuildConfig.DEV_LOGIN)
    }

    @Test
    fun preconfiguredDeveloperCredentialsAreAccepted() {
        assertTrue(SecurityManager.verifyPreconfiguredDeveloper(BuildConfig.DEV_LOGIN, "Wm#2026Dev"))
    }

    @Test
    fun weakAndAlternativeCredentialsAreRejected() {
        assertFalse(SecurityManager.verifyPreconfiguredDeveloper(BuildConfig.DEV_LOGIN, "123456"))
        assertFalse(SecurityManager.verifyPreconfiguredDeveloper(BuildConfig.DEV_LOGIN, "admin"))
        assertFalse(SecurityManager.verifyPreconfiguredDeveloper(BuildConfig.DEV_LOGIN, ""))
        assertFalse(SecurityManager.verifyPreconfiguredDeveloper("admin", "Wm#2026Dev"))
        assertFalse(SecurityManager.verifyPreconfiguredDeveloper("0000000000", "Wm#2026Dev"))
        assertFalse(SecurityManager.verifyPreconfiguredDeveloper(BuildConfig.DEV_LOGIN, "Wm#2026Dev "))
    }

    @Test
    fun successfulLoginOpensDeveloperPanel() {
        val session = SecurityManager.developerSession(BuildConfig.DEV_LOGIN, "Wm#2026Dev")
        assertNotNull(session)
        assertEquals(Role.DEVELOPER, session!!.role)
        assertNull(session.activeWellId)
        assertEquals(Routes.DEVELOPER, landingRouteFor(session.role, session.activeWellId, 0))
    }

    @Test
    fun failedDeveloperLoginDoesNotCreateSession() {
        assertNull(SecurityManager.developerSession(BuildConfig.DEV_LOGIN, "123456"))
        assertNull(SecurityManager.developerSession("admin", "admin"))
    }
}
