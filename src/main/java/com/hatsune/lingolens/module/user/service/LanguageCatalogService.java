package com.hatsune.lingolens.module.user.service;

import com.hatsune.lingolens.module.user.dto.LanguageCatalogResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

@RequestMapping("/api/languages")
public interface LanguageCatalogService {
    @GetMapping
    LanguageCatalogResponse catalog();
}
