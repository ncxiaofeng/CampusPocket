import 'package:flutter/material.dart';

import '../../app_state.dart';
import '../../core/calendar_insight.dart';
import '../../core/class_times.dart';
import '../../core/schedule_adjustments.dart';
import '../../data/models.dart';
import '../../data/parcel/parcel_station_grouper.dart';
import '../../network/campus_network_status.dart';
import '../../network/electricity_client.dart';
import '../../network/weather_client.dart';
import '../theme/glass_theme.dart';

/// 首页：今日课程、校园天气、电费卡片（配置时显示）、学习通待办、慧生活798、校园卡与快捷服务。
class TodayScreen extends StatelessWidget {
  final CampusAppState appState;
  final VoidCallback onOpenLogin;
  final VoidCallback onOpenPortal;
  final VoidCallback onOpenSchedule;
  final VoidCallback onOpenCard;
  final VoidCallback onOpenGrades;
  final VoidCallback onOpenExams;
  final VoidCallback onOpenClassrooms;
  final VoidCallback onOpenNotices;
  final VoidCallback onOpenLibrary;
  final VoidCallback onOpenElectricity;
  final VoidCallback onOpenUjing;
  final VoidCallback onOpenHuiLife;
  final VoidCallback onOpenChaoxing;
  final VoidCallback onOpenZhihuishu;
  final VoidCallback onSync;
  final VoidCallback onOpenParcel;
  final VoidCallback onOpenAiSettings;

  const TodayScreen({
    super.key,
    required this.appState,
    required this.onOpenLogin,
    required this.onOpenPortal,
    required this.onOpenSchedule,
    required this.onOpenCard,
    required this.onOpenGrades,
    required this.onOpenExams,
    required this.onOpenClassrooms,
    required this.onOpenNotices,
    required this.onOpenLibrary,
    required this.onOpenElectricity,
    required this.onOpenUjing,
    required this.onOpenHuiLife,
    required this.onOpenChaoxing,
    required this.onOpenZhihuishu,
    required this.onSync,
    required this.onOpenParcel,
    required this.onOpenAiSettings,
  });

  static const _weekdays = ['一', '二', '三', '四', '五', '六', '日'];

  String _greeting(DateTime now) {
    if (now.hour >= 5 && now.hour <= 10) return '早上好，同学';
    if (now.hour >= 11 && now.hour <= 13) return '中午好，同学';
    if (now.hour >= 14 && now.hour <= 18) return '下午好，同学';
    return '晚上好，同学';
  }

  @override
  Widget build(BuildContext context) {
    final now = DateTime.now();
    final todayIso = ScheduleAdjustments.formatIso(now);
    final week = appState.currentWeek;
    final adjustmentsByDate = appState.scheduleAdjustmentsByDate;
    final todayAdjustment = adjustmentsByDate[todayIso];
    final todayCourses =
        ScheduleAdjustments.resolveDayCourses(
            appState.courses,
            now,
            adjustmentsByDate,
          ).map((r) => r.course).toList()
          ..sort((a, b) => a.startPeriod.compareTo(b.startPeriod));
    final todayExams =
        appState.exams.where((e) => e.examDate == todayIso).toList()
          ..sort((a, b) => a.startClock.compareTo(b.startClock));

    return RefreshIndicator(
      onRefresh: () async {
        await appState.refreshNetwork();
        await appState.refreshWeather(force: true);
        if (appState.hasCasMaster) {
          await appState.refreshCard(silent: true);
          if (appState.runtimeConfig.hasElectricity) {
            await appState.refreshElectricity(silent: true);
          }
        }
        if (appState.hasChaoxingSession) {
          await appState.refreshChaoxing(silent: true);
        }
        if (appState.hasZhihuishuSession) {
          await appState.refreshZhihuishu(silent: true);
        }
        if (appState.hasHuiLifeAccount || appState.hasHuiLifeApp) {
          await appState.refreshHuiLife(silent: true);
        }
      },
      child: ListView(
        padding: EdgeInsets.fromLTRB(
          16,
          MediaQuery.paddingOf(context).top + 12,
          16,
          LiquidGlassBottomBar.contentBottomInset,
        ),
        children: [
          _buildHeader(context, now, week),
          const SizedBox(height: 12),
          _buildCalendarInsightCard(context, now),
          const SizedBox(height: 12),
          if (appState.sessionExpired) ...[
            _AlertBanner(
              color: GlassColors.danger,
              icon: Icons.error_outline_rounded,
              text: appState.sessionExpiredMessage ?? '统一认证已过期，请重新登录',
              actionLabel: '去登录',
              onAction: onOpenLogin,
            ),
            const SizedBox(height: 10),
          ],
          if (appState.netState == CampusNetworkState.offCampus) ...[
            _AlertBanner(
              color: appState.hasProxySession
                  ? GlassColors.primary
                  : GlassColors.warning,
              icon: appState.hasProxySession
                  ? Icons.verified_user_outlined
                  : Icons.wifi_off_rounded,
              text: appState.hasProxySession
                  ? '当前在校外 · 已就绪 WebVPN 教务代理，可直接同步'
                  : '未检测到校园网内网（如已连校园网请先允许“本地网络”权限并点右上角重测）',
              actionLabel: '零信任门户',
              onAction: onOpenPortal,
            ),
            const SizedBox(height: 10),
          ],
          _buildTodayCoursesCard(
            context,
            todayCourses,
            todayExams,
            week,
            todayAdjustment,
            now,
            adjustmentsByDate,
          ),
          if (appState.runtimeConfig.hasElectricity) ...[
            const SizedBox(height: 14),
            _buildElectricityCard(context),
          ],
          if (appState.parcelRepository.pendingPickup.isNotEmpty) ...[
            const SizedBox(height: 14),
            _buildParcelReminderCard(context),
          ],
          const SizedBox(height: 14),
          _buildLearningCard(context),
          const SizedBox(height: 14),
          _buildDormDevicesCard(context),
          const SizedBox(height: 14),
          _buildCampusCardSummary(context),
          const SizedBox(height: 14),
          _buildQuickServicesGrid(context),
        ],
      ),
    );
  }

