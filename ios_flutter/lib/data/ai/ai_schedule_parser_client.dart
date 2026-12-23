import 'dart:convert';

import '../../core/schedule_exam_fusion.dart';
import '../../core/schedule_text_parser.dart';
import '../../core/semester_config.dart';
import '../io_http.dart';
import 'ai_provider_preset.dart';

/// AI 调用失败（未配置 / 网络异常 / 返回格式异常），由调用方静默回退本地规则。
class AiException implements Exception {
  final String message;

  const AiException(this.message);

  @override
  String toString() => message;
}

typedef AiChatPost = Future<IoHttpResult> Function(
  String url,
  Map<String, String> headers,
  String body,
);

/// 可选 BYOK（Bring Your Own Key）AI 识别客户端：只走用户所选厂商的 OpenAI 兼容接口。
class AiScheduleParserClient {
  AiScheduleParserClient({
    required Future<AiCallConfig?> Function() configSource,
    AiChatPost? post,
  })  : _configSource = configSource,
        _post = post ??
            ((url, headers, body) =>
                IoHttp.postJson(url, headers: headers, body: body));

  final Future<AiCallConfig?> Function() _configSource;
  final AiChatPost _post;

  /// 把任意格式的调课 / 加课 / 考试通知文本交给文本模型解析。
  Future<List<ParsedScheduleDraft>> parseText({
    required String rawText,
    required String currentSemesterStartDate,
    required int currentWeek,
  }) async {
    final text = rawText.trim();
    if (text.isEmpty) throw const AiException('识别文本为空');
    final config = await _configSource();
    if (config == null) throw const AiException('未配置 AI 服务');
    if (config.textModel.trim().isEmpty) {
      throw const AiException('未配置文本模型');
    }
    final messages = [
      {
        'role': 'system',
        'content': buildSystemPrompt(
          currentSemesterStartDate,
          currentWeek,
        ),
      },
      {'role': 'user', 'content': text},
    ];
    final content = await _chat(config, config.textModel, messages);
    try {
      final drafts = draftsFromContent(
        content,
        currentSemesterStartDate,
        currentWeek,
        _take(text, 180),
      );
      if (drafts.isEmpty) throw const AiException('AI 未识别到课程或考试');
      return drafts;
    } on AiException {
      rethrow;
    } catch (_) {
      throw const AiException('AI 返回格式异常');
    }
  }

  /// 探活：用当前文本模型发一条最小请求，验证 Key、Base URL 与模型名是否可用。
  Future<String> testConnection() async {
    final config = await _configSource();
    if (config == null) throw const AiException('请先填写并保存 API Key');
    final model = config.textModel.trim().isNotEmpty
        ? config.textModel
        : config.visionModel;
    if (model.trim().isEmpty) throw const AiException('请先填写文本模型');
    final body = {
      'model': model,
      'max_tokens': 8,
      'temperature': 0,
      'messages': [
        {'role': 'user', 'content': 'ping'},
      ],
    };
    await _postChat(config, body);
    return '连接成功：$model';
  }

  Future<String> _chat(
    AiCallConfig config,
    String model,
    List<Map<String, dynamic>> messages,
  ) async {
    final body = {
      'model': model,
      'temperature': 0.1,
      'messages': messages,
      'response_format': {'type': 'json_object'},
    };
    final raw = await _postChat(config, body);
    final content = extractContent(raw);
    if (content == null) throw const AiException('AI 返回格式异常');
    return content;
  }

  Future<String> _postChat(
    AiCallConfig config,
    Map<String, dynamic> body,
  ) async {
    final url = config.chatCompletionsUrl;
    if (url.trim().isEmpty) throw const AiException('未配置 Base URL');
    final result = await _post(
      url,
      {
        'Authorization': 'Bearer ${config.apiKey}',
        'Content-Type': 'application/json',
        'Accept': 'application/json',
      },
      jsonEncode(body),
    );
    if (!result.isSuccessful) {
      throw AiException(errorMessage(result.statusCode, result.body));
    }
    return result.body;
  }

  /// 从 OpenAI 兼容响应中取出 `choices[0].message.content`（支持字符串与分段数组）。
  static String? extractContent(String raw) {
    final Object? decoded;
    try {
      decoded = jsonDecode(raw);
    } catch (_) {
      return null;
    }
    if (decoded is! Map) return null;
    final choices = decoded['choices'];
    if (choices is! List || choices.isEmpty) return null;
    final first = choices.first;
    if (first is! Map) return null;
    final message = first['message'];
    if (message is! Map) return null;
    final content = message['content'];
    if (content is String) return content;
    if (content is List) {
      final parts = <String>[];
      for (final part in content) {
        if (part is! Map) continue;
        final text = part['text'] ?? part['content'];
        if (text is String) parts.add(text);
      }
      return parts.join();
    }
    return null;
  }

