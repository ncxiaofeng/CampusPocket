import 'package:campuspocket_ios/core/schedule_text_parser.dart';
import 'package:campuspocket_ios/data/ai/ai_config_store.dart';
import 'package:campuspocket_ios/data/ai/ai_provider_preset.dart';
import 'package:campuspocket_ios/data/ai/ai_schedule_parser_client.dart';
import 'package:campuspocket_ios/data/parcel/parcel_models.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  group('BYOK AI 预设', () {
    test('默认智谱免费文本 / 识图模型与 chat/completions 拼接', () {
      expect(AiProviderPreset.defaultPreset, AiProviderPreset.zhipu);
      expect(AiProviderPreset.zhipu.textModel, 'glm-4.7-flash');
      expect(AiProviderPreset.zhipu.visionModel, 'glm-4.6v-flash');
      expect(AiProviderPreset.zhipu.applyUrl, 'https://open.bigmodel.cn/');
      expect(
        AiProviderPreset.zhipu.chatCompletionsUrl(),
        'https://open.bigmodel.cn/api/paas/v4/chat/completions',
      );
      expect(
        AiProviderPreset.buildChatCompletionsUrl(
          'https://example.com/v1/',
        ),
        'https://example.com/v1/chat/completions',
      );
      expect(
        AiProviderPreset.buildChatCompletionsUrl(
          'https://example.com/v1/chat/completions',
        ),
        'https://example.com/v1/chat/completions',
      );
      expect(AiProviderPreset.buildChatCompletionsUrl('  '), '');
    });

    test('损坏预设名回退默认，自定义 Base URL 覆盖生效', () {
      expect(AiProviderPreset.fromName('not-a-preset'), AiProviderPreset.zhipu);
      expect(AiProviderPreset.fromName('DASHSCOPE'), AiProviderPreset.dashscope);
      expect(
        AiProviderPreset.zhipu.chatCompletionsUrl(
          overrideBaseUrl: 'https://proxy.example.com/v1',
        ),
        'https://proxy.example.com/v1/chat/completions',
      );
    });

    test('配置存储默认值：未写任何设置时使用智谱免费预设', () async {
      SharedPreferences.setMockInitialValues({});
      final prefs = await SharedPreferences.getInstance();
      final store = AiConfigStore(prefs);
      expect(store.enabled, isTrue);
      expect(store.preset, AiProviderPreset.zhipu);
      expect(store.baseUrl, 'https://open.bigmodel.cn/api/paas/v4');
      expect(store.textModel, 'glm-4.7-flash');
      expect(store.visionModel, 'glm-4.6v-flash');
    });
  });

  group('AI JSON 容错解析', () {
    test('剥离 Markdown 代码块与前后解释文字', () {
      expect(
        AiScheduleParserClient.stripCodeFence(
          '```json\n{"items":[]}\n```',
        ),
        '{"items":[]}',
      );
      expect(
        AiScheduleParserClient.stripCodeFence(
          '好的，识别结果如下：\n{"items":[{"title":"高数"}]}\n如有疑问请告知。',
        ),
        '{"items":[{"title":"高数"}]}',
      );
      expect(
        AiScheduleParserClient.stripCodeFence('[{"title":"高数"}]'),
        '[{"title":"高数"}]',
      );
    });

    test('解析 fenced JSON 中的考试与课程草稿并收敛非法字段', () {
      const content = '''
```json
{
  "items": [
    {
      "kind": "exam",
      "title": "高等数学期末考试",
      "campus": "广兰校园",
      "room": "3-101",
      "teacher": "张老师",
      "dayOfWeek": 2,
      "startPeriod": 3,
      "endPeriod": 4,
      "weeks": "1-16周",
      "examDate": "2026-10-14",
      "startClock": "9:00",
      "endClock": "11:00",
      "examType": "期末考试",
      "seatNo": "A12"
    },
    {
      "kind": "course",
      "title": "补课：信号与系统",
      "dayOfWeek": 99,
      "startPeriod": 99,
      "endPeriod": 0,
      "weeks": "1-4周,6-8周"
    },
    {
      "title": "默认字段课程"
    },
    {
      "title": "   "
    }
  ]
}
```
''';
      final drafts = AiScheduleParserClient.draftsFromContent(
        content,
        '2026-09-07',
        7,
        '原始通知文本',
      );
      expect(drafts.length, 3);

      final exam = drafts[0];
      expect(exam.kind, ParsedItemKind.exam);
      expect(exam.title, '高等数学期末考试');
      expect(exam.campus, '广兰校园');
      expect(exam.room, '3-101');
      expect(exam.teacher, '张老师');
      expect(exam.dayOfWeek, 2);
      expect(exam.startPeriod, 3);
      expect(exam.endPeriod, 4);
      expect(exam.weeksSpec, '1-16周');
      expect(exam.examDate, '2026-10-14');
      expect(exam.startClock, '09:00');
      expect(exam.endClock, '11:00');
      expect(exam.examType, '期末考试');
      expect(exam.seatNo, 'A12');
      expect(exam.rawSnippet, '原始通知文本');

      final course = drafts[1];
      expect(course.kind, ParsedItemKind.course);
      expect(course.title, '补课：信号与系统');
      expect(course.dayOfWeek, 0);
      expect(course.startPeriod, 12);
      expect(course.endPeriod, 12);
      expect(course.weeksSpec, '1-4,6-8周');
      // 无 examDate 时由学期起点 + 首个周次 + 星期推导。
      expect(course.examDate, '2026-09-07');

      final noKind = drafts[2];
      expect(noKind.kind, ParsedItemKind.course);
      expect(noKind.dayOfWeek, 0);
      expect(noKind.weeksSpec, '第7周');
    });

    test('支持 data / results 包装、裸数组与分段 content；非法 JSON 抛错', () {
      final dataWrapped = AiScheduleParserClient.draftsFromContent(
        '{"data":[{"courseName":"线性代数","dayOfWeek":1,"startPeriod":1,"endPeriod":2,"weeks":"1-8周"}]}',
        '2026-09-07',
        1,
        '',
      );
      expect(dataWrapped.length, 1);
      expect(dataWrapped.first.title, '线性代数');
      expect(dataWrapped.first.dayOfWeek, 1);
      expect(dataWrapped.first.weeksSpec, '1-8周');

      final bareArray = AiScheduleParserClient.draftsFromContent(
        '[{"name":"概率论","startPeriod":5,"endPeriod":6}]',
        '2026-09-07',
        3,
        '',
      );
      expect(bareArray.single.title, '概率论');
      expect(bareArray.single.startPeriod, 5);
      expect(bareArray.single.endPeriod, 6);

      expect(
        AiScheduleParserClient.draftsFromContent(
          '{"items":[]}',
          '2026-09-07',
          1,
          '',
        ),
        isEmpty,
      );
      expect(
        () => AiScheduleParserClient.draftsFromContent(
          '这不是 JSON',
          '2026-09-07',
          1,
          '',
        ),
        throwsFormatException,
      );
    });

    test('OpenAI 兼容响应 content 解析（字符串 / 分段数组）与错误文案', () {
      expect(
        AiScheduleParserClient.extractContent(
          '{"choices":[{"message":{"content":"{\\"items\\":[]}"}}]}',
        ),
        '{"items":[]}',
      );
      expect(
        AiScheduleParserClient.extractContent(
          '{"choices":[{"message":{"content":[{"type":"text","text":"abc"},{"type":"text","text":"def"}]}}]}',
        ),
        'abcdef',
      );
      expect(AiScheduleParserClient.extractContent('{}'), isNull);
      expect(AiScheduleParserClient.extractContent('not json'), isNull);

      expect(
        AiScheduleParserClient.errorMessage(401, '{"error":{"message":"bad key"}}'),
        contains('API Key 无效'),
      );
      expect(
        AiScheduleParserClient.errorMessage(429, ''),
        '请求过于频繁（限流）',
      );
    });

    test('AI 深链来源枚举与包裹记录 JSON 往返', () {
      final record = ParcelRecord(
        id: 'r1',
        trackingNo: 'SF1234567890123',
        carrierCode: 'SF',
        platform: ParcelPlatform.jd,
        pickupCode: '1-2-304',
        stationName: '南区菜鸟驿站',
        status: ParcelStatus.readyForPickup,
        rawSource: ParcelRawSource.iosShortcut,
        phoneTail4: '1234',
        lastTracks: const ['运输中', '已到站'],
        createdAt: 100,
        updatedAt: 200,
        arrivedAt: 150,
      );
      final restored = ParcelRecord.fromJson(record.toJson());
      expect(restored.id, 'r1');
      expect(restored.platform, ParcelPlatform.jd);
      expect(restored.status, ParcelStatus.readyForPickup);
      expect(restored.rawSource, ParcelRawSource.iosShortcut);
      expect(restored.lastTracks, ['运输中', '已到站']);
      expect(restored.effectiveTrackingTail4, '0123');
      expect(ParcelStatus.fromStorage('not-a-status'), ParcelStatus.inTransit);
      expect(ParcelPlatform.fromStorage('nope'), ParcelPlatform.other);
    });
  });
}