  Widget _buildHeader(BuildContext context, DateTime now, int week) {
    final netChipColor = switch (appState.netState) {
      CampusNetworkState.onCampus => GlassColors.primary,
      CampusNetworkState.offCampus =>
        appState.hasProxySession ? Colors.blue : GlassColors.warning,
      _ => GlassColors.muted(context),
    };
    final netLabel = switch (appState.netState) {
      CampusNetworkState.onCampus => '校园网',
      CampusNetworkState.offCampus =>
        appState.hasProxySession ? 'WebVPN 代理' : '点此重测校园网',
      CampusNetworkState.checking => '检测中',
      CampusNetworkState.unknown => '检测网络',
    };

    return Row(
      crossAxisAlignment: CrossAxisAlignment.center,
      children: [
        Expanded(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                _greeting(now),
                style: TextStyle(
                  fontSize: 24,
                  fontWeight: FontWeight.w800,
                  color: GlassColors.ink(context),
                ),
              ),
              const SizedBox(height: 4),
              Text(
                '第 $week 周 · 周${_weekdays[now.weekday - 1]} · ${now.month}月${now.day}日',
                style: TextStyle(
                  fontSize: 13,
                  color: GlassColors.muted(context),
                ),
              ),
            ],
          ),
        ),
        GestureDetector(
          onTap: () => appState.refreshNetwork(),
          child: Container(
            padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
            decoration: BoxDecoration(
              color: netChipColor.withValues(alpha: 0.14),
              borderRadius: BorderRadius.circular(20),
            ),
            child: Row(
              mainAxisSize: MainAxisSize.min,
              children: [
                Icon(Icons.circle, size: 8, color: netChipColor),
                const SizedBox(width: 6),
                Text(
                  netLabel,
                  style: TextStyle(
                    fontSize: 12,
                    fontWeight: FontWeight.w600,
                    color: netChipColor,
                  ),
                ),
              ],
            ),
          ),
        ),
      ],
    );
  }

  Widget _buildCalendarInsightCard(BuildContext context, DateTime now) {
    final insight = FestivalInsightEngine.insight(
      now,
      seasonalThemeEnabled: appState.seasonalThemeEnabled,
    );
    final advice = WeatherAdviceEngine.suggestions(
      appState.weather,
      date: now,
    );
    final seasonal = insight.seasonalTheme;
    final accent = seasonal == SeasonalTheme.christmas
        ? GlassColors.christmasBerry
        : Theme.of(context).colorScheme.primary;

    return GlassCard(
      padding: const EdgeInsets.fromLTRB(16, 14, 16, 14),
      onTap: () => _showCalendarInsightDialog(context, insight, advice),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Expanded(
                child: Wrap(
                  spacing: 8,
                  runSpacing: 4,
                  crossAxisAlignment: WrapCrossAlignment.center,
                  children: [
                    Text(
                      insight.lunar.monthDay,
                      style: TextStyle(
                        fontSize: 14.5,
                        fontWeight: FontWeight.w700,
                        color: GlassColors.ink(context),
                      ),
                    ),
                    _InsightBadge(text: insight.badge, color: accent),
                  ],
                ),
              ),
              if (seasonal != SeasonalTheme.none) ...[
                const SizedBox(width: 8),
                _SeasonalCapsule(
                  label: insight.seasonalTheme.capsuleLabel,
                  color: accent,
                  onTap: () => _showSeasonalMenu(context, insight, advice),
                ),
              ],
            ],
          ),
          const SizedBox(height: 8),
          Text(
            insight.greetingWith(advice),
            maxLines: 2,
            overflow: TextOverflow.ellipsis,
            style: TextStyle(
              fontSize: 13.5,
              height: 1.45,
              color: GlassColors.ink(context),
            ),
          ),
          const SizedBox(height: 6),
          Text(
            '查看今日日历与生活贴士 ›',
            style: TextStyle(
              fontSize: 11.5,
              fontWeight: FontWeight.w600,
              color: Theme.of(context).colorScheme.primary,
            ),
          ),
        ],
      ),
    );
  }

  Future<void> _showSeasonalMenu(
    BuildContext context,
    CalendarInsight insight,
    List<String> advice,
  ) async {
    await showModalBottomSheet<void>(
      context: context,
      backgroundColor: Colors.transparent,
      builder: (ctx) => SafeArea(
        child: Padding(
          padding: const EdgeInsets.fromLTRB(16, 0, 16, 16),
          child: GlassCard(
            radius: 28,
            padding: const EdgeInsets.fromLTRB(12, 10, 12, 10),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                ListTile(
                  leading: Icon(
                    Icons.calendar_month_rounded,
                    color: Theme.of(ctx).colorScheme.primary,
                  ),
                  title: const Text('查看今日节日习俗'),
                  onTap: () {
                    Navigator.of(ctx).pop();
                    _showCalendarInsightDialog(context, insight, advice);
                  },
                ),
                const Divider(height: 1),
                ListTile(
                  leading: Icon(
                    Icons.visibility_off_outlined,
                    color: GlassColors.muted(ctx),
                  ),
                  title: const Text('关闭节日主题'),
                  onTap: () {
                    Navigator.of(ctx).pop();
                    appState.updateSeasonalThemeEnabled(false);
                  },
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }

  Future<void> _showCalendarInsightDialog(
    BuildContext context,
    CalendarInsight insight,
    List<String> advice,
  ) async {
    await showDialog<void>(
      context: context,
      builder: (ctx) {
        final theme = Theme.of(ctx);
        final isDark = GlassColors.isDark(ctx);
        return Dialog(
          backgroundColor: Colors.transparent,
          insetPadding: const EdgeInsets.symmetric(horizontal: 20, vertical: 32),
          child: ConstrainedBox(
            constraints: const BoxConstraints(maxWidth: 440),
            // 弹窗不能复用半透明 GlassCard：背后首页卡片会直接透上来造成文字重叠。
            // 使用完全不透明的高对比度表面，保证深浅色 / 节日主题下正文清晰可读。
            child: Container(
              padding: const EdgeInsets.all(20),
              decoration: BoxDecoration(
                color: isDark
                    ? const Color(0xFF151E2E)
                    : const Color(0xFFF7FAFC),
                borderRadius: BorderRadius.circular(26),
                border: Border.all(
                  color: isDark ? Colors.white.withValues(alpha: 0.20) : Colors.white,
                  width: 1,
                ),
                boxShadow: [
                  BoxShadow(
                    color: Colors.black.withValues(alpha: isDark ? 0.45 : 0.18),
                    blurRadius: 28,
                    offset: const Offset(0, 14),
                  ),
                ],
              ),
              child: SingleChildScrollView(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(
                      children: [
                        Icon(
                          Icons.calendar_month_rounded,
                          size: 20,
                          color: theme.colorScheme.primary,
                        ),
                        const SizedBox(width: 8),
                        Expanded(
                          child: Text(
                            '今日日历与生活贴士',
                            style: TextStyle(
                              fontSize: 18,
                              fontWeight: FontWeight.w700,
                              color: GlassColors.ink(ctx),
                            ),
                          ),
                        ),
                      ],
                    ),
                    const SizedBox(height: 8),
                    Text(
                      '${insight.date.year}年${insight.date.month}月${insight.date.day}日',
                      style: TextStyle(
                        fontSize: 12,
                        color: GlassColors.muted(ctx),
                      ),
                    ),
                    const SizedBox(height: 4),
                    Text(
                      '${insight.lunar.fullText} · 生肖${insight.lunar.zodiac}',
                      style: TextStyle(
                        fontSize: 13.5,
                        color: GlassColors.ink(ctx),
                      ),
                    ),
                    if (insight.festival != null) ...[
                      const SizedBox(height: 12),
                      _InsightDialogSection(
                        title: '今日节日 · ${insight.festival!.title}',
                        body: insight.festival!.custom,
                      ),
                    ],
                    if (insight.solarTerm != null) ...[
                      const SizedBox(height: 12),
                      _InsightDialogSection(
                        title: '节气 · ${insight.solarTerm!.name}',
                        body:
                            '${insight.solarTerm!.custom}\n时令建议：${insight.solarTerm!.advice}',
                      ),
                    ],
                    if (insight.festival == null &&
                        insight.solarTerm == null) ...[
                      const SizedBox(height: 12),
                      _InsightDialogSection(
                        title: '今日习俗',
                        body: insight.summaryCustom,
                      ),
                    ],
                    if (insight.upcoming.isNotEmpty) ...[
                      const SizedBox(height: 12),
                      Text(
                        '近三日预告',
                        style: TextStyle(
                          fontSize: 13,
                          fontWeight: FontWeight.w700,
                          color: theme.colorScheme.primary,
                        ),
                      ),
                      const SizedBox(height: 4),
                      for (final upcoming in insight.upcoming)
                        Padding(
                          padding: const EdgeInsets.only(bottom: 6),
                          child: Text(
                            '${upcoming.date.month}月${upcoming.date.day}日 · ${upcoming.title}（${upcoming.daysUntil}天后）：${upcoming.custom}',
                            style: TextStyle(
                              fontSize: 12,
                              height: 1.45,
                              color: GlassColors.muted(ctx),
                            ),
                          ),
                        ),
                    ],
                    const SizedBox(height: 12),
                    Text(
                      '天气与生活建议',
                      style: TextStyle(
                        fontSize: 13,
                        fontWeight: FontWeight.w700,
                        color: theme.colorScheme.primary,
                      ),
                    ),
                    const SizedBox(height: 4),
                    if (advice.isEmpty)
                      Text(
                        '天气数据暂未更新，出门前记得看一眼窗外。',
                        style: TextStyle(
                          fontSize: 12.5,
                          color: GlassColors.muted(ctx),
                        ),
                      )
                    else
                      for (final tip in advice)
                        Padding(
                          padding: const EdgeInsets.only(bottom: 4),
                          child: Text(
                            '· $tip',
                            style: TextStyle(
                              fontSize: 12.5,
                              height: 1.45,
                              color: GlassColors.ink(ctx),
                            ),
                          ),
                        ),
                    if (insight.seasonalWindowActive) ...[
                      const SizedBox(height: 12),
                      Divider(
                        height: 1,
                        color: theme.colorScheme.onSurface.withValues(alpha: 0.18),
                      ),
                      const SizedBox(height: 12),
                      SizedBox(
                        width: double.infinity,
                        child: FilledButton(
                          onPressed: () {
                            appState.updateSeasonalThemeEnabled(
                              !appState.seasonalThemeEnabled,
                            );
                            Navigator.of(ctx).pop();
                          },
                          child: Text(
                            appState.seasonalThemeEnabled
                                ? '关闭节日主题（恢复常规）'
                                : '开启${insight.seasonalTheme.displayName}',
                          ),
                        ),
                      ),
                      const SizedBox(height: 4),
                      Text(
                        '节日主题仅在圣诞（12/23–12/26）与农历新年（腊月廿八至正月初七、正月十五）开放。',
                        style: TextStyle(
                          fontSize: 11,
                          height: 1.4,
                          color: GlassColors.muted(ctx),
                        ),
                      ),
                    ],
                    const SizedBox(height: 8),
                    Align(
                      alignment: Alignment.centerRight,
                      child: TextButton(
                        onPressed: () => Navigator.of(ctx).pop(),
                        child: const Text('关闭'),
                      ),
                    ),
                  ],
                ),
              ),
            ),
          ),
        );
      },
    );
  }

  Widget _buildTodayCoursesCard(
    BuildContext context,
    List<JwCourse> todayCourses,
    List<JwExam> todayExams,
    int week,
    ScheduleDayAdjustment? todayAdjustment,
    DateTime now,
    Map<String, ScheduleDayAdjustment> adjustmentsByDate,
  ) {
    final snap = appState.weather;
    final weatherNow = snap?.now;
    final todayDaily = (snap != null && snap.daily.isNotEmpty)
        ? snap.daily.first
        : null;

    final hasAnyToday = todayCourses.isNotEmpty || todayExams.isNotEmpty;
    final adjNote = todayAdjustment == null
        ? ''
        : todayAdjustment.type == ScheduleAdjustmentType.rest
        ? ' · ${todayAdjustment.label.isEmpty ? '放假停课' : todayAdjustment.label}'
        : ' · 调休上 ${ScheduleAdjustments.shortDateWithWeekday(todayAdjustment.sourceDate)} 课';
    final summaryText = !hasAnyToday
        ? (todayAdjustment?.type == ScheduleAdjustmentType.rest
              ? '今日放假停课$adjNote'
              : '第 $week 周今天暂无安排')
        : todayExams.isEmpty
        ? '共 ${todayCourses.length} 节课程$adjNote'
        : todayCourses.isEmpty
        ? '今天有 ${todayExams.length} 场考试$adjNote'
        : '${todayCourses.length} 节课程 · ${todayExams.length} 场考试$adjNote';

    // 若今日无课，寻找未来 7 天内最近一天的课程作为后续预告
    DateTime? upcomingDate;
    List<JwCourse> upcomingCourses = const [];
    if (!hasAnyToday && appState.courses.isNotEmpty) {
      for (int offset = 1; offset <= 7; offset++) {
        final d = now.add(Duration(days: offset));
        final resolved =
            ScheduleAdjustments.resolveDayCourses(
                appState.courses,
                d,
                adjustmentsByDate,
              ).map((r) => r.course).toList()
              ..sort((a, b) => a.startPeriod.compareTo(b.startPeriod));
        if (resolved.isNotEmpty) {
          upcomingDate = d;
          upcomingCourses = resolved;
          break;
        }
      }
    }

    return GlassCard(
      onTap: onOpenSchedule,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          // 顶部融合天气条
          Row(
            children: [
              const IconBadge(
                icon: Icons.wb_sunny_outlined,
                color: Color(0xFFF59E0B),
                size: 36,
              ),
              const SizedBox(width: 10),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(
                      children: [
                        Text(
                          weatherNow != null
                              ? '${weatherNow.temperature.round()}° ${WeatherClient.description(weatherNow.weatherCode)}'
                              : '校园天气',
                          style: TextStyle(
                            fontSize: 16,
                            fontWeight: FontWeight.w800,
                            color: GlassColors.ink(context),
                          ),
                        ),
                        if (todayDaily != null) ...[
                          const SizedBox(width: 8),
                          Text(
                            '${todayDaily.minTemperature.round()}°~${todayDaily.maxTemperature.round()}°',
                            style: TextStyle(
                              fontSize: 12.5,
                              color: GlassColors.muted(context),
                            ),
                          ),
                        ],
                      ],
                    ),
                    Text(
                      weatherNow != null
                          ? '${snap?.location.name ?? '当前位置'} · 体感 ${weatherNow.apparentTemperature.round()}° · 湿度 ${weatherNow.humidity}%'
                          : (appState.weatherError ?? '点击右上角刷新校园天气'),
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
              IconButton(
                onPressed: () => appState.refreshWeather(force: true),
                icon: const Icon(Icons.refresh_rounded, size: 19),
                tooltip: '刷新天气',
                visualDensity: VisualDensity.compact,
              ),
            ],
          ),
          Divider(
            height: 20,
            thickness: 0.7,
            color: GlassColors.muted(context).withValues(alpha: 0.16),
          ),
          Row(
            children: [
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      todayExams.isNotEmpty ? '今日课程与考试' : '今日课程',
                      style: TextStyle(
                        fontSize: 16,
                        fontWeight: FontWeight.w700,
                        color: GlassColors.ink(context),
                      ),
                    ),
                    Text(
                      summaryText,
                      style: TextStyle(
                        fontSize: 12,
                        color: todayExams.isNotEmpty
                            ? const Color(0xFFD93848)
                            : GlassColors.muted(context),
                      ),
                    ),
                  ],
                ),
              ),
              TextButton.icon(
                onPressed: appState.hasCasMaster ? onSync : onOpenLogin,
                icon: appState.syncingJw
                    ? const SizedBox(
                        width: 14,
                        height: 14,
                        child: CircularProgressIndicator(strokeWidth: 2),
                      )
                    : Icon(
                        appState.hasCasMaster
                            ? Icons.sync_rounded
                            : Icons.login_rounded,
                        size: 16,
                      ),
                label: Text(appState.hasCasMaster ? '同步' : '登录'),
              ),
            ],
          ),
          if (!hasAnyToday) ...[
            const SizedBox(height: 10),
            Text(
              appState.courses.isEmpty
                  ? '完成统一身份认证并同步课表后，这里会自动展示今日课程与上下课时间。'
                  : '今天没有课，去图书馆或自习室看看空位吧。',
              style: TextStyle(fontSize: 13, color: GlassColors.muted(context)),
            ),
            if (upcomingDate != null && upcomingCourses.isNotEmpty) ...[
              const SizedBox(height: 12),
              Text(
                '后续课程预告 · ${upcomingDate.month}/${upcomingDate.day} 周${_weekdays[upcomingDate.weekday - 1]}（${upcomingCourses.length} 节）',
                style: TextStyle(
                  fontSize: 12.5,
                  fontWeight: FontWeight.w600,
                  color: GlassColors.primary,
                ),
              ),
              const SizedBox(height: 8),
              for (final course in upcomingCourses.take(3))
                Padding(
                  padding: const EdgeInsets.only(bottom: 8),
                  child: _TodayCourseTile(course: course),
                ),
            ],
          ] else ...[
            const SizedBox(height: 12),
            for (final exam in todayExams)
              Padding(
                padding: const EdgeInsets.only(bottom: 8),
                child: _TodayExamTile(exam: exam),
              ),
            for (final course in todayCourses)
              Padding(
                padding: const EdgeInsets.only(bottom: 8),
                child: _TodayCourseTile(course: course),
              ),
          ],
        ],
      ),
    );
  }

  Widget _buildElectricityCard(BuildContext context) {
    final snap = appState.electricity;
    final today = DateTime.now();
    final yKey = ElectricityClient.formatQueryDate(
      DateTime(
        today.year,
        today.month,
        today.day,
      ).subtract(const Duration(days: 1)),
    );
    final yesterday = snap?.dailyUsage
        .where((e) => e.date == yKey)
        .map((e) => e.kwh)
        .firstOrNull;

    return GlassCard(
      onTap: onOpenElectricity,
      child: Row(
        children: [
          const IconBadge(
            icon: Icons.bolt_rounded,
            color: Color(0xFFF59E0B),
            size: 38,
          ),
          const SizedBox(width: 10),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  '宿舍电费',
                  style: TextStyle(
                    fontSize: 16,
                    fontWeight: FontWeight.w700,
                    color: GlassColors.ink(context),
                  ),
                ),
                Text(
                  yesterday != null
                      ? '昨日用电 ${yesterday.toStringAsFixed(2)} 度'
                      : '点击查看余额与 30 天柱状图',
                  style: TextStyle(
                    fontSize: 12,
                    color: GlassColors.muted(context),
                  ),
                ),
              ],
            ),
          ),
          Text(
            snap?.balance != null
                ? '¥${snap!.balance!.toStringAsFixed(2)}'
                : '--',
            style: const TextStyle(
              fontSize: 22,
              fontWeight: FontWeight.w800,
              color: Color(0xFFF59E0B),
            ),
          ),
        ],
      ),
    );
  }

  /// 首页融合「学习通 + 智慧树」液态玻璃卡片：一张卡内以半透明渐变分割线
  /// 同时展示两个学习平台的状态摘要，各自点击直达。
  Widget _buildLearningCard(BuildContext context) {
    final cx = appState.chaoxing;
    final cxWorks = cx?.pendingWorkCount ?? 0;
    final cxExams = cx?.pendingExamCount ?? 0;
    final cxSigns = cx?.signs.length ?? 0;
    final zhs = appState.zhihuishu;
    final zhsCourses = zhs?.courses.length ?? 0;
    final zhsSigns = zhs?.signs.length ?? 0;
    final zhsTasks = (zhs?.works.length ?? 0) + (zhs?.exams.length ?? 0);

    Widget platformRow({
      required String label,
      required IconData icon,
      required Color color,
      required String summary,
      required Widget trailing,
      required VoidCallback onTap,
    }) {
      return InkWell(
        onTap: onTap,
        child: Padding(
          padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 12),
          child: Row(
            children: [
              IconBadge(icon: icon, color: color, size: 38),
              const SizedBox(width: 10),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      label,
                      style: TextStyle(
                        fontSize: 15.5,
                        fontWeight: FontWeight.w700,
                        color: GlassColors.ink(context),
                      ),
                    ),
                    const SizedBox(height: 2),
                    Text(
                      summary,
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
              trailing,
            ],
          ),
        ),
      );
    }

    const dividerColor = Color(0x33CBD5E1);
    return GlassCard(
      padding: EdgeInsets.zero,
      child: Column(
        children: [
          platformRow(
            label: '学习通',
            icon: Icons.assignment_outlined,
            color: const Color(0xFF6366F1),
            summary: !appState.hasChaoxingSession
                ? '点击登录查看签到、作业与考试'
                : '签到 $cxSigns · 待办作业 $cxWorks · 考试 $cxExams',
            trailing: cxSigns > 0
                ? Chip(
                    label: Text(
                      '$cxSigns 签到',
                      style: const TextStyle(fontSize: 11),
                    ),
                    backgroundColor: GlassColors.danger.withValues(alpha: 0.16),
                    visualDensity: VisualDensity.compact,
                  )
                : const Icon(Icons.chevron_right_rounded),
            onTap: onOpenChaoxing,
          ),
          // 精致半透明渐变分割线
          Container(
            height: 1,
            margin: const EdgeInsets.only(left: 62, right: 16),
            decoration: const BoxDecoration(
              gradient: LinearGradient(
                colors: [Color(0x006366F1), dividerColor, Color(0x0010B981)],
              ),
            ),
          ),
          platformRow(
            label: '智慧树',
            icon: Icons.school_outlined,
            color: GlassColors.primary,
            summary: !appState.hasZhihuishuSession
                ? '点击登录查看课程、签到、作业与挂课'
                : '课程 $zhsCourses · 签到 $zhsSigns · 作业/考试 $zhsTasks',
            trailing: appState.zhihuishuFloatingActive
                ? Chip(
                    label: const Text('挂课中', style: TextStyle(fontSize: 11)),
                    backgroundColor: GlassColors.primary.withValues(
                      alpha: 0.16,
                    ),
                    visualDensity: VisualDensity.compact,
                  )
                : const Icon(Icons.chevron_right_rounded),
            onTap: onOpenZhihuishu,
          ),
        ],
      ),
    );
  }

  /// 798 与 U净洗衣合并为单张「宿舍生活设备」卡片，节省首页空间。
  Widget _buildDormDevicesCard(BuildContext context) {
    final wallet = appState.huiLifeWallet;
    final onlineCount = appState.huiLifeStatuses.values
        .where((s) => s.canStart)
        .length;
    return GlassCard(
      padding: EdgeInsets.zero,
      child: Column(
        children: [
          InkWell(
            onTap: onOpenHuiLife,
            child: Padding(
              padding: const EdgeInsets.fromLTRB(16, 14, 16, 12),
              child: Row(
                children: [
                  const IconBadge(
                    icon: Icons.water_drop_outlined,
                    color: Color(0xFF0EA5E9),
                    size: 36,
                  ),
                  const SizedBox(width: 10),
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          '慧生活798',
                          style: TextStyle(
                            fontSize: 15.5,
                            fontWeight: FontWeight.w700,
                            color: GlassColors.ink(context),
                          ),
                        ),
                        Text(
                          wallet == null
                              ? '登录后查看钱包余额与设备实时状态'
                              : '设备 ${appState.huiLifeDevices.length} 台 · 空闲可用 $onlineCount 台',
                          style: TextStyle(
                            fontSize: 12,
                            color: GlassColors.muted(context),
                          ),
                        ),
                      ],
                    ),
                  ),
                  if (wallet != null)
                    Text(
                      '¥${wallet.balance.toStringAsFixed(2)}',
                      style: const TextStyle(
                        fontSize: 18,
                        fontWeight: FontWeight.w800,
                        color: Color(0xFF0EA5E9),
                      ),
                    )
                  else
                    const Icon(Icons.chevron_right_rounded),
                ],
              ),
            ),
          ),
          Divider(
            height: 1,
            indent: 62,
            endIndent: 16,
            color: GlassColors.muted(context).withValues(alpha: 0.16),
          ),
          InkWell(
            onTap: onOpenUjing,
            child: Padding(
              padding: const EdgeInsets.fromLTRB(16, 12, 16, 14),
              child: Row(
                children: [
                  const IconBadge(
                    icon: Icons.local_laundry_service_rounded,
                    color: Color(0xFF3B82F6),
                    size: 36,
                  ),
                  const SizedBox(width: 10),
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          'U净洗衣',
                          style: TextStyle(
                            fontSize: 15.5,
                            fontWeight: FontWeight.w700,
                            color: GlassColors.ink(context),
                          ),
                        ),
                        Text(
                          '点击查看常用洗衣房空闲台数与运行中订单',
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
          ),
        ],
      ),
    );
  }

  Widget _buildCampusCardSummary(BuildContext context) {
    final overview = appState.cardOverview;
    return GlassCard(
      onTap: onOpenCard,
      child: Row(
        children: [
          const IconBadge(
            icon: Icons.credit_card_rounded,
            color: Color(0xFF0D9488),
            size: 38,
          ),
          const SizedBox(width: 10),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  '校园卡',
                  style: TextStyle(
                    fontSize: 16,
                    fontWeight: FontWeight.w700,
                    color: GlassColors.ink(context),
                  ),
                ),
                Text(
                  overview == null
                      ? '点击进入查看余额与本月流水'
                      : '本月消费 ¥${overview.monthSpend.toStringAsFixed(2)}（${overview.monthSpendCount}笔） · 充值 ¥${overview.monthRecharge.toStringAsFixed(2)}',
                  style: TextStyle(
                    fontSize: 12,
                    color: GlassColors.muted(context),
                  ),
                ),
              ],
            ),
          ),
          if (overview != null)
            Text(
              '¥${overview.balance.toStringAsFixed(2)}',
              style: const TextStyle(
                fontSize: 22,
                fontWeight: FontWeight.w800,
                color: Color(0xFF0D9488),
              ),
            ),
        ],
      ),
    );
  }

  Widget _buildParcelReminderCard(BuildContext context) {
    final pending = appState.parcelRepository.pendingPickup;
    final groups = ParcelStationGrouper.group(pending);
    final summary = ParcelStationGrouper.reminderSummary(pending);
    final first = groups.isEmpty ? null : groups.first;
    return GlassCard(
      onTap: onOpenParcel,
      padding: const EdgeInsets.all(14),
      child: Row(
        children: [
          IconBadge(
            icon: Icons.local_shipping_rounded,
            color: const Color(0xFF10B981),
            size: 38,
          ),
          const SizedBox(width: 12),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  '待取快递 ${pending.length} 件',
                  style: TextStyle(
                    fontSize: 14.5,
                    fontWeight: FontWeight.w700,
                    color: GlassColors.ink(context),
                  ),
                ),
                Text(
                  first != null
                      ? '${summary ?? first.title} · 点击查看取件码'
                      : '点击查看取件码',
                  style: TextStyle(
                    fontSize: 11.5,
                    color: GlassColors.muted(context),
                  ),
                  maxLines: 2,
                  overflow: TextOverflow.ellipsis,
                ),
              ],
            ),
          ),
          Icon(
            Icons.chevron_right_rounded,
            color: GlassColors.muted(context),
          ),
        ],
      ),
    );
  }

  Widget _buildQuickServicesGrid(BuildContext context) {
    final items = [
      ('成绩查询', Icons.bar_chart_rounded, const Color(0xFF6366F1), onOpenGrades),
      ('考试安排', Icons.event_note_rounded, const Color(0xFFEC4899), onOpenExams),
      (
        '空闲教室',
        Icons.meeting_room_outlined,
        const Color(0xFF3B82F6),
        onOpenClassrooms,
      ),
      ('通知公告', Icons.campaign_outlined, const Color(0xFFF97316), onOpenNotices),
      (
        '图书馆空位',
        Icons.menu_book_rounded,
        const Color(0xFF8B5CF6),
        onOpenLibrary,
      ),
      (
        'U净洗衣',
        Icons.local_laundry_service_rounded,
        const Color(0xFFEC4899),
        onOpenUjing,
      ),
      ('宿舍电费', Icons.bolt_rounded, const Color(0xFFF59E0B), onOpenElectricity),
      (
        '慧生活798',
        Icons.water_drop_outlined,
        const Color(0xFF0EA5E9),
        onOpenHuiLife,
      ),
      ('学习通', Icons.assignment_outlined, GlassColors.primary, onOpenChaoxing),
      ('智慧树', Icons.school_outlined, const Color(0xFF0D9488), onOpenZhihuishu),
      ('快递取件', Icons.local_shipping_rounded, const Color(0xFF10B981), onOpenParcel),
      ('AI 识别设置', Icons.auto_awesome_rounded, const Color(0xFF8B5CF6), onOpenAiSettings),
    ];
    return GlassCard(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            '全部校园服务',
            style: TextStyle(
              fontSize: 15,
              fontWeight: FontWeight.w700,
              color: GlassColors.ink(context),
            ),
          ),
          const SizedBox(height: 12),
          GridView.count(
            crossAxisCount: 3,
            shrinkWrap: true,
            physics: const NeverScrollableScrollPhysics(),
            mainAxisSpacing: 10,
            crossAxisSpacing: 10,
            childAspectRatio: 1.15,
            children: [
              for (final item in items)
                InkWell(
                  onTap: item.$4,
                  borderRadius: BorderRadius.circular(18),
                  child: Container(
                    decoration: BoxDecoration(
                      color: item.$3.withValues(alpha: 0.08),
                      borderRadius: BorderRadius.circular(18),
                    ),
                    child: Column(
                      mainAxisAlignment: MainAxisAlignment.center,
                      children: [
                        IconBadge(icon: item.$2, color: item.$3, size: 36),
                        const SizedBox(height: 6),
                        Text(
                          item.$1,
                          style: TextStyle(
                            fontSize: 12,
                            fontWeight: FontWeight.w600,
                            color: GlassColors.ink(context),
                          ),
                        ),
                      ],
                    ),
                  ),
                ),
            ],
          ),
        ],
      ),
    );
  }
}

