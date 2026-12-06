package com.hatsune.lingolens.infrastructure.tts;

import com.google.api.gax.core.FixedCredentialsProvider;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.cloud.texttospeech.v1.AudioConfig;
import com.google.cloud.texttospeech.v1.AudioEncoding;
import com.google.cloud.texttospeech.v1.SynthesisInput;
import com.google.cloud.texttospeech.v1.SynthesizeSpeechResponse;
import com.google.cloud.texttospeech.v1.TextToSpeechClient;
import com.google.cloud.texttospeech.v1.TextToSpeechSettings;
import com.google.cloud.texttospeech.v1.VoiceSelectionParams;
import com.hatsune.lingolens.config.GoogleTtsProperties;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Component
@RequiredArgsConstructor
public class GoogleTextToSpeechClient {

    private static final int MAX_CACHE_ENTRIES = 512;

    private final GoogleTtsProperties properties;
    private final Map<String, byte[]> audioCache = new ConcurrentHashMap<>();
    private volatile TextToSpeechClient client;

    public byte[] synthesize(String text, String language, String mode) {
        if (!properties.available()) {
            throw new IllegalStateException("Google Text-to-Speech is not configured");
        }
        String normalizedText = text == null ? "" : text.trim();
        if (normalizedText.isEmpty()) {
            throw new IllegalArgumentException("TTS text must not be blank");
        }
        String voiceName = properties.voice(language, mode);
        String languageCode = properties.languageCode(language);
        String cacheKey = digest(mode + "|" + voiceName + "|" + normalizedText);
        byte[] cached = audioCache.get(cacheKey);
        if (cached != null) {
            return cached;
        }

        SynthesisInput input = SynthesisInput.newBuilder().setText(normalizedText).build();
        VoiceSelectionParams voice = VoiceSelectionParams.newBuilder()
                .setLanguageCode(languageCode)
                .setName(voiceName)
                .build();
        AudioConfig.Builder audioConfig = AudioConfig.newBuilder()
                .setAudioEncoding(AudioEncoding.MP3);
        if ("word".equalsIgnoreCase(mode) && !voiceName.contains("-Chirp3-HD-")) {
            audioConfig.setSpeakingRate(0.9D);
        }
        log.info("google tts synthesize start, mode={}, language={}, voice={}, textLength={}",
                mode, languageCode, voiceName, normalizedText.length());
        SynthesizeSpeechResponse response = client().synthesizeSpeech(input, voice, audioConfig.build());
        byte[] audio = response.getAudioContent().toByteArray();
        if (audio.length == 0) {
            throw new IllegalStateException("Google Text-to-Speech returned empty audio");
        }
        if (audioCache.size() >= MAX_CACHE_ENTRIES) {
            audioCache.clear();
        }
        audioCache.put(cacheKey, audio);
        return audio;
    }

    private TextToSpeechClient client() {
        TextToSpeechClient current = client;
        if (current != null) {
            return current;
        }
        synchronized (this) {
            if (client == null) {
                client = createClient();
            }
            return client;
        }
    }

    private TextToSpeechClient createClient() {
        try {
            byte[] json = Base64.getDecoder().decode(properties.getCredentialsBase64().trim());
            GoogleCredentials credentials = GoogleCredentials.fromStream(new ByteArrayInputStream(json))
                    .createScoped("https://www.googleapis.com/auth/cloud-platform");
            TextToSpeechSettings settings = TextToSpeechSettings.newBuilder()
                    .setCredentialsProvider(FixedCredentialsProvider.create(credentials))
                    .build();
            return TextToSpeechClient.create(settings);
        } catch (Exception e) {
            throw new IllegalStateException("Google Text-to-Speech credentials are invalid", e);
        }
    }

    private String digest(String value) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
        } catch (Exception e) {
            throw new IllegalStateException("failed to build TTS cache key", e);
        }
    }

    @PreDestroy
    public void close() {
        TextToSpeechClient current = client;
        if (current != null) {
            current.close();
        }
    }
}
