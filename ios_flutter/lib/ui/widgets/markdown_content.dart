import 'package:flutter/gestures.dart';
import 'package:flutter/material.dart';
import 'package:url_launcher/url_launcher.dart';

// ---------------------------------------------------------------------------
// 纯 Dart 解析层：零外部依赖，可直接单元测试（对齐 Android MarkdownText.kt）。
// ---------------------------------------------------------------------------

/// 块级 Markdown 节点。
sealed class MdBlock {
  const MdBlock();

  const factory MdBlock.heading(int level, String text) = MdHeading;
  const factory MdBlock.bullet(int indent, String text) = MdBullet;
  const factory MdBlock.numbered(String number, int indent, String text) =
      MdNumbered;
  const factory MdBlock.quote(String text) = MdQuote;
  const factory MdBlock.code(String code) = MdCode;
  const factory MdBlock.divider() = MdDivider;
  const factory MdBlock.paragraph(String text) = MdParagraph;
}

class MdHeading extends MdBlock {
  final int level;
  final String text;
  const MdHeading(this.level, this.text);
}

class MdBullet extends MdBlock {
  final int indent;
  final String text;
  const MdBullet(this.indent, this.text);
}

class MdNumbered extends MdBlock {
  final String number;
  final int indent;
  final String text;
  const MdNumbered(this.number, this.indent, this.text);
}

class MdQuote extends MdBlock {
  final String text;
  const MdQuote(this.text);
}

class MdCode extends MdBlock {
  final String code;
  const MdCode(this.code);
}

class MdDivider extends MdBlock {
  const MdDivider();
}

class MdParagraph extends MdBlock {
  final String text;
  const MdParagraph(this.text);
}

/// 行内 Markdown 节点。
sealed class MdInline {
  const MdInline();

  const factory MdInline.bold(String text) = MdBold;
  const factory MdInline.italic(String text) = MdItalic;
  const factory MdInline.strike(String text) = MdStrike;
  const factory MdInline.code(String text) = MdInlineCode;
  const factory MdInline.link(String label, String url) = MdLink;
  const factory MdInline.plain(String text) = MdPlain;
}

class MdBold extends MdInline {
  final String text;
  const MdBold(this.text);
}

class MdItalic extends MdInline {
  final String text;
  const MdItalic(this.text);
}

class MdStrike extends MdInline {
  final String text;
  const MdStrike(this.text);
}

class MdInlineCode extends MdInline {
  final String text;
  const MdInlineCode(this.text);
}

class MdLink extends MdInline {
  final String label;
  final String url;
  const MdLink(this.label, this.url);
}

class MdPlain extends MdInline {
  final String text;
  const MdPlain(this.text);
}

final RegExp _fence = RegExp(r'^(`{3,}|~{3,})(?:[^`~]*)?$');
final RegExp _divider = RegExp(r'^(?:-{3,}|\*{3,}|_{3,})$');
final RegExp _heading = RegExp(r'^(#{1,4})\s+(.*)$');
final RegExp _numbered = RegExp(r'^(\s*)([0-9]+[.)])\s+(.*)$');
final RegExp _bullet = RegExp(r'^(\s*)([-*+])\s+(.*)$');

