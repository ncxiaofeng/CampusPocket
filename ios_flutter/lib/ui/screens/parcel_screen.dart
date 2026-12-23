import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:url_launcher/url_launcher.dart';

import '../../app_state.dart';
import '../../data/parcel/parcel_models.dart';
import '../../data/parcel/parcel_station_grouper.dart';
import '../theme/glass_theme.dart';
import 'ai_settings_screen.dart';
import 'parcel_identity_code_screen.dart';
import 'parcel_web_query_screen.dart';

/// 快递聚合页：万能查单 / 添码、剪贴板识别、按驿站聚合待取、在途折叠、
/// 快递100 H5 兜底与快递设置（尾号 / 驿站别名 / 拼多多模式 / iOS 快捷指令指引）。
class ParcelScreen extends StatefulWidget {
  final CampusAppState appState;

  const ParcelScreen({super.key, required this.appState});

  @override
  State<ParcelScreen> createState() => _ParcelScreenState();
}

class _ParcelScreenState extends State<ParcelScreen> {
  final TextEditingController _inputCtrl = TextEditingController();
  bool _busy = false;
  bool _inTransitExpanded = false;
  String? _message;

  CampusAppState get app => widget.appState;

  @override
  void dispose() {
    _inputCtrl.dispose();
    super.dispose();
  }

