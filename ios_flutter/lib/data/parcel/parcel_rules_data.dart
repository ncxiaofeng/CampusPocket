// 默认规则与 Android assets/parcel_rules.json 保持一致（由同一份 JSON 同步生成）。
// 修改规则时请同时更新两端，避免 iOS / Android 行为漂移。
const String defaultParcelRulesJson = r'''
{
  "schemaVersion": 1,
  "updatedAt": "2026-12-23",
  "providers": {
    "taobao_cainiao": {
      "key": "taobao_cainiao",
      "displayName": "淘宝 / 菜鸟",
      "platform": "TAOBAO_CAINIAO",
      "entryUrl": "https://market.m.taobao.com/app/cn-yz/multi-activity/authCode.html",
      "alternateEntryUrls": [],
      "fallbackSchemes": [
        "tbopen://m.taobao.com/tbopen/index.html?h5Url=https%3A%2F%2Fmarket.m.taobao.com%2Fapp%2Fcn-yz%2Fmulti-activity%2FauthCode.html",
        "taobao://m.taobao.com/tbopen/index.html?h5Url=https%3A%2F%2Fmarket.m.taobao.com%2Fapp%2Fcn-yz%2Fmulti-activity%2FauthCode.html",
        "alipays://platformapi/startapp?appId=20000754",
        "cainiao://"
      ],
      "blockedAutoSchemes": ["tbopen", "taobao", "cainiao", "alipays", "intent"],
      "injectCss": ""
    },
    "pdd": {
      "key": "pdd",
      "displayName": "拼多多",
      "platform": "PDD",
      "entryUrl": "https://mobile.yangkeduo.com/mdkd/package?tab=ID_CODE",
      "alternateEntryUrls": ["https://m.pinduoduo.net/mdkd/package?tab=ID_CODE"],
      "fallbackSchemes": [
        "pinduoduo://com.xunmeng.pinduoduo/mdkd/package?tab=ID_CODE",
        "pinduoduo://mdkd/package?tab=ID_CODE",
        "pinduoduo://"
      ],
      "blockedAutoSchemes": ["pinduoduo", "intent"],
      "injectCss": ""
    }
  },
  "carriers": [
    {
      "code": "SF",
      "name": "顺丰速运",
      "kuaidi100Code": "shunfeng",
      "prefixes": ["SF"],
      "patterns": ["^SF\\d{10,15}$"],
      "numericPatterns": [],
      "nameHints": ["顺丰速运", "顺丰快递", "顺丰"],
      "requiresPhoneTail4": true,
      "supportsPhoneTail4": true
    },
    {
      "code": "YTO",
      "name": "圆通速递",
      "kuaidi100Code": "yuantong",
      "prefixes": ["YT"],
      "patterns": ["^YT\\d{10,15}$"],
      "numericPatterns": [],
      "nameHints": ["圆通速递", "圆通快递", "圆通"],
      "requiresPhoneTail4": false,
      "supportsPhoneTail4": true
    },
    {
      "code": "ZTO",
      "name": "中通快递",
      "kuaidi100Code": "zhongtong",
      "prefixes": ["ZTO"],
      "patterns": ["^ZTO\\d{10,15}$"],
      "numericPatterns": ["^7[3-9]\\d{10}$"],
      "nameHints": ["中通快递", "中通速递", "中通"],
      "requiresPhoneTail4": false,
      "supportsPhoneTail4": true
    },
    {
      "code": "STO",
      "name": "申通快递",
      "kuaidi100Code": "shentong",
      "prefixes": ["STO"],
      "patterns": ["^STO\\d{10,15}$"],
      "numericPatterns": ["^(?:77|88)\\d{10}$"],
      "nameHints": ["申通快递", "申通"],
      "requiresPhoneTail4": false,
      "supportsPhoneTail4": false
    },
    {
      "code": "YD",
      "name": "韵达速递",
      "kuaidi100Code": "yunda",
      "prefixes": ["YD"],
      "patterns": ["^YD\\d{10,15}$"],
      "numericPatterns": ["^(?:31|32|33|38|39|43|46|50|59|66|69|78|80)\\d{11}$"],
      "nameHints": ["韵达速递", "韵达快递", "韵达"],
      "requiresPhoneTail4": false,
      "supportsPhoneTail4": true
    },
    {
      "code": "JT",
      "name": "极兔速递",
      "kuaidi100Code": "jtexpress",
      "prefixes": ["JT"],
      "patterns": ["^JT\\d{10,15}$"],
      "numericPatterns": [],
      "nameHints": ["极兔速递", "极兔快递", "极兔"],
      "requiresPhoneTail4": false,
      "supportsPhoneTail4": false
    },
    {
      "code": "JD",
      "name": "京东物流",
      "kuaidi100Code": "jd",
      "prefixes": ["JDVA", "JDVB", "JDVC", "JDV", "JDX", "JD"],
      "patterns": ["^JD[A-Z0-9]{8,16}$"],
      "numericPatterns": [],
      "nameHints": ["京东物流", "京东快递", "京东"],
      "requiresPhoneTail4": false,
      "supportsPhoneTail4": false
    },
    {
      "code": "EMS",
      "name": "邮政 EMS",
      "kuaidi100Code": "ems",
      "prefixes": ["EMS"],
      "patterns": ["^EMS\\d{8,15}$", "^E[A-Z]\\d{9}CN$"],
      "numericPatterns": ["^(?:9[89]|1[0-3])\\d{11}$"],
      "nameHints": ["中国邮政", "邮政 EMS", "邮政EMS", "邮政快递包裹", "邮政快递", "邮政", "EMS"],
      "requiresPhoneTail4": false,
      "supportsPhoneTail4": false
    },
    {
      "code": "DBL",
      "name": "德邦快递",
      "kuaidi100Code": "debangkuaidi",
      "prefixes": ["DBL", "DPK"],
      "patterns": ["^(?:DBL|DPK)\\d{8,15}$"],
      "numericPatterns": [],
      "nameHints": ["德邦快递", "德邦物流", "德邦"],
      "requiresPhoneTail4": false,
      "supportsPhoneTail4": false
    },
    {
      "code": "CNSD",
      "name": "菜鸟速递",
      "kuaidi100Code": "cainiaozhihui",
      "prefixes": ["CNSD"],
      "patterns": ["^CNSD\\d{10,15}$"],
      "numericPatterns": [],
      "nameHints": ["菜鸟速递"],
      "requiresPhoneTail4": false,
      "supportsPhoneTail4": false
    },
    {
      "code": "DN",
      "name": "丹鸟",
      "kuaidi100Code": "cainiaozhihui",
      "prefixes": ["DN"],
      "patterns": ["^DN\\d{10,15}$"],
      "numericPatterns": [],
      "nameHints": ["丹鸟快递", "丹鸟速递", "丹鸟", "菜鸟直送"],
      "requiresPhoneTail4": false,
      "supportsPhoneTail4": false
    },
    {
      "code": "KY",
      "name": "跨越速运",
      "kuaidi100Code": "kuayue",
      "prefixes": ["KY"],
      "patterns": ["^KY\\d{10,15}$"],
      "numericPatterns": [],
      "nameHints": ["跨越速运", "跨越"],
      "requiresPhoneTail4": false,
      "supportsPhoneTail4": false
    },
    {
      "code": "FW",
      "name": "丰网速运",
      "kuaidi100Code": "fengwang",
      "prefixes": ["FW"],
      "patterns": ["^FW\\d{10,15}$"],
      "numericPatterns": [],
      "nameHints": ["丰网速运", "丰网"],
      "requiresPhoneTail4": false,
      "supportsPhoneTail4": false
    },
    {
      "code": "SXJD",
      "name": "顺心捷达",
      "kuaidi100Code": "shunxinjieta",
      "prefixes": ["SXJD", "SX"],
      "patterns": ["^SX(?:JD)?\\d{10,15}$"],
      "numericPatterns": [],
      "nameHints": ["顺心捷达"],
      "requiresPhoneTail4": false,
      "supportsPhoneTail4": false
    }
  ],
  "smsAndNotificationRules": {
    "gateKeywords": [
      "取件码", "取货码", "提货码", "取件", "取货", "驿站", "快递柜", "丰巢", "速递易", "近邻宝",
      "兔喜", "妈妈驿站", "多多驿站", "快递超市", "代收点", "菜鸟裹裹", "菜鸟驿站", "到件", "待取",
      "包裹", "快件", "快递", "物流", "签收", "派送", "派件", "入库", "领取"
    ],
    "pickupSignalKeywords": [
      "取件", "取货", "提货", "凭", "领取", "取件码", "取货码", "提货码", "驿站", "快递柜", "丰巢",
      "速递易", "近邻宝", "兔喜", "妈妈驿站", "多多驿站", "快递超市", "代收", "已到", "到达", "到件",
      "入库", "待取", "请取", "签收", "派送", "派件", "自提"
    ],
    "rejectKeywords": [
      "验证码", "校验码", "动态码", "短信码", "登录码", "注册码", "登录", "注册", "银行", "信用卡", "借记卡", "储蓄卡",
      "贷款", "借款", "额度", "提现", "还款", "逾期", "征信", "理财", "基金", "股票", "保险",
      "积分兑换", "积分商城", "抽奖", "中奖", "优惠券", "领券", "满减", "秒杀", "促销", "抢购",
      "加盟", "招聘", "兼职", "刷单", "返利", "红包", "消费提醒", "支出", "收入", "转账", "充值",
      "支付密码"
    ],
    "pickupCodeAnchors": [
      "取件码", "取货码", "提货码", "取件密码", "取货号", "取件号", "开柜码", "开箱码", "领取码", "自提码", "凭"
    ],
    "phoneTailPatterns": [
      "(?:手机尾号|手机后4位|手机号后四位|手机号码后四位|手机尾号后四位|尾号|预留手机号后四位|联系电话尾号)[：:为是\\s]*(\\d{4})(?!\\d)"
    ],
    "stationPatterns": [
      "[【\\[［]([^】\\]］]{0,40}?(?:菜鸟驿站|多多驿站|妈妈驿站|兔喜生活|兔喜快递超市|快递超市|丰巢快递柜|丰巢|中邮速递易|速递易|近邻宝快递柜|近邻宝|代收点|驿站|快递柜|服务中心|服务点)[^】\\]］]{0,30})[】\\]］]",
      "(?:请到|请至|请前往|前往|已到达|已到|到达|到|至|在|位于|地址[:：]?|地点[:：]?|位置[:：]?)[:：\\s]*([\\u4e00-\\u9fa5A-Za-z0-9()（）·\\-]{2,30}?(?:菜鸟驿站|多多驿站|妈妈驿站|兔喜生活|兔喜快递超市|快递超市|丰巢快递柜|丰巢|中邮速递易|速递易|近邻宝快递柜|近邻宝|代收点|驿站|快递柜|服务中心|服务点|便利店|超市|店|柜))",
      "([\\u4e00-\\u9fa5A-Za-z0-9·\\-]{0,24}(?:菜鸟驿站|多多驿站|妈妈驿站|兔喜生活|兔喜快递超市|快递超市|丰巢快递柜|丰巢|中邮速递易|速递易|近邻宝快递柜|近邻宝|代收点|驿站|快递柜|服务中心|服务点)[（(][^）)]{0,20}[）)])",
      "([\\u4e00-\\u9fa5A-Za-z0-9()（）·\\-]{2,24}?(?:菜鸟驿站|多多驿站|妈妈驿站|兔喜生活|兔喜快递超市|快递超市|丰巢快递柜|丰巢|中邮速递易|速递易|近邻宝快递柜|近邻宝|代收点|驿站|快递柜|服务中心|服务点))"
    ],
    "platformHints": [
      {"platform": "PDD", "keywords": ["拼多多", "多多买菜", "多多驿站", "多多快递", "pinduoduo"]},
      {"platform": "DOUYIN", "keywords": ["抖音商城", "抖音快递", "抖音电商", "抖音", "抖店"]},
      {"platform": "VIPSHOP", "keywords": ["唯品会", "vipshop"]},
      {"platform": "JD", "keywords": ["京东商城", "京东快递", "京东物流", "京东", "京喜"]},
      {"platform": "TAOBAO_CAINIAO", "keywords": ["菜鸟裹裹", "菜鸟驿站", "菜鸟速递", "淘宝", "天猫", "淘天", "丹鸟"]}
    ],
    "templates": [
      {"id": "cainiao_station", "summary": "菜鸟驿站入库短信", "platform": "TAOBAO_CAINIAO", "carrierCode": "", "keywords": ["菜鸟驿站", "取件码"]},
      {"id": "pdd_parcel", "summary": "拼多多包裹取件通知", "platform": "PDD", "carrierCode": "", "keywords": ["拼多多", "取件码"]},
      {"id": "duoduo_station", "summary": "多多驿站取件通知", "platform": "PDD", "carrierCode": "", "keywords": ["多多驿站", "取件码"]},
      {"id": "hive_box", "summary": "丰巢快递柜取件通知", "platform": "OTHER", "carrierCode": "", "keywords": ["丰巢", "取件码"]},
      {"id": "post_easy_box", "summary": "中邮速递易 / 近邻宝快递柜取件通知", "platform": "OTHER", "carrierCode": "", "keywords": ["速递易", "取件码"]},
      {"id": "tuxi_station", "summary": "兔喜生活 / 兔喜快递超市取件通知", "platform": "OTHER", "carrierCode": "", "keywords": ["兔喜", "取件码"]},
      {"id": "mama_station", "summary": "妈妈驿站取件通知", "platform": "OTHER", "carrierCode": "", "keywords": ["妈妈驿站", "取件码"]},
      {"id": "express_supermarket", "summary": "快递超市 / 代收点取件通知", "platform": "OTHER", "carrierCode": "", "keywords": ["快递超市", "取件码"]},
      {"id": "sf_pickup", "summary": "顺丰驿站 / 丰巢取件提醒", "platform": "OTHER", "carrierCode": "SF", "keywords": ["顺丰", "取件码"]},
      {"id": "jd_pickup", "summary": "京东快递取件提醒", "platform": "JD", "carrierCode": "JD", "keywords": ["京东", "取件码"]},
      {"id": "douyin_pickup", "summary": "抖音商城包裹取件提醒", "platform": "DOUYIN", "carrierCode": "", "keywords": ["抖音", "取件码"]},
      {"id": "vipshop_pickup", "summary": "唯品会包裹取件提醒", "platform": "VIPSHOP", "carrierCode": "", "keywords": ["唯品会", "取件码"]}
    ]
  },
  "defaultStationAliases": {
    "stripPrefixPatterns": [
      "^(?:中国)?(?:江西省?|南昌市?|抚州市?|赣州市?|九江市?|上饶市?|宜春市?|吉安市?|景德镇市?|萍乡市?|新余市?|鹰潭市?)",
      "^(?:临川区|东乡区|青山湖区|新建区|红谷滩区|西湖区|东湖区|青云谱区|湾里区|进贤县|安义县|南昌县)"
    ],
    "stripNoisePatterns": [
      "东华理工大学?",
      "(?<!便利)店$"
    ],
    "brandAliases": [
      {"canonical": "兔喜快递超市", "keywords": ["兔喜快递超市", "兔喜生活", "兔喜"]},
      {"canonical": "妈妈驿站", "keywords": ["妈妈驿站", "妈妈"]},
      {"canonical": "多多驿站", "keywords": ["多多驿站", "多多买菜", "多多快递", "多多"]},
      {"canonical": "丰巢快递柜", "keywords": ["丰巢快递柜", "丰巢智能柜", "丰巢"]},
      {"canonical": "中邮速递易", "keywords": ["中邮速递易", "速递易"]},
      {"canonical": "近邻宝快递柜", "keywords": ["近邻宝快递柜", "近邻宝"]},
      {"canonical": "菜鸟驿站", "keywords": ["菜鸟驿站", "菜鸟裹裹", "菜鸟"]},
      {"canonical": "快递超市", "keywords": ["快递超市"]},
      {"canonical": "驿站", "keywords": ["驿站"]}
    ],
    "locationAliases": [
      {"canonical": "广兰校区", "keywords": ["广兰校区", "广兰"]},
      {"canonical": "南区", "keywords": ["南校区", "南区"]},
      {"canonical": "北门", "keywords": ["北门", "北校区", "北区"]},
      {"canonical": "西区", "keywords": ["西校区", "西区"]},
      {"canonical": "东区", "keywords": ["东校区", "东区"]}
    ],
    "canonicalAliases": [
      {"from": "菜鸟驿站店", "to": "菜鸟驿站"},
      {"from": "丰巢智能柜", "to": "丰巢快递柜"},
      {"from": "兔喜生活", "to": "兔喜快递超市"},
      {"from": "妈妈驿站店", "to": "妈妈驿站"}
    ]
  }
}
''';
