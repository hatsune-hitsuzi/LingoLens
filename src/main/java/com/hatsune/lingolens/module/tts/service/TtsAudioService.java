package com.hatsune.lingolens.module.tts.service;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

@RequestMapping("/api/tts")
public interface TtsAudioService {

    @GetMapping(value = "/audio", produces = "audio/mpeg")
    ResponseEntity<byte[]> audio(@RequestParam String text,
                                 @RequestParam String language,
                                 @RequestParam String mode,
                                 @RequestParam String signature);
}
