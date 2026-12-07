package com.hatsune.lingolens.module.memorypalace.manager;

import com.hatsune.lingolens.infrastructure.id.DistributedIdGenerator;
import com.hatsune.lingolens.module.arscan.manager.ArScanWordManager;
import com.hatsune.lingolens.module.memorypalace.domain.MemoryPalaceDO;
import com.hatsune.lingolens.module.memorypalace.dto.MemoryPalaceWordPageRequest;
import com.hatsune.lingolens.module.memorypalace.mapper.MemoryPalaceMapper;
import com.hatsune.lingolens.module.memorypalace.mapper.MemoryPalaceWordMapper;
import com.hatsune.lingolens.module.memorypalace.support.SceneNameLocalizer;
import com.hatsune.lingolens.module.user.domain.UserPreferenceDO;
import com.hatsune.lingolens.module.user.manager.UserPreferenceManager;
import com.hatsune.lingolens.module.user.support.LanguagePairCatalog;
import com.hatsune.lingolens.module.wordasset.manager.WordAssetManager;
import com.hatsune.lingolens.module.wordasset.manager.WordAssetWarmupManager;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MemoryPalaceManagerTest {

    @Test
    void pageWordsUsesPayloadContentCodesForRegionalLanguages() {
        MemoryPalaceMapper palaceMapper = mock(MemoryPalaceMapper.class);
        MemoryPalaceWordMapper wordMapper = mock(MemoryPalaceWordMapper.class);
        UserPreferenceManager preferenceManager = mock(UserPreferenceManager.class);
        LanguagePairCatalog catalog = new LanguagePairCatalog();
        MemoryPalaceManager manager = new MemoryPalaceManager(
                palaceMapper,
                wordMapper,
                mock(DistributedIdGenerator.class),
                mock(ArScanWordManager.class),
                mock(WordAssetManager.class),
                mock(WordAssetWarmupManager.class),
                preferenceManager,
                catalog,
                mock(SceneNameLocalizer.class),
                mock(MemoryPalaceImageEnhancementManager.class));
        Long userId = 7L;
        Long palaceId = 11L;
        when(palaceMapper.selectByPrimaryKey(org.mockito.ArgumentMatchers.any()))
                .thenReturn(MemoryPalaceDO.builder().id(palaceId).userPkId(userId).build());
        when(preferenceManager.getPreference(userId)).thenReturn(UserPreferenceDO.builder()
                .sourceLanguage("ja")
                .targetLanguage("zh-CN")
                .build());
        when(wordMapper.listByPalace(userId, palaceId, "ja", "zh", 20, 0)).thenReturn(List.of());

        MemoryPalaceWordPageRequest request = new MemoryPalaceWordPageRequest();
        request.setPalaceId(palaceId);
        manager.pageWords(userId, request);

        verify(wordMapper).listByPalace(userId, palaceId, "ja", "zh", 20, 0);
    }

    @Test
    void searchWordsKeepsArabicAndSpanishPayloadCodes() {
        MemoryPalaceMapper palaceMapper = mock(MemoryPalaceMapper.class);
        MemoryPalaceWordMapper wordMapper = mock(MemoryPalaceWordMapper.class);
        UserPreferenceManager preferenceManager = mock(UserPreferenceManager.class);
        LanguagePairCatalog catalog = new LanguagePairCatalog();
        catalog.setLanguages(List.of(
                language("ar-EG", "ar"),
                language("es", "es")));
        MemoryPalaceManager manager = new MemoryPalaceManager(
                palaceMapper,
                wordMapper,
                mock(DistributedIdGenerator.class),
                mock(ArScanWordManager.class),
                mock(WordAssetManager.class),
                mock(WordAssetWarmupManager.class),
                preferenceManager,
                catalog,
                mock(SceneNameLocalizer.class),
                mock(MemoryPalaceImageEnhancementManager.class));
        Long userId = 7L;
        when(preferenceManager.getPreference(userId)).thenReturn(UserPreferenceDO.builder()
                .sourceLanguage("ar-EG")
                .targetLanguage("es")
                .build());

        manager.searchWords(userId, "libro", 20);

        verify(wordMapper).searchWords(userId, "libro", "ar", "es", 20);
    }

    private LanguagePairCatalog.LanguageSpec language(String code, String contentCode) {
        LanguagePairCatalog.LanguageSpec spec = new LanguagePairCatalog.LanguageSpec();
        spec.setCode(code);
        spec.setContentCode(contentCode);
        spec.setName(code);
        spec.setNativeName(code);
        return spec;
    }
}
