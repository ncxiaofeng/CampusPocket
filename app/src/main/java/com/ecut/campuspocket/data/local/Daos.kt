package com.ecut.campuspocket.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface AuthDao {
    @Query("SELECT * FROM auth_credentials WHERE systemId = :systemId LIMIT 1")
    suspend fun get(systemId: String): AuthCredentialEntity?

    @Query("SELECT * FROM auth_credentials WHERE systemId = :systemId LIMIT 1")
    fun observe(systemId: String): Flow<AuthCredentialEntity?>

    @Query("SELECT * FROM auth_credentials WHERE :host = domain OR :host LIKE '%' || domain")
    suspend fun getForHost(host: String): List<AuthCredentialEntity>

    @Upsert
    suspend fun upsert(credential: AuthCredentialEntity)

    @Query("DELETE FROM auth_credentials WHERE systemId = :systemId")
    suspend fun delete(systemId: String)

    @Query("DELETE FROM auth_credentials")
    suspend fun clear()
}

@Dao
interface CookieDao {
    @Query("SELECT * FROM cookies WHERE :host = domain OR :host LIKE '%' || domain")
    suspend fun getForHost(host: String): List<CookieEntity>

    @Upsert
    suspend fun upsertAll(cookies: List<CookieEntity>)

    @Query("DELETE FROM cookies WHERE domain = :domain")
    suspend fun deleteForDomain(domain: String)

    @Query("DELETE FROM cookies WHERE domain = :domain AND path = :path")
    suspend fun deleteForPath(domain: String, path: String)

    /** 清掉同一 host 下同名 Cookie 的所有旧 path 副本，避免 /sso 与 /jwglxt 互相覆盖。 */
    @Query("DELETE FROM cookies WHERE domain = :domain AND name IN (:names)")
    suspend fun deleteForHostAndNames(domain: String, names: List<String>)

    @Query("DELETE FROM cookies WHERE domain = :domain AND name = :name AND path = :path")
    suspend fun deleteCookie(domain: String, name: String, path: String)

    @Query("DELETE FROM cookies")
    suspend fun clear()
}

@Dao
interface ElectricityDao {
    @Insert
    suspend fun insert(record: ElectricityRecordEntity): Long

    @Query("SELECT * FROM electricity_records ORDER BY recordedAt DESC LIMIT 1")
    suspend fun latest(): ElectricityRecordEntity?

    @Query("SELECT * FROM electricity_records WHERE recordedAt >= :sinceMillis ORDER BY recordedAt ASC")
    suspend fun since(sinceMillis: Long): List<ElectricityRecordEntity>

    @Query("SELECT balance FROM electricity_records WHERE balance IS NOT NULL ORDER BY recordedAt DESC LIMIT 1")
    suspend fun latestBalance(): Double?

    @Query("SELECT * FROM electricity_records ORDER BY recordedAt DESC LIMIT 5000")
    fun observeRecent(): Flow<List<ElectricityRecordEntity>>

    /** 同一天只保留一条采样，避免反复同步后把更早的历史挤出缓存上限。 */
    @Query("DELETE FROM electricity_records WHERE epochDay = :epochDay")
    suspend fun deleteForDay(epochDay: Long)

    @Query("DELETE FROM electricity_records")
    suspend fun clear()
}

@Dao
interface CourseDao {
    @Query("SELECT * FROM course_blocks ORDER BY dayOfWeek ASC, startSlot ASC")
    fun observeAll(): Flow<List<CourseEntity>>

    @Query("SELECT * FROM course_blocks ORDER BY dayOfWeek ASC, startSlot ASC")
    suspend fun getAll(): List<CourseEntity>

    @Insert
    suspend fun insertAll(courses: List<CourseEntity>)

    @Upsert
    suspend fun upsert(course: CourseEntity): Long

    @Query("DELETE FROM course_blocks WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM course_blocks WHERE isCustom = 0")
    suspend fun clearSynced()

    @Query("DELETE FROM course_blocks")
    suspend fun clear()

    /** 教务同步只替换非自定义课程，保留用户手动/智能添加的自定义课程。 */
    @Transaction
    suspend fun replaceAll(courses: List<CourseEntity>) {
        clearSynced()
        insertAll(courses)
    }
}

@Dao
interface ExamDao {
    @Query("SELECT * FROM exams ORDER BY examDate ASC, startClock ASC, courseName ASC")
    fun observeAll(): Flow<List<ExamEntity>>

    @Query("SELECT * FROM exams ORDER BY examDate ASC, startClock ASC, courseName ASC")
    suspend fun getAll(): List<ExamEntity>

    @Insert
    suspend fun insertAll(exams: List<ExamEntity>)

    @Upsert
    suspend fun upsert(exam: ExamEntity)

    @Query("DELETE FROM exams WHERE `key` = :key")
    suspend fun deleteByKey(key: String)

