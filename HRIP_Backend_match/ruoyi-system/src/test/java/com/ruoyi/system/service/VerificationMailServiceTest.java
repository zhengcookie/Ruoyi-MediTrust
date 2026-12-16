package com.ruoyi.system.service;

import java.lang.reflect.Field;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

import com.ruoyi.common.exception.ServiceException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

/**
 * 邮件投递层：只验证「发件人/收件人/验证码内容」与失败语义，
 * 真实 SMTP 连通性由部署时配置 MAIL_USERNAME / MAIL_PASSWORD 验证。
 */
@ExtendWith(MockitoExtension.class)
class VerificationMailServiceTest {

    @Mock
    private JavaMailSender mailSender;

    private VerificationMailService service;

    @BeforeEach
    void setUp() throws Exception {
        service = new VerificationMailService();
        inject("mailSender", mailSender);
        inject("username", "sender@qq.com");
        inject("password", "auth-code");
    }

    private void inject(String fieldName, Object value) throws Exception {
        Field field = VerificationMailService.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        field.set(service, value);
    }

    @Test
    @DisplayName("验证码邮件：发件人、收件人、正文中的验证码都正确")
    void sendsCodeToRecipient() {
        service.sendCode("patient@example.com", "123456");

        ArgumentCaptor<SimpleMailMessage> captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender).send(captor.capture());
        SimpleMailMessage message = captor.getValue();
        assertEquals("sender@qq.com", message.getFrom());
        assertEquals("patient@example.com", message.getTo()[0]);
        assertTrue(message.getText().contains("123456"), "正文必须包含验证码");
        assertTrue(message.getSubject().contains("验证码"));
    }

    @Test
    @DisplayName("账号或授权码缺失：直接报错，不伪装发送成功")
    void failsFastWhenNotConfigured() throws Exception {
        inject("password", "");
        ServiceException e = assertThrows(ServiceException.class,
                () -> service.sendCode("patient@example.com", "123456"));
        assertTrue(e.getMessage().contains("MAIL_USERNAME"));
    }

    @Test
    @DisplayName("SMTP 投递异常转成 ServiceException，供上层回滚缓存")
    void wrapsMailException() {
        doThrow(new MailSendException("boom")).when(mailSender).send(any(SimpleMailMessage.class));
        assertThrows(ServiceException.class, () -> service.sendCode("patient@example.com", "123456"));
    }

    @Test
    @DisplayName("local-demo 模式：不连接 SMTP、不真实发送，允许无邮件配置")
    void localDemoSkipsRealSendWithoutConfig() throws Exception {
        inject("username", "");
        inject("password", "");
        inject("localDemoMode", true);

        service.sendCode("patient@example.com", "123456");

        org.mockito.Mockito.verifyNoInteractions(mailSender);
    }

    @Test
    @DisplayName("local-demo 模式：即使配置了 SMTP 也不真实发送")
    void localDemoSkipsRealSendEvenWhenConfigured() throws Exception {
        inject("localDemoMode", true);

        service.sendCode("patient@example.com", "123456");

        org.mockito.Mockito.verifyNoInteractions(mailSender);
    }

    @Test
    @DisplayName("非 local-demo：未配置时仍 fail-closed")
    void nonLocalDemoFailsClosedWhenNotConfigured() throws Exception {
        inject("username", "");
        inject("password", "");
        inject("localDemoMode", false);

        ServiceException e = assertThrows(ServiceException.class,
                () -> service.sendCode("patient@example.com", "123456"));
        assertTrue(e.getMessage().contains("MAIL_USERNAME"));
        org.mockito.Mockito.verifyNoInteractions(mailSender);
    }
}
