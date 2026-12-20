package com.ruoyi.framework.web.service;

import com.ruoyi.common.constant.UserConstants;
import com.ruoyi.common.exception.user.UserPasswordNotMatchException;
import com.ruoyi.common.utils.MessageUtils;
import com.ruoyi.common.utils.ip.IpUtils;
import com.ruoyi.common.utils.spring.SpringUtils;
import com.ruoyi.framework.manager.AsyncManager;
import com.ruoyi.framework.manager.factory.AsyncFactory;
import com.ruoyi.system.service.ISysConfigService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;

import java.lang.reflect.Field;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.TimerTask;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * issue #82：长邮箱作为登录名的登录前置校验边界。
 *
 * <p>注册把完整邮箱写进 {@code sys_user.user_name}，登录时该邮箱又作为用户名送进
 * {@link SysLoginService#loginPreCheck}。若上限仍是 30，31-50 字符邮箱注册成功后依然登录不进。
 * 这里直接驱动真实 loginPreCheck：31/44/50 字符必须放行，51 字符必须与旧行为一致地拒绝。
 */
@ExtendWith(MockitoExtension.class)
class SysLoginServiceUsernameLengthTest {

    private static final String PASSWORD = "Passw0rd1";

    @Mock private ISysConfigService configService;

    /** 不能在字段上标 @Mock：MockitoExtension 会在 @BeforeEach 之前初始化 mock，
     *  那时 SpringUtils 还没打桩，AsyncManager 的静态单例会初始化失败。 */
    private AsyncManager asyncManager;

    private SysLoginService loginService;
    private MockedStatic<SpringUtils> springUtilsStatic;
    private MockedStatic<AsyncManager> asyncManagerStatic;
    private MockedStatic<AsyncFactory> asyncFactoryStatic;
    private MockedStatic<MessageUtils> messageUtilsStatic;
    private MockedStatic<IpUtils> ipUtilsStatic;

    private static String emailOfLength(int length) {
        String domain = "@example.com";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < length - domain.length(); i++) {
            sb.append('a');
        }
        String email = sb.append(domain).toString();
        assertEquals(length, email.length(), "测试数据长度");
        return email;
    }

    @BeforeEach
    void setUp() throws Exception {
        loginService = new SysLoginService();
        Field field = SysLoginService.class.getDeclaredField("configService");
        field.setAccessible(true);
        field.set(loginService, configService);

        // AsyncManager 的静态单例在类初始化时就 new 自己，并从 Spring 容器取 scheduledExecutorService；
        // 先把 SpringUtils 静态打桩，类初始化才能通过，之后才允许对 AsyncManager 打静态桩。
        springUtilsStatic = mockStatic(SpringUtils.class);
        springUtilsStatic.when(() -> SpringUtils.getBean("scheduledExecutorService"))
                .thenReturn(mock(java.util.concurrent.ScheduledExecutorService.class));
        asyncManager = mock(AsyncManager.class);
        asyncManagerStatic = mockStatic(AsyncManager.class);
        asyncManagerStatic.when(AsyncManager::me).thenReturn(asyncManager);
        asyncFactoryStatic = mockStatic(AsyncFactory.class);
        asyncFactoryStatic.when(() -> AsyncFactory.recordLogininfor(anyString(), anyString(), anyString()))
                .thenReturn(mock(TimerTask.class));
        messageUtilsStatic = mockStatic(MessageUtils.class);
        messageUtilsStatic.when(() -> MessageUtils.message(anyString())).thenReturn("message");
        ipUtilsStatic = mockStatic(IpUtils.class);
        ipUtilsStatic.when(IpUtils::getIpAddr).thenReturn("127.0.0.1");
        ipUtilsStatic.when(() -> IpUtils.isMatchedIp(anyString(), anyString())).thenReturn(false);
        lenient().when(configService.selectConfigByKey("sys.login.blackIPList")).thenReturn("");
    }

    @AfterEach
    void tearDown() {
        if (asyncManagerStatic != null) asyncManagerStatic.close();
        if (springUtilsStatic != null) springUtilsStatic.close();
        if (asyncFactoryStatic != null) asyncFactoryStatic.close();
        if (messageUtilsStatic != null) messageUtilsStatic.close();
        if (ipUtilsStatic != null) ipUtilsStatic.close();
        restoreAsyncManagerExecutor();
    }

    /**
     * AsyncManager 是静态单例，类初始化时把 SpringUtils 拿到的 executor 固化在字段里。
     * 本测试为了拦住失败日志任务给 SpringUtils 打了桩，单例因此拿到一个 mock executor；
     * 关闭静态桩并不会把它换回去，后续同 JVM 的测试调用 AsyncManager.me().execute() 会被静默丢弃。
     * 这里把它恢复成真实的调度器（惰性建线程、daemon，不提交任务就不占线程）。
     */
    private static void restoreAsyncManagerExecutor() {
        try {
            Field executorField = AsyncManager.class.getDeclaredField("executor");
            executorField.setAccessible(true);
            ScheduledExecutorService real = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread thread = new Thread(r, "async-manager-test-restored");
                thread.setDaemon(true);
                return thread;
            });
            executorField.set(AsyncManager.me(), real);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("无法恢复 AsyncManager 的 executor", e);
        }
    }

    @ParameterizedTest(name = "{0} 字符邮箱作为用户名可通过前置校验")
    @ValueSource(ints = {31, 44, 50})
    @DisplayName("#82: 31/44/50 字符邮箱在登录前置校验中放行")
    void longEmailPassesLoginPreCheck(int length) {
        String email = emailOfLength(length);
        assertDoesNotThrow(() -> loginService.loginPreCheck(email, PASSWORD),
                () -> length + " 字符邮箱应可作为登录名");
        verify(asyncManager, never()).execute(any(TimerTask.class));
    }

    @Test
    @DisplayName("#82: 51 字符用户名超过新上限 50，前置校验抛 UserPasswordNotMatchException")
    void overlongEmailIsRejected() {
        String email = emailOfLength(51);

        assertThrows(UserPasswordNotMatchException.class,
                () -> loginService.loginPreCheck(email, PASSWORD));
        verify(asyncManager).execute(any(TimerTask.class));
        assertEquals(50, UserConstants.USERNAME_MAX_LENGTH);
    }
}