  static String errorMessage(int code, String body) {
    var detail = '';
    try {
      final decoded = jsonDecode(body);
      if (decoded is Map) {
        final error = decoded['error'];
        if (error is Map) {
          detail = (error['message'] ?? '').toString();
        } else if (error != null) {
          detail = error.toString();
        } else {
          detail = (decoded['message'] ?? '').toString();
        }
      }
    } catch (_) {}
    final String prefix;
    if (code == 401 || code == 403) {
      prefix = 'API Key 无效或没有权限';
    } else if (code == 404) {
      prefix = '接口地址或模型名不正确';
    } else if (code == 429) {
      prefix = '请求过于频繁（限流）';
    } else if (code >= 500 && code <= 599) {
      prefix = 'AI 服务暂时不可用';
    } else {
      prefix = 'AI 服务返回 HTTP $code';
    }
    if (detail.trim().isEmpty) return prefix;
    return '$prefix：${_take(detail.trim(), 160)}';
  }

  static String buildSystemPrompt(
    String startDate,
    int currentWeek, {
    bool image = false,
  }) {
    final buffer = StringBuffer()
      ..writeln('你是课程表与考试安排结构化助手。只输出一个 JSON 对象，不要输出解释、Markdown 或代码块。')
      ..writeln(
        'JSON 结构：{"items":[{"kind":"course|exam","title":"","campus":"",'
        '"room":"","teacher":"","dayOfWeek":0,"startPeriod":1,"endPeriod":2,'
        '"weeks":"1-16周","examDate":"yyyy-MM-dd","startClock":"HH:mm",'
        '"endClock":"HH:mm","examType":"","seatNo":"","note":""}]}',
      )
      ..writeln('规则：')
      ..writeln('1. kind：补课、加课、调课、常规课程用 course；考试、补考、缓考、随堂测验用 exam。')
      ..writeln('2. dayOfWeek：0=周一，1=周二，2=周三，3=周四，4=周五，5=周六，6=周日。')
      ..writeln('3. startPeriod / endPeriod 是 1-12 的整数节次；weeks 写周次字符串，如 1-16周、第3周、1-16周(单)。')
      ..writeln('4. examDate 用 yyyy-MM-dd；时间用 24 小时制 HH:mm。无法确定就留空，不要编造。')
      ..writeln('5. 一条通知里有多门课或考试时必须拆成多条放进 items；没有可识别条目返回 {"items":[]}。')
      ..writeln('6. 当前学期第 1 周周一是 $startDate，现在是第 $currentWeek 周；相对日期（今天/明天/下周X）按此换算。');
    if (image) {
      buffer.writeln(
        '7. 图片可能是课表或考试安排截图：按视觉行列对齐识别，不要遗漏同一格里的多条信息。',
      );
    }
    return buffer.toString();
  }

  /// 容错剥离 Markdown 代码块 / 前后解释文字，只保留 JSON 主体。
  static String stripCodeFence(String raw) {
    var text = raw.trim();
    if (text.startsWith('```')) {
      final firstNewline = text.indexOf('\n');
      if (firstNewline >= 0) text = text.substring(firstNewline + 1);
      text = text.trimRight();
      if (text.endsWith('```')) {
        text = text.substring(0, text.length - 3).trimRight();
      }
    }
    text = text.trim();
    if (text.startsWith('{') || text.startsWith('[')) return text;
    final startObj = text.indexOf('{');
    final startArr = text.indexOf('[');
    final candidates = [startObj, startArr].where((e) => e >= 0).toList();
    if (candidates.isEmpty) return text;
    candidates.sort();
    final start = candidates.first;
    final end = [
      text.lastIndexOf('}'),
      text.lastIndexOf(']'),
    ].reduce((a, b) => a > b ? a : b);
    if (end > start) return text.substring(start, end + 1);
    return text;
  }

