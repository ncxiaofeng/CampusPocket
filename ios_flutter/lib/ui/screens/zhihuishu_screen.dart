import 'dart:async';

import 'package:flutter/material.dart';
import 'package:url_launcher/url_launcher.dart';
import 'package:webview_flutter/webview_flutter.dart';

import '../../app_state.dart';
import '../../core/campus_endpoints.dart';
import '../../data/models.dart';
import '../../data/platform_bridges.dart';
import '../theme/glass_theme.dart';
import 'login_webview_screen.dart';

/// 智慧树平台页：四栏原生卡片（课程 / 签到 / 作业 / 考试）+ 挂课控制台设置卡。
/// 数据来自官方看课页的只读 DOM 同步，不做任何代签、代交、代考。
class ZhihuishuScreen extends StatefulWidget {
  final CampusAppState appState;

  const ZhihuishuScreen({super.key, required this.appState});

  @override
  State<ZhihuishuScreen> createState() => _ZhihuishuScreenState();
}

class _ZhihuishuScreenState extends State<ZhihuishuScreen> {
  int _tab = 0; // 0 课程 / 1 签到 / 2 作业 / 3 考试

  static const _tabs = ['课程', '签到', '作业', '考试'];
  static const _colors = [
    Color(0xFF3B82F6),
    Color(0xFF0D9488),
    Color(0xFF8B5CF6),
    Color(0xFFEC4899),
  ];

  Future<void> _openLogin() async {
    final ok = await Navigator.of(context).push<bool>(
      MaterialPageRoute(
        builder: (_) => LoginWebViewScreen(
          appState: widget.appState,
          target: CampusEndpoints.zhihuishuLogin,
        ),
      ),
    );
    if (ok == true && mounted) {
      await widget.appState.refreshZhihuishu();
    }
  }

  void _openWeb(String url, String title) {
    Navigator.of(context).push(
      MaterialPageRoute(
        builder: (_) => ZhihuishuWebScreen(
          appState: widget.appState,
          url: url,
          title: title,
        ),
      ),
    );
  }

  void _openHall([String title = '我的学堂（挂课模式）']) {
    _openWeb(CampusEndpoints.zhihuishuStudyHallUrl, title);
  }

  Widget _accentBadge(String text, Color color, [double size = 38]) {
    return Container(
      width: size,
      height: size,
      decoration: BoxDecoration(
        color: color.withValues(alpha: 0.14),
        borderRadius: BorderRadius.circular(size * 0.34),
      ),
      child: Center(
        child: Text(
          text,
          style: TextStyle(
            fontSize: size * 0.46,
            fontWeight: FontWeight.w800,
            color: color,
          ),
        ),
      ),
    );
  }

