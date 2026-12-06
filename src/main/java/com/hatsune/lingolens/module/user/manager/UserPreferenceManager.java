package com.hatsune.lingolens.module.user.manager;

import com.hatsune.lingolens.common.exception.BizException;
import com.hatsune.lingolens.module.user.domain.UserDO;
import com.hatsune.lingolens.module.user.domain.UserPreferenceDO;
import com.hatsune.lingolens.module.user.dto.UserPreferenceUpdateRequest;
import com.hatsune.lingolens.module.user.dto.LanguagePairDTO;
import com.hatsune.lingolens.module.user.mapper.UserMapper;
import com.hatsune.lingolens.module.user.support.LanguagePairCatalog;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.OffsetDateTime;

/**
 * @author hatsune_hitsuzi
 * @since 2026-05-23
 */
@Component
@RequiredArgsConstructor
public class UserPreferenceManager {

    private static final String DEFAULT_UI_LANGUAGE = "zh-CN";
    private static final String DEFAULT_THEME_MODE = "system";

    private final UserMapper userMapper;
    private final LanguagePairCatalog languagePairCatalog;

    public UserPreferenceDO getPreference(Long userPkId) {
        UserDO user = userMapper.selectByPrimaryKey(UserDO.builder()
                .id(userPkId)
                .build());
        if (user == null) {
            return defaultPreference(userPkId);
        }
        return UserPreferenceDO.builder()
                .id(user.getId())
                .userPkId(userPkId)
                .sourceLanguage(normalizeStoredLanguage(user.getSourceLanguage(), languagePairCatalog.getDefaultSource()))
                .targetLanguage(normalizeStoredLanguage(user.getTargetLanguage(), languagePairCatalog.getDefaultTarget()))
                .uiLanguage(normalizeStoredLanguage(
                        defaultIfBlank(user.getUiLanguage(), user.getSourceLanguage()),
                        DEFAULT_UI_LANGUAGE))
                .themeMode(defaultIfBlank(user.getThemeMode(), DEFAULT_THEME_MODE))
                .build();
    }

    public UserPreferenceDO updatePreference(Long userPkId, UserPreferenceUpdateRequest request) {
        normalizeLanguagePair(request);
        UserDO current = userMapper.selectByPrimaryKey(UserDO.builder()
                .id(userPkId)
                .build());
        if (current == null) {
            return defaultPreference(userPkId);
        }
        UserDO update = UserDO.builder()
                .id(userPkId)
                .sourceLanguage(StringUtils.hasText(request.getSourceLanguage()) ? request.getSourceLanguage() : null)
                .targetLanguage(StringUtils.hasText(request.getTargetLanguage()) ? request.getTargetLanguage() : null)
                .uiLanguage(resolveUiLanguage(request))
                .themeMode(StringUtils.hasText(request.getThemeMode()) ? request.getThemeMode() : null)
                .updateTime(OffsetDateTime.now())
                .build();
        userMapper.updateByPrimaryKey(update);
        return UserPreferenceDO.builder()
                .id(userPkId)
                .userPkId(userPkId)
                .sourceLanguage(defaultIfBlank(update.getSourceLanguage(), current.getSourceLanguage()))
                .targetLanguage(defaultIfBlank(update.getTargetLanguage(), current.getTargetLanguage()))
                .uiLanguage(normalizeStoredLanguage(
                        defaultIfBlank(update.getUiLanguage(), defaultIfBlank(current.getUiLanguage(), current.getSourceLanguage())),
                        DEFAULT_UI_LANGUAGE))
                .themeMode(defaultIfBlank(update.getThemeMode(), current.getThemeMode()))
                .build();
    }

    private UserPreferenceDO defaultPreference(Long userPkId) {
        return UserPreferenceDO.builder()
                .id(userPkId)
                .userPkId(userPkId)
                .sourceLanguage(languagePairCatalog.getDefaultSource())
                .targetLanguage(languagePairCatalog.getDefaultTarget())
                .uiLanguage(DEFAULT_UI_LANGUAGE)
                .themeMode(DEFAULT_THEME_MODE)
                .build();
    }

    private String defaultIfBlank(String value, String defaultValue) {
        return StringUtils.hasText(value) ? value : defaultValue;
    }

    private void normalizeLanguagePair(UserPreferenceUpdateRequest request) {
        if (request == null) {
            return;
        }
        if (StringUtils.hasText(request.getLanguageDirection())) {
            languagePairCatalog.findByDirection(request.getLanguageDirection().trim())
                    .ifPresentOrElse(pair -> {
                        request.setSourceLanguage(pair.getSourceLanguage());
                        request.setTargetLanguage(pair.getTargetLanguage());
                    }, () -> {
                        throw new BizException("unsupported language direction");
                    });
            return;
        }
        boolean hasSource = StringUtils.hasText(request.getSourceLanguage());
        boolean hasTarget = StringUtils.hasText(request.getTargetLanguage());
        if (!hasSource && !hasTarget) {
            return;
        }
        String sourceLanguage = hasSource
                ? languagePairCatalog.normalize(request.getSourceLanguage())
                : languagePairCatalog.getDefaultSource();
        String targetLanguage = hasTarget
                ? languagePairCatalog.normalize(request.getTargetLanguage())
                : languagePairCatalog.getDefaultTarget();
        LanguagePairDTO pair = languagePairCatalog.find(sourceLanguage, targetLanguage)
                .orElseThrow(() -> new BizException("unsupported language direction"));
        request.setSourceLanguage(pair.getSourceLanguage());
        request.setTargetLanguage(pair.getTargetLanguage());
    }

    private String resolveUiLanguage(UserPreferenceUpdateRequest request) {
        String uiLanguage = StringUtils.hasText(request.getUiLanguage())
                ? request.getUiLanguage()
                : request.getSourceLanguage();
        if (!StringUtils.hasText(uiLanguage)) {
            return null;
        }
        String normalized = languagePairCatalog.normalize(uiLanguage);
        if (languagePairCatalog.spec(normalized).isEmpty()) {
            throw new BizException("unsupported ui language");
        }
        return normalized;
    }

    private String normalizeStoredLanguage(String value, String fallback) {
        String normalized = languagePairCatalog.normalize(defaultIfBlank(value, fallback));
        return languagePairCatalog.spec(normalized).isPresent() ? normalized : fallback;
    }
}
