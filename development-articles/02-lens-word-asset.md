# LingoLens Lens 扫描与单词资产：让手机先看见物体，让后端理解语言

## 背景

LingoLens 的核心体验是拍照后看到物体气泡，再点开单词卡学习。这个体验背后其实拆成了两件不同的事：

- 视觉识别：图片里有什么物体。
- 语言资产：这个物体在目标语言中怎么读、怎么解释、怎么造句。

如果把这两件事都交给一个大模型请求，表面上简单，实际会遇到响应慢、成本高、输出不稳定、缓存困难等问题。LingoLens 后来的架构选择是：端侧 YOLO/TFLite 先识别物体 tag，后端把 tag 解析成稳定的多语言 `word_assets`。

对应流程图在：

- `interface/core-business-logic/02-lens-word-asset.zh.puml`
- `interface/core-business-logic/02-lens-word-asset.en.puml`
- `interface/core-business-logic/02-lens-word-asset.ja.puml`

## 功能目标

Lens 扫描与词资产模块要解决几个问题：

- 接收移动端本地 YOLO 识别出的 `detectedTags`。
- 在本地识别不足时，支持 Cloud Grounding 作为兜底。
- 快速返回当前语言方向的单词气泡和单词卡。
- 缺词时先用 seed 或 fallback，不阻塞用户首屏。
- 后台异步补齐中、英、日多语言 payload。
- 保证同一个概念词只有一份稳定资产，例如 `mug` 永远对应同一条 `word_assets`。

## 整体链路

一次普通扫描大致是这样：

1. 移动端打开摄像头。
2. 本地 YOLO/TFLite 识别出物体 tag，例如 `mug`、`keyboard`。
3. 移动端把 `detectedTags` 发给 `/api/lens/recognize`。
4. 后端生成 `sceneId`、`sceneName`。
5. 后端按用户语言偏好解析每个 tag。
6. `WordAssetManager` 先查 Redis 缓存。
7. 缓存没有就查 `word_assets`。
8. 数据不存在或不完整时，先生成 seed/fallback。
9. 接口立即返回可展示结果。
10. 后台异步 warmup 核心语言对。

如果本地 YOLO 不够好，移动端也可以把图片发给：

- `/api/lens/recognize/grounding`
- `/api/lens/recognize/grounding/stream`

Grounding LLM 会返回带坐标、多语言标签和 polygon 的节点。

## 本地 YOLO 为什么只做 tag

端侧模型的职责很明确：只负责“看见什么”。例如：

```text
mug
keyboard
bottle
chair
book
```

它不负责翻译、例句、音标。这样做有几个好处：

- 端侧推理快。
- 端侧输出结构简单。
- 后端可以统一做缓存、补全和多语言投影。
- 同一个 tag 能跨不同场景复用同一份词资产。

移动端请求体中 `detectedTags` 的结构是：

```java
// src/main/java/com/hatsune/lingolens/module/lens/dto/LensDetectedTagDTO.java
private String tag;
private String displayWord;
private Double confidence;
private Integer x;
private Integer y;
private Integer width;
private Integer height;
```

后端在 `LensManager` 中优先使用这些 tag：

```java
private List<LensRecognizedWordBO> buildRecognizedWords(Long userPkId,
                                                        Long sceneId,
                                                        LensRecognizeRequest request) {
    if (hasDetectedTags(request)) {
        List<LensRecognizedWordBO> words = buildRecognizedWordsFromTags(userPkId, sceneId, request.getDetectedTags());
        if (!words.isEmpty()) {
            return words;
        }
        return buildRecognizedWordsFromImage(userPkId, sceneId, request);
    }
    return buildRecognizedWordsFromImage(userPkId, sceneId, request);
}
```

这段代码体现了一个核心策略：本地 tag 是快路径，图片识别是兜底路径。

## 单词资产怎么设计

词资产的核心表是 `word_assets`：

