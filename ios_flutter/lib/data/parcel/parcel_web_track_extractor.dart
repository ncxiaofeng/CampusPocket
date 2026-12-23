import 'parcel_models.dart';
import 'parcel_rules.dart';
import 'parcel_text_parser.dart';
import 'parcel_tracking_client.dart';

/// 从内嵌网页（百度快递 / 快递 100 H5）纯文本中提取出的真实物流轨迹。
class ParcelWebTrackResult {
  /// 按时间倒序排列的展示行，格式为 `时间 + 空格 + 轨迹正文`。
  final List<String> tracks;

  /// 最新一条轨迹正文（不含时间），直接回填 `lastTrackSummary`。
  final String lastTrackSummary;
  final String? pickupCode;
  final String? stationName;

  /// 仅可能为 inTransit / outForDelivery / readyForPickup，绝不产生 pickedUp。
  final ParcelStatus status;
  final ParcelPlatform platform;

  const ParcelWebTrackResult({
    required this.tracks,
    required this.lastTrackSummary,
    this.pickupCode,
    this.stationName,
    required this.status,
    required this.platform,
  });
}

/// 内嵌网页查单的轨迹提取器（纯函数，无网络 / 平台依赖）。
///
/// 处理 `document.body.innerText` 这类页面文本：
/// - 识别 `2026-12-23 14:20 ...`、`2026/12/23 14:20:33 ...`、`12-23 14:20 ...`、
///   `12月23日 14:20`、`2026年12月23日 14:20`、`今天 / 昨天 / 前天 14:20` 等时间格式；
/// - 兼容移动端常见排版：时间 + 正文同行、正文 + 时间同行、时间在上正文在下、
///   正文在上时间在下，以及时间与正文之间夹短状态词（如 `运输中`）；
/// - 兼容「最新进展：2026-12-23 18:46:58 正文…」这种带中文前缀、正文跨行续写的卡片；
/// - 严格过滤广告 / 导航词、查无结果文案，以及快递 100 蜜罐
///   `000-0000-0001` / `揽收员：小周`；
/// - 返回按时间倒序的轨迹，并识别取件码 / 驿站以推进到 readyForPickup；
///   **查单结果绝不自动置为 pickedUp**（核销归档权始终归用户）。
///
/// [referenceDate] 默认今天，用于换算 `今天 / 昨天 / 前天` 相对日期，便于单测确定性验证。
class ParcelWebTrackExtractor {
  ParcelWebTrackExtractor._();

