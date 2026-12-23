import 'package:flutter/material.dart';
import 'package:url_launcher/url_launcher.dart';

import '../../app_state.dart';
import '../../data/ai/ai_provider_preset.dart';
import '../../data/parcel/parcel_api_config.dart';
import '../theme/glass_theme.dart';

/// 「API 密钥与外部增强」页内的两个分区。
enum AiSettingsSection { ai, parcelApi }

/// 可选 BYOK 设置页：AI 课表 / 截图识别与快递查单 API 共用同一入口。
///
/// - AI 区：预设厂商、API Key（iOS Keychain）、文本 / 识图模型与 3 步免费申请引导；
/// - 快递区：可选配置快递鸟免费版（500 次/日）或阿里云市场 AppCode，未配置时仍可用
///   百度快递 / 快递 100 免 Key 网页查单。
class AiSettingsScreen extends StatefulWidget {
  final CampusAppState appState;
  final AiSettingsSection initialSection;

  const AiSettingsScreen({
    super.key,
    required this.appState,
    this.initialSection = AiSettingsSection.ai,
  });

  @override
  State<AiSettingsScreen> createState() => _AiSettingsScreenState();
}

class _AiSettingsScreenState extends State<AiSettingsScreen> {
  final TextEditingController _apiKeyCtrl = TextEditingController();
  final TextEditingController _baseUrlCtrl = TextEditingController();
  final TextEditingController _textModelCtrl = TextEditingController();
  final TextEditingController _visionModelCtrl = TextEditingController();

  // 快递查单 API（可选 BYOK）
  final TextEditingController _kdniaoBusinessIdCtrl = TextEditingController();
  final TextEditingController _kdniaoAppKeyCtrl = TextEditingController();
  final TextEditingController _aliyunAppCodeCtrl = TextEditingController();
  final TextEditingController _aliyunUrlCtrl = TextEditingController();

  late AiProviderPreset _preset;
  late AiSettingsSection _section;
  bool _enabled = true;
  bool _hasKey = false;
  bool _showKey = false;
  bool _loading = true;
  bool _testing = false;
  String? _message;

  ParcelApiMode _parcelMode = ParcelApiMode.none;
  bool _hasKdniaoKey = false;
  bool _hasAliyunCode = false;
  bool _showKdniaoKey = false;
  bool _showAliyunCode = false;
  String? _parcelMessage;

  CampusAppState get app => widget.appState;

  @override
  void initState() {
    super.initState();
    _section = widget.initialSection;
    _load();
  }

  @override
  void dispose() {
    _apiKeyCtrl.dispose();
    _baseUrlCtrl.dispose();
    _textModelCtrl.dispose();
    _visionModelCtrl.dispose();
    _kdniaoBusinessIdCtrl.dispose();
    _kdniaoAppKeyCtrl.dispose();
    _aliyunAppCodeCtrl.dispose();
    _aliyunUrlCtrl.dispose();
    super.dispose();
  }

  Future<void> _load() async {
    final store = app.aiConfigStore;
    final key = await store.loadApiKey();
    final parcelStore = app.parcelApiConfigStore;
    final parcelSnapshot = await parcelStore.snapshot();
    final kdniaoKey = await parcelStore.loadKdniaoAppKey();
    final aliyunCode = await parcelStore.loadAliyunAppCode();
    if (!mounted) return;
    setState(() {
      _preset = store.preset;
      _enabled = store.enabled;
      _hasKey = key != null;
      _apiKeyCtrl.text = key ?? '';
      _baseUrlCtrl.text = store.baseUrl;
      _textModelCtrl.text = store.textModel;
      _visionModelCtrl.text = store.visionModel;

      _parcelMode = parcelSnapshot.mode;
      _hasKdniaoKey = parcelSnapshot.hasKdniaoAppKey;
      _hasAliyunCode = parcelSnapshot.hasAliyunAppCode;
      _kdniaoBusinessIdCtrl.text = parcelSnapshot.kdniaoBusinessId;
      _kdniaoAppKeyCtrl.text = kdniaoKey ?? '';
      _aliyunAppCodeCtrl.text = aliyunCode ?? '';
      _aliyunUrlCtrl.text = parcelSnapshot.aliyunUrlTemplate;
      _loading = false;
    });
  }

