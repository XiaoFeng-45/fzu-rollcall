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
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import cn.fzu.rollcall.model.CheckinRecord
import cn.fzu.rollcall.model.SeatHistoryRecord
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Room 晚点名签到历史表实体（仅存储日期、账号、状态与简短摘要，不存 token、密码与完整响应）。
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
 * Room 学习中心座位操作历史表实体（仅存储日期、账号显示名、动作类型、成败与精简座位时段，不存凭据）。
 */
@Entity(tableName = "seat_records")
data class SeatRecordEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val date: String,
    val accountId: String,
    val accountLabel: String,
    val actionType: String,
    val success: Boolean,
    val detail: String,
    val createdAt: Long,
) {
    fun toModel(): SeatHistoryRecord = SeatHistoryRecord(
        id = id,
        date = date,
        accountId = accountId,
        accountLabel = accountLabel,
        actionType = actionType,
        success = success,
        detail = detail,
        createdAt = createdAt,
    )

    companion object {
        fun fromModel(record: SeatHistoryRecord): SeatRecordEntity = SeatRecordEntity(
            id = record.id,
            date = record.date,
            accountId = record.accountId,
            accountLabel = record.accountLabel,
            actionType = record.actionType,
            success = record.success,
            detail = record.detail,
            createdAt = record.createdAt,
        )
    }
}

/**
 * 晚点名签到历史记录 DAO。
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

    @Query("DELETE FROM checkin_records WHERE date < :cutoffDate")
    suspend fun deleteOlderThan(cutoffDate: String): Int

    @Query("DELETE FROM checkin_records")
    suspend fun clearAll()
}

/**
 * 学习中心座位操作历史 DAO。
 */
@Dao
interface SeatRecordDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(record: SeatRecordEntity): Long

    @Query("SELECT * FROM seat_records ORDER BY date DESC, createdAt DESC, id DESC")
    fun observeAllByDateDesc(): Flow<List<SeatRecordEntity>>

    @Query("DELETE FROM seat_records WHERE date < :cutoffDate")
    suspend fun deleteOlderThan(cutoffDate: String): Int

    @Query("DELETE FROM seat_records")
    suspend fun clearAll()
}

/**
 * Room 数据库单例（数据库名 rollcall.db，v1 → v2 无损新增 seat_records 表）。
 */
@Database(
    entities = [CheckinRecordEntity::class, SeatRecordEntity::class],
    version = 2,
    exportSchema = false,
)
abstract class RollcallDatabase : RoomDatabase() {

    abstract fun checkinRecordDao(): CheckinRecordDao
    abstract fun seatRecordDao(): SeatRecordDao

    companion object {
        private const val DATABASE_NAME = "rollcall.db"

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `seat_records` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `date` TEXT NOT NULL,
                        `accountId` TEXT NOT NULL,
                        `accountLabel` TEXT NOT NULL,
                        `actionType` TEXT NOT NULL,
                        `success` INTEGER NOT NULL,
                        `detail` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
            }
        }

        @Volatile
        private var instance: RollcallDatabase? = null

        fun getInstance(context: Context): RollcallDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    RollcallDatabase::class.java,
                    DATABASE_NAME,
                )
                    .addMigrations(MIGRATION_1_2)
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { instance = it }
            }
        }
    }
}

/**
 * 面向业务层的双模块历史记录仓库封装（晚点名与学习中心均仅保留最近 7 个北京自然日，超期自动清理）。
 */
class HistoryStore(context: Context) {

    private val db: RollcallDatabase = RollcallDatabase.getInstance(context)
    private val dao: CheckinRecordDao = db.checkinRecordDao()
    private val seatDao: SeatRecordDao = db.seatRecordDao()

    suspend fun insert(record: CheckinRecord): Long {
        val id = dao.insert(CheckinRecordEntity.fromModel(record))
        pruneExpiredRecords()
        return id
    }

    suspend fun insertSeatRecord(record: SeatHistoryRecord): Long {
        val id = seatDao.insert(SeatRecordEntity.fromModel(record))
        pruneExpiredRecords()
        return id
    }

    /** 删除 7 天前（早于近 7 个北京自然日起始日）的晚点名与学习中心旧记录。 */
    suspend fun pruneExpiredRecords(): Int {
        val cutoff = recentRetentionCutoffDate()
        return dao.deleteOlderThan(cutoff) + seatDao.deleteOlderThan(cutoff)
    }

    fun observeAllByDateDesc(): Flow<List<CheckinRecord>> {
        return dao.observeAllByDateDesc().map { list ->
            val cutoff = recentRetentionCutoffDate()
            list.asSequence()
                .filter { it.date >= cutoff }
                .map { it.toModel() }
                .toList()
        }
    }

    fun observeSeatRecordsByDateDesc(): Flow<List<SeatHistoryRecord>> {
        return seatDao.observeAllByDateDesc().map { list ->
            val cutoff = recentRetentionCutoffDate()
            list.asSequence()
                .filter { it.date >= cutoff }
                .map { it.toModel() }
                .toList()
        }
    }

    suspend fun getAllByDateDesc(): List<CheckinRecord> {
        val cutoff = recentRetentionCutoffDate()
        return dao.getAllByDateDesc()
            .filter { it.date >= cutoff }
            .map { it.toModel() }
    }

    fun observeByAccount(accountId: String): Flow<List<CheckinRecord>> {
        return dao.observeByAccount(accountId).map { list ->
            val cutoff = recentRetentionCutoffDate()
            list.asSequence()
                .filter { it.date >= cutoff }
                .map { it.toModel() }
                .toList()
        }
    }

    suspend fun getByAccount(accountId: String): List<CheckinRecord> {
        val cutoff = recentRetentionCutoffDate()
        return dao.getByAccount(accountId)
            .filter { it.date >= cutoff }
            .map { it.toModel() }
    }

    suspend fun clearAll() {
        dao.clearAll()
    }

    suspend fun clearSeatRecords() {
        seatDao.clearAll()
    }

    companion object {
        const val RETENTION_DAYS = 7L

        /** 近 7 天保留窗口的起始北京日期（含今天共 7 天）。 */
        fun recentRetentionCutoffDate(): String {
            return AppConfig.beijingToday().minusDays(RETENTION_DAYS - 1L).toString()
        }
    }
}
