package com.ruoyi.system.service;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Collections;

/**
 * #125 存证写入锁的 Redis 实现。
 *
 * <p>加锁用 SET key holder NX PX ttlMillis（StringRedisTemplate.setIfAbsent），因此：
 * <ul>
 *   <li>同一键上的竞争只有一个请求能得到 true，其余不覆盖持有者；</li>
 *   <li>TTL 必须有限（默认 5 分钟，硬上限同样 5 分钟），进程崩溃也不会永久死锁；</li>
 *   <li>释放用单个 Lua 原子比较并删除（GET + DEL），只有原持有者能删，不会误删已过期的别人的锁。</li>
 * </ul>
 */
@Component
public class RedisEvidenceWriteLock implements EvidenceWriteLock {

    /** 留出足够时间覆盖一次链 RPC，但一定是有限值：默认 5 分钟。 */
    public static final long DEFAULT_TTL_MILLIS = 5L * 60L * 1000L;
    /** 即使调用方误传更大值，也绝不允许签发无限或过长 TTL。 */
    public static final long MAX_TTL_MILLIS = DEFAULT_TTL_MILLIS;

    private static final String RELEASE_SCRIPT =
            "if redis.call('get', KEYS[1]) == ARGV[1] then " +
            "  return redis.call('del', KEYS[1]) " +
            "else " +
            "  return 0 " +
            "end";
    private static final String RENEW_SCRIPT =
            "if redis.call('get', KEYS[1]) == ARGV[1] then " +
            "  return redis.call('pexpire', KEYS[1], ARGV[2]) " +
            "else " +
            "  return 0 " +
            "end";

    private final StringRedisTemplate stringRedisTemplate;
    private final RedisScript<Long> releaseScript;
    private final RedisScript<Long> renewScript;
    private final long ttlMillis;

    @Autowired
    public RedisEvidenceWriteLock(StringRedisTemplate stringRedisTemplate) {
        this(stringRedisTemplate, DEFAULT_TTL_MILLIS);
    }

    public RedisEvidenceWriteLock(StringRedisTemplate stringRedisTemplate, long ttlMillis) {
        this.stringRedisTemplate = stringRedisTemplate;
        this.ttlMillis = normalizeTtl(ttlMillis);
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setScriptText(RELEASE_SCRIPT);
        script.setResultType(Long.class);
        this.releaseScript = script;
        DefaultRedisScript<Long> renew = new DefaultRedisScript<>();
        renew.setScriptText(RENEW_SCRIPT);
        renew.setResultType(Long.class);
        this.renewScript = renew;
    }

    public static long normalizeTtl(long ttlMillis) {
        if (ttlMillis <= 0L || ttlMillis > MAX_TTL_MILLIS) {
            return DEFAULT_TTL_MILLIS;
        }
        return ttlMillis;
    }

    public long getTtlMillis() {
        return ttlMillis;
    }

    @Override
    public boolean tryLock(String key, String holder, long ttlMillis) {
        if (key == null || key.trim().isEmpty() || holder == null || holder.trim().isEmpty()) {
            return false;
        }
        // 调用方可要求更短租期；本实例配置的 ttlMillis 是硬上限，不能被调用参数放大。
        long safeTtl = Math.min(normalizeTtl(ttlMillis), this.ttlMillis);
        Boolean acquired = stringRedisTemplate.opsForValue()
                .setIfAbsent(key, holder, Duration.ofMillis(safeTtl));
        return Boolean.TRUE.equals(acquired);
    }

    @Override
    public boolean unlock(String key, String holder) {
        if (key == null || key.trim().isEmpty() || holder == null || holder.trim().isEmpty()) {
            return false;
        }
        Long released = stringRedisTemplate.execute(releaseScript, Collections.singletonList(key), holder);
        return released != null && released.longValue() > 0L;
    }

    @Override
    public boolean renew(String key, String holder, long ttlMillis) {
        if (key == null || key.trim().isEmpty() || holder == null || holder.trim().isEmpty()) {
            return false;
        }
        long safeTtl = Math.min(normalizeTtl(ttlMillis), this.ttlMillis);
        Long renewed = stringRedisTemplate.execute(renewScript, Collections.singletonList(key), holder, String.valueOf(safeTtl));
        return renewed != null && renewed.longValue() > 0L;
    }

    /** PEXPIRE 续期脚本（仅测试断言用）。 */
    public RedisScript<Long> getRenewScript() {
        return renewScript;
    }
}
