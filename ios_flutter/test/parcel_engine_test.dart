import 'dart:convert';

import 'package:campuspocket_ios/core/campus_endpoints.dart';
import 'package:campuspocket_ios/data/parcel/carrier_detector.dart';
import 'package:campuspocket_ios/data/parcel/parcel_deep_link.dart';
import 'package:campuspocket_ios/data/parcel/parcel_identity_web_policy.dart';
import 'package:campuspocket_ios/data/parcel/parcel_merger.dart';
import 'package:campuspocket_ios/data/parcel/parcel_models.dart';
import 'package:campuspocket_ios/data/parcel/parcel_preferences.dart';
import 'package:campuspocket_ios/data/parcel/parcel_repository.dart';
import 'package:campuspocket_ios/data/parcel/parcel_rules.dart';
import 'package:campuspocket_ios/data/parcel/parcel_station_grouper.dart';
import 'package:campuspocket_ios/data/parcel/parcel_text_parser.dart';
import 'package:campuspocket_ios/data/parcel/parcel_tracking_client.dart';
import 'package:campuspocket_ios/data/parcel/parcel_web_track_extractor.dart';
import 'package:campuspocket_ios/data/parcel/station_normalizer.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  final rules = ParcelRules.defaults;
  final normalizer = StationNormalizer(rules.defaultStationAliases);
  final parser = ParcelTextParser(rules, stationNormalizer: normalizer);
  final detector = CarrierDetector(rules);
  final merger = ParcelMerger(normalizer: normalizer);
  const t0 = 1700000000000;
  const hour = 3600000;

  group('默认规则与承运商识别', () {
    test('内置规则与 Android 同源：平台入口、承运商与别名均可用', () {
      expect(rules.isUsable(), isTrue);
      expect(rules.provider('taobao_cainiao')?.entryUrl, isNotEmpty);
      expect(rules.provider('pdd')?.fallbackSchemes, isNotEmpty);
      expect(rules.carrier('SF')?.requiresPhoneTail4, isTrue);
      expect(rules.carriers.length, greaterThanOrEqualTo(12));
      expect(rules.kuaidi100Code('ZTO'), 'zhongtong');
    });

    test('前缀、完整正则与纯数字碰撞候选', () {
      final sf = detector.detect('SF 1234 5678 9012 3');
      expect(sf.normalizedTrackingNo, 'SF1234567890123');
      expect(sf.carrierCode, 'SF');
      expect(sf.requiresPhoneTail4, isTrue);

      expect(detector.detect('YT1234567890123').carrierCode, 'YTO');
      expect(detector.detect('EA123456789CN').carrierCode, 'EMS');

      final zto = detector.detect('753123456789');
      expect(zto.normalizedTrackingNo, '753123456789');
      expect(zto.carrierCode, 'ZTO');
      expect(zto.candidates, ['ZTO']);
      expect(zto.ambiguous, isFalse);

      // 77 开头同时命中中通与申通 → 不得武断认定。
      final collision = detector.detect('773123456789');
      expect(collision.carrierCode, isNull);
      expect(collision.candidates, containsAll(['ZTO', 'STO']));
      expect(collision.ambiguous, isTrue);

      // 纯数字无明确规则时回退到默认候选组。
      final fallback = detector.detect('123456789012');
      expect(fallback.carrierCode, isNull);
      expect(fallback.candidates, ['ZTO', 'STO', 'YD', 'EMS']);
      expect(fallback.ambiguous, isTrue);
    });

    test('尾号与手机后 4 位规范化', () {
      expect(CarrierDetector.tail4Of('YT1234567890123'), '0123');
      expect(CarrierDetector.normalizePhoneTail4(' 1234 '), '1234');
      expect(CarrierDetector.normalizePhoneTail4('0123'), '0123');
      expect(CarrierDetector.normalizePhoneTail4('12-34'), '1234');
      expect(CarrierDetector.normalizePhoneTail4('138-1234-5678'), isNull);
      expect(CarrierDetector.normalizePhoneTail4('123'), isNull);
    });
  });

  group('短信 / 通知取件码解析', () {
    test('菜鸟驿站短信：取件码、归一化驿站、平台与手机尾号', () {
      final notice = parser.parseSingle(
        '【菜鸟驿站】您的包裹已到东华理工广兰校区菜鸟驿站，请凭取件码 1-2-304 到站取件，'
        '取件时间09:00-21:00，手机尾号1234',
      );
      expect(notice, isNotNull);
      expect(notice!.pickupCode, '1-2-304');
      expect(notice.stationName, '广兰校区菜鸟驿站');
      expect(notice.stationRawName, '东华理工广兰校区菜鸟驿站');
      expect(notice.platform, ParcelPlatform.taobaoCainiao);
      expect(notice.phoneTail4, '1234');
      expect(notice.carrierCode, isNull);
      expect(notice.isPickupReady, isTrue);
    });

    test('多多驿站、丰巢、速递易与顺丰模板', () {
      final pdd = parser.parseSingle(
        '【多多驿站】您有快递已到东华理工大学南区多多驿站，取件码：A12-304，请及时取件。拼多多',
      );
      expect(pdd!.pickupCode, 'A12-304');
      expect(pdd.stationName, '南区多多驿站');
      expect(pdd.platform, ParcelPlatform.pdd);

      final hive = parser.parseSingle(
        '【丰巢】您的快递已到东华理工广兰校区丰巢快递柜，取件码12345678，请及时取件',
      );
      expect(hive!.pickupCode, '12345678');
      expect(hive.stationName, '广兰校区丰巢快递柜');

      final easy = parser.parseSingle(
        '【中邮速递易】您的包裹已存放至北门速递易快递柜，提货码 6-8-1234，请凭码取件',
      );
      expect(easy!.pickupCode, '6-8-1234');
      expect(easy.stationName, '北门中邮速递易');

      final sf = parser.parseSingle(
        '【顺丰速运】您的快件已到达东华理工北门丰巢快递柜，请凭取件码 3-4-5678 领取',
      );
      expect(sf!.pickupCode, '3-4-5678');
      expect(sf.stationName, '北门丰巢快递柜');
      expect(sf.carrierCode, 'SF');
    });

    test('一条短信多取件码拆分、全角数字与单号尾号', () {
      final multiple = parser.parse(
        '【菜鸟驿站】您的包裹已到广兰校区菜鸟驿站，凭取件码 1-2-304、1-2-305 取件',
      );
      expect(multiple.map((e) => e.pickupCode), ['1-2-304', '1-2-305']);
      expect(multiple.every((e) => e.stationName == '广兰校区菜鸟驿站'), isTrue);

      final fullWidth = parser.parseSingle(
        '【菜鸟驿站】您的包裹已到南区菜鸟驿站，取件码：１２－３－４５６７，请及时取件',
      );
      expect(fullWidth!.pickupCode, '12-3-4567');

      final tracking = parser.parseSingle(
        '【中通快递】您的快递 753123456789 已到南区菜鸟驿站，取件码 3-4-5678，手机尾号1234',
      );
      expect(tracking!.trackingNo, '753123456789');
      expect(tracking.trackingTail4, '6789');
      expect(tracking.carrierCode, 'ZTO');
      expect(tracking.phoneTail4, '1234');

      final tailOnly = parser.parseSingle(
        '【顺丰速运】您的快件已到北门丰巢快递柜，单号后4位 9012，取件码 1-2-304，请凭码领取',
      );
      expect(tailOnly!.trackingNo, isNull);
      expect(tailOnly.trackingTail4, '9012');
      expect(tailOnly.carrierCode, 'SF');
    });

    test('拒收验证码 / 银行 / 营销，非取件文本不误报', () {
      const rejected = [
        '【京东快递】您的验证码是 123456，请勿泄露给他人',
        '【菜鸟驿站】您的取件码验证码 1-2-304，请勿泄露',
        '【某银行】您的快递联名信用卡已到，取件码 123456，消费提醒',
        '【菜鸟】快递优惠券大放送，点击领取取件码红包 1-2-304',
        '【拼多多】快递抽奖活动中奖啦，取件码 123456 元现金红包',
        '明天下午三点开会，请带好笔记本',
        '【某电商】您的订单已发货，物流单号SF1234567890123',
      ];
      for (final text in rejected) {
        expect(parser.parse(text), isEmpty, reason: '应拒收：$text');
      }
      // 明确到站但无驿站名也不入库。
      expect(parser.parse('您的包裹已到达，请及时取件'), isEmpty);
    });

    test('日期、热线、订单号与手机号不会被误当取件码或运单号', () {
      final notices = parser.parse(
        '【丰巢】您的快递已到北门丰巢快递柜，取件码 1-2-304，取件时间2024-01-10 09:00-21:00，'
        '客服电话400-800-8888，订单号123456789012，手机号13800138000',
      );
      expect(notices.length, 1);
      expect(notices.single.pickupCode, '1-2-304');
      expect(notices.single.trackingNo, isNull);
      expect(notices.single.carrierCode, isNull);
    });
  });

  group('查单轨迹解析（核销归档权归用户）', () {
    String kuaidiJson(List<String> contexts, {String? state = '0'}) {
      return jsonEncode({
        'message': 'ok',
        'status': '200',
        if (state != null) 'state': state,
        'data': [
          for (final context in contexts)
            {
              'ftime': '2026-12-23 10:00:00',
              'context': context,
            },
        ],
      });
    }

    ParcelTrackingClient clientWith(String body) => ParcelTrackingClient(
          rules: rules,
          fetch: (url) async => body,
          now: () => t0,
        );

    Future<TrackingSnapshot?> snapshotFor(
      String context, {
      String? state = '0',
    }) {
      return clientWith(kuaidiJson([context], state: state)).query(
        'YT1234567890123',
        carrierCode: 'YTO',
        phoneTail4: '1234',
      );
    }

    test('state=3 且轨迹含驿站代收 / 取件码 → 待取而非自动归档', () async {
      final snapshot = await snapshotFor(
        '快件已到达【东华理工广兰校区菜鸟驿站】，请凭取件码 1-2-304 取件',
        state: '3',
      );
      expect(snapshot, isNotNull);
      expect(snapshot!.status, ParcelStatus.readyForPickup);
      expect(snapshot.status, isNot(ParcelStatus.pickedUp));
      expect(snapshot.pickupCode, '1-2-304');
      expect(snapshot.stationName, '广兰校区菜鸟驿站');
    });

    test('state=3 且普通签收文案 → 保持 inTransit，绝不自动归档', () async {
      const context = '快件已签收，签收人：门卫代签';
      final snapshot = await snapshotFor(context, state: '3');
      expect(snapshot, isNotNull);
      expect(snapshot!.status, ParcelStatus.inTransit);
      expect(snapshot.status, isNot(ParcelStatus.pickedUp));
      // 最新轨迹完整展示给用户，由用户手动核销。
      expect(snapshot.lastTrackSummary, context);
      expect(snapshot.pickupCode, isNull);
    });

    test('派送中推进到 outForDelivery；最新轨迹驿站入库优先于 state=5', () async {
      final delivering = await snapshotFor('快件正在派送中，请保持电话畅通', state: '5');
      expect(delivering!.status, ParcelStatus.outForDelivery);

      final inbound = await snapshotFor(
        '快件已到达【东华理工北门丰巢快递柜】，请凭取件码 3-4-5678 取件',
        state: '5',
      );
      expect(inbound!.status, ParcelStatus.readyForPickup);
    });

    test('蜜罐假轨迹（000-0000-0001 / 揽收员小周 / 多营业点重复揽收）一律返回 null', () async {
      final patterns = <List<String>>[
        ['快件已由【南昌青山湖测试营业点】揽收，揽收员：小周 000-0000-0001'],
        ['快件已由【测试营业点】揽收，揽收员:小周'],
        [
          '快件已由【A营业点】揽收',
          '快件已由【B营业点】揽收',
          '快件已到达【测试分拨中心】',
        ],
      ];
      for (final tracks in patterns) {
        expect(isHoneypotTracks(tracks), isTrue, reason: '$tracks');
        final client = ParcelTrackingClient(
          rules: rules,
          fetch: (url) async =>
              url.contains('kuaidi100.com/query') ? kuaidiJson(tracks) : null,
          now: () => t0,
        );
        final snapshot = await client.query(
          'YT1234567890123',
          carrierCode: 'YTO',
          phoneTail4: '1234',
        );
        expect(snapshot, isNull, reason: '命中蜜罐必须熔断：$tracks');
      }
      expect(
        isHoneypotTracks(['快件已到达【东华理工广兰校区菜鸟驿站】']),
        isFalse,
      );
    });

    test('status=200 但仅含查无结果类空响应返回 null', () async {
      for (final marker in ['查无结果', '暂无物流信息', '暂无轨迹', '无此单号']) {
        expect(isNoResultOnly([marker]), isTrue, reason: marker);
        final snapshot = await clientWith(kuaidiJson([marker])).query(
          'YT1234567890123',
          carrierCode: 'YTO',
          phoneTail4: '1234',
        );
        expect(snapshot, isNull, reason: '仅含 $marker 的响应必须返回 null');
      }
      expect(
        isNoResultOnly(['快件已到达【东华理工广兰校区菜鸟驿站】']),
        isFalse,
      );
    });

    test('真实中通/顺丰轨迹正常解析，预热 Cookie 与浏览器请求头齐全', () async {
      final requests = <({String url, Map<String, String> headers})>[];
      final client = ParcelTrackingClient(
        rules: rules,
        now: () => t0,
        requestFetcher: (url, headers) async {
          requests.add((url: url, headers: Map<String, String>.from(headers)));
          if (url == 'https://m.kuaidi100.com/') {
            return const ParcelFetchResult(
              statusCode: 200,
              body: '<html><body>home</body></html>',
              setCookies: ['acw_tc=session-123; Path=/; Domain=.kuaidi100.com'],
            );
          }
          if (url.contains('type=zhongtong') &&
              url.contains('postid=ZTO123456789012')) {
            return ParcelFetchResult(
              statusCode: 200,
              body: kuaidiJson([
                '快件已到达【东华理工广兰校区菜鸟驿站】，请凭取件码 2-3-456 取件',
                '快件已由【南昌转运中心】揽收',
              ]),
            );
          }
          if (url.contains('type=shunfeng') &&
              url.contains('postid=SF1234567890123')) {
            return ParcelFetchResult(
              statusCode: 200,
              body: kuaidiJson(['快件已签收，签收人：本人'], state: '3'),
            );
          }
          return const ParcelFetchResult(statusCode: 503, body: '');
        },
      );

      final zto = await client.query(
        'ZTO123456789012',
        carrierCode: 'ZTO',
        phoneTail4: '5678',
      );
      expect(zto, isNotNull);
      expect(zto!.carrierCode, 'ZTO');
      expect(zto.sourceName, 'kuaidi100-json');
      expect(zto.pickupCode, '2-3-456');
      expect(zto.lastTracks.length, 2);

      final sf = await client.query(
        'SF1234567890123',
        carrierCode: 'SF',
        phoneTail4: '0123',
      );
      expect(sf, isNotNull);
      expect(sf!.status, ParcelStatus.inTransit);

      // Cookie 已缓存：第二次查询不再重复预热。
      expect(requests.length, 3);
      expect(requests[0].url, 'https://m.kuaidi100.com/');
      expect(
        requests[1].url,
        'https://m.kuaidi100.com/query?type=zhongtong&postid=ZTO123456789012'
        '&id=1&valicode=&temp=0.5&phone=5678',
      );
      expect(
        requests[2].url,
        'https://m.kuaidi100.com/query?type=shunfeng&postid=SF1234567890123'
        '&id=1&valicode=&temp=0.5&phone=0123',
      );

      final headers = requests[1].headers;
      expect(headers['Cookie'], 'acw_tc=session-123');
      expect(headers['Referer'], 'https://m.kuaidi100.com/');
      expect(headers['Origin'], 'https://m.kuaidi100.com');
      expect(headers['X-Requested-With'], 'XMLHttpRequest');
      expect(headers['Accept'], 'application/json, text/javascript, */*; q=0.01');
      expect(headers['Accept-Language'], 'zh-CN,zh;q=0.9');
      expect(headers['User-Agent'], CampusEndpoints.mobileBrowserUserAgent);
      expect(headers['User-Agent'], startsWith('Mozilla/5.0'));
      expect(headers['User-Agent'], isNot(contains('CampusPocket')));
      expect(requests[2].headers['Cookie'], 'acw_tc=session-123');
    });

    test('主源命中蜜罐自动切换到 www 备选源', () async {
      final urls = <String>[];
      final client = ParcelTrackingClient(
        rules: rules,
        now: () => t0,
        requestFetcher: (url, headers) async {
          urls.add(url);
          if (url.contains('m.kuaidi100.com/query')) {
            return ParcelFetchResult(
              statusCode: 200,
              body: kuaidiJson(['快件已由【假营业点】揽收，揽收员：小周 000-0000-0001']),
            );
          }
          if (url.contains('www.kuaidi100.com/query')) {
            return ParcelFetchResult(
              statusCode: 200,
              body: kuaidiJson(['快件已从【南昌转运中心】发出，下一站【广兰校区】']),
            );
          }
          return const ParcelFetchResult(statusCode: 503, body: '');
        },
      );
      final snapshot = await client.query(
        'YT1234567890123',
        carrierCode: 'YTO',
        phoneTail4: '1234',
      );
      expect(snapshot, isNotNull);
      expect(snapshot!.sourceName, 'kuaidi100-json-basic');
      expect(snapshot.lastTrackSummary, contains('南昌转运中心'));
      expect(urls.last, startsWith('https://www.kuaidi100.com/query?'));
      expect(urls.last, contains('type=yuantong'));
      expect(urls.last, contains('postid=YT1234567890123'));
      expect(urls.last, contains('resultv2=1'));
      expect(urls.last, contains('phone=1234'));
    });

    test('H5 兜底 URL 使用 result.jsp，无承运商时不附带空 com', () {
      final client = ParcelTrackingClient(rules: rules);
      expect(
        client.fallbackH5Url('SF 1234 5678 90123'),
        'https://m.kuaidi100.com/result.jsp?nu=SF1234567890123&com=shunfeng',
      );
      expect(
        client.fallbackH5Url('YT1234567890123', carrierCode: 'YTO'),
        'https://m.kuaidi100.com/result.jsp?nu=YT1234567890123&com=yuantong',
      );
      expect(
        client.fallbackH5Url('ABC12345678'),
        'https://m.kuaidi100.com/result.jsp?nu=ABC12345678',
      );
    });
  });

  group('三级去重合单', () {
    ParcelRecord ready({
      String id = 'new',
      String? pickupCode = '1-2-304',
      String? station = '南区菜鸟驿站',
      int? arrivedAt,
      int? updatedAt,
      String? trackingNo,
      String? tail4,
      String? carrier,
      ParcelPlatform platform = ParcelPlatform.other,
      ParcelStatus status = ParcelStatus.readyForPickup,
    }) {
      final arrived = arrivedAt ?? t0;
      return ParcelRecord(
        id: id,
        trackingNo: trackingNo,
        trackingTail4: tail4,
        carrierCode: carrier,
        platform: platform,
        pickupCode: pickupCode,
        stationName: station,
        status: status,
        arrivedAt: arrived,
        rawSource: ParcelRawSource.notification,
        createdAt: t0,
        updatedAt: updatedAt ?? arrived,
      );
    }

    ParcelRecord transit({
      String id = 'old',
      String? trackingNo = 'YT1234567890123',
      String? carrier = 'YTO',
      ParcelStatus status = ParcelStatus.inTransit,
      int? updatedAt,
    }) {
      return ParcelRecord(
        id: id,
        trackingNo: trackingNo,
        trackingTail4: CarrierDetector.tail4Of(trackingNo),
        carrierCode: carrier,
        status: status,
        rawSource: ParcelRawSource.manual,
        createdAt: t0,
        updatedAt: updatedAt ?? t0,
      );
    }

    ParcelMergeUpdated updated(ParcelMergeOutcome outcome) {
      expect(outcome, isA<ParcelMergeUpdated>());
      return outcome as ParcelMergeUpdated;
    }

    test('① 完整单号强匹配并推进到待取', () {
      final existing = transit();
      final incoming = ready(
        trackingNo: 'YT 1234 5678 90123',
        carrier: 'YTO',
        pickupCode: 'a12-304',
        station: '菜鸟驿站（东华理工南区店）',
        arrivedAt: t0 + hour,
      );
      final outcome = updated(merger.merge([existing], incoming, now: t0 + hour));
      expect(outcome.matchedBy, ParcelMatchLevel.trackingNo);
      final merged = outcome.record;
      expect(merged.id, 'old');
      expect(merged.trackingNo, 'YT1234567890123');
      expect(merged.trackingTail4, '0123');
      expect(merged.carrierCode, 'YTO');
      expect(merged.pickupCode, 'A12-304');
      expect(merged.stationName, '南区菜鸟驿站');
      expect(merged.status, ParcelStatus.readyForPickup);
      expect(merged.arrivedAt, t0 + hour);
      expect(merged.rawSource, ParcelRawSource.manual);
    });

    test('已核销不回退；核销后不同取件码的新到站视为新包裹', () {
      final picked = transit(
        status: ParcelStatus.pickedUp,
        updatedAt: t0 + 4 * hour,
      ).copyWith(
        pickupCode: 'A12-304',
        stationName: '南区菜鸟驿站',
        arrivedAt: t0,
        pickedUpAt: t0 + 4 * hour,
      );
      final duplicate = ready(
        pickupCode: 'A12-304',
        arrivedAt: t0 + hour,
        updatedAt: t0 + hour,
      );
      final merged = updated(
        merger.merge([picked], duplicate, now: t0 + 5 * hour),
      ).record;
      expect(merged.status, ParcelStatus.pickedUp);
      expect(merged.pickedUpAt, t0 + 4 * hour);
      expect(merged.pickupCode, 'A12-304');

      final fresh = ready(
        pickupCode: 'B12-304',
        arrivedAt: t0 + 6 * hour,
        updatedAt: t0 + 6 * hour,
      );
      final outcome = merger.merge([picked], fresh, now: t0 + 6 * hour);
      expect(outcome, isA<ParcelMergeInserted>());
      expect(outcome.record.pickupCode, 'B12-304');
    });

    test('合单绝不把未核销记录自动变成已取', () {
      // 查单 / 第三方通知即便带已签收状态，合单也维持原状态；核销只由用户手动产生。
      final existing = transit(
        status: ParcelStatus.readyForPickup,
        updatedAt: t0 + hour,
      );
      final incoming = ready(
        trackingNo: 'YT1234567890123',
        carrier: 'YTO',
        status: ParcelStatus.pickedUp,
        arrivedAt: t0 + hour,
        updatedAt: t0 + 2 * hour,
      );
      final merged = updated(
        merger.merge([existing], incoming, now: t0 + 2 * hour),
      ).record;
      expect(merged.status, ParcelStatus.readyForPickup);

      final inTransit = transit(updatedAt: t0);
      final stillTransit = updated(
        merger.merge([inTransit], incoming, now: t0 + 2 * hour),
      ).record;
      expect(stillTransit.status, ParcelStatus.inTransit);

      // 用户手动核销过的记录仍保持已取，不回退。
      final picked = existing.copyWith(
        status: ParcelStatus.pickedUp,
        pickedUpAt: t0 + 3 * hour,
      );
      final keepPicked = updated(
        merger.merge(
          [picked],
          ready(
            trackingNo: 'YT1234567890123',
            carrier: 'YTO',
            updatedAt: t0 + 4 * hour,
          ),
          now: t0 + 4 * hour,
        ),
      ).record;
      expect(keepPicked.status, ParcelStatus.pickedUp);
      expect(keepPicked.pickedUpAt, t0 + 3 * hour);
    });

    test('② 尾号 + 承运商合并在途记录；承运商冲突不合单', () {
      final existing = transit(trackingNo: 'SF1234567890123', carrier: 'SF');
      final incoming = ready(
        trackingNo: null,
        tail4: '0123',
        carrier: 'SF',
        pickupCode: '3-4-5678',
        station: '东华理工北门丰巢快递柜',
        arrivedAt: t0 + hour,
      );
      final outcome = updated(merger.merge([existing], incoming, now: t0 + hour));
      expect(outcome.matchedBy, ParcelMatchLevel.tail4AndCarrier);
      expect(outcome.record.id, 'old');
      expect(outcome.record.trackingNo, 'SF1234567890123');
      expect(outcome.record.pickupCode, '3-4-5678');
      expect(outcome.record.stationName, '北门丰巢快递柜');
      expect(outcome.record.status, ParcelStatus.readyForPickup);

      final conflict = incoming.copyWith(carrierCode: 'ZTO');
      expect(
        merger.merge([existing], conflict, now: t0 + hour),
        isA<ParcelMergeInserted>(),
      );
      final noCarrier = ready(
        trackingNo: null,
        tail4: '0123',
        carrier: null,
        pickupCode: '3-4-5678',
        station: '东华理工北门丰巢快递柜',
        arrivedAt: t0 + hour,
      );
      expect(
        merger.merge([existing], noCarrier, now: t0 + hour),
        isA<ParcelMergeUpdated>(),
      );
    });

    test('③ 24h 同码同驿站去重；超出时间窗或驿站不同不合单', () {
      final sms = transit(trackingNo: null, carrier: null).copyWith(
        id: 'sms',
        status: ParcelStatus.readyForPickup,
        pickupCode: '1-2-304',
        stationName: '广兰校区菜鸟驿站',
        rawSource: ParcelRawSource.sms,
        arrivedAt: t0,
        phoneTail4: '1234',
      );
      final push = ready(
        station: '菜鸟驿站(东华理工广兰校区店)',
        arrivedAt: t0 + 2 * hour,
      );
      final outcome = updated(merger.merge([sms], push, now: t0 + 2 * hour));
      expect(outcome.matchedBy, ParcelMatchLevel.pickupCodeWindow);
      expect(outcome.record.id, 'sms');
      expect(outcome.record.rawSource, ParcelRawSource.sms);
      expect(outcome.record.phoneTail4, '1234');
      expect(outcome.record.arrivedAt, t0);

      expect(
        merger.merge([sms], push.copyWith(arrivedAt: t0 + 25 * hour), now: t0 + 25 * hour),
        isA<ParcelMergeInserted>(),
      );
      expect(
        merger.merge(
          [sms],
          push.copyWith(stationName: '北门菜鸟驿站', arrivedAt: t0 + hour),
          now: t0 + hour,
        ),
        isA<ParcelMergeInserted>(),
      );

      final noStation = sms.copyWith(stationName: null, stationRawName: null);
      final filled = updated(
        merger.merge([noStation], push, now: t0 + hour),
      ).record;
      expect(filled.stationName, '广兰校区菜鸟驿站');
    });

    test('用户自定义驿站别名覆盖并合并不同写法', () {
      final customNormalizer = normalizer.withUserAliases({
        '南区菜鸟驿站': '南苑驿站',
        '南区兔喜快递超市': '南苑驿站',
      });
      final customMerger = ParcelMerger(normalizer: customNormalizer);
      final existing = ready(id: 'c', station: '南区菜鸟驿站', pickupCode: 'Q-1-100');
      final incoming = ready(
        id: 'd',
        station: '南区兔喜快递超市',
        pickupCode: 'Q-1-100',
        arrivedAt: t0 + hour,
      );
      final outcome = updated(customMerger.merge([existing], incoming, now: t0 + hour));
      expect(outcome.record.stationName, '南苑驿站');
      expect(outcome.record.id, 'c');
    });
  });

  group('驿站归一化与分组', () {
    test('省市前缀、学校噪声、品牌地点重组', () {
      expect(normalizer.normalize('江西省南昌市青山湖区广兰校区菜鸟驿站'), '广兰校区菜鸟驿站');
      expect(normalizer.normalize('【南区】菜鸟驿站'), '南区菜鸟驿站');
      expect(normalizer.normalize('兔喜生活'), '兔喜快递超市');
      expect(normalizer.normalize('丰巢智能柜'), '丰巢快递柜');
      expect(normalizer.normalize(''), '');
    });

    test('按物理驿站聚合待取，标题与身份码平台选择', () {
      final pending = [
        ParcelRecord(
          id: '1',
          stationName: '南区菜鸟驿站',
          pickupCode: '1-2-304',
          platform: ParcelPlatform.taobaoCainiao,
          status: ParcelStatus.readyForPickup,
          arrivedAt: t0,
        ),
        ParcelRecord(
          id: '2',
          stationName: '南区菜鸟驿站',
          pickupCode: '1-2-305',
          platform: ParcelPlatform.pdd,
          status: ParcelStatus.readyForPickup,
          arrivedAt: t0 + hour,
        ),
        ParcelRecord(
          id: '3',
          stationName: '北门多多驿站',
          pickupCode: '9-9-999',
          platform: ParcelPlatform.taobaoCainiao,
          status: ParcelStatus.readyForPickup,
          arrivedAt: t0 + 2 * hour,
        ),
      ];
      final groups = ParcelStationGrouper.group(pending);
      expect(groups.length, 2);
      expect(groups.first.title, '北门多多驿站 · 待取 1 件');
      expect(
        ParcelStationGrouper.identityProviderForGroup(groups.first),
        ParcelStationGrouper.providerPdd,
      );
      expect(
        ParcelStationGrouper.identityProviderForGroup(groups.last),
        ParcelStationGrouper.providerTaobao,
      );
      expect(
        ParcelStationGrouper.reminderSummary(pending),
        '待取 3 件 · 北门多多驿站 9-9-999',
      );
    });
  });

  group('iOS 快捷指令深链', () {
    test('import 深链解码 text 与 source', () {
      final text =
          '【菜鸟驿站】您的包裹已到南区菜鸟驿站，取件码 1-2-304，手机尾号1234';
      final url =
          'campuspocket://parcel/import?source=ios_shortcut&text=${Uri.encodeQueryComponent(text)}';
      final result = ParcelDeepLink.parse(url);
      expect(result, isNotNull);
      expect(result!.kind, ParcelDeepLinkKind.import);
      expect(result.source, 'ios_shortcut');
      expect(result.text, text);
      expect(ParcelDeepLink.routeFor(url), '/parcel');
    });

    test('home / codes / provider 参数与非法链接', () {
      expect(
        ParcelDeepLink.parse('campuspocket://parcel/home')?.kind,
        ParcelDeepLinkKind.home,
      );
      final codes = ParcelDeepLink.parse('campuspocket://parcel/codes?provider=PDD');
      expect(codes?.kind, ParcelDeepLinkKind.codes);
      expect(codes?.provider, 'pdd');
      expect(
        ParcelDeepLink.routeFor('campuspocket://parcel/codes?provider=pdd'),
        '/parcel/codes?focus=pdd',
      );
      expect(ParcelDeepLink.parse('https://example.com/parcel'), isNull);
      expect(ParcelDeepLink.parse('campuspocket://parcel/unknown'), isNull);
      expect(ParcelDeepLink.parse(''), isNull);
    });
  });

  group('身份码 WebView 登录页识别', () {
    test('拼多多主入口使用 mobile.yangkeduo.com 正式域', () {
      final pdd = rules.provider('pdd');
      expect(pdd, isNotNull);
      expect(
        pdd!.entryUrl,
        'https://mobile.yangkeduo.com/mdkd/package?tab=ID_CODE',
      );
      expect(
        pdd.alternateEntryUrls,
        contains('https://m.pinduoduo.net/mdkd/package?tab=ID_CODE'),
      );
      expect(ParcelIdentityWebPolicy.entryUrls(pdd).first, pdd.entryUrl);
    });

    test('淘宝与拼多多登录 / 验证页识别为需要跳过的页面', () {
      final loginUrls = [
        'https://login.m.taobao.com/msg/login.htm',
        'https://login.taobao.com/member/login.jhtml',
        'https://passport.taobao.com/auth/login',
        'https://passport.m.taobao.com/login',
        'https://mobile.yangkeduo.com/login.html?from=identity',
        'https://www.taobao.com/member/login.jhtml',
        'https://member.taobao.com/auth/login?from=identity',
        'https://mobile.yangkeduo.com/oauth/authorize',
        'https://h5api.m.taobao.com/captcha/verify',
        'http://login.m.taobao.com/login',
      ];
      for (final url in loginUrls) {
        expect(
          ParcelIdentityWebPolicy.isLoginOrAuthUrl(url),
          isTrue,
          reason: '应识别为登录/验证页：$url',
        );
      }
    });

    test('身份码页不被误判为登录页，登录页才跳过 CSS 注入', () {
      final identityUrls = [
        'https://market.m.taobao.com/app/cn-yz/multi-activity/authCode.html',
        'https://mobile.yangkeduo.com/mdkd/package?tab=ID_CODE',
        'https://m.pinduoduo.net/mdkd/package?tab=ID_CODE',
        'https://mobile.yangkeduo.com/mdkd/package?tab=ID_CODE&from=login',
      ];
      for (final url in identityUrls) {
        expect(
          ParcelIdentityWebPolicy.isLoginOrAuthUrl(url),
          isFalse,
          reason: '身份码页不应被当作登录页：$url',
        );
      }
      // 默认不注入任何裁剪 CSS：仅保留外置字段供未来按精准选择器热更新，
      // 避免宽泛通配符把淘宝弹窗正文隐藏成空壳白条。
      expect(rules.provider('pdd')!.injectCss, isEmpty);
      expect(rules.provider('taobao_cainiao')!.injectCss, isEmpty);
      expect(ParcelIdentityWebPolicy.isLoginOrAuthUrl(null), isFalse);
      expect(ParcelIdentityWebPolicy.isLoginOrAuthUrl(''), isFalse);
    });

    test('拼多多默认使用官方 App 一键直达，网页版仍可显式选择', () async {
      final prefs = ParcelPreferences();
      expect(prefs.pddOpenMode, PddOpenMode.scheme);
      expect(prefs.taobaoWebMode, isFalse);
      expect(PddOpenMode.fromStorage(null), PddOpenMode.scheme);
      expect(PddOpenMode.fromStorage('unknown'), PddOpenMode.scheme);
      expect(PddOpenMode.fromStorage('webview'), PddOpenMode.webview);

      await prefs.setTaobaoWebMode(true);
      expect(prefs.taobaoWebMode, isTrue);
    });

    test('淘宝 / 菜鸟直达入口保持主入口、支付宝、菜鸟顺序且 h5Url 已编码', () {
      final targets = ParcelIdentityWebPolicy.launchTargets(
        ParcelIdentityWebPolicy.providerTaobao,
        rules.provider('taobao_cainiao'),
      );
      expect(
        targets.map((t) => t.key).toList(),
        ['taobao', 'alipay', 'cainiao'],
      );
      final primary = targets.first;
      expect(primary.schemes.length, 2);
      expect(primary.schemes[0], startsWith('tbopen://m.taobao.com/tbopen/index.html?h5Url='));
      expect(primary.schemes[1], startsWith('taobao://m.taobao.com/tbopen/index.html?h5Url='));
      for (final url in primary.schemes) {
        expect(
          url,
          endsWith(
            'h5Url=https%3A%2F%2Fmarket.m.taobao.com%2Fapp%2Fcn-yz%2Fmulti-activity%2FauthCode.html',
          ),
        );
        expect(url.contains('h5Url=https://'), isFalse);
      }
      expect(
        targets[1].schemes,
        ['alipays://platformapi/startapp?appId=20000754'],
      );
      expect(targets[2].schemes, ['cainiao://']);
    });

    test('拼多多一键直达保持四级兜底顺序', () {
      final targets = ParcelIdentityWebPolicy.launchTargets(
        ParcelIdentityWebPolicy.providerPdd,
        rules.provider('pdd'),
      );
      expect(targets.length, 1);
      expect(
        targets.single.schemes,
        [
          'pinduoduo://com.xunmeng.pinduoduo/mdkd/package?tab=ID_CODE',
          'pinduoduo://mdkd/package?tab=ID_CODE',
          'pinduoduo://',
        ],
      );
    });

    test('拼多多 Cookie 域覆盖主站与备用域', () {
      final domains =
          ParcelIdentityWebPolicy.cookieDomainsFor(ParcelIdentityWebPolicy.providerPdd);
      expect(
        domains,
        containsAll([
          'mobile.yangkeduo.com',
          'yangkeduo.com',
          'm.pinduoduo.net',
          'pinduoduo.com',
          'pinduoduo.net',
        ]),
      );
    });
  });

  group('历史蜜罐轨迹清理', () {
    const fakeSummary = '快件已由【假营业点】揽收，揽收员：小周 000-0000-0001';

    Future<ParcelPreferences> prefsWithFakeRecord() async {
      final prefs = ParcelPreferences();
      await prefs.saveRecords([
        ParcelRecord(
          id: 'legacy',
          trackingNo: 'YT1234567890123',
          trackingTail4: '0123',
          carrierCode: 'YTO',
          status: ParcelStatus.inTransit,
          lastTrackSummary: fakeSummary,
          lastTracks: [fakeSummary, '快件已由【另一个假营业点】揽收'],
          lastSyncedAt: 0,
          createdAt: t0,
          updatedAt: t0,
        ),
      ]);
      return prefs;
    }

    test('刷新失败也立即清掉已落库的蜜罐假轨迹', () async {
      final prefs = await prefsWithFakeRecord();
      final client = ParcelTrackingClient(
        rules: rules,
        requestFetcher: (url, headers) async =>
            const ParcelFetchResult(statusCode: 503, body: ''),
        now: () => t0,
      );
      final repo = ParcelRepository(
        preferences: prefs,
        rules: rules,
        trackingClient: client,
        now: () => t0,
      );
      await repo.load();
      final result = await repo.syncParcel(
        'legacy',
        force: true,
        at: t0 + hour,
      );
      expect(result, isNull);
      final cleaned = repo.getById('legacy')!;
      expect(cleaned.lastTrackSummary, isNull);
      expect(cleaned.lastTracks, isEmpty);
      final persisted = prefs.loadRecords().single;
      expect(persisted.lastTrackSummary, isNull);
      expect(persisted.lastTracks, isEmpty);
    });

    test('刷新成功时用真实轨迹替换旧假轨迹', () async {
      final prefs = await prefsWithFakeRecord();
      final client = ParcelTrackingClient(
        rules: rules,
        now: () => t0,
        requestFetcher: (url, headers) async {
          if (url == 'https://m.kuaidi100.com/') {
            return const ParcelFetchResult(
              statusCode: 200,
              body: '<html></html>',
              setCookies: ['acw_tc=session; Path=/'],
            );
          }
          if (url.contains('kuaidi100.com/query')) {
            return ParcelFetchResult(
              statusCode: 200,
              body: jsonEncode({
                'message': 'ok',
                'status': '200',
                'state': '0',
                'data': [
                  {
                    'ftime': '2026-12-23 10:00:00',
                    'context': '快件已到达【南区菜鸟驿站】，请凭取件码 1-2-304 取件',
                  },
                ],
              }),
            );
          }
          return const ParcelFetchResult(statusCode: 503, body: '');
        },
      );
      final repo = ParcelRepository(
        preferences: prefs,
        rules: rules,
        trackingClient: client,
        now: () => t0,
      );
      await repo.load();
      final updated = await repo.syncParcel(
        'legacy',
        force: true,
        at: t0 + hour,
      );
      expect(updated, isNotNull);
      expect(updated!.lastTrackSummary, contains('南区菜鸟驿站'));
      expect(updated.lastTracks, isNotEmpty);
      expect(updated.lastTracks.any((track) => track.contains('小周')), isFalse);
      final persisted = prefs.loadRecords().single;
      expect(persisted.lastTrackSummary, contains('南区菜鸟驿站'));
      expect(persisted.lastTracks.any((track) => track.contains('小周')), isFalse);
    });
  });

  group('网页查单真实排版提取', () {
    test('百度移动端正文在上、时间在下可连续配对', () {
      const pageText = '''
百度一下
【南昌市】快件已到达南昌中转部
2026-12-23 14:20:15
【南昌市】快件已离开南昌中转部，发往杭州
2026-12-23 08:05:00
''';
      final result = ParcelWebTrackExtractor.extract(pageText);
      expect(result, isNotNull);
      expect(result!.tracks.length, 2);
      expect(
        result.tracks[0],
        '2026-12-23 14:20:15 【南昌市】快件已到达南昌中转部',
      );
      expect(
        result.tracks[1],
        '2026-12-23 08:05:00 【南昌市】快件已离开南昌中转部，发往杭州',
      );
      expect(result.lastTrackSummary, '【南昌市】快件已到达南昌中转部');
    });

    test('时间与正文之间的短状态词记为前缀并继续取正文', () {
      const pageText = '''
12-23 14:20
运输中
快件离开杭州发往南昌
12-23 10:00 运输中 快件已到达杭州转运中心
''';
      final result = ParcelWebTrackExtractor.extract(pageText);
      expect(result, isNotNull);
      expect(result!.tracks.length, 2);
      expect(result.tracks[0], '12-23 14:20 [运输中] 快件离开杭州发往南昌');
      expect(result.tracks[1], '12-23 10:00 [运输中] 快件已到达杭州转运中心');
    });

    test('中文日期与今天/昨天/前天按 referenceDate 换算', () {
      const pageText = '''
12月23日 14:20
快件已从杭州发往南昌
昨天 18:30
快件已到达南昌中转部
前天 09:10
快件已由杭州营业点揽收
''';
      final result = ParcelWebTrackExtractor.extract(
        pageText,
        referenceDate: DateTime(2026, 12, 23),
      );
      expect(result, isNotNull);
      expect(result!.tracks.length, 3);
      expect(result.tracks[0], startsWith('12月23日 14:20 '));
      expect(result.tracks[1], startsWith('昨天 18:30 '));
      expect(result.tracks[2], startsWith('前天 09:10 '));
      expect(result.tracks[0], contains('快件已从杭州发往南昌'));
    });

    test('完整中文日期与正文末尾时间均可识别', () {
      const pageText = '''
2026年12月23日 14:20 快件已离开杭州发往南昌
快件已到达【南昌中转部】 2026-12-23 09:10
快件已从【杭州转运中心】发出 2026-12-23 08:00
''';
      final result = ParcelWebTrackExtractor.extract(pageText);
      expect(result, isNotNull);
      expect(result!.tracks.length, 3);
      expect(
        result.tracks[0],
        '2026年12月23日 14:20 快件已离开杭州发往南昌',
      );
      expect(result.tracks[1], '2026-12-23 09:10 快件已到达【南昌中转部】');
      expect(result.tracks[2], '2026-12-23 08:00 快件已从【杭州转运中心】发出');
    });

    test('百度移动端官方卡片：多行续写、进展更新于不产生空条、命中驿站推进待取', () {
      const pageText = '''
官方 申通快递单号查询 >
本服务由申通快递为您提供
已签收
快递单号：773458452646672
发件时间：2026-12-22 18:28:14
最新进展：2026-12-23 18:46:58 【驿站】包裹已签收！如有问题请联系：代收点18970945848，
您的快递已经妥投，投诉电话：950560。有事呼叫我，勿找平台，多一份感恩。
进展更新于2026-12-23 18:46:58
''';
      final result = ParcelWebTrackExtractor.extract(pageText);
      expect(result, isNotNull);
      expect(result!.tracks.length, 1);
      final track = result.tracks.first;
      expect(track, startsWith('2026-12-23 18:46:58 '));
      expect(track, contains('【驿站】包裹已签收'));
      expect(track, contains('代收点18970945848'));
      expect(track, contains('您的快递已经妥投'));
      expect(track, isNot(contains('进展更新于')));
      expect(track, isNot(contains('发件时间')));
      expect(result.lastTrackSummary, isNot(contains('进展更新于')));
      expect(result.status, ParcelStatus.readyForPickup);
      expect(result.status, isNot(ParcelStatus.pickedUp));
    });

    test('快递 100 H5 日期行 + 时间行 + 正文行', () {
      const pageText = '''
2026-12-23
14:20
快件已到达【东华理工广兰校区菜鸟驿站】，请凭取件码 1-2-304 取件
2026-12-22
09:10
快件已从【南昌转运中心】发出
''';
      final result = ParcelWebTrackExtractor.extract(pageText);
      expect(result, isNotNull);
      expect(result!.tracks.length, 2);
      expect(
        result.tracks[0],
        '2026-12-23 14:20 快件已到达【东华理工广兰校区菜鸟驿站】，请凭取件码 1-2-304 取件',
      );
      expect(result.tracks[1], '2026-12-22 09:10 快件已从【南昌转运中心】发出');
      expect(result.pickupCode, '1-2-304');
      expect(result.status, ParcelStatus.readyForPickup);
    });

    test('广告与快递 100 蜜罐不泄漏进轨迹', () {
      const pageText = '''
百度一下
下载APP 立即下载
相关推荐 揽收员：小周 000-0000-0001
2026-12-23 14:20 快件已从【南昌转运中心】发出
2026-12-22 09:10 快件已到达【东华理工广兰校区菜鸟驿站】，请凭取件码 1-2-304 取件
广告 快递100 快递查询 百度首页 登录 注册
''';
      final result = ParcelWebTrackExtractor.extract(pageText);
      expect(result, isNotNull);
      expect(result!.tracks.length, 2);
      for (final track in result.tracks) {
        expect(track.contains('下载APP'), isFalse);
        expect(track.contains('百度一下'), isFalse);
        expect(track.contains('相关推荐'), isFalse);
        expect(track.contains('广告'), isFalse);
        expect(track.contains('小周'), isFalse);
        expect(track.contains('000-0000-0001'), isFalse);
      }
      expect(result.status, ParcelStatus.readyForPickup);
    });
  });
}
