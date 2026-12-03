import 'package:campuspocket_ios/ui/widgets/markdown_content.dart';
import 'package:flutter_test/flutter_test.dart';

/// 纯 Dart 逻辑单元测试：只验证 Markdown 解析器输出，不构建任何 Widget。
void main() {
  group('parseMarkdownBlocks', () {
    test('空输入返回空列表', () {
      expect(parseMarkdownBlocks(''), isEmpty);
    });

    test('兼容 CRLF / CR 换行', () {
      final crlf = parseMarkdownBlocks('# 标题\r\n- 条目 A\r\n- 条目 B');
      final lf = parseMarkdownBlocks('# 标题\n- 条目 A\n- 条目 B');
      expect(crlf.length, lf.length);
      expect(crlf.first, isA<MdHeading>());
      expect((crlf.first as MdHeading).text, '标题');
    });

    test('标题 # ~ #### 都按层级解析', () {
      final blocks = parseMarkdownBlocks('# H1\n## H2\n### H3\n#### H4');
      expect(blocks.length, 4);
      for (var i = 0; i < 4; i++) {
        final h = blocks[i] as MdHeading;
        expect(h.level, i + 1);
        expect(h.text, 'H${i + 1}');
      }
    });

    test('无序 / 有序列表使用悬挂缩进', () {
      final blocks = parseMarkdownBlocks('- 甲\n  - 乙\n1. 第一\n2) 第二');
      expect(blocks[0], isA<MdBullet>());
      expect((blocks[0] as MdBullet).indent, 0);
      expect(blocks[1], isA<MdBullet>());
      expect((blocks[1] as MdBullet).indent, 2);
      expect(blocks[2], isA<MdNumbered>());
      expect((blocks[2] as MdNumbered).number, '1.');
      expect(blocks[3], isA<MdNumbered>());
      expect((blocks[3] as MdNumbered).number, '2)');
    });

    test('引用块、代码块、分割线与段落', () {
      final blocks = parseMarkdownBlocks('''
> 提示一
> 提示二

```
code line
```

---

普通段落
''');
      expect(blocks.whereType<MdQuote>().length, 1);
      expect((blocks.whereType<MdQuote>().single).text, '提示一 提示二');
      expect(blocks.whereType<MdCode>().single.code, 'code line');
      expect(blocks.whereType<MdDivider>().length, 1);
      expect(blocks.whereType<MdParagraph>().single.text, '普通段落');
    });

    test('未闭合代码块安全到达文末', () {
      final blocks = parseMarkdownBlocks('```dart\n未闭合');
      expect(blocks.single, isA<MdCode>());
      expect((blocks.single as MdCode).code, '未闭合');
    });
  });

  group('parseMarkdownInline', () {
    test('粗体 / 斜体 / 删除线 / 行内代码', () {
      final parts = parseMarkdownInline('**粗** *斜* ~~删~~ `码`');
      expect(parts.whereType<MdBold>().single.text, '粗');
      expect(parts.whereType<MdItalic>().single.text, '斜');
      expect(parts.whereType<MdStrike>().single.text, '删');
      expect(parts.whereType<MdInlineCode>().single.text, '码');
    });

    test('可点击链接解析为 label + url', () {
      final parts = parseMarkdownInline('详见 [发布页](https://example.com/a)');
      final link = parts.whereType<MdLink>().single;
      expect(link.label, '发布页');
      expect(link.url, 'https://example.com/a');
    });

    test('未闭合标记按原文本回退，不抛异常', () {
      final bold = parseMarkdownInline('**未闭合');
      expect(
        bold.whereType<MdPlain>().map((e) => e.text).join(),
        contains('未闭合'),
      );
      final code = parseMarkdownInline('`未闭合');
      expect(
        code.whereType<MdPlain>().map((e) => e.text).join(),
        contains('未闭合'),
      );
    });

    test('相邻 Plain 合并', () {
      final parts = parseMarkdownInline('纯文本');
      expect(parts.length, 1);
      expect(parts.single, isA<MdPlain>());
    });
  });
}
