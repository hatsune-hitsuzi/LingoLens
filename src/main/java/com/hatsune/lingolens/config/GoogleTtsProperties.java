package com.hatsune.lingolens.config;

import lombok.Data;
import lombok.RequiredArgsConstructor;
import com.hatsune.lingolens.module.user.support.LanguagePairCatalog;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

@Data
@Component
@RequiredArgsConstructor
@ConfigurationProperties(prefix = "lingolens.tts")
public class GoogleTtsProperties {

    private final LanguagePairCatalog languageCatalog;

    private boolean enabled;
    private String publicBaseUrl = "http://localhost:8080";
    private String credentialsBase64 = "";
    private String signingSecret = "";

    public boolean available() {
        return enabled && StringUtils.hasText(credentialsBase64);
    }

    public String voice(String language, String mode) {
        LanguagePairCatalog.LanguageSpec spec = languageCatalog.spec(language)
                .orElseThrow(() -> new IllegalArgumentException("unsupported TTS language: " + language));
        String voice = "example".equalsIgnoreCase(mode) ? spec.getExampleVoice() : spec.getWordVoice();
        if (!StringUtils.hasText(voice)) {
            throw new IllegalArgumentException("unsupported TTS language: " + language);
        }
        return voice.trim();
    }

    public String languageCode(String language) {
        return languageCatalog.spec(language)
                .map(LanguagePairCatalog.LanguageSpec::getTtsLanguageCode)
                .filter(StringUtils::hasText)
                .orElseThrow(() -> new IllegalArgumentException("unsupported TTS language: " + language));
    }

    public String normalizeLanguage(String language) {
        return languageCatalog.normalize(language);
    }
}
