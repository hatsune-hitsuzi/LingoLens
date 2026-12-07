package com.hatsune.lingolens.module.wordasset.manager;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "lingolens.word-asset.backfill.enabled", havingValue = "true")
public class WordAssetBackfillRunner implements ApplicationRunner {

    private final WordAssetWarmupManager warmupManager;
    private final Environment environment;
    private final ConfigurableApplicationContext applicationContext;

    @Override
    public void run(ApplicationArguments args) {
        int limit = environment.getProperty("lingolens.word-asset.backfill.limit", Integer.class, 500);
        boolean dryRun = environment.getProperty("lingolens.word-asset.backfill.dry-run", Boolean.class, false);
        WordAssetWarmupManager.BackfillResult result =
                warmupManager.backfillMissingLanguageAssets(limit, dryRun);
        log.info("word asset language backfill finished, dryRun={}, selected={}, succeeded={}, failed={}",
                dryRun, result.selected(), result.succeeded(), result.failed());
        applicationContext.close();
    }
}
