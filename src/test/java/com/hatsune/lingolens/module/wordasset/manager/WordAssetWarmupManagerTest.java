package com.hatsune.lingolens.module.wordasset.manager;

import com.hatsune.lingolens.common.redis.RedisKeyConstant;
import com.hatsune.lingolens.common.lock.RedisDistributedLock;
import com.hatsune.lingolens.module.user.support.LanguagePairCatalog;
import com.hatsune.lingolens.module.wordasset.mapper.WordAssetMapper;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.Environment;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class WordAssetWarmupManagerTest {

    private final WordAssetManager wordAssetManager = mock(WordAssetManager.class);
    private final RedisDistributedLock lock = mock(RedisDistributedLock.class);
    private final WordAssetWarmupManager warmupManager = new WordAssetWarmupManager(
            wordAssetManager, lock, mock(WordAssetMapper.class), new LanguagePairCatalog(), mock(Environment.class));

    WordAssetWarmupManagerTest() {
        doAnswer(invocation -> ((Supplier<?>) invocation.getArgument(2)).get())
                .when(lock).execute(eq(RedisKeyConstant.WORD_ASSET_ENRICH_LOCK), any(Duration.class),
                        any(Supplier.class), anyString());
    }

    @Test
    void groundedWarmupPassesEachWordsLabels() {
        Map<String, Map<String, String>> senses = new LinkedHashMap<>();
        senses.put("Guitar-Pickup", Map.of("zh", "拾音器"));
        senses.put("keyboard", Map.of("zh", "键盘"));

        warmupManager.warmupGroundedWords(senses);

        verify(wordAssetManager).enrichMissingLanguages("guitar-pickup", Map.of("zh", "拾音器"));
        verify(wordAssetManager).enrichMissingLanguages("keyboard", Map.of("zh", "键盘"));
    }

    @Test
    void plainWarmupKeepsWorkingWithoutLabels() {
        warmupManager.warmupCoreLanguagePairs(List.of("cup"));

        verify(wordAssetManager).enrichMissingLanguages("cup", Map.of());
    }
}