  static ParcelWebTrackResult? extract(
    String pageText, {
    ParcelRules? rules,
    DateTime? referenceDate,
  }) {
    final reference = referenceDate ?? DateTime.now();
    final text = pageText.replaceAll('\r\n', '\n').replaceAll('\r', '\n');
    if (text.trim().isEmpty) return null;

    final lines = text
        .split('\n')
        .map(_normalizeLine)
        .where((line) => line.isNotEmpty)
        .toList();
    if (lines.isEmpty) return null;

    final candidates = <_Candidate>[];
    String? pendingDate;
    String? pendingTimestamp;
    String? pendingStatusLabel;
    var pendingProgress = false;
    String? lastBodyLine;
    var continuationIndex = -1;

    String? lineAt(int index) {
      if (index < 0 || index >= lines.length) return null;
      return lines[index];
    }

    int? nextBodyCandidateIndex(int index) {
      final direct = lineAt(index + 1);
      if (direct == null) return null;
      if (_isBodyLineCandidate(direct)) return index + 1;
      // 「时间 → 短状态词 → 正文」：状态词不是正文，继续看下一行。
      if (_isStatusLabelOnly(direct)) {
        final after = lineAt(index + 2);
        if (after != null && _isBodyLineCandidate(after)) return index + 2;
      }
      return null;
    }

    /// 独立时间戳行：下方没有新正文时，才把上方候选正文与它配对。
    bool shouldPairBodyAbove(int index) {
      final below = nextBodyCandidateIndex(index);
      if (below == null) return true;
      if (below == index + 1) {
        // 「正文 → 时间 → 正文 → 时间」的连续排版：下方正文属于下一条时间。
        final after = lineAt(below + 1);
        if (after != null && _isStandaloneTimestampLine(after)) return true;
      }
      return false;
    }

    void processStandaloneTimestamp(String rawTimestamp, int index) {
      pendingDate = null;
      pendingProgress = false;
      final priorBody = lastBodyLine;
      if (priorBody != null && shouldPairBodyAbove(index)) {
        _addCandidate(candidates, rawTimestamp, priorBody, reference);
        lastBodyLine = null;
        pendingTimestamp = null;
        pendingStatusLabel = null;
        continuationIndex = -1;
      } else {
        if (priorBody != null && nextBodyCandidateIndex(index) != null) {
          // 上方正文没有配给当前时间，避免后续再被错误消费。
          lastBodyLine = null;
        }
        pendingTimestamp = rawTimestamp;
        pendingStatusLabel = null;
        continuationIndex = -1;
      }
    }

    for (var index = 0; index < lines.length; index++) {
      final line = lines[index];

      // 带「最新进展：」前缀的正文可能跨行续写；先处理续行，再判断是否是新条目。
      if (continuationIndex >= 0) {
        if (_isContinuationLine(line)) {
          final existing = candidates[continuationIndex];
          final merged = _cleanContext('${existing.context} $line');
          if (merged.isNotEmpty && merged != existing.context) {
            existing.context = merged;
          }
          continue;
        }
        continuationIndex = -1;
      }

      final progress = _parseProgressLine(line);
      if (progress != null) {
        pendingDate = null;
        pendingTimestamp = null;
        pendingStatusLabel = null;
        pendingProgress = false;
        lastBodyLine = null;
        continuationIndex = -1;
        final rawTimestamp = progress.$2;
        final (label, body) = _splitStatusLabel(progress.$3);
        if (body.isEmpty) {
          // 「最新进展：时间」后正文另起一行。
          pendingTimestamp = rawTimestamp;
          pendingStatusLabel = label;
          pendingProgress = true;
        } else {
          final addedIndex = _addCandidate(
            candidates,
            rawTimestamp,
            _combineStatusLabel(label, body),
            reference,
          );
          if (addedIndex >= 0) continuationIndex = addedIndex;
        }
        continue;
      }

      if (_isMetadataLine(line)) {
        pendingDate = null;
        pendingTimestamp = null;
        pendingStatusLabel = null;
        pendingProgress = false;
        lastBodyLine = null;
        continuationIndex = -1;
        continue;
      }

      if (_isNoiseLine(line) || _isHoneypotLine(line)) {
        pendingDate = null;
        pendingTimestamp = null;
        pendingStatusLabel = null;
        pendingProgress = false;
        lastBodyLine = null;
        continuationIndex = -1;
        continue;
      }

      final leading = _parseTimestampLine(line);
      if (leading != null) {
        final rawTimestamp = leading.$1;
        final remainder = leading.$2.trim();
        pendingDate = null;
        pendingProgress = false;
        if (remainder.isNotEmpty) {
          pendingTimestamp = null;
          pendingStatusLabel = null;
          lastBodyLine = null;
          continuationIndex = -1;
          final (label, body) = _splitStatusLabel(remainder);
          if (body.isEmpty) {
            // 「12-23 14:20 运输中」：时间与正文之间夹状态标签，继续等正文。
            pendingTimestamp = rawTimestamp;
            pendingStatusLabel = label;
          } else {
            _addCandidate(
              candidates,
              rawTimestamp,
              _combineStatusLabel(label, body),
              reference,
            );
          }
        } else {
          processStandaloneTimestamp(rawTimestamp, index);
        }
        continue;
      }

      // 日期单独一行，时间戳可能在下一行（快递 100 H5 常见排版）。
      final dateOnly = _matchDateOnly(line);
      if (dateOnly != null) {
        pendingDate = dateOnly;
        pendingTimestamp = null;
        pendingStatusLabel = null;
        pendingProgress = false;
        continuationIndex = -1;
        continue;
      }

      final timeOnly = _matchTimeOnly(line);
      if (timeOnly != null) {
        final date = pendingDate;
        pendingDate = null;
        if (date != null) {
          processStandaloneTimestamp('$date $timeOnly', index);
        }
        continue;
      }

      // 「日期行 + 时间 正文」：时间与正文同行。
      final leadingTime = _parseLeadingTimeLine(line);
      if (leadingTime != null &&
          pendingDate != null &&
          leadingTime.$2.trim().isNotEmpty) {
        final rawTimestamp = '$pendingDate ${leadingTime.$1}';
        pendingDate = null;
        pendingTimestamp = null;
        pendingStatusLabel = null;
        pendingProgress = false;
        lastBodyLine = null;
        continuationIndex = -1;
        final (label, body) = _splitStatusLabel(leadingTime.$2);
        if (body.isNotEmpty) {
          _addCandidate(
            candidates,
            rawTimestamp,
            _combineStatusLabel(label, body),
            reference,
          );
        }
        continue;
      }

      // 「正文 + 时间」同一行，时间在末尾。
      final trailing = _parseTrailingTimestampLine(line);
      if (trailing != null) {
        pendingDate = null;
        pendingTimestamp = null;
        pendingStatusLabel = null;
        pendingProgress = false;
        lastBodyLine = null;
        continuationIndex = -1;
        final (label, body) = _splitStatusLabel(trailing.$1);
        if (body.isNotEmpty) {
          _addCandidate(
            candidates,
            trailing.$2,
            _combineStatusLabel(label, body),
            reference,
          );
        }
        continue;
      }

      // 正文行：优先接在单独的时间戳之后。
      final pending = pendingTimestamp;
      if (pending != null) {
        final (label, body) = _splitStatusLabel(line);
        if (body.isEmpty) {
          if (label != null) pendingStatusLabel = label;
          continue;
        }
        final effectiveLabel = pendingStatusLabel ?? label;
        final addedIndex = _addCandidate(
          candidates,
          pending,
          _combineStatusLabel(effectiveLabel, body),
          reference,
        );
        final wasProgress = pendingProgress;
        pendingTimestamp = null;
        pendingStatusLabel = null;
        pendingProgress = false;
        pendingDate = null;
        lastBodyLine = null;
        continuationIndex = wasProgress && addedIndex >= 0 ? addedIndex : -1;
        continue;
      }

      // 没有可配对的时间戳：记为「正文在上、时间在下」的候选正文行。
      final (label, body) = _splitStatusLabel(line);
      if (body.isEmpty) continue;
      final candidateBody = _combineStatusLabel(label, body);
      if (_hasLogisticsFeatures(candidateBody)) {
        lastBodyLine = candidateBody;
      }
    }

    if (candidates.isEmpty) return null;

    // 短格式（无年份）沿用页面里出现的年份；相对日期已由 referenceDate 换算。
    int? explicitYear;
    for (final candidate in candidates) {
      if (candidate.year != null) {
        explicitYear = candidate.year;
        break;
      }
    }
    final fallbackYear = explicitYear ?? reference.year;
    candidates.sort(
      (a, b) => _sortKey(b, fallbackYear).compareTo(_sortKey(a, fallbackYear)),
    );

    final sorted = <_Candidate>[];
    final seen = <String>{};
    for (final candidate in candidates) {
      if (seen.add('${candidate.time}\u0000${candidate.context}')) {
        sorted.add(candidate);
      }
    }
    if (sorted.isEmpty) return null;

    final displayTracks = sorted
        .map((item) => '${item.time} ${item.context}')
        .take(ParcelMergerConstants.maxTracks)
        .toList();
    if (displayTracks.isEmpty) return null;

    final latestContext = sorted.first.context;
    final contexts = sorted.map((item) => item.context).toList();
    final combined = contexts.join('\n');

    final parsed = rules == null
        ? const <ParsedParcelNotice>[]
        : ParcelTextParser(rules).parse(combined);
    ParsedParcelNotice? pickupNotice;
    for (final notice in parsed) {
      if (notice.pickupCode?.trim().isNotEmpty == true) {
        pickupNotice = notice;
        break;
      }
    }
    pickupNotice ??= parsed
        .where((notice) => notice.stationName?.trim().isNotEmpty == true)
        .firstOrNull;

    final pickupCode = pickupNotice?.pickupCode?.trim().isNotEmpty == true
        ? pickupNotice!.pickupCode!.trim()
        : _extractPickupCode(combined);
    final stationName = pickupNotice?.stationName?.trim().isNotEmpty == true
        ? pickupNotice!.stationName!.trim()
        : (pickupNotice?.stationRawName?.trim().isNotEmpty == true
              ? pickupNotice!.stationRawName!.trim()
              : _extractStationName(combined));

    final pickupInbound =
        pickupCode != null ||
        stationName != null ||
        ParcelTrackingClient.PICKUP_INBOUND_KEYWORDS.any(
          (keyword) => latestContext.contains(keyword),
        );
    final outForDelivery = ParcelTrackingClient.DELIVERY_KEYWORDS.any(
      (keyword) => latestContext.contains(keyword),
    );
    final status = pickupInbound
        ? ParcelStatus.readyForPickup
        : outForDelivery
        ? ParcelStatus.outForDelivery
        : ParcelStatus.inTransit;

    final platform =
        pickupNotice != null && pickupNotice.platform != ParcelPlatform.other
        ? pickupNotice.platform
        : _guessPlatform(combined);

    return ParcelWebTrackResult(
      tracks: displayTracks,
      lastTrackSummary: latestContext,
      pickupCode: pickupCode,
      stationName: stationName,
      status: status,
      platform: platform,
    );
  }

