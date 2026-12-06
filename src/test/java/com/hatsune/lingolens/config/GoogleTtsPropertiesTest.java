package com.hatsune.lingolens.config;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import com.hatsune.lingolens.module.user.support.LanguagePairCatalog;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GoogleTtsPropertiesTest {

    private GoogleTtsProperties properties;

    @BeforeEach
    void setUp() {
        LanguagePairCatalog catalog = new LanguagePairCatalog();
        catalog.getLanguages().get(0).setTtsLanguageCode("cmn-CN");
        catalog.getLanguages().get(0).setWordVoice("cmn-CN-Chirp3-HD-Kore");
        catalog.getLanguages().get(0).setExampleVoice("cmn-CN-Chirp3-HD-Kore");
        catalog.getLanguages().get(1).setTtsLanguageCode("en-US");
        catalog.getLanguages().get(1).setWordVoice("en-US-Neural2-F");
        catalog.getLanguages().get(1).setExampleVoice("en-US-Chirp3-HD-Kore");
        catalog.getLanguages().get(2).setTtsLanguageCode("ja-JP");
        catalog.getLanguages().get(2).setWordVoice("ja-JP-Neural2-B");
        catalog.getLanguages().get(2).setExampleVoice("ja-JP-Chirp3-HD-Kore");
        properties = new GoogleTtsProperties(catalog);
    }

    @Test
    void selectsWordVoicesForAllSupportedLanguages() {
        assertEquals("en-US-Neural2-F", properties.voice("en-US", "word"));
        assertEquals("ja-JP-Neural2-B", properties.voice("ja-JP", "word"));
        assertEquals("cmn-CN-Chirp3-HD-Kore", properties.voice("zh-CN", "word"));
    }

    @Test
    void selectsChirpVoiceForExamples() {
        assertEquals("en-US-Chirp3-HD-Kore", properties.voice("en", "example"));
        assertEquals("ja-JP-Chirp3-HD-Kore", properties.voice("ja", "example"));
        assertEquals("cmn-CN-Chirp3-HD-Kore", properties.voice("cmn-CN", "example"));
    }
}
