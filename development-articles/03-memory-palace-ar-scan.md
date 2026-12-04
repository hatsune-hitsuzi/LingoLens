# LingoLens 记忆宫殿与 AR 扫描词本：保存单词不是一条 insert

## 背景

在 LingoLens 中，用户扫到一个物体后会点击保存。这个动作看起来只是“把单词加入记忆宫殿”，但后端实际上要同时维护几件事：

- 用户在哪个场景保存了这个词。
- 这个词在该场景里的图片和锚点坐标是什么。
- 用户全局扫描词本里是否已经有这个词。
- 首页统计是否能看到这个新增词。
- 后台是否需要补齐词资产和增强图片。

如果这些动作分散在多个接口里，很容易出现“宫殿里有词，但 AR 词本为空”“首页统计不变”“重复保存出多条记录”等问题。因此这一块的核心设计是：把保存动作视为一个业务事件，而不是一条简单 insert。

对应流程图在：

- `interface/core-business-logic/03-memory-palace-ar-scan.zh.puml`
- `interface/core-business-logic/03-memory-palace-ar-scan.en.puml`
- `interface/core-business-logic/03-memory-palace-ar-scan.ja.puml`

## 功能目标

记忆宫殿与 AR 扫描词本模块要解决：

- 支持按场景保存单词。
- 支持宫殿列表、宫殿内单词分页、搜索、排序。
- 支持单词移动和删除。
- 同步维护用户级 AR 扫描词本。
- 避免同一宫殿重复保存同一词。
- 避免同一用户的 AR 词本重复记录同一词资产。
- 保存成功后异步增强图片，不阻塞主流程。

## 数据模型

核心表有三张：

### `memory_palaces`

表示用户的记忆场景。

关键字段：

- `id`
- `user_pk_id`
- `scene_key`
- `scene_name`
- `cover_url`
- `word_count`
- `sort_order`

唯一约束：

```sql
CONSTRAINT uk_memory_palaces_user_scene UNIQUE (user_pk_id, scene_key)
```

这意味着同一个用户不能创建两个同名场景。

### `memory_palace_words`

表示某个宫殿里的单词。

关键字段：

- `palace_id`
- `user_pk_id`
- `word_asset_id`
- `anchor_x_percent`
- `anchor_y_percent`
- `source_image_url`

唯一约束：

```sql
CONSTRAINT uk_memory_palace_words_palace_asset UNIQUE (user_pk_id, palace_id, word_asset_id)
```

这意味着同一个宫殿里同一个词资产只保留一条。

### `ar_scan_words`

表示用户级扫描词本索引。

关键字段：

- `user_pk_id`
- `word_asset_id`
- `source_image_url`
- `scene_name`
- `first_palace_id`

唯一约束：

```sql
CONSTRAINT uk_ar_scan_words_user_asset UNIQUE (user_pk_id, word_asset_id)
```

这意味着同一个用户的扫描词本里，同一个词资产只保留一条。

## 加入单词流程怎么实现

入口是 `/api/memory-palace/word/add`，主流程在 `MemoryPalaceServiceImpl.addWord` 和 `MemoryPalaceManager.addWord`。

整体步骤：

1. 解析请求并校验 `wordAssetId` 或 `word` 至少有一个。
2. 获取 Redis 添加锁。
3. 查找或创建宫殿。
4. 解析 `wordAssetId`。
5. 判断同宫殿是否已有该词。
6. 判断该词是否已存在于其他宫殿。
7. 插入、更新或移动 `memory_palace_words`。
8. 同步写入或更新 `ar_scan_words`。
9. 更新宫殿 `word_count` 和 `cover_url`。
10. 事务提交后触发词资产 warmup。
11. 事务提交后触发图片增强。

添加锁的维度是：

```text
lock:memory-palace:word:add:{userPkId}:{sceneName}:{wordOrAsset}
```

它防止同一个用户在同一个场景里并发重复保存同一个词。

## 三种保存分支

### 分支 1：同宫殿已存在

如果同一个宫殿已经有该 `word_asset_id`，后端不再插入新行，而是更新：

- `sourceImageUrl`
- `anchorXPercent`
- `anchorYPercent`
- `updateTime`

同时同步更新 AR 扫描词本。

业务返回 `added=false`，表示不是全新加入，而是刷新已有记录。

### 分支 2：同一词存在于其他宫殿

如果用户之前已经在另一个宫殿保存过同一个词资产，当前逻辑会把最新记录移动到目标宫殿。

移动时要做几件事：

- 更新 `memory_palace_words.palace_id`。
- 更新源宫殿 `word_count - 1`。
- 更新目标宫殿 `word_count + 1`。
- 更新目标宫殿封面。
- 同步 AR 词本的 `first_palace_id` 和 `scene_name`。

这样可以避免同一个用户对同一个词资产产生多份跨宫殿记录。

### 分支 3：全新单词

如果用户从未保存过这个词资产：

```java
memoryPalaceWordMapper.insert(word);
arScanWordManager.recordWord(userPkId, palace.getId(), palace.getSceneName(), wordAssetId, request);
```

这里最重要的是第二行。早期没有这一步时，出现过“宫殿里有词，但个人页统计为空”的问题。原因是首页扫描词数量来自 `ar_scan_words`，而不是直接扫 `memory_palace_words`。

## AR 扫描词本的角色

AR 扫描词本不是原始扫描流水，也不是宫殿单词的复制表。它更像用户级词资产索引：

