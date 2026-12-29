package com.agon.app.data

/*
 * مصفوفة الصلاحيات المركزية الموحّدة.
 * مصدر واحد يُستخدم من: الواجهة (allowed) + منطق الأعمال (requireCapability)
 * + المستودع (AppRepository.transactGuarded) + حالة قاعدة البيانات (executedTransactionIds).
 */

enum class Cap {
    VIEW, CREATE, EDIT, DELETE, ARCHIVE, SUBMIT, APPROVE, REJECT, EXECUTE,
    COLLECT, DISBURSE, RECEIVE, DEPOSIT, RECONCILE, EXPORT, PRINT, AUDIT,
    ASSIGN, MANAGE_USERS, MANAGE_SETTINGS
}

enum class Res {
    BENEFICIARY, WATER_VOUCHER, FINANCIAL_VOUCHER, PUMPING, TASK, MAINTENANCE,
    EXPENSE, PURCHASE, EMPLOYEE, INVITE, FUND, ACCOUNT_ENTRY, REPORT, AUDIT_NOTE,
    INVENTORY, DEPOSIT, DELIVERY, WELL_SETTINGS, INVOICE, STATEMENT,
    SUPPLY_ORDER, PETTY_CASH, METER_READING, EQUIPMENT,
    WATER_REQUEST, DEVICE_ACCESS, PROFILE, OPERATIONS_HUB
}

fun Cap.label() = when (this) {
    Cap.VIEW -> "عرض"; Cap.CREATE -> "إنشاء"; Cap.EDIT -> "تعديل"; Cap.DELETE -> "حذف"
    Cap.ARCHIVE -> "أرشفة"; Cap.SUBMIT -> "إرسال للاعتماد"; Cap.APPROVE -> "اعتماد"
    Cap.REJECT -> "رفض"; Cap.EXECUTE -> "تنفيذ"; Cap.COLLECT -> "قبض"
    Cap.DISBURSE -> "صرف"; Cap.RECEIVE -> "استلام"; Cap.DEPOSIT -> "إيداع"
    Cap.RECONCILE -> "مطابقة"; Cap.EXPORT -> "تصدير / مشاركة"; Cap.PRINT -> "طباعة"
    Cap.AUDIT -> "مراجعة/تدقيق"; Cap.ASSIGN -> "إسناد"
    Cap.MANAGE_USERS -> "إدارة المستخدمين"; Cap.MANAGE_SETTINGS -> "إدارة الإعدادات"
}
fun Res.label() = when (this) {
    Res.BENEFICIARY -> "المستفيدون"; Res.WATER_VOUCHER -> "السندات المائية"
    Res.FINANCIAL_VOUCHER -> "السندات المالية"; Res.PUMPING -> "الضخ"; Res.TASK -> "المهام"
    Res.MAINTENANCE -> "الصيانة"; Res.EXPENSE -> "المصروفات"; Res.PURCHASE -> "المشتريات"
    Res.EMPLOYEE -> "الموظفون"; Res.INVITE -> "الدعوات"; Res.FUND -> "الصندوق"
    Res.ACCOUNT_ENTRY -> "القيود والحسابات"; Res.REPORT -> "التقارير"; Res.AUDIT_NOTE -> "الملاحظات الرقابية"
    Res.INVENTORY -> "المخزون"; Res.DEPOSIT -> "الإيداعات"; Res.DELIVERY -> "التوزيع والتسليم"
    Res.WELL_SETTINGS -> "إعداد البئر"; Res.INVOICE -> "الفواتير"
    Res.STATEMENT -> "الكشوف والتقارير المالية"
    Res.SUPPLY_ORDER -> "أوامر التوريد والإيداع"; Res.PETTY_CASH -> "العهدة النقدية"
    Res.METER_READING -> "قراءة العدادات"; Res.EQUIPMENT -> "حالة المعدات"
    Res.WATER_REQUEST -> "طلبات المياه والزيادة"; Res.DEVICE_ACCESS -> "الأجهزة الموثوقة وتغيير الجهاز"
    Res.PROFILE -> "ملفي وحساباتي"; Res.OPERATIONS_HUB -> "متابعة العمليات"
}

private fun caps(vararg c: Cap) = c.toSet()

