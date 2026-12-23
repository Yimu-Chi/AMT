package org.asthmamanagement.amt

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "storage_check")
internal data class StorageCheck(@PrimaryKey val id: Int = 1, val savedAt: Long)

@Dao
internal interface CheckDao {
    @Query("SELECT * FROM storage_check WHERE id = 1")
    fun observe(): Flow<StorageCheck?>

    @Upsert
    suspend fun save(check: StorageCheck)
}

@Database(entities = [StorageCheck::class], version = 1, exportSchema = true)
internal abstract class CheckDatabase : RoomDatabase() {
    abstract fun checks(): CheckDao

    companion object {
        @Volatile private var instance: CheckDatabase? = null

        fun get(context: Context): CheckDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext, CheckDatabase::class.java, "amt-development-checks.db",
            ).build().also { instance = it }
        }
    }
}
