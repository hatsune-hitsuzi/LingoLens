# LingoLens 单词卡状态、复习与首页统计：从假进度到真实学习状态

## 背景

拍照识词和保存单词解决的是“把词收集起来”，但背词应用最终要回答另一个问题：用户今天要复习什么，已经完成了多少，还剩多少。

早期如果用一个前端常量显示“0/50”，看起来像学习进度，实际并不可信。真正的学习状态必须从数据库中推导出来，而且要和记忆宫殿、扫描词本保持一致。

对应流程图在：

- `interface/core-business-logic/04-review-home.zh.puml`
- `interface/core-business-logic/04-review-home.en.puml`
- `interface/core-business-logic/04-review-home.ja.puml`

## 功能目标

复习与首页统计模块要解决：

- 计算今日待复习数量。
- 返回今日待复习单词卡。
- 批量提交复习结果。
- 记录最近一次是否认出。
- 维护正确、错误、总次数。
- 首页展示今日新增、待复习、已完成、扫描词总数。
- 所有统计都来自真实数据库，而不是前端写死。

## 为什么没有单独的 card_status

当前代码里没有一个独立的 `card_status` 枚举。单词卡状态由 `review_word_progress` 推导：

| 状态 | 推导方式 |
| --- | --- |
| 待复习 | 没有进度，或 `last_review_date < CURRENT_DATE` |
| 今日完成 | `last_review_date = CURRENT_DATE` |
| 最近认出 | `last_result = 1` |
| 最近未认出 | `last_result = 0` |
| 历史表现 | `correct_count / wrong_count / total_count` |

这样做的好处是状态不容易漂移。只要每次答题都 upsert 进度表，今日待复习和今日完成就能通过日期推导出来。

## 数据模型

核心表是 `review_word_progress`：

```sql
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
    CONSTRAINT pk_review_word_progress PRIMARY KEY (user_pk_id, word_asset_id),
    CONSTRAINT ck_review_word_progress_last_result CHECK (last_result IN (0, 1))
);
```

主键是：

```text
user_pk_id + word_asset_id
```

这说明状态聚合的粒度不是宫殿词记录，而是“一个用户对一个词资产”的学习状态。即使同一个词在不同场景出现，复习状态也按概念词聚合。

## 今日待复习怎么计算

待复习数量来自 `memory_palace_words` left join `review_word_progress`：

```sql
SELECT COUNT(DISTINCT word.word_asset_id)
FROM memory_palace_words word
LEFT JOIN review_word_progress progress
  ON progress.user_pk_id = word.user_pk_id
 AND progress.word_asset_id = word.word_asset_id
WHERE word.user_pk_id = #{userPkId}
  AND (progress.last_review_date IS NULL OR progress.last_review_date < CURRENT_DATE)
```

这个查询有几个细节：

- 从 `memory_palace_words` 出发，说明只有用户保存进宫殿的词才进入复习。
- `DISTINCT word_asset_id` 避免同一个词资产重复计数。
- 没有进度的词一定待复习。
- 上次复习日期早于今天的词重新进入待复习。

## 今日卡片怎么查询

复习卡片接口是 `/api/v1/review/cards`，核心查询是 `ReviewRecordMapper.listDueToday`。

它做了几件事：

1. 找到当前用户待复习的宫殿词。
2. 按 `word_asset_id` 去重。
3. join `word_assets`。
4. 根据用户语言偏好从 `language_payloads` 中取目标语言 payload。
5. 同时取源语言 payload 作为翻译。
6. 返回卡片字段。

语言投影使用 PostgreSQL 的 LATERAL JSON 查询：