/** صلاحيات كل دور على كل مورد — المرجع الوحيد، لا يُعتمد على إخفاء الأزرار. */
fun allowed(role: Role?, res: Res, cap: Cap): Boolean = when (role) {
    Role.DEVELOPER -> when (res) {
        Res.PROFILE -> cap == Cap.VIEW
        Res.DEVICE_ACCESS -> cap in caps(Cap.VIEW, Cap.APPROVE, Cap.REJECT)
        Res.INVITE -> cap in caps(Cap.VIEW, Cap.CREATE, Cap.EDIT, Cap.ARCHIVE, Cap.REJECT, Cap.MANAGE_USERS)
        Res.EMPLOYEE -> cap in caps(Cap.VIEW, Cap.CREATE, Cap.EDIT, Cap.ARCHIVE, Cap.MANAGE_USERS)
        Res.WELL_SETTINGS -> cap in caps(Cap.VIEW, Cap.CREATE, Cap.EDIT, Cap.ARCHIVE, Cap.MANAGE_SETTINGS)
        Res.REPORT -> cap in caps(Cap.VIEW, Cap.EXPORT)
        Res.AUDIT_NOTE -> cap in caps(Cap.VIEW, Cap.AUDIT)
        else -> false // لا يمتلك المطوّر تلقائياً صلاحيات تشغيل الآبار أو التصرف المالي داخلها
    }
    Role.MANAGER -> when (res) {
        Res.PROFILE -> cap == Cap.VIEW
        Res.BENEFICIARY -> cap in caps(Cap.VIEW, Cap.CREATE, Cap.EDIT, Cap.ARCHIVE)
        // اعتماد سند المياه حصرياً لأمين الصندوق من الصفحة نفسها؛ المدير يتابع ويصدّر فقط
        Res.WATER_VOUCHER -> cap in caps(Cap.VIEW, Cap.EXPORT, Cap.PRINT)
        Res.WATER_REQUEST -> cap == Cap.VIEW
        Res.DEVICE_ACCESS -> cap in caps(Cap.VIEW, Cap.CREATE, Cap.APPROVE, Cap.REJECT)
        Res.FINANCIAL_VOUCHER -> cap in caps(Cap.VIEW, Cap.CREATE, Cap.EDIT, Cap.SUBMIT, Cap.APPROVE, Cap.REJECT, Cap.EXPORT)
        Res.PUMPING -> cap == Cap.VIEW
        Res.TASK -> cap in caps(Cap.VIEW, Cap.CREATE, Cap.EDIT, Cap.ASSIGN)
        Res.MAINTENANCE -> cap in caps(Cap.VIEW, Cap.EDIT)
        Res.EXPENSE, Res.PURCHASE -> cap in caps(Cap.VIEW, Cap.CREATE, Cap.EDIT, Cap.SUBMIT, Cap.APPROVE, Cap.REJECT, Cap.EXPORT)
        Res.EMPLOYEE -> cap in caps(Cap.VIEW, Cap.CREATE, Cap.EDIT, Cap.ARCHIVE, Cap.MANAGE_USERS)
        Res.INVITE -> cap in caps(Cap.VIEW, Cap.CREATE, Cap.EDIT, Cap.ARCHIVE, Cap.REJECT, Cap.MANAGE_USERS)
        Res.FUND -> cap in caps(Cap.VIEW, Cap.EXPORT)
        Res.ACCOUNT_ENTRY -> cap == Cap.VIEW
        Res.REPORT -> cap in caps(Cap.VIEW, Cap.EDIT, Cap.EXPORT)
        Res.INVENTORY -> cap in caps(Cap.VIEW, Cap.CREATE, Cap.EDIT, Cap.ARCHIVE, Cap.EXPORT)
        Res.AUDIT_NOTE, Res.DEPOSIT, Res.DELIVERY -> cap in caps(Cap.VIEW, Cap.EXPORT)
        Res.INVOICE, Res.STATEMENT -> cap in caps(Cap.VIEW, Cap.EXPORT)
        Res.SUPPLY_ORDER -> cap in caps(Cap.VIEW, Cap.APPROVE, Cap.REJECT, Cap.EXPORT)
        Res.PETTY_CASH -> cap in caps(Cap.VIEW, Cap.APPROVE, Cap.REJECT, Cap.EXPORT)
        Res.METER_READING -> cap in caps(Cap.VIEW, Cap.ASSIGN)
        Res.EQUIPMENT -> cap in caps(Cap.VIEW, Cap.EXPORT)
        Res.WELL_SETTINGS -> cap in caps(Cap.VIEW, Cap.CREATE, Cap.EDIT, Cap.MANAGE_SETTINGS)
        Res.OPERATIONS_HUB -> cap in caps(Cap.VIEW, Cap.EXPORT)
    }
    Role.ACCOUNTANT -> when (res) {
        Res.PROFILE -> cap == Cap.VIEW
        Res.DEVICE_ACCESS -> cap in caps(Cap.VIEW, Cap.CREATE)
        Res.FINANCIAL_VOUCHER -> cap in caps(Cap.VIEW, Cap.CREATE, Cap.EDIT, Cap.SUBMIT, Cap.APPROVE, Cap.REJECT, Cap.EXPORT)
        Res.ACCOUNT_ENTRY -> cap in caps(Cap.VIEW, Cap.CREATE, Cap.EDIT, Cap.SUBMIT, Cap.EXPORT)
        Res.FUND -> cap in caps(Cap.VIEW, Cap.EXPORT, Cap.RECONCILE)
        Res.EXPENSE, Res.PURCHASE -> cap in caps(Cap.VIEW, Cap.CREATE, Cap.EDIT, Cap.SUBMIT, Cap.APPROVE, Cap.REJECT, Cap.EXPORT)
        Res.REPORT -> cap in caps(Cap.VIEW, Cap.CREATE, Cap.EXPORT, Cap.PRINT)
        Res.INVOICE -> cap in caps(Cap.VIEW, Cap.CREATE, Cap.EDIT, Cap.EXPORT, Cap.PRINT)
        Res.STATEMENT -> cap in caps(Cap.VIEW, Cap.CREATE, Cap.EXPORT, Cap.PRINT)
        Res.DEPOSIT -> cap in caps(Cap.VIEW, Cap.SUBMIT, Cap.EXPORT, Cap.RECONCILE)
        Res.SUPPLY_ORDER -> cap in caps(Cap.VIEW, Cap.CREATE, Cap.SUBMIT, Cap.EXPORT)
        Res.PETTY_CASH -> cap in caps(Cap.VIEW, Cap.APPROVE, Cap.REJECT, Cap.RECONCILE, Cap.EXPORT)
        Res.METER_READING, Res.EQUIPMENT -> cap == Cap.VIEW
        Res.INVENTORY -> cap in caps(Cap.VIEW, Cap.EXPORT)
        Res.BENEFICIARY, Res.AUDIT_NOTE -> cap == Cap.VIEW
        Res.WATER_VOUCHER -> cap == Cap.VIEW
        Res.OPERATIONS_HUB -> cap in caps(Cap.VIEW, Cap.EXPORT)
        Res.PUMPING, Res.TASK, Res.MAINTENANCE, Res.EMPLOYEE, Res.INVITE, Res.DELIVERY, Res.WELL_SETTINGS, Res.WATER_REQUEST -> false
    }
    Role.TREASURER -> when (res) {
        Res.PROFILE -> cap == Cap.VIEW
        Res.FUND -> cap in caps(Cap.VIEW, Cap.CREATE, Cap.EDIT, Cap.EXECUTE, Cap.COLLECT, Cap.DISBURSE, Cap.EXPORT, Cap.RECONCILE)
        Res.FINANCIAL_VOUCHER -> cap in caps(Cap.VIEW, Cap.EXECUTE, Cap.COLLECT, Cap.DISBURSE)
        Res.DEPOSIT -> cap in caps(Cap.VIEW, Cap.CREATE, Cap.EDIT, Cap.EXPORT, Cap.DEPOSIT)
        Res.INVENTORY, Res.PURCHASE -> cap == Cap.VIEW
        Res.EXPENSE -> cap in caps(Cap.VIEW, Cap.EXECUTE)
        Res.DELIVERY -> cap == Cap.VIEW // تسجيل التسليم الفعلي للموزّع
        // أمين الصندوق ينشئ سند المياه ويعتمده من الصفحة نفسها ويشاركه ويطبعه، ويعتمد طلبات المستفيدين
        Res.WATER_VOUCHER -> cap in caps(Cap.VIEW, Cap.CREATE, Cap.APPROVE, Cap.EXPORT, Cap.PRINT)
        Res.WATER_REQUEST -> cap in caps(Cap.VIEW, Cap.EDIT, Cap.APPROVE, Cap.REJECT)
        Res.DEVICE_ACCESS -> cap in caps(Cap.VIEW, Cap.CREATE, Cap.APPROVE, Cap.REJECT)
        Res.BENEFICIARY -> cap in caps(Cap.VIEW, Cap.APPROVE, Cap.REJECT)
        Res.SUPPLY_ORDER -> cap in caps(Cap.VIEW, Cap.EXECUTE, Cap.EXPORT)
        Res.PETTY_CASH -> cap in caps(Cap.VIEW, Cap.CREATE, Cap.EXECUTE, Cap.EDIT, Cap.EXPORT)
        Res.METER_READING -> cap in caps(Cap.VIEW, Cap.CREATE)
        Res.EQUIPMENT -> cap == Cap.VIEW
        Res.REPORT, Res.ACCOUNT_ENTRY, Res.INVOICE, Res.STATEMENT, Res.OPERATIONS_HUB -> cap == Cap.VIEW
        Res.PUMPING, Res.TASK, Res.MAINTENANCE, Res.EMPLOYEE, Res.INVITE, Res.AUDIT_NOTE, Res.WELL_SETTINGS -> false
    }
    Role.STOREKEEPER -> when (res) {
        Res.PROFILE -> cap == Cap.VIEW
        Res.DEVICE_ACCESS -> cap in caps(Cap.VIEW, Cap.CREATE)
        Res.INVENTORY -> cap in caps(Cap.VIEW, Cap.CREATE, Cap.EDIT, Cap.RECEIVE, Cap.EXPORT)
        Res.PURCHASE -> cap in caps(Cap.VIEW, Cap.RECEIVE)
        Res.SUPPLY_ORDER, Res.FINANCIAL_VOUCHER, Res.REPORT, Res.EQUIPMENT, Res.OPERATIONS_HUB -> cap == Cap.VIEW
        else -> false
    }
    Role.OPERATOR -> when (res) {
        Res.PROFILE -> cap == Cap.VIEW
        Res.DEVICE_ACCESS -> cap in caps(Cap.VIEW, Cap.CREATE)
        Res.TASK, Res.WATER_VOUCHER -> cap == Cap.VIEW
        Res.PUMPING -> cap in caps(Cap.VIEW, Cap.CREATE, Cap.EXECUTE)
        Res.MAINTENANCE, Res.EQUIPMENT -> cap in caps(Cap.VIEW, Cap.CREATE, Cap.EDIT)
        Res.REPORT -> cap in caps(Cap.VIEW, Cap.CREATE, Cap.SUBMIT)
        Res.DELIVERY, Res.OPERATIONS_HUB -> cap == Cap.VIEW
        else -> false
    }
    Role.DISTRIBUTOR -> when (res) {
        Res.PROFILE -> cap == Cap.VIEW
        Res.DEVICE_ACCESS -> cap in caps(Cap.VIEW, Cap.CREATE)
        // الموزّع يستلم الكمية بعد اكتمال الضخ؛ لا يبدأ ولا ينفّذ جلسات الضخ.
        Res.DELIVERY -> cap in caps(Cap.VIEW, Cap.CREATE, Cap.EXECUTE)
        Res.WATER_VOUCHER -> cap in caps(Cap.VIEW, Cap.EXPORT, Cap.PRINT)
        Res.REPORT, Res.EQUIPMENT, Res.BENEFICIARY, Res.OPERATIONS_HUB -> cap == Cap.VIEW
        else -> false
    }
    Role.AUDITOR -> when (res) {
        Res.PROFILE -> cap == Cap.VIEW
        Res.DEVICE_ACCESS -> cap == Cap.VIEW || cap == Cap.AUDIT
        Res.AUDIT_NOTE -> cap in caps(Cap.VIEW, Cap.CREATE, Cap.EDIT, Cap.EXPORT, Cap.PRINT, Cap.AUDIT)
        Res.REPORT -> cap in caps(Cap.VIEW, Cap.CREATE, Cap.EXPORT, Cap.PRINT)
        Res.BENEFICIARY, Res.WATER_VOUCHER, Res.FINANCIAL_VOUCHER, Res.PUMPING, Res.TASK,
        Res.MAINTENANCE, Res.EXPENSE, Res.PURCHASE, Res.EMPLOYEE, Res.INVITE, Res.FUND,
        Res.ACCOUNT_ENTRY, Res.INVENTORY, Res.DEPOSIT, Res.DELIVERY, Res.WELL_SETTINGS,
        Res.INVOICE, Res.STATEMENT, Res.SUPPLY_ORDER, Res.PETTY_CASH, Res.METER_READING,
        Res.EQUIPMENT, Res.WATER_REQUEST, Res.OPERATIONS_HUB ->
            cap == Cap.VIEW || cap == Cap.AUDIT
    }
    Role.BENEFICIARY -> when (res) {
        Res.PROFILE, Res.OPERATIONS_HUB -> cap == Cap.VIEW
        Res.WATER_REQUEST -> cap in caps(Cap.VIEW, Cap.CREATE, Cap.EDIT, Cap.ARCHIVE)
        Res.WATER_VOUCHER -> cap in caps(Cap.VIEW, Cap.EXPORT, Cap.PRINT)
        Res.DEVICE_ACCESS -> cap in caps(Cap.VIEW, Cap.CREATE)
        Res.STATEMENT -> cap in caps(Cap.VIEW, Cap.EXPORT, Cap.PRINT)
        else -> false
    }
    null -> false
}