  // ------------------------------------------------------------------
  // 行解析
  // ------------------------------------------------------------------

  static int _addCandidate(
    List<_Candidate> target,
    String timestamp,
    String context,
    DateTime referenceDate,
  ) {
    final cleaned = _cleanContext(context);
    if (cleaned.isEmpty || _isNoiseLine(cleaned) || _isHoneypotLine(cleaned)) {
      return -1;
    }
    final parts = _parseTimestampParts(timestamp, referenceDate);
    if (parts == null) return -1;
    target.add(
      _Candidate(
        time: parts.display,
        context: cleaned,
        year: parts.year,
        month: parts.month,
        day: parts.day,
        hour: parts.hour,
        minute: parts.minute,
        second: parts.second,
      ),
    );
    return target.length - 1;
  }

  static String _normalizeLine(String raw) => raw
      .replaceAll('\u00A0', ' ')
      .replaceAll('\t', ' ')
      .replaceAll(RegExp(r' {2,}'), ' ')
      .trim()
      .replaceFirst(RegExp(r'^[•·●○◆◇\-–—|｜]+'), '')
      .trim();

  static String _cleanContext(String raw) => raw
      .replaceFirst(RegExp(r'^[\s:：\-–—|｜·•]+'), '')
      .replaceAll(RegExp(r'\s+'), ' ')
      .trim();

