package com.hatsune.lingolens.module.memorypalace.support;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SceneNameLocalizerTest {

    private final SceneNameLocalizer localizer = new SceneNameLocalizer();

    @Test
    void legacyTodayPoolKeyIsPresentedAsMemoriesInEverySupportedLanguage() {
        assertEquals("记忆", localizer.localize("今日卡片池", "zh-CN"));
        assertEquals("Memories", localizer.localize("今日卡片池", "en"));
        assertEquals("記憶", localizer.localize("今日卡片池", "ja"));
        assertEquals("Souvenirs", localizer.localize("今日卡片池", "fr"));
        assertEquals("Recuerdos", localizer.localize("今日卡片池", "es"));
        assertEquals("ذكريات", localizer.localize("今日卡片池", "ar-EG"));
    }

    @Test
    void memoriesTranslationsStillMatchTheLegacySceneKey() {
        assertTrue(localizer.matches("今日卡片池", "Memories"));
        assertTrue(localizer.matches("今日卡片池", "Recuerdos"));
        assertTrue(localizer.matches("今日卡片池", "ذكريات"));
    }
}
