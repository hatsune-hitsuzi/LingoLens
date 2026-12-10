package com.hatsune.lingolens.module.wordasset.manager;

import com.hatsune.lingolens.common.exception.BizException;
import com.hatsune.lingolens.common.lock.RedisDistributedLock;
import com.hatsune.lingolens.common.redis.RedisKeyConstant;
import com.hatsune.lingolens.module.wordasset.domain.WordAssetDO;
import com.hatsune.lingolens.module.wordasset.mapper.WordAssetMapper;
import com.hatsune.lingolens.module.user.support.LanguagePairCatalog;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.core.env.Environment;

import java.time.Duration;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Pre-generates common language projections after mobile object detection.
 *
 * @author hatsune_hitsuzi
 * @since 2026-06-12
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WordAssetWarmupManager {

    private static final int MAX_WORDS_PER_SCAN = 16;
    private static final Duration WARMUP_LOCK_TTL = Duration.ofMinutes(2);
    private final WordAssetManager wordAssetManager;
    private final RedisDistributedLock redisDistributedLock;
    private final WordAssetMapper wordAssetMapper;
    private final LanguagePairCatalog languagePairCatalog;
    private final Environment environment;

    @Async("wordAssetWarmupExecutor")
    public void warmupCoreLanguagePairs(Collection<String> words) {
        warmup(words, Map.of());
    }

    /**
     * Warms up words recognized in a photo. The recognized labels travel with
     * each word so an ambiguous English key is generated in the photographed
     * meaning (e.g. guitar pickup, not pickup truck).
     */
    @Async("wordAssetWarmupExecutor")
    public void warmupGroundedWords(Map<String, Map<String, String>> senseLabelsByWord) {
        if (senseLabelsByWord == null || senseLabelsByWord.isEmpty()) {
            log.info("word asset warmup skipped, reason=no_words");
            return;
        }
        Map<String, Map<String, String>> normalized = new java.util.HashMap<>();
        senseLabelsByWord.forEach((word, labels) -> {
            if (StringUtils.hasText(word) && labels != null) {
                normalized.putIfAbsent(word.trim().toLowerCase(Locale.ROOT), labels);
            }
        });
        warmup(senseLabelsByWord.keySet(), normalized);
    }

    private void warmup(Collection<String> words, Map<String, Map<String, String>> senseLabelsByWord) {
        Set<String> wordKeys = normalizeWords(words);
        if (wordKeys.isEmpty()) {
            log.info("word asset warmup skipped, reason=no_words");
            return;
        }
        log.info("word asset warmup start, wordCount={}, wordKeys={}", wordKeys.size(), wordKeys);
        for (String wordKey : wordKeys) {
            try {
                redisDistributedLock.execute(
                        RedisKeyConstant.WORD_ASSET_ENRICH_LOCK,
                        WARMUP_LOCK_TTL,
                        () -> wordAssetManager.enrichMissingLanguages(
                                wordKey, senseLabelsByWord.getOrDefault(wordKey, Map.of())),
                        wordKey);
                log.info("word asset warmup ok, wordKey={}", wordKey);
            } catch (BizException e) {
                log.debug("word asset warmup already running, wordKey={}", wordKey);
            } catch (Exception e) {
                log.warn("word asset warmup skipped, wordKey={}", wordKey, e);
            }
            try {
                if (wordAssetManager.hasLlmBackedAsset(wordKey)) {
                    wordAssetManager.markWordEnriched(wordKey);
                }
            } catch (Exception e) {
                log.warn("word asset warmup source mark skipped, wordKey={}", wordKey, e);
            }
        }
        log.info("word asset warmup finished, wordCount={}", wordKeys.size());
    }

    public BackfillResult backfillMissingLanguageAssets(int limit, boolean dryRun) {
        int normalizedLimit = Math.min(Math.max(limit, 1), 10_000);
        List<WordAssetDO> assets = wordAssetMapper.selectMissingLanguagePayloads(
                languagePairCatalog.contentCodes(), normalizedLimit);
        if (assets == null || assets.isEmpty()) {
            return new BackfillResult(0, 0, 0);
        }
        if (dryRun) {
            log.info("word asset language backfill dry-run, missingCount={}, wordKeys={}",
                    assets.size(), assets.stream().map(WordAssetDO::getWordKey).toList());
            return new BackfillResult(assets.size(), 0, 0);
        }
        int succeeded = 0;
        int failed = 0;
        for (WordAssetDO asset : assets) {
            try {
                warmupCoreLanguagePairs(List.of(asset.getWordKey()));
                if (wordAssetManager.hasAllConfiguredLanguagePayloads(asset.getWordKey())) {
                    succeeded++;
                } else {
                    failed++;
                }
            } catch (Exception e) {
                failed++;
                log.warn("word asset language backfill failed, assetId={}, wordKey={}",
                        asset.getId(), asset.getWordKey(), e);
            }
        }
        return new BackfillResult(assets.size(), succeeded, failed);
    }

    @Scheduled(
            fixedDelayString = "${lingolens.word-asset.repair-delay-ms:180000}",
            initialDelayString = "${lingolens.word-asset.repair-initial-delay-ms:90000}")
    public void repairPendingWordAssets() {
        if (environment.getProperty("lingolens.word-asset.backfill.enabled", Boolean.class, false)) {
            return;
        }
        List<WordAssetDO> pendingAssets = wordAssetMapper.selectPendingEnrichment(6, 5);
        if (pendingAssets == null || pendingAssets.isEmpty()) {
            return;
        }
        List<String> wordKeys = pendingAssets.stream()
                .map(WordAssetDO::getWordKey)
                .filter(StringUtils::hasText)
                .distinct()
                .toList();
        log.info("word asset repair scan picked, count={}, wordKeys={}", wordKeys.size(), wordKeys);
        warmupCoreLanguagePairs(wordKeys);
    }

    private Set<String> normalizeWords(Collection<String> words) {
        Set<String> wordKeys = new LinkedHashSet<>();
        if (words == null) {
            return wordKeys;
        }
        for (String word : words) {
            if (!StringUtils.hasText(word) || wordKeys.size() >= MAX_WORDS_PER_SCAN) {
                continue;
            }
            wordKeys.add(word.trim().toLowerCase(Locale.ROOT));
        }
        return wordKeys;
    }

    public record BackfillResult(int selected, int succeeded, int failed) {
    }
}