  static (String, String)? _parseTimestampLine(String line) {
    final match = _leadingTimestampLine.firstMatch(line);
    if (match != null) {
      return (_normalizeTimestamp(match.group(1) ?? ''), match.group(2) ?? '');
    }
    return null;
  }

  static (String, String, String)? _parseProgressLine(String line) {
    final match = _progressTimestampLine.firstMatch(line);
    if (match != null) {
      return (
        match.group(1) ?? '',
        _normalizeTimestamp(match.group(2) ?? ''),
        match.group(3) ?? '',
      );
    }
    return null;
  }

  static (String, String)? _parseTrailingTimestampLine(String line) {
    final match = _trailingTimestampLine.firstMatch(line);
    if (match != null) {
      return (match.group(1) ?? '', _normalizeTimestamp(match.group(2) ?? ''));
    }
    return null;
  }

  static (String, String)? _parseLeadingTimeLine(String line) {
    final match = _leadingTimeLine.firstMatch(line);
    if (match != null) {
      return (_normalizeTimestamp(match.group(1) ?? ''), match.group(2) ?? '');
    }
    return null;
  }

  static String _normalizeTimestamp(String raw) =>
      raw.replaceAll(RegExp(r'\s+'), ' ').trim();

  static String? _matchDateOnly(String line) {
    final full = _fullDateOnly.firstMatch(line);
    if (full != null) return full.group(1);
    final short = _shortDateOnly.firstMatch(line);
    if (short != null) return short.group(1);
    return null;
  }

  static String? _matchTimeOnly(String line) =>
      _timeOnly.firstMatch(line)?.group(1);

