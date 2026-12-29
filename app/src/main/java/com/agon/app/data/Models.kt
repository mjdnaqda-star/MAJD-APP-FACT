package com.agon.app.data

import kotlinx.serialization.Serializable
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/* ---------------------------------------------------------------------------
   إدارة منظومة المياه — نماذج البيانات المحلية (Offline-first)
   جميع المبالغ محفوظة بالوحدة الصغرى (Long) ولا يُستخدم Float/Double مطلقًا.
   --------------------------------------------------------------------------- */

@Serializable enum class Role { DEVELOPER, MANAGER, ACCOUNTANT, TREASURER, OPERATOR, DISTRIBUTOR, AUDITOR, STOREKEEPER, BENEFICIARY }
@Serializable enum class EnergyType { SOLAR, DIESEL, GRID, HYBRID }
@Serializable enum class SaleMethod { TIME, QUANTITY, MIXED }
@Serializable enum class Currency { YER, SAR, USD }
@Serializable enum class PaymentMethod { CASH, DEFERRED, PARTIAL }
@Serializable enum class VoucherType { WATER, INCREASE, RECEIPT, DISBURSEMENT, DELIVERY, TRANSFER, PURCHASE, SETTLEMENT }
@Serializable enum class VoucherStatus { PENDING, APPROVED, CLOSED, CANCELLED, EXECUTED, REJECTED }
@Serializable enum class VoucherCategory { WATER_SALE, FINANCIAL_ADMIN }
@Serializable enum class VoucherAction { CREATED, MODIFIED, APPROVED, EXECUTED, CANCELLED, ASSIGNED, REVIEWED, COLLECTED, DEPOSITED, REMAINING }
@Serializable enum class InviteType { CREATE_WELL, EXISTING_WELL, STAFF }
@Serializable enum class InviteStatus { PENDING, ACCEPTED, REJECTED, CANCELLED, EXPIRED }
@Serializable enum class PaymentKind { INITIAL, REMAINING, PURCHASE, SUPPLIER, EXPENSE, COLLECTION, PAYABLE, DEPOSIT }
@Serializable enum class DocStatus { DRAFT, WAITING_MANAGER, WAITING_ACCOUNTANT, APPROVED, REJECTED, EXECUTED, CANCELLED }
@Serializable enum class ShiftStatus { OPEN, CLOSED }
@Serializable enum class MembershipStatus { ACTIVE, SUSPENDED }
@Serializable enum class ThemeMode { SYSTEM, DARK, LIGHT }
@Serializable enum class PaperSize { A4, THERMAL_80MM, THERMAL_58MM }
@Serializable enum class RegistrationStatus { PENDING_APPROVAL, APPROVED, REJECTED }
@Serializable enum class DeviceRequestStatus { PENDING, APPROVED, REJECTED }
@Serializable enum class WaterRequestType { WATER, INCREASE }
@Serializable enum class WaterRequestStatus {
    DRAFT, SUBMITTED, UNDER_REVIEW, RETURNED_FOR_EDIT, REJECTED, CANCELLED_BEFORE_APPROVAL, APPROVED
}
@Serializable enum class SyncItemStatus { LOCAL_SAVED, PENDING_SYNC, FAILED, SYNCED }
enum class VoucherClassification(val label: String) {
    ALL("الكل"),
    APPROVED("المعتمدة"),
    FULLY_PAID("المسددة بالكامل"),
    PARTIALLY_PAID("المسددة جزئياً"),
    DEFERRED_UNPAID("الآجلة / غير المسددة"),
    RECEIPTS("القبض"),
    INCREASES("الزيادات"),
    DISBURSEMENTS("الصرف"),
    PURCHASES("المشتريات"),
    INVENTORY_BREAKDOWN("الجرد والتصنيف")
}

fun ThemeMode.label() = when (this) {
    ThemeMode.SYSTEM -> "تلقائي حسب النظام"
    ThemeMode.DARK -> "داكن"
    ThemeMode.LIGHT -> "فاتح"
}

fun PaperSize.label() = when (this) {
    PaperSize.A4 -> "A4 قياسي"
    PaperSize.THERMAL_80MM -> "حراري 80mm"
    PaperSize.THERMAL_58MM -> "حراري 58mm"
}

fun Role.label() = when (this) {
    Role.DEVELOPER -> "المطوّر الأساسي"
    Role.MANAGER -> "المدير"
    Role.ACCOUNTANT -> "المحاسب"
    Role.TREASURER -> "أمين الصندوق"
    Role.OPERATOR -> "موظف التشغيل"
    Role.DISTRIBUTOR -> "الموزع"
    Role.AUDITOR -> "المدقق"
    Role.STOREKEEPER -> "أمين المخزن"
    Role.BENEFICIARY -> "المستفيد"
}

/**
 * الأدوار التشغيلية المعتمدة للموظفين (سبعة أدوار) — المطوّر والمستفيد منفصلان عنها.
 */
val operationalRoles = listOf(
    Role.MANAGER, Role.ACCOUNTANT, Role.TREASURER, Role.OPERATOR, Role.DISTRIBUTOR, Role.AUDITOR, Role.STOREKEEPER
)

