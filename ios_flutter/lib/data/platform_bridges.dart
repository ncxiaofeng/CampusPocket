import 'package:flutter/services.dart';

import 'models.dart';

/// iOS WKHTTPCookieStore 原生通道封装。
///
/// 解决 iOS 上 `document.cookie` 无法读取 `HttpOnly` Cookie（如 CASTGC、JSESSIONID）的问题。
class WkCookieBridge {
  static const MethodChannel _channel =
      MethodChannel('com.ecut.campuspocket/wk_cookies');

  static Future<List<CookieRecord>> getAllCookies() async {
    try {
      final raw = await _channel.invokeMethod<List<dynamic>>('getAllCookies');
      if (raw == null) return const [];
      final now = DateTime.now().millisecondsSinceEpoch;
      return raw.whereType<Map<dynamic, dynamic>>().map((item) {
        return CookieRecord(
          domain: (item['domain'] ?? '').toString(),
          name: (item['name'] ?? '').toString(),
          value: (item['value'] ?? '').toString(),
          path: (item['path'] ?? '/').toString().isEmpty
              ? '/'
              : (item['path'] ?? '/').toString(),
          expiresAt: (item['expiresAt'] as num?)?.toInt() ?? 0,
          secure: item['secure'] == true,
          updatedAt: now,
        );
      }).toList();
    } on MissingPluginException {
      return const [];
    } catch (_) {
      return const [];
    }
  }

  static Future<void> setCookies(List<CookieRecord> cookies) async {
    if (cookies.isEmpty) return;
    try {
      await _channel.invokeMethod<void>(
        'setCookies',
        cookies.map((e) => e.toJson()).toList(),
      );
    } on MissingPluginException {
      // 非 iOS 或测试环境忽略
    } catch (_) {}
  }

  static Future<void> clearAllCookies() async {
    try {
      await _channel.invokeMethod<void>('clearAllCookies');
    } on MissingPluginException {
      // 非 iOS 或测试环境忽略
    } catch (_) {}
  }
}

/// iOS CoreLocation 轻量单次定位通道封装。
class DeviceLocationBridge {
  static const MethodChannel _channel =
      MethodChannel('com.ecut.campuspocket/location');

  static Future<({double latitude, double longitude})?>
      getCurrentLocation() async {
    try {
      final raw = await _channel
          .invokeMethod<Map<dynamic, dynamic>>('getCurrentLocation');
      if (raw == null) return null;
      final lat = (raw['latitude'] as num?)?.toDouble();
      final lng = (raw['longitude'] as num?)?.toDouble();
      if (lat == null || lng == null) return null;
      return (latitude: lat, longitude: lng);
    } on MissingPluginException {
      return null;
    } catch (_) {
      return null;
    }
  }
}

/// iOS 原生 AVFoundation 离线二维码扫描器桥接。
class QrScannerBridge {
  static const MethodChannel _channel =
      MethodChannel('com.ecut.campuspocket/qr_scanner');

  static Future<String?> scanQr({String title = '扫描二维码'}) async {
    try {
      final result = await _channel.invokeMethod<String>(
        'scanQr',
        {'title': title},
      );
      if (result == null || result.trim().isEmpty) return null;
      return result.trim();
    } on MissingPluginException {
      return null;
    } catch (_) {
      return null;
    }
  }
}

/// iOS 原生 PHPickerViewController + Vision 离线中英文截图文字识别桥接。
///
/// 零第三方依赖、零相册全局权限申请、所有识别均在设备本地离线完成。
class OfflineOcrBridge {
  static const MethodChannel _channel =
      MethodChannel('com.ecut.campuspocket/ocr');

  static Future<String?> pickImageAndRecognizeText() async {
    try {
      final result =
          await _channel.invokeMethod<String>('pickImageAndRecognizeText');
      if (result == null) return null;
      return result.trim();
    } on MissingPluginException {
      return null;
    }
  }
}

/// iOS ActivityKit 灵动岛 / 锁屏实况活动原生通道封装。
///
/// 纯本地驱动，不依赖 APNs 远程推送。Dart 层仅传递课程倒计时元数据，
/// 灵动岛 Compact / Expanded 视图由 iOS Widget Extension 原生 SwiftUI 渲染。
class LiveActivityBridge {
  static const MethodChannel _channel =
      MethodChannel('com.ecut.campuspocket/live_activity');

  /// 启动课前倒计时 Live Activity。
  ///
  /// [isInClass] 为 `true` 表示已在上课中（倒计时目标是下课时刻），
  /// 原生侧据此切换「距上课 / 距下课」与「课前提醒 / 正在上课」文案。
  static Future<bool> startCourseCountdown({
    required String courseId,
    required String courseName,
    required String room,
    required String startClock,
    required int startTimestampMs,
    bool isInClass = false,
  }) async {
    try {
      final ok = await _channel.invokeMethod<bool>('start', {
        'courseId': courseId,
        'courseName': courseName,
        'room': room,
        'startClock': startClock,
        'startTimestampMs': startTimestampMs,
        'isInClass': isInClass,
      });
      return ok == true;
    } on MissingPluginException {
      return false;
    } catch (_) {
      return false;
    }
  }

  /// 更新当前进行中的课前倒计时 Live Activity。
  static Future<bool> updateCourseCountdown({
    required String courseName,
    required String room,
    required String startClock,
    required int startTimestampMs,
    bool isInClass = false,
  }) async {
    try {
      final ok = await _channel.invokeMethod<bool>('update', {
        'courseName': courseName,
        'room': room,
        'startClock': startClock,
        'startTimestampMs': startTimestampMs,
        'isInClass': isInClass,
      });
      return ok == true;
    } on MissingPluginException {
      return false;
    } catch (_) {
      return false;
    }
  }

  /// 结束所有课前倒计时 Live Activity。
  static Future<void> endCourseCountdown() async {
    try {
      await _channel.invokeMethod<bool>('end');
    } on MissingPluginException {
      // 非 iOS 16.2+ 或测试环境忽略
    } catch (_) {}
  }

  /// 查询 iOS 系统是否已允许当前 App 展示「实时活动」。
  static Future<bool> areActivitiesEnabled() async {
    try {
      final enabled = await _channel.invokeMethod<bool>('checkPermission');
      return enabled == true;
    } on MissingPluginException {
      return false;
    } catch (_) {
      return false;
    }
  }

  /// 引导跳转至 iOS 系统「设置 -> 冻小梨」页面开启实时活动权限。
  static Future<void> openAppSettings() async {
    try {
      await _channel.invokeMethod<bool>('openSettings');
    } on MissingPluginException {
      // 非 iOS 环境忽略
    } catch (_) {}
  }

  /// 最小可验证闭环示例数据流：一键触发 15 分钟课前倒计时。
  static Future<bool> startSampleCountdown() {
    final targetMs = DateTime.now()
        .add(const Duration(minutes: 15))
        .millisecondsSinceEpoch;
    return startCourseCountdown(
      courseId: 'sample_gnss_15m',
      courseName: 'GNSS 原理与应用',
      room: '广兰校园 3-608',
      startClock: '14:00',
      startTimestampMs: targetMs,
    );
  }
}