  Future<void> _submit() async {
    final text = _inputCtrl.text.trim();
    if (text.isEmpty) {
      setState(() => _message = '请先输入快递单号或粘贴取件短信');
      return;
    }
    if (_busy) return;
    setState(() {
      _busy = true;
      _message = null;
    });
    try {
      final record = await app.addParcelTracking(text);
      if (!mounted) return;
      if (record == null) {
        setState(() => _message = '未识别到取件信息或有效单号');
      } else if (record.pickupCode?.isNotEmpty == true) {
        setState(() => _message = '已识别取件码 ${record.pickupCode}');
      } else {
        setState(() => _message = '已添加运单 ${record.trackingNo ?? ''}');
      }
      _inputCtrl.clear();
    } catch (e) {
      if (mounted) setState(() => _message = '识别失败：$e');
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _pasteClipboard() async {
    try {
      final data = await Clipboard.getData(Clipboard.kTextPlain);
      final text = data?.text?.trim() ?? '';
      if (text.isEmpty) {
        setState(() => _message = '剪贴板里没有文本');
        return;
      }
      _inputCtrl.text = text;
      await _submit();
    } catch (e) {
      setState(() => _message = '读取剪贴板失败：$e');
    }
  }

  Future<void> _refreshAll() async {
    if (_busy) return;
    setState(() {
      _busy = true;
      _message = null;
    });
    try {
      final count = await app.refreshParcels(force: true);
      if (mounted) {
        setState(() => _message = count > 0
            ? '已刷新 $count 条物流轨迹'
            : '暂无新的物流轨迹：可用「网页查单」查看百度快递 / 快递 100 真实页面并一键回填，或点「查单 API」配置快递鸟 / 阿里云');
      }
    } catch (e) {
      if (mounted) setState(() => _message = '刷新失败：$e');
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _syncOne(ParcelRecord record) async {
    if (_busy) return;
    setState(() {
      _busy = true;
      _message = null;
    });
    try {
      final updated = await app.syncParcel(record.id);
      if (mounted) {
        setState(() => _message = updated != null
            ? '已刷新物流轨迹'
            : '查单失败：可点「网页查单」提取轨迹，或点右侧「查单 API」配置快递鸟 / 阿里云');
      }
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _openFallback(ParcelRecord record) async {
    await Navigator.of(context).push(
      MaterialPageRoute<void>(
        builder: (_) => ParcelWebQueryScreen(appState: app, record: record),
      ),
    );
  }

  Future<void> _openIdentity(String? provider) async {
    await Navigator.of(context).push(
      MaterialPageRoute<void>(
        builder: (_) => ParcelIdentityCodeScreen(
          appState: app,
          focusProvider: provider,
        ),
      ),
    );
  }

  Future<void> _openSettings() async {
    await showModalBottomSheet<void>(
      context: context,
      isScrollControlled: true,
      backgroundColor: Colors.transparent,
      builder: (_) => _ParcelSettingsSheet(appState: app),
    );
    if (mounted) setState(() {});
  }

  Future<void> _editPickupCode(ParcelRecord record) async {
    final controller = TextEditingController(text: record.pickupCode ?? '');
    final code = await showDialog<String>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('补填取件码'),
        content: TextField(
          controller: controller,
          autofocus: true,
          decoration: const InputDecoration(
            labelText: '取件码',
            hintText: '如 1-2-304',
            border: OutlineInputBorder(),
          ),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(ctx).pop(),
            child: const Text('取消'),
          ),
          FilledButton(
            onPressed: () => Navigator.of(ctx).pop(controller.text),
            child: const Text('保存'),
          ),
        ],
      ),
    );
    controller.dispose();
    if (code == null || code.trim().isEmpty) return;
    await app.setParcelPickupCode(record.id, code);
    if (mounted) setState(() => _message = '已补填取件码 ${code.trim()}');
  }

  Future<void> _deleteRecord(ParcelRecord record) async {
    await app.deleteParcel(record.id);
    if (mounted) setState(() => _message = '已删除');
  }

  @override
  Widget build(BuildContext context) {
    return CampusBackdrop(
      weatherCode: app.weather?.now?.weatherCode,
      child: Scaffold(
        backgroundColor: Colors.transparent,
        appBar: AppBar(
          backgroundColor: Colors.transparent,
          elevation: 0,
          scrolledUnderElevation: 0,
          title: const Text('快递取件'),
          actions: [
            IconButton(
              tooltip: '快递设置',
              onPressed: _openSettings,
              icon: const Icon(Icons.tune_rounded),
            ),
          ],
        ),
        body: ListenableBuilder(
          listenable: app,
          builder: (context, _) {
            final pending = app.parcelRepository.pendingPickup;
            final groups = ParcelStationGrouper.group(pending);
            final inTransit = app.parcelRepository.inTransit;
            final pickedUp = app.parcelRepository.pickedUp;
            return RefreshIndicator(
              onRefresh: _refreshAll,
              child: ListView(
                padding: EdgeInsets.fromLTRB(
                  16,
                  8,
                  16,
                  LiquidGlassBottomBar.contentBottomInset,
                ),
                children: [
                  _buildIntro(context),
                  const SizedBox(height: 12),
                  _buildInputCard(context),
                  if (_message != null) ...[
                    const SizedBox(height: 10),
                    _buildMessage(context),
                  ],
                  const SizedBox(height: 14),
                  _buildSectionHeader(
                    context,
                    '待取包裹',
                    '${pending.length} 件 · ${groups.length} 个驿站',
                  ),
                  const SizedBox(height: 8),
                  if (groups.isEmpty)
                    _buildEmpty(context, '暂无待取包裹，粘贴取件短信或通过 iOS 快捷指令导入')
                  else
                    for (final group in groups) ...[
                      _buildStationGroup(context, group),
                      const SizedBox(height: 10),
                    ],
                  const SizedBox(height: 8),
                  _buildSectionHeader(
                    context,
                    '在途 / 派送',
                    '${inTransit.length} 件',
                    trailing: Row(
                      mainAxisSize: MainAxisSize.min,
                      children: [
                        TextButton(
                          onPressed: _busy ? null : _refreshAll,
                          child: const Text('全部刷新'),
                        ),
                        IconButton(
                          tooltip: _inTransitExpanded ? '折叠在途列表' : '展开在途列表',
                          onPressed: () => setState(
                            () => _inTransitExpanded = !_inTransitExpanded,
                          ),
                          icon: Icon(
                            _inTransitExpanded
                                ? Icons.expand_less_rounded
                                : Icons.expand_more_rounded,
                          ),
                        ),
                      ],
                    ),
                  ),
                  const SizedBox(height: 8),
                  if (inTransit.isEmpty)
                    _buildEmpty(context, '暂无在途包裹。手动添加单号后会自动查单同步轨迹。')
                  else if (!_inTransitExpanded)
                    _buildEmpty(
                      context,
                      '已折叠 ${inTransit.length} 件在途 / 派送包裹，点击标题右侧箭头展开。',
                    )
                  else
                    for (final record in inTransit) ...[
                      _buildTransitCard(context, record),
                      const SizedBox(height: 10),
                    ],
                  if (pickedUp.isNotEmpty) ...[
                    const SizedBox(height: 8),
                    _buildSectionHeader(
                      context,
                      '已取归档',
                      '${pickedUp.length} 件',
                      trailing: TextButton(
                        onPressed: () => app.clearPickedUpParcels(),
                        child: const Text('清空'),
                      ),
                    ),
                    const SizedBox(height: 8),
                    for (final record in pickedUp) ...[
                      _buildPickedUpCard(context, record),
                      const SizedBox(height: 8),
                    ],
                  ],
                ],
              ),
            );
          },
        ),
      ),
    );
  }

  Widget _buildIntro(BuildContext context) {
    final pending = app.parcelRepository.pendingPickup;
    final summary = ParcelStationGrouper.reminderSummary(pending);
    return Row(
      children: [
        Expanded(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                summary ?? '按驿站聚合 · 短信 / 通知 / 剪贴板 / 快捷指令 多通道抓码',
                style: TextStyle(
                  fontSize: 12.5,
                  color: GlassColors.muted(context),
                ),
              ),
            ],
          ),
        ),
        IconButton(
          tooltip: '出示身份码',
          onPressed: () => _openIdentity(null),
          icon: const Icon(Icons.qr_code_2_rounded),
        ),
      ],
    );
  }