  /// 把模型返回的 JSON 内容映射为现有草稿结构；非法 JSON 抛出异常由调用方回退。
  static List<ParsedScheduleDraft> draftsFromContent(
    String content,
    String currentSemesterStartDate,
    int currentWeek,
    String rawSnippet,
  ) {
    final json = stripCodeFence(content);
    final parsed = jsonDecode(json);
    List<dynamic> array = const [];
    if (parsed is List) {
      array = parsed;
    } else if (parsed is Map) {
      final items = parsed['items'] ?? parsed['data'] ?? parsed['results'];
      if (items is List) array = items;
    }
    final semesterStart = _parseDate(currentSemesterStartDate.trim());
    final result = <ParsedScheduleDraft>[];
    for (var index = 0; index < array.length; index++) {
      final raw = array[index];
      if (raw is! Map) continue;
      final draft = _toDraft(
        Map<String, dynamic>.from(raw),
        semesterStart,
        currentWeek,
        rawSnippet,
        index,
      );
      if (draft != null) result.add(draft);
    }
    return result;
  }

  static ParsedScheduleDraft? _toDraft(
    Map<String, dynamic> item,
    DateTime? semesterStart,
    int currentWeek,
    String rawSnippet,
    int index,
  ) {
    final title = _take(_text(item, ['title', 'courseName', 'name', '课程', '科目']), 60)
        .trim();
    if (title.isEmpty) return null;
    final kindText =
        _text(item, ['kind', 'type', '类型']).toLowerCase();
    final examDateRaw = _text(item, ['examDate', 'exam_date', 'date', '考试日期']);
    final examTimeRaw = _text(item, ['examTime', 'exam_time', '考试时间']);
    final ParsedItemKind kind;
    if (kindText.contains('exam') || kindText.contains('考')) {
      kind = ParsedItemKind.exam;
    } else if (kindText.contains('course') || kindText.contains('课')) {
      kind = ParsedItemKind.course;
    } else if (examDateRaw.isNotEmpty) {
      kind = ParsedItemKind.exam;
    } else {
      kind = ParsedItemKind.course;
    }

    final givenDate = _parseDate(
      examDateRaw.isNotEmpty ? examDateRaw : _extractDate(examTimeRaw),
    );
    final givenWeeks = ScheduleExamFusion.parseWeeksSpec(
      _weeksText(item),
      maxWeeks: SemesterConfig.totalWeeks,
    ).where((w) => w >= 1 && w <= SemesterConfig.totalWeeks).toSet();
    final weekFromDate = givenDate != null && semesterStart != null
        ? _weekFor(givenDate, semesterStart)
        : null;
    final Set<int> finalWeeks;
    if (givenWeeks.isNotEmpty) {
      finalWeeks = givenWeeks;
    } else if (weekFromDate != null) {
      finalWeeks = {weekFromDate};
    } else {
      finalWeeks = {
        currentWeek.clamp(1, SemesterConfig.totalWeeks).toInt(),
      };
    }

    final dayRaw = _int(item, ['dayOfWeek', 'day_of_week', 'weekday']);
    final dayFromDate = givenDate == null ? null : givenDate.weekday - 1;
    final int finalDay;
    if (dayFromDate != null) {
      finalDay = dayFromDate;
    } else if (dayRaw != null) {
      finalDay = (dayRaw >= 0 && dayRaw <= 6)
          ? dayRaw
          : (dayRaw == 7 ? 6 : 0);
    } else {
      finalDay = 0;
    }

    DateTime? finalDate = givenDate;
    if (finalDate == null && semesterStart != null && finalWeeks.isNotEmpty) {
      final sorted = finalWeeks.toList()..sort();
      final firstWeek = sorted.first;
      finalDate = semesterStart
          .add(Duration(days: (firstWeek - 1) * 7 + finalDay));
    }

    final startPeriod =
        (_int(item, ['startPeriod', 'start_period', 'start']) ?? 1)
            .clamp(1, 12);
    final endRaw = _int(item, ['endPeriod', 'end_period', 'end']);
    final endPeriod = endRaw == null
        ? ((startPeriod + 1) > 12 ? 12 : startPeriod + 1)
        : endRaw.clamp(startPeriod, 12);

    final range = _extractClockRange(examTimeRaw);
    final startClock = _sanitizeClock(
      () {
        final raw = _text(item, ['startClock', 'startTime', 'start_time']);
        return raw.isNotEmpty ? raw : (range?.$1 ?? '');
      }(),
    );
    final endClock = _sanitizeClock(
      () {
        final raw = _text(item, ['endClock', 'endTime', 'end_time']);
        return raw.isNotEmpty ? raw : (range?.$2 ?? '');
      }(),
    );

    return ParsedScheduleDraft(
      id: 'ai_${index}_${DateTime.now().microsecondsSinceEpoch}',
      kind: kind,
      title: title,
      campus: _text(item, ['campus', '校区']),
      room: _text(item, ['room', 'location', 'classroom', '教室', '地点', '考场']),
      teacher: _text(item, ['teacher', '教师', '老师']),
      dayOfWeek: finalDay,
      startPeriod: startPeriod,
      endPeriod: endPeriod,
      weeksSpec: ScheduleExamFusion.formatWeeksSpec(finalWeeks),
      examDate: finalDate == null ? '' : _formatDate(finalDate),
      startClock: startClock,
      endClock: endClock,
      examType: _text(item, ['examType', 'exam_type', '考试类型']).isEmpty
          ? '考试'
          : _text(item, ['examType', 'exam_type', '考试类型']),
      seatNo: _text(item, ['seatNo', 'seat_no', '座位号']),
      note: _text(item, ['note', '备注']),
      rawSnippet: _take(rawSnippet, 180),
    );
  }

