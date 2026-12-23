import 'parcel_rules.dart';

/// 亮码页「官方 App 极速直达」入口：一个按钮对应一组按声明顺序尝试的 scheme。
///
/// 与规则文件里的 `fallbackSchemes` 同源，避免 UI 文案 / 唤起顺序与热更新规则漂移。
class ParcelLaunchTarget {
  final String key;
  final String title;
  final String subtitle;
  final List<String> schemes;

  const ParcelLaunchTarget({
    required this.key,
    required this.title,
    required this.subtitle,
    required this.schemes,
  });
}

/// 双平台身份码 WebView 的纯策略集合（与 Android `ParcelIdentityWebPolicy` 同构）。
class ParcelIdentityWebPolicy {
  ParcelIdentityWebPolicy._();

  static const String providerTaobao = 'taobao_cainiao';
  static const String providerPdd = 'pdd';

  /// 拼多多网页版登录页：停在「当前账号未登录」时用同会话 WebView 补登录。
  static const String pddWebLoginUrl =
      'https://mobile.yangkeduo.com/login.html';

  static const Set<String> _taobaoAppSchemes = {'tbopen', 'taobao'};

  /// 已知会劫持亮码页的电商 App scheme。
  static const Set<String> blockedAutoSchemes = {
    'tbopen',
    'taobao',
    'cainiao',
    'pinduoduo',
    'alipays',
    'intent',
  };

  static const Set<String> _webSchemes = {'http', 'https'};

  /// 从 URL 中提取小写 scheme；空串 / 非法返回空串。
  static String schemeOf(String? url) {
    final trimmed = url?.trim() ?? '';
    final index = trimmed.indexOf(':');
    if (index <= 0) return '';
    return trimmed.substring(0, index).trim().toLowerCase();
  }

  /// 是否为 WebView 可直接加载的 http(s) 地址。
  static bool isWebUrl(String? url) => _webSchemes.contains(schemeOf(url));

  /// 该 URL 是否属于被禁止自动拉起的电商 App scheme。
  static bool isBlockedAutoScheme(String? url) =>
      blockedAutoSchemes.contains(schemeOf(url));

  /// 是否应拦截（返回 true 表示消费掉、不交给系统 / 外部 App）。
  static bool shouldBlockAuto(
    String? url, {
    ParcelProviderRule? provider,
  }) {
    final scheme = schemeOf(url);
    if (scheme.isEmpty) return true;
    if (_webSchemes.contains(scheme)) return false;
    if (isBlockedAutoScheme(url)) return true;
    return provider?.isAutoBlocked(url ?? '') == true;
  }

  static bool shouldLoadInWebView(
    String? url, {
    ParcelProviderRule? provider,
  }) =>
      !shouldBlockAuto(url, provider: provider);

  /// 登录 / 验证类页面的主机提示（例如 `login.m.taobao.com`、`passport.taobao.com`）。
  static const List<String> _loginOrAuthHostHints = [
    'login.',
    'passport.',
    'oauth',
    'verify',
    'captcha',
  ];

  /// 登录 / 验证类页面的路径提示（例如 `/login`、`/oauth`、`/captcha`）。
  static const List<String> _loginOrAuthPathHints = [
    '/login',
    'oauth',
    'verify',
    'captcha',
    'auth/login',
  ];

  /// 当前 URL 是否为淘宝 / 拼多多的登录、验证码或授权回调页面。
  ///
  /// 登录 / 验证页严禁注入裁剪 CSS（会误伤登录确认按钮、滑块验证层与协议勾选框），
  /// 也暂不触发 1.8s 文本抓取；规则默认 `injectCss` 为空，只有真正落到身份码页且
  /// 远端规则提供精准选择器时才允许注入。
  ///
  /// 只检查主机与路径，不检查 query，避免身份码页的 `?from=login` 之类参数被误判。
  static bool isLoginOrAuthUrl(String? url) {
    final raw = url?.trim() ?? '';
    if (raw.isEmpty) return false;
    final withoutFragment = raw.split('#').first;
    final schemeIndex = withoutFragment.indexOf('://');
    final withoutScheme =
        schemeIndex >= 0 ? withoutFragment.substring(schemeIndex + 3) : withoutFragment;
    final withoutQuery = withoutScheme.split('?').first.toLowerCase();
    if (withoutQuery.isEmpty) return false;
    final slashIndex = withoutQuery.indexOf('/');
    final host =
        slashIndex >= 0 ? withoutQuery.substring(0, slashIndex) : withoutQuery;
    if (host.isEmpty) return false;
    final path = slashIndex >= 0 ? withoutQuery.substring(slashIndex) : '';
    return _loginOrAuthHostHints.any(host.contains) ||
        _loginOrAuthPathHints.any(path.contains);
  }

  /// 用户显式点击「去官方 App」时的 scheme 尝试顺序（过滤空串、去重）。
  static List<String> fallbackSchemes(ParcelProviderRule? provider) {
    final result = <String>[];
    for (final raw in provider?.fallbackSchemes ?? const <String>[]) {
      final value = raw.trim();
      if (value.isNotEmpty && !result.contains(value)) result.add(value);
    }
    return result;
  }

