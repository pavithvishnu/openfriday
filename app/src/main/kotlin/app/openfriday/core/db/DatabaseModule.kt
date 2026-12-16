package app.openfriday.core.db

import android.content.Context
import androidx.room.Room
import app.openfriday.core.security.DatabaseKeyStore
import app.openfriday.parsing.DefaultCategory
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.runBlocking
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context, keys: DatabaseKeyStore): AppDatabase {
        System.loadLibrary("sqlcipher")
        val factory = SupportOpenHelperFactory(keys.databaseKey())
        val db = Room.databaseBuilder(context, AppDatabase::class.java, "openfriday.db")
            .openHelperFactory(factory)
            .build()
        runBlocking { seedCategories(db) }
        return db
    }

    suspend fun seedCategories(db: AppDatabase) {
        if (db.categories().count() > 0) return
        db.categories().insertAll(
            DefaultCategory.entries.mapIndexed { i, c ->
                CategoryEntity(name = c.label, icon = c.icon, colour = c.colour, isSpending = c.isSpending, sortOrder = i)
            },
        )
    }

    @Provides fun transactions(db: AppDatabase) = db.transactions()
    @Provides fun accounts(db: AppDatabase) = db.accounts()
    @Provides fun merchants(db: AppDatabase) = db.merchants()
    @Provides fun categories(db: AppDatabase) = db.categories()
    @Provides fun rules(db: AppDatabase) = db.rules()
    @Provides fun budgets(db: AppDatabase) = db.budgets()
    @Provides fun bills(db: AppDatabase) = db.bills()
    @Provides fun unparsed(db: AppDatabase) = db.unparsed()
    @Provides fun portfolio(db: AppDatabase) = db.portfolio()
    @Provides fun health(db: AppDatabase) = db.health()
    @Provides fun home(db: AppDatabase) = db.home()
    @Provides fun life(db: AppDatabase) = db.life()
}
