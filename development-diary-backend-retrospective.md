# LingoLens 开发日记素材：按核心功能分类

## 总结

LingoLens 最初是一个“拍照识物 + 背词”的 Demo，后来逐步演进成一套闭环：

- 用户登录后，所有 `/api/**` 业务接口通过 Redis token 映射识别当前用户。
- Lens 扫描先由移动端 YOLO/TFLite 看见物体，后端再把 tag 转成多语言词资产。
- 词资产先快返 seed 或已有数据，再由异步 LLM warmup 补齐中/英/日 payload。
- 记忆宫殿、AR 扫描词本、复习任务都落 PostgreSQL，并从同一套 `word_assets` 投影展示。
- Redis 分布式锁负责防重，PostgreSQL 负责最终一致性，LLM 只做最适合它的泛化和补全。

## 功能分类总览

| 功能域 | 主要模块 | 核心表/缓存 | 对应 PUML |
| --- | --- | --- | --- |
| 用户登录与鉴权 | `UserAuthService`、`UserTokenInterceptor`、`UserPreferenceService` | `users`、`auth:token:{token}` | `interface/core-business-logic/01-user-auth.*.puml` |
| Lens 扫描与单词资产 | `LensService`、`LensManager`、`LensGroundingManager`、`WordAssetManager`、`WordAssetWarmupManager` | `word_assets`、`word:asset:v4:*`、`lock:word:asset:resolve:*` | `interface/core-business-logic/02-lens-word-asset.*.puml` |
| 记忆宫殿与 AR 扫描词本 | `MemoryPalaceService`、`MemoryPalaceManager`、`ArScanWordManager`、`MemoryPalaceImageEnhancementManager` | `memory_palaces`、`memory_palace_words`、`ar_scan_words` | `interface/core-business-logic/03-memory-palace-ar-scan.*.puml` |
| 单词卡状态、复习与首页统计 | `ReviewService`、`ReviewManager`、`HomeService`、`HomeManager` | `review_word_progress`、`memory_palace_words`、`ar_scan_words` | `interface/core-business-logic/04-review-home.*.puml` |

---

## 1. 用户登录与鉴权

### 1.1 时间节点：2026/05/22 项目骨架与账号体系

完成内容：

- 后端基础工程、用户注册、登录、个人信息页。
- JWT / token 映射、拦截器、统一响应格式。
- Jenkins / Docker 自动部署的最初尝试。

代表代码：

- `src/main/java/com/hatsune/lingolens/infrastructure/jwt/JwtTokenProvider.java`
- `src/main/java/com/hatsune/lingolens/common/auth/UserTokenInterceptor.java`
- `src/main/java/com/hatsune/lingolens/module/user/manager/UserAuthManager.java`
- `src/main/java/com/hatsune/lingolens/module/user/manager/UserPreferenceManager.java`

### 1.2 当时的问题

- 只有账号能力，还没有 LingoLens 的核心业务闭环。
- UI / API / 数据库之间还没有形成“拍照识词 -> 存词 -> 复习”的链路。
- Spring Security 层面是 `permitAll`，真正的移动端登录态需要业务拦截器来兜住。

### 1.3 解决方式与沉淀

- 注册时用昵称锁防重：`lock:user:register:nickname:{nickname}`。
- 登录时生成 HS256 JWT，同时写 Redis：`auth:token:{token} = users.id`，TTL 为 7 天。
- `/api/**` 由 `UserTokenInterceptor` 拦截，读取 Redis token 并写入 `UserContext`。
- `/lingolens/user/register` 和 `/lingolens/user/login` 不走该拦截器，保证登录注册可访问。
- 退出登录通过删除 Redis token 完成，JWT 本身不作为唯一可信状态。
- 用户偏好直接落在 `users.source_language`、`target_language`、`ui_language`、`theme_mode`，后续所有词卡投影都依赖这组偏好。

关键 Redis key：

```java
// src/main/java/com/hatsune/lingolens/common/redis/RedisKeyConstant.java
AUTH_TOKEN("auth:token:%s", "{userId}", "login token to users.id mapping"),
USER_REGISTER_NICKNAME_LOCK("lock:user:register:nickname:%s", "{lockToken}", "register nickname lock");
```

### 1.4 失败清单与价值判断

| 尝试 | 失败/问题 | 解决方式 | 是否有价值 |
| --- | --- | --- | --- |
| 只有 Spring Security permitAll | 无法表达移动端 token 登录态 | `UserTokenInterceptor` 拦截 `/api/**` | 有价值，鉴权逻辑清晰 |
| 注册只靠数据库唯一索引 | 并发时用户体验差，异常不友好 | Redis 昵称锁 + DB 唯一约束 | 有价值，成为后续分布式锁模板 |
| JWT 自身作为唯一状态 | 无法主动退出和失效 | Redis token 映射作为登录态来源 | 有价值，退出登录简单可靠 |

### 1.5 开发日记角度

标题建议：

> 《拍照背词 App 的第一步不是 AI，而是把用户身份钉牢》

