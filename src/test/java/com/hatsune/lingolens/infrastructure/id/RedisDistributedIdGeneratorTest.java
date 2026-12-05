package com.hatsune.lingolens.infrastructure.id;

import com.hatsune.lingolens.common.exception.BizException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RedisDistributedIdGeneratorTest {

    private static final long ID_BASE = 100_000_000_000_000L;

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void generatesIdAboveTimeBasedFloor() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        long sequence = 1_800_000_000_000_001L;
        when(redisTemplate.execute(any(RedisScript.class), anyList(), any())).thenReturn(sequence);

        RedisDistributedIdGenerator generator = new RedisDistributedIdGenerator(redisTemplate);
        long beforeFloor = System.currentTimeMillis() * 1_000L;
        Long id = generator.id("ar_scan_word");

        ArgumentCaptor<List<String>> keysCaptor = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<Object> floorCaptor = ArgumentCaptor.forClass(Object.class);
        verify(redisTemplate).execute(any(RedisScript.class), keysCaptor.capture(), floorCaptor.capture());

        assertEquals(ID_BASE + sequence, id);
        assertEquals(List.of("id:global:ar_scan_word"), keysCaptor.getValue());
        assertTrue(Long.parseLong(floorCaptor.getValue().toString()) >= beforeFloor);
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void rejectsMissingRedisResult() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        when(redisTemplate.execute(any(RedisScript.class), anyList(), any())).thenReturn(null);

        RedisDistributedIdGenerator generator = new RedisDistributedIdGenerator(redisTemplate);

        assertThrows(BizException.class, () -> generator.id("ar_scan_word"));
    }
}
