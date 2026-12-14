package com.agon.app.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.agon.app.data.AccountingEntry
import com.agon.app.data.Approval
import com.agon.app.data.Currency
import com.agon.app.data.DepositRecord
import com.agon.app.data.DocStatus
import com.agon.app.data.Expense
import com.agon.app.data.FinancialStatement
import com.agon.app.data.InventoryItem
import com.agon.app.data.Invoice
import com.agon.app.data.Payment
import com.agon.app.data.PaymentKind
import com.agon.app.data.PaymentMethod
import com.agon.app.data.PettyCashFund
import com.agon.app.data.PettyCashMovement
import com.agon.app.data.PettyCashRequest
import com.agon.app.data.Purchase
import com.agon.app.data.StatementType
import com.agon.app.data.StockMovement
import com.agon.app.data.Supplier
import com.agon.app.data.SupplyOrder

@Entity(
    tableName = "suppliers",
    foreignKeys = [
        ForeignKey(entity = WellEntity::class, parentColumns = ["id"], childColumns = ["wellId"], onDelete = ForeignKey.RESTRICT)
    ],
    indices = [Index(value = ["wellId"])]
)
data class SupplierEntity(
    @PrimaryKey val id: String,
    val wellId: String,
    val name: String,
    val phone: String,
    val notes: String,
    val archived: Boolean,
    val createdAt: Long
)

fun Supplier.toEntity() = SupplierEntity(id, wellId, name, phone, notes, archived, createdAt)
fun SupplierEntity.toDomain() = Supplier(id, wellId, name, phone, notes, archived, createdAt)

@Entity(
    tableName = "inventory_items",
    foreignKeys = [
        ForeignKey(entity = WellEntity::class, parentColumns = ["id"], childColumns = ["wellId"], onDelete = ForeignKey.RESTRICT)
    ],
    indices = [
        Index(value = ["wellId"]),
        Index(value = ["wellId", "name"], unique = true)
    ]
)
data class InventoryItemEntity(
    @PrimaryKey val id: String,
    val wellId: String,
    val name: String,
    val unit: String,
    val qty: Int,
    val minQty: Int,
    val location: String
)

fun InventoryItem.toEntity() = InventoryItemEntity(id, wellId, name, unit, qty, minQty, location)
fun InventoryItemEntity.toDomain() = InventoryItem(id, wellId, name, unit, qty, minQty, location)

