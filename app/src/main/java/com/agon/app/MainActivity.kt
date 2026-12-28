package com.agon.app

import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.agon.app.data.Role
import com.agon.app.data.Routes
import com.agon.app.data.ThemeMode
import com.agon.app.data.label
import com.agon.app.data.nowMillis
import com.agon.app.data.screenDef
import com.agon.app.ui.components.DrawerRow
import com.agon.app.ui.components.EmptyState
import com.agon.app.ui.components.PrimaryButton
import com.agon.app.ui.components.SecondaryButton
import com.agon.app.ui.screens.*
import com.agon.app.ui.theme.AgonAppTheme
import com.agon.app.viewmodel.AppViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val incomingInviteUri = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        incomingInviteUri.value = intent?.dataString
        setContent {
            val vm: AppViewModel = viewModel()
            val pendingUri by incomingInviteUri.collectAsState()
            LaunchedEffect(pendingUri) {
                pendingUri?.let { uri ->
                    vm.handleIncomingInviteUri(uri)
                    incomingInviteUri.value = null
                }
            }
            val state by vm.state.collectAsState()
            val darkTheme = when (state.settings.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
            }
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                AgonAppTheme(darkTheme = darkTheme) { RootApp(vm) }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        incomingInviteUri.value = intent.dataString
    }
}

