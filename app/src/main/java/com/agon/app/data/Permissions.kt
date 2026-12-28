package com.agon.app.data

/* مسارات التنقل الموحدة — مصدر واحد للقائمة الجانبية وحارس الصلاحيات */
object Routes {
    const val LOGIN = "login"
    const val DASHBOARD = "dashboard"
    const val DEVELOPER = "developer"
    const val INVITES = "invites"
    const val WELLS = "wells"
    const val BENEFICIARIES = "beneficiaries"
    const val VOUCHERS = "vouchers"
    const val VOUCHER_DETAIL = "voucherDetail"
    const val PUMPING = "pumping"
    const val DELIVERY = "delivery"
    const val FINANCE = "finance"
    const val EMPLOYEES = "employees"
    const val NOTIFICATIONS = "notifications"
    const val AUDIT = "audit"
    const val ASSISTANT = "assistant"
    const val SETTINGS = "settings"
    const val MAINTENANCE = "maintenance"
    const val MY_PROFILE = "myProfile"
    const val OPERATIONS_HUB = "operationsHub"
    const val REPORTS = "reports"
    const val WELL_PICKER = "wellPicker"
    const val NO_MEMBERSHIP = "noMembership"
    const val DENIED = "denied"
}

enum class Perm {
    VIEW_DASHBOARD, MANAGE_PLATFORM, MANAGE_WELLS, MANAGE_INVITES, MANAGE_EMPLOYEES,
    MANAGE_BENEFICIARIES, VIEW_BENEFICIARIES, CREATE_VOUCHER, VIEW_VOUCHERS, APPROVE_VOUCHER,
    RECORD_PAYMENT, PAY_REMAINING, PUMP, DELIVER, COLLECT, MANAGE_FINANCE,
    APPROVE_MANAGER, APPROVE_ACCOUNTANT, DISBURSE, RECEIVE_GOODS, MANAGE_INVENTORY,
    VIEW_REPORTS, VIEW_AUDIT, MANAGE_SETTINGS, RESET_APP, VIEW_NOTIFICATIONS,
    ASSISTANT, MAINTENANCE,
    CREATE_WATER_VOUCHER, MANAGE_WATER_VOUCHER, APPROVE_WATER_VOUCHER, ASSIGN_OPERATOR,
    CREATE_FINANCIAL_VOUCHER, APPROVE_FINANCIAL_VOUCHER,
    // الصلاحيات المركزية الجديدة والموحّدة للإنتاج
    MANAGE_USERS_INVITES, CREATE_MANAGER_INVITE, VIEW_INVITES, CANCEL_INVITE,
    MANAGE_APP_PAGES, MANAGE_SYSTEM_SETTINGS, VIEW_SECURITY_AUDIT,
    VIEW_WATER_VOUCHERS, SHARE_WATER_VOUCHER, PRINT_WATER_VOUCHER,
    VIEW_DELIVERIES, RECORD_DELIVERY,
    // صلاحيات المستفيد وبوابة الحساب الشخصي والأجهزة الموثوقة
    VIEW_PROFILE, VIEW_OWN_STATEMENT, SUBMIT_WATER_REQUEST, CANCEL_WATER_REQUEST,
    REVIEW_BENEFICIARY_REQUESTS, REQUEST_DEVICE_CHANGE, APPROVE_DEVICE_CHANGE
}

/** الصلاحيات الحصرية للمطوّر الأساسي — يُمنع منحها لأي مدير أو دور تشغيلي. */
val developerExclusivePermissions: Set<Perm> = setOf(
    Perm.MANAGE_PLATFORM,
    Perm.MANAGE_USERS_INVITES,
    Perm.CREATE_MANAGER_INVITE,
    Perm.MANAGE_APP_PAGES,
    Perm.MANAGE_SYSTEM_SETTINGS,
    Perm.VIEW_SECURITY_AUDIT,
    Perm.RESET_APP
)