  Widget _buildInputCard(BuildContext context) {
    return GlassCard(
      padding: const EdgeInsets.all(14),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          TextField(
            controller: _inputCtrl,
            minLines: 2,
            maxLines: 5,
            decoration: InputDecoration(
              hintText: '粘贴取件短信、输入快递单号，或直接识别剪贴板',
              filled: true,
              fillColor: Colors.white.withValues(alpha: 0.10),
              border: OutlineInputBorder(
                borderRadius: BorderRadius.circular(14),
              ),
            ),
          ),
          const SizedBox(height: 10),
          Wrap(
            spacing: 8,
            runSpacing: 8,
            children: [
              FilledButton.icon(
                onPressed: _busy ? null : _submit,
                icon: Icon(
                  _busy ? Icons.hourglass_top_rounded : Icons.search_rounded,
                  size: 18,
                ),
                label: Text(_busy ? '处理中' : '识别 / 添加'),
              ),
              OutlinedButton.icon(
                onPressed: _busy ? null : _pasteClipboard,
                icon: const Icon(Icons.content_paste_go_rounded, size: 18),
                label: const Text('识别剪贴板'),
              ),
              OutlinedButton.icon(
                onPressed: () => _openIdentity(null),
                icon: const Icon(Icons.qr_code_2_rounded, size: 18),
                label: const Text('亮码取件'),
              ),
              OutlinedButton.icon(
                onPressed: _openSettings,
                icon: const Icon(Icons.settings_outlined, size: 18),
                label: const Text('快递设置'),
              ),
            ],
          ),
        ],
      ),
    );
  }

  Widget _buildMessage(BuildContext context) {
    return Container(
      width: double.infinity,
      padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
      decoration: BoxDecoration(
        color: GlassColors.primary.withValues(alpha: 0.10),
        borderRadius: BorderRadius.circular(12),
      ),
      child: Row(
        children: [
          Expanded(
            child: Text(
              _message!,
              style: TextStyle(fontSize: 12.5, color: GlassColors.ink(context)),
            ),
          ),
          if (_message!.contains('查单') || _message!.contains('轨迹'))
            TextButton(
              onPressed: _openApiSettings,
              child: const Text('查单 API'),
            ),
        ],
      ),
    );
  }

  Future<void> _openApiSettings() async {
    await Navigator.of(context).push(
      MaterialPageRoute<void>(
        builder: (_) => AiSettingsScreen(
          appState: app,
          initialSection: AiSettingsSection.parcelApi,
        ),
      ),
    );
  }

  Widget _buildSectionHeader(
    BuildContext context,
    String title,
    String subtitle, {
    Widget? trailing,
  }) {
    return Row(
      children: [
        Text(
          title,
          style: TextStyle(
            fontSize: 16,
            fontWeight: FontWeight.w800,
            color: GlassColors.ink(context),
          ),
        ),
        const SizedBox(width: 8),
        Expanded(
          child: Text(
            subtitle,
            style: TextStyle(fontSize: 11.5, color: GlassColors.muted(context)),
          ),
        ),
        if (trailing != null) trailing,
      ],
    );
  }

  Widget _buildEmpty(BuildContext context, String text) {
    return GlassCard(
      padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 18),
      child: Text(
        text,
        style: TextStyle(fontSize: 12.5, color: GlassColors.muted(context)),
      ),
    );
  }

  Widget _buildStationGroup(
    BuildContext context,
    ParcelStationGroup group,
  ) {
    final provider = ParcelStationGrouper.identityProviderForGroup(group);
    final identityLabel = provider == ParcelStationGrouper.providerTaobao
        ? '出示身份码 · 淘宝 / 菜鸟码'
        : provider == ParcelStationGrouper.providerPdd
            ? '出示身份码 · 多多码'
            : '出示身份码 · 双码页';
    return GlassCard(
      padding: const EdgeInsets.all(14),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              IconBadge(
                icon: Icons.local_shipping_rounded,
                color: GlassColors.primary,
                size: 34,
              ),
              const SizedBox(width: 10),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      group.displayName,
                      style: TextStyle(
                        fontSize: 14.5,
                        fontWeight: FontWeight.w700,
                        color: GlassColors.ink(context),
                      ),
                      maxLines: 2,
                      overflow: TextOverflow.ellipsis,
                    ),
                    Text(
                      '待取 ${group.count} 件',
                      style: TextStyle(
                        fontSize: 11.5,
                        color: GlassColors.muted(context),
                      ),
                    ),
                  ],
                ),
              ),
            ],
          ),
          const SizedBox(height: 10),
          for (final record in group.records) ...[
            _buildPendingRow(context, record),
            if (record != group.records.last) const Divider(height: 18),
          ],
          const SizedBox(height: 12),
          Row(
            children: [
              Expanded(
                child: OutlinedButton.icon(
                  onPressed: () async {
                    final count =
                        await app.markStationParcelsPickedUp(group.displayName);
                    if (mounted) {
                      setState(() => _message = count > 0
                          ? '已核销本站 $count 件'
                          : '该驿站没有待取包裹');
                    }
                  },
                  icon: const Icon(Icons.done_all_rounded, size: 18),
                  label: const Text('整站核销'),
                ),
              ),
              const SizedBox(width: 8),
              Expanded(
                child: FilledButton.icon(
                  onPressed: () => _openIdentity(provider),
                  icon: const Icon(Icons.qr_code_2_rounded, size: 18),
                  label: Text(identityLabel, overflow: TextOverflow.ellipsis),
                ),
              ),
            ],
          ),
        ],
      ),
    );
  }

  Widget _buildPendingRow(BuildContext context, ParcelRecord record) {
    final code = record.pickupCode?.trim() ?? '';
    return Row(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Expanded(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                code.isEmpty ? '取件码待补' : code,
                style: TextStyle(
                  fontSize: 26,
                  height: 1.1,
                  fontWeight: FontWeight.w900,
                  letterSpacing: 1.2,
                  color: GlassColors.ink(context),
                ),
              ),
              const SizedBox(height: 6),
              Wrap(
                spacing: 6,
                runSpacing: 4,
                children: [
                  _tag(context, record.platform.displayName,
                      _platformColor(record.platform)),
                  if (record.carrierCode?.trim().isNotEmpty == true)
                    _tag(context, _carrierName(record.carrierCode!),
                        const Color(0xFF0EA5E9)),
                  if (record.trackingTail4?.isNotEmpty == true)
                    _tag(context, '尾号 ${record.trackingTail4}',
                        const Color(0xFF8B5CF6)),
                  if (record.phoneTail4?.isNotEmpty == true)
                    _tag(context, '手机尾号 ${record.phoneTail4}',
                        const Color(0xFFF59E0B)),
                ],
              ),
            ],
          ),
        ),
        Column(
          children: [
            TextButton(
              onPressed: () async {
                await app.markParcelPickedUp(record.id);
                if (mounted) setState(() => _message = '已核销');
              },
              child: const Text('核销'),
            ),
            if (code.isEmpty)
              TextButton(
                onPressed: () => _editPickupCode(record),
                child: const Text('补码'),
              ),
          ],
        ),
      ],
    );
  }

  Widget _buildTransitCard(BuildContext context, ParcelRecord record) {
    final carrier = record.carrierCode == null
        ? '承运商待识别'
        : _carrierName(record.carrierCode!);
    return GlassCard(
      padding: const EdgeInsets.all(14),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Expanded(
                child: Text(
                  record.trackingNo ?? '单号待补',
                  style: TextStyle(
                    fontSize: 15,
                    fontWeight: FontWeight.w800,
                    color: GlassColors.ink(context),
                  ),
                ),
              ),
              PopupMenuButton<String>(
                padding: EdgeInsets.zero,
                icon: Icon(
                  Icons.more_horiz_rounded,
                  color: GlassColors.muted(context),
                ),
                onSelected: (value) {
                  if (value == 'delete') _deleteRecord(record);
                },
                itemBuilder: (_) => const [
                  PopupMenuItem(value: 'delete', child: Text('删除')),
                ],
              ),
            ],
          ),
          const SizedBox(height: 4),
          Wrap(
            spacing: 6,
            runSpacing: 4,
            children: [
              _tag(context, carrier, const Color(0xFF0EA5E9)),
              _tag(context, _statusLabel(record.status),
                  _statusColor(record.status)),
              _tag(context, record.platform.displayName,
                  _platformColor(record.platform)),
              if (record.phoneTail4?.isNotEmpty == true)
                _tag(context, '手机尾号 ${record.phoneTail4}',
                    const Color(0xFFF59E0B)),
            ],
          ),
          const SizedBox(height: 8),
          Text(
            record.lastTrackSummary?.trim().isNotEmpty == true
                ? record.lastTrackSummary!
                : '暂无轨迹，可点刷新或网页查单（百度 / 快递 100）',
            style: TextStyle(
              fontSize: 12,
              color: GlassColors.muted(context),
            ),
          ),
          const SizedBox(height: 8),
          Wrap(
            spacing: 8,
            children: [
              OutlinedButton.icon(
                onPressed: _busy ? null : () => _syncOne(record),
                icon: const Icon(Icons.refresh_rounded, size: 16),
                label: const Text('刷新轨迹'),
              ),
              OutlinedButton.icon(
                onPressed: () => _openFallback(record),
                icon: const Icon(Icons.open_in_browser_rounded, size: 16),
                label: const Text('网页查单'),
              ),
            ],
          ),
        ],
      ),
    );
  }

  Widget _buildPickedUpCard(BuildContext context, ParcelRecord record) {
    return GlassCard(
      padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
      child: Row(
        children: [
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  record.trackingNo ?? record.pickupCode ?? '已取包裹',
                  style: TextStyle(
                    fontSize: 13,
                    fontWeight: FontWeight.w600,
                    color: GlassColors.ink(context),
                  ),
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                ),
                Text(
                  [
                    if (record.stationName?.isNotEmpty == true) record.stationName,
                    if (record.pickupCode?.isNotEmpty == true)
                      '取件码 ${record.pickupCode}',
                  ].join(' · '),
                  style: TextStyle(
                    fontSize: 11.5,
                    color: GlassColors.muted(context),
                  ),
                ),
              ],
            ),
          ),
          TextButton(
            onPressed: () => app.restoreParcel(record.id),
            child: const Text('恢复'),
          ),
          IconButton(
            tooltip: '删除',
            onPressed: () => _deleteRecord(record),
            icon: Icon(Icons.delete_outline_rounded,
                color: GlassColors.muted(context)),
          ),
        ],
      ),
    );
  }

  String _carrierName(String code) {
    final rule = app.parcelRepository.rules.carrier(code);
    if (rule == null || rule.name.trim().isEmpty) return code;
    return rule.name;
  }

  Widget _tag(BuildContext context, String text, Color color) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
      decoration: BoxDecoration(
        color: color.withValues(alpha: 0.14),
        borderRadius: BorderRadius.circular(8),
      ),
      child: Text(
        text,
        style: TextStyle(
          fontSize: 10.5,
          fontWeight: FontWeight.w600,
          color: color,
        ),
      ),
    );
  }

  static Color _platformColor(ParcelPlatform platform) {
    switch (platform) {
      case ParcelPlatform.taobaoCainiao:
        return const Color(0xFFFF6A00);
      case ParcelPlatform.pdd:
        return const Color(0xFFE02E24);
      case ParcelPlatform.jd:
        return const Color(0xFFE1251B);
      case ParcelPlatform.douyin:
        return const Color(0xFF111827);
      case ParcelPlatform.vipshop:
        return const Color(0xFFEC4899);
      case ParcelPlatform.other:
        return const Color(0xFF64748B);
    }
  }

  static Color _statusColor(ParcelStatus status) {
    switch (status) {
      case ParcelStatus.inTransit:
        return const Color(0xFF0EA5E9);
      case ParcelStatus.outForDelivery:
        return const Color(0xFFF59E0B);
      case ParcelStatus.readyForPickup:
        return const Color(0xFF10B981);
      case ParcelStatus.pickedUp:
        return const Color(0xFF64748B);
    }
  }

  static String _statusLabel(ParcelStatus status) {
    switch (status) {
      case ParcelStatus.inTransit:
        return '运输中';
      case ParcelStatus.outForDelivery:
        return '派送中';
      case ParcelStatus.readyForPickup:
        return '待取件';
      case ParcelStatus.pickedUp:
        return '已取件';
    }
  }
}

