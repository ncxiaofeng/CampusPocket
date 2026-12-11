import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:url_launcher/url_launcher.dart';

import '../../app_state.dart';
import '../../core/app_links.dart';
import '../../data/claim_client.dart';
import '../../data/claim_code.dart';
import '../../data/runtime_config.dart';
import '../theme/glass_theme.dart';

/// 高级配置页：运行期第三方参数管理。
///
/// 获取方式只剩两条：
/// 1. 「从官网安全获取配置」——`cp_claim` v2 设备绑定加密签发（推荐）；
/// 2. 手动粘贴 `key=value`（高级用户兜底）。
///
/// 旧版 COS 预签名 `cp_claim` v1（扫码 / 粘贴 JSON 载荷 + 阅后即焚 DELETE）已彻底移除。
class RuntimeConfigScreen extends StatefulWidget {
  final CampusAppState appState;

  const RuntimeConfigScreen({super.key, required this.appState});

  @override
  State<RuntimeConfigScreen> createState() => _RuntimeConfigScreenState();
}

class _RuntimeConfigScreenState extends State<RuntimeConfigScreen> {
  final _elecCtrl = TextEditingController();
  final _ujingCtrl = TextEditingController();
  final _huiCtrl = TextEditingController();
  bool _obscure = true;
  bool _busy = false;
  String? _message;

  ActiveClaimSession? _claimSession;
  bool _claimBusy = false;
  String? _claimMessage;
  int _claimRemainingSec = 0;
  Timer? _claimTicker;

  @override
  void initState() {
    super.initState();
    _syncControllers();
    _claimSession = widget.appState.activeClaimSession;
    _startClaimTicker();
  }

  void _syncControllers() {
    final cfg = widget.appState.runtimeConfig;
    _elecCtrl.text = cfg.isSealed('e') ? '' : cfg.electricityOperatorPwd;
    _ujingCtrl.text = cfg.isSealed('u') ? '' : cfg.ujingHmacKey;
    _huiCtrl.text = cfg.isSealed('h') ? '' : cfg.huilifeAppSignSalt;
  }

  void _startClaimTicker() {
    _claimTicker?.cancel();
    final session = _claimSession;
    if (session == null) return;
    _claimRemainingSec = _secondsLeft(session);
    _claimTicker = Timer.periodic(const Duration(seconds: 1), (_) {
      final current = _claimSession;
      if (current == null) return;
      final left = _secondsLeft(current);
      if (left <= 0) {
        widget.appState.cancelClaim();
        _claimTicker?.cancel();
        if (mounted) {
          setState(() {
            _claimSession = null;
            _claimRemainingSec = 0;
            _claimMessage = '领取码已过期，请重新获取本机领取码';
          });
        }
        return;
      }
      if (mounted) setState(() => _claimRemainingSec = left);
    });
  }

  int _secondsLeft(ActiveClaimSession session) {
    final now = DateTime.now().millisecondsSinceEpoch ~/ 1000;
    return session.expiresAtEpochSec - now;
  }

  @override
  void dispose() {
    _claimTicker?.cancel();
    _elecCtrl.dispose();
    _ujingCtrl.dispose();
    _huiCtrl.dispose();
    super.dispose();
  }

  Future<void> _startClaim() async {
    if (_claimBusy) return;
    setState(() {
      _claimBusy = true;
      _claimMessage = '正在向官网申请本机领取码…';
    });
    try {
      final session = await widget.appState.startClaim();
      if (!mounted) return;
      setState(() {
        _claimSession = session;
        _claimMessage = '请复制下方领取码，点击「打开官网验证」后在网页提交兑换码';
      });
      _startClaimTicker();
    } on ClaimException catch (e) {
      if (mounted) setState(() => _claimMessage = e.message);
    } catch (e) {
      if (mounted) setState(() => _claimMessage = '领取码申请失败：$e');
    } finally {
      if (mounted) setState(() => _claimBusy = false);
    }
  }

