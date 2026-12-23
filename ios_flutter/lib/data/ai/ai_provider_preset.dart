/// 可选 AI 服务预设（全部为 OpenAI 兼容接口，由用户自己的 API Key 直连）。
enum AiProviderPreset {
  /// 智谱 BigModel：免费开放、国内直连（推荐）。
  zhipu(
    displayName: '智谱 BigModel',
    tag: '推荐 · 免费',
    baseUrl: 'https://open.bigmodel.cn/api/paas/v4',
    textModel: 'glm-4.7-flash',
    visionModel: 'glm-4.6v-flash',
    note: '免费开放、国内直连；GLM-4.7-Flash 文本解析 + GLM-4.6V-Flash 截图识图',
    applyUrl: 'https://open.bigmodel.cn/',
  ),

  /// 阿里云百炼 OpenAI 兼容模式。
  dashscope(
    displayName: '阿里云百炼',
    tag: '兼容模式',
    baseUrl: 'https://dashscope.aliyuncs.com/compatible-mode/v1',
    textModel: 'qwen-plus',
    visionModel: 'qwen-vl-plus',
    note: '百炼 OpenAI 兼容模式；额度与计费以阿里云控制台为准',
    applyUrl: 'https://bailian.console.aliyun.com/',
  ),

  /// 硅基流动 SiliconFlow。
  siliconflow(
    displayName: '硅基流动 SiliconFlow',
    tag: '开源模型',
    baseUrl: 'https://api.siliconflow.cn/v1',
    textModel: 'Qwen/Qwen2.5-7B-Instruct',
    visionModel: 'Qwen/Qwen2.5-VL-72B-Instruct',
    note: 'OpenAI 兼容接口，可选开源文本与视觉模型',
    applyUrl: 'https://cloud.siliconflow.cn/',
  ),

  /// 任意自定义 OpenAI 兼容服务。
  custom(
    displayName: '自定义 OpenAI 兼容接口',
    tag: '自定义',
    baseUrl: '',
    textModel: '',
    visionModel: '',
    note: '自由填写 Base URL、文本模型与识图模型',
    applyUrl: '',
  );

  final String displayName;
  final String tag;
  final String baseUrl;
  final String textModel;
  final String visionModel;
  final String note;
  final String applyUrl;

  const AiProviderPreset({
    required this.displayName,
    required this.tag,
    required this.baseUrl,
    required this.textModel,
    required this.visionModel,
    required this.note,
    required this.applyUrl,
  });

  bool get isCustom => this == AiProviderPreset.custom;

  /// 按当前预设（或自定义 Base URL）拼出 chat/completions 地址。
  String chatCompletionsUrl({String? overrideBaseUrl}) {
    final custom = overrideBaseUrl?.trim();
    return buildChatCompletionsUrl(
      custom == null || custom.isEmpty ? baseUrl : custom,
    );
  }

  static const AiProviderPreset defaultPreset = AiProviderPreset.zhipu;

  static AiProviderPreset fromName(Object? raw) {
    final text = raw?.toString().trim().toLowerCase() ?? '';
    for (final preset in AiProviderPreset.values) {
      if (preset.name.toLowerCase() == text) return preset;
    }
    return defaultPreset;
  }

  /// 规范化并拼接 `/chat/completions`。
  static String buildChatCompletionsUrl(String baseUrl) {
    final cleaned = baseUrl.trim().replaceFirst(RegExp(r'/+$'), '');
    if (cleaned.isEmpty) return '';
    if (cleaned.endsWith('/chat/completions')) return cleaned;
    return '$cleaned/chat/completions';
  }
}

/// 一次识别请求实际使用的配置（仅存在于内存，不落盘、不写日志）。
class AiCallConfig {
  final AiProviderPreset preset;
  final String baseUrl;
  final String apiKey;
  final String textModel;
  final String visionModel;

  const AiCallConfig({
    required this.preset,
    required this.baseUrl,
    required this.apiKey,
    required this.textModel,
    required this.visionModel,
  });

  String get chatCompletionsUrl =>
      AiProviderPreset.buildChatCompletionsUrl(baseUrl);
}

/// 设置页回显用的本地配置快照（不包含明文 API Key）。
class AiStoredConfig {
  final bool enabled;
  final AiProviderPreset preset;
  final String baseUrl;
  final String textModel;
  final String visionModel;

  const AiStoredConfig({
    required this.enabled,
    required this.preset,
    required this.baseUrl,
    required this.textModel,
    required this.visionModel,
  });
}
