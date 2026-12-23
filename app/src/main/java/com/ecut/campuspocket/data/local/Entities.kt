package com.ecut.campuspocket.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 认证凭证：整个 Cookie 字符串加密落库。
 */
@Entity(tableName = "auth_credentials", indices = [Index("domain")])
data class AuthCredentialEntity(
    @PrimaryKey val systemId: String,
    val domain: String,
    val cookie: String,
    val updatedAt: Long
)

/**
 * 按域名拆分的 Cookie，供 OkHttp CookieJar 精确注入。
 */
@Entity(
    tableName = "cookies",
    primaryKeys = ["domain", "name", "path"],
    indices = [Index("domain")]
)
data class CookieEntity(
    val domain: String,
    val name: String,
    val value: String,
    val path: String,
    val expiresAt: Long,
    val secure: Boolean,
    val updatedAt: Long
)

/**
 * 每小时采样一次的电费记录，形成本地历史曲线。
 */
@Entity(tableName = "electricity_records")
data class ElectricityRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val epochDay: Long,
    val lightingKwh: Double,
    val acKwh: Double,
    val balance: Double?,
    val recordedAt: Long
)

/**
 * 课表条目（周次为闭区间）。
 */
@Entity(tableName = "course_blocks")
data class CourseEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val dayOfWeek: Int,
    val startSlot: Int,
    val slotSpan: Int,
    val title: String,
    val room: String,
    val teacher: String,
    /** 精确节次（1 起），用于 WakeUp 式逐节课表；0 表示旧数据，回退到 startSlot/slotSpan。 */
    val startPeriod: Int = 0,
    val endPeriod: Int = 0,
    /** 校区，例如 广兰校园。 */
    val campus: String = "",
    val startWeek: Int,
    val endWeek: Int,
    val colorSeed: Int,
    /** 原始周次描述，例如 4-9周 / 1-16周(单)。 */
    val weeksSpec: String = "",
    /** 展开后的周次，逗号分隔，例如 4,5,6,7,8,9。 */
    val weeksCsv: String = "",
    val courseCode: String = "",
    /** true 表示用户手动或通过智能识别添加的自定义课程，教务同步时不覆盖。 */
    val isCustom: Boolean = false
)

/**
 * 考试安排缓存。examDate 统一为 yyyy-MM-dd，便于排序与“即将考试”判断。
 */
@Entity(tableName = "exams")
data class ExamEntity(
    @PrimaryKey val key: String,
    val courseName: String,
    val courseCode: String,
    /** 原始考试时间文本，例如 2026-01-10(09:00-11:00)。 */
    val examTime: String,
    val examDate: String,
    val startClock: String,
    val endClock: String,
    val examName: String,
    val examType: String,
    val location: String,
    val campus: String,
    val seatNo: String,
    val ticketNo: String,
    val note: String,
    val term: String,
    val updatedAt: Long,
    /** true 表示用户手动或通过智能识别添加的自定义考试，教务同步时不覆盖。 */
    val isCustom: Boolean = false
)

/**
 * 快递取件聚合记录（v6 新增）。
 *
 * 一张卡片 = 一个包裹：完整单号 / 单号后 4 位 / 承运商 / 取件码 / 驿站名 / 状态 / 近期轨迹。
 * 同一包裹的多渠道（短信、通知、WebView 同步、剪贴板、分享、手动）由
 * `ParcelMerger` 三级去重合单后落到同一条记录，不新增重复卡片。
 *
 * 字段全部用字符串存储枚举（`status` / `platform` / `rawSource`），
 * 便于 Room 显式迁移与向前兼容；未知值由 `ParcelRecord` 映射层安全回退。
 */
@Entity(
    tableName = "parcels",
    indices = [
        Index("trackingNo"),
        Index("trackingTail4"),
        Index("pickupCode"),
        Index("stationName"),
        Index("status")
    ]
)
data class ParcelEntity(
    /** UUID 主键。 */
    @PrimaryKey val id: String,
    val trackingNo: String? = null,
    /** 单号后 4 位（不含前缀），用于在途记录与取件通知合单。 */
    val trackingTail4: String? = null,
    val carrierCode: String? = null,
    /** 电商 / 驿站来源平台：TAOBAO_CAINIAO / PDD / JD / DOUYIN / VIPSHOP / OTHER。 */
    val platform: String = "OTHER",
    val pickupCode: String? = null,
    /** 归一化后的驿站名（去省市区 / 学校名 / 括号与标点差异）。 */
    val stationName: String? = null,
    /** 短信 / 通知里原始匹配到的驿站名。 */
    val stationRawName: String? = null,
    /** IN_TRANSIT / OUT_FOR_DELIVERY / READY_FOR_PICKUP / PICKED_UP。 */
    val status: String = "IN_TRANSIT",
    /** 最新一条物流轨迹文案（详情页 / 卡片副标题）。 */
    val lastTrackSummary: String? = null,
    /** 近期轨迹列表 JSON（字符串数组），详情页展示。 */
    val lastTracksJson: String? = null,
    val lastSyncedAt: Long = 0L,
    /** 到达驿站 / 快递柜的时间（用于 24h 多渠道去重窗口）。 */
    val arrivedAt: Long? = null,
    val pickedUpAt: Long? = null,
    /** MANUAL / NOTIFICATION / SMS / WEBVIEW_SYNC / CLIPBOARD / SHARE。 */
    val rawSource: String = "MANUAL",
    /** 关联的收件手机尾号 4 位。 */
    val phoneTail4: String? = null,
    val note: String? = null,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
)

/**
 * 成绩缓存（仅课程成绩，不保存学生姓名 / 学号）。
 */
@Entity(tableName = "grades")
data class GradeEntity(
    @PrimaryKey val key: String,
    val courseName: String,
    val score: String,
    val credit: Double,
    val gpa: Double,
    val term: String,
    val courseCode: String,
    val nature: String,
    val examType: String,
    val passed: Boolean,
    val updatedAt: Long
)