  Future<void> _save({bool test = false}) async {
    final store = app.aiConfigStore;
    try {
      await store.saveConfig(
        preset: _preset,
        baseUrl: _baseUrlCtrl.text,
        textModel: _textModelCtrl.text,
        visionModel: _visionModelCtrl.text,
      );
      await store.setEnabled(_enabled);
      final rawKey = _apiKeyCtrl.text.trim();
      if (rawKey.isNotEmpty) {
        await store.saveApiKey(rawKey);
      } else if (_hasKey) {
        await store.clearApiKey();
      }
      await app.refreshAiReady();
      final hasKey = await store.hasApiKey();
      if (!mounted) return;
      setState(() {
        _hasKey = hasKey;
        _message = '设置已保存';
      });
      if (test) await _runTest();
    } catch (e) {
      if (mounted) setState(() => _message = '保存失败：$e');
    }
  }

  Future<void> _runTest() async {
    if (!_hasKey && _apiKeyCtrl.text.trim().isEmpty) {
      setState(() => _message = '请先填写 API Key 再测试');
      return;
    }
    setState(() {
      _testing = true;
      _message = '正在测试连接…';
    });
    try {
      final result = await app.testAiConnection();
      if (mounted) setState(() => _message = result);
    } catch (e) {
      if (mounted) setState(() => _message = '测试失败：$e');
    } finally {
      if (mounted) setState(() => _testing = false);
    }
  }

  Future<void> _clearKey() async {
    await app.aiConfigStore.clearApiKey();
    await app.refreshAiReady();
    if (!mounted) return;
    setState(() {
      _apiKeyCtrl.clear();
      _hasKey = false;
      _showKey = false;
      _message = '已清除本机 Keychain 保存的 API Key';
    });
  }

  Future<void> _saveParcelApi() async {
    final store = app.parcelApiConfigStore;
    try {
      await store.saveConfig(
        mode: _parcelMode,
        kdniaoBusinessId: _kdniaoBusinessIdCtrl.text,
        kdniaoAppKey: _kdniaoAppKeyCtrl.text,
        aliyunUrlTemplate: _aliyunUrlCtrl.text,
        aliyunAppCode: _aliyunAppCodeCtrl.text,
      );
      await app.refreshParcelApiReady();
      final hasKdniao = await store.hasKdniaoAppKey();
      final hasAliyun = await store.hasAliyunAppCode();
      if (!mounted) return;
      setState(() {
        _hasKdniaoKey = hasKdniao;
        _hasAliyunCode = hasAliyun;
        switch (_parcelMode) {
          case ParcelApiMode.none:
            _parcelMessage =
                '已保存：关闭查单 API，仅使用免 Key 的百度快递 / 快递 100 网页查单';
            break;
          case ParcelApiMode.kdniao:
            _parcelMessage =
                _kdniaoBusinessIdCtrl.text.trim().isNotEmpty && hasKdniao
                    ? '已保存：快递鸟查单已启用，刷新快递时会优先走你的接口'
                    : '已保存模式，但还缺 EBusinessID 或 AppKey；补齐后再保存一次';
            break;
          case ParcelApiMode.aliyunAppcode:
            _parcelMessage = _aliyunUrlCtrl.text.contains('{no}') && hasAliyun
                ? '已保存：阿里云 AppCode 查单已启用，刷新快递时会优先走你的接口'
                : '已保存模式，但还缺 AppCode，或 URL 模板里没有 {no} 占位符';
            break;
        }
      });
    } catch (e) {
      if (mounted) setState(() => _parcelMessage = '保存失败：$e');
    }
  }

  Future<void> _clearKdniaoKey() async {
    await app.parcelApiConfigStore.clearKdniaoAppKey();
    await app.refreshParcelApiReady();
    if (!mounted) return;
    setState(() {
      _kdniaoAppKeyCtrl.clear();
      _hasKdniaoKey = false;
      _showKdniaoKey = false;
      _parcelMessage = '已清除本机 Keychain 保存的快递鸟 AppKey';
    });
  }

  Future<void> _clearAliyunCode() async {
    await app.parcelApiConfigStore.clearAliyunAppCode();
    await app.refreshParcelApiReady();
    if (!mounted) return;
    setState(() {
      _aliyunAppCodeCtrl.clear();
      _hasAliyunCode = false;
      _showAliyunCode = false;
      _parcelMessage = '已清除本机 Keychain 保存的阿里云 AppCode';
    });
  }

