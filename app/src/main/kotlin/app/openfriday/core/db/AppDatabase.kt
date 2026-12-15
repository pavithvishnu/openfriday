package app.openfriday.core.db

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        AccountEntity::class, TransactionEntity::class, MerchantEntity::class, CategoryEntity::class,
        CategoryRuleEntity::class, BudgetEntity::class, BudgetAlertLogEntity::class, RecurringBillEntity::class,
        UnparsedMessageEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun transactions(): TransactionDao
    abstract fun accounts(): AccountDao
    abstract fun merchants(): MerchantDao
    abstract fun categories(): CategoryDao
    abstract fun rules(): CategoryRuleDao
    abstract fun budgets(): BudgetDao
    abstract fun bills(): RecurringBillDao
    abstract fun unparsed(): UnparsedDao
    abstract fun maintenance(): MaintenanceDao
}
