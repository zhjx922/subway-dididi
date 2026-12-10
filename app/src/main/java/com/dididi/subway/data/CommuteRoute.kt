package com.dididi.subway.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * 日常路线。legs 保存为 "线路:方向(F/B):起站:止站" 用分号连接，为空时每次重新规划。
 * activeDays 是星期几的位掩码（周一 = bit0）；生效时段用当天分钟数表示。
 */
@Entity(tableName = "commute_route")
data class CommuteRoute(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val fromStation: String,
    val toStation: String,
    val legs: String = "",
    val activeDays: Int = 0b0011111,
    val activeFrom: Int = 7 * 60,
    val activeTo: Int = 10 * 60,
    @androidx.room.ColumnInfo(defaultValue = "beijing") val city: String = "beijing",
    /** am = 上班、pm = 下班：时段跟随设置；custom：用自己的 activeFrom/activeTo。 */
    @androidx.room.ColumnInfo(defaultValue = "custom") val kind: String = KIND_CUSTOM,
    /** 从家/公司走到起点站要几分钟；> 0 时上班/下班时段开始提醒几点出门。 */
    @androidx.room.ColumnInfo(defaultValue = "0") val walkMinutes: Int = 0,
) {
    /** 实际生效时段（当天分钟）。 */
    fun window(s: AppSettings): Pair<Int, Int> = when (kind) {
        KIND_AM -> s.amFrom to s.amTo
        KIND_PM -> s.pmFrom to s.pmTo
        else -> activeFrom to activeTo
    }

    /**
     * 是否在生效时段。dayType 是当天按节假日日历算出的类型：
     * 上班/下班路线、"工作日""周末"路线按它判断（调休上班的周六算工作日、法定假日算休息日）；
     * 自选星期的路线仍按星期几。
     */
    fun isActiveAt(dayOfWeek: java.time.DayOfWeek, dayType: DayType, minuteOfDay: Int, s: AppSettings): Boolean {
        val (f, t) = window(s)
        return activeOn(dayOfWeek, dayType) && minuteOfDay in f until t
    }

    /** 这一天是否用这条路线（不看时段）。 */
    fun activeOn(dayOfWeek: java.time.DayOfWeek, dayType: DayType): Boolean = when {
        kind == KIND_AM || kind == KIND_PM || activeDays == WEEKDAYS -> dayType == DayType.WEEKDAY
        activeDays == WEEKENDS -> dayType == DayType.WEEKEND
        else -> activeDays and (1 shl (dayOfWeek.value - 1)) != 0
    }

    companion object {
        const val KIND_AM = "am"
        const val KIND_PM = "pm"
        const val KIND_CUSTOM = "custom"
        const val WEEKDAYS = 0b0011111
        const val WEEKENDS = 0b1100000
    }
}

@Dao
interface CommuteDao {
    @Query("SELECT * FROM commute_route WHERE city = :city ORDER BY activeFrom")
    fun all(city: String): Flow<List<CommuteRoute>>

    /** 所有城市的路线：出门/末班车提醒、桌面快捷方式用。 */
    @Query("SELECT * FROM commute_route ORDER BY activeFrom")
    fun everything(): Flow<List<CommuteRoute>>

    @Query("SELECT * FROM commute_route ORDER BY activeFrom")
    suspend fun list(): List<CommuteRoute>

    @Query("SELECT * FROM commute_route WHERE id = :id")
    suspend fun byId(id: Long): CommuteRoute?

    @Upsert suspend fun upsert(r: CommuteRoute): Long
    @Delete suspend fun delete(r: CommuteRoute)
}

@Database(entities = [CommuteRoute::class], version = 4, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun commuteDao(): CommuteDao

    companion object {
        /** v2：日常路线按城市区分，已有路线都是北京的。 */
        val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE commute_route ADD COLUMN city TEXT NOT NULL DEFAULT 'beijing'")
            }
        }

        /** v3：上班/下班路线跟随设置里的时间；按原预设时段归类。 */
        val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE commute_route ADD COLUMN kind TEXT NOT NULL DEFAULT 'custom'")
                db.execSQL("UPDATE commute_route SET kind = 'am' WHERE activeFrom = 420 AND activeTo = 600")
                db.execSQL("UPDATE commute_route SET kind = 'pm' WHERE activeFrom = 1020 AND activeTo = 1260")
            }
        }

        /** v4：出门提醒的步行时间。 */
        val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE commute_route ADD COLUMN walkMinutes INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun create(context: Context) = Room.databaseBuilder(context, AppDatabase::class.java, "dididi.db")
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4).build()
    }
}