  Future<void> _pullClaim() async {
    final session = _claimSession ?? widget.appState.activeClaimSession;
    if (session == null) {
      setState(() => _claimMessage = '请先点「获取本机领取码」发起一次领取');
      return;
    }
    if (_claimBusy) return;
    setState(() {
      _claimBusy = true;
      _claimMessage = '正在向官网拉取并解密配置…';
    });
    try {
      final result = await widget.appState.pullClaim(session);
      if (!mounted) return;
      if (!result.ready) {
        setState(() => _claimMessage = '等待官网验证完成，请先在网页提交兑换码');
        return;
      }
      _claimTicker?.cancel();
      final labels = <String>[
        if (result.sealedFields.contains('e')) '电费',
        if (result.sealedFields.contains('u')) 'U净',
        if (result.sealedFields.contains('h')) '798设备控制',
      ].join('、');
      setState(() {
        _claimSession = null;
        _claimRemainingSec = 0;
        _claimMessage = '已从官网安全配置导入（$labels），本机 Keychain 已加密锁定';
        _message = '配置已生效，返回即可使用';
      });
      _syncControllers();
    } on ClaimException catch (e) {
      if (!mounted) return;
      setState(() => _claimMessage = e.message);
      if (e.httpStatus == 404) {
        widget.appState.cancelClaim();
        _claimTicker?.cancel();
        setState(() {
          _claimSession = null;
          _claimRemainingSec = 0;
        });
      }
    } catch (e) {
      if (mounted) setState(() => _claimMessage = '拉取配置失败：$e');
    } finally {
      if (mounted) setState(() => _claimBusy = false);
    }
  }

  void _cancelClaim() {
    widget.appState.cancelClaim();
    _claimTicker?.cancel();
    setState(() {
      _claimSession = null;
      _claimRemainingSec = 0;
      _claimMessage = '已取消本次领取，临时密钥已清除';
    });
  }