/** الصلاحيات التشغيلية والإدارية المسموح للمطوّر تحديدها عند إنشاء دعوة مدير. */
val managerAssignablePermissions: List<Perm> = listOf(
    Perm.MANAGE_WELLS,
    Perm.MANAGE_INVITES,
    Perm.VIEW_INVITES,
    Perm.CANCEL_INVITE,
    Perm.MANAGE_EMPLOYEES,
    Perm.MANAGE_BENEFICIARIES,
    Perm.MANAGE_FINANCE,
    Perm.APPROVE_MANAGER,
    Perm.CREATE_FINANCIAL_VOUCHER,
    Perm.APPROVE_FINANCIAL_VOUCHER,
    Perm.ASSIGN_OPERATOR,
    Perm.MANAGE_INVENTORY,
    Perm.VIEW_REPORTS,
    Perm.VIEW_AUDIT,
    Perm.MAINTENANCE
)

fun sanitizeManagerPermissions(perms: List<Perm>): List<Perm> =
    perms.filter { it in managerAssignablePermissions && it !in developerExclusivePermissions }.distinct()

fun sanitizeManagerPermissionNames(names: List<String>): List<String> =
    names.mapNotNull { runCatching { Perm.valueOf(it) }.getOrNull() }
        .let(::sanitizeManagerPermissions)
        .map { it.name }

fun Perm.label(): String = when (this) {
    Perm.MANAGE_WELLS -> "إدارة وإعداد البئر"
    Perm.MANAGE_INVITES -> "إنشاء وإدارة دعوات الموظفين"
    Perm.VIEW_INVITES -> "عرض الدعوات"
    Perm.CANCEL_INVITE -> "إلغاء الدعوات"
    Perm.MANAGE_EMPLOYEES -> "إدارة الموظفين والصلاحيات"
    Perm.MANAGE_BENEFICIARIES -> "إدارة المستفيدين"
    Perm.MANAGE_FINANCE -> "المتابعة المالية"
    Perm.APPROVE_MANAGER -> "اعتماد المصروفات والمشتريات"
    Perm.CREATE_FINANCIAL_VOUCHER -> "إنشاء السندات المالية"
    Perm.APPROVE_FINANCIAL_VOUCHER -> "اعتماد السندات المالية"
    Perm.ASSIGN_OPERATOR -> "إسناد المشغّلين"
    Perm.MANAGE_INVENTORY -> "متابعة المخزون"
    Perm.VIEW_REPORTS -> "عرض وتصدير التقارير"
    Perm.VIEW_AUDIT -> "عرض سجل التدقيق"
    Perm.MAINTENANCE -> "متابعة الصيانة"
    else -> name
}