class _TodayCourseTile extends StatelessWidget {
  final JwCourse course;

  const _TodayCourseTile({required this.course});

  @override
  Widget build(BuildContext context) {
    final start = ClassTimes.startTime(course.startPeriod) ?? '';
    final end = ClassTimes.endTime(course.endPeriod) ?? '';
    final color =
        GlassColors.coursePalette[course.name.hashCode.abs() %
            GlassColors.coursePalette.length];

    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 10),
      decoration: BoxDecoration(
        color: color.withValues(alpha: 0.12),
        borderRadius: BorderRadius.circular(16),
        border: Border(left: BorderSide(color: color, width: 4)),
      ),
      child: Row(
        children: [
          SizedBox(
            width: 58,
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  start,
                  style: TextStyle(
                    fontSize: 13,
                    fontWeight: FontWeight.w700,
                    color: GlassColors.ink(context),
                  ),
                ),
                Text(
                  end,
                  style: TextStyle(
                    fontSize: 11,
                    color: GlassColors.muted(context),
                  ),
                ),
              ],
            ),
          ),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  course.name,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: TextStyle(
                    fontSize: 14,
                    fontWeight: FontWeight.w700,
                    color: GlassColors.ink(context),
                  ),
                ),
                const SizedBox(height: 2),
                Text(
                  [
                    '第${course.startPeriod}-${course.endPeriod}节',
                    if (course.room.isNotEmpty) course.room,
                    if (course.teacher.isNotEmpty) course.teacher,
                  ].join(' · '),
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
        ],
      ),
    );
  }
}