```sql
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

这也是 `word_assets` 一概念一行设计的收益：复习卡、宫殿词、AR 词本都可以从同一份资产投影出不同语言展示。

## 批量提交答案怎么实现

提交接口是 `/api/v1/review/answer/batch`。移动端可以一次提交多张卡片的识别结果。

处理流程：

1. 遍历 answers。
2. 优先用 `wordId` 或 `cardId` 找 `memory_palace_words`。
3. 如果只有 `wordAssetId`，按用户和资产找 latest word。
4. 校验这条词记录属于当前用户。
5. 把 `isRecognized` 转成 `last_result`。
6. upsert `review_word_progress`。
7. 返回 acceptedCount 和重新计算后的 remainingCount。

核心 upsert：

```java
@Insert("""
    INSERT INTO review_word_progress (
        user_pk_id,
        word_asset_id,
        last_word_id,
        last_result,
        correct_count,
        wrong_count,
        total_count,
        last_answer_time,
        last_review_date,
        create_time,
        update_time
    ) VALUES (
        #{userPkId},
        #{wordAssetId},
        #{wordId},
        #{lastResult},
        CASE WHEN #{lastResult} = 1 THEN 1 ELSE 0 END,
        CASE WHEN #{lastResult} = 1 THEN 0 ELSE 1 END,
        1,
        #{answerTime},
        CAST(#{answerTime} AS date),
        now(),
        now()
    )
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

这段 SQL 同时做了两件事：

- 第一次答题时创建进度。
- 后续答题时更新最近结果并累加统计。

## 首页统计怎么聚合

首页接口是 `/api/home/index`，它不是独立的数据源，而是多个模块的聚合：

```java
int scannedWordCount = arScanWordManager.countWords(id);
int todayNewWordCount = arScanWordManager.countCreatedToday(id);
int todayFinishedWordCount = reviewManager.countAnsweredToday(id);
int todayReviewWordCount = reviewManager.countDueToday(id);
int dailyGoalWordCount = todayFinishedWordCount + todayReviewWordCount;
```

对应关系：

| 首页字段 | 数据来源 |
| --- | --- |
| `scannedWordCount` | `ar_scan_words` 总数 |
| `todayNewWordCount` | 今日新增 `ar_scan_words` |
| `todayFinishedWordCount` | 今日已答 `review_word_progress` |
| `todayReviewWordCount` | 待复习查询 |
| `dailyGoalWordCount` | 已完成 + 待复习 |
| `todayFinished` | 今日是否完成全部待复习 |

这里很重要的一点是：首页不自己维护学习状态。它只从 AR 词本和复习进度表聚合数据。这样统计口径不容易和业务源头脱节。

## 核心技术点

### 1. 明细日志和当前状态分工

早期如果只依赖 `review_records` 明细表，每次统计都要从历史行为中计算当前状态。随着数据增长，这会变慢，也容易出现口径不一致。

`review_word_progress` 的作用是保存当前聚合状态：

- 最近一次结果。
- 累计正确次数。
- 累计错误次数。
- 总复习次数。
- 最近复习日期。

明细日志可以保留行为分析价值，聚合表负责产品实时查询。

### 2. 复习粒度是 word_asset_id

复习不是按某一张宫殿词卡，而是按概念词资产聚合。这和 `word_assets` 的设计保持一致。

好处：

- 同一个词在不同场景出现，不会重复变成多张今日复习卡。
- 用户对一个词的掌握状态更稳定。
- 首页统计不会因为重复保存同一词而虚高。

### 3. 今日状态由日期推导

系统没有维护 `DONE`、`DUE` 这类显式状态，而是通过 `last_review_date` 推导。这减少了状态迁移复杂度。

### 4. 首页只做聚合投影

首页读取：

- 用户资料。
- AR 词本统计。
- 复习统计。
- 可见菜单。

它不创建学习状态，也不修改复习进度。这让首页逻辑保持轻量。

## 遇到的问题与解决方案

### 问题 1：0/50 假进度不可信

早期的学习进度更像前端写死的目标。用户真实保存了多少词、今天复习了多少词，都无法从这个数字里看出来。

解决方式：

- 引入 `review_word_progress`。
- 今日目标由 `todayFinishedWordCount + todayReviewWordCount` 推导。
- 今日完成数来自数据库已答记录。

### 问题 2：只靠明细表统计容易不一致

如果每次都从 `review_records` 聚合，首页、复习入口、复习卡列表可能因为查询口径不同而出现不一致。

解决方式：

- `review_word_progress` 作为当前状态表。
- 复习 count、cards、answer 后 remainingCount 都从同一套状态口径计算。

### 问题 3：同一个词可能在多个宫殿出现

如果复习按 `memory_palace_words.id` 计数，同一个 `word_asset_id` 可能重复出现，导致今日任务虚高。

解决方式：

- 查询时 `COUNT(DISTINCT word.word_asset_id)`。
- 卡片查询用 `DISTINCT ON (word.word_asset_id)`。
- 答题状态按 `user_pk_id + word_asset_id` 聚合。

### 问题 4：首页统计可能误解 learnedWordCount

当前 `learnedWordCount` 和 `scannedWordCount` 都来自扫描词总数。它更像“已收集词数”，不等于严格意义上的“已掌握词数”。

解决方式：

- 文档中明确口径。
- 后续如果要展示“掌握词数”，应基于 `review_word_progress` 的正确率、总次数或间隔重复算法新增字段。

## 后续可以优化什么

- 明确是否保留 `review_records` 明细表作为长期行为日志。
- 为 `review_word_progress` 增加间隔重复相关字段，例如 next_review_date、ease_factor、streak。
- 增加复习状态测试：未复习 -> 今日完成 -> 第二天重新进入待复习。
- 首页统计增加口径注释，避免前端误读。
- 如果后续引入词书或学习计划，可以把 daily goal 从“已完成 + 待复习”升级成用户配置目标。

## 小结

复习模块的关键不是卡片 UI，而是状态口径。LingoLens 用 `review_word_progress` 把“一个用户对一个词资产的当前学习状态”固定下来，再让复习入口、卡片列表、提交结果和首页统计都围绕这张表计算。这样，系统终于从“看起来有进度”变成“数据库里真的有学习进度”。

