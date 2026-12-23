import 'package:flutter/material.dart';

import '../../app_state.dart';
import '../theme/glass_theme.dart';

/// 更多页：学习与教务 / 校园生活宫格 + 账号、外观、扩展与关于分组。
///
/// 保持全部既有功能入口，仅把原先超长单列拆成「宫格 + 分组卡片」，
/// 仍统一复用液态玻璃 [GlassCard] 与 [IconBadge]，不引入新的视觉语言。
class MoreScreen extends StatelessWidget {
  final CampusAppState appState;
  final VoidCallback onOpenCasLogin;
  final VoidCallback onOpenJwLogin;
  final VoidCallback onOpenVpnLogin;
  final VoidCallback onOpenPortal;
  final VoidCallback onOpenEhall;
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
  final VoidCallback onOpenAutoLogin;
  final VoidCallback onOpenRuntimeConfig;
  final VoidCallback onOpenAbout;
  final VoidCallback onSync;
  final VoidCallback onOpenParcel;
  final VoidCallback onOpenAiSettings;
  final VoidCallback onOpenCampusCard;

  const MoreScreen({
    super.key,
    required this.appState,
    required this.onOpenCasLogin,
    required this.onOpenJwLogin,
    required this.onOpenVpnLogin,
    required this.onOpenPortal,
    required this.onOpenEhall,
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
    required this.onOpenAutoLogin,
    required this.onOpenRuntimeConfig,
    required this.onOpenAbout,
    required this.onSync,
    required this.onOpenParcel,
    required this.onOpenAiSettings,
    required this.onOpenCampusCard,
  });

