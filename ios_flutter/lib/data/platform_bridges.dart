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

/// iOS 亮码页屏幕亮度 / 防息屏原生通道封装。
///
/// 进入身份码亮码页时把 `UIScreen.main.brightness` 提到 0.95 并开启
/// `isIdleTimerDisabled`；退出 / 退后台立即恢复原始亮度与息屏策略。
class ScreenBrightnessBridge {
  static const MethodChannel _channel = MethodChannel(
    'com.ecut.campuspocket/screen',
  );

  static Future<void> setBrightness(double value) async {
    try {
      await _channel.invokeMethod<void>('setBrightness', {
        'value': value.clamp(0.0, 1.0),
      });
    } on MissingPluginException {
      // 非 iOS 或测试环境忽略
    } catch (_) {}
  }

  /// 恢复进入亮码页前保存的原始亮度。
  static Future<void> restoreBrightness() async {
    try {
      await _channel.invokeMethod<void>('restoreBrightness');
    } on MissingPluginException {
      // 非 iOS 或测试环境忽略
    } catch (_) {}
  }

  static Future<void> setKeepAwake(bool enabled) async {
    try {
      await _channel.invokeMethod<void>('setKeepAwake', {
        'enabled': enabled,
      });
    } on MissingPluginException {
      // 非 iOS 或测试环境忽略
    } catch (_) {}
  }

  /// 进入亮码页：提亮 + 保持常亮。
  static Future<void> raiseForIdentityCode() async {
    await setBrightness(0.95);
    await setKeepAwake(true);
  }

  /// 离开亮码页 / 退后台：恢复亮度 + 允许息屏。
  static Future<void> restoreAfterIdentityCode() async {
    await restoreBrightness();
    await setKeepAwake(false);
  }
}

/// iOS 快递深链（`campuspocket://parcel/...`）原生通道封装。
///
/// - 冷启动：`getInitialLink` 取出原生暂存的 URL；
/// - 运行中：原生通过 `open` 方法把新 URL 推给 Dart 侧已注册的回调。
class ParcelLinkBridge {
  static const MethodChannel _channel = MethodChannel(
    'com.ecut.campuspocket/parcel_links',
  );

  static Future<void> Function(String url)? _handler;

  /// 注册运行中深链回调；传 null 表示注销。
  static void setHandler(Future<void> Function(String url)? handler) {
    _handler = handler;
    try {
      _channel.setMethodCallHandler(handler == null ? null : _onCall);
    } on MissingPluginException {
      // 非 iOS 或测试环境忽略
    } catch (_) {}
  }

  static Future<dynamic> _onCall(MethodCall call) async {
    if (call.method == 'open') {
      final url = call.arguments?.toString() ?? '';
      final handler = _handler;
      if (url.isNotEmpty && handler != null) {
        try {
          await handler(url);
        } catch (_) {}
      }
    }
    return null;
  }

  /// 取出 App 冷启动时收到的深链 URL（消费一次）。
  static Future<String?> getInitialLink() async {
    try {
      final raw = await _channel.invokeMethod<String>('getInitialLink');
      final clean = raw?.trim() ?? '';
      return clean.isEmpty ? null : clean;
    } on MissingPluginException {
      return null;
    } catch (_) {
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
