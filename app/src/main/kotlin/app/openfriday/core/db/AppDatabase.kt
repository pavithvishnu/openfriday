package app.openfriday.core.db

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        AccountEntity::class, TransactionEntity::class, MerchantEntity::class, CategoryEntity::class,
        CategoryRuleEntity::class, BudgetEntity::class, BudgetAlertLogEntity::class, RecurringBillEntity::class,
        UnparsedMessageEntity::class,
        HoldingEntity::class, InvestmentTxnEntity::class, PriceEntity::class, LiabilityEntity::class,
        NetWorthSnapshotEntity::class, GoalEntity::class, PriceAlertEntity::class,
        HealthDailyEntity::class, WorkoutEntity::class, HealthLogEntity::class, ReminderEntity::class,
        DeviceEntity::class, SceneEntity::class,
        TaskReminderEntity::class, RoutineEntity::class, RenewalEntity::class, SplitEntity::class,
    ],
    version = 5,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4), AutoMigration(from = 4, to = 5)],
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
    abstract fun portfolio(): PortfolioDao
    abstract fun health(): HealthDao
    abstract fun home(): HomeDao
    abstract fun life(): LifeDao
}