  static _TimestampParts? _parseTimestampParts(
    String timestamp,
    DateTime referenceDate,
  ) {
    final raw = _normalizeTimestamp(timestamp);
    final full = _fullTimestampPrefix.firstMatch(raw);
    if (full != null) {
      final year = int.tryParse(full.group(1) ?? '');
      final month = int.tryParse(full.group(2) ?? '');
      final day = int.tryParse(full.group(3) ?? '');
      final hour = int.tryParse(full.group(4) ?? '');
      final minute = int.tryParse(full.group(5) ?? '');
      if (year == null ||
          month == null ||
          day == null ||
          hour == null ||
          minute == null) {
        return null;
      }
      final date = DateTime(year, month, day);
      if (date.year != year || date.month != month || date.day != day) {
        return null;
      }
      return _TimestampParts(
        display: raw,
        year: date.year,
        month: date.month,
        day: date.day,
        hour: hour,
        minute: minute,
        second: int.tryParse(full.group(6) ?? '') ?? 0,
      );
    }
    final relative = _relativeTimestampPrefix.firstMatch(raw);
    if (relative != null) {
      final base = DateTime(
        referenceDate.year,
        referenceDate.month,
        referenceDate.day,
      );
      final label = relative.group(1) ?? '';
      final date = switch (label) {
        '今天' => base,
        '昨天' => DateTime(base.year, base.month, base.day - 1),
        '前天' => DateTime(base.year, base.month, base.day - 2),
        _ => null,
      };
      if (date == null) return null;
      final hour = int.tryParse(relative.group(2) ?? '');
      final minute = int.tryParse(relative.group(3) ?? '');
      if (hour == null || minute == null) return null;
      return _TimestampParts(
        display: raw,
        year: date.year,
        month: date.month,
        day: date.day,
        hour: hour,
        minute: minute,
        second: int.tryParse(relative.group(4) ?? '') ?? 0,
      );
    }
    final chineseShort = _chineseShortTimestampPrefix.firstMatch(raw);
    if (chineseShort != null) {
      final month = int.tryParse(chineseShort.group(1) ?? '');
      final day = int.tryParse(chineseShort.group(2) ?? '');
      final hour = int.tryParse(chineseShort.group(3) ?? '');
      final minute = int.tryParse(chineseShort.group(4) ?? '');
      if (month == null ||
          day == null ||
          hour == null ||
          minute == null ||
          month < 1 ||
          month > 12 ||
          day < 1 ||
          day > 31) {
        return null;
      }
      return _TimestampParts(
        display: raw,
        year: null,
        month: month,
        day: day,
        hour: hour,
        minute: minute,
        second: int.tryParse(chineseShort.group(5) ?? '') ?? 0,
      );
    }
    final short = _shortTimestampPrefix.firstMatch(raw);
    if (short != null) {
      final month = int.tryParse(short.group(1) ?? '');
      final day = int.tryParse(short.group(2) ?? '');
      final hour = int.tryParse(short.group(3) ?? '');
      final minute = int.tryParse(short.group(4) ?? '');
      if (month == null ||
          day == null ||
          hour == null ||
          minute == null ||
          month < 1 ||
          month > 12 ||
          day < 1 ||
          day > 31) {
        return null;
      }
      return _TimestampParts(
        display: raw,
        year: null,
        month: month,
        day: day,
        hour: hour,
        minute: minute,
        second: int.tryParse(short.group(5) ?? '') ?? 0,
      );
    }
    return null;
  }

  static int _sortKey(_Candidate candidate, int fallbackYear) {
    final year = candidate.year ?? fallbackYear;
    return year * 10000000000 +
        candidate.month * 100000000 +
        candidate.day * 1000000 +
        candidate.hour * 10000 +
        candidate.minute * 100 +
        candidate.second;
  }

  // ------------------------------------------------------------------
  // 状态词 / 正文候选 / 续行判断
  // ------------------------------------------------------------------

  static const List<String> _statusLabels = [
    '运输中',
    '派送中',
    '派件中',
    '已揽收',
    '已发货',
    '已签收',
    '待取件',
    '在途',
  ];

