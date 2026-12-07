package com.hatsune.lingolens.module.user.support;

import com.hatsune.lingolens.module.user.dto.LanguageDTO;
import com.hatsune.lingolens.module.user.dto.LanguagePairDTO;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * @author hatsune_hitsuzi
 * @since 2026-05-26
 */
@Data
@Component
@ConfigurationProperties(prefix = "lingolens.language-catalog")
public class LanguagePairCatalog {

    private String defaultSource = "zh-CN";
    private String defaultTarget = "en";
    private List<LanguageSpec> languages = defaultLanguages();

    public List<LanguageDTO> supportedLanguages() {
        return validLanguages().stream()
                .map(spec -> LanguageDTO.builder()
                        .code(spec.getCode())
                        .contentCode(contentCode(spec.getCode()))
                        .name(spec.getName())
                        .nativeName(spec.getNativeName())
                        .build())
                .toList();
    }

    public List<LanguagePairDTO> supportedPairs() {
        List<LanguagePairDTO> pairs = new ArrayList<>();
        for (LanguageSpec source : validLanguages()) {
            for (LanguageSpec target : validLanguages()) {
                if (!source.getCode().equals(target.getCode())) {
                    pairs.add(pair(source, target));
                }
            }
        }
        return List.copyOf(pairs);
    }

    public LanguagePairDTO defaultPair() {
        return find(defaultSource, defaultTarget).orElseGet(() -> supportedPairs().get(0));
    }

    public Optional<LanguagePairDTO> find(String sourceLanguage, String targetLanguage) {
        String source = normalize(sourceLanguage);
        String target = normalize(targetLanguage);
        return supportedPairs().stream()
                .filter(pair -> pair.getSourceLanguage().equals(source)
                        && pair.getTargetLanguage().equals(target))
                .findFirst();
    }

    public Optional<LanguagePairDTO> findByDirection(String direction) {
        if (!StringUtils.hasText(direction)) {
            return Optional.empty();
        }
        return supportedPairs().stream()
                .filter(pair -> pair.getDirection().equalsIgnoreCase(direction.trim()))
                .findFirst();
    }

    public String direction(String sourceLanguage, String targetLanguage) {
        return normalize(sourceLanguage) + "-" + normalize(targetLanguage);
    }

    public String normalize(String language) {
        if (!StringUtils.hasText(language)) {
            return defaultTarget;
        }
        String candidate = language.trim();
        String normalized = candidate.toLowerCase(Locale.ROOT).replace('_', '-');
        for (LanguageSpec spec : validLanguages()) {
            if (matches(spec.getCode(), normalized)
                    || matches(spec.getContentCode(), normalized)
                    || spec.getAliases().stream().anyMatch(alias -> matches(alias, normalized))) {
                return spec.getCode();
            }
        }
        return candidate;
    }

    public String contentCode(String language) {
        String code = normalize(language);
        return validLanguages().stream()
                .filter(spec -> spec.getCode().equals(code))
                .map(spec -> defaultText(spec.getContentCode(), spec.getCode().toLowerCase(Locale.ROOT)))
                .findFirst()
                .orElse(code.toLowerCase(Locale.ROOT));
    }

    public List<String> contentCodes() {
        return validLanguages().stream().map(spec -> contentCode(spec.getCode())).toList();
    }

    public String groundingSchema() {
        java.util.Map<String, String> labels = new LinkedHashMap<>();
        java.util.Map<String, String> phonetics = new LinkedHashMap<>();
        for (LanguageSpec language : validLanguages()) {
            labels.put(contentCode(language.getCode()), language.getName() + " noun");
            phonetics.put(contentCode(language.getCode()), "learner pronunciation");
        }
        String labelJson = labels.entrySet().stream()
                .map(entry -> "\"" + entry.getKey() + "\":\"" + entry.getValue() + "\"")
                .collect(java.util.stream.Collectors.joining(",", "{", "}"));
        String phoneticJson = phonetics.entrySet().stream()
                .map(entry -> "\"" + entry.getKey() + "\":\"" + entry.getValue() + "\"")
                .collect(java.util.stream.Collectors.joining(",", "{", "}"));
        return "{\"labels\":" + labelJson + ",\"phonetics\":" + phoneticJson + "}";
    }

