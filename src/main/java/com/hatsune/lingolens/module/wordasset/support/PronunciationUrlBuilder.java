package com.hatsune.lingolens.module.wordasset.support;

import com.hatsune.lingolens.config.GoogleTtsProperties;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;

@Component
public class PronunciationUrlBuilder {

    private static final String AUDIO_PATH = "/api/tts/audio";

    private final GoogleTtsProperties properties;

    public PronunciationUrlBuilder(GoogleTtsProperties properties) {
        this.properties = properties;
    }

    public String build(String word, String language) {
        return buildSigned(word, language, "word");
    }

    public String buildExample(String example, String language) {
        return buildSigned(example, language, "example");
    }

    private String baseUrl() {
        String value = properties.getPublicBaseUrl() == null ? "" : properties.getPublicBaseUrl().trim();
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        return value + AUDIO_PATH;
    }

    public boolean validSignature(String text, String language, String mode, String signature) {
        if (!StringUtils.hasText(signature)) {
            return false;
        }
        byte[] expected = sign(text, language, mode).getBytes(StandardCharsets.UTF_8);
        byte[] actual = signature.trim().getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expected, actual);
    }

    private String buildSigned(String text, String language, String mode) {
        if (!StringUtils.hasText(text)) {
            return "";
        }
        String normalizedText = text.trim();
        String normalizedLanguage = properties.normalizeLanguage(language);
        String normalizedMode = "example".equalsIgnoreCase(mode) ? "example" : "word";
        return baseUrl()
                + "?text=" + encode(normalizedText)
                + "&language=" + encode(normalizedLanguage)
                + "&mode=" + normalizedMode
                + "&signature=" + encode(sign(normalizedText, normalizedLanguage, normalizedMode));
    }

    private String sign(String text, String language, String mode) {
        try {
            String normalizedText = text == null ? "" : text.trim();
            String normalizedLanguage = properties.normalizeLanguage(language);
            String normalizedMode = "example".equalsIgnoreCase(mode) ? "example" : "word";
            String payload = normalizedMode + "|" + normalizedLanguage + "|" + normalizedText;
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(properties.getSigningSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("failed to sign TTS URL", e);
        }
    }

    private String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

}