  static String _weeksText(Map<String, dynamic> item) {
    final value = item['weeks'] ?? item['weeksSpec'] ?? item['周次'];
    if (value == null) return '';
    if (value is String) return value;
    if (value is List) {
      return value
          .whereType<Object>()
          .map((e) => e.toString())
          .join(',');
    }
    return '';
  }

  static String _text(Map<String, dynamic> item, List<String> keys) {
    for (final key in keys) {
      final value = item[key];
      if (value == null) continue;
      if (value is String) return value.trim();
      if (value is num || value is bool) return value.toString().trim();
    }
    return '';
  }

  static int? _int(Map<String, dynamic> item, List<String> keys) {
    for (final key in keys) {
      final value = item[key];
      if (value == null) continue;
      if (value is int) return value;
      if (value is num) return value.toInt();
      if (value is String) {
        final parsed = int.tryParse(value.trim());
        if (parsed != null) return parsed;
      }
    }
    return null;
  }

  static String _extractDate(String raw) {
    final match = RegExp(
      r'(\d{4})\s*[-/.年]\s*(\d{1,2})\s*[-/.月]\s*(\d{1,2})',
    ).firstMatch(raw);
    return match?.group(0) ?? '';
  }

  static (String, String)? _extractClockRange(String raw) {
    final match = RegExp(
      r'(\d{1,2})\s*[:：]\s*(\d{2})\s*[-~～—至到]\s*(\d{1,2})\s*[:：]\s*(\d{2})',
    ).firstMatch(raw);
    if (match == null) return null;
    final start = _sanitizeClock('${match.group(1)}:${match.group(2)}');
    final end = _sanitizeClock('${match.group(3)}:${match.group(4)}');
    if (start.isEmpty || end.isEmpty) return null;
    return (start, end);
  }

  static String _sanitizeClock(String raw) {
    final match = RegExp(r'(\d{1,2})\s*[:：]\s*(\d{2})').firstMatch(raw);
    if (match == null) return '';
    final hour = int.tryParse(match.group(1) ?? '');
    final minute = int.tryParse(match.group(2) ?? '');
    if (hour == null || minute == null) return '';
    if (hour < 0 || hour > 23 || minute < 0 || minute > 59) return '';
    return '${hour.toString().padLeft(2, '0')}:${minute.toString().padLeft(2, '0')}';
  }

  static DateTime? _parseDate(String raw) {
    final text = raw.trim();
    if (text.isEmpty) return null;
    final direct = DateTime.tryParse(text);
    if (direct != null && RegExp(r'^\d{4}-\d{1,2}-\d{1,2}').hasMatch(text)) {
      return DateTime(direct.year, direct.month, direct.day);
    }
    final match = RegExp(
      r'(\d{4})\s*[-/.年]\s*(\d{1,2})\s*[-/.月]\s*(\d{1,2})',
    ).firstMatch(text);
    if (match == null) return null;
    final year = int.tryParse(match.group(1) ?? '');
    final month = int.tryParse(match.group(2) ?? '');
    final day = int.tryParse(match.group(3) ?? '');
    if (year == null || month == null || day == null) return null;
    if (month < 1 || month > 12 || day < 1 || day > 31) return null;
    final date = DateTime(year, month, day);
    if (date.year != year || date.month != month || date.day != day) {
      return null;
    }
    return date;
  }

  static String _formatDate(DateTime date) =>
      '${date.year.toString().padLeft(4, '0')}-${date.month.toString().padLeft(2, '0')}-${date.day.toString().padLeft(2, '0')}';

  static int _weekFor(DateTime date, DateTime semesterStart) {
    if (date.isBefore(semesterStart)) return 1;
    final days = date.difference(semesterStart).inDays;
    return (days ~/ 7 + 1).clamp(1, SemesterConfig.totalWeeks);
  }

  static String _take(String value, int max) =>
      value.length <= max ? value : value.substring(0, max);
}