  Future<void> _clearAllParcelApi() async {
    await app.parcelApiConfigStore.clearAll();
    await app.refreshParcelApiReady();
    if (!mounted) return;
    setState(() {
      _parcelMode = ParcelApiMode.none;
      _kdniaoBusinessIdCtrl.clear();
      _kdniaoAppKeyCtrl.clear();
      _aliyunAppCodeCtrl.clear();
      _aliyunUrlCtrl.text = ParcelApiConfig.defaultAliyunUrlTemplate;
      _hasKdniaoKey = false;
      _hasAliyunCode = false;
      _showKdniaoKey = false;
      _showAliyunCode = false;
      _parcelMessage = '已清除本机 Keychain 保存的全部快递查单 API 配置';
    });
  }

  void _applyPreset(AiProviderPreset preset) {
    setState(() {
      _preset = preset;
      _baseUrlCtrl.text = preset.baseUrl;
      _textModelCtrl.text = preset.textModel;
      _visionModelCtrl.text = preset.visionModel;
    });
  }

  Future<void> _openApplyUrl() async {
    final url = _preset.applyUrl.isNotEmpty
        ? _preset.applyUrl
        : AiProviderPreset.zhipu.applyUrl;
    final uri = Uri.tryParse(url);
    if (uri == null) return;
    final ok = await launchUrl(uri, mode: LaunchMode.externalApplication);
    if (!ok && mounted) {
      setState(() => _message = '无法打开浏览器，请手动访问 $url');
    }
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
          title: const Text('API 密钥与外部增强'),
        ),
        body: _loading
            ? const Center(child: CircularProgressIndicator())
            : ListView(
                padding: const EdgeInsets.fromLTRB(16, 4, 16, 32),
                children: [
                  Row(
                    children: [
                      ChoiceChip(
                        label: const Text('AI 课表/截图识别'),
                        selected: _section == AiSettingsSection.ai,
                        onSelected: (_) =>
                            setState(() => _section = AiSettingsSection.ai),
                      ),
                      const SizedBox(width: 8),
                      ChoiceChip(
                        label: const Text('快递查单 API'),
                        selected: _section == AiSettingsSection.parcelApi,
                        onSelected: (_) => setState(
                          () => _section = AiSettingsSection.parcelApi,
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 12),
                  if (_section == AiSettingsSection.ai) ...[
                  Text(
                    '可选免费 BYOK · 用自己的 Key 识别复杂通知与截图；不配置时继续使用本地离线规则',
                    style: TextStyle(
                      fontSize: 12,
                      color: GlassColors.muted(context),
                    ),
                  ),
                  if (_message != null) ...[
                    const SizedBox(height: 10),
                    _buildMessage(context),
                  ],
                  const SizedBox(height: 12),
                  _buildGuide(context),
                  const SizedBox(height: 14),
                  GlassCard(
                    padding: const EdgeInsets.all(14),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Row(
                          children: [
                            Expanded(
                              child: Column(
                                crossAxisAlignment: CrossAxisAlignment.start,
                                children: [
                                  Text(
                                    '启用 AI 增强识别',
                                    style: TextStyle(
                                      fontSize: 14.5,
                                      fontWeight: FontWeight.w700,
                                      color: GlassColors.ink(context),
                                    ),
                                  ),
                                  Text(
                                    _hasKey
                                        ? '已保存 API Key（Keychain 加密）'
                                        : '尚未填写 API Key',
                                    style: TextStyle(
                                      fontSize: 11.5,
                                      color: GlassColors.muted(context),
                                    ),
                                  ),
                                ],
                              ),
                            ),
                            Switch(
                              value: _enabled,
                              onChanged: (value) =>
                                  setState(() => _enabled = value),
                            ),
                          ],
                        ),
                        const SizedBox(height: 8),
                        DropdownButtonFormField<AiProviderPreset>(
                          initialValue: _preset,
                          decoration: const InputDecoration(
                            labelText: '服务预设',
                            border: OutlineInputBorder(),
                          ),
                          items: [
                            for (final preset in AiProviderPreset.values)
                              DropdownMenuItem(
                                value: preset,
                                child: Text('${preset.displayName} · ${preset.tag}'),
                              ),
                          ],
                          onChanged: (preset) {
                            if (preset != null) _applyPreset(preset);
                          },
                        ),
                        const SizedBox(height: 10),
                        TextField(
                          controller: _baseUrlCtrl,
                          decoration: InputDecoration(
                            labelText: 'Base URL',
                            hintText: _preset.baseUrl.isEmpty
                                ? 'https://example.com/v1'
                                : _preset.baseUrl,
                            border: const OutlineInputBorder(),
                          ),
                        ),
                        const SizedBox(height: 10),
                        TextField(
                          controller: _textModelCtrl,
                          decoration: const InputDecoration(
                            labelText: '文本模型（课表 / 通知解析）',
                            border: OutlineInputBorder(),
                          ),
                        ),
                        const SizedBox(height: 10),
                        TextField(
                          controller: _visionModelCtrl,
                          decoration: const InputDecoration(
                            labelText: '识图模型（截图识别，可选）',
                            border: OutlineInputBorder(),
                          ),
                        ),
                        const SizedBox(height: 10),
                        TextField(
                          controller: _apiKeyCtrl,
                          obscureText: !_showKey,
                          autocorrect: false,
                          enableSuggestions: false,
                          decoration: InputDecoration(
                            labelText: _hasKey
                                ? 'API Key（已保存，可替换）'
                                : 'API Key',
                            hintText: '粘贴你的个人 API Key',
                            border: const OutlineInputBorder(),
                            suffixIcon: IconButton(
                              tooltip: _showKey ? '隐藏' : '显示',
                              onPressed: () =>
                                  setState(() => _showKey = !_showKey),
                              icon: Icon(
                                _showKey
                                    ? Icons.visibility_off_rounded
                                    : Icons.visibility_rounded,
                              ),
                            ),
                          ),
                        ),
                        const SizedBox(height: 8),
                        Text(
                          _preset.note,
                          style: TextStyle(
                            fontSize: 11.5,
                            color: GlassColors.muted(context),
                          ),
                        ),
                        const SizedBox(height: 12),
                        Wrap(
                          spacing: 8,
                          runSpacing: 8,
                          children: [
                            FilledButton(
                              onPressed: _save,
                              child: const Text('保存设置'),
                            ),
                            OutlinedButton(
                              onPressed: _testing ? null : () => _save(test: true),
                              child: Text(_testing ? '测试中…' : '保存并测试连接'),
                            ),
                            if (_hasKey)
                              TextButton(
                                onPressed: _clearKey,
                                child: const Text('清除 API Key'),
                              ),
                          ],
                        ),
                        const SizedBox(height: 10),
                        Text(
                          'API Key 保存在 iOS Keychain；App 不内置任何公共 Key，'
                          '也不会把识别内容发往用户所选厂商以外的第三方。',
                          style: TextStyle(
                            fontSize: 11,
                            color: GlassColors.muted(context),
                          ),
                        ),
                      ],
                    ),
                  ),
                  ] else ...[
                    _buildParcelSection(context),
                  ],
                ],
              ),
      ),
    );
  }

  Widget _buildParcelSection(BuildContext context) {
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(
          '可选 BYOK · 不配置也能用百度快递 / 快递 100 网页查单；配置后刷新快递时优先走你的接口',
          style: TextStyle(fontSize: 12, color: GlassColors.muted(context)),
        ),
        if (_parcelMessage != null) ...[
          const SizedBox(height: 10),
          Container(
            width: double.infinity,
            padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
            decoration: BoxDecoration(
              color: GlassColors.primary.withValues(alpha: 0.12),
              borderRadius: BorderRadius.circular(12),
            ),
            child: Text(
              _parcelMessage!,
              style: TextStyle(fontSize: 12, color: GlassColors.ink(context)),
            ),
          ),
        ],
        const SizedBox(height: 12),
        GlassCard(
          padding: const EdgeInsets.all(14),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                children: [
                  const IconBadge(
                    icon: Icons.local_shipping_outlined,
                    color: Color(0xFF0EA5E9),
                    size: 34,
                  ),
                  const SizedBox(width: 10),
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          '快递查单 API（可选 · BYOK）',
                          style: TextStyle(
                            fontSize: 14.5,
                            fontWeight: FontWeight.w700,
                            color: GlassColors.ink(context),
                          ),
                        ),
                        Text(
                          '默认用免 Key 网页查单；配置后自动刷新优先走你的快递鸟 / 阿里云接口',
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
              _step(context, '1',
                  '打开快递鸟官网 https://www.kdniao.com/ 注册登录并完成实名认证（免费版每日 500 次）'),
              _step(context, '2',
                  '在快递鸟控制台获取 EBusinessID（商户 ID）与 AppKey；或在阿里云市场购买快递查询商品，获取 AppCode'),
              _step(context, '3',
                  '选择下方模式并填入对应密钥，点「保存查单 API」；之后快递页刷新会优先调用你的接口'),
              const SizedBox(height: 4),
              Wrap(
                spacing: 8,
                runSpacing: 8,
                children: [
                  OutlinedButton.icon(
                    onPressed: () => _openParcelUrl('https://www.kdniao.com/'),
                    icon: const Icon(Icons.open_in_new_rounded, size: 16),
                    label: const Text('打开快递鸟官网'),
                  ),
                  OutlinedButton.icon(
                    onPressed: () => _openParcelUrl('https://market.aliyun.com/'),
                    icon: const Icon(Icons.open_in_new_rounded, size: 16),
                    label: const Text('打开阿里云市场'),
                  ),
                ],
              ),
              const SizedBox(height: 6),
              Text(
                '查单 API 模式',
                style: TextStyle(
                  fontSize: 12,
                  color: GlassColors.muted(context),
                ),
              ),
              const SizedBox(height: 6),
              Wrap(
                spacing: 8,
                runSpacing: 6,
                children: [
                  for (final mode in ParcelApiMode.values)
                    ChoiceChip(
                      label: Text(_parcelModeLabel(mode)),
                      selected: _parcelMode == mode,
                      onSelected: (_) => setState(() => _parcelMode = mode),
                    ),
                ],
              ),
              const SizedBox(height: 10),
              if (_parcelMode == ParcelApiMode.none)
                Text(
                  '关闭：不发送任何鉴权 / 付费接口。刷新时若无可用 JSON 轨迹，会提示点「网页查单」用百度快递 / 快递 100 真实页面查看并一键回填。',
                  style: TextStyle(
                    fontSize: 11.5,
                    color: GlassColors.muted(context),
                  ),
                ),
              if (_parcelMode == ParcelApiMode.kdniao) ...[
                TextField(
                  controller: _kdniaoBusinessIdCtrl,
                  decoration: const InputDecoration(
                    labelText: 'EBusinessID（商户 ID）',
                    hintText: '快递鸟控制台里的商户 ID',
                    border: OutlineInputBorder(),
                  ),
                ),
                const SizedBox(height: 10),
                TextField(
                  controller: _kdniaoAppKeyCtrl,
                  obscureText: !_showKdniaoKey,
                  autocorrect: false,
                  enableSuggestions: false,
                  decoration: InputDecoration(
                    labelText: _hasKdniaoKey
                        ? 'AppKey（已保存，可替换）'
                        : 'AppKey',
                    hintText: '粘贴快递鸟 AppKey',
                    border: const OutlineInputBorder(),
                    suffixIcon: IconButton(
                      tooltip: _showKdniaoKey ? '隐藏' : '显示',
                      onPressed: () => setState(
                        () => _showKdniaoKey = !_showKdniaoKey,
                      ),
                      icon: Icon(
                        _showKdniaoKey
                            ? Icons.visibility_off_rounded
                            : Icons.visibility_rounded,
                      ),
                    ),
                  ),
                ),
                if (_hasKdniaoKey)
                  TextButton(
                    onPressed: _clearKdniaoKey,
                    child: const Text('清除快递鸟 AppKey'),
                  ),
              ],
              if (_parcelMode == ParcelApiMode.aliyunAppcode) ...[
                TextField(
                  controller: _aliyunAppCodeCtrl,
                  obscureText: !_showAliyunCode,
                  autocorrect: false,
                  enableSuggestions: false,
                  decoration: InputDecoration(
                    labelText: _hasAliyunCode
                        ? 'AppCode（已保存，可替换）'
                        : 'AppCode',
                    hintText: '粘贴阿里云市场 AppCode',
                    border: const OutlineInputBorder(),
                    suffixIcon: IconButton(
                      tooltip: _showAliyunCode ? '隐藏' : '显示',
                      onPressed: () => setState(
                        () => _showAliyunCode = !_showAliyunCode,
                      ),
                      icon: Icon(
                        _showAliyunCode
                            ? Icons.visibility_off_rounded
                            : Icons.visibility_rounded,
                      ),
                    ),
                  ),
                ),
                const SizedBox(height: 10),
                TextField(
                  controller: _aliyunUrlCtrl,
                  decoration: const InputDecoration(
                    labelText: '接口 URL 模板（必须含 {no}）',
                    hintText:
                        'https://wuliu.market.alicloudapi.com/kdi?no={no}',
                    border: OutlineInputBorder(),
                  ),
                ),
                const SizedBox(height: 6),
                Text(
                  '默认预置通用查单端点，可按所购商品文档自由修改；支持 {no}、{phone}、{com}、{carrier} 占位符，请求头自动带 Authorization: APPCODE <AppCode>。',
                  style: TextStyle(
                    fontSize: 11,
                    color: GlassColors.muted(context),
                  ),
                ),
                if (_hasAliyunCode)
                  TextButton(
                    onPressed: _clearAliyunCode,
                    child: const Text('清除阿里云 AppCode'),
                  ),
              ],
              const SizedBox(height: 12),
              SizedBox(
                width: double.infinity,
                child: FilledButton(
                  onPressed: _saveParcelApi,
                  child: const Text('保存查单 API'),
                ),
              ),
              if (_parcelMode != ParcelApiMode.none ||
                  _hasKdniaoKey ||
                  _hasAliyunCode)
                TextButton(
                  onPressed: _clearAllParcelApi,
                  child: const Text('清除全部查单 API 配置'),
                ),
              const SizedBox(height: 10),
              Text(
                '快递鸟 AppKey 与阿里云 AppCode 保存在 iOS Keychain；查单请求只直连你填写的接口，'
                '不经过任何中转服务器。App 不内置任何公共 Key；不配置时仍可用免 Key 网页查单。',
                style: TextStyle(
                  fontSize: 11,
                  color: GlassColors.muted(context),
                ),
              ),
            ],
          ),
        ),
      ],
    );
  }

  String _parcelModeLabel(ParcelApiMode mode) {
    switch (mode) {
      case ParcelApiMode.none:
        return '关闭';
      case ParcelApiMode.kdniao:
        return '快递鸟';
      case ParcelApiMode.aliyunAppcode:
        return '阿里云 AppCode';
    }
  }

  Future<void> _openParcelUrl(String url) async {
    final uri = Uri.tryParse(url);
    if (uri == null) return;
    final ok = await launchUrl(uri, mode: LaunchMode.externalApplication);
    if (!ok && mounted) {
      setState(() => _parcelMessage = '无法打开浏览器，请手动访问 $url');
    }
  }

  Widget _buildMessage(BuildContext context) {
    return Container(
      width: double.infinity,
      padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
      decoration: BoxDecoration(
        color: GlassColors.primary.withValues(alpha: 0.12),
        borderRadius: BorderRadius.circular(12),
      ),
      child: Text(
        _message!,
        style: TextStyle(fontSize: 12, color: GlassColors.ink(context)),
      ),
    );
  }

  Widget _buildGuide(BuildContext context) {
    return GlassCard(
      padding: const EdgeInsets.all(14),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              IconBadge(
                icon: Icons.auto_awesome_rounded,
                color: const Color(0xFF8B5CF6),
                size: 34,
              ),
              const SizedBox(width: 10),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      '免费 AI 申请 3 步引导',
                      style: TextStyle(
                        fontSize: 14.5,
                        fontWeight: FontWeight.w700,
                        color: GlassColors.ink(context),
                      ),
                    ),
                    Text(
                      '以智谱开放平台 BigModel 为例，个人独享、无共享限流风控',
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
          _step(context, '1', '一键打开 https://open.bigmodel.cn/ 注册登录（手机号即可）'),
          _step(context, '2', '在控制台 API Keys 页面新建密钥并复制（只展示一次）'),
          _step(context, '3',
              '粘贴到下方「API Key」，即可免费使用 glm-4.7-flash 文本解析与 glm-4.6v-flash 截图识图'),
          const SizedBox(height: 4),
          OutlinedButton.icon(
            onPressed: _openApplyUrl,
            icon: const Icon(Icons.open_in_new_rounded, size: 16),
            label: const Text('打开智谱开放平台'),
          ),
        ],
      ),
    );
  }

  Widget _step(BuildContext context, String index, String text) {
    return Padding(
      padding: const EdgeInsets.only(bottom: 6),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Container(
            width: 20,
            height: 20,
            alignment: Alignment.center,
            decoration: BoxDecoration(
              color: const Color(0xFF8B5CF6).withValues(alpha: 0.16),
              shape: BoxShape.circle,
            ),
            child: Text(
              index,
              style: const TextStyle(
                fontSize: 11,
                fontWeight: FontWeight.w800,
                color: Color(0xFF8B5CF6),
              ),
            ),
          ),
          const SizedBox(width: 8),
          Expanded(
            child: Text(
              text,
              style: TextStyle(
                fontSize: 12,
                height: 1.4,
                color: GlassColors.ink(context),
              ),
            ),
          ),
        ],
      ),
    );
  }
}
