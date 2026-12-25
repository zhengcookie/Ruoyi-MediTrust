package com.ruoyi.system.service;

/**
 * #125 存证写入互斥锁边界：同一病历版本的写入只允许一个持有者进入链 RPC。
 * 生产实现为 RedisEvidenceWriteLock（SET NX + 有限 TTL + Lua 持有者校验释放）；
 * 单元测试可注入内存实现，不依赖真实 Redis。
 */
public interface EvidenceWriteLock {
    /** @return true 仅当本次调用获得锁；拿不到锁必须立即返回 false，不覆盖原持有者 */
    boolean tryLock(String key, String holder, long ttlMillis);
    /** 仅当锁当前值等于 holder 时删除；返回是否真的释放成功 */
    boolean unlock(String key, String holder);

    /**
     * 仅当锁仍由 holder 持有时续期；返回是否续期成功。
     * 默认实现返回 false（不支持续期的测试实现视为租约到期，不再进入确认）。
     */
    default boolean renew(String key, String holder, long ttlMillis) {
        return false;
    }
}