data class Actor(val id: String, val name: String, val role: Role?, val wellId: String?)

fun AppState.actor(): Actor {
    val s = session ?: return Actor("", "", null, null)
    val name = if (s.role == Role.DEVELOPER) "المطوّر الأساسي"
    else users.firstOrNull { it.id == s.userId }?.name ?: ""
    return Actor(s.userId, name, s.role, s.activeWellId)
}

/** ربط المورد بالصفحة للتحقق الفعلي من تعطيل الصفحات لكل دور في طبقة الخدمات والمستودع. */
fun routeForResource(res: Res): String? = when (res) {
    Res.INVITE -> Routes.INVITES
    Res.BENEFICIARY -> Routes.BENEFICIARIES
    Res.WATER_VOUCHER -> Routes.VOUCHERS
    Res.PUMPING, Res.TASK -> Routes.PUMPING
    Res.DELIVERY -> Routes.DELIVERY
    Res.MAINTENANCE, Res.EQUIPMENT -> Routes.MAINTENANCE
    Res.EXPENSE, Res.PURCHASE, Res.FUND, Res.ACCOUNT_ENTRY, Res.INVENTORY,
    Res.DEPOSIT, Res.INVOICE, Res.STATEMENT, Res.SUPPLY_ORDER, Res.PETTY_CASH, Res.FINANCIAL_VOUCHER -> Routes.FINANCE
    Res.EMPLOYEE -> Routes.EMPLOYEES
    Res.AUDIT_NOTE -> Routes.AUDIT
    Res.WELL_SETTINGS -> Routes.WELLS
    Res.WATER_REQUEST -> Routes.DASHBOARD
    Res.DEVICE_ACCESS -> Routes.SETTINGS
    Res.PROFILE -> Routes.MY_PROFILE
    Res.OPERATIONS_HUB -> Routes.OPERATIONS_HUB
    Res.REPORT, Res.METER_READING -> null
}

