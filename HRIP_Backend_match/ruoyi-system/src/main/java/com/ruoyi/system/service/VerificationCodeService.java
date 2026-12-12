package com.ruoyi.system.service;

import java.security.SecureRandom;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import javax.annotation.Resource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.ruoyi.common.core.redis.RedisCache;
import com.ruoyi.common.constant.HttpStatus;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.utils.StringUtils;

/**
 * 邮箱验证码：服务端生成、服务端保存、服务端校验。
 *
 * <p>修复的历史缺陷：
 * <ul>
 *   <li>验证码随响应体回传（CODE-01）：现在默认不返回，只有显式开启
 *       {@code meditrust.security.expose-verification-code} 的本地/演示环境才回传；</li>
 *   <li>没有有效期与一次性：现在 Redis 5 分钟过期，校验通过即删除；</li>
 *   <li>没有尝试次数限制：现在失败 5 次即作废。</li>
 * </ul>
 */
@Service
public class VerificationCodeService {

    private static final Logger log = LoggerFactory.getLogger(VerificationCodeService.class);

    private static final String CODE_KEY_PREFIX = "meditrust:verify:code:";
    private static final String ATTEMPT_KEY_PREFIX = "meditrust:verify:attempt:";
    private static final String COOLDOWN_KEY_PREFIX = "meditrust:verify:cooldown:";

    private static final int CODE_TTL_MINUTES = 5;
    private static final int COOLDOWN_SECONDS = 60;
    private static final int MAX_ATTEMPTS = 5;

    private final SecureRandom random = new SecureRandom();

    @Resource
    private RedisCache redisCache;

    @Resource
    private VerificationMailService mailService;

    @Value("${meditrust.security.expose-verification-code:false}")
    private boolean exposeVerificationCode;

    /**
     * 生成并投递验证码，返回明文（仅用于本地演示回传，不进入正常接口响应）。
     *
     * <p>投递失败时回滚已写入的缓存：既不能留下一个用户收不到的码，
     * 也不能让 60 秒冷却把用户锁在「发送失败但不能再试」的状态里。
     */
    public String issue(String email) {
        String normalized = normalize(email);
        if (StringUtils.isEmpty(normalized)) {
            throw new ServiceException("邮箱不能为空");
        }
        if (Boolean.TRUE.equals(redisCache.hasKey(COOLDOWN_KEY_PREFIX + normalized))) {
            throw new ServiceException("验证码发送过于频繁，请稍后再试");
        }
        String code = String.format(Locale.ROOT, "%06d", random.nextInt(1_000_000));
        redisCache.setCacheObject(CODE_KEY_PREFIX + normalized, code, CODE_TTL_MINUTES, TimeUnit.MINUTES);
        redisCache.setCacheObject(ATTEMPT_KEY_PREFIX + normalized, 0, CODE_TTL_MINUTES, TimeUnit.MINUTES);
        redisCache.setCacheObject(COOLDOWN_KEY_PREFIX + normalized, "1", COOLDOWN_SECONDS, TimeUnit.SECONDS);
        try {
            mailService.sendCode(normalized, code);
        } catch (RuntimeException e) {
            redisCache.deleteObject(CODE_KEY_PREFIX + normalized);
            redisCache.deleteObject(ATTEMPT_KEY_PREFIX + normalized);
            redisCache.deleteObject(COOLDOWN_KEY_PREFIX + normalized);
            throw e;
        }
        log.info("已生成并投递邮箱验证码: email={}", maskEmail(normalized));
        return code;
    }

    /** 校验验证码：一次性、限次、限时 */
    public boolean verify(String email, String code) {
        String normalized = normalize(email);
        if (StringUtils.isEmpty(normalized) || StringUtils.isEmpty(code)) {
            return false;
        }
        String key = CODE_KEY_PREFIX + normalized;
        Object stored = redisCache.getCacheObject(key);
        if (stored == null) {
            return false;
        }
        Integer attempts = redisCache.getCacheObject(ATTEMPT_KEY_PREFIX + normalized);
        int used = attempts == null ? 0 : attempts;
        if (used >= MAX_ATTEMPTS) {
            redisCache.deleteObject(key);
            redisCache.deleteObject(ATTEMPT_KEY_PREFIX + normalized);
            return false;
        }
        if (!constantTimeEquals(String.valueOf(stored), code.trim())) {
            redisCache.setCacheObject(ATTEMPT_KEY_PREFIX + normalized, used + 1, CODE_TTL_MINUTES, TimeUnit.MINUTES);
            return false;
        }
        // 一次性：校验通过立即销毁
        redisCache.deleteObject(key);
        redisCache.deleteObject(ATTEMPT_KEY_PREFIX + normalized);
        return true;
    }

    public boolean isExposeEnabled() {
        return exposeVerificationCode;
    }

    /** 脱敏邮箱，供接口回显与日志使用 */
    public static String maskEmail(String email) {
        if (StringUtils.isEmpty(email)) {
            return "";
        }
        int at = email.indexOf('@');
        if (at <= 0) {
            return "***";
        }
        String name = email.substring(0, at);
        String domain = email.substring(at);
        if (name.length() <= 2) {
            return name.charAt(0) + "***" + domain;
        }
        return name.charAt(0) + "***" + name.charAt(name.length() - 1) + domain;
    }

    private String normalize(String email) {
        return email == null ? null : email.trim().toLowerCase(Locale.ROOT);
    }

    /** 逐字符比较，避免通过响应时间侧信道推断验证码 */
    private boolean constantTimeEquals(String expected, String actual) {
        if (expected.length() != actual.length()) {
            return false;
        }
        int diff = 0;
        for (int i = 0; i < expected.length(); i++) {
            diff |= expected.charAt(i) ^ actual.charAt(i);
        }
        return diff == 0;
    }
}
