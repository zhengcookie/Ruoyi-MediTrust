package com.ruoyi.system.service;

import javax.annotation.Resource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.utils.StringUtils;

/**
 * 验证码邮件投递。
 *
 * <p>QQ 邮箱 SMTP（默认 smtp.qq.com:465，SSL）需要三项前提：
 * <ol>
 *   <li>QQ 邮箱网页端「设置 → 账户」开启 SMTP 服务；</li>
 *   <li>生成「授权码」，作为 {@code spring.mail.password} 使用（不是 QQ 登录密码）；</li>
 *   <li>{@code spring.mail.username} 必须是该 QQ 邮箱完整地址，发件人与登录账号一致。</li>
 * </ol>
 *
 * <p>配置缺失或投递失败一律抛 {@link ServiceException}，由调用方回滚验证码缓存，
 * 避免接口声称「已发送」而用户永远收不到。
 */
@Service
public class VerificationMailService {

    private static final Logger log = LoggerFactory.getLogger(VerificationMailService.class);

    private static final String SUBJECT = "【医信链】邮箱验证码";

    @Resource
    private JavaMailSender mailSender;

    @Value("${spring.mail.username:}")
    private String username;

    @Value("${spring.mail.password:}")
    private String password;

    /**
     * 本地离线演示模式：不连接 SMTP、不真实发送验证码。
     * 仅允许在显式 local-demo 配置下启用；验证码回传仍由 expose-verification-code 单独控制。
     */
    @Value("${meditrust.demo.local-enabled:false}")
    private boolean localDemoMode;

    /** 是否已配置发件账号；未配置时不做投递，直接报错，不伪装成功 */
    public boolean isConfigured() {
        return StringUtils.isNotEmpty(username) && StringUtils.isNotEmpty(password);
    }

    public void sendCode(String to, String code) {
        if (localDemoMode) {
            log.info("local-demo 模式：跳过真实邮件发送（不连接 SMTP）: to={}",
                    VerificationCodeService.maskEmail(to));
            return;
        }
        if (!isConfigured()) {
            throw new ServiceException("邮箱服务未配置，请设置环境变量 MAIL_USERNAME / MAIL_PASSWORD");
        }
        SimpleMailMessage message = new SimpleMailMessage();
        // 发件人必须与 SMTP 登录账号一致，否则 QQ 邮箱会拒信（501/553）
        message.setFrom(username);
        message.setTo(to);
        message.setSubject(SUBJECT);
        message.setText("您正在验证邮箱，验证码：" + code + "\n\n"
                + "该验证码 5 分钟内有效，仅可使用一次。\n"
                + "如非本人操作，请忽略本邮件，不要将验证码转发给他人。");
        try {
            mailSender.send(message);
            log.info("验证码邮件已发送: to={}", VerificationCodeService.maskEmail(to));
        } catch (MailException e) {
            log.error("验证码邮件发送失败: to={}", VerificationCodeService.maskEmail(to), e);
            throw new ServiceException("验证码邮件发送失败，请稍后重试");
        }
    }
}