/**
 * التحقق المركزي: الهوية + الدور + حالة الصفحة للدور + عزل البئر + الجلسة/الجهاز + الصلاحية الدقيقة.
 * يُستدعى قبل كل عملية حساسة في منطق الأعمال، ويُعاد استدعاؤه في المستودع قبل الالتزام.
 */
fun requireCapability(state: AppState, actor: Actor, res: Res, cap: Cap, targetWellId: String? = null): PolicyResult {
    if (actor.role == null) return PolicyResult.Denied("لا توجد جلسة مصرّح بها")
    if (state.session != null && isSessionExpired(state))
        return PolicyResult.Denied("انتهت مهلة الجلسة — يرجى تسجيل الدخول مجدداً")
    if (actor.role == Role.DEVELOPER) {
        if (actor.id != "DEV")
            return PolicyResult.Denied("هوية المطوّر الأساسي غير موثقة")
        if (!allowed(actor.role, res, cap))
            return PolicyResult.Denied("حساب المطوّر منفصل عن العمليات التشغيلية والمالية داخل الآبار")
    }
    val mappedRoute = routeForResource(res)
    if (mappedRoute != null && actor.role != Role.DEVELOPER && !isPageEnabled(state, actor.role, mappedRoute))
        return PolicyResult.Denied("تم تعطيل هذه الصفحة لدور ${actor.role.label()} من قِبل المطوّر")
    if (actor.role != Role.DEVELOPER) {
        val activeSess = state.session
        if (activeSess != null && activeSess.userId == actor.id) {
            val u = state.users.firstOrNull { it.id == actor.id }
            if (u != null && u.sessionGeneration != activeSess.sessionGeneration)
                return PolicyResult.Denied("تم إبطال هذه الجلسة بعد تغيير الجهاز الموثوق")
            if (activeSess.deviceId.isNotBlank()) {
                val activeDevice = state.trustedDevices.firstOrNull { it.userId == actor.id && it.active && it.trusted }
                if (activeDevice != null && activeDevice.deviceId != activeSess.deviceId)
                    return PolicyResult.Denied("الجهاز الحالي لم يعد موثوقاً لهذا الحساب")
            }
        }
        if (targetWellId != null && actor.wellId != null && targetWellId != actor.wellId)
            return PolicyResult.Denied("ممنوع الوصول إلى بيانات بئر آخر دون عضوية مستقلة")
        val checkWell = targetWellId ?: actor.wellId ?: ""
        val identity = verifyActorIdentity(state, actor.id, actor.role, checkWell)
        if (identity is PolicyResult.Denied) return identity
        val membership = state.memberships.firstOrNull {
            it.userId == actor.id && it.wellId == checkWell &&
                it.status == MembershipStatus.ACTIVE && it.role == actor.role
        }
        if (membership != null && membership.allowedPermissions.isNotEmpty() && res == Res.INVITE) {
            val allowedSet = membership.allowedPermissions.toSet()
            val neededPerm = when (cap) {
                Cap.ARCHIVE -> listOf(Perm.CANCEL_INVITE.name, Perm.MANAGE_INVITES.name)
                Cap.VIEW -> listOf(Perm.VIEW_INVITES.name, Perm.MANAGE_INVITES.name)
                else -> listOf(Perm.MANAGE_INVITES.name)
            }
            if (neededPerm.none { it in allowedSet })
                return PolicyResult.Denied("صلاحية «${cap.label()}» على الدعوات غير مشمولة في تفويض هذا المدير")
        }
    }
    if (!allowed(actor.role, res, cap))
        return PolicyResult.Denied("«${cap.label()}» على «${res.label()}» خارج صلاحية ${actor.role.label()}")
    return PolicyResult.Allowed(actor.role)
}

/** موظف التشغيل: سند مياه معتمد ضمن بئره، إما مفتوحاً للتنفيذ أو مسنداً إليه. */
fun checkPumpingPermission(state: AppState, actor: Actor, v: Voucher): PolicyResult {
    val cap = requireCapability(state, actor, Res.PUMPING, Cap.EXECUTE, v.wellId)
    if (cap is PolicyResult.Denied) return cap
    if (v.type.category() != VoucherCategory.WATER_SALE)
        return PolicyResult.Denied("الضخ مرتبط بسندات بيع المياه فقط")
    if (state.isConsolidatedIncrease(v))
        return PolicyResult.Denied("تم ترحيل كمية سند الزيادة إلى السند الأصلي — نفّذ الضخ على السند الأصلي المرتبط")
    if (v.status != VoucherStatus.APPROVED)
        return PolicyResult.Denied("ممنوع تشغيل سند غير معتمد")
    if (v.assignedOperatorId != null && v.assignedOperatorId != actor.id)
        return PolicyResult.Denied("هذا السند مسند إلى مشغّل آخر")
    if (v.pumpingLocked || v.pumpRemaining <= 0)
        return PolicyResult.Denied("كمية السند نفدت والعملية مقفلة")
    return PolicyResult.Allowed(actor.role!!)
}

/** أمين الصندوق: صرف سند معتمد فقط، دون تغيير المبلغ أو المستفيد، ومرة واحدة. */
fun checkDisbursementExecution(state: AppState, actor: Actor, v: Voucher): PolicyResult {
    val cap = requireCapability(state, actor, Res.FINANCIAL_VOUCHER, Cap.DISBURSE, v.wellId)
    if (cap is PolicyResult.Denied) return cap
    if (v.type != VoucherType.DISBURSEMENT && v.type != VoucherType.PURCHASE)
        return PolicyResult.Denied("تنفيذ الصرف لسند صرف أو مشتريات فقط")
    if (v.status != VoucherStatus.APPROVED)
        return PolicyResult.Denied("ممنوع الصرف دون سند معتمد")
    if (v.coApproverId == null)
        return PolicyResult.Denied("التوقيع الثاني (المحاسب والمدير) مطلوب قبل التنفيذ")
    if (v.paymentMethod != PaymentMethod.CASH)
        return PolicyResult.Denied("تنفيذ الصرف للعمليات النقدية فقط")
    if (state.executedTransactionIds.contains(VoucherExecution.disburseKey(v.id)))
        return PolicyResult.Denied("تم صرف هذا السند مسبقاً — يُمنع التكرار")
    return PolicyResult.Allowed(actor.role!!)
}

