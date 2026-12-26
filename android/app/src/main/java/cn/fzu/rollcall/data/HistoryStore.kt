package cn.fzu.rollcall.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import cn.fzu.rollcall.model.CheckinRecord
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Room 签到历史表实体（仅存储日期、账号、状态与简短摘要，不存 token、密码与完整响应）。
 */
@Entity(tableName = "checkin_records")
data class CheckinRecordEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val date: String,
    val accountId: String,
    val state: String,
    val message: String,
    val createdAt: Long,
) {
    fun toModel(): CheckinRecord = CheckinRecord(
        id = id,
        date = date,
        accountId = accountId,
        state = state,
        message = message,
        createdAt = createdAt,
    )

    companion object {
        fun fromModel(record: CheckinRecord): CheckinRecordEntity = CheckinRecordEntity(
            id = record.id,
            date = record.date,
            accountId = record.accountId,
            state = record.state,
            message = record.message,
            createdAt = record.createdAt,
        )
    }
}

/**
 * 签到历史记录 DAO。
 */
@Dao
interface CheckinRecordDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(record: CheckinRecordEntity): Long

    @Query("SELECT * FROM checkin_records ORDER BY date DESC, createdAt DESC, id DESC")
    fun observeAllByDateDesc(): Flow<List<CheckinRecordEntity>>

    @Query("SELECT * FROM checkin_records ORDER BY date DESC, createdAt DESC, id DESC")
    suspend fun getAllByDateDesc(): List<CheckinRecordEntity>

    @Query(
        "SELECT * FROM checkin_records WHERE accountId = :accountId " +
            "ORDER BY date DESC, createdAt DESC, id DESC"
    )
    fun observeByAccount(accountId: String): Flow<List<CheckinRecordEntity>>

    @Query(
        "SELECT * FROM checkin_records WHERE accountId = :accountId " +
            "ORDER BY date DESC, createdAt DESC, id DESC"
    )
    suspend fun getByAccount(accountId: String): List<CheckinRecordEntity>

    @Query("DELETE FROM checkin_records")
    suspend fun clearAll()
}

/**
 * Room 数据库单例（数据库名 rollcall.db）。
 */
@Database(
    entities = [CheckinRecordEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class RollcallDatabase : RoomDatabase() {

    abstract fun checkinRecordDao(): CheckinRecordDao

    companion object {
        private const val DATABASE_NAME = "rollcall.db"

        @Volatile
        private var instance: RollcallDatabase? = null

        fun getInstance(context: Context): RollcallDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    RollcallDatabase::class.java,
                    DATABASE_NAME,
                )
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { instance = it }
            }
        }
    }
}

/**
 * 面向业务层的签到记录仓库封装。
 */
class HistoryStore(context: Context) {

    private val dao: CheckinRecordDao =
        RollcallDatabase.getInstance(context).checkinRecordDao()

    suspend fun insert(record: CheckinRecord): Long {
        return dao.insert(CheckinRecordEntity.fromModel(record))
    }

    fun observeAllByDateDesc(): Flow<List<CheckinRecord>> {
        return dao.observeAllByDateDesc().map { list -> list.map { it.toModel() } }
    }

    suspend fun getAllByDateDesc(): List<CheckinRecord> {
        return dao.getAllByDateDesc().map { it.toModel() }
    }

    fun observeByAccount(accountId: String): Flow<List<CheckinRecord>> {
        return dao.observeByAccount(accountId).map { list -> list.map { it.toModel() } }
    }

    suspend fun getByAccount(accountId: String): List<CheckinRecord> {
        return dao.getByAccount(accountId).map { it.toModel() }
    }

    suspend fun clearAll() {
        dao.clearAll()
    }
}