@Composable
fun RootApp(vm: AppViewModel) {
    val navController = rememberNavController()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val state by vm.state.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val toast by vm.toast.collectAsState()
    val navBackStack by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStack?.destination?.route ?: Routes.LOGIN
    val session = state.session

    var unlockedSessionLoginAt by remember { mutableStateOf<Long?>(null) }
    val needsBiometricGate = session != null && state.settings.biometricEnabled && unlockedSessionLoginAt != session.loginAt

    // إذا تم تسجيل الدخول للتو (أقل من 5 ثوانٍ) لا نطلب البصمة مباشرة، بل عند إعادة فتح التطبيق لاحقاً
    LaunchedEffect(session?.userId, session?.loginAt, state.settings.biometricEnabled) {
        if (session != null && state.settings.biometricEnabled && unlockedSessionLoginAt == null) {
            if (nowMillis() - session.loginAt < 5_000L) {
                unlockedSessionLoginAt = session.loginAt
            }
        }
        if (session == null) unlockedSessionLoginAt = null
    }

    fun triggerBiometricPrompt() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val canAuth = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bm = context.getSystemService(BiometricManager::class.java)
                bm?.canAuthenticate(
                    BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
                ) == BiometricManager.BIOMETRIC_SUCCESS
            } else true
            if (!canAuth) {
                vm.showToast("قفل البصمة غير مهيأ على هذا الجهاز — يمكنك الفتح أو تسجيل الخروج")
                unlockedSessionLoginAt = session?.loginAt
                return
            }
            val promptBuilder = BiometricPrompt.Builder(context)
                .setTitle("تأكيد الهوية")
                .setSubtitle("فتح جلسة منظومة إدارة المياه")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                promptBuilder.setAllowedAuthenticators(
                    BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
                )
            } else {
                promptBuilder.setNegativeButton("إلغاء", ContextCompat.getMainExecutor(context)) { _, _ -> }
            }
            promptBuilder.build().authenticate(
                CancellationSignal(),
                ContextCompat.getMainExecutor(context),
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                        unlockedSessionLoginAt = session?.loginAt
                    }
                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                        vm.showToast(errString?.toString() ?: "تعذر التحقق الحيوي")
                    }
                }
            )
        } else {
            unlockedSessionLoginAt = session?.loginAt
        }
    }

    BackHandler(enabled = drawerState.isOpen) {
        scope.launch { drawerState.close() }
    }

    LaunchedEffect(toast) {
        toast?.let { snackbarHostState.showSnackbar(it); vm.clearToast() }
    }
    LaunchedEffect(currentRoute, session?.userId) {
        vm.touchSession()
    }
    LaunchedEffect(session?.userId, session?.activeWellId, session?.role) {
        val target = if (session == null) Routes.LOGIN else landingRoute(vm)
        val current = navController.currentDestination?.route
        val hasLoginOnStack = runCatching { navController.getBackStackEntry(Routes.LOGIN) }.isSuccess
        if (session == null) {
            if (current != null && current != Routes.LOGIN) {
                navController.navigate(Routes.LOGIN) {
                    popUpTo(navController.graph.startDestinationId) { inclusive = true }
                    launchSingleTop = true
                }
            }
        } else if (current != target || hasLoginOnStack) {
            navController.navigate(target) {
                popUpTo(Routes.LOGIN) { inclusive = true }
                launchSingleTop = true
            }
        }
    }

    fun go(route: String) {
        vm.touchSession()
        navController.navigate(route) { launchSingleTop = true }
        scope.launch { drawerState.close() }
    }

    if (needsBiometricGate) {
        LaunchedEffect(session?.loginAt) { triggerBiometricPrompt() }
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                EmptyState("الجلسة محمية بقفل البصمة / قفل الجهاز.", Icons.Default.Fingerprint)
                Spacer(Modifier.height(16.dp))
                PrimaryButton("التحقق بالبصمة للدخول", { triggerBiometricPrompt() }, icon = Icons.Default.Fingerprint)
                Spacer(Modifier.height(8.dp))
                SecondaryButton("تسجيل الخروج", { vm.logout() }, icon = Icons.Default.Logout)
            }
        }
        return
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = session != null,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = MaterialTheme.colorScheme.surface,
                windowInsets = WindowInsets.safeDrawing
            ) {
                Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.WaterDrop, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(38.dp))
                    Text("إدارة منظومة المياه", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                    Text(session?.role?.label() ?: "تسجيل الدخول", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(vm.currentWell?.name ?: "المنصة", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                HorizontalDivider()
                Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(vertical = 8.dp)) {
                    val screens = vm.visibleScreens()
                    screens.groupBy { it.group }.forEach { (group, defs) ->
                        Text(group, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
                        defs.forEach { def ->
                            DrawerRow(def.title, iconFor(def.route), currentRoute == def.route) { go(def.route) }
                        }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    DrawerRow("تسجيل الخروج", Icons.Default.Logout, false) {
                        vm.logout(); scope.launch { drawerState.close() }
                    }
                }
            }
        }
    ) {
        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 3.dp, shadowElevation = 2.dp) {
                    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (session != null) IconButton(onClick = { vm.touchSession(); scope.launch { drawerState.open() } }) { Icon(Icons.Default.Menu, "القائمة", tint = MaterialTheme.colorScheme.primary) }
                        else Spacer(Modifier.width(8.dp))
                        Text(if (currentRoute == Routes.DASHBOARD && vm.role != Role.DEVELOPER) vm.boardTitle() else (screenDef(currentRoute)?.title ?: "إدارة منظومة المياه"), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                        if (session != null && vm.canNavigate(Routes.MY_PROFILE)) IconButton(onClick = { go(Routes.MY_PROFILE) }) { Icon(Icons.Default.AccountCircle, "ملفي وحساباتي", tint = MaterialTheme.colorScheme.primary) }
                        if (session != null && vm.canNavigate(Routes.NOTIFICATIONS)) IconButton(onClick = { go(Routes.NOTIFICATIONS) }) { Icon(Icons.Default.Notifications, "الإشعارات", tint = MaterialTheme.colorScheme.primary) }
                    }
                }
            },
            bottomBar = {
                if (session != null) {
                    val preferredEntryRoute = when (vm.role) {
                        Role.DEVELOPER -> Routes.INVITES
                        Role.MANAGER, Role.ACCOUNTANT, Role.STOREKEEPER -> Routes.FINANCE
                        Role.TREASURER, Role.BENEFICIARY -> Routes.VOUCHERS
                        Role.OPERATOR -> Routes.PUMPING
                        Role.DISTRIBUTOR -> Routes.DELIVERY
                        Role.AUDITOR, null -> Routes.REPORTS
                    }
                    val primaryWorkRoute = preferredEntryRoute.takeIf { vm.canNavigate(it) }
                        ?: listOf(Routes.VOUCHERS, Routes.FINANCE, Routes.PUMPING, Routes.DELIVERY, Routes.INVITES, Routes.MY_PROFILE)
                            .firstOrNull { vm.canNavigate(it) } ?: Routes.DASHBOARD
                    val destinations = listOf(
                        Triple(Routes.DASHBOARD, "الرئيسية", Icons.Default.Home),
                        Triple(Routes.OPERATIONS_HUB, "العمليات", Icons.Default.Timeline),
                        Triple(primaryWorkRoute, "إضافة", Icons.Default.AddCircle),
                        Triple(Routes.REPORTS, "التقارير", Icons.Default.Assessment)
                    ).distinctBy { it.first }.filter { vm.canNavigate(it.first) }
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                        destinations.forEach { (route, label, icon) ->
                            NavigationBarItem(
                                selected = currentRoute == route,
                                onClick = { go(route) },
                                icon = { Icon(icon, contentDescription = label) },
                                label = { Text(label, maxLines = 1) },
                                alwaysShowLabel = true
                            )
                        }
                    }
                }
            },
            snackbarHost = { SnackbarHost(snackbarHostState) }
        ) { padding ->
            NavHost(navController = navController, startDestination = Routes.LOGIN, modifier = Modifier.padding(padding)) {
                composable(Routes.LOGIN) {
                    LoginScreen(vm) { target ->
                        if (target != Routes.LOGIN) {
                            navController.navigate(target) {
                                popUpTo(Routes.LOGIN) { inclusive = true }
                                launchSingleTop = true
                            }
                        }
                    }
                }
                composable(Routes.WELL_PICKER) { WellPickerScreen(vm) { go(Routes.DASHBOARD) } }
                composable(Routes.NO_MEMBERSHIP) { NoMembershipScreen(vm) }
                guarded(Routes.DASHBOARD, vm, { go(Routes.DASHBOARD) }) { DashboardScreen(vm) { go(it) } }
                guarded(Routes.DEVELOPER, vm, { go(Routes.DASHBOARD) }) { DeveloperScreen(vm) { go(it) } }
                guarded(Routes.INVITES, vm, { go(Routes.DASHBOARD) }) { InvitesScreen(vm) }
                guarded(Routes.WELLS, vm, { go(Routes.DASHBOARD) }) { WellsScreen(vm) }
                guarded(Routes.BENEFICIARIES, vm, { go(Routes.DASHBOARD) }) { BeneficiariesScreen(vm) }
                guarded(Routes.VOUCHERS, vm, { go(Routes.DASHBOARD) }) { VouchersScreen(vm) { go(it) } }
                guarded(Routes.VOUCHER_DETAIL, vm, { go(Routes.DASHBOARD) }) { VoucherDetailScreen(vm, { go(Routes.VOUCHERS) }) { go(it) } }
                guarded(Routes.PUMPING, vm, { go(Routes.DASHBOARD) }) { PumpingScreen(vm) { go(it) } }
                guarded(Routes.DELIVERY, vm, { go(Routes.DASHBOARD) }) { DeliveryScreen(vm) { go(it) } }
                guarded(Routes.FINANCE, vm, { go(Routes.DASHBOARD) }) { FinanceScreen(vm) }
                guarded(Routes.EMPLOYEES, vm, { go(Routes.DASHBOARD) }) { EmployeesScreen(vm) }
                guarded(Routes.MAINTENANCE, vm, { go(Routes.DASHBOARD) }) { MaintenanceScreen(vm) }
                guarded(Routes.NOTIFICATIONS, vm, { go(Routes.DASHBOARD) }) { NotificationsScreen(vm) }
                guarded(Routes.AUDIT, vm, { go(Routes.DASHBOARD) }) { AuditScreen(vm) }
                guarded(Routes.ASSISTANT, vm, { go(Routes.DASHBOARD) }) { AssistantScreen(vm) { go(it) } }
                guarded(Routes.MY_PROFILE, vm, { go(Routes.DASHBOARD) }) { MyProfileScreen(vm) { go(it) } }
                guarded(Routes.OPERATIONS_HUB, vm, { go(Routes.DASHBOARD) }) { OperationsHubScreen(vm) { go(it) } }
                guarded(Routes.REPORTS, vm, { go(Routes.DASHBOARD) }) { ReportsScreen(vm) }
                guarded(Routes.SETTINGS, vm, { go(Routes.DASHBOARD) }) { SettingsScreen(vm) { go(Routes.LOGIN) } }
                composable(Routes.DENIED) { AccessDeniedScreen { go(Routes.DASHBOARD) } }
            }
        }
    }
}