/** عنوان لوحة الدخول الخاصة بكل دور (نفس الشاشة الحالية، محتوى مكيّف بالدور). */
fun Role.boardTitle() = when (this) {
    Role.DEVELOPER -> "لوحة المطوّر"
    Role.MANAGER -> "لوحة الإدارة"
    Role.ACCOUNTANT -> "لوحة المحاسبة"
    Role.TREASURER -> "لوحة الصندوق"
    Role.OPERATOR -> "لوحة التشغيل"
    Role.DISTRIBUTOR -> "لوحة التوزيع"
    Role.AUDITOR -> "لوحة التدقيق والرقابة"
    Role.STOREKEEPER -> "لوحة المخزن"
    Role.BENEFICIARY -> "بوابة المستفيد"
}

fun WaterRequestType.label() = when (this) {
    WaterRequestType.WATER -> "طلب مياه"
    WaterRequestType.INCREASE -> "طلب زيادة"
}

fun WaterRequestStatus.label() = when (this) {
    WaterRequestStatus.DRAFT -> "مسودة"
    WaterRequestStatus.SUBMITTED -> "مُرسل"
    WaterRequestStatus.UNDER_REVIEW -> "قيد المراجعة"
    WaterRequestStatus.RETURNED_FOR_EDIT -> "مُعاد للتعديل"
    WaterRequestStatus.REJECTED -> "مرفوض"
    WaterRequestStatus.CANCELLED_BEFORE_APPROVAL -> "ملغى قبل الاعتماد"
    WaterRequestStatus.APPROVED -> "معتمد"
}

fun RegistrationStatus.label() = when (this) {
    RegistrationStatus.PENDING_APPROVAL -> "بانتظار اعتماد أمين الصندوق"
    RegistrationStatus.APPROVED -> "معتمد"
    RegistrationStatus.REJECTED -> "مرفوض"
}

fun DeviceRequestStatus.label() = when (this) {
    DeviceRequestStatus.PENDING -> "قيد المراجعة"
    DeviceRequestStatus.APPROVED -> "معتمد"
    DeviceRequestStatus.REJECTED -> "مرفوض"
}

fun SyncItemStatus.label() = when (this) {
    SyncItemStatus.LOCAL_SAVED -> "محفوظ محلياً"
    SyncItemStatus.PENDING_SYNC -> "بانتظار المزامنة"
    SyncItemStatus.FAILED -> "فشلت المزامنة"
    SyncItemStatus.SYNCED -> "متزامن"
}
fun EnergyType.label() = when (this) {
    EnergyType.SOLAR -> "شمسي"
    EnergyType.DIESEL -> "ديزل / مولد"
    EnergyType.GRID -> "كهرباء عمومية"
    EnergyType.HYBRID -> "هجين"
}
fun SaleMethod.label() = when (this) {
    SaleMethod.TIME -> "بالوقت"
    SaleMethod.QUANTITY -> "بالكمية"
    SaleMethod.MIXED -> "وقت + كمية"
}
fun Currency.label() = when (this) {
    Currency.YER -> "ريال يمني"
    Currency.SAR -> "ريال سعودي"
    Currency.USD -> "دولار"
}
fun Currency.code() = when (this) { Currency.YER -> "YER"; Currency.SAR -> "SAR"; Currency.USD -> "USD" }
fun PaymentMethod.label() = when (this) {
    PaymentMethod.CASH -> "نقدي"
    PaymentMethod.DEFERRED -> "آجل"
    PaymentMethod.PARTIAL -> "جزئي"
}
fun VoucherType.label() = when (this) {
    VoucherType.WATER -> "سند مياه"
    VoucherType.INCREASE -> "سند زيادة"
    VoucherType.RECEIPT -> "سند قبض"
    VoucherType.DISBURSEMENT -> "سند صرف"
    VoucherType.DELIVERY -> "سند تسليم"
    VoucherType.TRANSFER -> "سند تحويل"
    VoucherType.PURCHASE -> "سند مشتريات"
    VoucherType.SETTLEMENT -> "سند تسوية"
}
fun VoucherStatus.label() = when (this) {
    VoucherStatus.PENDING -> "انتظار الاعتماد"
    VoucherStatus.APPROVED -> "معتمد"
    VoucherStatus.CLOSED -> "مغلق"
    VoucherStatus.CANCELLED -> "ملغى"
    VoucherStatus.EXECUTED -> "منفذ"
    VoucherStatus.REJECTED -> "مرفوض"
}
fun InviteType.label() = when (this) {
    InviteType.CREATE_WELL -> "مدير مع تفويض إنشاء بئر"
    InviteType.EXISTING_WELL -> "مدير إلى بئر موجود"
    InviteType.STAFF -> "موظف / عامل"
}
fun InviteStatus.label() = when (this) {
    InviteStatus.PENDING -> "معلقة"
    InviteStatus.ACCEPTED -> "مقبولة"
    InviteStatus.REJECTED -> "مرفوضة"
    InviteStatus.CANCELLED -> "ملغاة"
    InviteStatus.EXPIRED -> "منتهية"
}
fun DocStatus.label() = when (this) {
    DocStatus.DRAFT -> "مسودة"
    DocStatus.WAITING_MANAGER -> "بانتظار موافقة المدير"
    DocStatus.WAITING_ACCOUNTANT -> "بانتظار موافقة المحاسب"
    DocStatus.APPROVED -> "معتمد"
    DocStatus.REJECTED -> "مرفوض"
    DocStatus.EXECUTED -> "منفذ"
    DocStatus.CANCELLED -> "ملغى"
}
fun PaymentKind.label() = when (this) {
    PaymentKind.INITIAL -> "دفعة قبل الاعتماد"
    PaymentKind.REMAINING -> "دفع المتبقي"
    PaymentKind.PURCHASE -> "دفعة مشتريات"
    PaymentKind.SUPPLIER -> "دفعة مورد"
    PaymentKind.EXPENSE -> "دفعة مصروف"
    PaymentKind.COLLECTION -> "تحصيل"
    PaymentKind.PAYABLE -> "فاتورة / استحقاق مورد"
    PaymentKind.DEPOSIT -> "إيداع بنكي"
}
fun VoucherAction.label() = when (this) {
    VoucherAction.CREATED -> "إنشاء"
    VoucherAction.MODIFIED -> "تعديل"
    VoucherAction.APPROVED -> "اعتماد"
    VoucherAction.EXECUTED -> "تنفيذ"
    VoucherAction.CANCELLED -> "إلغاء"
    VoucherAction.ASSIGNED -> "إسناد مشغّل"
    VoucherAction.REVIEWED -> "مراجعة"
    VoucherAction.COLLECTED -> "تحصيل"
    VoucherAction.DEPOSITED -> "إيداع"
    VoucherAction.REMAINING -> "تسجيل المتبقي"
}