/// 把 Markdown 正文拆成块列表；兼容 CRLF / LF / CR，空输入返回空列表。
List<MdBlock> parseMarkdownBlocks(String markdown) {
  if (markdown.isEmpty) return const [];
  final lines = markdown
      .replaceAll('\r\n', '\n')
      .replaceAll('\r', '\n')
      .split('\n');
  final blocks = <MdBlock>[];
  var paragraph = <String>[];

  void flushParagraph() {
    if (paragraph.isNotEmpty) {
      blocks.add(MdBlock.paragraph(paragraph.join(' ').trim()));
      paragraph = <String>[];
    }
  }

  var i = 0;
  while (i < lines.length) {
    final line = lines[i];
    final trimmed = line.trim();

    if (trimmed.isEmpty) {
      flushParagraph();
      i++;
      continue;
    }

    // 围栏代码块：``` 或 ~~~（语言标记忽略，仅保留正文）。
    final fence = _fence.firstMatch(trimmed);
    if (fence != null) {
      flushParagraph();
      final marker = fence.group(1)!;
      final body = <String>[];
      i++;
      while (i < lines.length &&
          _fence.firstMatch(lines[i].trim())?.group(1) != marker) {
        body.add(lines[i]);
        i++;
      }
      if (i < lines.length) i++; // 跳过闭合围栏；未闭合时安全到达文末。
      blocks.add(MdBlock.code(body.join('\n').trimRight()));
      continue;
    }

    // 分割线优先于列表符号判断（例如 "---"）。
    if (_divider.hasMatch(trimmed)) {
      flushParagraph();
      blocks.add(const MdBlock.divider());
      i++;
      continue;
    }

    final heading = _heading.firstMatch(trimmed);
    if (heading != null) {
      flushParagraph();
      final level = heading.group(1)!.length.clamp(1, 4);
      blocks.add(MdBlock.heading(level, heading.group(2)!.trim()));
      i++;
      continue;
    }

    final numbered = _numbered.firstMatch(line);
    if (numbered != null) {
      flushParagraph();
      blocks.add(
        MdBlock.numbered(
          numbered.group(2)!,
          numbered.group(1)!.length,
          numbered.group(3)!.trim(),
        ),
      );
      i++;
      continue;
    }

    final bullet = _bullet.firstMatch(line);
    if (bullet != null) {
      flushParagraph();
      blocks.add(
        MdBlock.bullet(bullet.group(1)!.length, bullet.group(3)!.trim()),
      );
      i++;
      continue;
    }

    if (trimmed.startsWith('>')) {
      flushParagraph();
      final quote = StringBuffer(trimmed.substring(1).trimLeft());
      var j = i + 1;
      while (j < lines.length && lines[j].trim().startsWith('>')) {
        quote.write(' ');
        quote.write(lines[j].trim().substring(1).trimLeft());
        j++;
      }
      blocks.add(MdBlock.quote(quote.toString().trim()));
      i = j;
      continue;
    }

    paragraph.add(trimmed);
    i++;
  }
  flushParagraph();
  return blocks;
}

class _InlineCandidate {
  final MdInline node;
  final int length;
  const _InlineCandidate(this.node, this.length);
}

/// 在 rest 起始位置尝试匹配一个行内标记，失败返回 null。
_InlineCandidate? _inlineCandidateAt(String rest) {
  // 行内代码：`code`（不允许跨行）
  if (rest.startsWith('`')) {
    final end = rest.indexOf('`', 1);
    if (end > 1) {
      final code = rest.substring(1, end);
      if (!code.contains('\n')) {
        return _InlineCandidate(MdInline.code(code), end + 1);
      }
    }
    return null;
  }

  // 链接：[label](url)；图片 ![label](url) 回退为 '!' + 链接。
  if (rest.startsWith('[')) {
    final labelEnd = rest.indexOf(']', 1);
    if (labelEnd > 1 &&
        labelEnd + 1 < rest.length &&
        rest[labelEnd + 1] == '(') {
      final urlEnd = rest.indexOf(')', labelEnd + 2);
      if (urlEnd > labelEnd + 1) {
        final label = rest.substring(1, labelEnd);
        final url = rest.substring(labelEnd + 2, urlEnd);
        if (url.trim().isNotEmpty && !label.contains('\n')) {
          return _InlineCandidate(MdInline.link(label, url), urlEnd + 1);
        }
      }
    }
    return null;
  }

  // 粗体：**text**
  if (rest.startsWith('**')) {
    final end = rest.indexOf('**', 2);
    if (end > 2) {
      return _InlineCandidate(MdInline.bold(rest.substring(2, end)), end + 2);
    }
    return null;
  }

  // 删除线：~~text~~
  if (rest.startsWith('~~')) {
    final end = rest.indexOf('~~', 2);
    if (end > 2) {
      return _InlineCandidate(MdInline.strike(rest.substring(2, end)), end + 2);
    }
    return null;
  }

  // 斜体：*text*（单星号，且下一个字符非 '*'）
  if (rest.startsWith('*') && (rest.length < 2 || rest[1] != '*')) {
    final end = rest.indexOf('*', 1);
    if (end > 1) {
      return _InlineCandidate(MdInline.italic(rest.substring(1, end)), end + 1);
    }
  }
  return null;
}