主线：

- 后端基础工程；
- 注册防重；
- 登录 token；
- `/api/**` 业务接口鉴权；
- 用户偏好如何影响后续多语言词卡。

适合展示代码：

- `JwtTokenProvider`
- `UserTokenInterceptor`
- `UserAuthManager.issueToken`
- `UserPreferenceManager.getPreference`

---

## 2. Lens 扫描与单词资产

### 2.1 时间节点：2026/05/23 Lens Demo 跑通

完成内容：

- Lens 识别先以 demo 数据跑通：`mug`、`keyboard` 等单词能出现在卡片里。
- `LensManager.recognize` 生成 `sceneId`、`sceneName`、`words`。
- 识别结果开始接入词资产 warmup。

代表代码：

```java
// src/main/java/com/hatsune/lingolens/module/lens/manager/LensManager.java
public LensRecognizeBO recognize(Long userPkId, LensRecognizeRequest request) {
    String sceneName = StringUtils.hasText(request.getSceneName()) ? request.getSceneName() : DEFAULT_SCENE_NAME;
    Long sceneId = buildSceneId(userPkId, sceneName, request.getClientTraceId(), request.getImageUrl());
    List<LensRecognizedWordBO> words = buildRecognizedWords(userPkId, sceneId, request);
    wordAssetWarmupManager.warmupCoreLanguagePairs(words.stream()
            .map(LensRecognizedWordBO::getWord)
            .toList());
    return LensRecognizeBO.builder()
            .sceneId(sceneId)
            .sceneName(sceneName)
            .words(words)
            .build();
}
```

失败点：

- 第一版更像“sample.html 复刻”，不是摄像头真实识别。
- Demo 证明了 UI 和接口能串起来，但还没证明真实扫描、资产生成、存词、复习链路都一致。

### 2.2 时间节点：2026/06/10 移动端 API 联调与 asset URL 协议

完成内容：

- Flutter 端接入 Dio、JWT、记忆宫殿、复习大厅、AR 扫描词本分页。
- 生成单词场景图，加入 `assets/word_scenes/`。
- 后端数据库的 `source_image_url` 支持指向 `asset://word_scenes/{word_key}.png`。

失败点：

- 如果所有词都复用同一张咖啡馆图片，复习卡视觉会失真。
- 如果为了开发环境把每张图都上传 OSS，会增加调试复杂度。

解决方式：

```text
asset://word_scenes/mug.png
asset://word_scenes/monitor.png
```

Flutter 用统一 helper 解析资产图或网络图：

```dart
// Lingolens_mobile/lib/shared/widgets/lingolens_scene_image.dart
ImageProvider lingolensSceneImageProvider(String imageUrl) {
  final cleanUrl = imageUrl.trim();
  final assetPath = _assetPathFromUrl(cleanUrl);
  if (assetPath != null) {
    return AssetImage(assetPath);
  }
  return NetworkImage(cleanUrl);
}
```

沉淀：

- 开发期低成本、可离线验证；
- 后端字段仍然是 URL 思维，不破坏接口结构；
- 生产环境可以把 `asset://` 替换成 OSS/CDN URL。

### 2.3 时间节点：2026/06/12 本地 YOLO + 后端词资产

完成内容：

- 移动端引入 `camera`、`tflite_flutter`、`image`。
- 随包模型：
  - `assets/models/yoloe-26n-seg-objects365.tflite`
  - `assets/models/yolo.tflite`
  - labels 文件
- 移动端 `LocalYoloObjectDetector` 支持：
  - TFLite 模型加载；
  - YOLO 输出解析；
  - NMS；
  - mask / polygon 轮廓采样；
  - 推理串行队列，避免摄像头帧并发把端侧打爆。
- 后端 `LensRecognizeRequest` 支持 `detectedTags`。

移动端核心点：

```dart
// Lingolens_mobile/lib/features/lens/data/local_object_detector.dart
class LocalYoloObjectDetector implements LocalObjectDetector {
  const LocalYoloObjectDetector({
    this.modelAsset = 'assets/models/yoloe-26n-seg-objects365.tflite',
    this.fallbackModelAssets = const <String>[
      'assets/models/yolov8n-world-seg.tflite',
      'assets/models/yolov8n-objects365.tflite',
      'assets/models/yolo.tflite',
    ],
    this.confidenceThreshold = 0.40,
    this.maxDetections = 5,
    this.numThreads = 2,
  });
}
```

端侧串行推理：

```dart
Future<T> _withInferenceLock<T>(Future<T> Function() action) async {
  final previous = _inferenceQueue;
  final completer = Completer<void>();
  _inferenceQueue = completer.future;
  await previous;
  try {
    return await action();
  } finally {
    completer.complete();
  }
}
```

后端接收本地 tag：

```java
// src/main/java/com/hatsune/lingolens/module/lens/dto/LensRecognizeRequest.java
@Valid
@Size(max = 16)
private List<LensDetectedTagDTO> detectedTags;
```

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

后端处理方式：