/** أنواع الكشوف والنماذج المالية — كلها محسوبة من السجلات الفعلية. */
@Serializable enum class StatementType {
    DAILY_REVENUE, MONTHLY_REVENUE_EXPENSE, ANNUAL_ACCOUNT, DAILY_EXPENSES,
    MONTHLY_EXPENSES, ANNUAL_EXPENSES, RECEIPT_REGISTER, DISBURSEMENT_REGISTER,
    FUND_REGISTER, FUND_BALANCE, BANK_DEPOSIT, FINANCIAL_PERFORMANCE, PAYROLL, STOCK_MOVEMENT
}
fun StatementType.label() = when (this) {
    StatementType.DAILY_REVENUE -> "كشف الإيرادات اليومي"
    StatementType.MONTHLY_REVENUE_EXPENSE -> "كشف الإيرادات والمصروفات الشهري"
    StatementType.ANNUAL_ACCOUNT -> "الحساب السنوي / الحساب الختامي"
    StatementType.DAILY_EXPENSES -> "كشف المصروفات اليومية"
    StatementType.MONTHLY_EXPENSES -> "كشف المصروفات الشهرية"
    StatementType.ANNUAL_EXPENSES -> "كشف المصروفات السنوية"
    StatementType.RECEIPT_REGISTER -> "سجل سندات القبض"
    StatementType.DISBURSEMENT_REGISTER -> "سجل سندات الصرف"
    StatementType.FUND_REGISTER -> "سجل الصندوق"
    StatementType.FUND_BALANCE -> "كشف رصيد الصندوق"
    StatementType.BANK_DEPOSIT -> "سند إيداع البنك"
    StatementType.FINANCIAL_PERFORMANCE -> "تقرير الأداء المالي"
    StatementType.PAYROLL -> "كشف الرواتب"
    StatementType.STOCK_MOVEMENT -> "سجل حركة المخزون"
}
/** كشف الرواتب غير متاح: لا توجد وحدة رواتب في المشروع. */
fun StatementType.available() = this != StatementType.PAYROLL

/** تحويل نص المبلغ إلى الوحدة الصغرى بدقة تامة. */
fun parseMoney(input: String): Long = try {
    BigDecimal(input.trim().replace('٫', '.').replace(',', '.').replace("؜", ""))
        .setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValueExact()
} catch (e: Exception) { 0L }

fun formatMoney(value: Long): String {
    val neg = value < 0
    val v = kotlin.math.abs(value)
    val s = String.format(Locale.US, "%d.%02d", v / 100, v % 100)
    return if (neg) "-$s" else s
}
fun moneyWithCurrency(value: Long, currency: Currency) = "${formatMoney(value)} ${currency.code()}"

fun nowMillis() = System.currentTimeMillis()
private val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
fun formatTime(ts: Long): String = dateFmt.format(Date(ts))
fun todayOnly(ts: Long): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(ts))
fun monthOf(ts: Long): String = SimpleDateFormat("yyyy-MM", Locale.US).format(Date(ts))
fun yearOf(ts: Long): String = SimpleDateFormat("yyyy", Locale.US).format(Date(ts))

/** البصمة موحّدة مع SecurityManager.hash — مصدر واحد فقط. */
fun hashPassword(raw: String): String = SecurityManager.hash(raw)