  Widget _settingRow({
    required String title,
    required String subtitle,
    required bool value,
    required ValueChanged<bool> onChanged,
  }) {
    return Row(
      children: [
        Expanded(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                title,
                style: const TextStyle(
                  fontSize: 14,
                  fontWeight: FontWeight.w700,
                ),
              ),
              const SizedBox(height: 2),
              Text(
                subtitle,
                style: TextStyle(
                  fontSize: 11.5,
                  color: GlassColors.muted(context),
                ),
              ),
            ],
          ),
        ),
        Switch(value: value, onChanged: onChanged),
      ],
    );
  }

  Widget _emptyActionCard({
    required String title,
    required String detail,
    required String buttonText,
    required VoidCallback onTap,
  }) {
    return GlassCard(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            title,
            style: const TextStyle(fontSize: 15, fontWeight: FontWeight.w800),
          ),
          const SizedBox(height: 6),
          Text(
            detail,
            style: TextStyle(
              fontSize: 12.5,
              height: 1.5,
              color: GlassColors.muted(context),
            ),
          ),
          const SizedBox(height: 12),
          SizedBox(
            width: double.infinity,
            child: FilledButton(
              style: FilledButton.styleFrom(
                backgroundColor: GlassColors.primary,
              ),
              onPressed: onTap,
              child: Text(buttonText),
            ),
          ),
        ],
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    return ListenableBuilder(
      listenable: widget.appState,
      builder: (context, _) {
        final app = widget.appState;
        final snap = app.zhihuishu;
        final courses = snap?.courses ?? const <ZhihuishuCourse>[];
        final signs = snap?.signs ?? const <ZhihuishuSign>[];
        final works = snap?.works ?? const <ZhihuishuTask>[];
        final exams = snap?.exams ?? const <ZhihuishuTask>[];
        final counts = [
          courses.length,
          signs.length,
          works.length,
          exams.length,
        ];
        final isWorks = _tab == 2;
        final activeTasks = isWorks ? works : exams;

        return CampusBackdrop(
          child: Scaffold(
            appBar: AppBar(
              title: const Text('智慧树'),
              actions: [
                if (app.hasZhihuishuSession)
                  TextButton(
                    onPressed: () => app.logoutZhihuishu(),
                    child: const Text(
                      '退出',
                      style: TextStyle(color: GlassColors.danger),
                    ),
                  ),
                IconButton(
                  tooltip: '刷新登录状态',
                  onPressed: app.loadingZhihuishu
                      ? null
                      : () => app.refreshZhihuishu(),
                  icon: app.loadingZhihuishu
                      ? const SizedBox(
                          width: 18,
                          height: 18,
                          child: CircularProgressIndicator(strokeWidth: 2),
                        )
                      : const Icon(Icons.refresh_rounded),
                ),
              ],
            ),
            body: ListView(
              padding: const EdgeInsets.fromLTRB(16, 8, 16, 28),
              children: [
                if (!app.hasZhihuishuSession) ...[
                  if (app.zhihuishuError != null)
                    GlassCard(
                      child: Text(
                        app.zhihuishuError!,
                        style: const TextStyle(color: GlassColors.danger),
                      ),
                    ),
                  if (app.zhihuishuError != null) const SizedBox(height: 10),
                  GlassCard(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Row(
                          children: [
                            _accentBadge('智', const Color(0xFF3B82F6), 40),
                            const SizedBox(width: 12),
                            const Expanded(
                              child: Column(
                                crossAxisAlignment: CrossAxisAlignment.start,
                                children: [
                                  Text(
                                    '连接智慧树',
                                    style: TextStyle(
                                      fontSize: 17,
                                      fontWeight: FontWeight.w800,
                                    ),
                                  ),
                                  Text(
                                    '查看我的学堂、见面课签到、作业与考试',
                                    style: TextStyle(fontSize: 12),
                                  ),
                                ],
                              ),
                            ),
                          ],
                        ),
                        const SizedBox(height: 12),
                        Text(
                          '在智慧树官方桌面端页面完成登录（支持学校机构账号、手机号或微信扫码），App 只保存加密后的会话 Cookie。',
                          style: TextStyle(
                            fontSize: 12.5,
                            height: 1.5,
                            color: GlassColors.muted(context),
                          ),
                        ),
                        const SizedBox(height: 14),
                        SizedBox(
                          width: double.infinity,
                          child: FilledButton(
                            style: FilledButton.styleFrom(
                              backgroundColor: GlassColors.primary,
                            ),
                            onPressed: _openLogin,
                            child: const Text('登录智慧树'),
                          ),
                        ),
                        Align(
                          alignment: Alignment.centerRight,
                          child: TextButton(
                            onPressed: () => _openWeb(
                              CampusEndpoints.zhihuishuHomeUrl,
                              '智慧树网',
                            ),
                            child: const Text('直接浏览公开课 ›'),
                          ),
                        ),
                      ],
                    ),
                  ),
                ] else ...[
                  if (app.zhihuishuFloatingActive)
                    GlassCard(
                      child: Row(
                        children: [
                          _accentBadge('悬', const Color(0xFF0D9488), 34),
                          const SizedBox(width: 10),
                          Expanded(
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                const Text(
                                  '悬浮挂课进行中',
                                  style: TextStyle(
                                    fontSize: 14,
                                    fontWeight: FontWeight.w800,
                                  ),
                                ),
                                Text(
                                  app.zhihuishuFloatingTitle,
                                  maxLines: 1,
                                  overflow: TextOverflow.ellipsis,
                                  style: TextStyle(
                                    fontSize: 12,
                                    color: GlassColors.muted(context),
                                  ),
                                ),
                              ],
                            ),
                          ),
                          TextButton(
                            onPressed: app.stopZhihuishuFloating,
                            child: const Text(
                              '结束',
                              style: TextStyle(color: GlassColors.danger),
                            ),
                          ),
                        ],
                      ),
                    ),
                  if (app.zhihuishuFloatingActive) const SizedBox(height: 10),
                  GlassCard(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Row(
                          children: [
                            _accentBadge('智', const Color(0xFF3B82F6), 38),
                            const SizedBox(width: 12),
                            const Expanded(
                              child: Column(
                                crossAxisAlignment: CrossAxisAlignment.start,
                                children: [
                                  Text(
                                    '已登录',
                                    style: TextStyle(
                                      fontSize: 15,
                                      fontWeight: FontWeight.w800,
                                    ),
                                  ),
                                  Text(
                                    '已同步课表与进度，支持原生挂课辅助',
                                    style: TextStyle(fontSize: 12),
                                  ),
                                ],
                              ),
                            ),
                          ],
                        ),
                        const SizedBox(height: 12),
                        SizedBox(
                          width: double.infinity,
                          child: FilledButton(
                            style: FilledButton.styleFrom(
                              backgroundColor: GlassColors.primary,
                            ),
                            onPressed: () => _openHall(),
                            child: Text(
                              courses.isEmpty ? '同步并打开我的学堂' : '进入我的学堂开始挂课',
                            ),
                          ),
                        ),
                      ],
                    ),
                  ),
                  const SizedBox(height: 14),
                  GlassCard(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Row(
                          children: [
                            _accentBadge('挂', GlassColors.warning, 36),
                            const SizedBox(width: 12),
                            const Expanded(
                              child: Column(
                                crossAxisAlignment: CrossAxisAlignment.start,
                                children: [
                                  Text(
                                    '挂课控制台',
                                    style: TextStyle(
                                      fontSize: 15,
                                      fontWeight: FontWeight.w800,
                                    ),
                                  ),
                                  Text(
                                    '自动连播、静音倍速与视频弹题（单选/多选）自动试答',
                                    style: TextStyle(fontSize: 11.5),
                                  ),
                                ],
                              ),
                            ),
                          ],
                        ),
                        const SizedBox(height: 10),
                        Divider(
                          height: 1,
                          color: GlassColors.muted(context)
                              .withValues(alpha: 0.16),
                        ),
                        const SizedBox(height: 10),
                        _settingRow(
                          title: '自动连播下一集',
                          subtitle: '当前小节播完后自动切换下一节并恢复播放',
                          value: app.zhihuishuAutoNext,
                          onChanged: app.updateZhihuishuAutoNext,
                        ),
                        const SizedBox(height: 10),
                        _settingRow(
                          title: '自动处理视频弹题',
                          subtitle: '遇到单选/多选弹题时自动循环试选直到答对并继续播放',
                          value: app.zhihuishuAutoQuiz,
                          onChanged: app.updateZhihuishuAutoQuiz,
                        ),
                        const SizedBox(height: 10),
                        _settingRow(
                          title: '默认静音播放',
                          subtitle: '打开课程视频时自动静音并应用所选倍速',
                          value: app.zhihuishuAutoMute,
                          onChanged: app.updateZhihuishuAutoMute,
                        ),
                        const SizedBox(height: 12),
                        Row(
                          children: [
                            const Text(
                              '合规倍速',
                              style: TextStyle(fontSize: 12.5),
                            ),
                            const SizedBox(width: 10),
                            for (final rate in const [1.0, 1.25, 1.5])
                              Padding(
                                padding: const EdgeInsets.only(right: 8),
                                child: ChoiceChip(
                                  label: Text('${rate}x'),
                                  selected:
                                      (app.zhihuishuPlaybackRate - rate).abs() <
                                      0.01,
                                  onSelected: (_) =>
                                      app.updateZhihuishuPlaybackRate(rate),
                                ),
                              ),
                          ],
                        ),
                      ],
                    ),
                  ),
                  const SizedBox(height: 14),
                  SegmentedButton<int>(
                    segments: [
                      for (var i = 0; i < _tabs.length; i++)
                        ButtonSegment<int>(
                          value: i,
                          label: Text(
                            counts[i] > 0
                                ? '${_tabs[i]} ${counts[i]}'
                                : _tabs[i],
                          ),
                        ),
                    ],
                    selected: {_tab},
                    onSelectionChanged: (s) => setState(() => _tab = s.first),
                  ),
                  const SizedBox(height: 12),
                  if (_tab == 0) ...[
                    if (courses.isEmpty)
                      _emptyActionCard(
                        title: '尚未同步课程列表',
                        detail:
                            '点击下方进入「我的学堂」完成一次页面加载后，课程名称、教师与学习进度将自动同步到此处原生卡片。',
                        buttonText: '前往我的学堂并同步',
                        onTap: () => _openHall('我的学堂'),
                      )
                    else
                      for (final course in courses) ...[
                        GlassCard(
                          onTap: () => _openWeb(course.url, course.name),
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Row(
                                children: [
                                  _accentBadge('课', _colors[0]),
                                  const SizedBox(width: 12),
                                  Expanded(
                                    child: Column(
                                      crossAxisAlignment:
                                          CrossAxisAlignment.start,
                                      children: [
                                        Text(
                                          course.name,
                                          style: const TextStyle(
                                            fontSize: 14.5,
                                            fontWeight: FontWeight.w800,
                                          ),
                                        ),
                                        if (course.teacher.isNotEmpty)
                                          Text(
                                            course.teacher,
                                            style: TextStyle(
                                              fontSize: 12,
                                              color: GlassColors.muted(context),
                                            ),
                                          ),
                                      ],
                                    ),
                                  ),
                                  if (course.progressText.isNotEmpty)
                                    Text(
                                      course.progressText,
                                      style: const TextStyle(
                                        fontSize: 13,
                                        fontWeight: FontWeight.w800,
                                        color: GlassColors.primary,
                                      ),
                                    ),
                                ],
                              ),
                              if (course.progressPercent > 0) ...[
                                const SizedBox(height: 10),
                                ClipRRect(
                                  borderRadius: BorderRadius.circular(2),
                                  child: LinearProgressIndicator(
                                    value: course.progressPercent / 100.0,
                                    minHeight: 4,
                                    backgroundColor: GlassColors.muted(context)
                                        .withValues(alpha: 0.14),
                                    color: GlassColors.primary,
                                  ),
                                ),
                              ],
                            ],
                          ),
                        ),
                        const SizedBox(height: 10),
                      ],
                  ] else if (_tab == 1) ...[
                    if (signs.isEmpty)
                      _emptyActionCard(
                        title: '见面课签到与课堂互动',
                        detail: '智慧树见面课签到与课堂互动可在学堂内实时查看与参与（只读打开，不代签）。',
                        buttonText: '打开签到 / 见面课',
                        onTap: () => _openHall('智慧树 · 签到与见面课'),
                      )
                    else
                      for (final sign in signs) ...[
                        GlassCard(
                          onTap: () => _openWeb(sign.url, sign.courseName),
                          child: Row(
                            children: [
                              _accentBadge('签', _colors[1]),
                              const SizedBox(width: 12),
                              Expanded(
                                child: Column(
                                  crossAxisAlignment: CrossAxisAlignment.start,
                                  children: [
                                    Text(
                                      sign.courseName,
                                      style: const TextStyle(
                                        fontSize: 14.5,
                                        fontWeight: FontWeight.w800,
                                      ),
                                    ),
                                    Text(
                                      '${sign.title} · ${sign.statusText}',
                                      style: TextStyle(
                                        fontSize: 12,
                                        color: GlassColors.muted(context),
                                      ),
                                    ),
                                  ],
                                ),
                              ),
                              const Icon(Icons.chevron_right_rounded),
                            ],
                          ),
                        ),
                        const SizedBox(height: 10),
                      ],
                  ] else ...[
                    if (activeTasks.isEmpty)
                      _emptyActionCard(
                        title: isWorks ? '尚未同步作业与章节测验' : '尚未同步考试信息',
                        detail: isWorks
                            ? '智慧树首页不直接展示各科作业明细，请点击「课程」或下方打开学堂，进入具体课程的作业/测验页后将自动同步到此处。'
                            : '请进入具体课程的「作业/考试」页完成一次加载，考试信息将自动同步到此处原生卡片。',
                        buttonText: isWorks ? '打开学堂同步作业与测验' : '打开学堂同步考试',
                        onTap: () =>
                            _openHall(isWorks ? '智慧树 · 作业与测验' : '智慧树 · 考试中心'),
                      )
                    else
                      for (final task in activeTasks) ...[
                        GlassCard(
                          onTap: () => _openWeb(task.url, task.courseName),
                          child: Row(
                            children: [
                              _accentBadge(
                                isWorks ? '作' : '考',
                                isWorks ? _colors[2] : _colors[3],
                              ),
                              const SizedBox(width: 12),
                              Expanded(
                                child: Column(
                                  crossAxisAlignment: CrossAxisAlignment.start,
                                  children: [
                                    Text(
                                      task.title,
                                      style: const TextStyle(
                                        fontSize: 14.5,
                                        fontWeight: FontWeight.w800,
                                      ),
                                    ),
                                    Text(
                                      '${task.courseName} · ${task.statusText}',
                                      style: TextStyle(
                                        fontSize: 12,
                                        color: GlassColors.muted(context),
                                      ),
                                    ),
                                  ],
                                ),
                              ),
                              const Icon(Icons.chevron_right_rounded),
                            ],
                          ),
                        ),
                        const SizedBox(height: 10),
                      ],
                  ],
                ],
              ],
            ),
          ),
        );
      },
    );
  }
}

