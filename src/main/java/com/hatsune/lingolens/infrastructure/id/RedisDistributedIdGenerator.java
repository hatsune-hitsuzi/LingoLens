package com.hatsune.lingolens.infrastructure.id;

import com.hatsune.lingolens.common.exception.BizException;
import com.hatsune.lingolens.common.redis.RedisKeyConstant;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.Collections;

/**
 * @author hatsune_hitsuzi
 * @since 2026-05-21
 */
@Component
@RequiredArgsConstructor
public class RedisDistributedIdGenerator implements DistributedIdGenerator {

    private static final long ID_BASE = 100_000_000_000_000L;
    private static final long SEQUENCES_PER_MILLISECOND = 1_000L;
    private static final DefaultRedisScript<Long> NEXT_ID_SCRIPT = new DefaultRedisScript<>("""
            local current = tonumber(redis.call('GET', KEYS[1]) or '0')
            local floor = tonumber(ARGV[1])
            if current < floor then
                redis.call('SET', KEYS[1], floor)
            end
            return redis.call('INCR', KEYS[1])
            """, Long.class);

    private final StringRedisTemplate stringRedisTemplate;

    @Override
    public Long id(String bizType) {
        String redisKey = RedisKeyConstant.GLOBAL_ID.key(bizType);
        long sequenceFloor = Math.multiplyExact(System.currentTimeMillis(), SEQUENCES_PER_MILLISECOND);
        Long sequence = stringRedisTemplate.execute(
                NEXT_ID_SCRIPT,
                Collections.singletonList(redisKey),
                Long.toString(sequenceFloor));
        if (sequence == null) {
            throw new BizException("failed to generate distributed id");
        }
        return ID_BASE + sequence;
    }
}