/** الاستلام الفعلي: بعد الاعتماد المزدوج فقط، وبإثبات، ومرة واحدة. */
fun checkGoodsReceipt(state: AppState, actor: Actor, v: Voucher): PolicyResult {
    val cap = requireCapability(state, actor, Res.INVENTORY, Cap.RECEIVE, v.wellId)
    if (cap is PolicyResult.Denied) return cap
    if (v.type != VoucherType.PURCHASE) return PolicyResult.Denied("الاستلام لسند مشتريات فقط")
    if (v.status != VoucherStatus.APPROVED && v.status != VoucherStatus.EXECUTED)
        return PolicyResult.Denied("لا استلام قبل اعتماد السند")
    if (v.coApproverId == null)
        return PolicyResult.Denied("التوقيع الثاني مطلوب قبل إثبات الاستلام")
    if (state.executedTransactionIds.contains(VoucherExecution.receiveKey(v.id)))
        return PolicyResult.Denied("تم إثبات الاستلام مسبقاً — يُمنع التكرار")
    return PolicyResult.Allowed(actor.role!!)
}

/**
 * التوقيع الثاني للصرف/التوريد: من حساب مستقل (ليس المنشئ ولا المُعتمد الأول)،
 * سواء كان من الطرف المالي/الإداري الآخر أو حساباً مستقلاً مؤهلاً.
 */
fun checkCoApproval(state: AppState, actor: Actor, v: Voucher): PolicyResult {
    if (v.type != VoucherType.DISBURSEMENT && v.type != VoucherType.PURCHASE)
        return PolicyResult.Denied("التوقيع الثاني لطلبات الصرف والتوريد فقط")
    if (v.status != VoucherStatus.APPROVED)
        return PolicyResult.Denied("التوقيع الثاني بعد الاعتماد الأول وقبل التنفيذ فقط")
    if (v.coApproverId != null) return PolicyResult.Denied("سُجّل التوقيع الثاني مسبقاً")
    val cap = requireCapability(state, actor, Res.FINANCIAL_VOUCHER, Cap.APPROVE, v.wellId)
    if (cap is PolicyResult.Denied) return cap
    if (actor.id == v.createdBy || actor.id == v.approverId)
        return PolicyResult.Denied("التوقيع الثاني يجب أن يكون من حساب مستقل عن المنشئ والمعتمد الأول")
    if (actor.role != Role.MANAGER && actor.role != Role.ACCOUNTANT)
        return PolicyResult.Denied("التوقيع الثاني للمدير أو المحاسب فقط")
    if (actor.role == v.approverRole && actor.role != v.creatorRole)
        return PolicyResult.Denied("تم تسجيل موافقة ${actor.role.label()} مسبقاً — مطلوب موافقة الطرف الآخر")
    return PolicyResult.Allowed(actor.role!!)
}

fun capabilityReport(): List<String> = operationalRoles.flatMap { role ->
    Res.entries.mapNotNull { res ->
        val caps = Cap.entries.filter { allowed(role, res, it) }
        if (caps.isEmpty()) null else "${role.label()} | ${res.label()} | ${caps.joinToString("، ") { it.label() }}"
    }
}

object CentralPermissions {
    val capabilities: List<Cap> = Cap.entries
    val resources: List<Res> = Res.entries

    fun screenViewResources(route: String): List<Res> = when (route) {
        Routes.INVITES -> listOf(Res.INVITE)
        Routes.WELLS -> listOf(Res.WELL_SETTINGS)
        Routes.BENEFICIARIES -> listOf(Res.BENEFICIARY)
        Routes.VOUCHERS, Routes.VOUCHER_DETAIL -> listOf(Res.WATER_VOUCHER, Res.FINANCIAL_VOUCHER)
        Routes.PUMPING -> listOf(Res.PUMPING)
        Routes.DELIVERY -> listOf(Res.DELIVERY)
        Routes.FINANCE -> listOf(Res.FUND, Res.INVENTORY)
        Routes.EMPLOYEES -> listOf(Res.EMPLOYEE)
        Routes.MAINTENANCE -> listOf(Res.MAINTENANCE)
        Routes.NOTIFICATIONS, Routes.SETTINGS -> listOf(Res.REPORT, Res.PROFILE)
        Routes.ASSISTANT -> listOf(Res.REPORT)
        Routes.AUDIT -> listOf(Res.AUDIT_NOTE)
        Routes.DASHBOARD -> listOf(Res.REPORT, Res.PROFILE)
        Routes.MY_PROFILE -> listOf(Res.PROFILE)
        Routes.OPERATIONS_HUB -> listOf(Res.OPERATIONS_HUB)
        Routes.REPORTS -> listOf(Res.REPORT)
        Routes.DEVELOPER -> listOf(Res.WELL_SETTINGS)
        else -> emptyList()
    }

