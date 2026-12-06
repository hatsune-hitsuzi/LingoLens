package com.hatsune.lingolens.module.wordasset.support;

import com.hatsune.lingolens.config.GoogleTtsProperties;
import com.hatsune.lingolens.module.user.support.LanguagePairCatalog;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PronunciationUrlBuilderTest {

    private PronunciationUrlBuilder builder;

    @BeforeEach
    void setUp() {
        GoogleTtsProperties properties = new GoogleTtsProperties(new LanguagePairCatalog());
        properties.setPublicBaseUrl("https://api.example.com/");
        properties.setSigningSecret("test-signing-secret-at-least-32-bytes");
        builder = new PronunciationUrlBuilder(properties);
    }

    @Test
    void buildsSignedWordUrl() {
        String url = builder.build("coffee cup", "en");
        Map<String, String> query = query(url);

        assertEquals("https://api.example.com/api/tts/audio", url.substring(0, url.indexOf('?')));
        assertEquals("coffee cup", query.get("text"));
        assertEquals("en", query.get("language"));
        assertEquals("word", query.get("mode"));
        assertTrue(builder.validSignature("coffee cup", "en", "word", query.get("signature")));
    }

    @Test
    void buildsSignedJapaneseWordUrl() {
        String url = builder.build("椅子", "ja-JP");
        Map<String, String> query = query(url);

        assertEquals("椅子", query.get("text"));
        assertEquals("ja", query.get("language"));
        assertTrue(builder.validSignature("椅子", "ja", "word", query.get("signature")));
    }

    @Test
    void buildsSignedChineseExampleUrl() {
        String url = builder.buildExample("桌上有一个烟盒。", "zh-CN");
        Map<String, String> query = query(url);

        assertEquals("桌上有一个烟盒。", query.get("text"));
        assertEquals("zh-CN", query.get("language"));
        assertEquals("example", query.get("mode"));
        assertTrue(builder.validSignature("桌上有一个烟盒。", "zh-CN", "example", query.get("signature")));
    }

    private Map<String, String> query(String url) {
        return Arrays.stream(URI.create(url).getRawQuery().split("&"))
                .map(item -> item.split("=", 2))
                .collect(Collectors.toMap(
                        item -> decode(item[0]),
                        item -> item.length > 1 ? decode(item[1]) : ""));
    }

    private String decode(String value) {
        return URLDecoder.decode(value, StandardCharsets.UTF_8);
    }
}