/** حساب المبلغ الدقيق (Long) وفق طريقة البيع: 60 دقيقة = ساعة، 1 وحدة = 1000 لتر. */
fun calculateWaterOrderTotalExact(
    well: Well,
    quantityUnits: BigDecimal = BigDecimal.ZERO,
    durationMinutes: BigDecimal = BigDecimal.ZERO,
    liters: BigDecimal = BigDecimal.ZERO
): Long {
    val factor = BigDecimal(well.conversionFactor.coerceAtLeast(1L))
    val effectiveUnits = if (quantityUnits > BigDecimal.ZERO) quantityUnits
    else if (liters > BigDecimal.ZERO) liters.divide(factor, 6, RoundingMode.HALF_UP)
    else BigDecimal.ZERO

    val effectiveTimePrice = if (well.timePricePerUnit > 0L) well.timePricePerUnit else well.pricePerUnit
    val unitPrice = BigDecimal(well.pricePerUnit.coerceAtLeast(0L))
    val timePrice = BigDecimal(effectiveTimePrice.coerceAtLeast(0L))
    val hours = durationMinutes.divide(BigDecimal(60), 6, RoundingMode.HALF_UP)

    val total = when (well.saleMethod) {
        SaleMethod.QUANTITY -> effectiveUnits.multiply(unitPrice)
        SaleMethod.TIME -> {
            val h = if (durationMinutes > BigDecimal.ZERO) hours else effectiveUnits
            h.multiply(timePrice)
        }
        SaleMethod.MIXED -> {
            val timePart = hours.multiply(timePrice)
            val qtyPart = effectiveUnits.multiply(unitPrice)
            timePart.add(qtyPart)
        }
    }
    return total.setScale(0, RoundingMode.HALF_UP).longValueExact().coerceAtLeast(0L)
}

fun parseDecimalSafe(input: String): BigDecimal = try {
    val cleaned = input.trim().replace('٫', '.').replace(',', '.').replace("؜", "")
    if (cleaned.isEmpty()) BigDecimal.ZERO else BigDecimal(cleaned).coerceAtLeast(BigDecimal.ZERO)
} catch (_: Exception) {
    BigDecimal.ZERO
}

/* ------------------------------- الكيانات --------------------------------- */

@Serializable data class Organization(
    val id: String, val name: String, val code: String, val createdAt: Long, val active: Boolean = true,
    val workspaceId: String = ""
)

@Serializable data class Well(
    val id: String, val orgId: String, val name: String, val code: String,
    val location: String = "", val description: String = "",
    val managerName: String = "", val managerPhone: String = "",
    val energy: EnergyType = EnergyType.DIESEL, val saleMethod: SaleMethod = SaleMethod.QUANTITY,
    val currency: Currency = Currency.YER, val pricePerUnit: Long = 100000L,
    val unitName: String = "خزان", val conversionFactor: Long = 1000L,
    val hybridSources: List<String> = emptyList(), val waterMeterShared: Boolean? = null,
    val status: String = "نشط", val createdAt: Long = 0L, val notes: String = "",
    val timePricePerUnit: Long = 0L
)

@Serializable data class User(
    val id: String, val name: String, val phone: String, val loginId: String,
    val passwordHash: String, val active: Boolean = true, val createdAt: Long = 0L,
    val isDeveloper: Boolean = false,
    val sessionGeneration: Int = 1
)

@Serializable data class Membership(
    val id: String, val userId: String, val orgId: String, val wellId: String,
    val role: Role, val status: MembershipStatus = MembershipStatus.ACTIVE,
    val extraPermissions: List<String> = emptyList(), val createdAt: Long = 0L,
    val allowedPermissions: List<String> = emptyList()
)

@Serializable data class Invitation(
    val id: String, val code: String, val phone: String, val role: Role,
    val orgId: String, val wellId: String?, val type: InviteType,
    val status: InviteStatus = InviteStatus.PENDING, val createdAt: Long,
    val expiresAt: Long, val createdBy: String, val createdByName: String,
    val usedAt: Long? = null, val attempts: List<String> = emptyList(),
    val targetName: String = "", val reissuedFromId: String? = null,
    val allowedPermissions: List<String> = emptyList(),
    val workspaceId: String = "",
    val inviteLink: String = "",
    val codeHash: String = "",
    val acceptedByUid: String = "",
    val acceptedAt: Long? = null,
    val failedAttempts: Int = 0
)

@Serializable data class Beneficiary(
    val id: String, val wellId: String, val name: String, val phone: String = "",
    val address: String = "", val notes: String = "", val archived: Boolean = false,
    val createdAt: Long = 0L, val userId: String? = null
)

@Serializable data class VoucherAudit(
    val action: VoucherAction, val actorId: String, val actorName: String, val actorRole: Role?,
    val at: Long, val status: VoucherStatus, val effectAmount: Long = 0L, val detail: String = ""
)

