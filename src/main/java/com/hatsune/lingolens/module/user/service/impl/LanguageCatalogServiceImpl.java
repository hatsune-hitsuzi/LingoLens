package com.hatsune.lingolens.module.user.service.impl;

import com.hatsune.lingolens.common.response.ResponseResult;
import com.hatsune.lingolens.module.user.dto.LanguageCatalogResponse;
import com.hatsune.lingolens.module.user.service.LanguageCatalogService;
import com.hatsune.lingolens.module.user.support.LanguagePairCatalog;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class LanguageCatalogServiceImpl implements LanguageCatalogService {
    private final LanguagePairCatalog languagePairCatalog;

    @Override
    public LanguageCatalogResponse catalog() {
        return LanguageCatalogResponse.builder()
                .result(ResponseResult.success())
                .defaultSourceLanguage(languagePairCatalog.getDefaultSource())
                .defaultTargetLanguage(languagePairCatalog.getDefaultTarget())
                .languages(languagePairCatalog.supportedLanguages())
                .languagePairs(languagePairCatalog.supportedPairs())
                .build();
    }
}
