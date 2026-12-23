import 'parcel_rules.dart';
import 'parcel_text_parser.dart';

/// 快递短信候选过滤（与 Android `ParcelSmsFilter` 同构）。
///
/// iOS 不提供短信数据库读取权限，因此这里仅作为快捷指令 / 剪贴板 / 手动文本
/// 的统一前置过滤，避免验证码、银行、营销文本进入快递库。
class ParcelSmsFilter {
  ParcelSmsFilter._();

  static const List<String> senderKeywords = [
    '菜鸟', '快递', '驿站', '丰巢', '速递', '物流', '顺丰', '中通', '圆通', '申通', '韵达',
    '极兔', '京东', '拼多多', '多多', '兔喜', '妈妈驿站', '邮政', 'EMS', '德邦', '跨越',
    '丹鸟', '淘宝', '天猫', '唯品会', '抖音', '菜鸟裹裹',
  ];

  static String normalizeAddress(String? address) =>
      address?.trim().toUpperCase() ?? '';

  /// 发送方是否像快递服务号（中文品牌名 / 106 或 95 开头的服务端口）。
  static bool isCourierSender(String? address) {
    final normalized = normalizeAddress(address);
    if (normalized.isEmpty) return false;
    if (RegExp(r'[\u4e00-\u9fa5]').hasMatch(normalized)) {
      return senderKeywords.any(
        (keyword) => normalized.contains(keyword.toUpperCase()),
      );
    }
    final digits = normalized.replaceAll(RegExp(r'[^0-9]'), '');
    if (digits.isEmpty) return false;
    return digits.startsWith('106') ||
        digits.startsWith('95') ||
        digits.startsWith('86106');
  }

  /// 该短信是否值得入库：发送方闸门与正文解析闸门同时通过。
  static bool isCandidate(
    String? address,
    String body,
    ParcelRules rules,
  ) {
    if (body.trim().isEmpty) return false;
    if (!isCourierSender(address)) return false;
    return ParcelTextParser(rules).parse(body).isNotEmpty;
  }

  /// 仅正文校验（快捷指令传入的文本没有发送方信息时使用）。
  static bool isTextCandidate(String body, ParcelRules rules) {
    if (body.trim().isEmpty) return false;
    return ParcelTextParser(rules).parse(body).isNotEmpty;
  }
}