@Serializable data class Voucher(
    val id: String, val number: String, val wellId: String, val orgId: String,
    val type: VoucherType, val beneficiaryId: String?, val beneficiaryName: String,
    val amount: Long, val paidAmount: Long = 0L, val discount: Long = 0L,
    val currency: Currency, val paymentMethod: PaymentMethod,
    val requestedQty: Int = 1, val unit: String = "", val priceSnapshot: Long = 0L,
    val energy: EnergyType, val saleMethod: SaleMethod,
    val status: VoucherStatus = VoucherStatus.PENDING,
    val approvedBy: String = "", val approvedAt: Long = 0L,
    val createdBy: String = "", val createdByName: String = "", val createdAt: Long = 0L,
    val wellName: String = "", val wellCode: String = "", val managerName: String = "",
    val notes: String = "", val pumpedQty: Int = 0, val deliveredQty: Int = 0,
    val maxSessions: Int = 1, val pumpingLocked: Boolean = false,
    val linkedVoucherId: String? = null,
    // الاعتماد المتبادل والتنفيذ الذري
    val creatorRole: Role? = null,
    val requiredApproverRole: Role? = null,
    val approverId: String? = null, val approverName: String = "", val approverRole: Role? = null,
    val executionId: String? = null, val executedAt: Long = 0L, val effectAmount: Long = 0L,
    val auditTrail: List<VoucherAudit> = emptyList(),
    val assignedOperatorId: String? = null, val assignedOperatorName: String = "",
    val supplierId: String? = null, val supplierName: String = "",
    val itemName: String = "", val itemQty: Int = 0, val itemUnit: String = "",
    val receivedQty: Int = 0, val settlementDirection: Int = 1, val invoiceNumber: String = "",
    // التوقيع الثاني (الاعتماد المزدوج للصرف/التوريد) + المرفقات + سبب الرفض
    val coApproverId: String? = null, val coApproverName: String = "",
    val coApproverRole: Role? = null, val coApprovedAt: Long = 0L,
    val attachments: List<String> = emptyList(), val rejectReason: String = "",
    val assignedCollectorId: String? = null, val assignedCollectorName: String = "",
    val operationId: String = "", val requestId: String? = null,
    val durationMinutes: Long = 0L, val requestedQtyDecimal: String = "",
    val rejectedQty: Int = 0, val damagedQty: Int = 0, val shortageNote: String = ""
) {
    val remaining: Long get() = (amount - discount - paidAmount).coerceAtLeast(0L)
    val pumpRemaining: Int get() = (requestedQty - pumpedQty).coerceAtLeast(0)
    fun pumpingWorkStatus(hasRunningSession: Boolean, hasPausedSession: Boolean): String = when {
        pumpingLocked || (requestedQty > 0 && pumpedQty >= requestedQty) -> "مكتمل الضخ"
        hasRunningSession -> "قيد الضخ"
        hasPausedSession -> "متوقف مؤقتاً"
        pumpedQty > 0 -> "قيد التنفيذ"
        else -> "بانتظار التنفيذ"
    }
    fun deliveryWorkStatus(): String = when {
        requestedQty > 0 && deliveredQty >= requestedQty -> "مكتمل التوزيع"
        deliveredQty > 0 -> "توزيع جزئي ($deliveredQty/${requestedQty})"
        pumpedQty > 0 -> "جاهز للتوزيع (مضخوخ $pumpedQty)"
        else -> "بانتظار التوزيع"
    }
}

@Serializable data class Payment(
    val id: String, val number: String, val wellId: String,
    val voucherId: String? = null, val beneficiaryId: String? = null,
    val supplierId: String? = null, val purchaseId: String? = null,
    val expenseId: String? = null, val amount: Long, val currency: Currency,
    val method: PaymentMethod, val kind: PaymentKind,
    val beforeApproval: Boolean, val createdBy: String, val createdByName: String,
    val createdAt: Long, val note: String = "", val receiptNo: String = "",
    val operationId: String = ""
)

@Serializable data class PumpingSession(
    val id: String, val voucherId: String, val wellId: String, val seq: Int,
    val qty: Int, val energy: EnergyType, val startTime: Long, val endTime: Long,
    val operatorName: String, val meterBefore: String = "", val meterAfter: String = "",
    val note: String = "", val createdAt: Long = 0L,
    // المرحلة الخامسة: سجل تشغيلي مستقل مرتبط بالسند
    val operatorId: String = "", val status: String = "COMPLETED",
    val stopReason: String = "", val durationMinutes: Long = 0L,
    val energySource: String = "", val fuelLiters: Long = 0L,
    val energyKwh: Long = 0L, val solarReading: String = "",
    val generatorHours: Long = 0L, val reportSent: Boolean = false,
    val pausedAt: Long = 0L, val resumedAt: Long = 0L,
    val operatorRole: Role? = null, val operationId: String = ""
) {
    fun statusLabelAr(): String = when (status) {
        "RUNNING" -> "قيد التنفيذ"
        "PAUSED" -> "متوقف مؤقتاً"
        "COMPLETED" -> "مكتمل"
        "STOPPED" -> "توقف جزئي"
        else -> "انتظار"
    }
}

/** حالة المعدات والمضخات والمحركات. */
@Serializable data class EquipmentStatus(
    val id: String, val wellId: String, val name: String, val status: String,
    val note: String, val createdBy: String, val createdByName: String, val createdAt: Long
)

/** تقرير تشغيل مرسل من المشغّل، محسوب من جلسات الضخ الفعلية. */
@Serializable data class OperationReport(
    val id: String, val wellId: String, val period: String, val lines: List<String>,
    val sessions: Int, val totalQty: Int, val totalMinutes: Long,
    val createdBy: String, val createdByName: String, val createdAt: Long
)

@Serializable data class Delivery(
    val id: String, val number: String, val voucherId: String, val wellId: String,
    val qty: Int, val responsible: String, val deliveredAt: Long, val note: String = "",
    // جلسة توزيع قابلة للاستئناف؛ deliveredAt يظل صفراً حتى تسجيل التسليم الفعلي.
    val status: String = "COMPLETED", val startedAt: Long = 0L,
    val pausedAt: Long = 0L, val resumedAt: Long = 0L, val endedAt: Long = 0L,
    val distributorId: String = ""
)

@Serializable data class Approval(
    val userId: String, val userName: String, val at: Long, val decision: String = "موافقة"
)

