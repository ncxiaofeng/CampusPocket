import 'package:campuspocket_ios/data/parcel/parcel_api_config.dart';
import 'package:campuspocket_ios/data/parcel/parcel_api_signatures.dart';
import 'package:campuspocket_ios/data/parcel/parcel_models.dart';
import 'package:campuspocket_ios/data/parcel/parcel_preferences.dart';
import 'package:campuspocket_ios/data/parcel/parcel_repository.dart';
import 'package:campuspocket_ios/data/parcel/parcel_rules.dart';
import 'package:campuspocket_ios/data/parcel/parcel_tracking_client.dart';
import 'package:campuspocket_ios/data/parcel/parcel_web_track_extractor.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  final rules = ParcelRules.defaults;

  group('ParcelWebTrackExtractor', () {
    test('从模拟百度快递页面提取时间戳 + 轨迹并过滤广告', () {
      const pageText = '''
百度一下
下载APP 立即下载
首页 > 快递查询 > 物流信息
2026-12-23 14:20:00 快件已到达【东华理工广兰校区菜鸟驿站】，请凭取件码 1-2-304 取件
2026-12-23 09:10 快件已从【南昌转运中心】发出，下一站【广兰校区】
12-22 18:00 快件已由【南昌青山湖营业点】揽收
广告 相关推荐 快递100 快递查询
百度首页 登录 注册
''';
      final result = ParcelWebTrackExtractor.extract(pageText);
      expect(result, isNotNull);
      expect(result!.tracks.length, 3);
      expect(
        result.tracks.first,
        '2026-12-23 14:20:00 快件已到达【东华理工广兰校区菜鸟驿站】，请凭取件码 1-2-304 取件',
      );
      expect(result.lastTrackSummary, '快件已到达【东华理工广兰校区菜鸟驿站】，请凭取件码 1-2-304 取件');
      expect(result.pickupCode, '1-2-304');
      expect(result.status, ParcelStatus.readyForPickup);
      for (final track in result.tracks) {
        expect(track.contains('下载APP'), isFalse);
        expect(track.contains('百度一下'), isFalse);
        expect(track.contains('相关推荐'), isFalse);
      }
    });

    test('支持短时间戳与时间戳 / 正文分行', () {
      const pageText = '''
12-23 14:20
快件已到达东华理工北门丰巢快递柜，请及时取件
12-23 08:00
快件已从【南昌转运中心】发出
''';
      final result = ParcelWebTrackExtractor.extract(pageText);
      expect(result, isNotNull);
      expect(result!.tracks.length, 2);
      expect(result.tracks.first, '12-23 14:20 快件已到达东华理工北门丰巢快递柜，请及时取件');
      expect(result.status, ParcelStatus.readyForPickup);
    });

    test('严格拒绝蜜罐与查无结果', () {
      const honeypot = '''
2026-12-23 14:20:00 快件已由【南昌测试营业点】揽收，揽收员：小周 000-0000-0001
2026-12-23 09:10:00 快件已由【南昌测试营业点】揽收，揽收员:小周
''';
      expect(ParcelWebTrackExtractor.extract(honeypot), isNull);

      const noResult = '''
2026-12-23 14:20:00 查无结果
暂无物流信息
''';
      expect(ParcelWebTrackExtractor.extract(noResult), isNull);
    });

    test('签收类文案绝不自动置为已取件', () {
      const pageText = '''
2026-12-23 14:20 快件已签收，签收人：门卫代签
2026-12-22 09:00 快件正在派送中
''';
      final result = ParcelWebTrackExtractor.extract(pageText);
      expect(result, isNotNull);
      expect(result!.status, isNot(ParcelStatus.pickedUp));
      expect(result.status, ParcelStatus.inTransit);
    });
  });

  group('网页轨迹回填卡片', () {
    const pageText = '''
2026-12-23 14:20:00 快件已到达【东华理工广兰校区菜鸟驿站】，请凭取件码 1-2-304 取件
2026-12-23 09:10 快件已从【南昌转运中心】发出
''';

    test('写回 lastTrackSummary / lastTracks 并按取件码推进待取', () async {
      final prefs = ParcelPreferences();
      await prefs.saveRecords([
        ParcelRecord(
          id: 'p1',
          trackingNo: 'YT1234567890123',
          trackingTail4: '0123',
          carrierCode: 'YTO',
          status: ParcelStatus.inTransit,
          lastTrackSummary: '旧摘要',
          lastTracks: const ['旧轨迹'],
          createdAt: 1000,
          updatedAt: 1000,
        ),
      ]);
      final repo = ParcelRepository(
        preferences: prefs,
        rules: rules,
        now: () => 9000,
      );
      await repo.load();
      final result = await repo.applyWebTrackText('p1', pageText, at: 9000);
      expect(result, isNotNull);
      final record = repo.getById('p1')!;
      expect(record.lastTrackSummary, contains('菜鸟驿站'));
      expect(record.lastTracks.length, 2);
      expect(record.lastTracks.first, contains('2026-12-23 14:20:00'));
      expect(record.pickupCode, '1-2-304');
      expect(record.status, ParcelStatus.readyForPickup);
      expect(record.status, isNot(ParcelStatus.pickedUp));
      expect(record.lastSyncedAt, 9000);

      // 持久化后 lastTracks（lastTracksJson）仍在。
      final persisted = prefs.loadRecords().single;
      expect(persisted.lastTrackSummary, contains('菜鸟驿站'));
      expect(persisted.lastTracks.length, 2);
      expect(persisted.status, ParcelStatus.readyForPickup);
    });

    test('已核销记录保持 pickedUp，不被网页轨迹回退或自动覆盖', () async {
      final prefs = ParcelPreferences();
      await prefs.saveRecords([
        ParcelRecord(
          id: 'p2',
          trackingNo: 'YT1234567890123',
          status: ParcelStatus.pickedUp,
          pickupCode: '1-2-304',
          createdAt: 1000,
          updatedAt: 1000,
        ),
      ]);
      final repo = ParcelRepository(
        preferences: prefs,
        rules: rules,
        now: () => 9000,
      );
      await repo.load();
      await repo.applyWebTrackText('p2', pageText, at: 9000);
      final record = repo.getById('p2')!;
      expect(record.status, ParcelStatus.pickedUp);
    });
  });

  group('ParcelApi BYOK', () {
    const requestData =
        '{"LogisticCode":"YT1234567890123","ShipperCode":"YTO"}';
    const appKey = 'test-app-key';

    test('快递鸟 DataSign = Base64(MD5_hex_lower(RequestData + AppKey))', () {
      expect(
        ParcelApiSignatures.md5LowerHex('$requestData$appKey'),
        '991212f1be973dfa2392ec1e6e5d2f48',
      );
      expect(
        ParcelApiSignatures.kdniaoDataSignRaw(requestData, appKey),
        'OTkxMjEyZjFiZTk3M2RmYTIzOTJlYzFlNmU1ZDJmNDg=',
      );
      expect(
        ParcelApiSignatures.kdniaoDataSign(requestData, appKey),
        'OTkxMjEyZjFiZTk3M2RmYTIzOTJlYzFlNmU1ZDJmNDg%3D',
      );
    });

    test('配置快递鸟后优先走 BYOK，解析 Traces 且绝不自动置为已取件', () async {
      var getCalls = 0;
      var postCalls = 0;
      String? postedBody;
      final config = const ParcelApiConfig(
        mode: ParcelApiMode.kdniao,
        kdniaoBusinessId: '123456',
        kdniaoAppKey: appKey,
      );
      final client = ParcelTrackingClient(
        rules: rules,
        apiConfigProvider: () async => config,
        requestFetcher: (url, headers) async {
          getCalls++;
          return const ParcelFetchResult(statusCode: 503, body: '');
        },
        postFetcher: (url, headers, body) async {
          postCalls++;
          postedBody = body;
          return const ParcelFetchResult(
            statusCode: 200,
            body: '''
{"Success":true,"State":"3","Traces":[
  {"AcceptTime":"2026-12-23 14:20:00","AcceptStation":"快件已到达【东华理工广兰校区菜鸟驿站】，请凭取件码 1-2-304 取件"},
  {"AcceptTime":"2026-12-22 09:00:00","AcceptStation":"快件已由【南昌转运中心】揽收"}
]}
''',
          );
        },
        now: () => 5000,
      );

      final snapshot = await client.query(
        'YT1234567890123',
        carrierCode: 'YTO',
        phoneTail4: '1234',
      );
      expect(snapshot, isNotNull);
      expect(snapshot!.sourceName, 'kdniao');
      expect(snapshot.status, ParcelStatus.readyForPickup);
      expect(snapshot.status, isNot(ParcelStatus.pickedUp));
      expect(snapshot.pickupCode, '1-2-304');
      expect(snapshot.lastTracks.length, 2);
      expect(getCalls, 0);
      expect(postCalls, 1);
      expect(postedBody, contains('RequestType=1002'));
      expect(postedBody, contains('DataType=2'));
      expect(postedBody, contains('EBusinessID=123456'));
      expect(postedBody, contains('DataSign='));
      expect(postedBody, isNot(contains(appKey)));
    });

    test('快递鸟 State=3 且普通签收 → inTransit，绝不自动归档', () async {
      final config = const ParcelApiConfig(
        mode: ParcelApiMode.kdniao,
        kdniaoBusinessId: '123456',
        kdniaoAppKey: appKey,
      );
      final client = ParcelTrackingClient(
        rules: rules,
        apiConfigProvider: () async => config,
        postFetcher: (url, headers, body) async {
          return const ParcelFetchResult(
            statusCode: 200,
            body: '''
{"Success":true,"State":"3","Traces":[
  {"AcceptTime":"2026-12-23 14:20:00","AcceptStation":"快件已签收，签收人：门卫代签"}
]}
''',
          );
        },
        now: () => 5000,
      );
      final snapshot = await client.query(
        'YT1234567890123',
        carrierCode: 'YTO',
        phoneTail4: '1234',
      );
      expect(snapshot, isNotNull);
      expect(snapshot!.status, ParcelStatus.inTransit);
      expect(snapshot.status, isNot(ParcelStatus.pickedUp));
    });

    test('阿里云 AppCode 带 Authorization 头并解析 result.list', () async {
      String? authorization;
      final config = const ParcelApiConfig(
        mode: ParcelApiMode.aliyunAppcode,
        aliyunAppCode: 'ali-app-code',
      );
      final client = ParcelTrackingClient(
        rules: rules,
        apiConfigProvider: () async => config,
        requestFetcher: (url, headers) async {
          authorization = headers['Authorization'];
          expect(
            url,
            contains(
              'https://wuliu.market.alicloudapi.com/kdi?no=YT1234567890123',
            ),
          );
          return const ParcelFetchResult(
            statusCode: 200,
            body: '''
{"msg":"成功","result":{"list":[
  {"time":"2026-12-23 14:20","status":"快件已到达【南区菜鸟驿站】，凭取件码 3-4-567 取件"},
  {"time":"2026-12-22 08:00","status":"运输中"}
]}}
''',
          );
        },
        now: () => 5000,
      );
      final snapshot = await client.query(
        'YT1234567890123',
        carrierCode: 'YTO',
        phoneTail4: '1234',
      );
      expect(snapshot, isNotNull);
      expect(snapshot!.sourceName, 'aliyun-appcode');
      expect(snapshot.status, ParcelStatus.readyForPickup);
      expect(snapshot.pickupCode, '3-4-567');
      expect(authorization, 'APPCODE ali-app-code');
    });

    test('阿里云兼容 data[].ftime + context', () async {
      final config = const ParcelApiConfig(
        mode: ParcelApiMode.aliyunAppcode,
        aliyunAppCode: 'ali-app-code',
      );
      final client = ParcelTrackingClient(
        rules: rules,
        apiConfigProvider: () async => config,
        requestFetcher: (url, headers) async {
          return const ParcelFetchResult(
            statusCode: 200,
            body: '''
{"data":[
  {"ftime":"2026-12-23 14:20:00","context":"快件已到达【北门丰巢快递柜】，请凭取件码 87654321 取件"}
]}
''',
          );
        },
        now: () => 5000,
      );
      final snapshot = await client.query(
        'YT1234567890123',
        carrierCode: 'YTO',
      );
      expect(snapshot, isNotNull);
      expect(snapshot!.pickupCode, '87654321');
      expect(snapshot.status, ParcelStatus.readyForPickup);
    });

    test('未配置 BYOK 时不崩，仍走免 Key 源', () async {
      var getCalls = 0;
      final client = ParcelTrackingClient(
        rules: rules,
        sources: const [
          TrackingSource(
            name: 'free',
            urlTemplate: 'https://free.test/query?no={no}&com={com}',
          ),
        ],
        apiConfigProvider: () async =>
            const ParcelApiConfig(mode: ParcelApiMode.none),
        requestFetcher: (url, headers) async {
          getCalls++;
          expect(
            url,
            'https://free.test/query?no=YT1234567890123&com=yuantong',
          );
          return const ParcelFetchResult(
            statusCode: 200,
            body: '''
{"status":"200","data":[{"ftime":"2026-12-23 10:00:00","context":"快件已从【南昌转运中心】发出"}]}
''',
          );
        },
        now: () => 5000,
      );
      final snapshot = await client.query(
        'YT1234567890123',
        carrierCode: 'YTO',
        phoneTail4: '1234',
      );
      expect(snapshot, isNotNull);
      expect(snapshot!.sourceName, 'free');
      expect(getCalls, 1);
    });
  });
}