```java
// src/main/java/com/hatsune/lingolens/module/lens/manager/LensManager.java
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

失败点：

- 如果每次拍照都直接走大模型识别，慢、贵，而且在 2G 内存服务器上风险很高。
- 如果本地 YOLO 直接要求返回翻译、例句、音标，它不擅长；YOLO 只应该做物体 tag。

解决方式：

- 本地模型只负责“看见什么”：`mug`、`keyboard`、`bottle`。
- 后端负责“语言资产”：查缓存、查 DB、缺失时 LLM 生成。
- 首屏先快返，后台慢慢补齐多语言资产。

### 2.4 时间节点：2026/06/12 异步多语言补全与 Redis 分布式锁

目标：

用户扫描到 `mug` 后，当前请求只需要当前语言方向，例如 `zh-CN -> ja`。但为了后续切换语言、词本搜索、复习卡展示，需要逐渐补齐核心语言方向：

```text
zh-CN -> en
zh-CN -> ja
ja -> zh-CN
ja -> en
en -> ja
en -> zh-CN
```

第一版问题：

- 同一个词被多个请求同时触发时，会重复调用 LLM；
- 多实例部署时，JVM 本地锁没用；
- 如果同步补全 6 个语言方向，接口响应会非常慢。

解决方案：

- `WordAssetWarmupManager` 使用 `@Async("wordAssetWarmupExecutor")` 后台补。
- 线程池非常小，适合低内存服务器。
- 每个词 + 语言方向使用 Redis 分布式锁。
- 缺资产先插 seed / fast payload，LLM 后台慢慢 enrich。

线程池：

```java
// src/main/java/com/hatsune/lingolens/config/AsyncConfig.java
@Bean("wordAssetWarmupExecutor")
public Executor wordAssetWarmupExecutor() {
    ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
    executor.setCorePoolSize(1);
    executor.setMaxPoolSize(2);
    executor.setQueueCapacity(128);
    executor.setThreadNamePrefix("word-asset-warmup-");
    executor.initialize();
    return executor;
}
```

分布式锁：

```java
// src/main/java/com/hatsune/lingolens/common/lock/RedisDistributedLock.java
Boolean locked = stringRedisTemplate.opsForValue().setIfAbsent(lockKey, lockToken, ttl);
if (!Boolean.TRUE.equals(locked)) {
    throw new BizException("request is processing, please retry later");
}
try {
    return supplier.get();
} finally {
    stringRedisTemplate.execute(UNLOCK_SCRIPT, Collections.singletonList(lockKey), lockToken);
}
```

缓存与锁 key：

```java
// src/main/java/com/hatsune/lingolens/common/redis/RedisKeyConstant.java
WORD_ASSET("word:asset:v4:%s:%s:%s", "LensWordInfoBO JSON", "global word asset cache"),
WORD_ASSET_RESOLVE_LOCK("lock:word:asset:resolve:%s:%s:%s", "{lockToken}", "word asset resolve lock");
```

异步预热：

```java
// src/main/java/com/hatsune/lingolens/module/wordasset/manager/WordAssetWarmupManager.java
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

架构图：

```plantuml
@startuml
title Word Asset Fast Return + Async Warmup

actor User
participant "Flutter Camera" as App
participant "Lens API" as Lens
participant "WordAssetManager" as Asset
database Redis
database PostgreSQL
participant "Warmup Executor" as Warmup
participant "LLM Provider" as LLM

User -> App: scan object
App -> App: YOLO detects tag=mug
App -> Lens: POST /api/lens/recognize detectedTags
Lens -> Asset: resolveWordFast(mug, current pair)
Asset -> Redis: GET word:asset:v4:source:target:mug
alt cache hit
  Redis --> Asset: LensWordInfoBO
else cache miss
  Asset -> PostgreSQL: SELECT word_assets WHERE word_key=mug
  alt DB hit and clean
    PostgreSQL --> Asset: language_payloads
  else missing/dirty
    Asset -> PostgreSQL: INSERT/UPDATE seed payload
  end
  Asset -> Redis: SET cache 30d
end
Lens --> App: return tags immediately
Lens -> Warmup: fire-and-forget core language pairs
Warmup -> Redis: SETNX lock:word:asset:resolve:...
Warmup -> LLM: generate enriched payload
Warmup -> PostgreSQL: merge language_payloads
Warmup -> Redis: refresh cache

@enduml
```

开发日记角度：

- 可以命名为《2G 服务器上的 LLM 后端：接口快返，资产慢补》。
- 最有价值的点：不是“调 LLM”，而是“什么时候不调 LLM”。

### 2.5 时间节点：2026/06/24 词资产 schema 简化

背景：

多语言版本最开始容易走向两个错误方向：

1. 每种语言方向一行，例如 `zh-CN -> en`、`zh-CN -> ja` 各自一行；
2. 每种语言一堆列，例如 `display_word_ja`、`phonetic_ja`、`example_ja`。

失败原因：

