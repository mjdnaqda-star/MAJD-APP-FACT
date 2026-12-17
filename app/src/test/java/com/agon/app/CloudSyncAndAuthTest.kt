package com.agon.app

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.datastore.preferences.core.edit
import androidx.test.core.app.ApplicationProvider
import com.agon.app.data.*
import com.agon.app.data.cloud.CloudPhase
import com.agon.app.data.cloud.CloudSyncEngine
import com.agon.app.data.local.WaterDatabase
import com.agon.app.data.local.waterPreferencesDataStore
import com.agon.app.ui.screens.CloudSignedOutForm
import com.agon.app.ui.screens.CloudWorkspaceForm
import com.agon.app.ui.theme.AgonAppTheme
import com.agon.app.viewmodel.AppViewModel
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h915dp")
class CloudSyncAndAuthTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application
    private lateinit var context: Context
    private val createdDbs = mutableListOf<Pair<String, WaterDatabase>>()

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        context = app.applicationContext
        runBlocking { context.waterPreferencesDataStore.edit { it.clear() } }
    }

    @After
    fun tearDown() {
        createdDbs.forEach { (name, db) ->
            runCatching { db.close() }
            context.deleteDatabase(name)
        }
        createdDbs.clear()
        runBlocking { context.waterPreferencesDataStore.edit { it.clear() } }
    }

    private fun advanceUi() {
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        composeRule.mainClock.advanceTimeBy(80L)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun firebaseConfigTargetsExpectedProjectAndApplicationId() {
        assertEquals("com.aistudio.watersystem.mjdwtr", BuildConfig.APPLICATION_ID)
        val candidates = listOf(
            File("app/google-services.json"),
            File("google-services.json")
        )
        val gsFile = candidates.firstOrNull { it.exists() }
        assertNotNull("يجب وجود google-services.json في app/", gsFile)
        val raw = gsFile!!.readText()
        assertTrue(raw.contains("\"project_id\": \"water-management-mizan-2026\""))
        assertTrue(raw.contains("\"package_name\": \"com.aistudio.watersystem.mjdwtr\""))
    }

    @Test
    fun workspaceIdSanitizationValidationAndGenerationFollowRulesContract() {
        // Bidi marks + Arabic-Indic digits + Unicode dash + lowercase
        val dirtyId = "\u200F ws–a1b2c3\u200E١٢٣٤ "
        val cleanId = CloudSyncEngine.sanitizeWorkspaceId(dirtyId)
        assertEquals("WS-A1B2C31234", cleanId)
        assertTrue(CloudSyncEngine.isValidWorkspaceId(cleanId))

        assertFalse(CloudSyncEngine.isValidWorkspaceId(""))
        assertFalse(CloudSyncEngine.isValidWorkspaceId("ws-ab12cd34"))
        assertFalse(CloudSyncEngine.isValidWorkspaceId("WS-123"))
        assertFalse(CloudSyncEngine.isValidWorkspaceId("INVALID-123456"))

        val generated = (1..20).map { CloudSyncEngine.generateWorkspaceId() }.toSet()
        assertEquals(20, generated.size)
        generated.forEach { id ->
            assertTrue("Generated ID must satisfy rules regex: $id", CloudSyncEngine.isValidWorkspaceId(id))
        }

        assertNull(CloudSyncEngine.validateWorkspaceName("   \t  "))
        assertEquals("منظومة 12", CloudSyncEngine.validateWorkspaceName(" منظومة ١٢ "))
        assertEquals(120, CloudSyncEngine.validateWorkspaceName("أ".repeat(200))?.length)
    }

    @Test
    fun firebaseAuthAndFirestoreErrorsMapToClearArabicMessages() {
        val opNotAllowed = FirebaseAuthException("ERROR_OPERATION_NOT_ALLOWED", "disabled")
        val opMsg = CloudSyncEngine.mapAuthError(opNotAllowed)
        assertTrue(opMsg.contains("Email/Password"))

        assertTrue(
            CloudSyncEngine.mapAuthError(FirebaseAuthException("ERROR_INVALID_EMAIL", "bad"))
                .contains("صيغة البريد")
        )
        assertTrue(
            CloudSyncEngine.mapAuthError(FirebaseAuthException("ERROR_USER_DISABLED", "disabled"))
                .contains("معطّل")
        )
        assertTrue(
            CloudSyncEngine.mapAuthError(FirebaseAuthException("ERROR_TOO_MANY_REQUESTS", "throttle"))
                .contains("محاولات كثيرة")
        )
        assertTrue(
            CloudSyncEngine.mapAuthError(FirebaseAuthWeakPasswordException("ERROR_WEAK_PASSWORD", "weak", null))
                .contains("6 أحرف")
        )
        assertTrue(
            CloudSyncEngine.mapAuthError(FirebaseAuthUserCollisionException("ERROR_EMAIL_ALREADY_IN_USE", "exists"))
                .contains("مسجل مسبقاً")
        )
        assertTrue(
            CloudSyncEngine.mapAuthError(FirebaseAuthInvalidCredentialsException("ERROR_WRONG_PASSWORD", "bad"))
                .contains("غير صحيحة")
        )
        assertTrue(
            CloudSyncEngine.mapAuthError(FirebaseNetworkException("offline"))
                .contains("الإنترنت")
        )

        val denied = FirebaseFirestoreException("denied", FirebaseFirestoreException.Code.PERMISSION_DENIED)
        assertTrue(CloudSyncEngine.mapFirestoreError(denied).contains("قواعد الأمان"))
        assertTrue(CloudSyncEngine.mapFirestoreError(denied).contains("firestore.rules"))
    }

    @Test
    fun developerLocalLoginRemainsCompletelyIndependentFromCloudAuth() {
        val dbName = "test_dev_cloud_sep_${UUID.randomUUID()}.db"
        val db = WaterDatabase.buildDiskDatabase(context, dbName)
        createdDbs += dbName to db
        val repo = AppRepository(context, db)
        runBlocking {
            repo.load()
            repo.mutate { seededTestState() }
        }
        val vm = AppViewModel(app, repo)

        // Cloud is not signed in / not initialized against server, yet local developer login succeeds immediately
        assertTrue(
            vm.cloudStatus.value.phase in setOf(CloudPhase.NOT_CONFIGURED, CloudPhase.SIGNED_OUT)
        )
        val devErr = vm.login(BuildConfig.DEV_LOGIN, "Wm#2026Dev")
        assertNull(devErr)
        assertEquals(Role.DEVELOPER, vm.session?.role)
        assertEquals("DEV", vm.session?.userId)
        assertNull(vm.session?.activeWellId)
        vm.logout()

        // Local manager Room login is also unaffected by cloud status
        val mgrErr = vm.login("0500000001", "123456")
        assertNull(mgrErr)
        assertEquals(Role.MANAGER, vm.session?.role)
        assertEquals("U-MGR", vm.session?.userId)
    }

    @Test(timeout = 25_000)
    fun createWorkspaceModeAndJoinWorkspaceModeAreCompletelySeparatedWithoutErrorLeak() {
        composeRule.mainClock.autoAdvance = false
        var createdOrgName: String? = null
        var joinedWsId: String? = null

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                AgonAppTheme(darkTheme = false) {
                    CloudWorkspaceForm(
                        email = "owner@water.sys",
                        busy = false,
                        onCreate = { name, cb ->
                            createdOrgName = name
                            cb(null)
                        },
                        onJoin = { id, cb ->
                            joinedWsId = id
                            cb("معرّف مساحة العمل غير صالح")
                        },
                        onSignOut = {}
                    )
                }
            }
        }
        advanceUi()

        // 1) Initial mode = Create Workspace: Join input & invalid-ID error must NOT exist
        composeRule.onNodeWithTag("input_cloud_org_name").assertIsDisplayed()
        composeRule.onAllNodesWithTag("input_cloud_join_ws_id").assertCountEquals(0)
        composeRule.onAllNodesWithTag("cloud_join_error").assertCountEquals(0)
        composeRule.onAllNodesWithTag("cloud_create_error").assertCountEquals(0)
        composeRule.onAllNodesWithText("معرّف مساحة العمل غير صالح", substring = true).assertCountEquals(0)
        composeRule.onNodeWithTag("btn_cloud_create_workspace").assertIsNotEnabled()

        // 2) Entering org name enables Create button and calls onCreate only
        composeRule.onNodeWithTag("input_cloud_org_name").performTextInput("منظومة ميزان الرئيسية")
        advanceUi()
        composeRule.onNodeWithTag("btn_cloud_create_workspace").assertIsEnabled().performClick()
        advanceUi()
        assertEquals("منظومة ميزان الرئيسية", createdOrgName)
        assertNull(joinedWsId)

        // 3) Switching to Join mode hides org name and shows WS ID field (disabled while blank)
        composeRule.onNodeWithText("الانضمام لمساحة عمل").performClick()
        advanceUi()
        composeRule.onAllNodesWithTag("input_cloud_org_name").assertCountEquals(0)
        composeRule.onNodeWithTag("input_cloud_join_ws_id").assertIsDisplayed()
        composeRule.onNodeWithTag("btn_cloud_join_workspace").assertIsNotEnabled()

        // 4) Entering invalid ID enables Join button and surfaces join error inside Join section only
        composeRule.onNodeWithTag("input_cloud_join_ws_id").performTextInput("BAD-ID")
        advanceUi()
        composeRule.onNodeWithTag("btn_cloud_join_workspace").assertIsEnabled().performClick()
        advanceUi()
        assertEquals("BAD-ID", joinedWsId)
        composeRule.onNodeWithTag("cloud_join_error").assertIsDisplayed()

        // 5) Editing join input clears join error immediately
        composeRule.onNodeWithTag("input_cloud_join_ws_id").performTextInput("1")
        advanceUi()
        composeRule.onAllNodesWithTag("cloud_join_error").assertCountEquals(0)

        // 6) Trigger error again then switch back to Create tab -> old Join error must be cleared & never shown in Create
        composeRule.onNodeWithTag("btn_cloud_join_workspace").performClick()
        advanceUi()
        composeRule.onNodeWithTag("cloud_join_error").assertIsDisplayed()

        composeRule.onNodeWithText("إنشاء مساحة عمل جديدة").performClick()
        advanceUi()
        composeRule.onNodeWithTag("input_cloud_org_name").assertIsDisplayed()
        composeRule.onAllNodesWithTag("cloud_join_error").assertCountEquals(0)
        composeRule.onAllNodesWithText("معرّف مساحة العمل غير صالح", substring = true).assertCountEquals(0)
    }

    @Test(timeout = 25_000)
    fun signedOutFormDisplaysConfiguredProjectId() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                AgonAppTheme(darkTheme = false) {
                    CloudSignedOutForm(
                        busy = false,
                        projectId = "water-management-mizan-2026",
                        onSignIn = { _, _, cb -> cb(null) },
                        onRegister = { _, _, cb -> cb(null) }
                    )
                }
            }
        }
        advanceUi()

        composeRule.onNodeWithText("water-management-mizan-2026").assertIsDisplayed()
        composeRule.onNodeWithTag("btn_cloud_sign_in").assertIsDisplayed()
        composeRule.onNodeWithTag("btn_cloud_register").assertIsDisplayed()
    }
}