class _TodayExamTile extends StatelessWidget {
  final JwExam exam;

  const _TodayExamTile({required this.exam});

  @override
  Widget build(BuildContext context) {
    const accent = Color(0xFFD93848);
    final timeStr = exam.startClock.isNotEmpty && exam.endClock.isNotEmpty
        ? '${exam.startClock}-${exam.endClock}'
        : (exam.startClock.isNotEmpty ? exam.startClock : '时间待定');
    final roomText = [
      exam.campus,
      exam.location,
      if (exam.seatNo.isNotEmpty) '座${exam.seatNo}',
    ].where((e) => e.isNotEmpty).join(' · ');

    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 8),
      decoration: BoxDecoration(
        color: accent.withValues(alpha: 0.10),
        borderRadius: BorderRadius.circular(14),
        border: Border.all(color: accent.withValues(alpha: 0.28)),
      ),
      child: Row(
        children: [
          Container(
            width: 3.5,
            height: 36,
            decoration: BoxDecoration(
              color: accent,
              borderRadius: BorderRadius.circular(2),
            ),
          ),
          const SizedBox(width: 10),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: [
                    Container(
                      padding: const EdgeInsets.symmetric(
                        horizontal: 5,
                        vertical: 1,
                      ),
                      decoration: BoxDecoration(
                        color: accent,
                        borderRadius: BorderRadius.circular(5),
                      ),
                      child: const Text(
                        '考试',
                        style: TextStyle(
                          fontSize: 10,
                          color: Colors.white,
                          fontWeight: FontWeight.w800,
                        ),
                      ),
                    ),
                    const SizedBox(width: 6),
                    Expanded(
                      child: Text(
                        exam.courseName,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: TextStyle(
                          fontSize: 14,
                          fontWeight: FontWeight.w700,
                          color: GlassColors.ink(context),
                        ),
                      ),
                    ),
                  ],
                ),
                const SizedBox(height: 2),
                Text(
                  [timeStr, if (roomText.isNotEmpty) roomText].join(' · '),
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
        ],
      ),
    );
  }
}