```sql
CREATE TABLE word_assets (
    id BIGINT PRIMARY KEY,
    word_key VARCHAR(128) NOT NULL,
    canonical_word VARCHAR(128) NOT NULL,
    language_payloads TEXT NOT NULL,
    asset_image_url VARCHAR(512),
    asset_source VARCHAR(32) NOT NULL DEFAULT 'llm',
    create_time TIMESTAMPTZ NOT NULL DEFAULT now(),
    update_time TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uk_word_assets_word_key UNIQUE (word_key),
    CONSTRAINT ck_word_assets_language_payloads_json CHECK (jsonb_typeof(language_payloads::jsonb) = 'array')
);
```

这里最关键的是：一行表示一个概念词，而不是一个语言方向。

例如 `mug` 的多语言 payload 可以放在同一个 JSON 数组里：

```json
[
  {
    "lang": "en",
    "word": "mug",
    "phonetic": "[mug]",
    "pos": "n.",
    "explanation": "a large cup with a handle",
    "example": "She poured coffee into the mug.",
    "pronunciationPath": "?audio=mug&type=2"
  },
  {
    "lang": "ja",
    "word": "マグカップ",
    "phonetic": "magukappu",
    "pos": "名詞",
    "explanation": "...",
    "example": "...",
    "pronunciationPath": "?le=jap&audio=..."
  }
]
```

用户切换语言时，不需要复制一份词，只需要从同一条 `word_assets` 中投影不同 payload。

## 快返机制怎么做

用户拍照后的第一感受很重要。不能为了补齐全部语言资产，让用户等 LLM 生成完。`WordAssetManager.resolveWordFast` 的职责就是尽快拿到可展示卡片。

快返顺序：

1. 查 Redis：`word:asset:v4:{source}:{target}:{wordKey}`。
2. 查 PostgreSQL：`word_assets.word_key`。
3. 如果已有干净 payload，直接投影。
4. 如果缺失或脏数据，使用本地 seed 或 fallback。
5. 插入或合并 seed payload。
6. 写 Redis 缓存 30 天。

缓存 key 有版本号 `v4`，这是处理脏缓存时很实用的工程手段。格式变化或清洗策略变化时，可以通过升级 key 版本自然绕开旧缓存。

## 异步 warmup 怎么做

当前请求可能只需要 `zh-CN -> ja`，但系统希望逐渐补齐核心语言方向：

```text
zh-CN -> en
zh-CN -> ja
ja -> zh-CN
ja -> en
en -> ja
en -> zh-CN
```

`WordAssetWarmupManager` 使用小线程池异步补齐：

```java
@Async("wordAssetWarmupExecutor")
public void warmupCoreLanguagePairs(Collection<String> words) {
    Set<String> wordKeys = normalizeWords(words);
    for (String wordKey : wordKeys) {
        if (wordAssetManager.hasLlmBackedAsset(wordKey)) {
            continue;
        }
        for (LanguagePair pair : CORE_LANGUAGE_PAIRS) {
            redisDistributedLock.execute(
                    RedisKeyConstant.WORD_ASSET_RESOLVE_LOCK,
                    WARMUP_LOCK_TTL,
                    () -> {
                        wordAssetManager.enrichWord(wordKey, pair.sourceLanguage(), pair.targetLanguage());
                        return true;
                    },
                    pair.sourceLanguage(),
                    pair.targetLanguage(),
                    wordKey);
        }
    }
}
```

这里有两个关键选择：

- 用 `@Async`，避免阻塞主请求。
- 用 Redis 分布式锁，避免多实例或并发请求重复调用 LLM。

对应锁 key：

```java
WORD_ASSET_RESOLVE_LOCK("lock:word:asset:resolve:%s:%s:%s", "{lockToken}", "word asset resolve lock");
```

## 词资产状态怎么理解

`word_assets` 中有两个容易混淆的字段：

- `asset_source`
- `enrichment_status`

可以这样理解：

| 字段 | 值 | 含义 |
| --- | --- | --- |
| `asset_source` | `seed` | 本地 seed 或 fallback 生成，先保证可展示 |
| `asset_source` | `llm` | LLM 生成或补全 |
| `asset_source` | `llm_image` | 从图片识别生成 |
| `enrichment_status` | `pending` | 待补全或待修复 |
| `enrichment_status` | `enriched` | 三语 payload 完整干净 |
| `enrichment_status` | `failed` | LLM 失败，保留当前可用数据 |

