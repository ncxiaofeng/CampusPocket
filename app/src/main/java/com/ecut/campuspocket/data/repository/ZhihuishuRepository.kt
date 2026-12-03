package com.ecut.campuspocket.data.repository

import android.content.Context
import com.ecut.campuspocket.data.remote.zhihuishu.ZhihuishuCourse
import com.ecut.campuspocket.data.remote.zhihuishu.ZhihuishuSign
import com.ecut.campuspocket.data.remote.zhihuishu.ZhihuishuSnapshot
import com.ecut.campuspocket.data.remote.zhihuishu.ZhihuishuTask
import com.ecut.campuspocket.network.CampusEndpoints
import com.google.gson.Gson
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * 智慧树数据与会话仓库（纯本地只读）。
 *
 * 智慧树网关接口启用了前端 AES `secretStr` 加密，本仓库不硬编码逆向密钥：
 * 当用户在 [ZhihuishuWebScreen] 打开官方学堂并完成渲染后，通过只读 DOM 提取脚本
 * 采集课程、进度、作业、考试与签到信息并缓存在本地，供原生前端卡片直接展示。
 */
class ZhihuishuRepository(
    private val authRepository: AuthRepository,
    context: Context? = null
) {

    private val gson = Gson()
    private val prefs = context?.getSharedPreferences("zhihuishu_cache", Context.MODE_PRIVATE)

    private val _snapshotFlow = MutableStateFlow(loadCachedSnapshot())
    val snapshotFlow: StateFlow<ZhihuishuSnapshot?> = _snapshotFlow.asStateFlow()

    suspend fun hasSession(): Boolean {
        if (authRepository.getCredential(CampusEndpoints.SYSTEM_ZHIHUISHU) != null) {
            return true
        }
        return authRepository.loadCookiesForHost("onlineweb.zhihuishu.com").isNotEmpty() ||
            authRepository.loadCookiesForHost("passport.zhihuishu.com").isNotEmpty()
    }

    suspend fun loadSnapshot(): ZhihuishuSnapshot {
        return _snapshotFlow.value ?: ZhihuishuSnapshot(fetchedAt = System.currentTimeMillis())
    }

    fun updateFromDomJson(rawJson: String) {
        val parsed = parseDomSnapshotJson(rawJson) ?: return
        if (parsed.courses.isEmpty() && parsed.works.isEmpty() && parsed.exams.isEmpty() && parsed.signs.isEmpty()) {
            return
        }
        val prev = _snapshotFlow.value
        val merged = ZhihuishuSnapshot(
            courses = if (parsed.courses.isNotEmpty()) parsed.courses else prev?.courses.orEmpty(),
            signs = if (parsed.signs.isNotEmpty()) parsed.signs else prev?.signs.orEmpty(),
            works = mergeTasks(prev?.works.orEmpty(), parsed.works),
            exams = mergeTasks(prev?.exams.orEmpty(), parsed.exams),
            fetchedAt = System.currentTimeMillis()
        )
        _snapshotFlow.value = merged
        runCatching {
            prefs?.edit()?.putString(KEY_SNAPSHOT_JSON, gson.toJson(merged))?.apply()
        }
    }

    private fun mergeTasks(
        existing: List<ZhihuishuTask>,
        incoming: List<ZhihuishuTask>
    ): List<ZhihuishuTask> {
        if (incoming.isEmpty()) return existing
        val byKey = linkedMapOf<String, ZhihuishuTask>()
        for (t in existing) byKey["${t.courseName}|${t.title}"] = t
        for (t in incoming) byKey["${t.courseName}|${t.title}"] = t
        return byKey.values.toList()
    }

    suspend fun logout() {
        authRepository.clearSystem(
            systemId = CampusEndpoints.SYSTEM_ZHIHUISHU,
            hosts = CampusEndpoints.ZHIHUISHU_HOSTS
        )
        _snapshotFlow.value = null
        prefs?.edit()?.remove(KEY_SNAPSHOT_JSON)?.apply()
    }

    private fun loadCachedSnapshot(): ZhihuishuSnapshot? {
        val raw = prefs?.getString(KEY_SNAPSHOT_JSON, null) ?: return null
        return runCatching { gson.fromJson(raw, ZhihuishuSnapshot::class.java) }.getOrNull()
    }

    companion object {
        private const val KEY_SNAPSHOT_JSON = "snapshot_v2"

        internal fun parseDomSnapshotJson(raw: String): ZhihuishuSnapshot? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed == "null") return null
            val unquoted = if (trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
                runCatching { Gson().fromJson(trimmed, String::class.java) }.getOrNull() ?: trimmed
            } else {
                trimmed
            }
            return runCatching {
                val obj = JSONObject(unquoted)
                val coursesArr = obj.optJSONArray("courses")
                val courses = buildList {
                    if (coursesArr != null) {
                        for (i in 0 until coursesArr.length()) {
                            val item = coursesArr.optJSONObject(i) ?: continue
                            val name = item.optString("name").trim()
                            if (name.isBlank()) continue
                            add(
                                ZhihuishuCourse(
                                    courseId = item.optString("courseId", "c_$i"),
                                    recruitId = item.optString("recruitId"),
                                    name = name,
                                    teacher = item.optString("teacher").trim(),
                                    progressText = item.optString("progressText").trim(),
                                    progressPercent = item.optInt("progressPercent", 0).coerceIn(0, 100),
                                    url = item.optString("url").ifBlank { CampusEndpoints.ZHIHUISHU_STUDY_HALL_URL }
                                )
                            )
                        }
                    }
                }
                val worksArr = obj.optJSONArray("works")
                val works = buildList {
                    if (worksArr != null) {
                        for (i in 0 until worksArr.length()) {
                            val item = worksArr.optJSONObject(i) ?: continue
                            val title = item.optString("title").trim()
                            if (title.isBlank()) continue
                            add(
                                ZhihuishuTask(
                                    type = "work",
                                    title = title,
                                    courseName = item.optString("courseName", "智慧树课程"),
                                    statusText = item.optString("statusText", "待查看"),
                                    detail = item.optString("detail"),
                                    isPending = item.optBoolean("isPending", true),
                                    url = item.optString("url").ifBlank { CampusEndpoints.ZHIHUISHU_STUDY_HALL_URL }
                                )
                            )
                        }
                    }
                }
                val examsArr = obj.optJSONArray("exams")
                val exams = buildList {
                    if (examsArr != null) {
                        for (i in 0 until examsArr.length()) {
                            val item = examsArr.optJSONObject(i) ?: continue
                            val title = item.optString("title").trim()
                            if (title.isBlank()) continue
                            add(
                                ZhihuishuTask(
                                    type = "exam",
                                    title = title,
                                    courseName = item.optString("courseName", "智慧树课程"),
                                    statusText = item.optString("statusText", "待考试"),
                                    detail = item.optString("detail"),
                                    isPending = item.optBoolean("isPending", true),
                                    url = item.optString("url").ifBlank { CampusEndpoints.ZHIHUISHU_STUDY_HALL_URL }
                                )
                            )
                        }
                    }
                }
                val signsArr = obj.optJSONArray("signs")
                val signs = buildList {
                    if (signsArr != null) {
                        for (i in 0 until signsArr.length()) {
                            val item = signsArr.optJSONObject(i) ?: continue
                            val title = item.optString("title").trim()
                            if (title.isBlank()) continue
                            add(
                                ZhihuishuSign(
                                    id = item.optString("id", "s_$i"),
                                    title = title,
                                    courseName = item.optString("courseName", "见面课"),
                                    statusText = item.optString("statusText", "进行中"),
                                    url = item.optString("url").ifBlank { CampusEndpoints.ZHIHUISHU_STUDY_HALL_URL }
                                )
                            )
                        }
                    }
                }
                ZhihuishuSnapshot(
                    courses = courses,
                    signs = signs,
                    works = works,
                    exams = exams,
                    fetchedAt = System.currentTimeMillis()
                )
            }.getOrNull()
        }

        /**
         * 只读 DOM 提取脚本：不依赖易变的 CSS 类名，直接从页面文本行中解析
         * 「共享课/课程卡片（进度:XX%）」与「重要提醒（见面课/作业/考试）」。
         */
        val DOM_EXTRACT_SCRIPT: String = """
            (function() {
                try {
                    var rawText = (document.body && document.body.innerText) ? document.body.innerText : '';
                    var lines = rawText.split(/\r?\n/).map(function(s) { return s.trim(); }).filter(function(s) { return s.length > 0; });
                    var courses = [];
                    var seenCourses = {};
                    var signs = [];
                    var seenSigns = {};
                    var works = [];
                    var exams = [];

                    var skipWords = { '共享课': 1, '翻转课': 1, 'AI智课': 1, '兴趣课': 1, '智慧课程': 1, '进行中': 1, '已完成': 1, '重要提醒': 1, '问答': 1, '见面课': 1, '签到': 1, '作业': 1, '考试': 1, '直播': 1 };

                    for (var i = 0; i < lines.length; i++) {
                        var line = lines[i];

                        // 1. 匹配课程进度行：如 "进度:100.0%" 或 "进度:0%"
                        var pm = line.match(/^进度[:：]\s*(\d+(?:\.\d+)?)\s*%/);
                        if (pm) {
                            var pct = Math.min(100, Math.round(parseFloat(pm[1])));
                            var cand = [];
                            for (var k = i - 1; k >= 0 && k >= i - 5; k--) {
                                var prev = lines[k];
                                if (skipWords[prev]) break;
                                if (prev.indexOf('进度') === 0) break;
                                if (prev.indexOf('在学') === 0 || prev.indexOf('已学') === 0) continue;
                                cand.unshift(prev);
                            }
                            var name = cand.length > 0 ? cand[0] : '';
                            var teacher = cand.length > 1 ? cand.slice(1).join(' · ') : '';
                            if (name && !seenCourses[name]) {
                                seenCourses[name] = true;
                                courses.push({
                                    courseId: 'c_' + courses.length,
                                    recruitId: '',
                                    name: name,
                                    teacher: teacher,
                                    progressText: pm[1] + '%',
                                    progressPercent: pct,
                                    url: location.href
                                });
                            }
                            continue;
                        }

                        // 2. 匹配重要提醒卡片：如 "见面课" / "作业" / "考试"
                        if (line === '见面课' || line === '签到' || line === '作业' || line === '考试') {
                            var cName = (i + 1 < lines.length) ? lines[i + 1].replace(/[《》]/g, '') : '智慧树课程';
                            var title = (i + 2 < lines.length) ? lines[i + 2] : line;
                            var timeInfo = (i + 3 < lines.length && /\d{4}\/\d{1,2}\/\d{1,2}/.test(lines[i + 3])) ? lines[i + 3] : '';
                            if (line === '见面课' || line === '签到') {
                                var sk = cName + '|' + title;
                                if (!seenSigns[sk]) {
                                    seenSigns[sk] = true;
                                    signs.push({
                                        id: 's_' + signs.length,
                                        title: title,
                                        courseName: cName,
                                        statusText: timeInfo || '见面课',
                                        url: location.href
                                    });
                                }
                            } else if (line === '作业') {
                                works.push({
                                    title: title,
                                    courseName: cName,
                                    statusText: timeInfo || '待查看',
                                    detail: timeInfo,
                                    isPending: true,
                                    url: location.href
                                });
                            } else if (line === '考试') {
                                exams.push({
                                    title: title,
                                    courseName: cName,
                                    statusText: timeInfo || '待考试',
                                    detail: timeInfo,
                                    isPending: true,
                                    url: location.href
                                });
                            }
                        }

                        // 3. 匹配课程内作业 / 章节测验 / 考试列表行：必须具备真实状态/截止时间，且排除评分规则与说明文本
                        var isRuleNoise = /[=\[\]、，。]|^(?:\d+[、.])|若|则|占比|总分|说明|规则|成绩[(=（]|满分/.test(line);
                        var isExamLine = /(期末考试|在线考试|结课考试)/.test(line);
                        var isWorkLine = /(单元测试|章测试|章节测验|平时作业|随堂测验)/.test(line);
                        if (!isRuleNoise && (isExamLine || isWorkLine) && line.length <= 36) {
                            var ctx = lines.slice(i, Math.min(lines.length, i + 4)).join(' ');
                            var statusMatch = ctx.match(/(未提交|待完成|去完成|未开始|进行中|已完成|已提交|已过期|已批阅|去考试|补考|重做)/);
                            var timeMatch = ctx.match(/(\d{4}[-\/]\d{1,2}[-\/]\d{1,2})/);
                            if (statusMatch || timeMatch) {
                                var statusText = statusMatch ? statusMatch[1] : ('截止 ' + timeMatch[1]);
                                var pending = statusMatch ? /(未提交|待完成|去完成|未开始|进行中|去考试|补考)/.test(statusMatch[1]) : true;
                                var pageCourse = (document.title || '').replace(/[-_].*$/, '').trim() || '智慧树课程';
                                if (pageCourse === '学生首页' || pageCourse === '课程学习') pageCourse = '智慧树课程';
                                var itemObj = {
                                    title: line,
                                    courseName: pageCourse,
                                    statusText: statusText,
                                    detail: timeMatch ? timeMatch[1] : '',
                                    isPending: pending,
                                    url: location.href
                                };
                                if (isExamLine) exams.push(itemObj);
                                else works.push(itemObj);
                            }
                        }
                    }

                    return JSON.stringify({ courses: courses, signs: signs, works: works, exams: exams });
                } catch (e) {
                    return '{}';
                }
            })();
        """.trimIndent()
    }
}