@Serializable data class Expense(
    val id: String, val number: String, val wellId: String, val category: String,
    val amount: Long, val currency: Currency, val reason: String,
    val paymentMethod: PaymentMethod, val paid: Long = 0L,
    val status: DocStatus = DocStatus.WAITING_MANAGER,
    val managerApproval: Approval? = null, val accountantApproval: Approval? = null,
    val createdBy: String, val createdByName: String, val createdAt: Long,
    val voucherId: String? = null, val note: String = ""
) { val remaining: Long get() = (amount - paid).coerceAtLeast(0L) }

@Serializable data class Purchase(
    val id: String, val number: String, val wellId: String,
    val supplierId: String?, val supplierName: String, val item: String,
    val qty: Int, val unit: String, val unitPrice: Long,
    val amount: Long, val currency: Currency, val paymentMethod: PaymentMethod,
    val paid: Long = 0L, val status: DocStatus = DocStatus.WAITING_MANAGER,
    val managerApproval: Approval? = null, val accountantApproval: Approval? = null,
    val receivedQty: Int = 0, val createdBy: String, val createdByName: String,
    val createdAt: Long, val voucherId: String? = null, val note: String = "",
    val rejectedQty: Int = 0, val damagedQty: Int = 0, val shortageNote: String = ""
) { val remaining: Long get() = (amount - paid).coerceAtLeast(0L) }

@Serializable data class Supplier(
    val id: String, val wellId: String, val name: String, val phone: String = "",
    val notes: String = "", val archived: Boolean = false, val createdAt: Long = 0L
)

@Serializable data class InventoryItem(
    val id: String, val wellId: String, val name: String, val unit: String,
    val qty: Int = 0, val minQty: Int = 0, val location: String = ""
)

@Serializable data class StockMovement(
    val id: String, val wellId: String, val itemId: String, val itemName: String,
    val qtyDelta: Int, val refType: String, val refId: String,
    val createdAt: Long, val note: String = ""
)

@Serializable data class Shift(
    val id: String, val wellId: String, val openedBy: String, val openedAt: Long,
    val openingBalance: Long, val status: ShiftStatus = ShiftStatus.OPEN,
    val closedAt: Long = 0L, val actualBalance: Long = 0L,
    val expectedBalance: Long = 0L, val difference: Long = 0L, val note: String = ""
)

@Serializable data class AppNotification(
    val id: String, val wellId: String?, val targetRoles: List<String>,
    val title: String, val body: String, val createdAt: Long,
    val readBy: List<String> = emptyList(), val refId: String = ""
)

@Serializable data class AuditEntry(
    val id: String, val actorId: String, val actorName: String, val action: String,
    val entity: String, val entityId: String, val wellId: String?,
    val at: Long, val details: String = "",
    val actorRole: String? = null, val result: String = "نجاح",
    val previousStatus: String = "", val newStatus: String = "",
    val deviceId: String = "", val sessionId: String = ""
)

/** ملاحظة / مخالفة / تقرير رقابي — الإنشاء الوحيد المسموح للرقابة. */
@Serializable data class AuditNote(
    val id: String, val wellId: String, val kind: String, val title: String,
    val body: String, val createdBy: String, val createdByName: String,
    val createdAt: Long, val refId: String = "",
    val attachment: String = "", val recommendation: String = ""
)

/** تقرير رقابي محسوب من الملاحظات والمخالفات وسجل التدقيق الفعلي. */
@Serializable data class AuditReport(
    val id: String, val wellId: String, val title: String, val period: String,
    val lines: List<String>, val notes: Int, val violations: Int,
    val createdBy: String, val createdByName: String, val createdAt: Long
)

/** إيداع نقدي مع إثبات — يسجّله المحصّل فقط. */
@Serializable data class DepositRecord(
    val id: String, val wellId: String, val amount: Long, val currency: Currency,
    val proof: String, val createdBy: String, val createdByName: String, val createdAt: Long,
    val supplyOrderId: String? = null, val bankNoticeNo: String = "",
    val attachment: String = "", val reconciled: Boolean = false,
    val reconciledBy: String = "", val reconciledAt: Long = 0L
)

/** أمر توريد صادر من المسؤول المالي — المحصّل ينفّذ الإيداع الفعلي فقط. */
@Serializable data class SupplyOrder(
    val id: String, val wellId: String, val number: String, val amount: Long,
    val currency: Currency, val purpose: String, val createdBy: String,
    val createdByName: String, val createdAt: Long, val status: String = "PENDING",
    val depositId: String? = null, val approvedBy: String? = null,
    val approvedByName: String = "", val approvedAt: Long = 0L
)

/** عهدة نقدية مصرّح بها بتوقيعين مستقلين. */
@Serializable data class PettyCashFund(
    val id: String, val wellId: String, val ceiling: Long, val opening: Long,
    val remaining: Long, val status: String = "PENDING",
    val managerApproval: Approval? = null, val accountantApproval: Approval? = null,
    val createdBy: String, val createdByName: String, val createdAt: Long
)

/** طلب صرف من العهدة: إنشاء ← توقيعان مستقلان ← تنفيذ، منفصلة عن التسوية. */
@Serializable data class PettyCashRequest(
    val id: String, val wellId: String, val fundId: String, val amount: Long,
    val description: String, val attachment: String, val createdBy: String,
    val createdByName: String, val createdAt: Long, val status: String = "PENDING",
    val managerApproval: Approval? = null, val accountantApproval: Approval? = null,
    val executedAt: Long = 0L
)