val rolePermissions: Map<Role, Set<Perm>> = mapOf(
    Role.DEVELOPER to setOf(
        Perm.VIEW_DASHBOARD, Perm.VIEW_PROFILE, Perm.MANAGE_PLATFORM, Perm.MANAGE_WELLS, Perm.MANAGE_INVITES,
        Perm.MANAGE_USERS_INVITES, Perm.CREATE_MANAGER_INVITE, Perm.VIEW_INVITES, Perm.CANCEL_INVITE,
        Perm.MANAGE_APP_PAGES, Perm.MANAGE_SYSTEM_SETTINGS, Perm.VIEW_SECURITY_AUDIT,
        Perm.MANAGE_EMPLOYEES, Perm.VIEW_REPORTS, Perm.VIEW_AUDIT, Perm.MANAGE_SETTINGS,
        Perm.RESET_APP, Perm.VIEW_NOTIFICATIONS, Perm.APPROVE_DEVICE_CHANGE
    ),
    Role.MANAGER to setOf(
        Perm.VIEW_DASHBOARD, Perm.VIEW_PROFILE, Perm.MANAGE_WELLS, Perm.MANAGE_INVITES, Perm.VIEW_INVITES,
        Perm.CANCEL_INVITE, Perm.MANAGE_EMPLOYEES,
        Perm.MANAGE_BENEFICIARIES, Perm.VIEW_BENEFICIARIES, Perm.VIEW_VOUCHERS,
        Perm.VIEW_WATER_VOUCHERS, Perm.SHARE_WATER_VOUCHER, Perm.PRINT_WATER_VOUCHER,
        Perm.VIEW_DELIVERIES, Perm.MANAGE_FINANCE, Perm.APPROVE_MANAGER,
        Perm.MANAGE_INVENTORY, Perm.VIEW_REPORTS, Perm.VIEW_AUDIT,
        Perm.MANAGE_SETTINGS, Perm.VIEW_NOTIFICATIONS, Perm.ASSISTANT, Perm.MAINTENANCE,
        Perm.ASSIGN_OPERATOR, Perm.CREATE_FINANCIAL_VOUCHER, Perm.APPROVE_FINANCIAL_VOUCHER,
        Perm.APPROVE_DEVICE_CHANGE
    ),
    Role.ACCOUNTANT to setOf(
        Perm.VIEW_DASHBOARD, Perm.VIEW_PROFILE, Perm.VIEW_BENEFICIARIES, Perm.VIEW_VOUCHERS, Perm.VIEW_WATER_VOUCHERS,
        Perm.MANAGE_FINANCE, Perm.APPROVE_ACCOUNTANT,
        Perm.VIEW_REPORTS, Perm.VIEW_AUDIT, Perm.MANAGE_SETTINGS, Perm.VIEW_NOTIFICATIONS, Perm.ASSISTANT,
        Perm.CREATE_FINANCIAL_VOUCHER, Perm.APPROVE_FINANCIAL_VOUCHER
    ),
    Role.TREASURER to setOf(
        Perm.VIEW_REPORTS,
        Perm.VIEW_DASHBOARD, Perm.VIEW_PROFILE, Perm.VIEW_BENEFICIARIES, Perm.VIEW_VOUCHERS,
        Perm.CREATE_VOUCHER, Perm.APPROVE_VOUCHER,
        Perm.CREATE_WATER_VOUCHER, Perm.VIEW_WATER_VOUCHERS, Perm.APPROVE_WATER_VOUCHER,
        Perm.SHARE_WATER_VOUCHER, Perm.PRINT_WATER_VOUCHER,
        Perm.RECORD_PAYMENT, Perm.PAY_REMAINING, Perm.COLLECT,
        Perm.VIEW_DELIVERIES, Perm.MANAGE_FINANCE, Perm.DISBURSE,
        Perm.MANAGE_SETTINGS, Perm.VIEW_NOTIFICATIONS,
        Perm.REVIEW_BENEFICIARY_REQUESTS, Perm.APPROVE_DEVICE_CHANGE
    ),
    Role.OPERATOR to setOf(
        Perm.VIEW_REPORTS,
        Perm.VIEW_DASHBOARD, Perm.VIEW_PROFILE, Perm.VIEW_VOUCHERS, Perm.VIEW_WATER_VOUCHERS, Perm.PUMP,
        Perm.MANAGE_SETTINGS, Perm.VIEW_NOTIFICATIONS, Perm.MAINTENANCE
    ),
    Role.DISTRIBUTOR to setOf(
        Perm.VIEW_REPORTS,
        Perm.VIEW_DASHBOARD, Perm.VIEW_PROFILE, Perm.VIEW_VOUCHERS, Perm.VIEW_WATER_VOUCHERS,
        Perm.SHARE_WATER_VOUCHER, Perm.PRINT_WATER_VOUCHER,
        Perm.PUMP, Perm.VIEW_DELIVERIES, Perm.RECORD_DELIVERY, Perm.DELIVER,
        Perm.MANAGE_SETTINGS, Perm.VIEW_NOTIFICATIONS
    ),
    Role.AUDITOR to setOf(
        Perm.VIEW_DASHBOARD, Perm.VIEW_PROFILE, Perm.VIEW_VOUCHERS, Perm.VIEW_WATER_VOUCHERS,
        Perm.VIEW_BENEFICIARIES, Perm.VIEW_DELIVERIES,
        Perm.VIEW_REPORTS, Perm.VIEW_AUDIT, Perm.VIEW_SECURITY_AUDIT,
        Perm.MANAGE_SETTINGS, Perm.VIEW_NOTIFICATIONS
    ),
    Role.STOREKEEPER to setOf(
        Perm.VIEW_REPORTS,
        Perm.VIEW_DASHBOARD, Perm.VIEW_PROFILE, Perm.VIEW_VOUCHERS, Perm.RECEIVE_GOODS,
        Perm.MANAGE_INVENTORY, Perm.MANAGE_SETTINGS, Perm.VIEW_NOTIFICATIONS
    ),
    Role.BENEFICIARY to setOf(
        Perm.VIEW_REPORTS,
        Perm.VIEW_DASHBOARD, Perm.VIEW_PROFILE, Perm.VIEW_OWN_STATEMENT,
        Perm.SUBMIT_WATER_REQUEST, Perm.CANCEL_WATER_REQUEST,
        Perm.VIEW_WATER_VOUCHERS, Perm.SHARE_WATER_VOUCHER, Perm.PRINT_WATER_VOUCHER,
        Perm.REQUEST_DEVICE_CHANGE, Perm.MANAGE_SETTINGS, Perm.VIEW_NOTIFICATIONS
    )
)

