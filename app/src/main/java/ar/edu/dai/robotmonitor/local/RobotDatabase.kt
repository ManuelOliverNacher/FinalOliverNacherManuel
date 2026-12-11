package ar.edu.dai.robotmonitor.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.Transaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "robots")
data class RobotEntity(
    @PrimaryKey val id: String,
    val name: String,
    val sector: String,
    val battery: Int,
    val status: String,
    val updatedAt: Long
)

/** Marca de la última sincronización EXITOSA (fila única, id = 1). Un fallo nunca la modifica. */
@Entity(tableName = "sync_meta")
data class SyncMeta(@PrimaryKey val id: Int = 1, val lastSuccessAt: Long)

@Dao
abstract class RobotDao {
    @Query("SELECT * FROM robots ORDER BY id")
    abstract fun observarTodos(): Flow<List<RobotEntity>>

    @Query("DELETE FROM robots")
    abstract suspend fun eliminarTodos()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insertarTodos(robots: List<RobotEntity>)

    @Query("SELECT lastSuccessAt FROM sync_meta WHERE id = 1")
    abstract fun observarUltimaSync(): Flow<Long?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun guardarSync(meta: SyncMeta)

    /**
     * Reemplazo atómico: flota + marca de sincronización en UNA transacción.
     * Si algo falla se conservan la última flota válida y la última marca válida.
     */
    @Transaction
    open suspend fun reemplazarFlota(robots: List<RobotEntity>, syncAt: Long) {
        eliminarTodos()
        insertarTodos(robots)
        guardarSync(SyncMeta(1, syncAt))
    }
}

private val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `sync_meta` (`id` INTEGER NOT NULL, `lastSuccessAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
    }
}

@Database(entities = [RobotEntity::class, SyncMeta::class], version = 2, exportSchema = false)
abstract class RobotDatabase : RoomDatabase() {
    abstract fun robotDao(): RobotDao

    companion object {
        @Volatile private var instance: RobotDatabase? = null
        fun get(context: Context): RobotDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext,
                RobotDatabase::class.java, "robots.db")
                .addMigrations(MIGRATION_1_2) // conserva la flota guardada al actualizar la app
                .build().also { instance = it }
        }
    }
}