/// 快递设置：常用手机尾号、驿站别名、拼多多模式与 iOS 快捷指令 3 步指引。
class _ParcelSettingsSheet extends StatefulWidget {
  final CampusAppState appState;

  const _ParcelSettingsSheet({required this.appState});

  @override
  State<_ParcelSettingsSheet> createState() => _ParcelSettingsSheetState();
}

class _ParcelSettingsSheetState extends State<_ParcelSettingsSheet> {
  final TextEditingController _tailCtrl = TextEditingController();
  final TextEditingController _aliasCtrl = TextEditingController();
  final TextEditingController _canonicalCtrl = TextEditingController();

  CampusAppState get app => widget.appState;

  @override
  void dispose() {
    _tailCtrl.dispose();
    _aliasCtrl.dispose();
    _canonicalCtrl.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final tails = app.parcelPreferences.phoneTails;
    final aliases = app.parcelPreferences.stationAliases;
    final pddMode = app.parcelPreferences.pddOpenMode;
    final media = MediaQuery.of(context);
    return Padding(
      padding: EdgeInsets.only(bottom: media.viewInsets.bottom),
      child: DraggableScrollableSheet(
        expand: false,
        initialChildSize: 0.86,
        maxChildSize: 0.94,
        minChildSize: 0.5,
        builder: (_, controller) {
          return Container(
            decoration: BoxDecoration(
              color: Theme.of(context).colorScheme.surface,
              borderRadius: const BorderRadius.vertical(
                top: Radius.circular(28),
              ),
            ),
            child: ListView(
              controller: controller,
              padding: const EdgeInsets.fromLTRB(18, 14, 18, 28),
              children: [
                Row(
                  children: [
                    Expanded(
                      child: Text(
                        '快递设置',
                        style: TextStyle(
                          fontSize: 18,
                          fontWeight: FontWeight.w800,
                          color: GlassColors.ink(context),
                        ),
                      ),
                    ),
                    IconButton(
                      onPressed: () => Navigator.of(context).pop(),
                      icon: const Icon(Icons.close_rounded),
                    ),
                  ],
                ),
                const SizedBox(height: 6),
                ListTile(
                  dense: true,
                  contentPadding: EdgeInsets.zero,
                  leading: IconBadge(
                    icon: Icons.local_shipping_outlined,
                    color: const Color(0xFF0EA5E9),
                    size: 34,
                  ),
                  title: const Text('快递查单 API（可选）'),
                  subtitle: Text(
                    '默认用百度快递 / 快递 100 网页查单；可配置免费快递鸟或阿里云 AppCode',
                    style: TextStyle(
                      fontSize: 11.5,
                      color: GlassColors.muted(context),
                    ),
                  ),
                  trailing: const Icon(Icons.chevron_right_rounded),
                  onTap: () {
                    final navigator = Navigator.of(context);
                    navigator.pop();
                    navigator.push(
                      MaterialPageRoute<void>(
                        builder: (_) => AiSettingsScreen(
                          appState: app,
                          initialSection: AiSettingsSection.parcelApi,
                        ),
                      ),
                    );
                  },
                ),
                const SizedBox(height: 6),
                _settingTitle(context, '常用收件手机后 4 位'),
                Text(
                  '用于顺丰强制校验、中通 / 圆通 / 韵达等建议携带的手机尾号，最多 3 个。',
                  style: TextStyle(
                    fontSize: 11.5,
                    color: GlassColors.muted(context),
                  ),
                ),
                const SizedBox(height: 8),
                Wrap(
                  spacing: 6,
                  runSpacing: 6,
                  children: [
                    for (final tail in tails)
                      InputChip(
                        label: Text(tail),
                        onDeleted: () => app.removeParcelPhoneTail(tail),
                      ),
                    if (tails.isEmpty)
                      Text(
                        '尚未填写',
                        style: TextStyle(
                          fontSize: 12,
                          color: GlassColors.muted(context),
                        ),
                      ),
                  ],
                ),
                const SizedBox(height: 8),
                Row(
                  children: [
                    Expanded(
                      child: TextField(
                        controller: _tailCtrl,
                        keyboardType: TextInputType.number,
                        maxLength: 4,
                        decoration: const InputDecoration(
                          labelText: '手机尾号（4 位）',
                          border: OutlineInputBorder(),
                          counterText: '',
                        ),
                      ),
                    ),
                    const SizedBox(width: 8),
                    FilledButton(
                      onPressed: () async {
                        final result =
                            await app.addParcelPhoneTail(_tailCtrl.text);
                        if (result.isEmpty && mounted) {
                          setState(() {});
                        }
                        _tailCtrl.clear();
                        if (mounted) setState(() {});
                      },
                      child: const Text('添加'),
                    ),
                  ],
                ),
                const SizedBox(height: 18),
                _settingTitle(context, '驿站别名（同名驿站不分裂）'),
                Text(
                  '左边填写短信里的写法或关键词，右边填写你希望展示的名称；例如「南区菜鸟驿站」→「南苑驿站」。',
                  style: TextStyle(
                    fontSize: 11.5,
                    color: GlassColors.muted(context),
                  ),
                ),
                const SizedBox(height: 8),
                for (final entry in aliases.entries)
                  ListTile(
                    dense: true,
                    contentPadding: EdgeInsets.zero,
                    title: Text('${entry.key} → ${entry.value}'),
                    trailing: IconButton(
                      tooltip: '删除别名',
                      onPressed: () => app.removeParcelStationAlias(entry.key),
                      icon: const Icon(Icons.delete_outline_rounded),
                    ),
                  ),
                if (aliases.isEmpty)
                  Text(
                    '尚未自定义别名',
                    style: TextStyle(
                      fontSize: 12,
                      color: GlassColors.muted(context),
                    ),
                  ),
                const SizedBox(height: 6),
                Row(
                  children: [
                    Expanded(
                      child: TextField(
                        controller: _aliasCtrl,
                        decoration: const InputDecoration(
                          labelText: '原写法 / 关键词',
                          border: OutlineInputBorder(),
                        ),
                      ),
                    ),
                    const SizedBox(width: 8),
                    Expanded(
                      child: TextField(
                        controller: _canonicalCtrl,
                        decoration: const InputDecoration(
                          labelText: '展示名',
                          border: OutlineInputBorder(),
                        ),
                      ),
                    ),
                  ],
                ),
                const SizedBox(height: 8),
                Align(
                  alignment: Alignment.centerRight,
                  child: FilledButton(
                    onPressed: () async {
                      await app.setParcelStationAlias(
                        _aliasCtrl.text,
                        _canonicalCtrl.text,
                      );
                      _aliasCtrl.clear();
                      _canonicalCtrl.clear();
                      if (mounted) setState(() {});
                    },
                    child: const Text('添加别名'),
                  ),
                ),
                const SizedBox(height: 18),
                _settingTitle(context, '拼多多打开方式'),
                const SizedBox(height: 6),
                SegmentedButton<PddOpenMode>(
                  segments: const [
                    ButtonSegment(
                      value: PddOpenMode.webview,
                      label: Text('网页版（实验性）'),
                      icon: Icon(Icons.web_rounded),
                    ),
                    ButtonSegment(
                      value: PddOpenMode.scheme,
                      label: Text('官方 App 一键直达'),
                      icon: Icon(Icons.open_in_new_rounded),
                    ),
                  ],
                  selected: {pddMode},
                  onSelectionChanged: (selection) async {
                    if (selection.isEmpty) return;
                    await app.setParcelPddOpenMode(selection.first);
                    if (mounted) setState(() {});
                  },
                ),
                const SizedBox(height: 18),
                _settingTitle(context, 'iOS 快捷指令自动导入（3 步）'),
                Text(
                  'iOS 无法读取短信数据库，推荐用「快捷指令」自动化把短信正文转发进来，全程本地处理、无需 Root。',
                  style: TextStyle(
                    fontSize: 11.5,
                    color: GlassColors.muted(context),
                  ),
                ),
                const SizedBox(height: 8),
                _guideStep(context, '1',
                    '打开「快捷指令」→ 新建自动化（或手动快捷指令），触发条件选择「信息」：收到包含「取件码 / 驿站 / 丰巢」等关键词的短信时立即运行。'),
                _guideStep(context, '2',
                    '添加动作「文本」放入收到的短信正文 → 添加「URL 编码」动作 → 添加「打开 URL」动作，填入：'),
                Container(
                  width: double.infinity,
                  padding: const EdgeInsets.all(10),
                  decoration: BoxDecoration(
                    color: Colors.black.withValues(alpha: 0.05),
                    borderRadius: BorderRadius.circular(10),
                  ),
                  child: SelectableText(
                    'campuspocket://parcel/import?source=ios_shortcut&text=<URL编码后的短信正文>',
                    style: const TextStyle(
                      fontSize: 11.5,
                      fontFamily: 'Menlo',
                    ),
                  ),
                ),
                const SizedBox(height: 6),
                _guideStep(context, '3',
                    '先手动运行一次并在弹窗中选择「始终允许」，回到本页刷新即可看到自动入库并按驿站聚合的取件码。'),
                const SizedBox(height: 8),
                Text(
                  '其他深链：campuspocket://parcel/home（快递主页）、campuspocket://parcel/codes（双码亮码页）、campuspocket://parcel/codes?provider=pdd（优先生成多多码）。',
                  style: TextStyle(
                    fontSize: 11.5,
                    color: GlassColors.muted(context),
                  ),
                ),
                const SizedBox(height: 10),
                Wrap(
                  spacing: 8,
                  runSpacing: 8,
                  children: [
                    OutlinedButton.icon(
                      onPressed: () async {
                        await Clipboard.setData(const ClipboardData(
                          text:
                              'campuspocket://parcel/import?source=ios_shortcut&text=',
                        ));
                        if (context.mounted) {
                          ScaffoldMessenger.of(context).showSnackBar(
                            const SnackBar(content: Text('已复制深链前缀')),
                          );
                        }
                      },
                      icon: const Icon(Icons.copy_rounded, size: 16),
                      label: const Text('复制深链前缀'),
                    ),
                    OutlinedButton.icon(
                      onPressed: () async {
                        final uri = Uri.tryParse('shortcuts://');
                        if (uri != null) {
                          await launchUrl(
                            uri,
                            mode: LaunchMode.externalApplication,
                          );
                        }
                      },
                      icon: const Icon(Icons.shortcut_rounded, size: 16),
                      label: const Text('打开快捷指令'),
                    ),
                  ],
                ),
                const SizedBox(height: 26),
                Text(
                  '所有快递记录与设置仅保存在本机，退出登录不会清空；App 不内置任何公共 API Key。',
                  style: TextStyle(
                    fontSize: 11,
                    color: GlassColors.muted(context),
                  ),
                ),
              ],
            ),
          );
        },
      ),
    );
  }

  Widget _settingTitle(BuildContext context, String text) => Padding(
        padding: const EdgeInsets.only(bottom: 4),
        child: Text(
          text,
          style: TextStyle(
            fontSize: 14.5,
            fontWeight: FontWeight.w700,
            color: GlassColors.ink(context),
          ),
        ),
      );

  Widget _guideStep(BuildContext context, String index, String text) {
    return Padding(
      padding: const EdgeInsets.only(bottom: 8),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Container(
            width: 22,
            height: 22,
            alignment: Alignment.center,
            decoration: BoxDecoration(
              color: GlassColors.primary.withValues(alpha: 0.16),
              shape: BoxShape.circle,
            ),
            child: Text(
              index,
              style: TextStyle(
                fontSize: 12,
                fontWeight: FontWeight.w800,
                color: GlassColors.primary,
              ),
            ),
          ),
          const SizedBox(width: 8),
          Expanded(
            child: Text(
              text,
              style: TextStyle(
                fontSize: 12,
                height: 1.45,
                color: GlassColors.ink(context),
              ),
            ),
          ),
        ],
      ),
    );
  }
}