    public String groundingSchemaFields() {
        String schema = groundingSchema();
        return schema.length() >= 2 ? schema.substring(1, schema.length() - 1) : schema;
    }

    public String groundingRules() {
        return validLanguages().stream()
                .map(language -> "- labels." + contentCode(language.getCode())
                        + " must be a real " + language.getName() + " physical-object noun. "
                        + defaultText(language.getUsageGuidance(), "Use natural everyday vocabulary.")
                        + " phonetics." + contentCode(language.getCode()) + ": "
                        + defaultText(language.getPhoneticGuidance(), "Use a learner-friendly pronunciation."))
                .collect(java.util.stream.Collectors.joining("\n"));
    }

    public String lexicographyRules() {
        return validLanguages().stream()
                .map(language -> "- " + language.getCode() + " (JSON key "
                        + contentCode(language.getCode()) + ", " + language.getName() + "): "
                        + defaultText(language.getUsageGuidance(), "Use natural everyday vocabulary.") + " "
                        + defaultText(language.getPhoneticGuidance(), "Use a learner-friendly pronunciation."))
                .collect(java.util.stream.Collectors.joining("\n"));
    }

    public String lexicographyRule(String language) {
        return spec(language)
                .map(item -> defaultText(item.getUsageGuidance(), "Use natural everyday vocabulary.") + " "
                        + defaultText(item.getPhoneticGuidance(), "Use a learner-friendly pronunciation."))
                .orElse("Use natural everyday vocabulary and a learner-friendly pronunciation.");
    }

    public Optional<LanguageSpec> spec(String language) {
        String normalized = normalize(language);
        return validLanguages().stream().filter(item -> item.getCode().equals(normalized)).findFirst();
    }

    private List<LanguageSpec> validLanguages() {
        return languages == null ? List.of() : languages.stream()
                .filter(spec -> spec != null && StringUtils.hasText(spec.getCode()))
                .toList();
    }

    private LanguagePairDTO pair(LanguageSpec source, LanguageSpec target) {
        return LanguagePairDTO.builder()
                .direction(source.getCode() + "-" + target.getCode())
                .sourceLanguage(source.getCode())
                .targetLanguage(target.getCode())
                .label(defaultText(source.getNativeName(), source.getName())
                        + " -> " + defaultText(target.getNativeName(), target.getName()))
                .build();
    }

    private boolean matches(String configured, String normalizedCandidate) {
        return StringUtils.hasText(configured)
                && configured.trim().toLowerCase(Locale.ROOT).replace('_', '-').equals(normalizedCandidate);
    }

    private String defaultText(String value, String fallback) {
        return StringUtils.hasText(value) ? value.trim() : fallback;
    }

    private static List<LanguageSpec> defaultLanguages() {
        return List.of(
                language("zh-CN", "zh", "Chinese", "中文", List.of("zh", "zh_CN", "cmn", "cmn-CN")),
                language("en", "en", "English", "English", List.of("en-US", "en_US")),
                language("ja", "ja", "Japanese", "日本語", List.of("ja-JP", "ja_JP", "jp", "jap"))
        );
    }

    private static LanguageSpec language(String code, String contentCode, String name,
                                         String nativeName, List<String> aliases) {
        LanguageSpec spec = new LanguageSpec();
        spec.setCode(code);
        spec.setContentCode(contentCode);
        spec.setName(name);
        spec.setNativeName(nativeName);
        spec.setAliases(aliases);
        return spec;
    }

    @Data
    public static class LanguageSpec {
        private String code;
        private String contentCode;
        private String name;
        private String nativeName;
        private List<String> aliases = new ArrayList<>();
        private String ttsLanguageCode;
        private String wordVoice;
        private String exampleVoice;
        private String phoneticGuidance;
        private String usageGuidance;
    }
}