- 一个用户一个词资产只保留一行。
- 记录这个词最近关联的场景、图片和宫殿。
- 首页的 `scannedWordCount` 和 `todayNewWordCount` 都依赖它。
- AR 词本分页也从它查询。

`ArScanWordManager.recordWord` 的逻辑很直接：

- 如果 `user_pk_id + word_asset_id` 已存在，更新场景、图片和宫殿。
- 如果不存在，插入一条新记录。

这样可以把“场景里的词”和“用户词本里的词”分开建模，同时保持一致。

## 移动和删除怎么保持一致

### 移动单词

移动时要处理目标宫殿是否已有同一词资产：

- 如果没有，直接更新 `palace_id`。
- 如果有，合并到目标记录，并删除源记录。

然后更新两边宫殿计数，并同步：

```java
arScanWordManager.moveWord(
        userPkId,
        word.getWordAssetId(),
        targetPalace.getId(),
        targetPalace.getSceneName());
```

### 删除单词

删除宫殿词后，后端会判断用户是否还保留同一个 `word_asset_id`：

```java
if (defaultZero(memoryPalaceWordMapper.countByUserAndAsset(userPkId, word.getWordAssetId())) == 0) {
    arScanWordManager.removeWord(userPkId, word.getWordAssetId());
}
```

只有用户已经没有这个词资产时，才删除 AR 扫描词本记录。这样能避免删除一个宫殿里的词时，误删另一个场景仍然需要的词本索引。

## 图片增强为什么异步

记忆宫殿希望图片有“蜡笔描边/主体突出”的效果。这个功能很适合 AI 图片编辑，但绝不能放在主事务里同步做。

原因：

- 图片编辑慢。
- 图片模型可能失败。
- OSS 上传可能失败。
- 用户保存单词的主链路必须快。

所以当前设计是：

1. 主事务保存原始图片 URL。
2. 注册 `afterCommit` 任务。
3. 事务提交后异步执行图片增强。
4. AI 图片编辑不可用时，用本地 renderer 画白色蜡笔轮廓。
5. 上传增强图。
6. 只有当原始 URL 仍然是当前值时，才回写增强图 URL。

核心代码：

```java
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

`updateSourceImageUrlIfCurrent` 是这条链路里非常关键的一点。它避免了异步任务晚回来时覆盖用户已经更新过的图片。

## 核心技术点

### 1. 一个用户动作对应多个一致性写入

“保存单词”至少涉及：

- `memory_palaces`
- `memory_palace_words`
- `ar_scan_words`
- `word_assets`

因此它不是简单的 insert，而是一个需要考虑去重、移动、统计和索引同步的业务事件。

### 2. 宫殿明细和用户词本索引分开

`memory_palace_words` 解决“这个词在哪个场景里”，`ar_scan_words` 解决“这个用户扫过哪些词”。分开后，查询和统计会更清晰。

### 3. 写主链路，异步做增强

主链路只保证核心数据保存成功，AI 图片增强放在 `afterCommit` 后异步执行。即使增强失败，保存单词也不受影响。

### 4. 比较后更新，避免异步覆盖

异步任务回写时不能直接 update，必须确认当前图片仍然是它当初处理的那张图。这是所有异步后处理都应该有的安全意识。

## 遇到的问题与解决方案

### 问题 1：宫殿有词，AR 词本为空

早期只写 `memory_palace_words`，没有同步 `ar_scan_words`。结果用户保存成功后，宫殿页能看到词，但个人页和 AR 词本统计为空。

解决方式：

- 在 `MemoryPalaceManager.addWord` 中同步调用 `ArScanWordManager.recordWord`。
- 把宫殿词和 AR 词本记录视为一个业务事件。

### 问题 2：重复加入同一个词

如果用户连续点击保存，可能产生重复数据。

解决方式：

- Redis 添加锁防并发。
- `memory_palace_words` 用唯一约束防同宫殿重复。
- 业务层对已存在记录走更新分支。

### 问题 3：图片 AI 影响保存速度

同步图片编辑会让保存接口变慢，甚至因为 AI 失败导致保存失败。

解决方式：

- `afterCommit` 后异步增强。
- AI 不可用时使用本地 renderer fallback。
- 失败只记录日志，不影响主流程。

### 问题 4：异步任务覆盖新图

用户可能在异步任务执行期间更新了图片。如果任务回来直接 update，会覆盖新数据。

解决方式：

- 使用 `updateSourceImageUrlIfCurrent(userPkId, palaceWordId, originalImageUrl, enhancedUrl)`。
- 只有当前 URL 仍等于原始 URL 时才更新。

## 后续可以优化什么

- 增加 `scan_trace` 表，把一次扫描到保存的链路串起来：local tags、grounding nodes、`word_asset_id`、`palace_word_id`、`ar_scan_word_id`。
- 给图片增强任务增加指标：排队数、成功率、fallback 率、平均耗时。
- 对 add/move/delete 做幂等性测试。
- 对跨宫殿移动和删除后的 AR 索引同步做集成测试。
- 增加宫殿词历史记录，记录某个词曾出现在哪些场景中。

## 小结

记忆宫殿与 AR 扫描词本的核心不是“保存一个单词”，而是保持多个视角的一致性。宫殿是场景组织方式，AR 词本是用户级词资产索引，首页统计又依赖 AR 词本。只有把这些写入放在同一个业务事件里，用户看到的保存动作才会在所有页面上表现一致。