// ---------------------------------------------------------------------------
// 智慧树看课页脚本（与 Android ZhihuishuViewModel / ZhihuishuRepository 对齐）
// ---------------------------------------------------------------------------

class ZhihuishuScripts {
  /// 1280px 桌面视口适配：仅在页面完成时执行一次，避免轮询反复重写 viewport。
  static const String desktopViewportFix = '''
(function() {
    var head = document.head || document.getElementsByTagName('head')[0];
    var vp = document.querySelector('meta[name="viewport"]');
    if (!vp && head) {
        vp = document.createElement('meta');
        vp.setAttribute('name', 'viewport');
        head.appendChild(vp);
    }
    if (vp) {
        vp.setAttribute('content', 'width=1280, initial-scale=0.32, minimum-scale=0.25, maximum-scale=3.0, user-scalable=yes');
    }
})();
''';

  /// 单次应用静音 / 合规倍速；不写 window 全局、不改 DOM。
  static String playbackHelper(bool autoMute, double rate) {
    final safe = rate.clamp(1.0, 1.5).toStringAsFixed(2);
    return '''
(function() {
    var videos = document.querySelectorAll('video');
    for (var i = 0; i < videos.length; i++) {
        videos[i].muted = $autoMute;
        videos[i].playbackRate = $safe;
    }
})();
''';
  }

