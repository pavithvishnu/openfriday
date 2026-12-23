package app.openfriday.core.db

import android.content.Context
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import app.openfriday.core.security.DatabaseKeyStore
import app.openfriday.parsing.DefaultCategory
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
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
            // Runs once, inside the transaction that creates the database, so start-up never waits for it.
            .addCallback(object : RoomDatabase.Callback() {
                override fun onCreate(db: SupportSQLiteDatabase) = seedCategories(db)
            })
            .build()
        return db
    }

    private fun seedCategories(db: SupportSQLiteDatabase) {
        val now = System.currentTimeMillis()
        DefaultCategory.entries.forEachIndexed { i, c ->
            db.insert("category", SQLiteDatabase.CONFLICT_IGNORE, ContentValues().apply {
                put("name", c.label); put("icon", c.icon); put("colour", c.colour)
                put("isSpending", if (c.isSpending) 1 else 0); put("sortOrder", i)
                put("createdAt", now); put("updatedAt", now)
            })
        }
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