/// 把行内文本解析为样式片段。未闭合的标记按原文本回退，绝不抛异常。
List<MdInline> parseMarkdownInline(String text) {
  if (text.trim().isEmpty) return const [];
  final result = <MdInline>[];
  final plain = StringBuffer();

  void flushPlain() {
    if (plain.isNotEmpty) {
      result.add(MdInline.plain(plain.toString()));
      plain.clear();
    }
  }

  var i = 0;
  while (i < text.length) {
    final rest = text.substring(i);
    final candidate = _inlineCandidateAt(rest);
    if (candidate != null) {
      flushPlain();
      result.add(candidate.node);
      i += candidate.length;
      continue;
    }
    plain.write(text[i]);
    i++;
  }
  flushPlain();

  // 合并相邻 Plain，保持输出稳定。
  final merged = <MdInline>[];
  for (final part in result) {
    final last = merged.isEmpty ? null : merged.last;
    if (part is MdPlain && last is MdPlain) {
      merged[merged.length - 1] = MdInline.plain(last.text + part.text);
    } else {
      merged.add(part);
    }
  }
  return merged;
}

// ---------------------------------------------------------------------------
// Flutter 渲染层：极简零依赖 Markdown 渲染器。
// ---------------------------------------------------------------------------

/// 把 releaseNotes 渲染为原生富文本。
///
/// @param onOpenUrl 行内链接被点击时回调；为 null 时使用 url_launcher 外开。
class MarkdownContent extends StatelessWidget {
  final String markdown;
  final ValueChanged<String>? onOpenUrl;

  const MarkdownContent({super.key, required this.markdown, this.onOpenUrl});

  void _defaultOpen(String url) {
    final uri = Uri.tryParse(url);
    if (uri == null) return;
    launchUrl(uri, mode: LaunchMode.externalApplication);
  }

  @override
  Widget build(BuildContext context) {
    final blocks = parseMarkdownBlocks(markdown);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      mainAxisSize: MainAxisSize.min,
      children: [
        for (final block in blocks) ...[
          _buildBlock(context, block),
          const SizedBox(height: 6),
        ],
      ],
    );
  }

  Widget _buildBlock(BuildContext context, MdBlock block) {
    final open = onOpenUrl ?? _defaultOpen;
    if (block is MdHeading) {
      final style = switch (block.level) {
        1 => const TextStyle(fontSize: 19, fontWeight: FontWeight.w800),
        2 => const TextStyle(fontSize: 17, fontWeight: FontWeight.w800),
        3 => const TextStyle(fontSize: 15, fontWeight: FontWeight.w700),
        _ => const TextStyle(fontSize: 14, fontWeight: FontWeight.w700),
      };
      final isDark = Theme.of(context).brightness == Brightness.dark;
      return Padding(
        padding: EdgeInsets.only(top: block.level <= 2 ? 6 : 2),
        child: Text(
          block.text,
          style: style.copyWith(
            color: isDark ? const Color(0xFFF1F5F9) : const Color(0xFF1E293B),
          ),
        ),
      );
    }
    if (block is MdBullet) {
      return Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          SizedBox(width: block.indent * 12.0),
          const Text('•', style: TextStyle(color: Color(0xFF10B981))),
          const SizedBox(width: 6),
          Expanded(
            child: _InlineText(text: block.text, onOpenUrl: open),
          ),
        ],
      );
    }
    if (block is MdNumbered) {
      return Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          SizedBox(width: block.indent * 12.0),
          SizedBox(
            width: 28,
            child: Text(
              block.number,
              style: const TextStyle(
                fontWeight: FontWeight.w700,
                color: Color(0xFF10B981),
              ),
            ),
          ),
          Expanded(
            child: _InlineText(text: block.text, onOpenUrl: open),
          ),
        ],
      );
    }
    if (block is MdQuote) {
      return Container(
        decoration: BoxDecoration(
          color: const Color(0x1010B981),
          borderRadius: BorderRadius.circular(8),
          border: const Border(
            left: BorderSide(color: Color(0xFF10B981), width: 3),
          ),
        ),
        padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
        child: _InlineText(
          text: block.text,
          onOpenUrl: open,
          style: const TextStyle(fontStyle: FontStyle.italic),
        ),
      );
    }
    if (block is MdCode) {
      if (block.code.isEmpty) return const SizedBox.shrink();
      return Container(
        width: double.infinity,
        decoration: BoxDecoration(
          color: const Color(0x0A1E293B),
          borderRadius: BorderRadius.circular(8),
        ),
        padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 8),
        child: Text(
          block.code,
          style: const TextStyle(fontFamily: 'monospace', fontSize: 12.5),
        ),
      );
    }
    if (block is MdDivider) {
      return Container(height: 1, color: const Color(0x332B5B55));
    }
    return _InlineText(text: (block as MdParagraph).text, onOpenUrl: open);
  }
}