    @Query("DELETE FROM exams WHERE isCustom = 0")
    suspend fun clearSynced()

    @Query("DELETE FROM exams")
    suspend fun clear()

    /** 教务同步只替换非自定义考试，保留用户手动/智能添加的自定义考试。 */
    @Transaction
    suspend fun replaceAll(exams: List<ExamEntity>) {
        clearSynced()
        insertAll(exams)
    }
}

@Dao
interface GradeDao {
    @Query("SELECT * FROM grades ORDER BY term DESC, courseName ASC")
    fun observeAll(): Flow<List<GradeEntity>>

    @Query("SELECT * FROM grades ORDER BY term DESC, courseName ASC")
    suspend fun getAll(): List<GradeEntity>

    @Insert
    suspend fun insertAll(grades: List<GradeEntity>)

    @Query("DELETE FROM grades")
    suspend fun clear()

    @Transaction
    suspend fun replaceAll(grades: List<GradeEntity>) {
        clear()
        insertAll(grades)
    }
}

/**
 * 快递取件聚合表 DAO（v6 新增）。
 *
 * 查询方法刻意覆盖引擎三级去重所需的入口：完整单号、单号后 4 位、取件码 + 时间窗，
 * 以及首页卡片用的全部 / 待取 / 在途 / 已取 Flow。业务仓库不应绕过本 DAO 直接操作 parcels。
 */
@Dao
interface ParcelDao {

    @Query("SELECT * FROM parcels ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<ParcelEntity>>

    @Query(
        "SELECT * FROM parcels WHERE status = 'READY_FOR_PICKUP' " +
            "ORDER BY arrivedAt DESC, updatedAt DESC"
    )
    fun observePendingPickup(): Flow<List<ParcelEntity>>

    @Query(
        "SELECT * FROM parcels WHERE status IN ('IN_TRANSIT', 'OUT_FOR_DELIVERY') " +
            "ORDER BY updatedAt DESC"
    )
    fun observeInTransit(): Flow<List<ParcelEntity>>

    @Query(
        "SELECT * FROM parcels WHERE status = 'PICKED_UP' " +
            "ORDER BY pickedUpAt DESC, updatedAt DESC"
    )
    fun observePickedUp(): Flow<List<ParcelEntity>>

    @Query("SELECT * FROM parcels ORDER BY updatedAt DESC")
    suspend fun getAll(): List<ParcelEntity>

    @Query("SELECT * FROM parcels WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ParcelEntity?

    /** 三级去重 ①：完整单号强匹配。 */
    @Query("SELECT * FROM parcels WHERE trackingNo = :trackingNo")
    suspend fun findByTrackingNo(trackingNo: String): List<ParcelEntity>

    /** 三级去重 ②：单号后 4 位候选（是否同承运商由合并器判断）。 */
    @Query("SELECT * FROM parcels WHERE trackingTail4 = :tail4")
    suspend fun findByTrackingTail4(tail4: String): List<ParcelEntity>

    /** 三级去重 ③：同一取件码在时间窗内的多渠道记录。 */
    @Query("SELECT * FROM parcels WHERE pickupCode = :pickupCode AND arrivedAt >= :sinceMillis")
    suspend fun findByPickupCodeSince(pickupCode: String, sinceMillis: Long): List<ParcelEntity>

    /** 某时间之后更新过的记录（同步 / 清理辅助）。 */
    @Query("SELECT * FROM parcels WHERE updatedAt >= :sinceMillis ORDER BY updatedAt DESC")
    suspend fun updatedSince(sinceMillis: Long): List<ParcelEntity>

    @Upsert
    suspend fun upsert(parcel: ParcelEntity)

    @Upsert
    suspend fun upsertAll(parcels: List<ParcelEntity>)

    /** 批量核销（按 id 集合）。 */
    @Query(
        "UPDATE parcels SET status = 'PICKED_UP', pickedUpAt = :pickedUpAt, updatedAt = :pickedUpAt " +
            "WHERE id IN (:ids)"
    )
    suspend fun markPickedUp(ids: List<String>, pickedUpAt: Long): Int

    /** 批量按驿站核销：把该驿站当前全部待取包裹标记为已取。 */
    @Query(
        "UPDATE parcels SET status = 'PICKED_UP', pickedUpAt = :pickedUpAt, updatedAt = :pickedUpAt " +
            "WHERE stationName = :stationName AND status = 'READY_FOR_PICKUP'"
    )
    suspend fun markPickedUpByStation(stationName: String, pickedUpAt: Long): Int

    @Query("DELETE FROM parcels WHERE id = :id")
    suspend fun deleteById(id: String)

    /** 清理已取归档：只删除 `PICKED_UP` 记录，不影响待取 / 在途。 */
    @Query("DELETE FROM parcels WHERE status = 'PICKED_UP'")
    suspend fun clearPickedUp()

    @Query("DELETE FROM parcels")
    suspend fun clear()
}