  static (String?, String) _splitStatusLabel(String text) {
    final trimmed = _cleanContext(text);
    for (final label in _statusLabels) {
      if (trimmed == label) return (label, '');
      if (trimmed.startsWith(label)) {
        final restRaw = trimmed.substring(label.length);
        if (restRaw.isNotEmpty && _isStatusSeparator(restRaw[0])) {
          final rest = _cleanContext(restRaw);
          if (rest.isNotEmpty) return (label, rest);
        }
      }
    }
    return (null, trimmed);
  }

  static bool _isStatusSeparator(String ch) =>
      ch == ' ' ||
      ch == '\t' ||
      ch == ':' ||
      ch == '：' ||
      ch == '-' ||
      ch == '–' ||
      ch == '—' ||
      ch == '|' ||
      ch == '｜';

  static String _combineStatusLabel(String? label, String body) {
    final cleanedBody = _cleanContext(body);
    if (label == null || cleanedBody.isEmpty) return cleanedBody;
    return '[$label] $cleanedBody';
  }

  static bool _isStatusLabelOnly(String line) {
    final (label, body) = _splitStatusLabel(line);
    return label != null && body.isEmpty;
  }

  static const List<String> _logisticsFeatureMarkers = [
    '快件',
    '包裹',
    '快递',
    '物流',
    '签收',
    '派送',
    '派件',
    '揽收',
    '揽件',
    '发出',
    '到达',
    '中转',
    '驿站',
    '代收',
    '取件',
    '运输',
    '已到',
    '离开',
    '发往',
    '投递',
    '妥投',
    '入库',
    '装车',
    '卸车',
    '清关',
    '报关',
    '航班',
    '营业点',
    '分拨',
    '网点',
    '快递柜',
    '丰巢',
    '待取',
    '自提',
    '派送员',
    '快递员',
    '收件',
    '寄件',
    '退回',
    '拒收',
    '签收人',
    '发货',
    '集包',
    '服务点',
    '正在',
  ];

  static bool _hasLogisticsFeatures(String line) {
    final compact = line.replaceAll(RegExp(r'\s+'), '');
    if (compact.startsWith('【')) return true;
    return _logisticsFeatureMarkers.any((marker) => compact.contains(marker));
  }

  static bool _isBodyLineCandidate(String line) {
    if (_parseProgressLine(line) != null) return false;
    if (_isMetadataLine(line) || _isNoiseLine(line) || _isHoneypotLine(line)) {
      return false;
    }
    if (_isStatusLabelOnly(line)) return false;
    if (_parseTimestampLine(line) != null) return false;
    if (_parseTrailingTimestampLine(line) != null) return false;
    if (_matchDateOnly(line) != null || _matchTimeOnly(line) != null) {
      return false;
    }
    if (_parseLeadingTimeLine(line) != null) return false;
    return _hasLogisticsFeatures(line);
  }

  static bool _isStandaloneTimestampLine(String line) {
    final parsed = _parseTimestampLine(line);
    if (parsed == null) return false;
    return parsed.$2.trim().isEmpty;
  }

  static bool _isContinuationLine(String line) {
    if (_isMetadataLine(line) || _isNoiseLine(line) || _isHoneypotLine(line)) {
      return false;
    }
    if (_isStatusLabelOnly(line)) return false;
    if (_parseProgressLine(line) != null) return false;
    if (_parseTimestampLine(line) != null) return false;
    if (_parseTrailingTimestampLine(line) != null) return false;
    if (_matchDateOnly(line) != null || _matchTimeOnly(line) != null) {
      return false;
    }
    if (_parseLeadingTimeLine(line) != null) return false;
    return true;
  }

  // ------------------------------------------------------------------
  // 元信息 / 广告 / 导航 / 蜜罐过滤
  // ------------------------------------------------------------------

  static const List<String> _metadataPrefixes = [
    '发件时间',
    '进展更新于',
    '物流更新于',
    '更新时间',
    '快递单号',
    '运单号',
    '订单编号',
    '订单号',
    '本服务由',
    '官方',
    '服务由',
  ];

  static const Set<String> _uiControlLines = {
    '展开全部',
    '收起',
    '查看全部',
    '复制',
    '分享',
    '返回',
    '关闭',
  };

  static bool _isMetadataLine(String line) {
    final compact = line.replaceAll(RegExp(r'\s+'), '');
    if (_uiControlLines.contains(compact)) return true;
    return _metadataPrefixes.any((prefix) => compact.startsWith(prefix));
  }

