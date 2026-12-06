package com.hatsune.lingolens.module.tts.service.impl;

import com.hatsune.lingolens.infrastructure.tts.GoogleTextToSpeechClient;
import com.hatsune.lingolens.module.tts.service.TtsAudioService;
import com.hatsune.lingolens.module.wordasset.support.PronunciationUrlBuilder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;

@Slf4j
@RestController
@RequiredArgsConstructor
public class TtsAudioServiceImpl implements TtsAudioService {

    private final GoogleTextToSpeechClient textToSpeechClient;
    private final PronunciationUrlBuilder pronunciationUrlBuilder;

    @Override
    public ResponseEntity<byte[]> audio(String text, String language, String mode, String signature) {
        if (!pronunciationUrlBuilder.validSignature(text, language, mode, signature)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        int maxLength = "example".equalsIgnoreCase(mode) ? 500 : 100;
        if (text == null || text.isBlank() || text.length() > maxLength) {
            return ResponseEntity.badRequest().build();
        }
        try {
            byte[] audio = textToSpeechClient.synthesize(text, language, mode);
            return ResponseEntity.ok()
                    .contentType(MediaType.parseMediaType("audio/mpeg"))
                    .cacheControl(CacheControl.maxAge(Duration.ofDays(30)).cachePublic())
                    .body(audio);
        } catch (IllegalArgumentException e) {
            log.warn("tts audio request rejected, reason={}", e.getMessage());
            return ResponseEntity.badRequest().build();
        } catch (Exception e) {
            log.error("tts audio synthesis failed, mode={}, language={}", mode, language, e);
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).build();
        }
    }
}
