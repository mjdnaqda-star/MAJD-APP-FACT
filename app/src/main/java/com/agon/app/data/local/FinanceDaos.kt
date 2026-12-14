package com.agon.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface SupplierDao {
    @Query("SELECT * FROM suppliers ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<SupplierEntity>>

    @Query("SELECT * FROM suppliers ORDER BY createdAt ASC")
    suspend fun getAll(): List<SupplierEntity>

    @Query("SELECT COUNT(*) FROM suppliers")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllStrict(items: List<SupplierEntity>)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateAllStrict(items: List<SupplierEntity>)

    @Upsert
    suspend fun upsertAll(items: List<SupplierEntity>)

    @Query("DELETE FROM suppliers WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM suppliers")
    suspend fun deleteAll()
}

@Dao
interface InventoryItemDao {
    @Query("SELECT * FROM inventory_items ORDER BY name ASC")
    fun observeAll(): Flow<List<InventoryItemEntity>>

    @Query("SELECT * FROM inventory_items ORDER BY name ASC")
    suspend fun getAll(): List<InventoryItemEntity>

    @Query("SELECT COUNT(*) FROM inventory_items")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllStrict(items: List<InventoryItemEntity>)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateAllStrict(items: List<InventoryItemEntity>)

    @Upsert
    suspend fun upsertAll(items: List<InventoryItemEntity>)

    @Query("DELETE FROM inventory_items WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM inventory_items")
    suspend fun deleteAll()
}

@Dao
interface StockMovementDao {
    @Query("SELECT * FROM stock_movements ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<StockMovementEntity>>

    @Query("SELECT * FROM stock_movements ORDER BY createdAt ASC")
    suspend fun getAll(): List<StockMovementEntity>

    @Query("SELECT COUNT(*) FROM stock_movements")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllStrict(items: List<StockMovementEntity>)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateAllStrict(items: List<StockMovementEntity>)

    @Upsert
    suspend fun upsertAll(items: List<StockMovementEntity>)

    @Query("DELETE FROM stock_movements WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM stock_movements")
    suspend fun deleteAll()
}

@Dao
interface ExpenseDao {
    @Query("SELECT * FROM expenses ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<ExpenseEntity>>

    @Query("SELECT * FROM expenses ORDER BY createdAt ASC")
    suspend fun getAll(): List<ExpenseEntity>

    @Query("SELECT COUNT(*) FROM expenses")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertStrict(item: ExpenseEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllStrict(items: List<ExpenseEntity>)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateAllStrict(items: List<ExpenseEntity>)

    @Upsert
    suspend fun upsertAll(items: List<ExpenseEntity>)

    @Query("DELETE FROM expenses WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM expenses")
    suspend fun deleteAll()
}

@Dao
interface PurchaseDao {
    @Query("SELECT * FROM purchases ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<PurchaseEntity>>

    @Query("SELECT * FROM purchases ORDER BY createdAt ASC")
    suspend fun getAll(): List<PurchaseEntity>

    @Query("SELECT COUNT(*) FROM purchases")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertStrict(item: PurchaseEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllStrict(items: List<PurchaseEntity>)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateAllStrict(items: List<PurchaseEntity>)

    @Upsert
    suspend fun upsertAll(items: List<PurchaseEntity>)

    @Query("DELETE FROM purchases WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM purchases")
    suspend fun deleteAll()
}

@Dao
interface SupplyOrderDao {
    @Query("SELECT * FROM supply_orders ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<SupplyOrderEntity>>

    @Query("SELECT * FROM supply_orders ORDER BY createdAt ASC")
    suspend fun getAll(): List<SupplyOrderEntity>

    @Query("SELECT COUNT(*) FROM supply_orders")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllStrict(items: List<SupplyOrderEntity>)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateAllStrict(items: List<SupplyOrderEntity>)

    @Upsert
    suspend fun upsertAll(items: List<SupplyOrderEntity>)

    @Query("DELETE FROM supply_orders WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM supply_orders")
    suspend fun deleteAll()
}

@Dao
interface DepositRecordDao {
    @Query("SELECT * FROM deposits ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<DepositRecordEntity>>

    @Query("SELECT * FROM deposits ORDER BY createdAt ASC")
    suspend fun getAll(): List<DepositRecordEntity>

    @Query("SELECT COUNT(*) FROM deposits")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllStrict(items: List<DepositRecordEntity>)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateAllStrict(items: List<DepositRecordEntity>)

    @Upsert
    suspend fun upsertAll(items: List<DepositRecordEntity>)

    @Query("DELETE FROM deposits WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM deposits")
    suspend fun deleteAll()
}

@Dao
interface PaymentDao {
    @Query("SELECT * FROM payments ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<PaymentEntity>>

    @Query("SELECT * FROM payments WHERE wellId = :wellId ORDER BY createdAt DESC")
    fun observeByWell(wellId: String): Flow<List<PaymentEntity>>

    @Query("SELECT * FROM payments ORDER BY createdAt ASC")
    suspend fun getAll(): List<PaymentEntity>

    @Query("SELECT * FROM payments WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): PaymentEntity?

    @Query("SELECT COUNT(*) FROM payments")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertStrict(item: PaymentEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllStrict(items: List<PaymentEntity>)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateAllStrict(items: List<PaymentEntity>)

    @Upsert
    suspend fun upsertAll(items: List<PaymentEntity>)

    @Query("DELETE FROM payments WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM payments")
    suspend fun deleteAll()
}

@Dao
interface AccountingEntryDao {
    @Query("SELECT * FROM accounting_entries ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<AccountingEntryEntity>>

    @Query("SELECT * FROM accounting_entries ORDER BY createdAt ASC")
    suspend fun getAll(): List<AccountingEntryEntity>

    @Query("SELECT COUNT(*) FROM accounting_entries")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllStrict(items: List<AccountingEntryEntity>)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateAllStrict(items: List<AccountingEntryEntity>)

    @Upsert
    suspend fun upsertAll(items: List<AccountingEntryEntity>)

    @Query("DELETE FROM accounting_entries WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM accounting_entries")
    suspend fun deleteAll()
}

@Dao
interface InvoiceDao {
    @Query("SELECT * FROM invoices ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<InvoiceEntity>>

    @Query("SELECT * FROM invoices ORDER BY createdAt ASC")
    suspend fun getAll(): List<InvoiceEntity>

    @Query("SELECT COUNT(*) FROM invoices")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllStrict(items: List<InvoiceEntity>)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateAllStrict(items: List<InvoiceEntity>)

    @Upsert
    suspend fun upsertAll(items: List<InvoiceEntity>)

    @Query("DELETE FROM invoices WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM invoices")
    suspend fun deleteAll()
}

@Dao
interface FinancialStatementDao {
    @Query("SELECT * FROM financial_statements ORDER BY generatedAt ASC")
    fun observeAll(): Flow<List<FinancialStatementEntity>>

    @Query("SELECT * FROM financial_statements ORDER BY generatedAt ASC")
    suspend fun getAll(): List<FinancialStatementEntity>

    @Query("SELECT COUNT(*) FROM financial_statements")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllStrict(items: List<FinancialStatementEntity>)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateAllStrict(items: List<FinancialStatementEntity>)

    @Upsert
    suspend fun upsertAll(items: List<FinancialStatementEntity>)

    @Query("DELETE FROM financial_statements WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM financial_statements")
    suspend fun deleteAll()
}

@Dao
interface PettyCashFundDao {
    @Query("SELECT * FROM petty_cash_funds ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<PettyCashFundEntity>>

    @Query("SELECT * FROM petty_cash_funds ORDER BY createdAt ASC")
    suspend fun getAll(): List<PettyCashFundEntity>

    @Query("SELECT COUNT(*) FROM petty_cash_funds")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllStrict(items: List<PettyCashFundEntity>)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateAllStrict(items: List<PettyCashFundEntity>)

    @Upsert
    suspend fun upsertAll(items: List<PettyCashFundEntity>)

    @Query("DELETE FROM petty_cash_funds WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM petty_cash_funds")
    suspend fun deleteAll()
}

@Dao
interface PettyCashRequestDao {
    @Query("SELECT * FROM petty_cash_requests ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<PettyCashRequestEntity>>

    @Query("SELECT * FROM petty_cash_requests ORDER BY createdAt ASC")
    suspend fun getAll(): List<PettyCashRequestEntity>

    @Query("SELECT COUNT(*) FROM petty_cash_requests")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllStrict(items: List<PettyCashRequestEntity>)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateAllStrict(items: List<PettyCashRequestEntity>)

    @Upsert
    suspend fun upsertAll(items: List<PettyCashRequestEntity>)

    @Query("DELETE FROM petty_cash_requests WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM petty_cash_requests")
    suspend fun deleteAll()
}

@Dao
interface PettyCashMovementDao {
    @Query("SELECT * FROM petty_cash_movements ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<PettyCashMovementEntity>>

    @Query("SELECT * FROM petty_cash_movements ORDER BY createdAt ASC")
    suspend fun getAll(): List<PettyCashMovementEntity>

    @Query("SELECT COUNT(*) FROM petty_cash_movements")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllStrict(items: List<PettyCashMovementEntity>)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateAllStrict(items: List<PettyCashMovementEntity>)

    @Upsert
    suspend fun upsertAll(items: List<PettyCashMovementEntity>)

    @Query("DELETE FROM petty_cash_movements WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM petty_cash_movements")
    suspend fun deleteAll()
}
