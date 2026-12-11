package com.ruoyi.system.service.impl;

import com.ruoyi.common.utils.SecurityUtils;
import com.ruoyi.system.contract.MedicalPlatform;
import com.ruoyi.system.domain.Info;
import com.ruoyi.system.mapper.InfoMapper;
import org.fisco.bcos.sdk.abi.datatypes.generated.tuples.generated.Tuple7;
import org.fisco.bcos.sdk.client.Client;
import org.fisco.bcos.sdk.crypto.keypair.CryptoKeyPair;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;

import java.lang.reflect.Field;
import java.math.BigInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * 密码哈希迁移的关键不变量（issue #1 的衍生安全议题）：
 * 1. 存量明文密码仍能登录 —— 迁移不能把现有用户锁在门外
 * 2. 首次成功登录后自动升级为 BCrypt
 * 3. 已是 BCrypt 的记录走哈希比对
 * 4. 错误密码仍然拒绝
 */
@ExtendWith(MockitoExtension.class)
class PasswordMigrationTest {

    @Mock private InfoMapper infoMapper;
    @Mock private Client client;
    @Mock private CryptoKeyPair cryptoKeyPair;

    private BlockServiceImpl svc;

    @BeforeEach
    void setUp() throws Exception {
        svc = new BlockServiceImpl();
        set(svc, "infoMapper", infoMapper);
        set(svc, "client", client);
        set(svc, "cryptoKeyPair", cryptoKeyPair);
        set(svc, "contractAddress", "0x0");
        set(svc, "auditService", Mockito.mock(com.ruoyi.system.service.MedicalAuditService.class));
        set(svc, "profileMapper", Mockito.mock(com.ruoyi.system.mapper.MedicalUserProfileMapper.class));
        set(svc, "identityService", Mockito.mock(com.ruoyi.system.service.IMedicalIdentityService.class));
        set(svc, "verificationCodeService", Mockito.mock(com.ruoyi.system.service.VerificationCodeService.class));
        set(svc, "sysUserMapper", Mockito.mock(com.ruoyi.system.mapper.SysUserMapper.class));
        set(svc, "appointmentsMapper", Mockito.mock(com.ruoyi.system.mapper.AppointmentsMapper.class));
        set(svc, "medicalRecordMapper", Mockito.mock(com.ruoyi.system.mapper.MedicalRecordMapper.class));
        set(svc, "hospitalMapper", Mockito.mock(com.ruoyi.system.mapper.HospitalMapper.class));
        set(svc, "departmentMapper", Mockito.mock(com.ruoyi.system.mapper.DepartmentMapper.class));
        set(svc, "authorizationMapper", Mockito.mock(com.ruoyi.system.mapper.MedicalRecordAuthorizationMapper.class));
        set(svc, "versionMapper", Mockito.mock(com.ruoyi.system.mapper.MedicalRecordVersionMapper.class));
    }

    private static void set(Object t, String f, Object v) throws Exception {
        Field x = t.getClass().getDeclaredField(f);
        x.setAccessible(true);
        x.set(t, v);
    }

    private MedicalPlatform mockChain(long userId, String name) throws Exception {
        MedicalPlatform chain = mock(MedicalPlatform.class);
        lenient().when(chain.getUserId(anyString())).thenReturn(BigInteger.valueOf(userId));
        lenient().when(chain.users(any())).thenReturn(
                new Tuple7<>(BigInteger.valueOf(userId), name, "男", BigInteger.ONE,
                        BigInteger.ONE, "0x0", "e@x.com"));
        return chain;
    }

    @Test
    @DisplayName("存量明文密码仍能登录（迁移不锁人）")
    void legacyPlaintextStillLogsIn() throws Exception {
        Info row = new Info();
        row.setId(3L);
        row.setName("zheng");
        row.setPassword("Zkl25520");   // 明文
        row.setUserType(BigInteger.ONE);
        when(infoMapper.selectInfoById(3L)).thenReturn(row);

        MedicalPlatform chain = mockChain(3L, "zheng");
        try (MockedStatic<MedicalPlatform> sm = Mockito.mockStatic(MedicalPlatform.class)) {
            sm.when(() -> MedicalPlatform.load(any(), any(), any())).thenReturn(chain);
            com.alibaba.fastjson2.JSONObject out = svc.login("zheng", BigInteger.ONE, "Zkl25520");
            assertEquals(200, out.getIntValue("code"), "存量明文密码必须仍可登录: " + out);
        }
    }

    @Test
    @DisplayName("明文登录成功后自动升级为 BCrypt")
    void plaintextUpgradedOnLogin() throws Exception {
        Info row = new Info();
        row.setId(3L);
        row.setName("zheng");
        row.setPassword("Zkl25520");
        row.setUserType(BigInteger.ONE);
        when(infoMapper.selectInfoById(3L)).thenReturn(row);

        MedicalPlatform chain = mockChain(3L, "zheng");
        try (MockedStatic<MedicalPlatform> sm = Mockito.mockStatic(MedicalPlatform.class)) {
            sm.when(() -> MedicalPlatform.load(any(), any(), any())).thenReturn(chain);
            svc.login("zheng", BigInteger.ONE, "Zkl25520");
        }
        // 升级后内存对象的密码应已是哈希
        assertTrue(row.getPassword().startsWith("$2"), "登录后应升级为 BCrypt，实际: " + row.getPassword());
        verify(infoMapper, atLeastOnce()).updateInfo(argThat(i -> i.getPassword() != null && i.getPassword().startsWith("$2")));
    }

    @Test
    @DisplayName("已是 BCrypt 的记录走哈希比对")
    void bcryptRecordVerifies() throws Exception {
        Info row = new Info();
        row.setId(3L);
        row.setName("zheng");
        row.setPassword(SecurityUtils.encryptPassword("Zkl25520"));
        row.setUserType(BigInteger.ONE);
        when(infoMapper.selectInfoById(3L)).thenReturn(row);

        MedicalPlatform chain = mockChain(3L, "zheng");
        try (MockedStatic<MedicalPlatform> sm = Mockito.mockStatic(MedicalPlatform.class)) {
            sm.when(() -> MedicalPlatform.load(any(), any(), any())).thenReturn(chain);
            com.alibaba.fastjson2.JSONObject ok = svc.login("zheng", BigInteger.ONE, "Zkl25520");
            assertEquals(200, ok.getIntValue("code"));
            com.alibaba.fastjson2.JSONObject bad = svc.login("zheng", BigInteger.ONE, "wrongpw");
            assertEquals(401, bad.getIntValue("code"), "BCrypt 记录也必须拒绝错误密码");
        }
    }
}