    val buttonPermissions: Map<String, Pair<Res, Cap>> = mapOf(
        "دخول إلى المنظومة" to (Res.REPORT to Cap.VIEW),
        "لدي رمز دعوة — قبول الدعوة" to (Res.INVITE to Cap.CREATE),
        "استعادة الوصول برمز دعوة سابق" to (Res.INVITE to Cap.EDIT),
        "قبول الدعوة وإنشاء الحساب" to (Res.INVITE to Cap.CREATE),
        "رفض الدعوة" to (Res.INVITE to Cap.REJECT),
        "التحقق وتحديث كلمة المرور" to (Res.INVITE to Cap.EDIT),
        "الدخول إلى هذا البئر" to (Res.WELL_SETTINGS to Cap.VIEW),
        "تسجيل الخروج" to (Res.REPORT to Cap.VIEW),
        "العودة إلى الرئيسية" to (Res.REPORT to Cap.VIEW),
        "حفظ الدفعة" to (Res.FUND to Cap.EXECUTE),
        "دفع المتبقي" to (Res.FUND to Cap.COLLECT),
        "إنشاء سند تسوية لسداد المورد (اعتماد متبادل)" to (Res.FINANCIAL_VOUCHER to Cap.CREATE),
        "إرسال للطرف الآخر للاعتماد والتنفيذ" to (Res.FINANCIAL_VOUCHER to Cap.SUBMIT),
        "إصدار إيصال قبض" to (Res.FUND to Cap.COLLECT),
        "تسجيل الإيداع مع الإثبات" to (Res.DEPOSIT to Cap.DEPOSIT),
        "إعداد وتصدير التقرير المالي" to (Res.REPORT to Cap.EXPORT),
        "طباعة التقرير" to (Res.REPORT to Cap.PRINT),
        "تنفيذ الصرف المعتمد (المحصّل)" to (Res.FINANCIAL_VOUCHER to Cap.DISBURSE),
        "إثبات الاستلام الفعلي وإضافة المخزون" to (Res.INVENTORY to Cap.RECEIVE),
        "حفظ المورد" to (Res.PURCHASE to Cap.CREATE),
        "دفع لاحق للمورد" to (Res.FUND to Cap.DISBURSE),
        "حفظ الصنف" to (Res.INVENTORY to Cap.CREATE),
        "تسوية جرد" to (Res.INVENTORY to Cap.EDIT),
        "فتح الوردية" to (Res.FUND to Cap.CREATE),
        "إغلاق ومطابقة" to (Res.FUND to Cap.RECONCILE),
        "التفاصيل" to (Res.FINANCIAL_VOUCHER to Cap.VIEW),
        "إنشاء مؤسسة" to (Res.WELL_SETTINGS to Cap.CREATE),
        "الآبار وإعداداتها" to (Res.WELL_SETTINGS to Cap.VIEW),
        "إدارة دعوات المديرين" to (Res.INVITE to Cap.MANAGE_USERS),
        "سجل التدقيق" to (Res.AUDIT_NOTE to Cap.AUDIT),
        "الإعدادات وإعادة الضبط" to (Res.WELL_SETTINGS to Cap.MANAGE_SETTINGS),
        "إنشاء دعوة مدير" to (Res.INVITE to Cap.MANAGE_USERS),
        "إنشاء دعوة فريدة" to (Res.INVITE to Cap.MANAGE_USERS),
        "إعادة إصدار الدعوة" to (Res.INVITE to Cap.MANAGE_USERS),
        "إلغاء الدعوة" to (Res.INVITE to Cap.ARCHIVE),
        "حفظ البئر واعتماده" to (Res.WELL_SETTINGS to Cap.CREATE),
        "تعديل الإعدادات والبيانات الثابتة" to (Res.WELL_SETTINGS to Cap.EDIT),
        "حفظ المستفيد" to (Res.BENEFICIARY to Cap.CREATE),
        "أرشفة المستفيد" to (Res.BENEFICIARY to Cap.ARCHIVE),
        "حفظ الملاحظة الرقابية" to (Res.AUDIT_NOTE to Cap.AUDIT),
        "سند مياه جديد" to (Res.WATER_VOUCHER to Cap.CREATE),
        "حفظ واعتماد السند" to (Res.WATER_VOUCHER to Cap.APPROVE),
        "إصدار سند زيادة موثق" to (Res.WATER_VOUCHER to Cap.CREATE),
        "مشاركة السند PDF" to (Res.WATER_VOUCHER to Cap.EXPORT),
        "حفظ السند PDF" to (Res.WATER_VOUCHER to Cap.EXPORT),
        "مشاركة كصورة" to (Res.WATER_VOUCHER to Cap.EXPORT),
        "طباعة السند" to (Res.WATER_VOUCHER to Cap.PRINT),
        "طباعة Bluetooth" to (Res.WATER_VOUCHER to Cap.PRINT),
        "المالية والمدفوعات" to (Res.FUND to Cap.VIEW),
        "تسجيل ضخ" to (Res.PUMPING to Cap.EXECUTE),
        "معاينة المسودة" to (Res.WATER_VOUCHER to Cap.CREATE),
        "حفظ البلاغ الفني" to (Res.MAINTENANCE to Cap.CREATE),
        "حفظ إعدادات البئر" to (Res.WELL_SETTINGS to Cap.MANAGE_SETTINGS),
        "إعادة ضبط كاملة" to (Res.WELL_SETTINGS to Cap.MANAGE_SETTINGS),
        "إسناد مشغّل للتنفيذ" to (Res.TASK to Cap.ASSIGN),
        "تعديل / إلغاء السند" to (Res.WATER_VOUCHER to Cap.EDIT),
        "إلغاء السند" to (Res.WATER_VOUCHER to Cap.ARCHIVE),
        "دفع المتبقي (المحصّل)" to (Res.FUND to Cap.COLLECT),
        "حفظ جلسة الضخ" to (Res.PUMPING to Cap.EXECUTE),
        "إصدار سند التسليم" to (Res.DELIVERY to Cap.CREATE),
        "العودة إلى السندات" to (Res.WATER_VOUCHER to Cap.VIEW),
        "العودة للسندات" to (Res.WATER_VOUCHER to Cap.VIEW),
        "رفض الطلب مع السبب" to (Res.FINANCIAL_VOUCHER to Cap.REJECT),
        "رفض سند المياه مع السبب" to (Res.WATER_VOUCHER to Cap.REJECT),
        "التوقيع الثاني للاعتماد" to (Res.FINANCIAL_VOUCHER to Cap.APPROVE),
        "عرض سجل التعديلات" to (Res.FINANCIAL_VOUCHER to Cap.VIEW),
        "عرض المرفقات" to (Res.FINANCIAL_VOUCHER to Cap.VIEW),
        "عرض حالة التنفيذ" to (Res.FINANCIAL_VOUCHER to Cap.VIEW),
        "مراجعة الطلب" to (Res.FINANCIAL_VOUCHER to Cap.VIEW),
        "إضافة قيد محاسبي" to (Res.ACCOUNT_ENTRY to Cap.CREATE),
        "تسجيل إيراد محاسبي" to (Res.ACCOUNT_ENTRY to Cap.CREATE),
        "تسجيل مصروف محاسبي" to (Res.ACCOUNT_ENTRY to Cap.CREATE),
        "إنشاء أمر توريد" to (Res.PURCHASE to Cap.CREATE),
        "إنشاء أمر صرف" to (Res.EXPENSE to Cap.CREATE),
        "إعداد كشف مالي" to (Res.STATEMENT to Cap.CREATE),
        "مراجعة سند" to (Res.FINANCIAL_VOUCHER to Cap.VIEW),
        "مطابقة رصيد" to (Res.FUND to Cap.RECONCILE),
        "عرض حركة الصندوق" to (Res.FUND to Cap.VIEW),
        "عرض حركة المخزون" to (Res.INVENTORY to Cap.VIEW),
        "إصدار فاتورة" to (Res.INVOICE to Cap.CREATE),
        "إرفاق مستند" to (Res.FINANCIAL_VOUCHER to Cap.EDIT),
        "إرسال طلب اعتماد" to (Res.FINANCIAL_VOUCHER to Cap.SUBMIT),
        "اعتماد أو رفض طلب المدير" to (Res.FINANCIAL_VOUCHER to Cap.APPROVE),
        "إنشاء سند مياه" to (Res.WATER_VOUCHER to Cap.CREATE),
        "تسجيل قبض" to (Res.FUND to Cap.COLLECT),
        "عرض أمر التوريد" to (Res.SUPPLY_ORDER to Cap.VIEW),
        "تسجيل الإيداع الفعلي" to (Res.DEPOSIT to Cap.DEPOSIT),
        "تأكيد المبلغ المودع" to (Res.DEPOSIT to Cap.DEPOSIT),
        "عرض حالة المطابقة" to (Res.SUPPLY_ORDER to Cap.VIEW),
        "إنشاء عهدة نقدية" to (Res.PETTY_CASH to Cap.CREATE),
        "اعتماد العهدة" to (Res.PETTY_CASH to Cap.APPROVE),
        "تسجيل مصروف عهدة" to (Res.PETTY_CASH to Cap.EXECUTE),
        "تسوية العهدة" to (Res.PETTY_CASH to Cap.EDIT),
        "تسجيل قراءة العداد" to (Res.METER_READING to Cap.CREATE),
        "تكليف المحصّل بقراءة العدادات" to (Res.METER_READING to Cap.ASSIGN),
        "عرض المهمة" to (Res.TASK to Cap.VIEW),
        "عرض السند المرتبط" to (Res.WATER_VOUCHER to Cap.VIEW),
        "بدء عملية الضخ" to (Res.PUMPING to Cap.EXECUTE),
        "تسجيل قراءة عداد التشغيل" to (Res.PUMPING to Cap.CREATE),
        "تسجيل الكمية المضخوخة" to (Res.PUMPING to Cap.CREATE),
        "تسجيل الكمية المتبقية" to (Res.PUMPING to Cap.VIEW),
        "إيقاف العملية" to (Res.PUMPING to Cap.EXECUTE),
        "تسجيل سبب التوقف" to (Res.PUMPING to Cap.CREATE),
        "تسجيل ساعات التشغيل" to (Res.PUMPING to Cap.CREATE),
        "تسجيل استهلاك الوقود أو الطاقة" to (Res.PUMPING to Cap.CREATE),
        "إرسال تقرير التشغيل" to (Res.REPORT to Cap.SUBMIT),
        "الإبلاغ عن عطل" to (Res.MAINTENANCE to Cap.CREATE),
        "طلب صيانة" to (Res.MAINTENANCE to Cap.CREATE),
        "تسجيل حالة المعدات" to (Res.EQUIPMENT to Cap.CREATE),
        "عرض" to (Res.REPORT to Cap.VIEW),
        "بحث وتصفية" to (Res.REPORT to Cap.VIEW),
        "عرض التفاصيل" to (Res.REPORT to Cap.VIEW),
        "عرض المستندات" to (Res.REPORT to Cap.VIEW),
        "تسجيل مخالفة" to (Res.AUDIT_NOTE to Cap.AUDIT),
        "إرفاق دليل أو مستند" to (Res.AUDIT_NOTE to Cap.EDIT),
        "إعداد تقرير رقابي" to (Res.REPORT to Cap.CREATE),
        "رفع توصية" to (Res.AUDIT_NOTE to Cap.CREATE),
        "تصدير التقرير" to (Res.REPORT to Cap.EXPORT),
        "فحص" to (Res.REPORT to Cap.VIEW),
        "إصلاح" to (Res.WELL_SETTINGS to Cap.MANAGE_SETTINGS),
        "اعتماد" to (Res.FINANCIAL_VOUCHER to Cap.APPROVE),
        "اعتماد أمر التوريد" to (Res.SUPPLY_ORDER to Cap.APPROVE),
        "ملفي وحساباتي" to (Res.PROFILE to Cap.VIEW),
        "إرسال طلب مياه" to (Res.WATER_REQUEST to Cap.CREATE),
        "تعديل الطلب" to (Res.WATER_REQUEST to Cap.EDIT),
        "إلغاء الطلب" to (Res.WATER_REQUEST to Cap.ARCHIVE),
        "اعتماد طلب المستفيد" to (Res.WATER_REQUEST to Cap.APPROVE),
        "رفض طلب المستفيد" to (Res.WATER_REQUEST to Cap.REJECT),
        "طلب تغيير جهاز" to (Res.DEVICE_ACCESS to Cap.CREATE),
        "اعتماد تغيير الجهاز" to (Res.DEVICE_ACCESS to Cap.APPROVE),
        "رفض تغيير الجهاز" to (Res.DEVICE_ACCESS to Cap.REJECT),
        "اعتماد تسجيل المستفيد" to (Res.BENEFICIARY to Cap.APPROVE),
        "رفض تسجيل المستفيد" to (Res.BENEFICIARY to Cap.REJECT),
        "إيقاف مؤقت للضخ" to (Res.PUMPING to Cap.EXECUTE),
        "استئناف الضخ" to (Res.PUMPING to Cap.EXECUTE),
        "الضخ" to (Res.PUMPING to Cap.EXECUTE),
        "اختيار للضخ" to (Res.PUMPING to Cap.EXECUTE),
        "متابعة العمليات" to (Res.OPERATIONS_HUB to Cap.VIEW)
    )