data class ScreenDef(
    val route: String, val title: String, val group: String,
    val perm: Perm?, val developerOnly: Boolean = false,
    val wellScoped: Boolean = true, val showInDrawer: Boolean = true
)

val allScreens = listOf(
    ScreenDef(Routes.DASHBOARD, "الرئيسية", "عام", Perm.VIEW_DASHBOARD, wellScoped = false),
    ScreenDef(Routes.DEVELOPER, "لوحة المطوّر", "المنصة", Perm.MANAGE_PLATFORM, developerOnly = true, wellScoped = false),
    ScreenDef(Routes.INVITES, "الدعوات", "المنصة", Perm.VIEW_INVITES, wellScoped = false),
    ScreenDef(Routes.WELLS, "الآبار والإعداد", "التشغيل", Perm.MANAGE_WELLS, wellScoped = false),
    ScreenDef(Routes.BENEFICIARIES, "المستفيدون", "التشغيل", Perm.VIEW_BENEFICIARIES),
    ScreenDef(Routes.VOUCHERS, "سندات المياه والسندات", "التشغيل", Perm.VIEW_VOUCHERS),
    ScreenDef(Routes.VOUCHER_DETAIL, "تفاصيل السند", "التشغيل", Perm.VIEW_VOUCHERS, showInDrawer = false),
    ScreenDef(Routes.PUMPING, "الضخ والتشغيل", "التشغيل", Perm.PUMP),
    ScreenDef(Routes.DELIVERY, "التوزيع والتسليم", "التشغيل", Perm.VIEW_DELIVERIES),
    ScreenDef(Routes.FINANCE, "المالية", "المالية", Perm.MANAGE_FINANCE),
    ScreenDef(Routes.EMPLOYEES, "الموظفون والصلاحيات", "المنصة", Perm.MANAGE_EMPLOYEES),
    ScreenDef(Routes.MAINTENANCE, "الصيانة", "التشغيل", Perm.MAINTENANCE),
    ScreenDef(Routes.NOTIFICATIONS, "الإشعارات", "عام", Perm.VIEW_NOTIFICATIONS, wellScoped = false),
    ScreenDef(Routes.AUDIT, "سجل التدقيق", "المنصة", Perm.VIEW_AUDIT, wellScoped = false),
    ScreenDef(Routes.ASSISTANT, "المساعد", "عام", Perm.ASSISTANT, wellScoped = false),
    ScreenDef(Routes.MY_PROFILE, "ملفي وحساباتي", "عام", Perm.VIEW_PROFILE, wellScoped = false),
    ScreenDef(Routes.OPERATIONS_HUB, "متابعة العمليات", "التشغيل", Perm.VIEW_DASHBOARD),
    ScreenDef(Routes.REPORTS, "التقارير", "التقارير", Perm.VIEW_REPORTS),
    ScreenDef(Routes.SETTINGS, "الإعدادات العامة", "عام", Perm.MANAGE_SETTINGS, wellScoped = false)
)