class _InsightBadge extends StatelessWidget {
  final String text;
  final Color color;

  const _InsightBadge({required this.text, required this.color});

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 9, vertical: 3),
      decoration: BoxDecoration(
        color: color.withValues(alpha: 0.10),
        borderRadius: BorderRadius.circular(50),
        border: Border.all(color: color.withValues(alpha: 0.18)),
      ),
      child: Text(
        text,
        style: TextStyle(
          fontSize: 11,
          fontWeight: FontWeight.w600,
          color: color,
        ),
      ),
    );
  }
}

class _SeasonalCapsule extends StatelessWidget {
  final String label;
  final Color color;
  final VoidCallback onTap;

  const _SeasonalCapsule({
    required this.label,
    required this.color,
    required this.onTap,
  });

  @override
  Widget build(BuildContext context) {
    return GestureDetector(
      onTap: onTap,
      child: Container(
        padding: const EdgeInsets.symmetric(horizontal: 9, vertical: 4),
        decoration: BoxDecoration(
          color: color.withValues(alpha: 0.10),
          borderRadius: BorderRadius.circular(50),
          border: Border.all(color: color.withValues(alpha: 0.26)),
        ),
        child: Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            Icon(Icons.auto_awesome_rounded, size: 12, color: color),
            const SizedBox(width: 3),
            Text(
              label,
              style: TextStyle(
                fontSize: 11,
                fontWeight: FontWeight.w700,
                color: color,
              ),
            ),
          ],
        ),
      ),
    );
  }
}