/** حركة عهدة: مصروف أو تسوية، بمرفق موثق. */
@Serializable data class PettyCashMovement(
    val id: String, val wellId: String, val fundId: String, val kind: String,
    val amount: Long, val description: String, val attachment: String,
    val createdBy: String, val createdByName: String, val createdAt: Long
)

/** قراءة عداد مكلّف بها المحصّل عند عدم توفر قارئ عدادات. */
@Serializable data class MeterReading(
    val id: String, val wellId: String, val voucherId: String,
    val before: String, val after: String, val createdBy: String,
    val createdByName: String, val createdAt: Long
)

/** بلاغ عطل / احتياج صيانة يسجّله المشغّل. */
@Serializable data class MaintenanceRecord(
    val id: String, val wellId: String, val kind: String, val description: String,
    val createdBy: String, val createdByName: String, val createdAt: Long
)

@Serializable data class BackupSnapshot(
    val id: String, val at: Long, val actorName: String, val json: String
)

@Serializable data class AppSettings(
    val darkMode: Boolean = true, val biometricEnabled: Boolean = false,
    val assistantEnabled: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val sessionTimeoutMinutes: Int = 30,
    val autoBackupEnabled: Boolean = true,
    val lastBackupAt: Long = 0L,
    val preferredPaperSize: PaperSize = PaperSize.A4,
    val thermalPrintEnabled: Boolean = false,
    val pairedPrinterAddress: String = "",
    val pairedPrinterName: String = "",
    val timeUnits: List<String> = listOf("دقيقة", "ساعة"),
    val quantityUnits: List<String> = listOf("خزان", "ربع خزان", "وحدة", "لتر"),
    val expenseTypes: List<String> = listOf("وقود", "صيانة", "رواتب", "كهرباء", "نقل", "أخرى"),
    val purchaseTypes: List<String> = listOf("وقود", "قطع غيار", "مضخة", "أنابيب", "أخرى"),
    val paymentMethods: List<String> = listOf("نقدي", "آجل", "جزئي"),
    val maintenanceTypes: List<String> = listOf("تغيير زيت", "فلاتر", "عطل مضخة", "عطل كهرباء", "أخرى"),
    val notificationsByRole: Map<String, List<String>> = emptyMap()
)

@Serializable data class Session(
    val userId: String, val role: Role, val activeWellId: String? = null,
    val loginAt: Long = 0L, val lastActiveAt: Long = 0L,
    val sessionId: String = "", val deviceId: String = "",
    val sessionGeneration: Int = 1
)

/** قيد محاسبي (دفتر) — تسجيل دفتري بلا أثر نقدي على الصندوق. */
@Serializable data class AccountingEntry(
    val id: String, val wellId: String, val kind: String, val amount: Long,
    val currency: Currency, val account: String, val description: String,
    val createdBy: String, val createdByName: String, val createdAt: Long,
    val attachments: List<String> = emptyList(), val refVoucherId: String? = null
)

/** فاتورة صادرة — لا تُعد قبضاً، القبض الفعلي للمحصّل. */
@Serializable data class Invoice(
    val id: String, val wellId: String, val number: String, val partyName: String,
    val amount: Long, val currency: Currency, val description: String,
    val createdBy: String, val createdByName: String, val createdAt: Long,
    val attachments: List<String> = emptyList()
)

/** كشف مالي محفوظ بلقطة محسوبة من السجلات الفعلية وقت الإعداد. */
@Serializable data class FinancialStatement(
    val id: String, val wellId: String, val type: StatementType, val period: String,
    val lines: List<String>, val totalIncome: Long, val totalExpense: Long,
    val surplus: Long, val generatedBy: String, val generatedByName: String,
    val generatedAt: Long
)

/** طلب تسجيل مستفيد جديد (تسجيل ذاتي ينتظر اعتماد أمين الصندوق، مرتبط ببئر واحد فقط). */
@Serializable data class BeneficiaryRegistrationRequest(
    val id: String, val wellId: String, val name: String, val phone: String,
    val passwordHash: String, val address: String = "", val notes: String = "",
    val status: RegistrationStatus = RegistrationStatus.PENDING_APPROVAL,
    val createdAt: Long, val deviceId: String = "",
    val reviewedBy: String? = null, val reviewedByName: String = "",
    val reviewedAt: Long = 0L, val rejectionReason: String = "",
    val createdUserId: String? = null, val createdBeneficiaryId: String? = null
)

/** الجهاز الموثوق المرتبط بحساب المستخدم. */
@Serializable data class TrustedDevice(
    val id: String, val userId: String, val deviceId: String,
    val deviceLabel: String = "الجهاز الحالي", val trusted: Boolean = true,
    val boundAt: Long, val lastUsedAt: Long = boundAt, val active: Boolean = true,
    val revokedAt: Long = 0L, val revokedReason: String = ""
)

/** طلب تغيير الجهاز الموثوق. */
@Serializable data class DeviceChangeRequest(
    val id: String, val userId: String, val userName: String, val wellId: String,
    val oldDeviceId: String = "", val newDeviceId: String, val newDeviceLabel: String = "",
    val reason: String, val status: DeviceRequestStatus = DeviceRequestStatus.PENDING,
    val createdAt: Long, val reviewedBy: String? = null, val reviewedByName: String = "",
    val reviewedAt: Long = 0L, val reviewNote: String = ""
)

