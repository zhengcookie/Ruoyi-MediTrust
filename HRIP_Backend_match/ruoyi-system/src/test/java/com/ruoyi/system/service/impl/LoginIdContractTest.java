package com.ruoyi.system.service.impl;

import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.system.contract.MedicalPlatform;
import com.ruoyi.system.domain.Info;
import com.ruoyi.system.mapper.InfoMapper;
import org.fisco.bcos.sdk.abi.datatypes.generated.tuples.generated.Tuple7;
import org.fisco.bcos.sdk.client.Client;
import org.fisco.bcos.sdk.crypto.keypair.CryptoKeyPair;
import org.junit.jupiter.api.AfterEach;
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

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 回归测试：issue #1「注册与登录用户 ID 不同源」。
 *
 * <p>锁定 login 的容错契约：链上 userId 在 info 表中查不到对应行时，
 * 必须返回 401 业务错误码，而不是解引用 null 抛 NPE（对外是 HTTP 500）。
 */
@ExtendWith(MockitoExtension.class)
class LoginIdContractTest {

    @Mock
    private InfoMapper infoMapper;

    @Mock
    private Client client;

    @Mock
    private CryptoKeyPair cryptoKeyPair;

    private BlockServiceImpl blockService;

    @BeforeEach
    void setUp() throws Exception {
        blockService = new BlockServiceImpl();
        setField(blockService, "infoMapper", infoMapper);
        setField(blockService, "client", client);
        setField(blockService, "cryptoKeyPair", cryptoKeyPair);
        setField(blockService, "contractAddress", "0x0");
        setField(blockService, "auditService", mock(com.ruoyi.system.service.MedicalAuditService.class));
        setField(blockService, "profileMapper", mock(com.ruoyi.system.mapper.MedicalUserProfileMapper.class));
        setField(blockService, "identityService", mock(com.ruoyi.system.service.IMedicalIdentityService.class));
        setField(blockService, "verificationCodeService", mock(com.ruoyi.system.service.VerificationCodeService.class));
        setField(blockService, "sysUserMapper", mock(com.ruoyi.system.mapper.SysUserMapper.class));
        setField(blockService, "appointmentsMapper", mock(com.ruoyi.system.mapper.AppointmentsMapper.class));
        setField(blockService, "medicalRecordMapper", mock(com.ruoyi.system.mapper.MedicalRecordMapper.class));
        setField(blockService, "hospitalMapper", mock(com.ruoyi.system.mapper.HospitalMapper.class));
        setField(blockService, "departmentMapper", mock(com.ruoyi.system.mapper.DepartmentMapper.class));
        setField(blockService, "authorizationMapper", mock(com.ruoyi.system.mapper.MedicalRecordAuthorizationMapper.class));
        setField(blockService, "versionMapper", mock(com.ruoyi.system.mapper.MedicalRecordVersionMapper.class));
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    @Test
    @DisplayName("info 表查不到链上 userId 时，login 返回 401 而不是抛 NPE")
    void loginReturns401WhenDbRowMissing() throws Exception {
        MedicalPlatform chain = mock(MedicalPlatform.class);
        try (MockedStatic<MedicalPlatform> staticMock = Mockito.mockStatic(MedicalPlatform.class)) {
            staticMock.when(() -> MedicalPlatform.load(any(), any(), any())).thenReturn(chain);

            // 链上说 zheng 是 id=3，但库里没有 id=3 这一行（ID 错位）
            lenient().when(chain.getUserId(anyString())).thenReturn(BigInteger.valueOf(3));
            lenient().when(chain.users(any())).thenReturn(
                    new Tuple7<>(BigInteger.valueOf(3), "zheng", "男", BigInteger.ONE,
                            BigInteger.ONE, "0x0", "z@example.com"));
            when(infoMapper.selectInfoById(3L)).thenReturn(null);

            JSONObject result = assertDoesNotThrow(
                    () -> blockService.login("zheng", BigInteger.ONE, "Zkl25520"),
                    "查不到行不得抛 NPE（#1 的 HTTP 500 根因）");

            assertEquals(401, result.getIntValue("code"),
                    "查不到行应返回 401 业务错误码，实际: " + result);
        } catch (NullPointerException npe) {
            throw new AssertionError("#1 回归：login 抛出了未捕获的 NullPointerException", npe);
        }
    }

    @Test
    @DisplayName("链上查不到该用户（getUserId 返回 0）时，login 返回 401")
    void loginReturns401WhenUserNotOnChain() throws Exception {
        MedicalPlatform chain = mock(MedicalPlatform.class);
        try (MockedStatic<MedicalPlatform> staticMock = Mockito.mockStatic(MedicalPlatform.class)) {
            staticMock.when(() -> MedicalPlatform.load(any(), any(), any())).thenReturn(chain);
            lenient().when(chain.getUserId(anyString())).thenReturn(BigInteger.ZERO);

            JSONObject result = assertDoesNotThrow(
                    () -> blockService.login("nobody", BigInteger.ONE, "x"));
            assertEquals(401, result.getIntValue("code"));
        }
    }

    @Test
    @DisplayName("密码不符时，login 返回 401（不为修 #1 而放松校验）")
    void loginReturns401OnWrongPassword() throws Exception {
        MedicalPlatform chain = mock(MedicalPlatform.class);
        try (MockedStatic<MedicalPlatform> staticMock = Mockito.mockStatic(MedicalPlatform.class)) {
            staticMock.when(() -> MedicalPlatform.load(any(), any(), any())).thenReturn(chain);

            lenient().when(chain.getUserId(anyString())).thenReturn(BigInteger.valueOf(3));
            lenient().when(chain.users(any())).thenReturn(
                    new Tuple7<>(BigInteger.valueOf(3), "zheng", "男", BigInteger.ONE,
                            BigInteger.ONE, "0x0", "z@example.com"));

            Info row = new Info();
            row.setId(3L);
            row.setName("zheng");
            row.setPassword("Zkl25520");
            row.setUserType(BigInteger.ONE);
            when(infoMapper.selectInfoById(3L)).thenReturn(row);

            JSONObject result = assertDoesNotThrow(
                    () -> blockService.login("zheng", BigInteger.ONE, "wrong-password"));
            assertEquals(401, result.getIntValue("code"));
            assertNotEquals(200, result.getIntValue("code"));
        }
    }

    @Test
    @DisplayName("ID 对齐后，login 必须成功返回 200（修复前的正例）")
    void loginSucceedsWhenIdsAligned() throws Exception {
        MedicalPlatform chain = mock(MedicalPlatform.class);
        try (MockedStatic<MedicalPlatform> staticMock = Mockito.mockStatic(MedicalPlatform.class)) {
            staticMock.when(() -> MedicalPlatform.load(any(), any(), any())).thenReturn(chain);

            lenient().when(chain.getUserId(anyString())).thenReturn(BigInteger.valueOf(3));
            lenient().when(chain.users(any())).thenReturn(
                    new Tuple7<>(BigInteger.valueOf(3), "zheng", "男", BigInteger.ONE,
                            BigInteger.ONE, "0x0", "z@example.com"));

            Info row = new Info();
            row.setId(3L);
            row.setName("zheng");
            row.setPassword("Zkl25520");
            row.setUserType(BigInteger.ONE);
            when(infoMapper.selectInfoById(3L)).thenReturn(row);

            JSONObject result = assertDoesNotThrow(
                    () -> blockService.login("zheng", BigInteger.ONE, "Zkl25520"));
            assertEquals(200, result.getIntValue("code"), "ID 对齐后登录应成功，实际: " + result);
        }
    }
}