  Future<void> _copyClaimCode() async {
    final session = _claimSession;
    if (session == null) return;
    await Clipboard.setData(ClipboardData(text: ClaimCode.format(session.code)));
    if (!mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(
      const SnackBar(content: Text('领取码已复制')),
    );
  }

  Future<void> _openClaimUrl() async {
    final session = _claimSession;
    if (session == null) return;
    final ok = await launchUrl(
      Uri.parse(session.claimUrl),
      mode: LaunchMode.externalApplication,
    );
    if (!ok && mounted) {
      setState(() => _claimMessage = '没有找到可用浏览器，请手动访问 ${session.claimUrl}');
    }
  }

  Future<void> _importFromText(String raw) async {
    final parsed = RuntimeConfigTextParser.parse(raw);
    if (parsed.isEmpty) {
      setState(
        () => _message = '未识别到有效配置（仅支持 key=value / JSON；远程配置码请用「从官网安全获取配置」）',
      );
      return;
    }
    await _applyMap(parsed, markSealed: false);
    if (mounted) {
      setState(() => _message = '已加密保存 ${parsed.length} 项参数到本机 Keychain');
    }
  }

  Future<void> _applyMap(
    Map<String, String> values, {
    required bool markSealed,
  }) async {
    final prev = widget.appState.runtimeConfig;
    final sealed = Set<String>.from(prev.sealedFields);
    var e = prev.electricityOperatorPwd;
    var u = prev.ujingHmacKey;
    var h = prev.huilifeAppSignSalt;
    if (values.containsKey(RuntimeConfigTextParser.keyElectricity)) {
      e = values[RuntimeConfigTextParser.keyElectricity]!;
      if (markSealed) sealed.add('e');
    }
    if (values.containsKey(RuntimeConfigTextParser.keyUjing)) {
      u = values[RuntimeConfigTextParser.keyUjing]!;
      if (markSealed) sealed.add('u');
    }
    if (values.containsKey(RuntimeConfigTextParser.keyHuiLife)) {
      h = values[RuntimeConfigTextParser.keyHuiLife]!;
      if (markSealed) sealed.add('h');
    }
    await widget.appState.updateRuntimeConfig(
      RuntimeConfig(
        electricityOperatorPwd: e,
        ujingHmacKey: u,
        huilifeAppSignSalt: h,
        sealedFields: sealed,
      ),
    );
    _syncControllers();
  }

  Future<void> _importFromClipboard() async {
    final data = await Clipboard.getData(Clipboard.kTextPlain);
    final text = data?.text ?? '';
    if (text.trim().isEmpty) {
      setState(() => _message = '剪贴板为空');
      return;
    }
    await _importFromText(text);
  }

  Future<void> _saveManual() async {
    final prev = widget.appState.runtimeConfig;
    await widget.appState.updateRuntimeConfig(
      RuntimeConfig(
        electricityOperatorPwd: prev.isSealed('e')
            ? prev.electricityOperatorPwd
            : _elecCtrl.text.trim(),
        ujingHmacKey:
            prev.isSealed('u') ? prev.ujingHmacKey : _ujingCtrl.text.trim(),
        huilifeAppSignSalt: prev.isSealed('h')
            ? prev.huilifeAppSignSalt
            : _huiCtrl.text.trim(),
        sealedFields: prev.sealedFields,
      ),
    );
    setState(() => _message = '配置已加密保存到 iOS Keychain');
  }

  @override
  Widget build(BuildContext context) {
    return ListenableBuilder(
      listenable: widget.appState,
      builder: (context, _) {
        final cfg = widget.appState.runtimeConfig;
        return CampusBackdrop(
          child: Scaffold(
            appBar: AppBar(
              title: const Text('高级配置'),
              actions: [
                IconButton(
                  tooltip: _obscure ? '显示明文' : '隐藏明文',
                  onPressed: () => setState(() => _obscure = !_obscure),
                  icon: Icon(
                    _obscure
                        ? Icons.visibility_outlined
                        : Icons.visibility_off_outlined,
                  ),
                ),
              ],
            ),
            body: ListView(
              padding: const EdgeInsets.fromLTRB(16, 8, 16, 28),
              children: [
                GlassCard(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Row(
                        children: [
                          const IconBadge(
                            icon: Icons.verified_user_outlined,
                            color: GlassColors.primary,
                            size: 40,
                          ),
                          const SizedBox(width: 10),
                          Expanded(
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                const Text(
                                  '从官网安全获取配置',
                                  style: TextStyle(
                                    fontSize: 15.5,
                                    fontWeight: FontWeight.w700,
                                  ),
                                ),
                                Text(
                                  '设备绑定加密签发（cp_claim v2），官网只下发密文信封',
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
                      const SizedBox(height: 8),
                      Text(
                        '1）点「获取本机领取码」生成 8 位设备短码；'
                        '2）点「打开官网验证」在网页提交兑换码；'
                        '3）回到本页点「已完成验证，拉取配置」。'
                        '配置以 AES-256-GCM 密文传输，只有本机临时密钥能解开。',
                        style: TextStyle(
                          fontSize: 12.5,
                          color: GlassColors.muted(context),
                        ),
                      ),
                      const SizedBox(height: 10),
                      if (_claimSession == null)
                        SizedBox(
                          width: double.infinity,
                          child: FilledButton.icon(
                            style: FilledButton.styleFrom(
                              backgroundColor: GlassColors.primary,
                            ),
                            onPressed: _claimBusy ? null : _startClaim,
                            icon: const Icon(Icons.qr_code_2_rounded, size: 18),
                            label: const Text('获取本机领取码'),
                          ),
                        )
                      else
                        _claimCodePanel(_claimSession!),
                      if (_claimMessage != null) ...[
                        const SizedBox(height: 8),
                        Text(
                          _claimMessage!,
                          style: const TextStyle(
                            fontSize: 12.5,
                            fontWeight: FontWeight.w600,
                            color: GlassColors.primary,
                          ),
                        ),
                      ],
                    ],
                  ),
                ),
                const SizedBox(height: 12),
                GlassCard(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      const Text(
                        '手动 / 剪贴板导入（仅存本机 Keychain）',
                        style: TextStyle(
                          fontSize: 15.5,
                          fontWeight: FontWeight.w700,
                        ),
                      ),
                      const SizedBox(height: 6),
                      Text(
                        '支持三行 key=value 或 JSON。远程配置码请使用上方「从官网安全获取配置」，'
                        '旧版扫码 / COS 预签名配置码已下线。',
                        style: TextStyle(
                          fontSize: 12.5,
                          color: GlassColors.muted(context),
                        ),
                      ),
                      const SizedBox(height: 10),
                      Wrap(
                        spacing: 10,
                        runSpacing: 8,
                        children: [
                          OutlinedButton.icon(
                            onPressed: _busy ? null : _importFromClipboard,
                            icon: const Icon(Icons.content_paste_rounded,
                                size: 18),
                            label: const Text('从剪贴板导入'),
                          ),
                        ],
                      ),
                      if (_message != null) ...[
                        const SizedBox(height: 10),
                        Text(
                          _message!,
                          style: const TextStyle(
                            fontSize: 12.5,
                            fontWeight: FontWeight.w600,
                            color: GlassColors.primary,
                          ),
                        ),
                      ],
                    ],
                  ),
                ),
                const SizedBox(height: 12),
                GlassCard(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      _field(
                        label: '宿舍电费 operatorPwd',
                        ctrl: _elecCtrl,
                        sealed: cfg.isSealed('e'),
                      ),
                      const SizedBox(height: 10),
                      _field(
                        label: 'U净 HMAC Key（可选，网页登录免配）',
                        ctrl: _ujingCtrl,
                        sealed: cfg.isSealed('u'),
                      ),
                      const SizedBox(height: 10),
                      _field(
                        label: '慧生活798 设备登录盐',
                        ctrl: _huiCtrl,
                        sealed: cfg.isSealed('h'),
                      ),
                      const SizedBox(height: 14),
                      Row(
                        children: [
                          Expanded(
                            child: FilledButton(
                              style: FilledButton.styleFrom(
                                backgroundColor: GlassColors.primary,
                              ),
                              onPressed: _busy ? null : _saveManual,
                              child: const Text('保存配置'),
                            ),
                          ),
                          const SizedBox(width: 10),
                          OutlinedButton(
                            onPressed: () async {
                              await widget.appState.clearRuntimeConfig();
                              _syncControllers();
                              setState(() => _message = '已清空全部高级配置');
                            },
                            child: const Text('清空'),
                          ),
                        ],
                      ),
                    ],
                  ),
                ),
                const SizedBox(height: 12),
                GlassCard(
                  onTap: () async {
                    await Clipboard.setData(
                      const ClipboardData(text: AppLinks.qqGroupNumber),
                    );
                    if (context.mounted) {
                      ScaffoldMessenger.of(context).showSnackBar(
                        const SnackBar(
                          content: Text('已复制 QQ 交流群号 ${AppLinks.qqGroupNumber}'),
                        ),
                      );
                    }
                  },
                  child: Row(
                    children: [
                      const IconBadge(
                        icon: Icons.forum_outlined,
                        color: Color(0xFFF97316),
                        size: 36,
                      ),
                      const SizedBox(width: 10),
                      Expanded(
                        child: Text(
                          'QQ 交流群：${AppLinks.qqGroupNumber}（点此复制）',
                          style: const TextStyle(fontWeight: FontWeight.w600),
                        ),
                      ),
                      const Icon(Icons.copy_rounded, size: 18),
                    ],
                  ),
                ),
              ],
            ),
          ),
        );
      },
    );
  }

  Widget _claimCodePanel(ActiveClaimSession session) {
    final minutes = _claimRemainingSec ~/ 60;
    final seconds = (_claimRemainingSec % 60).toString().padLeft(2, '0');
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Container(
          width: double.infinity,
          padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
          decoration: BoxDecoration(
            color: GlassColors.primary.withValues(alpha: 0.08),
            borderRadius: BorderRadius.circular(12),
          ),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                '设备领取码',
                style: TextStyle(
                  fontSize: 11.5,
                  color: GlassColors.muted(context),
                ),
              ),
              Row(
                children: [
                  Expanded(
                    child: Text(
                      ClaimCode.format(session.code),
                      style: const TextStyle(
                        fontSize: 26,
                        fontWeight: FontWeight.w800,
                        letterSpacing: 2,
                        fontFamily: 'monospace',
                        color: GlassColors.primary,
                      ),
                    ),
                  ),
                  TextButton(
                    onPressed: _copyClaimCode,
                    child: const Text('复制'),
                  ),
                ],
              ),
              Text(
                '有效期剩余 $minutes 分 $seconds 秒（过期需重新获取）',
                style: TextStyle(
                  fontSize: 11.5,
                  color: GlassColors.muted(context),
                ),
              ),
            ],
          ),
        ),
        const SizedBox(height: 10),
        Row(
          children: [
            Expanded(
              child: OutlinedButton.icon(
                onPressed: _claimBusy ? null : _openClaimUrl,
                icon: const Icon(Icons.open_in_browser_rounded, size: 18),
                label: const Text('打开官网验证'),
              ),
            ),
            const SizedBox(width: 10),
            Expanded(
              child: FilledButton(
                style: FilledButton.styleFrom(
                  backgroundColor: GlassColors.primary,
                ),
                onPressed: _claimBusy ? null : _pullClaim,
                child: _claimBusy
                    ? const SizedBox(
                        width: 16,
                        height: 16,
                        child: CircularProgressIndicator(strokeWidth: 2),
                      )
                    : const Text('已完成验证，拉取配置'),
              ),
            ),
          ],
        ),
        TextButton(
          onPressed: _claimBusy ? null : _cancelClaim,
          child: const Text('取消本次领取'),
        ),
      ],
    );
  }

  Widget _field({
    required String label,
    required TextEditingController ctrl,
    required bool sealed,
  }) {
    if (sealed) {
      return TextField(
        readOnly: true,
        controller: TextEditingController(text: '••••••••（安全配置码已锁定防明文查看）'),
        decoration: InputDecoration(
          labelText: label,
          isDense: true,
          border: const OutlineInputBorder(),
          prefixIcon: const Icon(Icons.lock_rounded, size: 18),
        ),
      );
    }
    return TextField(
      controller: ctrl,
      obscureText: _obscure,
      decoration: InputDecoration(
        labelText: label,
        isDense: true,
        border: const OutlineInputBorder(),
      ),
    );
  }
}