  static const List<String> _noiseMarkers = [
    '下载APP',
    '下载app',
    '下载客户端',
    '立即下载',
    '打开APP',
    '打开app',
    '百度APP',
    '百度app',
    '去百度',
    '百度一下',
    '相关搜索',
    '相关推荐',
    '热门推荐',
    '广告',
    '推广',
    '立即查询',
    '免费查询',
    '查快递',
    '快递查询',
    '网点查询',
    '价格查询',
    '寄快递',
    '预约寄件',
    '我的订单',
    '我的包裹',
    '快递100',
    '快递 100',
    '首页',
    '登录',
    '注册',
    '客服',
    '帮助中心',
    '隐私政策',
    '用户协议',
    '关于我们',
    '网站地图',
    '查看更多',
    '返回顶部',
    '扫一扫',
    '全部分类',
    '搜索结果',
    '百度快递',
    '更多工具',
    '地图',
    '手机百度',
    '百度首页',
    '百度热搜',
    '百度百科',
    '友情链接',
    '商务合作',
  ];

  static const List<String> _noResultMarkers = [
    '查无结果',
    '暂无物流信息',
    '暂无轨迹',
    '无此单号',
    '暂无信息',
    '没有找到',
  ];

  static const List<String> _honeypotMarkers = [
    '000-0000-0001',
    '揽收员：小周',
    '揽收员:小周',
  ];

  static bool _isNoiseLine(String line) {
    final compact = line.replaceAll(RegExp(r'\s+'), '');
    if (compact.length < 2) return true;
    if (_noResultMarkers.any((marker) => compact.contains(marker))) {
      return true;
    }
    return _noiseMarkers.any((marker) {
      final compactMarker = marker.replaceAll(RegExp(r'\s+'), '');
      return compact.toLowerCase().contains(compactMarker.toLowerCase());
    });
  }

  static bool _isHoneypotLine(String line) {
    final compact = line.replaceAll(RegExp(r'\s+'), '');
    return _honeypotMarkers.any((marker) {
      final compactMarker = marker.replaceAll(RegExp(r'\s+'), '');
      return compact.contains(compactMarker);
    });
  }

  // ------------------------------------------------------------------
  // 取件码 / 驿站 / 平台兜底识别
  // ------------------------------------------------------------------

  static final List<RegExp> _pickupCodePatterns = [
    RegExp(r'(?:取件码|取货码|提货码|取件密码)\s*[：:]?\s*([A-Za-z0-9][A-Za-z0-9\-]{2,})'),
    RegExp(r'凭\s*([A-Za-z0-9][A-Za-z0-9\-]{2,})\s*(?:取件|领取|提取)'),
  ];

  static final RegExp _stationBracket = RegExp(
    r'【([^】]{2,40}?(?:驿站|快递柜|丰巢|代收点|自提点|服务站|营业点|服务中心))】',
  );

  static final RegExp _stationPlain = RegExp(
    r'(?:到达|已到|存入|存放在|放在|寄存在|投递至|入)\s*([^，。；\s]{2,30}'
    r'(?:驿站|快递柜|丰巢|代收点|自提点|服务站|营业点|服务中心))',
  );

  static final RegExp _looksLikeDate = RegExp(
    r'^\d{4}[-/.年]\d{1,2}[-/.月]\d{1,2}日?$',
  );

  static String? _extractPickupCode(String text) {
    for (final line in text.split('\n')) {
      if (_isNoiseLine(line) || _isHoneypotLine(line)) continue;
      for (final pattern in _pickupCodePatterns) {
        final code = pattern.firstMatch(line)?.group(1)?.trim();
        if (code != null && code.isNotEmpty && !_looksLikeDate.hasMatch(code)) {
          return code.toUpperCase();
        }
      }
    }
    return null;
  }

  static String? _extractStationName(String text) {
    for (final line in text.split('\n')) {
      if (_isNoiseLine(line) || _isHoneypotLine(line)) continue;
      final bracket = _stationBracket.firstMatch(line)?.group(1)?.trim();
      if (bracket != null && bracket.isNotEmpty) return bracket;
      final plain = _stationPlain.firstMatch(line)?.group(1)?.trim();
      if (plain != null && plain.isNotEmpty) return plain;
    }
    return null;
  }