  static const String togglePlayPause = '''
(function() {
    var videos = document.querySelectorAll('video');
    for (var i = 0; i < videos.length; i++) {
        var v = videos[i];
        if (v.paused) { v.play().catch(function(){}); } else { v.pause(); }
    }
})();
''';

  /// 静音续播兜底：穿透同源 iframe，仅对静音暂停未结束的视频 play() 一次。
  static const String mutedResume = '''
(function() {
    function runInDoc(doc) {
        if (!doc) return;
        try {
            var videos = doc.querySelectorAll('video');
            for (var i = 0; i < videos.length; i++) {
                var v = videos[i];
                if (v.paused && !v.ended && v.muted) { v.play().catch(function(){}); }
            }
        } catch (e) {}
        try {
            var frames = doc.querySelectorAll('iframe');
            for (var f = 0; f < frames.length; f++) {
                try {
                    runInDoc(frames[f].contentDocument || (frames[f].contentWindow && frames[f].contentWindow.document));
                } catch (e2) {}
            }
        } catch (e3) {}
    }
    runInDoc(document);
})();
''';

  static const String nextLesson = r'''
(function() {
    var btns = document.querySelectorAll('button, a, span, div');
    for (var i = 0; i < btns.length; i++) {
        var t = (btns[i].innerText || '').trim();
        if (/^(下一节|下一集|下一课|继续学习)$/.test(t) && btns[i].offsetParent !== null) {
            btns[i].click();
            break;
        }
    }
})();
''';