  /// 「官方 App 极速直达」入口列表（按主推顺序）。
  ///
  /// - 淘宝 / 菜鸟：淘宝 App → 支付宝（菜鸟裹裹）→ 菜鸟 App；
  /// - 拼多多：一个主按钮按规则里的 `fallbackSchemes` 做四级兜底
  ///   （带包名身份码 → 身份码 → 拼多多首页 → 提示未安装）。
  ///
  /// 同一个 scheme 只出现在对应入口里，保证按钮语义与规则顺序一致。
  static List<ParcelLaunchTarget> launchTargets(
    String? providerKey,
    ParcelProviderRule? provider,
  ) {
    if (provider == null) return const [];
    final schemes = fallbackSchemes(provider);
    switch (providerKey?.trim().toLowerCase()) {
      case providerTaobao:
        return [
          ParcelLaunchTarget(
            key: 'taobao',
            title: '淘宝 · 菜鸟身份码',
            subtitle: '优先淘宝 App，一键直达身份码页',
            schemes: schemes
                .where((s) => _taobaoAppSchemes.contains(schemeOf(s)))
                .toList(),
          ),
          ParcelLaunchTarget(
            key: 'alipay',
            title: '支付宝 · 菜鸟裹裹',
            subtitle: '免装菜鸟 App，支付宝内出示身份码',
            schemes: schemes.where((s) => schemeOf(s) == 'alipays').toList(),
          ),
          ParcelLaunchTarget(
            key: 'cainiao',
            title: '菜鸟 App',
            subtitle: '已装菜鸟时最快直达',
            schemes: schemes.where((s) => schemeOf(s) == 'cainiao').toList(),
          ),
        ].where((t) => t.schemes.isNotEmpty).toList();
      case providerPdd:
        final targets = [
          ParcelLaunchTarget(
            key: 'pdd',
            title: '一键直达多多身份码',
            subtitle: '依次尝试带包名直达 → 身份码 → 拼多多首页',
            schemes: schemes,
          ),
        ].where((t) => t.schemes.isNotEmpty).toList();
        return targets;
      default:
        return const [];
    }
  }

  /// 拼多多 / 淘宝 H5 入口候选（主入口为空时用备用入口兜底）。
  static List<String> entryUrls(ParcelProviderRule? provider) {
    if (provider == null) return const [];
    final result = <String>[];
    for (final raw in [provider.entryUrl, ...provider.alternateEntryUrls]) {
      final value = raw.trim();
      if (value.isNotEmpty && !result.contains(value)) result.add(value);
    }
    return result;
  }

  /// 每个平台允许清理 Cookie 的域（只包含电商域）。
  static List<String> cookieDomainsFor(String? providerKey) {
    switch (providerKey?.trim().toLowerCase()) {
      case providerTaobao:
        return const [
          'taobao.com',
          'tmall.com',
          'cainiao.com',
          'tb.cn',
          'm.tb.cn',
          'alipay.com',
          'market.m.taobao.com',
          'm.taobao.com',
          'www.taobao.com',
          'h5.m.taobao.com',
          'login.taobao.com',
          'passport.taobao.com',
          'auth.alipay.com',
          'render.alipay.com',
        ];
      case providerPdd:
        return const [
          'pinduoduo.com',
          'yangkeduo.com',
          'pinduoduo.net',
          'yangkeduo.net',
          'm.pinduoduo.net',
          'mobile.pinduoduo.com',
          'mobile.yangkeduo.com',
          'www.pinduoduo.com',
        ];
      default:
        return const [];
    }
  }

  /// 清理 Cookie 时逐域请求的 URL 列表。
  static List<String> cookieClearUrlsFor(String? providerKey) {
    final result = <String>[];
    for (final domain in cookieDomainsFor(providerKey)) {
      for (final candidate in [
        'https://$domain/',
        'https://www.$domain/',
        'https://m.$domain/',
      ]) {
        if (!result.contains(candidate)) result.add(candidate);
      }
    }
    return result;
  }

  /// 解析 Cookie 请求头里的名称列表（只返回名称，不读取值）。
  static List<String> cookieNamesOf(String? cookieHeader) {
    final result = <String>[];
    for (final part in (cookieHeader ?? '').split(';')) {
      final index = part.indexOf('=');
      if (index <= 0) continue;
      final name = part.substring(0, index).trim();
      if (name.isNotEmpty && !result.contains(name)) result.add(name);
    }
    return result;
  }

  /// 只读提取当前 H5 页面可见文本（不读密码框、不读 Cookie、不写任何存储）。
  static String h5ExtractScript() =>
      "(function(){try{" +
      "var b=document.body;" +
      "if(!b){return '';}" +
      "var t=(b.innerText||b.textContent||'');" +
      "return t.replace(/\\s+/g,' ').trim().slice(0,12000);" +
      "}catch(e){return '';}})()";

  /// 隐藏下载条 / 打开 App 浮层的 CSS 注入脚本。
  static String cssInjectionScript(String css) {
    if (css.trim().isEmpty) return '';
    final escaped = css
        .replaceAll('\\', '\\\\')
        .replaceAll("'", r"\'")
        .replaceAll('\n', r'\n')
        .replaceAll('\r', '');
    return "(function(){try{var s=document.createElement('style');s.type='text/css';" +
        "s.appendChild(document.createTextNode('$escaped'));" +
        "(document.head||document.documentElement).appendChild(s);}catch(e){}})()";
  }
}