  @override
  Widget build(BuildContext context) {
    final studyItems = <_GridEntry>[
      _GridEntry(
        Icons.menu_book_rounded,
        const Color(0xFF3B82F6),
        '学习通',
        onOpenChaoxing,
      ),
      _GridEntry(
        Icons.ondemand_video_rounded,
        const Color(0xFF10B981),
        '智慧树',
        onOpenZhihuishu,
      ),
      _GridEntry(
        Icons.bar_chart_rounded,
        const Color(0xFF8B5CF6),
        '成绩查询',
        onOpenGrades,
      ),
      _GridEntry(
        Icons.event_note_rounded,
        const Color(0xFFEC4899),
        '考试安排',
        onOpenExams,
      ),
      _GridEntry(
        Icons.meeting_room_outlined,
        const Color(0xFF3B82F6),
        '空闲教室',
        onOpenClassrooms,
      ),
      _GridEntry(
        Icons.campaign_outlined,
        const Color(0xFFF97316),
        '通知公告',
        onOpenNotices,
      ),
      _GridEntry(
        Icons.library_books_rounded,
        const Color(0xFF8B5CF6),
        '图书馆',
        onOpenLibrary,
      ),
      _GridEntry(
        Icons.public_rounded,
        const Color(0xFF0EA5E9),
        '办事大厅',
        onOpenEhall,
      ),
    ];

    final lifeItems = <_GridEntry>[
      _GridEntry(
        Icons.local_shipping_rounded,
        const Color(0xFF0EA5E9),
        '快递取件',
        onOpenParcel,
      ),
      _GridEntry(
        Icons.bolt_rounded,
        const Color(0xFFF59E0B),
        '电费查询',
        onOpenElectricity,
      ),
      _GridEntry(
        Icons.credit_card_rounded,
        const Color(0xFF0D9488),
        '校园卡',
        onOpenCampusCard,
      ),
      _GridEntry(
        Icons.local_laundry_service_rounded,
        const Color(0xFF6366F1),
        'U净洗衣',
        onOpenUjing,
      ),
      _GridEntry(
        Icons.water_drop_outlined,
        const Color(0xFF0EA5E9),
        '慧生活798',
        onOpenHuiLife,
      ),
      _GridEntry(
        Icons.directions_run_rounded,
        const Color(0xFFEC4899),
        '校园跑',
        () => _showInfoDialog(
          context,
          '校园跑',
          'iOS 版暂未接入校园跑进度，Android 版已支持本地打卡与目标跟踪。',
        ),
      ),
    ];

    return SingleChildScrollView(
      padding: const EdgeInsets.fromLTRB(
        16,
        12,
        16,
        LiquidGlassBottomBar.contentBottomInset,
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
        Text(
          '更多',
          style: TextStyle(
            fontSize: 22,
            fontWeight: FontWeight.w800,
            color: GlassColors.ink(context),
          ),
        ),
        const SizedBox(height: 2),
        Text(
          '学习与教务 · 校园生活 · 账号与设置',
          style: TextStyle(fontSize: 12, color: GlassColors.muted(context)),
        ),
        const SizedBox(height: 14),
        _sectionTitle(context, '学习与教务'),
        const SizedBox(height: 8),
        _gridCard(context, studyItems, 4),
        const SizedBox(height: 14),
        _sectionTitle(context, '校园生活'),
        const SizedBox(height: 8),
        _gridCard(context, lifeItems, 3),
        const SizedBox(height: 14),
        _sectionTitle(context, '账号与校外访问'),
        const SizedBox(height: 8),
        GlassCard(
          padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 4),
          child: Column(
            children: [
              _MenuRow(
                icon: Icons.verified_user_outlined,
                color: GlassColors.primary,
                title: '统一身份认证',
                subtitle: appState.hasCasMaster
                    ? '已登录（CASTGC 已加密保存至 Keychain）'
                    : '未登录 · 点击登录一次全站共用',
                onTap: onOpenCasLogin,
              ),
              const Divider(height: 1),
              _MenuRow(
                icon: Icons.school_outlined,
                color: const Color(0xFF3B82F6),
                title: '教务系统直连登录（校内）',
                subtitle: appState.hasJwSession
                    ? '已建立教务会话'
                    : '校内网环境可直接授权教务',
                onTap: onOpenJwLogin,
              ),
              const Divider(height: 1),
              _MenuRow(
                icon: Icons.vpn_lock_rounded,
                color: const Color(0xFF8B5CF6),
                title: '零信任 WebVPN 门户（校外）',
                subtitle: appState.hasProxySession
                    ? '代理会话已就绪 · 校外免 VPN 可同步教务'
                    : '校外同步：先认证并在门户打开一次“新教务管理系统”',
                onTap: appState.hasVpnSession ? onOpenPortal : onOpenVpnLogin,
                trailing: TextButton(
                  onPressed: onOpenPortal,
                  child: const Text('开门户'),
                ),
              ),
              const Divider(height: 1),
              _MenuRow(
                icon: Icons.vpn_key_rounded,
                color: const Color(0xFF8B5CF6),
                title: 'aTrust 隧道',
                subtitle: '需要完整内网（非 WebVPN）时使用 · iOS 以 WebVPN 门户为主',
                onTap: () => _showInfoDialog(
                  context,
                  'aTrust 隧道',
                  'iOS 版通过零信任 WebVPN 门户访问校内资源；如需完整内网，请在 App Store 安装 aTrust 并完成登录。',
                ),
              ),
              const Divider(height: 1),
              _MenuRow(
                icon: Icons.key_rounded,
                color: const Color(0xFF0EA5E9),
                title: '自动登录（可选）',
                subtitle: appState.autoLoginEnabled
                    ? '已开启（${appState.autoLoginUsername}） · 会话保活'
                    : '默认关闭，不保存账号密码 · 可用于校外保活',
                onTap: onOpenAutoLogin,
              ),
              const Divider(height: 1),
              _MenuRow(
                icon: Icons.sync_rounded,
                color: const Color(0xFF0D9488),
                title: '立即同步教务数据',
                subtitle: appState.syncingJw
                    ? '正在同步课表、成绩与考试…'
                    : '当前缓存：${appState.courses.length} 课程 · ${appState.grades.length} 成绩',
                onTap: onSync,
              ),
            ],
          ),
        ),
        const SizedBox(height: 14),
        _sectionTitle(context, '外观与提醒'),
        const SizedBox(height: 8),
        GlassCard(
          padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 4),
          child: Column(
            children: [
              _MenuRow(
                icon: Icons.blur_on_rounded,
                color: const Color(0xFF3B82F6),
                title: '液态玻璃画质档位',
                subtitle: 'iOS 版自适应液态玻璃与降级策略，无需手动切换',
                onTap: () => _showInfoDialog(
                  context,
                  '液态玻璃画质',
                  'iOS 版会根据设备性能自动启用可用的模糊 / 折射效果，不支持时自动降级为静态玻璃，无需手动选择画质档位。',
                ),
              ),
              const Divider(height: 1),
              _MenuRow(
                icon: Icons.celebration_rounded,
                color: GlassColors.christmasBerry,
                title: '节日限定主题开关（圣诞 / 农历新年）',
                subtitle: '仅在特定日期开放；关闭后立即恢复常规主题与天气背景',
                onTap: () => appState.updateSeasonalThemeEnabled(
                  !appState.seasonalThemeEnabled,
                ),
                trailing: Switch(
                  value: appState.seasonalThemeEnabled,
                  onChanged: (value) =>
                      appState.updateSeasonalThemeEnabled(value),
                ),
              ),
              const Divider(height: 1),
              _MenuRow(
                icon: Icons.notifications_active_outlined,
                color: GlassColors.primary,
                title: '通知与实况胶囊',
                subtitle: '课程 / 出分 / 取件提醒走系统通知；实况胶囊仅 Android 支持',
                onTap: () => _showInfoDialog(
                  context,
                  '通知与实况胶囊',
                  'iOS 版通过系统通知发送课程、出分与取件提醒；实况胶囊 / 流体云 / 超级岛属于 Android 平台能力，iOS 不提供对应入口。',
                ),
              ),
            ],
          ),
        ),
        const SizedBox(height: 14),
        _sectionTitle(context, '扩展与关于'),
        const SizedBox(height: 8),
        GlassCard(
          padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 4),
          child: Column(
            children: [
              _MenuRow(
                icon: Icons.auto_awesome_rounded,
                color: const Color(0xFF8B5CF6),
                title: 'API 密钥与外部增强（AI 识别 · 快递查单）',
                subtitle: '可选免费 BYOK：AI 识别 + 快递鸟 / 阿里云查单 API，密钥存 Keychain',
                onTap: onOpenAiSettings,
                trailing: Text(
                  appState.aiReady || appState.parcelApiReady ? '已启用' : '去配置',
                  style: TextStyle(
                    fontSize: 11.5,
                    color: GlassColors.muted(context),
                  ),
                ),
              ),
              const Divider(height: 1),
              _MenuRow(
                icon: Icons.tune_rounded,
                color: const Color(0xFFF59E0B),
                title: '高级配置（电费 / 798 设备盐）',
                subtitle: '支持扫码导入与一次性安全配置码',
                onTap: onOpenRuntimeConfig,
              ),
              const Divider(height: 1),
              _MenuRow(
                icon: Icons.privacy_tip_outlined,
                color: const Color(0xFF64748B),
                title: '隐私说明',
                subtitle: '凭据如何保存在本机',
                onTap: () => _showPrivacyDialog(context),
              ),
              const Divider(height: 1),
              _MenuRow(
                icon: Icons.info_outline_rounded,
                color: GlassColors.primary,
                title: '关于 冻小梨（iOS 自签版）',
                subtitle:
                    'v${CampusAppState.appVersion} · 纯本地校园聚合',
                onTap: onOpenAbout,
              ),
            ],
          ),
        ),
        const SizedBox(height: 14),
        GlassCard(
          padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 4),
          child: _MenuRow(
            icon: Icons.logout_rounded,
            color: GlassColors.danger,
            title: '退出登录并清空本地数据',
            subtitle: '清除 Keychain 凭据、自动登录密码、WKWebView Cookie 与缓存',
            onTap: () => _confirmLogout(context),
          ),
        ),
        ],
      ),
    );
  }

  Widget _sectionTitle(BuildContext context, String title) {
    return Text(
      title,
      style: TextStyle(
        fontSize: 13.5,
        fontWeight: FontWeight.w700,
        color: GlassColors.muted(context),
        letterSpacing: 0.2,
      ),
    );
  }

  Widget _gridCard(BuildContext context, List<_GridEntry> items, int columns) {
    return GlassCard(
      padding: const EdgeInsets.symmetric(horizontal: 4, vertical: 6),
      child: GridView.count(
        shrinkWrap: true,
        physics: const NeverScrollableScrollPhysics(),
        crossAxisCount: columns,
        mainAxisSpacing: 2,
        crossAxisSpacing: 2,
        childAspectRatio: columns >= 4 ? 0.82 : 1.0,
        children: [
          for (final item in items)
            InkWell(
              borderRadius: BorderRadius.circular(16),
              onTap: item.onTap,
              child: Column(
                mainAxisAlignment: MainAxisAlignment.center,
                children: [
                  IconBadge(icon: item.icon, color: item.color, size: 40),
                  const SizedBox(height: 6),
                  Padding(
                    padding: const EdgeInsets.symmetric(horizontal: 2),
                    child: Text(
                      item.title,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: TextStyle(
                        fontSize: 11.5,
                        fontWeight: FontWeight.w600,
                        color: GlassColors.ink(context),
                      ),
                    ),
                  ),
                ],
              ),
            ),
        ],
      ),
    );
  }

  Future<void> _showInfoDialog(
    BuildContext context,
    String title,
    String content,
  ) {
    return showDialog<void>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: Text(title),
        content: Text(content),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(ctx).pop(),
            child: const Text('知道了'),
          ),
        ],
      ),
    );
  }

  Future<void> _showPrivacyDialog(BuildContext context) {
    return showDialog<void>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('隐私说明'),
        content: const Text(
          '所有凭据仅保存在本机：\n'
          '• 教务会话 Cookie 与自动登录密码存 iOS Keychain；\n'
          '• AI API Key、快递鸟 AppKey、阿里云 AppCode 存 iOS Keychain；\n'
          '• 快递短信 / 通知内容只在本机解析与保存，不上传；\n'
          '• 查单请求只直连你选择的快递鸟 / 阿里云接口或公开网页；\n'
          '• 天气接口只发送设备定位或校区坐标；\n'
          '• App 不内置任何公共 API Key，也不收集账号密码。',
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(ctx).pop(),
            child: const Text('知道了'),
          ),
        ],
      ),
    );
  }

  Future<void> _confirmLogout(BuildContext context) async {
    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('确认退出并清空数据？'),
        content: const Text('将删除本机 Keychain 中的全部会话 Cookie、已保存自动登录密码以及本地缓存。'),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(ctx).pop(false),
            child: const Text('取消'),
          ),
          FilledButton(
            style: FilledButton.styleFrom(backgroundColor: GlassColors.danger),
            onPressed: () => Navigator.of(ctx).pop(true),
            child: const Text('清空退出'),
          ),
        ],
      ),
    );
    if (ok == true) {
      await appState.logoutAndClearAll();
      if (context.mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(const SnackBar(content: Text('已清空本机凭据与缓存')));
      }
    }
  }
}

class _GridEntry {
  final IconData icon;
  final Color color;
  final String title;
  final VoidCallback onTap;

  const _GridEntry(this.icon, this.color, this.title, this.onTap);
}

class _MenuRow extends StatelessWidget {
  final IconData icon;
  final Color color;
  final String title;
  final String? subtitle;
  final VoidCallback onTap;
  final Widget? trailing;

  const _MenuRow({
    required this.icon,
    required this.color,
    required this.title,
    this.subtitle,
    required this.onTap,
    this.trailing,
  });

  @override
  Widget build(BuildContext context) {
    return ListTile(
      contentPadding: EdgeInsets.zero,
      leading: IconBadge(icon: icon, color: color, size: 38),
      title: Text(
        title,
        style: const TextStyle(fontSize: 14.5, fontWeight: FontWeight.w600),
      ),
      subtitle: subtitle != null
          ? Text(
              subtitle!,
              style: TextStyle(fontSize: 12, color: GlassColors.muted(context)),
            )
          : null,
      trailing: trailing ?? const Icon(Icons.chevron_right_rounded),
      onTap: onTap,
    );
  }
}