/** طلب مياه أو زيادة صادر من المستفيد — قابل للتعديل والإلغاء قبل الاعتماد فقط. */
@Serializable data class WaterOrderRequest(
    val id: String, val requestNumber: String, val wellId: String, val orgId: String,
    val beneficiaryId: String, val beneficiaryUserId: String, val beneficiaryName: String,
    val requestType: WaterRequestType = WaterRequestType.WATER,
    val linkedVoucherId: String? = null,
    val requestedQty: Int = 1, val requestedQtyDecimal: String = "1",
    val durationMinutes: Long = 0L, val requestedLiters: Long = 0L,
    val unit: String = "", val calculatedAmount: Long = 0L, val currency: Currency = Currency.YER,
    val paymentMethod: PaymentMethod = PaymentMethod.DEFERRED,
    val notes: String = "", val status: WaterRequestStatus = WaterRequestStatus.SUBMITTED,
    val createdAt: Long, val updatedAt: Long = createdAt,
    val reviewedBy: String? = null, val reviewedByName: String = "", val reviewedAt: Long = 0L,
    val returnOrRejectReason: String = "", val generatedVoucherId: String? = null,
    val operationId: String = "", val editHistory: List<String> = emptyList()
)

/** سجل حالة المزامنة المحلية وصندوق الصادر الدائم (Offline-First). */
@Serializable data class SyncQueueItem(
    val id: String, val entityType: String, val entityId: String, val action: String,
    val wellId: String?, val createdAt: Long,
    val status: SyncItemStatus = SyncItemStatus.LOCAL_SAVED,
    val deviceId: String = "", val transactionKey: String = "",
    val collectionName: String = "", val attempts: Int = 0,
    val lastError: String = "", val updatedAt: Long = createdAt
)

@Serializable data class AppState(
    val schemaVersion: Int = 1,
    val session: Session? = null,
    val organizations: List<Organization> = emptyList(),
    val wells: List<Well> = emptyList(),
    val users: List<User> = emptyList(),
    val memberships: List<Membership> = emptyList(),
    val invitations: List<Invitation> = emptyList(),
    val beneficiaries: List<Beneficiary> = emptyList(),
    val vouchers: List<Voucher> = emptyList(),
    val payments: List<Payment> = emptyList(),
    val pumpingSessions: List<PumpingSession> = emptyList(),
    val deliveries: List<Delivery> = emptyList(),
    val expenses: List<Expense> = emptyList(),
    val purchases: List<Purchase> = emptyList(),
    val suppliers: List<Supplier> = emptyList(),
    val inventoryItems: List<InventoryItem> = emptyList(),
    val stockMovements: List<StockMovement> = emptyList(),
    val shifts: List<Shift> = emptyList(),
    val notifications: List<AppNotification> = emptyList(),
    val audit: List<AuditEntry> = emptyList(),
    val features: Map<String, Boolean> = emptyMap(),
    val settings: AppSettings = AppSettings(),
    val counters: Map<String, Long> = emptyMap(),
    val backups: List<BackupSnapshot> = emptyList(),
    val drafts: List<String> = emptyList(),
    val executedTransactionIds: List<String> = emptyList(),
    val auditNotes: List<AuditNote> = emptyList(),
    val maintenanceRecords: List<MaintenanceRecord> = emptyList(),
    val deposits: List<DepositRecord> = emptyList(),
    val accountingEntries: List<AccountingEntry> = emptyList(),
    val invoices: List<Invoice> = emptyList(),
    val statements: List<FinancialStatement> = emptyList(),
    val supplyOrders: List<SupplyOrder> = emptyList(),
    val pettyCashFunds: List<PettyCashFund> = emptyList(),
    val pettyCashMovements: List<PettyCashMovement> = emptyList(),
    val meterReadings: List<MeterReading> = emptyList(),
    val equipmentStatuses: List<EquipmentStatus> = emptyList(),
    val operationReports: List<OperationReport> = emptyList(),
    val auditReports: List<AuditReport> = emptyList(),
    val pettyCashRequests: List<PettyCashRequest> = emptyList(),
    val roleFeatures: Map<String, Map<String, Boolean>> = emptyMap(),
    val beneficiaryRegistrations: List<BeneficiaryRegistrationRequest> = emptyList(),
    val trustedDevices: List<TrustedDevice> = emptyList(),
    val deviceChangeRequests: List<DeviceChangeRequest> = emptyList(),
    val waterRequests: List<WaterOrderRequest> = emptyList(),
    val syncQueue: List<SyncQueueItem> = emptyList(),
    val isRemoteSyncConfigured: Boolean = false
)

/* ---------------- الحالة الابتدائية النظيفة للإنتاج (بدون بيانات تجريبية) ---------- */

fun initialState(): AppState = AppState(
    features = defaultFeatures(),
    roleFeatures = defaultRoleFeatures()
)

fun defaultFeatures(): Map<String, Boolean> = mapOf(
    "dashboard" to true, "developer" to true, "invites" to true, "wells" to true,
    "beneficiaries" to true, "vouchers" to true, "voucherDetail" to true,
    "pumping" to true, "delivery" to true, "finance" to true, "employees" to true,
    "notifications" to true, "audit" to true, "assistant" to true,
    "settings" to true, "maintenance" to true, "myProfile" to true,
    "operationsHub" to true, "reports" to true
)

fun defaultRoleFeatures(): Map<String, Map<String, Boolean>> = Role.entries.associate { role ->
    role.name to roleRoutes[role].orEmpty().associateWith { true }
}