    fun buttonAllowed(state: AppState, label: String): Boolean {
        val actor = state.actor()
        if (label == "إنشاء دعوة مدير" && actor.role != Role.DEVELOPER) return false
        if (label == "إنشاء دعوة فريدة" && actor.role != Role.MANAGER) return false
        val (res, cap) = buttonPermissions[label] ?: return false
        return requireCapability(state, actor, res, cap) is PolicyResult.Allowed
    }

    fun require(state: AppState, actor: Actor, res: Res, cap: Cap, targetWellId: String? = null) =
        requireCapability(state, actor, res, cap, targetWellId)
}

fun checkBankDeposit(state: AppState, actor: Actor, order: SupplyOrder,
                      bankNoticeNo: String, attachment: String, confirmedAmount: Long): PolicyResult {
    val cap = requireCapability(state, actor, Res.DEPOSIT, Cap.DEPOSIT, order.wellId)
    if (cap is PolicyResult.Denied) return cap
    if (order.approvedBy == null) return PolicyResult.Denied("لا إيداع قبل صدور أمر توريد معتمد")
    if (order.status == "EXECUTED") return PolicyResult.Denied("نُفّذ هذا الإيداع مسبقاً — يُمنع التكرار")
    if (bankNoticeNo.isBlank()) return PolicyResult.Denied("رقم إشعار البنك إلزامي")
    if (attachment.isBlank()) return PolicyResult.Denied("إرفاق صورة الإشعار إلزامي")
    if (confirmedAmount != order.amount) return PolicyResult.Denied("المبلغ المودع يجب أن يطابق أمر التوريد")
    if (state.executedTransactionIds.contains("bank-deposit:${order.id}"))
        return PolicyResult.Denied("تم الإيداع مسبقاً")
    return PolicyResult.Allowed(actor.role!!)
}