fun screenDef(route: String) = allScreens.firstOrNull { it.route == route }

val roleRoutes: Map<Role, Set<String>> = mapOf(
    Role.DEVELOPER to setOf(
        Routes.DASHBOARD, Routes.DEVELOPER, Routes.INVITES, Routes.WELLS,
        Routes.EMPLOYEES, Routes.AUDIT, Routes.REPORTS, Routes.NOTIFICATIONS, Routes.MY_PROFILE, Routes.SETTINGS
    ),
    Role.MANAGER to setOf(
        Routes.DASHBOARD, Routes.BENEFICIARIES, Routes.VOUCHERS, Routes.VOUCHER_DETAIL,
        Routes.OPERATIONS_HUB, Routes.EMPLOYEES, Routes.INVITES, Routes.PUMPING, Routes.DELIVERY,
        Routes.FINANCE, Routes.WELLS, Routes.MAINTENANCE, Routes.AUDIT, Routes.REPORTS,
        Routes.NOTIFICATIONS, Routes.ASSISTANT, Routes.MY_PROFILE, Routes.SETTINGS
    ),
    Role.ACCOUNTANT to setOf(
        Routes.DASHBOARD, Routes.OPERATIONS_HUB, Routes.FINANCE, Routes.VOUCHERS, Routes.VOUCHER_DETAIL,
        Routes.AUDIT, Routes.REPORTS, Routes.NOTIFICATIONS, Routes.ASSISTANT, Routes.MY_PROFILE, Routes.SETTINGS
    ),
    Role.TREASURER to setOf(
        Routes.DASHBOARD, Routes.OPERATIONS_HUB, Routes.BENEFICIARIES, Routes.FINANCE, Routes.VOUCHERS, Routes.VOUCHER_DETAIL,
        Routes.DELIVERY, Routes.REPORTS, Routes.NOTIFICATIONS, Routes.MY_PROFILE, Routes.SETTINGS
    ),
    Role.OPERATOR to setOf(
        Routes.DASHBOARD, Routes.OPERATIONS_HUB, Routes.VOUCHERS, Routes.VOUCHER_DETAIL,
        Routes.PUMPING, Routes.MAINTENANCE, Routes.REPORTS, Routes.NOTIFICATIONS, Routes.MY_PROFILE, Routes.SETTINGS
    ),
    Role.DISTRIBUTOR to setOf(
        Routes.DASHBOARD, Routes.OPERATIONS_HUB, Routes.VOUCHERS, Routes.VOUCHER_DETAIL,
        Routes.PUMPING, Routes.DELIVERY, Routes.REPORTS, Routes.NOTIFICATIONS, Routes.MY_PROFILE, Routes.SETTINGS
    ),
    Role.AUDITOR to setOf(
        Routes.DASHBOARD, Routes.OPERATIONS_HUB, Routes.BENEFICIARIES, Routes.VOUCHERS, Routes.VOUCHER_DETAIL,
        Routes.DELIVERY, Routes.FINANCE, Routes.AUDIT, Routes.REPORTS, Routes.NOTIFICATIONS, Routes.MY_PROFILE, Routes.SETTINGS
    ),
    Role.STOREKEEPER to setOf(
        Routes.DASHBOARD, Routes.OPERATIONS_HUB, Routes.FINANCE, Routes.VOUCHERS, Routes.VOUCHER_DETAIL,
        Routes.REPORTS, Routes.NOTIFICATIONS, Routes.MY_PROFILE, Routes.SETTINGS
    ),
    Role.BENEFICIARY to setOf(
        Routes.DASHBOARD, Routes.OPERATIONS_HUB, Routes.VOUCHERS, Routes.VOUCHER_DETAIL,
        Routes.REPORTS, Routes.NOTIFICATIONS, Routes.MY_PROFILE, Routes.SETTINGS
    )
)