class _InsightDialogSection extends StatelessWidget {
  final String title;
  final String body;

  const _InsightDialogSection({required this.title, required this.body});

  @override
  Widget build(BuildContext context) {
    final primary = Theme.of(context).colorScheme.primary;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(
          title,
          style: TextStyle(
            fontSize: 13,
            fontWeight: FontWeight.w700,
            color: primary,
          ),
        ),
        const SizedBox(height: 4),
        Text(
          body,
          style: TextStyle(
            fontSize: 12.5,
            height: 1.5,
            color: GlassColors.ink(context),
          ),
        ),
      ],
    );
  }
}

class _AlertBanner extends StatelessWidget {
  final Color color;
  final IconData icon;
  final String text;
  final String actionLabel;
  final VoidCallback onAction;

  const _AlertBanner({
    required this.color,
    required this.icon,
    required this.text,
    required this.actionLabel,
    required this.onAction,
  });

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
      decoration: BoxDecoration(
        color: color.withValues(alpha: 0.14),
        borderRadius: BorderRadius.circular(16),
        border: Border.all(color: color.withValues(alpha: 0.35)),
      ),
      child: Row(
        children: [
          Icon(icon, color: color, size: 18),
          const SizedBox(width: 8),
          Expanded(
            child: Text(
              text,
              style: TextStyle(fontSize: 12.5, color: GlassColors.ink(context)),
            ),
          ),
          TextButton(
            onPressed: onAction,
            child: Text(
              actionLabel,
              style: TextStyle(color: color, fontWeight: FontWeight.w700),
            ),
          ),
        ],
      ),
    );
  }
}