fun checkPettyCashExpense(state: AppState, actor: Actor, fund: PettyCashFund,
                          amount: Long, description: String, attachment: String): PolicyResult {
    val cap = requireCapability(state, actor, Res.PETTY_CASH, Cap.EXECUTE, fund.wellId)
    if (cap is PolicyResult.Denied) return cap
    if (fund.status != "ACTIVE") return PolicyResult.Denied("العهدة غير مفعّلة — التوقيعان مطلوبان")
    if (amount <= 0) return PolicyResult.Denied("أدخل مبلغًا صحيحًا")
    if (amount > fund.ceiling) return PolicyResult.Denied("تجاوز سقف العهدة ممنوع")
    if (amount > fund.remaining) return PolicyResult.Denied("المبلغ أكبر من رصيد العهدة المتبقي")
    if (description.isBlank() || attachment.isBlank())
        return PolicyResult.Denied("البيان والمرفق إلزاميان لإظهار المصروف")
    return PolicyResult.Allowed(actor.role!!)
}

fun checkPettyCashSettlement(state: AppState, actor: Actor, fund: PettyCashFund, amount: Long): PolicyResult {
    val cap = requireCapability(state, actor, Res.PETTY_CASH, Cap.EDIT, fund.wellId)
    if (cap is PolicyResult.Denied) return cap
    if (amount <= 0) return PolicyResult.Denied("أدخل مبلغًا صحيحًا")
    if (fund.remaining + amount > fund.ceiling) return PolicyResult.Denied("التسوية تتجاوز سقف العهدة")
    return PolicyResult.Allowed(actor.role!!)
}

fun checkMeterReading(state: AppState, actor: Actor, voucher: Voucher): PolicyResult {
    val cap = requireCapability(state, actor, Res.METER_READING, Cap.CREATE, voucher.wellId)
    if (cap is PolicyResult.Denied) return cap
    if (voucher.assignedCollectorId != actor.id)
        return PolicyResult.Denied("قراءة العداد للمحصّل المكلّف فقط")
    return PolicyResult.Allowed(actor.role!!)
}

fun checkPettyCashRequestApproval(state: AppState, actor: Actor, req: PettyCashRequest): PolicyResult {
    val cap = requireCapability(state, actor, Res.PETTY_CASH, Cap.APPROVE, req.wellId)
    if (cap is PolicyResult.Denied) return cap
    if (req.status != "PENDING") return PolicyResult.Denied("الطلب معالج بالفعل")
    if (actor.id == req.createdBy) return PolicyResult.Denied("يُمنع اعتماد الطلب الذي أنشأه المستخدم نفسه")
    val ap = when (actor.role) {
        Role.MANAGER -> req.managerApproval
        Role.ACCOUNTANT -> req.accountantApproval
        else -> return PolicyResult.Denied("التوقيع للمدير أو المحاسب فقط")
    }
    if (ap != null) return PolicyResult.Denied("سُجّل توقيع هذا الدور مسبقاً")
    if (req.managerApproval?.userId == actor.id || req.accountantApproval?.userId == actor.id)
        return PolicyResult.Denied("يُمنع جمع التوقيعين في حساب واحد")
    return PolicyResult.Allowed(actor.role!!)
}

fun checkPettyCashRequestExecution(state: AppState, actor: Actor, fund: PettyCashFund,
                                   req: PettyCashRequest): PolicyResult {
    val cap = requireCapability(state, actor, Res.PETTY_CASH, Cap.EXECUTE, fund.wellId)
    if (cap is PolicyResult.Denied) return cap
    if (fund.status != "ACTIVE") return PolicyResult.Denied("العهدة غير مفعّلة — التوقيعان مطلوبان")
    if (req.fundId != fund.id) return PolicyResult.Denied("الطلب غير مرتبط بهذه العهدة")
    if (req.status != "APPROVED") return PolicyResult.Denied("المصروفات الضرورية تتطلب توقيع المحاسب والمدير قبل الصرف")
    if (req.managerApproval == null || req.accountantApproval == null)
        return PolicyResult.Denied("التوقيعان غير مكتملين")
    if (req.managerApproval.userId == req.accountantApproval.userId)
        return PolicyResult.Denied("يُمنع جمع التوقيعين في حساب واحد")
    if (req.executedAt != 0L) return PolicyResult.Denied("نُفّذ هذا الطلب مسبقاً — يُمنع التكرار")
    if (state.executedTransactionIds.contains("petty-exec:${req.id}"))
        return PolicyResult.Denied("نُفّذ هذا الطلب مسبقاً — يُمنع التكرار")
    if (req.amount <= 0 || req.amount > fund.ceiling || req.amount > fund.remaining)
        return PolicyResult.Denied("المبلغ خارج حدود العهدة")
    return PolicyResult.Allowed(actor.role!!)
}

fun checkSupplyOrderApproval(state: AppState, actor: Actor, order: SupplyOrder): PolicyResult {
    val cap = requireCapability(state, actor, Res.SUPPLY_ORDER, Cap.APPROVE, order.wellId)
    if (cap is PolicyResult.Denied) return cap
    if (order.approvedBy != null) return PolicyResult.Denied("أمر التوريد معتمد مسبقاً")
    if (order.status == "EXECUTED") return PolicyResult.Denied("أمر التوريد منفّذ بالفعل")
    if (actor.id == order.createdBy) return PolicyResult.Denied("يُمنع اعتماد أمر التوريد الذي أنشأه المستخدم نفسه")
    return PolicyResult.Allowed(actor.role!!)
}

fun checkShiftOpen(state: AppState, actor: Actor, wellId: String): PolicyResult {
    val cap = requireCapability(state, actor, Res.FUND, Cap.CREATE, wellId)
    if (cap is PolicyResult.Denied) return cap
    if (state.shifts.any { it.wellId == wellId && it.status == ShiftStatus.OPEN })
        return PolicyResult.Denied("توجد وردية مفتوحة بالفعل")
    return PolicyResult.Allowed(actor.role!!)
}

fun checkShiftClose(state: AppState, actor: Actor, shift: Shift): PolicyResult {
    val cap = requireCapability(state, actor, Res.FUND, Cap.EDIT, shift.wellId)
    if (cap is PolicyResult.Denied) return cap
    if (shift.status == ShiftStatus.CLOSED) return PolicyResult.Denied("الوردية مغلقة بالفعل")
    return PolicyResult.Allowed(actor.role!!)
}
