package com.hatsune.lingolens.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;

/**
 * Keeps background word-asset warmup small and predictable for low-memory hosts.
 *
 * @author hatsune_hitsuzi
 * @since 2026-06-12
 */
@Configuration
public class AsyncConfig {

    @Bean("wordAssetWarmupExecutor")
    public Executor wordAssetWarmupExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(128);
        executor.setThreadNamePrefix("word-asset-warmup-");
        executor.initialize();
        return executor;
    }

    /**
     * Lens stream endpoints block on LLM HTTP calls for up to several minutes,
     * so they must not run on the shared ForkJoin common pool.
     */
    @Bean("lensStreamExecutor")
    public Executor lensStreamExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(8);
        executor.setMaxPoolSize(16);
        executor.setQueueCapacity(32);
        executor.setAllowCoreThreadTimeOut(true);
        executor.setThreadNamePrefix("lens-stream-");
        executor.initialize();
        return executor;
    }

    @Bean("memoryPalaceImageExecutor")
    public Executor memoryPalaceImageExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setQueueCapacity(64);
        executor.setThreadNamePrefix("palace-image-edit-");
        executor.initialize();
        return executor;
    }
}
