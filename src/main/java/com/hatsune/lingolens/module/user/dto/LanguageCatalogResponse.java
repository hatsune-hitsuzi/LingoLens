package com.hatsune.lingolens.module.user.dto;

import com.hatsune.lingolens.common.response.ResponseResult;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LanguageCatalogResponse {
    private ResponseResult result;
    private String defaultSourceLanguage;
    private String defaultTargetLanguage;
    private List<LanguageDTO> languages;
    private List<LanguagePairDTO> languagePairs;
}