@Entity(
    tableName = "stock_movements",
    foreignKeys = [
        ForeignKey(entity = WellEntity::class, parentColumns = ["id"], childColumns = ["wellId"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = InventoryItemEntity::class, parentColumns = ["id"], childColumns = ["itemId"], onDelete = ForeignKey.RESTRICT)
    ],
    indices = [Index(value = ["wellId"]), Index(value = ["itemId"])]
)
data class StockMovementEntity(
    @PrimaryKey val id: String,
    val wellId: String,
    val itemId: String,
    val itemName: String,
    val qtyDelta: Int,
    val refType: String,
    val refId: String,
    val createdAt: Long,
    val note: String
)

fun StockMovement.toEntity() = StockMovementEntity(id, wellId, itemId, itemName, qtyDelta, refType, refId, createdAt, note)
fun StockMovementEntity.toDomain() = StockMovement(id, wellId, itemId, itemName, qtyDelta, refType, refId, createdAt, note)

@Entity(
    tableName = "expenses",
    foreignKeys = [
        ForeignKey(entity = WellEntity::class, parentColumns = ["id"], childColumns = ["wellId"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = VoucherEntity::class, parentColumns = ["id"], childColumns = ["voucherId"], onDelete = ForeignKey.SET_NULL)
    ],
    indices = [
        Index(value = ["wellId"]),
        Index(value = ["voucherId"]),
        Index(value = ["wellId", "number"], unique = true)
    ]
)
data class ExpenseEntity(
    @PrimaryKey val id: String,
    val number: String,
    val wellId: String,
    val category: String,
    val amount: Long,
    val currency: Currency,
    val reason: String,
    val paymentMethod: PaymentMethod,
    val paid: Long,
    val status: DocStatus,
    val managerApproval: Approval?,
    val accountantApproval: Approval?,
    val createdBy: String,
    val createdByName: String,
    val createdAt: Long,
    val voucherId: String?,
    val note: String
)

fun Expense.toEntity() = ExpenseEntity(
    id, number, wellId, category, amount, currency, reason, paymentMethod,
    paid, status, managerApproval, accountantApproval, createdBy, createdByName,
    createdAt, voucherId.nullIfBlank(), note
)

fun ExpenseEntity.toDomain() = Expense(
    id, number, wellId, category, amount, currency, reason, paymentMethod,
    paid, status, managerApproval, accountantApproval, createdBy, createdByName,
    createdAt, voucherId, note
)

@Entity(
    tableName = "purchases",
    foreignKeys = [
        ForeignKey(entity = WellEntity::class, parentColumns = ["id"], childColumns = ["wellId"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = SupplierEntity::class, parentColumns = ["id"], childColumns = ["supplierId"], onDelete = ForeignKey.SET_NULL),
        ForeignKey(entity = VoucherEntity::class, parentColumns = ["id"], childColumns = ["voucherId"], onDelete = ForeignKey.SET_NULL)
    ],
    indices = [
        Index(value = ["wellId"]),
        Index(value = ["supplierId"]),
        Index(value = ["voucherId"]),
        Index(value = ["wellId", "number"], unique = true)
    ]
)
data class PurchaseEntity(
    @PrimaryKey val id: String,
    val number: String,
    val wellId: String,
    val supplierId: String?,
    val supplierName: String,
    val item: String,
    val qty: Int,
    val unit: String,
    val unitPrice: Long,
    val amount: Long,
    val currency: Currency,
    val paymentMethod: PaymentMethod,
    val paid: Long,
    val status: DocStatus,
    val managerApproval: Approval?,
    val accountantApproval: Approval?,
    val receivedQty: Int,
    val createdBy: String,
    val createdByName: String,
    val createdAt: Long,
    val voucherId: String?,
    val note: String,
    val rejectedQty: Int,
    val damagedQty: Int,
    val shortageNote: String
)

fun Purchase.toEntity() = PurchaseEntity(
    id, number, wellId, supplierId.nullIfBlank(), supplierName, item, qty, unit, unitPrice,
    amount, currency, paymentMethod, paid, status, managerApproval, accountantApproval,
    receivedQty, createdBy, createdByName, createdAt, voucherId.nullIfBlank(), note,
    rejectedQty, damagedQty, shortageNote
)

fun PurchaseEntity.toDomain() = Purchase(
    id, number, wellId, supplierId, supplierName, item, qty, unit, unitPrice,
    amount, currency, paymentMethod, paid, status, managerApproval, accountantApproval,
    receivedQty, createdBy, createdByName, createdAt, voucherId, note,
    rejectedQty, damagedQty, shortageNote
)

@Entity(
    tableName = "supply_orders",
    foreignKeys = [
        ForeignKey(entity = WellEntity::class, parentColumns = ["id"], childColumns = ["wellId"], onDelete = ForeignKey.RESTRICT)
    ],
    indices = [
        Index(value = ["wellId"]),
        Index(value = ["wellId", "number"], unique = true)
    ]
)
data class SupplyOrderEntity(
    @PrimaryKey val id: String,
    val wellId: String,
    val number: String,
    val amount: Long,
    val currency: Currency,
    val purpose: String,
    val createdBy: String,
    val createdByName: String,
    val createdAt: Long,
    val status: String,
    val depositId: String?,
    val approvedBy: String?,
    val approvedByName: String,
    val approvedAt: Long
)

fun SupplyOrder.toEntity() = SupplyOrderEntity(
    id, wellId, number, amount, currency, purpose, createdBy, createdByName,
    createdAt, status, depositId.nullIfBlank(), approvedBy.nullIfBlank(), approvedByName, approvedAt
)

fun SupplyOrderEntity.toDomain() = SupplyOrder(
    id, wellId, number, amount, currency, purpose, createdBy, createdByName,
    createdAt, status, depositId, approvedBy, approvedByName, approvedAt
)

@Entity(
    tableName = "deposits",
    foreignKeys = [
        ForeignKey(entity = WellEntity::class, parentColumns = ["id"], childColumns = ["wellId"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = SupplyOrderEntity::class, parentColumns = ["id"], childColumns = ["supplyOrderId"], onDelete = ForeignKey.SET_NULL)
    ],
    indices = [
        Index(value = ["wellId"]),
        Index(value = ["supplyOrderId"])
    ]
)
data class DepositRecordEntity(
    @PrimaryKey val id: String,
    val wellId: String,
    val amount: Long,
    val currency: Currency,
    val proof: String,
    val createdBy: String,
    val createdByName: String,
    val createdAt: Long,
    val supplyOrderId: String?,
    val bankNoticeNo: String,
    val attachment: String,
    val reconciled: Boolean,
    val reconciledBy: String,
    val reconciledAt: Long
)

fun DepositRecord.toEntity() = DepositRecordEntity(
    id, wellId, amount, currency, proof, createdBy, createdByName, createdAt,
    supplyOrderId.nullIfBlank(), bankNoticeNo, attachment, reconciled, reconciledBy, reconciledAt
)

fun DepositRecordEntity.toDomain() = DepositRecord(
    id, wellId, amount, currency, proof, createdBy, createdByName, createdAt,
    supplyOrderId, bankNoticeNo, attachment, reconciled, reconciledBy, reconciledAt
)

@Entity(
    tableName = "payments",
    foreignKeys = [
        ForeignKey(entity = WellEntity::class, parentColumns = ["id"], childColumns = ["wellId"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = VoucherEntity::class, parentColumns = ["id"], childColumns = ["voucherId"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = BeneficiaryEntity::class, parentColumns = ["id"], childColumns = ["beneficiaryId"], onDelete = ForeignKey.SET_NULL),
        ForeignKey(entity = SupplierEntity::class, parentColumns = ["id"], childColumns = ["supplierId"], onDelete = ForeignKey.SET_NULL),
        ForeignKey(entity = PurchaseEntity::class, parentColumns = ["id"], childColumns = ["purchaseId"], onDelete = ForeignKey.SET_NULL),
        ForeignKey(entity = ExpenseEntity::class, parentColumns = ["id"], childColumns = ["expenseId"], onDelete = ForeignKey.SET_NULL)
    ],
    indices = [
        Index(value = ["wellId"]),
        Index(value = ["voucherId"]),
        Index(value = ["beneficiaryId"]),
        Index(value = ["supplierId"]),
        Index(value = ["purchaseId"]),
        Index(value = ["expenseId"]),
        Index(value = ["wellId", "receiptNoNormalized"], unique = true)
    ]
)
data class PaymentEntity(
    @PrimaryKey val id: String,
    val number: String,
    val wellId: String,
    val voucherId: String?,
    val beneficiaryId: String?,
    val supplierId: String?,
    val purchaseId: String?,
    val expenseId: String?,
    val amount: Long,
    val currency: Currency,
    val method: PaymentMethod,
    val kind: PaymentKind,
    val beforeApproval: Boolean,
    val createdBy: String,
    val createdByName: String,
    val createdAt: Long,
    val note: String,
    val receiptNo: String,
    val receiptNoNormalized: String?,
    val operationId: String
)

fun Payment.toEntity() = PaymentEntity(
    id, number, wellId, voucherId.nullIfBlank(), beneficiaryId.nullIfBlank(),
    supplierId.nullIfBlank(), purchaseId.nullIfBlank(), expenseId.nullIfBlank(),
    amount, currency, method, kind, beforeApproval, createdBy, createdByName,
    createdAt, note, receiptNo, receiptNo.nullIfBlank(), operationId
)

fun PaymentEntity.toDomain() = Payment(
    id, number, wellId, voucherId, beneficiaryId, supplierId, purchaseId,
    expenseId, amount, currency, method, kind, beforeApproval, createdBy,
    createdByName, createdAt, note, receiptNo, operationId
)

@Entity(
    tableName = "accounting_entries",
    foreignKeys = [
        ForeignKey(entity = WellEntity::class, parentColumns = ["id"], childColumns = ["wellId"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = VoucherEntity::class, parentColumns = ["id"], childColumns = ["refVoucherId"], onDelete = ForeignKey.SET_NULL)
    ],
    indices = [Index(value = ["wellId"]), Index(value = ["refVoucherId"])]
)
data class AccountingEntryEntity(
    @PrimaryKey val id: String,
    val wellId: String,
    val kind: String,
    val amount: Long,
    val currency: Currency,
    val account: String,
    val description: String,
    val createdBy: String,
    val createdByName: String,
    val createdAt: Long,
    val attachments: List<String>,
    val refVoucherId: String?
)

fun AccountingEntry.toEntity() = AccountingEntryEntity(
    id, wellId, kind, amount, currency, account, description, createdBy,
    createdByName, createdAt, attachments, refVoucherId.nullIfBlank()
)

fun AccountingEntryEntity.toDomain() = AccountingEntry(
    id, wellId, kind, amount, currency, account, description, createdBy,
    createdByName, createdAt, attachments, refVoucherId
)

@Entity(
    tableName = "invoices",
    foreignKeys = [
        ForeignKey(entity = WellEntity::class, parentColumns = ["id"], childColumns = ["wellId"], onDelete = ForeignKey.RESTRICT)
    ],
    indices = [
        Index(value = ["wellId"]),
        Index(value = ["wellId", "number"], unique = true)
    ]
)
data class InvoiceEntity(
    @PrimaryKey val id: String,
    val wellId: String,
    val number: String,
    val partyName: String,
    val amount: Long,
    val currency: Currency,
    val description: String,
    val createdBy: String,
    val createdByName: String,
    val createdAt: Long,
    val attachments: List<String>
)

fun Invoice.toEntity() = InvoiceEntity(id, wellId, number, partyName, amount, currency, description, createdBy, createdByName, createdAt, attachments)
fun InvoiceEntity.toDomain() = Invoice(id, wellId, number, partyName, amount, currency, description, createdBy, createdByName, createdAt, attachments)

@Entity(
    tableName = "financial_statements",
    foreignKeys = [
        ForeignKey(entity = WellEntity::class, parentColumns = ["id"], childColumns = ["wellId"], onDelete = ForeignKey.RESTRICT)
    ],
    indices = [Index(value = ["wellId"])]
)
data class FinancialStatementEntity(
    @PrimaryKey val id: String,
    val wellId: String,
    val type: StatementType,
    val period: String,
    val lines: List<String>,
    val totalIncome: Long,
    val totalExpense: Long,
    val surplus: Long,
    val generatedBy: String,
    val generatedByName: String,
    val generatedAt: Long
)

fun FinancialStatement.toEntity() = FinancialStatementEntity(id, wellId, type, period, lines, totalIncome, totalExpense, surplus, generatedBy, generatedByName, generatedAt)
fun FinancialStatementEntity.toDomain() = FinancialStatement(id, wellId, type, period, lines, totalIncome, totalExpense, surplus, generatedBy, generatedByName, generatedAt)

@Entity(
    tableName = "petty_cash_funds",
    foreignKeys = [
        ForeignKey(entity = WellEntity::class, parentColumns = ["id"], childColumns = ["wellId"], onDelete = ForeignKey.RESTRICT)
    ],
    indices = [Index(value = ["wellId"])]
)
data class PettyCashFundEntity(
    @PrimaryKey val id: String,
    val wellId: String,
    val ceiling: Long,
    val opening: Long,
    val remaining: Long,
    val status: String,
    val managerApproval: Approval?,
    val accountantApproval: Approval?,
    val createdBy: String,
    val createdByName: String,
    val createdAt: Long
)

fun PettyCashFund.toEntity() = PettyCashFundEntity(id, wellId, ceiling, opening, remaining, status, managerApproval, accountantApproval, createdBy, createdByName, createdAt)
fun PettyCashFundEntity.toDomain() = PettyCashFund(id, wellId, ceiling, opening, remaining, status, managerApproval, accountantApproval, createdBy, createdByName, createdAt)

@Entity(
    tableName = "petty_cash_requests",
    foreignKeys = [
        ForeignKey(entity = WellEntity::class, parentColumns = ["id"], childColumns = ["wellId"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = PettyCashFundEntity::class, parentColumns = ["id"], childColumns = ["fundId"], onDelete = ForeignKey.RESTRICT)
    ],
    indices = [Index(value = ["wellId"]), Index(value = ["fundId"])]
)
data class PettyCashRequestEntity(
    @PrimaryKey val id: String,
    val wellId: String,
    val fundId: String,
    val amount: Long,
    val description: String,
    val attachment: String,
    val createdBy: String,
    val createdByName: String,
    val createdAt: Long,
    val status: String,
    val managerApproval: Approval?,
    val accountantApproval: Approval?,
    val executedAt: Long
)

fun PettyCashRequest.toEntity() = PettyCashRequestEntity(id, wellId, fundId, amount, description, attachment, createdBy, createdByName, createdAt, status, managerApproval, accountantApproval, executedAt)
fun PettyCashRequestEntity.toDomain() = PettyCashRequest(id, wellId, fundId, amount, description, attachment, createdBy, createdByName, createdAt, status, managerApproval, accountantApproval, executedAt)

@Entity(
    tableName = "petty_cash_movements",
    foreignKeys = [
        ForeignKey(entity = WellEntity::class, parentColumns = ["id"], childColumns = ["wellId"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = PettyCashFundEntity::class, parentColumns = ["id"], childColumns = ["fundId"], onDelete = ForeignKey.RESTRICT)
    ],
    indices = [Index(value = ["wellId"]), Index(value = ["fundId"])]
)
data class PettyCashMovementEntity(
    @PrimaryKey val id: String,
    val wellId: String,
    val fundId: String,
    val kind: String,
    val amount: Long,
    val description: String,
    val attachment: String,
    val createdBy: String,
    val createdByName: String,
    val createdAt: Long
)

fun PettyCashMovement.toEntity() = PettyCashMovementEntity(id, wellId, fundId, kind, amount, description, attachment, createdBy, createdByName, createdAt)
fun PettyCashMovementEntity.toDomain() = PettyCashMovement(id, wellId, fundId, kind, amount, description, attachment, createdBy, createdByName, createdAt)
