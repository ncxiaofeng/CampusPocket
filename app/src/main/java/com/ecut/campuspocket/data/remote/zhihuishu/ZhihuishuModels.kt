package com.ecut.campuspocket.data.remote.zhihuishu

data class ZhihuishuCourse(
    val courseId: String,
    val recruitId: String,
    val name: String,
    val teacher: String = "",
    val progressText: String = "",
    val progressPercent: Int = 0,
    val url: String
)

data class ZhihuishuSign(
    val id: String,
    val title: String,
    val courseName: String,
    val statusText: String,
    val url: String
)

data class ZhihuishuTask(
    val type: String, // "work" or "exam"
    val title: String,
    val courseName: String,
    val statusText: String,
    val detail: String = "",
    val isPending: Boolean = true,
    val url: String
)

data class ZhihuishuSnapshot(
    val courses: List<ZhihuishuCourse> = emptyList(),
    val signs: List<ZhihuishuSign> = emptyList(),
    val works: List<ZhihuishuTask> = emptyList(),
    val exams: List<ZhihuishuTask> = emptyList(),
    val warnings: List<String> = emptyList(),
    val fetchedAt: Long = System.currentTimeMillis()
)