private fun NavGraphBuilder.guarded(route: String, vm: AppViewModel, onBack: () -> Unit, content: @Composable () -> Unit) {
    composable(route) {
        if (vm.canNavigate(route)) content()
        else AccessDeniedScreen(onBack)
    }
}

private fun iconFor(route: String) = when (route) {
    Routes.DASHBOARD -> Icons.Default.Dashboard
    Routes.DEVELOPER -> Icons.Default.AdminPanelSettings
    Routes.INVITES -> Icons.Default.QrCode
    Routes.WELLS -> Icons.Default.WaterDrop
    Routes.BENEFICIARIES -> Icons.Default.People
    Routes.VOUCHERS, Routes.VOUCHER_DETAIL -> Icons.Default.Receipt
    Routes.PUMPING -> Icons.Default.PlayArrow
    Routes.DELIVERY -> Icons.Default.LocalShipping
    Routes.FINANCE -> Icons.Default.AccountBalanceWallet
    Routes.EMPLOYEES -> Icons.Default.Engineering
    Routes.MAINTENANCE -> Icons.Default.Build
    Routes.NOTIFICATIONS -> Icons.Default.Notifications
    Routes.AUDIT -> Icons.Default.History
    Routes.ASSISTANT -> Icons.Default.SmartToy
    Routes.MY_PROFILE -> Icons.Default.AccountCircle
    Routes.OPERATIONS_HUB -> Icons.Default.Timeline
    Routes.REPORTS -> Icons.Default.Assessment
    Routes.SETTINGS -> Icons.Default.Settings
    else -> Icons.Default.ListAlt
}