  /// 只读 DOM 提取：与 Android DOM_EXTRACT_SCRIPT 完全一致的噪声过滤规则。
  static const String domExtract = r'''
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

            // 1. 课程进度行：如 "进度:100.0%"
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

            // 2. 重要提醒卡片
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

            // 3. 课程内作业 / 章节测验 / 考试列表行：排除评分规则与说明文本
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
''';
}

/// 智慧树桌面端看课页：Cookie 注入 + 1280px 视口适配 + 只读 DOM 同步 +
/// 底部原生挂课控制台 HUD + 「悬浮」按钮切入应用内可拖拽贴边悬浮胶囊。
class ZhihuishuWebScreen extends StatefulWidget {
  final CampusAppState appState;
  final String url;
  final String title;

  const ZhihuishuWebScreen({
    super.key,
    required this.appState,
    required this.url,
    required this.title,
  });

  @override
  State<ZhihuishuWebScreen> createState() => _ZhihuishuWebScreenState();
}

class _ZhihuishuWebScreenState extends State<ZhihuishuWebScreen> {
  late WebViewController _controller;
  bool _ready = false;
  bool _loading = true;
  Timer? _domSyncTimer;
  int _domSyncCount = 0;

  bool get _mute => widget.appState.zhihuishuAutoMute;
  double get _rate => widget.appState.zhihuishuPlaybackRate;