class _InlineText extends StatefulWidget {
  final String text;
  final ValueChanged<String> onOpenUrl;
  final TextStyle style;

  const _InlineText({
    required this.text,
    required this.onOpenUrl,
    this.style = const TextStyle(fontSize: 13, height: 1.45),
  });

  @override
  State<_InlineText> createState() => _InlineTextState();
}

class _InlineTextState extends State<_InlineText> {
  final List<TapGestureRecognizer> _recognizers = [];

  @override
  void dispose() {
    for (final r in _recognizers) {
      r.dispose();
    }
    _recognizers.clear();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    for (final r in _recognizers) {
      r.dispose();
    }
    _recognizers.clear();

    final isDark = Theme.of(context).brightness == Brightness.dark;
    final linkColor = isDark
        ? const Color(0xFF6EE7B7)
        : const Color(0xFF047857);
    final baseStyle = widget.style.copyWith(
      color: isDark ? const Color(0xFFCBD5E1) : const Color(0xFF334155),
    );
    final inlines = parseMarkdownInline(widget.text);
    final spans = <TextSpan>[];
    for (final inline in inlines) {
      if (inline is MdBold) {
        spans.add(
          TextSpan(
            text: inline.text,
            style: const TextStyle(fontWeight: FontWeight.w800),
          ),
        );
      } else if (inline is MdItalic) {
        spans.add(
          TextSpan(
            text: inline.text,
            style: const TextStyle(fontStyle: FontStyle.italic),
          ),
        );
      } else if (inline is MdStrike) {
        spans.add(
          TextSpan(
            text: inline.text,
            style: const TextStyle(decoration: TextDecoration.lineThrough),
          ),
        );
      } else if (inline is MdInlineCode) {
        spans.add(
          TextSpan(
            text: inline.text,
            style: TextStyle(
              fontFamily: 'monospace',
              backgroundColor: (isDark ? Colors.white : Colors.black)
                  .withValues(alpha: 0.06),
            ),
          ),
        );
      } else if (inline is MdLink) {
        final recognizer = TapGestureRecognizer()
          ..onTap = () => widget.onOpenUrl(inline.url);
        _recognizers.add(recognizer);
        spans.add(
          TextSpan(
            text: inline.label,
            style: TextStyle(
              color: linkColor,
              decoration: TextDecoration.underline,
            ),
            recognizer: recognizer,
          ),
        );
      } else if (inline is MdPlain) {
        spans.add(TextSpan(text: inline.text));
      }
    }
    return RichText(
      text: TextSpan(style: baseStyle, children: spans),
    );
  }
}
