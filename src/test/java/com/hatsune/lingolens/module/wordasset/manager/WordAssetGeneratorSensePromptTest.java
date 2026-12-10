package com.hatsune.lingolens.module.wordasset.manager;

import com.hatsune.lingolens.infrastructure.llm.LingoLensLlmClient;
import com.hatsune.lingolens.module.user.support.LanguagePairCatalog;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class WordAssetGeneratorSensePromptTest {

    private final WordAssetGenerator generator =
            new WordAssetGenerator(mock(LingoLensLlmClient.class), new LanguagePairCatalog());

    @Test
    void promptWithoutSenseLabelsIsUnchanged() {
        String withNull = generator.multilingualWordUserPrompt("pickup", List.of(), null);
        String withEmpty = generator.multilingualWordUserPrompt("pickup", List.of(), Map.of());

        assertEquals(withNull, withEmpty);
        assertTrue(withEmpty.startsWith("Canonical English word key: pickup\n"));
        assertFalse(withEmpty.contains("recognized in a photo"));
    }

    @Test
    void promptPinsTheRecognizedMeaning() {
        String prompt = generator.multilingualWordUserPrompt(
                "pickup", List.of(), Map.of("zh", "拾音器", "ja", "ピックアップ", "en", "pickup"));

        assertTrue(prompt.contains("recognized in a photo"));
        // Sorted by language code so the prompt is stable.
        assertTrue(prompt.contains("en=\"pickup\", ja=\"ピックアップ\", zh=\"拾音器\""), prompt);
        assertTrue(prompt.contains("Use exactly that meaning in every language"));
    }

    @Test
    void blankLabelsAreSkipped() {
        String prompt = generator.multilingualWordUserPrompt(
                "pickup", List.of(), Map.of("zh", " ", "ja", "ピックアップ"));

        assertTrue(prompt.contains("labelled: ja=\"ピックアップ\"."), prompt);
    }
}