  @override
  void initState() {
    super.initState();
    _initController();
  }

  @override
  void dispose() {
    _domSyncTimer?.cancel();
    super.dispose();
  }

  Future<void> _injectStoredCookies() async {
    final cookies = <CookieRecord>[];
    for (final host in CampusEndpoints.zhihuishuHosts) {
      cookies.addAll(
        await widget.appState.authRepository.loadCookiesForHost(host),
      );
    }
    await WkCookieBridge.setCookies(cookies);
  }

  Future<void> _initController() async {
    await _injectStoredCookies();
    final controller = WebViewController()
      ..setJavaScriptMode(JavaScriptMode.unrestricted)
      ..setUserAgent(CampusEndpoints.desktopUserAgent)
      ..setNavigationDelegate(
        NavigationDelegate(
          onPageStarted: (_) {
            if (mounted) setState(() => _loading = true);
          },
          onPageFinished: (url) async {
            if (mounted) setState(() => _loading = false);
            await _applyPlayback();
            await _syncDomOnce();
            // Vue SPA 异步渲染：仿照 Android 的 1500/3000/5000ms 三次只读采集。
            _domSyncCount = 0;
            _domSyncTimer?.cancel();
            _domSyncTimer = Timer.periodic(const Duration(milliseconds: 1500), (
              timer,
            ) {
              _domSyncCount++;
              _syncDomOnce();
              if (_domSyncCount >= 3) timer.cancel();
            });
          },
        ),
      );
    _controller = controller;
    await _controller.loadRequest(Uri.parse(widget.url));
    if (mounted) setState(() => _ready = true);
  }

  Future<void> _applyPlayback() async {
    try {
      await _controller.runJavaScript(ZhihuishuScripts.desktopViewportFix);
      await _controller.runJavaScript(
        ZhihuishuScripts.playbackHelper(_mute, _rate),
      );
    } catch (_) {}
  }

  Future<void> _syncDomOnce() async {
    try {
      final raw = await _controller.runJavaScriptReturningResult(
        ZhihuishuScripts.domExtract,
      );
      final text = raw is String ? raw : raw.toString();
      await widget.appState.updateZhihuishuFromDomJson(text);
    } catch (_) {}
  }

  Future<void> _runHelper(String script) async {
    try {
      await _controller.runJavaScript(script);
    } catch (_) {}
  }

  void _startFloating() {
    widget.appState.startZhihuishuFloating(
      url: widget.url,
      title: widget.title,
    );
    Navigator.of(context).pop();
  }