  static ParcelPlatform _guessPlatform(String text) {
    if (text.contains('京东')) return ParcelPlatform.jd;
    if (text.contains('拼多多') || text.contains('多多驿站')) {
      return ParcelPlatform.pdd;
    }
    if (text.contains('菜鸟') || text.contains('淘宝') || text.contains('天猫')) {
      return ParcelPlatform.taobaoCainiao;
    }
    if (text.contains('唯品会')) return ParcelPlatform.vipshop;
    if (text.contains('抖音')) return ParcelPlatform.douyin;
    return ParcelPlatform.other;
  }

  // ------------------------------------------------------------------
  // 正则
  // ------------------------------------------------------------------

  static const String _timestampBody = r'\d{1,2}:\d{2}(?::\d{2})?';
  static const String _fullDate = r'\d{4}[-/.年]\d{1,2}[-/.月]\d{1,2}日?';
  static const String _chineseShortDate = r'\d{1,2}月\d{1,2}日?';
  static const String _shortDate = r'\d{1,2}[-/.]\d{1,2}';
  static const String _relativeDate = r'(?:今天|昨天|前天)';
  static const String _dateAny =
      '(?:$_fullDate|$_chineseShortDate|$_shortDate|$_relativeDate)';
  static const String _timestampAny = '$_dateAny\\s*$_timestampBody';

  static final RegExp _leadingTimestampLine = RegExp(
    '^[\\[（(]?($_timestampAny)[\\]）)]?\\s*(.*)\$',
  );
  static final RegExp _progressTimestampLine = RegExp(
    '^(最新进展|物流进展|当前状态|最新动态)\\s*[:：]\\s*[\\[（(]?($_timestampAny)[\\]）)]?\\s*(.*)\$',
  );
  static final RegExp _trailingTimestampLine = RegExp(
    '^(.+?)\\s*[\\[（(]?($_timestampAny)[\\]）)]?\\s*\$',
  );
  static final RegExp _leadingTimeLine = RegExp(
    '^[\\[（(]?($_timestampBody)[\\]）)]?\\s*(.*)\$',
  );
  static final RegExp _fullDateOnly = RegExp(
    '^[\\[（(]?($_fullDate)[\\]）)]?\$',
  );
  static final RegExp _shortDateOnly = RegExp(
    '^[\\[（(]?($_chineseShortDate|$_shortDate|$_relativeDate)[\\]）)]?\$',
  );
  static final RegExp _timeOnly = RegExp(
    '^[\\[（(]?($_timestampBody)[\\]）)]?\$',
  );

  static final RegExp _fullTimestampPrefix = RegExp(
    r'^(\d{4})[-/.年](\d{1,2})[-/.月](\d{1,2})日?\s*(\d{1,2}):(\d{2})(?::(\d{2}))?$',
  );
  static final RegExp _relativeTimestampPrefix = RegExp(
    r'^(今天|昨天|前天)\s*(\d{1,2}):(\d{2})(?::(\d{2}))?$',
  );
  static final RegExp _chineseShortTimestampPrefix = RegExp(
    r'^(\d{1,2})月(\d{1,2})日?\s*(\d{1,2}):(\d{2})(?::(\d{2}))?$',
  );
  static final RegExp _shortTimestampPrefix = RegExp(
    r'^(\d{1,2})[-/.](\d{1,2})\s*(\d{1,2}):(\d{2})(?::(\d{2}))?$',
  );
}

class _Candidate {
  final String time;
  String context;
  final int? year;
  final int month;
  final int day;
  final int hour;
  final int minute;
  final int second;

  _Candidate({
    required this.time,
    required this.context,
    required this.year,
    required this.month,
    required this.day,
    required this.hour,
    required this.minute,
    required this.second,
  });
}

class _TimestampParts {
  final String display;
  final int? year;
  final int month;
  final int day;
  final int hour;
  final int minute;
  final int second;

  const _TimestampParts({
    required this.display,
    required this.year,
    required this.month,
    required this.day,
    required this.hour,
    required this.minute,
    required this.second,
  });
}