这个状态设计让系统可以先服务用户，再慢慢变得更完整。

## Cloud Grounding 为什么存在

本地 YOLO 的优点是快，但也有短板：

- 开放词汇不够。
- 标签不一定适合背词。
- 分割轮廓可能受模型输出 shape 影响。
- 不能稳定提供中、英、日标签。

所以后端提供了 Grounding 接口：

```java
@PostMapping("/recognize/grounding")
LensGroundingResponse recognizeGrounding(@RequestBody String requestJson);

@PostMapping(value = "/recognize/grounding/stream", produces = MediaType.TEXT_PLAIN_VALUE)
ResponseBodyEmitter recognizeGroundingStream(@RequestBody String requestJson);
```

Grounding 的 prompt 要求模型输出结构化 JSON line：

```json
{"x":47,"y":52,"polygon":[[10,20],[35,18],[38,46],[12,48]],"labels":{"en":"figurine","zh":"simplified-chinese-noun","ja":"japanese-noun"}}
```

streaming 的价值是让物体一个个出现，而不是等完整 JSON 数组返回。用户体感会更接近实时识别。

## LLM 输出不稳定怎么处理

大模型输出 JSON 并不总是可靠，可能出现：

- 多余说明文字。
- Markdown 包裹。
- JSON 截断。
- 坐标使用像素而不是百分比。
- 标签为空或重复。

项目里通过几层方式消化：

- `LingoLensLlmClient.extractJsonObject` 尝试截取和修复 JSON。
- `LensGroundingManager.normalizeNode` 负责过滤无效节点。
- 坐标会统一归一化到 0 到 100。
- 节点按英文 id 去重。
- 中文拼音和日文罗马音尽量本地生成，而不是完全相信 LLM。

## 遇到的问题与解决方案

### 问题 1：Demo 跑通不代表真实识别跑通

早期 `mug`、`keyboard` demo 可以证明 UI 卡片能展示，但不能证明真实摄像头链路可用。

解决方式：

- 移动端接入 Camera + YOLO/TFLite。
- 后端支持 `detectedTags`。
- Grounding 作为端侧识别失败时的兜底。

### 问题 2：全部交给 LLM 太慢太贵

如果每次拍照都让 LLM 识别图片并生成词卡，成本和延迟都会很高。

解决方式：

- YOLO 负责第一步物体 tag。
- LLM 只做 fallback、enrichment、复杂 Grounding。
- 主请求先返回，异步补齐资产。

### 问题 3：多语言资产如果按方向存，会越来越乱

如果 `zh-CN -> en` 一行、`zh-CN -> ja` 一行，同一个 `mug` 会变成多份数据。缓存和唯一约束都会变复杂。

解决方式：

- `word_key` 做概念词唯一键。
- `language_payloads` 存多语言投影。
- 查询时根据用户偏好取目标语言和源语言 payload。

### 问题 4：LLM 生成的数据可能污染缓存

生成结果如果带有“我在场景中注意到...”这类句子，或者中日文 payload 直接回落成英文 key，就会污染用户体验。

解决方式：

- `WordAssetManager` 中判断 dirty payload。
- 缓存读取时发现脏数据会删除缓存。
- 后台 repair 任务扫描 `enrichment_status != enriched` 或疑似脏 payload 的资产。

## 后续可以优化什么

- 增加 `scan_trace` 表，记录 local tags、grounding nodes、最终 `word_asset_id`、耗时和模型版本。
- 给 `WordAssetWarmupManager` 增加指标：待补词数、LLM 成功率、失败原因、平均耗时。
- 给 `language_payloads` 增加 JSON schema 校验或应用层 validator。
- 给 Grounding stream 增加 trace id，串联移动端和后端日志。
- 给端侧 YOLO 做 golden image 测试，固定图片输入，断言目标 tag。

## 小结

Lens 扫描模块最重要的设计不是“用了哪个模型”，而是把模型能力分层。YOLO 负责快，大模型负责泛化，词资产系统负责稳定复用。这样一来，用户第一次扫到 `mug` 可以很快看到结果，而系统又能在后台把这个词慢慢补成完整、可切换语言、可复习的长期资产。

