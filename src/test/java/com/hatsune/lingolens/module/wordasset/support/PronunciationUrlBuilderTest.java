package com.hatsune.lingolens.module.wordasset.support;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PronunciationUrlBuilderTest {

    @Test
    void buildsSecureEnglishUrl() {
        PronunciationUrlBuilder builder = new PronunciationUrlBuilder(
                "https://dict.youdao.com/dictvoice",
                "2");

        assertEquals(
                "https://dict.youdao.com/dictvoice?audio=coffee%20cup&type=2",
                builder.build("coffee cup", "en"));
    }

    @Test
    void upgradesLegacyConfiguredBaseUrl() {
        PronunciationUrlBuilder builder = new PronunciationUrlBuilder(
                "http://dict.youdao.com/dictvoice",
                "2");

        assertEquals(
                "https://dict.youdao.com/dictvoice?le=jap&audio=%E6%A4%85%E5%AD%90&type=3",
                builder.build("椅子", "ja"));
    }

    @Test
    void upgradesLegacyAbsoluteUrlStoredInPayload() {
        PronunciationUrlBuilder builder = new PronunciationUrlBuilder(
                "https://dict.youdao.com/dictvoice",
                "2");

        assertEquals(
                "https://dict.youdao.com/dictvoice?audio=chair&type=2",
                builder.buildFromPath("http://dict.youdao.com/dictvoice?audio=chair&type=2"));
    }
}
