package com.hatsune.lingolens.module.wordasset.manager;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.hatsune.lingolens.config.WordAssetDefaultsProperties;
import com.hatsune.lingolens.infrastructure.id.DistributedIdGenerator;
import com.hatsune.lingolens.module.user.support.LanguagePairCatalog;
import com.hatsune.lingolens.module.wordasset.bo.GeneratedWordAssetBO;
import com.hatsune.lingolens.module.wordasset.domain.WordAssetDO;
import com.hatsune.lingolens.module.wordasset.mapper.WordAssetMapper;
import com.hatsune.lingolens.module.wordasset.support.PronunciationUrlBuilder;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WordAssetManagerCompletenessTest {

    @Test
    void languagePayloadWithBlankExampleIsNotComplete() {
        WordAssetMapper mapper = mock(WordAssetMapper.class);
        WordAssetManager manager = new WordAssetManager(
                mapper,
                mock(StringRedisTemplate.class),
                mock(DistributedIdGenerator.class),
                mock(WordAssetGenerator.class),
                mock(PronunciationUrlBuilder.class),
                mock(WordAssetDefaultsProperties.class),
                new LanguagePairCatalog());
        WordAssetDO asset = WordAssetDO.builder()
                .id(1L)
                .wordKey("map")
                .languagePayloads("""
                        [
                          {"lang":"zh","word":"地图","explanation":"表示区域的图形","example":"桌上放着一张地图。"},
                          {"lang":"ja","word":"地図","explanation":"地域を図で表したもの","example":""}
                        ]
                        """)
                .build();
        when(mapper.selectByWordKey("map")).thenReturn(asset);

        assertFalse(manager.hasCompleteLanguagePayloads("map", "zh-CN", "ja"));

        asset.setLanguagePayloads("""
                [
                  {"lang":"zh","word":"地图","explanation":"表示区域的图形","example":"桌上放着一张地图。"},
                  {"lang":"ja","word":"地図","explanation":"地域を図で表したもの","example":"机の上に地図があります。"}
                ]
                """);

        assertTrue(manager.hasCompleteLanguagePayloads("map", "zh-CN", "ja"));
    }

    @Test
    void everyConfiguredLanguageRequiresACompleteExample() {
        WordAssetMapper mapper = mock(WordAssetMapper.class);
        List<String> languages = List.of("en", "zh-CN", "ja", "fr", "es", "ar");
        LanguagePairCatalog catalog = new LanguagePairCatalog();
        catalog.setLanguages(languages.stream().map(language -> {
            LanguagePairCatalog.LanguageSpec spec = new LanguagePairCatalog.LanguageSpec();
            spec.setCode(language);
            spec.setContentCode("zh-CN".equals(language) ? "zh" : language);
            return spec;
        }).toList());
        WordAssetManager manager = new WordAssetManager(
                mapper,
                mock(StringRedisTemplate.class),
                mock(DistributedIdGenerator.class),
                mock(WordAssetGenerator.class),
                mock(PronunciationUrlBuilder.class),
                mock(WordAssetDefaultsProperties.class),
                catalog);

        for (String missingExampleLanguage : languages) {
            String wordKey = "map-" + missingExampleLanguage;
            WordAssetDO asset = WordAssetDO.builder().id(1L).wordKey(wordKey).build();
            when(mapper.selectByWordKey(wordKey)).thenReturn(asset);
            JSONArray payloads = new JSONArray();
            for (String language : languages) {
                JSONObject payload = new JSONObject();
                payload.put("lang", language);
                payload.put("word", "map-" + language);
                payload.put("explanation", "definition-" + language);
                payload.put("example", language.equals(missingExampleLanguage) ? "" : "example-" + language);
                payloads.add(payload);
            }
            asset.setLanguagePayloads(payloads.toJSONString());
            assertFalse(manager.hasAllConfiguredLanguagePayloads(wordKey), missingExampleLanguage);
        }
    }

    @Test
    void enrichmentRequestsOnlyMissingLanguagesOnce() {
        WordAssetMapper mapper = mock(WordAssetMapper.class);
        WordAssetGenerator generator = mock(WordAssetGenerator.class);
        LanguagePairCatalog catalog = sixLanguageCatalog();
        WordAssetManager manager = new WordAssetManager(
                mapper,
                mock(StringRedisTemplate.class),
                mock(DistributedIdGenerator.class),
                generator,
                mock(PronunciationUrlBuilder.class),
                mock(WordAssetDefaultsProperties.class),
                catalog);
        WordAssetDO asset = WordAssetDO.builder()
                .id(1L)
                .wordKey("map")
                .assetSource("seed")
                .enrichmentStatus("pending")
                .languagePayloads(payloadsWithMissingExample("ja").toJSONString())
                .build();
        when(mapper.selectByWordKey("map")).thenReturn(asset);
        when(generator.generateLanguages("map", List.of("ja"))).thenReturn(GeneratedWordAssetBO.builder()
                .wordKey("map")
                .canonicalWord("map")
                .payloads(List.of(GeneratedWordAssetBO.LanguagePayload.builder()
                        .lang("ja")
                        .word("地図")
                        .phonetic("ちず (chizu)")
                        .pos("名詞")
                        .explanation("地域を図で表したもの。")
                        .example("机の上に地図があります。")
                        .build()))
                .build());

        assertTrue(manager.enrichMissingLanguages("map"));

        verify(generator).generateLanguages("map", List.of("ja"));
        assertTrue(manager.hasAllConfiguredLanguagePayloads("map"));
    }

    private static LanguagePairCatalog sixLanguageCatalog() {
        List<String> languages = List.of("en", "zh-CN", "ja", "fr", "es", "ar-EG");
        LanguagePairCatalog catalog = new LanguagePairCatalog();
        catalog.setLanguages(languages.stream().map(language -> {
            LanguagePairCatalog.LanguageSpec spec = new LanguagePairCatalog.LanguageSpec();
            spec.setCode(language);
            spec.setContentCode(switch (language) {
                case "zh-CN" -> "zh";
                case "ar-EG" -> "ar";
                default -> language;
            });
            return spec;
        }).toList());
        return catalog;
    }

    private static JSONArray payloadsWithMissingExample(String missingLanguage) {
        JSONArray payloads = new JSONArray();
        for (String language : List.of("en", "zh", "ja", "fr", "es", "ar")) {
            JSONObject payload = new JSONObject();
            payload.put("lang", language);
            payload.put("word", "word-" + language);
            payload.put("explanation", "definition-" + language);
            payload.put("example", language.equals(missingLanguage) ? "" : "example-" + language);
            payloads.add(payload);
        }
        return payloads;
    }
    @Test
    void enrichWithSenseLabelsPassesThemToTheGenerator() {
        WordAssetMapper mapper = mock(WordAssetMapper.class);
        WordAssetGenerator generator = mock(WordAssetGenerator.class);
        WordAssetManager manager = new WordAssetManager(
                mapper,
                mock(StringRedisTemplate.class),
                mock(DistributedIdGenerator.class),
                generator,
                mock(PronunciationUrlBuilder.class),
                mock(WordAssetDefaultsProperties.class),
                sixLanguageCatalog());
        WordAssetDO asset = WordAssetDO.builder()
                .id(2L)
                .wordKey("guitar-pickup")
                .assetSource("seed")
                .enrichmentStatus("pending")
                .languagePayloads(payloadsWithMissingExample("ja").toJSONString())
                .build();
        when(mapper.selectByWordKey("guitar-pickup")).thenReturn(asset);
        java.util.Map<String, String> labels = java.util.Map.of("zh", "拾音器", "ja", "ピックアップ");

        manager.enrichMissingLanguages("guitar-pickup", labels);

        verify(generator).generateLanguages("guitar-pickup", List.of("ja"), labels);
        org.mockito.Mockito.verify(generator, org.mockito.Mockito.never())
                .generateLanguages("guitar-pickup", List.of("ja"));
    }
}