/** شاشات المنصة الأساسية التي لا يمكن قفلها على المطوّر الأساسي. */
val developerProtectedRoutes: Set<String> = setOf(
    Routes.DEVELOPER, Routes.INVITES, Routes.WELLS, Routes.SETTINGS, Routes.AUDIT, Routes.DASHBOARD, Routes.MY_PROFILE
)

/** التحقق من تفعيل الصفحة على مستوى النظام وعلى مستوى الدور المحدد. */
fun isPageEnabled(state: AppState, role: Role?, route: String): Boolean {
    if (role == Role.DEVELOPER && route in developerProtectedRoutes) {
        return true
    }
    if (state.features[route] == false) return false
    if (role != null) {
        val perRole = state.roleFeatures[role.name]
        if (perRole != null && perRole[route] == false) return false
    }
    return true
}

/** التحقق من انتهاء مهلة الجلسة النشطة. */
fun isSessionExpired(state: AppState, now: Long = nowMillis()): Boolean {
    val s = state.session ?: return false
    val mins = state.settings.sessionTimeoutMinutes
    if (mins <= 0) return false
    val last = if (s.lastActiveAt > 0L) s.lastActiveAt else s.loginAt
    if (last <= 0L) return false
    return (now - last) > mins * 60_000L
}

/** حارس مركزي: يُستخدم للقائمة الجانبية وللتنقل المباشر داخل NavHost. */
fun canOpen(state: AppState, route: String): Boolean {
    val session = state.session ?: return false
    val def = screenDef(route) ?: return true
    if (!isPageEnabled(state, session.role, route)) return false
    if (def.developerOnly && session.role != Role.DEVELOPER) return false
    val pending = session.activeWellId?.startsWith("PENDING") == true
    if (def.wellScoped && (session.activeWellId == null || pending)) return false
    if (pending && route != Routes.WELLS && route != Routes.DASHBOARD && route != Routes.SETTINGS) return false
    if (route !in roleRoutes[session.role].orEmpty()) return false
    val viewResources = CentralPermissions.screenViewResources(route)
    if (viewResources.isNotEmpty() && viewResources.none { allowed(session.role, it, Cap.VIEW) }) return false
    if (session.role != Role.DEVELOPER) {
        val user = state.users.firstOrNull { it.id == session.userId && it.active } ?: return false
        if (user.sessionGeneration != session.sessionGeneration) return false
        val membership = state.memberships.firstOrNull {
            it.userId == session.userId && it.wellId == session.activeWellId &&
                it.status == MembershipStatus.ACTIVE
        } ?: return false
        if (membership.role != session.role) return false
    }
    return true
}

fun boardRouteFor(role: Role?): String = when (role) {
    null -> Routes.LOGIN
    Role.DEVELOPER -> Routes.DEVELOPER
    else -> Routes.DASHBOARD
}

fun landingRouteFor(role: Role?, activeWellId: String?, membershipCount: Int): String {
    if (role == null) return Routes.LOGIN
    if (role == Role.DEVELOPER) return Routes.DEVELOPER
    if (activeWellId == null) return if (membershipCount > 1) Routes.WELL_PICKER else Routes.NO_MEMBERSHIP
    if (activeWellId.startsWith("PENDING")) return Routes.WELLS
    return boardRouteFor(role)
}