- 用户切语言时，同一个概念词会变成多份数据；
- Redis key 和 DB 唯一约束容易出现脏缓存；
- 英文音标、中文拼音、日文罗马音其实是同一类“发音显示字段”，不应该拆成互相独立的概念。

最终方案：

`word_assets` 一行表示一个概念词，`language_payloads` JSON 数组存多语言投影。

```sql
-- sql/word_asset.sql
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

payload 形态：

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

查询时根据用户偏好投影：

```sql
-- src/main/java/com/hatsune/lingolens/module/review/mapper/ReviewRecordMapper.java
LEFT JOIN LATERAL (
    SELECT item.value AS payload
    FROM jsonb_array_elements(asset.language_payloads::jsonb) AS item(value)
    WHERE item.value ->> 'lang' = CASE
        WHEN lower(coalesce(#{targetLanguage}, 'en')) LIKE 'zh%' THEN 'zh'
        WHEN lower(coalesce(#{targetLanguage}, 'en')) LIKE 'ja%' THEN 'ja'
        ELSE 'en'
    END
    LIMIT 1
) target_payload ON TRUE
```

代价：

- SQL 复杂度上升；
- 需要处理 JSON 脏数据和 fallback；
- 但换来的是词资产的一致性：`mug` 永远是一份资产。

### 2.6 时间节点：2026/06/24 大模型 Grounding 流程

背景：

本地 YOLO 能给出 `cup`、`keyboard`，但有几个短板：

- 开放词汇不够；
- 标签不一定适合背词；
- 有 bbox，但语义、中文、日文标签不稳定；
- 分割轮廓可能受模型输出 shape 影响。

于是加入 Cloud Grounding：

- `/api/lens/recognize/grounding`
- `/api/lens/recognize/grounding/stream`

服务接口：

```java
// src/main/java/com/hatsune/lingolens/module/lens/service/LensService.java
@PostMapping("/recognize/grounding")
LensGroundingResponse recognizeGrounding(@RequestBody String requestJson);

@PostMapping(value = "/recognize/grounding/stream", produces = MediaType.TEXT_PLAIN_VALUE)
ResponseBodyEmitter recognizeGroundingStream(@RequestBody String requestJson);
```

核心 Prompt 约束：

```java
// src/main/java/com/hatsune/lingolens/module/lens/manager/LensGroundingManager.java
Output schema for EACH LINE:
{"x":47,"y":52,"polygon":[[10,20],[35,18],[38,46],[12,48]],"labels":{"en":"figurine","zh":"simplified-chinese-noun","ja":"japanese-noun"}}
```

为什么要 streaming：

- 用户拍照后，如果等完整 JSON 数组返回，体感会慢；
- streaming 可以一个物体一个物体地出现；
- 后端用 `ResponseBodyEmitter` 逐行输出 JSON。

```java
// src/main/java/com/hatsune/lingolens/module/lens/service/impl/LensServiceImpl.java
public ResponseBodyEmitter recognizeGroundingStream(@RequestBody String requestJson) {
    ResponseBodyEmitter emitter = new ResponseBodyEmitter(240_000L);
    ...
    CompletableFuture.runAsync(() -> streamGroundingNodes(request, emitter));
    return emitter;
}
```

LLM 输出不稳定的修复：

```java
// src/main/java/com/hatsune/lingolens/infrastructure/llm/LingoLensLlmClient.java
private String extractJsonObject(String content) {
    int objectStart = trimmed.indexOf('{');
    ...
    if (inString) {
        json.append('"');
    }
    for (int index = stack.size() - 1; index >= 0; index--) {
        char opening = stack.get(index);
        json.append(opening == '{' ? '}' : ']');
    }
    return json.toString();
}
```

多模型分层图：

```plantuml
@startuml
title LingoLens Camera Recognition Layers

start
:Camera frame;
:Mobile YOLO/TFLite;
if (YOLO tags good enough?) then (yes)
  :Send detectedTags to backend;
  :Backend resolves word assets;
else (no)
  :Upload compressed frame/base64;
  :Backend Grounding LLM;
  :Stream JSON lines;
endif
:Return visible AR tags;
:User taps tag;
:Resolve current language card;
:Add to memory palace;
:Async warmup other languages;
stop

@enduml
```

### 2.7 时间节点：2026/06/26 调 Prompt、换模型、修 bug

从 commit 记录看，2026/06/24 到 2026/06/26 主要是：

- `change model`
- `change prompt`
- `bug fix`

这类提交说明项目进入了 AI 产品很典型的阶段：功能路径搭好了，但模型输出不稳定，开始靠 prompt、解析器、fallback 和缓存版本号来收敛。

值得写的点：

- `word:asset:v4` 这种 cache key 版本，是处理脏缓存的工程手段；
- LLM JSON parser 做了截断修复；
- Grounding 既支持 batch，也支持 stream；
- 发音不再完全依赖 LLM，而是本地生成 pronunciation path。

### 2.8 当前“摄像头功能”状态判断

结论：已经实现到工程级别，不是只有占位按钮。

已实现：

- Flutter `CameraController` 打开后置摄像头；
- live image stream；
- 本地 YOLO/TFLite 推理；
- 模型和 labels 已写入 `pubspec.yaml` assets；
- 检测结果转换成 `DetectedObjectTag`；
- 支持把 tag 传给后端 `/api/lens/recognize`；
- 支持把拍摄帧 base64 传给 `/api/lens/recognize/grounding/stream`；
- 后端收到 tag 后进入词资产链路；
- 后端缺词时可以 seed 快返，再异步 LLM enrich 中英日资产。

仍需重点验证：

- 真机 / 模拟器摄像头权限；
- 不同 Android 机型 CameraX 的 fps / image format；
- YOLO 模型包体大小和低端机帧率；
- TFLite 输出 shape 是否和当前 parser 完全匹配；
- 端侧检测失败时，Cloud Grounding 是否稳定兜底；
- SSE 在弱网下是否会被代理或网关中断。

### 2.9 失败清单与价值判断

| 尝试 | 失败/问题 | 解决方式 | 是否有价值 |
| --- | --- | --- | --- |
| sample.html 复刻 | 只能证明 UI，不证明真实识别 | 接入本地 YOLO、Grounding、词资产链路 | 有价值，作为视觉和接口验收基线 |
| 全部交给 LLM 识图 | 慢、贵、输出不稳定 | 本地 YOLO 先出 tag，LLM 只做 fallback / enrichment | 非常有价值，形成多模型分层 |
| 多语言按方向存资产 | 同一词重复、缓存混乱 | `word_assets` 一概念一行，`language_payloads` 多语言 | 非常有价值，后续可扩语言 |
| 同步 LLM 生成所有语言 | 首次响应慢，服务器压力大 | fast seed + async warmup + Redis lock | 非常有价值，适合低资源服务器 |
| 日文音标交给 LLM | 容易错、格式不统一 | Kuromoji / pinyin4j 本地生成罗马音/拼音 | 有价值，降低 LLM 幻觉 |
| AI 图片全部走 OSS | 开发期复杂，模拟器依赖网络 | `asset://word_scenes` 本地资产协议 | 有价值，开发验证快 |

### 2.10 开发日记选题

文章 1：

> 《让手机先看见物体，让后端再理解语言：LingoLens 的本地 YOLO 架构》

主线：为什么不用 LLM 直接识别所有东西、CameraController + TFLite、YOLO 输出解析、`detectedTags` 传后端、后端查缓存/DB/LLM。

适合展示代码：

- `LocalYoloObjectDetector`
- `LensRecognizeRequest.detectedTags`
- `LensManager.buildRecognizedWordsFromTags`

文章 2：

> 《一个单词到底是一行，还是六行？多语言词库的表设计复盘》

主线：语言方向矩阵、separate rows/columns 的失败、`word_assets.word_key` 作为概念词、`language_payloads` 作为多语言投影、LATERAL JSON 查询的代价与收益。

适合展示代码：

- `sql/word_asset.sql`
- `WordAssetManager.toWordInfo`
- `ReviewRecordMapper.listDueToday`

文章 3：

> 《2G 服务器也能跑 AI 功能：接口快返、后台慢补、Redis 防重》

主线：不同步生成 6 个语言方向、fast seed、`@Async` 小线程池、Redis `SETNX` 分布式锁、cache key 版本化、pending repair scheduled job。

适合展示代码：

- `AsyncConfig`
- `RedisDistributedLock`
- `WordAssetWarmupManager`
- `WordAssetManager.enrichWord`

文章 4：

> 《大模型返回的 JSON 不可靠？我给识图 Grounding 做了流式解析和截断修复》

主线：Grounding LLM 为什么需要、batch vs stream、JSON line output、ResponseBodyEmitter、解析 LLM 截断 JSON、本地生成拼音/罗马音。

适合展示代码：

- `LensGroundingManager`
- `LensServiceImpl.recognizeGroundingStream`
- `LingoLensLlmClient.extractJsonObject`
- `GroundingPhoneticService`

### 2.11 后续任务

```text
1. 做一组真机 smoke test：打开摄像头、识别 5 个常见物体、加入宫殿。
2. 记录 YOLO 推理耗时 P50/P95。
3. 对 Grounding stream 增加客户端超时和重试策略。
4. 增加 scan_trace 表，记录 local tags、cloud grounding nodes、最终 word_asset_id、耗时、模型版本。
5. 给 WordAssetWarmupManager 加指标：待补词数、LLM 成功率、失败原因、平均耗时。
6. 给 language_payloads 增加 JSON schema 校验或应用层 validator，防止脏 payload 再次进入缓存。
7. 把 asset://word_scenes 和 OSS 图片策略分层：开发环境可用本地资产，生产环境默认 OSS/CDN。
```

---

## 3. 记忆宫殿与 AR 扫描词本

### 3.1 时间节点：2026/05/23 Memory Palace 与业务闭环雏形

完成内容：

- 加入 `memory_palaces`、`memory_palace_words`。
- 记忆宫殿能够保存单词、分页展示。
- 后续把加入宫殿和 AR 扫描词本记录合并为同一业务事件。

失败点：

- 单词加入记忆宫殿后，“我的 / AR 扫描词本”没有同步记录。
- 用户会看到宫殿里有词，但个人页统计为空。

解决方式：

- 后来在 `MemoryPalaceManager.addWord` 中同步调用 `ArScanWordManager.recordWord`，把“宫殿词”和“AR 扫描词本”作为同一业务事件处理。

```java
// src/main/java/com/hatsune/lingolens/module/memorypalace/manager/MemoryPalaceManager.java
memoryPalaceWordMapper.insert(word);
arScanWordManager.recordWord(userPkId, palace.getId(), palace.getSceneName(), wordAssetId, request);
```

核心教训：

- 用户看到的是“一个动作”，后端不能让它落成多个互相不一致的状态。
- 宫殿单词是用户组织记忆场景的明细，AR 扫描词本是用户级扫描资产索引，二者必须同步维护。

### 3.2 当前数据模型

核心表：

- `memory_palaces`：用户的场景容器，按 `user_pk_id + scene_key` 去重。
- `memory_palace_words`：场景中的单词，按 `user_pk_id + palace_id + word_asset_id` 去重。
- `ar_scan_words`：用户扫描词本，按 `user_pk_id + word_asset_id` 去重。

关键一致性规则：

- 同一宫殿重复加入同一个词：更新图片、锚点、更新时间，返回 `added=false`。
- 同一个词已存在于另一个宫殿：移动最新记录到目标宫殿，并更新两边 `word_count`。
- 全新单词：插入 `memory_palace_words`，同步插入或更新 `ar_scan_words`。
- 删除宫殿单词后，如果用户已经没有同一个 `word_asset_id`，同步删除 `ar_scan_words`。
- 移动宫殿单词后，同步更新 `ar_scan_words.first_palace_id` 和 `scene_name`。

### 3.3 时间节点：2026/06/24 图片增强从同步改异步

背景：

记忆宫殿希望图片有“蜡笔描边/主体突出”的效果。如果在“加入宫殿”接口里同步做图片编辑，会阻塞用户，且图片模型失败会拖垮主流程。

最终方案：

- 主事务只保存原始图和词。
- 事务提交后再异步图片增强。
- 如果图片编辑模型不可用，本地 renderer 生成 fallback。
- 回写时使用 `updateSourceImageUrlIfCurrent`，避免用户已经改过图时被异步任务覆盖。

核心代码：

```java
// src/main/java/com/hatsune/lingolens/module/memorypalace/manager/MemoryPalaceManager.java
private void scheduleImageEnhancementAfterCommit(...) {
    Runnable task = () -> imageEnhancementManager.enhanceAfterAdd(...);
    if (!TransactionSynchronizationManager.isSynchronizationActive()) {
        task.run();
        return;
    }
    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
        @Override
        public void afterCommit() {
            task.run();
        }
    });
}
```

图片增强执行：

```java
// src/main/java/com/hatsune/lingolens/module/memorypalace/manager/MemoryPalaceImageEnhancementManager.java
@Async("memoryPalaceImageExecutor")
public void enhanceAfterAdd(...) {
    ImageEditResult result = imageEditClient.editImage(prompt, originalImageUrl);
    if (result == null || (!result.hasBase64Content() && !result.hasImageUrl())) {
        result = localRenderer.render(originalImageUrl, targetWord, xPercent, yPercent);
    }
    String enhancedUrl = result.hasBase64Content()
            ? uploadEnhancedImage(userPkId, palaceWordId, targetWord, result)
            : result.getImageUrl();
    memoryPalaceWordMapper.updateSourceImageUrlIfCurrent(
            userPkId, palaceWordId, originalImageUrl, enhancedUrl);
}
```

PUML：

```plantuml
@startuml
title Memory Palace Add Word + Async Image Enhancement

actor User
participant "Mobile App" as App
participant "MemoryPalace API" as API
database PostgreSQL
participant "TransactionSynchronization" as Tx
participant "Image Executor" as Img
participant "Image Edit LLM" as Edit
participant "Local Renderer" as Local
participant OSS

User -> App: tap Add to Palace
App -> API: POST /api/memory-palace/word/add
API -> PostgreSQL: upsert palace
API -> PostgreSQL: insert/move palace word
API -> PostgreSQL: record AR scan word
API -> Tx: register afterCommit task
API --> App: return success immediately
Tx -> Img: afterCommit enhanceAfterAdd
Img -> Edit: edit image
alt edit success
  Edit --> Img: base64/url
else edit unavailable
  Img -> Local: render crayon overlay
end
Img -> OSS: upload enhanced image
Img -> PostgreSQL: update image URL if current

@enduml
```

### 3.4 失败清单与价值判断

| 尝试 | 失败/问题 | 解决方式 | 是否有价值 |
| --- | --- | --- | --- |
| 宫殿和 AR 扫描词本分开写 | 加入宫殿后个人页统计为空 | `MemoryPalaceManager` 同步 `ArScanWordManager.recordWord` | 有价值，修正一致性模型 |
| 只做 Demo 存词 | 能展示卡片，但不能解释用户级词本统计 | `memory_palace_words` + `ar_scan_words` 分层 | 有价值，区分场景明细和全局索引 |
| 图片增强放主流程 | 可能阻塞加词 | afterCommit + async executor + fallback renderer | 有价值，主链路稳定 |
| 异步直接覆盖图片 URL | 用户改图后可能被旧任务覆盖 | `updateSourceImageUrlIfCurrent` compare-and-set | 有价值，异步任务更安全 |

### 3.5 开发日记选题

文章 1：

> 《拍照背词 App 的第一坑：Demo 识别成功，不代表数据闭环成功》

主线：

- sample.html 复刻；
- Lens demo；
- 加入宫殿；
- AR 扫描词本为空；
- 通过同事务写宫殿词 + AR 扫描词解决。

适合展示代码：

- `MemoryPalaceManager.addWord`
- `ArScanWordManager.recordWord`
- `HomeManager.getHomeIndex`

文章 2：

> 《AI 图片编辑不能放主事务里：记忆宫殿图片增强的异步设计》

主线：

- 加入宫殿必须快；
- 图片编辑可以慢；
- afterCommit；
- image executor；
- LLM image edit + local fallback；
- compare-and-set 更新 URL，避免异步覆盖新图。

适合展示代码：

- `MemoryPalaceManager.scheduleImageEnhancementAfterCommit`
- `MemoryPalaceImageEnhancementManager`
- `MemoryPalaceWordMapper.updateSourceImageUrlIfCurrent`

### 3.6 后续任务

```text
1. 增加 scan_trace 表时，把 palace_id、palace_word_id、ar_scan_word_id 串起来，方便追踪一次扫描到存词的完整链路。
2. 给图片增强任务增加执行指标：排队数、成功率、fallback 率、平均耗时。
3. 对 move/delete/add 做一组幂等性测试，覆盖同宫殿重复、跨宫殿移动、删除后 AR 索引同步。
```

---

## 4. 单词卡状态、复习与首页统计

### 4.1 时间节点：2026/05/26 复习模块和“今日任务”雏形

完成内容：

- 引入 `/api/v1/review/count`、`/api/v1/review/cards`、`/api/v1/review/answer/batch`。
- 移动端做 Tinder 风格复习卡，左滑/右滑批量提交。
- 后端开始从 `memory_palace_words` 拉取待复习词。
- 首页开始从数据库统计今日新增、今日待复习、今日已完成和扫描词总数。

失败点：

- 一开始“学习进度 0/50”更像前端常量或伪目标。
- 只靠 `review_records` 明细表做实时统计，会让首页进度、今日剩余数、已答数之间很容易不一致。

解决方式：

- 后来加入 `review_word_progress`，把“一个用户对一个词资产的最新学习状态”做成聚合表。
- 明细表可以保留行为日志，聚合表负责今日计数和待复习查询。

### 4.2 单词卡状态模型

当前代码里没有独立的 `card_status` 枚举，单词卡状态由 `review_word_progress` 推导：

- 待复习：没有进度，或 `last_review_date < CURRENT_DATE`。
- 今日完成：`last_review_date = CURRENT_DATE`。
- 最近认出：`last_result = 1`。
- 最近未认出：`last_result = 0`。
- 历史表现：`correct_count / wrong_count / total_count`。

关键 SQL：

```sql
-- sql/review.sql
CREATE TABLE IF NOT EXISTS review_word_progress (
    user_pk_id BIGINT NOT NULL,
    word_asset_id BIGINT NOT NULL,
    last_word_id BIGINT,
    last_result SMALLINT NOT NULL DEFAULT 0,
    correct_count INTEGER NOT NULL DEFAULT 0,
    wrong_count INTEGER NOT NULL DEFAULT 0,
    total_count INTEGER NOT NULL DEFAULT 0,
    last_answer_time TIMESTAMPTZ,
    last_review_date DATE,
    create_time TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_review_word_progress PRIMARY KEY (user_pk_id, word_asset_id)
);
```

写入方式：

```java
// src/main/java/com/hatsune/lingolens/module/review/mapper/ReviewRecordMapper.java
@Insert("""
    INSERT INTO review_word_progress (...)
    VALUES (...)
    ON CONFLICT (user_pk_id, word_asset_id) DO UPDATE SET
        last_word_id = EXCLUDED.last_word_id,
        last_result = EXCLUDED.last_result,
        correct_count = review_word_progress.correct_count
            + CASE WHEN EXCLUDED.last_result = 1 THEN 1 ELSE 0 END,
        wrong_count = review_word_progress.wrong_count
            + CASE WHEN EXCLUDED.last_result = 1 THEN 0 ELSE 1 END,
        total_count = review_word_progress.total_count + 1,
        last_answer_time = EXCLUDED.last_answer_time,
        last_review_date = EXCLUDED.last_review_date,
        update_time = now()
""")
int upsertProgress(...);
```

首页进度：

```java
// src/main/java/com/hatsune/lingolens/module/home/manager/HomeManager.java
int todayFinishedWordCount = reviewManager.countAnsweredToday(id);
int todayReviewWordCount = reviewManager.countDueToday(id);
int dailyGoalWordCount = todayFinishedWordCount + todayReviewWordCount;
```

### 4.3 首页指标归属

首页并不是单独的业务源头，而是几个功能域的聚合投影：

- `scannedWordCount`：来自 `ar_scan_words` 总数。
- `todayNewWordCount`：来自今日新增 `ar_scan_words`。
- `todayFinishedWordCount`：来自今日已写入的 `review_word_progress`。
- `todayReviewWordCount`：来自 `memory_palace_words` left join `review_word_progress` 推导出的待复习数。
- `todayFinished`：`todayFinishedWordCount >= todayFinishedWordCount + todayReviewWordCount`。
- `menuItems`：来自后台菜单 `app_page_menus` 的 `visible_status=1`。

### 4.4 失败清单与价值判断

| 尝试 | 失败/问题 | 解决方式 | 是否有价值 |
| --- | --- | --- | --- |
| 今日学习进度写死 50 | UI 显示不可信 | `review_word_progress` + `HomeManager` DB 统计 | 有价值，进入真实产品逻辑 |
| 只保留 review_records 明细 | 查询今日状态容易慢且不一致 | 聚合表 `review_word_progress` 管当前状态 | 有价值，明细和状态分工清楚 |
| 首页自己维护学习统计 | 多源数据容易漂移 | 首页只做聚合投影，源头仍在词本和复习模块 | 有价值，降低统计口径冲突 |

### 4.5 开发日记选题

标题建议：

> 《从 0/50 假进度到数据库真实学习进度》

主线：

- 复习卡接口；
- 左滑/右滑提交；
- `review_records` 明细和 `review_word_progress` 聚合的分工；
- 首页如何从真实状态表计算“今日任务”。

适合展示代码：

- `ReviewManager.countDueToday`
- `ReviewRecordMapper.listDueToday`
- `ReviewRecordMapper.upsertProgress`
- `HomeManager.getHomeIndex`

### 4.6 后续任务

```text
1. 明确是否继续保留 review_records 明细表作为行为日志，当前主流程已主要依赖 review_word_progress。
2. 为复习状态增加更多业务字段时，优先扩展 review_word_progress，而不是让首页重新计算。
3. 增加复习链路测试：未复习 -> 今日完成 -> 第二天重新进入待复习。
4. 首页统计增加口径注释，避免 scannedWordCount、learnedWordCount、todayReviewWordCount 被前端误读。
```

---

## 5. 总体架构 PUML

```plantuml
@startuml
title LingoLens Backend-Oriented Architecture

package "Mobile" {
  [CameraController]
  [Local YOLO/TFLite]
  [Review Card Stack]
  [Memory Palace UI]
}

package "Backend API" {
  [LensService]
  [MemoryPalaceService]
  [ReviewService]
  [HomeService]
}

package "Domain Managers" {
  [LensManager]
  [LensGroundingManager]
  [WordAssetManager]
  [WordAssetWarmupManager]
  [MemoryPalaceManager]
  [ReviewManager]
}

database "PostgreSQL" {
  [word_assets]
  [memory_palaces]
  [memory_palace_words]
  [ar_scan_words]
  [review_word_progress]
}

database "Redis" {
  [word:asset:v4]
  [lock:word:asset:resolve]
  [auth:token]
}

cloud "LLM Providers" {
  [Grounding Model]
  [Enrichment Model]
  [Image Edit Model]
}

[CameraController] --> [Local YOLO/TFLite]
[Local YOLO/TFLite] --> [LensService]
[LensService] --> [LensManager]
[LensService] --> [LensGroundingManager]
[LensManager] --> [WordAssetManager]
[LensGroundingManager] --> [Grounding Model]
[WordAssetManager] --> [word_assets]
[WordAssetManager] --> [word:asset:v4]
[WordAssetWarmupManager] --> [lock:word:asset:resolve]
[WordAssetWarmupManager] --> [Enrichment Model]
[MemoryPalaceService] --> [MemoryPalaceManager]
[MemoryPalaceManager] --> [memory_palaces]
[MemoryPalaceManager] --> [memory_palace_words]
[MemoryPalaceManager] --> [ar_scan_words]
[ReviewService] --> [ReviewManager]
[ReviewManager] --> [review_word_progress]
[HomeService] --> [review_word_progress]

@enduml
```

---

## 6. 适合放在文章开头的结论

> LingoLens 最重要的技术选择，不是用了哪个大模型，而是把“用户身份”“看见物体”“生成语言资产”“记忆宫殿持久化”“复习进度统计”拆成了不同层。YOLO 负责快，大模型负责泛化，Redis 锁负责成本，PostgreSQL 负责最终一致性。这个拆分让一个从 sample.html 开始的 Demo，逐步变成了可以真实联调的背词系统。