  Widget _hudChip({
    required String label,
    required bool active,
    required VoidCallback onTap,
  }) {
    return Expanded(
      child: InkWell(
        onTap: onTap,
        borderRadius: BorderRadius.circular(8),
        child: Container(
          padding: const EdgeInsets.symmetric(vertical: 8),
          decoration: BoxDecoration(
            color: active
                ? GlassColors.primary.withValues(alpha: 0.16)
                : GlassColors.muted(context).withValues(alpha: 0.10),
            borderRadius: BorderRadius.circular(8),
          ),
          child: Text(
            label,
            textAlign: TextAlign.center,
            maxLines: 1,
            style: TextStyle(
              fontSize: 11.5,
              fontWeight: active ? FontWeight.w800 : FontWeight.w600,
              color: active ? GlassColors.primary : GlassColors.muted(context),
            ),
          ),
        ),
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final rates = const [1.0, 1.25, 1.5];
    return CampusBackdrop(
      child: Scaffold(
        appBar: AppBar(
          title: Text(widget.title),
          actions: [
            TextButton(onPressed: _startFloating, child: const Text('悬浮')),
            IconButton(
              tooltip: '在 Safari 打开',
              onPressed: () => _launchExternal(),
              icon: const Icon(Icons.open_in_browser_rounded),
            ),
          ],
        ),
        body: Column(
          children: [
            if (_loading) const LinearProgressIndicator(minHeight: 2),
            Expanded(
              child: _ready
                  ? WebViewWidget(controller: _controller)
                  : const Center(child: CircularProgressIndicator()),
            ),
            // 底部原生挂课控制台 HUD
            Container(
              padding: const EdgeInsets.fromLTRB(12, 8, 12, 12),
              decoration: BoxDecoration(
                color: Theme.of(context).colorScheme.surface
                    .withValues(alpha: 0.92),
                border: Border(
                  top: BorderSide(
                    color: GlassColors.muted(context).withValues(alpha: 0.16),
                  ),
                ),
              ),
              child: SafeArea(
                top: false,
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    Row(
                      children: [
                        const Icon(
                          Icons.circle,
                          size: 8,
                          color: GlassColors.primary,
                        ),
                        const SizedBox(width: 8),
                        const Expanded(
                          child: Text(
                            '只读 DOM 同步 · 不代签不代交',
                            style: TextStyle(fontSize: 12),
                          ),
                        ),
                        Text(
                          '${_rate.toStringAsFixed(2)}x',
                          style: const TextStyle(
                            fontSize: 12,
                            fontWeight: FontWeight.w800,
                            color: GlassColors.primary,
                          ),
                        ),
                      ],
                    ),
                    const SizedBox(height: 8),
                    Row(
                      children: [
                        IconButton(
                          tooltip: '播放/暂停',
                          onPressed: () =>
                              _runHelper(ZhihuishuScripts.togglePlayPause),
                          icon: const Icon(Icons.play_arrow_rounded),
                        ),
                        IconButton(
                          tooltip: '下一集',
                          onPressed: () =>
                              _runHelper(ZhihuishuScripts.nextLesson),
                          icon: const Icon(Icons.skip_next_rounded),
                        ),
                        _hudChip(
                          label: widget.appState.zhihuishuAutoNext
                              ? '连播开'
                              : '连播关',
                          active: widget.appState.zhihuishuAutoNext,
                          onTap: () => widget.appState.updateZhihuishuAutoNext(
                            !widget.appState.zhihuishuAutoNext,
                          ),
                        ),
                        const SizedBox(width: 6),
                        _hudChip(
                          label: widget.appState.zhihuishuAutoQuiz
                              ? '弹题开'
                              : '弹题关',
                          active: widget.appState.zhihuishuAutoQuiz,
                          onTap: () => widget.appState.updateZhihuishuAutoQuiz(
                            !widget.appState.zhihuishuAutoQuiz,
                          ),
                        ),
                      ],
                    ),
                    const SizedBox(height: 6),
                    Row(
                      children: [
                        _hudChip(
                          label: _mute ? '静音' : '有声',
                          active: _mute,
                          onTap: () async {
                            await widget.appState.updateZhihuishuAutoMute(
                              !_mute,
                            );
                            await _applyPlayback();
                          },
                        ),
                        const SizedBox(width: 6),
                        _hudChip(
                          label: '${_rate}x',
                          active: _rate > 1.0,
                          onTap: () async {
                            final idx = rates.indexOf(_rate);
                            await widget.appState.updateZhihuishuPlaybackRate(
                              rates[(idx + 1) % rates.length],
                            );
                            await _applyPlayback();
                          },
                        ),
                        const SizedBox(width: 6),
                        _hudChip(
                          label: '悬浮',
                          active: false,
                          onTap: _startFloating,
                        ),
                      ],
                    ),
                  ],
                ),
              ),
            ),
          ],
        ),
      ),
    );
  }

  Future<void> _launchExternal() async {
    final uri = Uri.tryParse(widget.url);
    if (uri == null) return;
    await launchUrl(uri, mode: LaunchMode.externalApplication);
  }
}