fun hasPerm(state: AppState, perm: Perm): Boolean {
    val session = state.session ?: return false
    if (isSessionExpired(state)) return false
    if (session.role != Role.DEVELOPER &&
        session.activeWellId?.startsWith("PENDING") == true &&
        perm != Perm.MANAGE_WELLS && perm != Perm.MANAGE_SETTINGS
    ) {
        return false
    }
    if (session.role != Role.DEVELOPER) {
        val m = state.memberships.firstOrNull {
            it.userId == session.userId && it.wellId == session.activeWellId &&
                it.status == MembershipStatus.ACTIVE && it.role == session.role
        } ?: return false
        if (perm in developerExclusivePermissions) return false
        if (m.allowedPermissions.isNotEmpty()) {
            val scoped = m.allowedPermissions.mapNotNull { runCatching { Perm.valueOf(it) }.getOrNull() }.toSet()
            val baseline = setOf(Perm.VIEW_DASHBOARD, Perm.MANAGE_SETTINGS, Perm.VIEW_NOTIFICATIONS)
            return perm in scoped || perm in baseline
        }
        val extras = m.extraPermissions.mapNotNull { runCatching { Perm.valueOf(it) }.getOrNull() }
        if (perm !in rolePermissions[m.role].orEmpty() && perm !in extras) return false
    } else if (perm !in rolePermissions[Role.DEVELOPER].orEmpty()) return false
    return true
}

val financeTabNames = listOf(
    "الصناديق", "المدفوعات", "المصروفات", "المشتريات", "الموردون", "المخزون",
    "الورديات", "القيود والفواتير", "التحصيل والعهدة", "التقارير"
)

fun financeTabsFor(role: Role?): List<String> = financeTabNames.filter { tab ->
    if (role == null) return@filter false
    when (tab) {
        "الصناديق", "المدفوعات", "الورديات" -> allowed(role, Res.FUND, Cap.VIEW)
        "المصروفات" -> allowed(role, Res.EXPENSE, Cap.VIEW)
        "المشتريات", "الموردون" -> allowed(role, Res.PURCHASE, Cap.VIEW)
        "المخزون" -> allowed(role, Res.INVENTORY, Cap.VIEW)
        "القيود والفواتير" -> allowed(role, Res.ACCOUNT_ENTRY, Cap.VIEW) || allowed(role, Res.INVOICE, Cap.VIEW)
        "التحصيل والعهدة" -> allowed(role, Res.FUND, Cap.VIEW) || allowed(role, Res.PETTY_CASH, Cap.VIEW)
        "التقارير" -> allowed(role, Res.REPORT, Cap.VIEW)
        else -> false
    }
}

data class RoleInterfaceProfile(
    val role: Role,
    val screens: Set<String>,
    val financeTabs: Set<String>,
    val view: Set<Res>,
    val create: Set<Res>,
    val edit: Set<Res>,
    val approve: Set<Res>,
    val reject: Set<Res>,
    val execute: Set<Res>,
    val buttons: Set<String>
)

fun interfaceProfile(role: Role): RoleInterfaceProfile {
    fun caps(cap: Cap) = Res.entries.filter { allowed(role, it, cap) }.toSet()
    return RoleInterfaceProfile(
        role = role,
        screens = roleRoutes[role].orEmpty(),
        financeTabs = financeTabsFor(role).toSet(),
        view = caps(Cap.VIEW),
        create = caps(Cap.CREATE),
        edit = caps(Cap.EDIT),
        approve = caps(Cap.APPROVE),
        reject = caps(Cap.REJECT),
        execute = caps(Cap.EXECUTE),
        buttons = CentralPermissions.buttonPermissions.filter { (_, rc) ->
            allowed(role, rc.first, rc.second)
        }.keys.toSet()
    )
}

val allRoleProfiles: Map<Role, RoleInterfaceProfile> =
    Role.entries.associateWith { interfaceProfile(it) }
