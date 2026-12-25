package com.ruoyi.system.service.impl;

import com.ruoyi.system.service.RedisEvidenceWriteLock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Duration;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** #125 存证锁 Redis 实现：SET NX + 有限 TTL + 持有者校验释放，不依赖真实 Redis。 */
@SuppressWarnings({"unchecked", "rawtypes"})
class RedisEvidenceWriteLockTest {
    private static final String KEY = "meditrust:evidence:lock:g1:r125:v1:h0123456789abcdef";
    private static final long FIVE_MINUTES = 5L * 60L * 1000L;
    private static final long DEFAULT_TTL_MILLIS = 5 * 60 * 1000L;
    private static final long MAX_TTL_MILLIS = DEFAULT_TTL_MILLIS;

    private StringRedisTemplate redis;
    private ValueOperations<String, String> valueOps;
    private RedisEvidenceWriteLock lock;

    @BeforeEach
    void setUp() {
        redis = mock(StringRedisTemplate.class);
        valueOps = mock(ValueOperations.class);
        lenient().when(redis.opsForValue()).thenReturn(valueOps);
        lock = new RedisEvidenceWriteLock(redis);
    }

    @Test
    void acquireUsesSetIfAbsentWithHolderAndFiniteDefaultTtl() {
        when(valueOps.setIfAbsent(KEY, "holder-a", Duration.ofMillis(DEFAULT_TTL_MILLIS))).thenReturn(Boolean.TRUE);
        assertTrue(lock.tryLock(KEY, "holder-a", FIVE_MINUTES));
        assertEquals(DEFAULT_TTL_MILLIS, lock.getTtlMillis());
        verify(valueOps).setIfAbsent(eq(KEY), eq("holder-a"), eq(Duration.ofMillis(DEFAULT_TTL_MILLIS)));
        ArgumentCaptor<Duration> ttl = ArgumentCaptor.forClass(Duration.class);
        verify(valueOps).setIfAbsent(eq(KEY), eq("holder-a"), ttl.capture());
        assertTrue(ttl.getValue().toMillis() > 0, "TTL 必须有限且为正");
        assertEquals(FIVE_MINUTES, ttl.getValue().toMillis());
    }

    @Test
    void failedAcquireReturnsFalseAndNeverDeletesExistingHolder() {
        when(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(Boolean.FALSE);
        assertFalse(lock.tryLock(KEY, "holder-b", FIVE_MINUTES));
        verify(valueOps).setIfAbsent(eq(KEY), eq("holder-b"), eq(Duration.ofMillis(FIVE_MINUTES)));
        verify(redis, never()).delete(anyString());
        verify(redis, never()).execute(any(), anyList(), any());
    }

    @Test
    void ttlIsClampedToBoundedDefaultWhenInvalidOrTooLarge() {
        when(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(Boolean.TRUE);
        assertTrue(lock.tryLock(KEY, "holder-a", 0L));
        assertTrue(lock.tryLock(KEY, "holder-a", -1L));
        assertTrue(lock.tryLock(KEY, "holder-a", MAX_TTL_MILLIS + 1L));
        verify(valueOps, times(3)).setIfAbsent(eq(KEY), eq("holder-a"), eq(Duration.ofMillis(DEFAULT_TTL_MILLIS)));
        RedisEvidenceWriteLock shorter = new RedisEvidenceWriteLock(redis, 1234L);
        assertEquals(1234L, shorter.getTtlMillis());
        assertTrue(shorter.tryLock(KEY, "holder-a", 99_999_999L));
        // 构造时配置的 ttlMillis 是硬上限：调用方传更大值也只能得到 1234ms，而不是默认值或无限期。
        verify(valueOps, times(3)).setIfAbsent(eq(KEY), eq("holder-a"), eq(Duration.ofMillis(DEFAULT_TTL_MILLIS)));
        verify(valueOps).setIfAbsent(eq(KEY), eq("holder-a"), eq(Duration.ofMillis(1234L)));
    }

    @Test
    void blankKeyOrHolderNeverTouchesRedis() {
        assertFalse(lock.tryLock(" ", "holder-a", FIVE_MINUTES));
        assertFalse(lock.tryLock(KEY, null, FIVE_MINUTES));
        assertFalse(lock.unlock(null, "holder-a"));
        assertFalse(lock.unlock(KEY, " "));
        verifyNoInteractions(redis, valueOps);
    }

    @Test
    void releaseIsAtomicCompareAndDeleteByHolder() {
        when(redis.execute(any(RedisScript.class), anyList(), any())).thenReturn(1L);
        assertTrue(lock.unlock(KEY, "holder-a"));
        ArgumentCaptor<RedisScript> script = ArgumentCaptor.forClass(RedisScript.class);
        verify(redis).execute(script.capture(), eq(Collections.singletonList(KEY)), eq("holder-a"));
        assertEquals(Long.class, script.getValue().getResultType());
        String lua = script.getValue().getScriptAsString();
        assertTrue(lua.contains("redis.call('get', KEYS[1]) == ARGV[1]"), "释放前必须比较持有者");
        assertTrue(lua.contains("redis.call('del', KEYS[1])"), "只有持有者匹配才删除");
    }

    @Test
    void releaseByNonHolderReturnsFalse() {
        when(redis.execute(any(RedisScript.class), anyList(), any())).thenReturn(0L);
        assertFalse(lock.unlock(KEY, "other-holder"));
        when(redis.execute(any(RedisScript.class), anyList(), any())).thenReturn((Long) null);
        assertFalse(lock.unlock(KEY, "other-holder"));
        verify(redis, times(2)).execute(any(RedisScript.class), eq(Collections.singletonList(KEY)), eq("other-holder"));
    }
}
