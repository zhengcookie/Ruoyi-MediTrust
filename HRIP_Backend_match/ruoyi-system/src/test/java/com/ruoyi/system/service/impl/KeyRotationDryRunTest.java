package com.ruoyi.system.service.impl;

import com.alibaba.fastjson2.JSON;
import com.ruoyi.system.domain.MedicalRecord;
import com.ruoyi.system.domain.MedicalRecordDiagnosis;
import com.ruoyi.system.service.DoctorSignatureService;
import com.ruoyi.system.service.MedicalRecordCryptoService;
import com.ruoyi.system.service.MedicalRecordHasher;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.security.PrivateKey;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * #88 密钥轮换离线干跑（纯逻辑，不依赖 MySQL/Redis/FISCO）。
 *
 * <p>用真实生产服务 {@link DoctorSignatureService} / {@link MedicalRecordCryptoService} 与
 * 明显的测试假密钥，验证两套主密钥 old-&gt;new 轮换的密码学正确性与不变量：
 * <ul>
 *   <li>签名主密钥：旧主密钥包裹的医生 EC 私钥可用新主密钥重包裹；公钥/历史签名/验真不变；错密钥 fail-closed。</li>
 *   <li>病历主密钥：ENC:v1 字段旧密钥解密-&gt;新密钥重加密；解密明文一致、contentHash 不变；错密钥 fail-closed。</li>
 * </ul>
 *
 * <p>本测试不含任何真实密钥；它是 runbook（docs/key-management-runbook.md）的「干跑/校验」证据，
 * 不是真实 MySQL/FISCO 演示环境的在线轮换验收（那部分见 #89 离线 E2E / 预发临时库干跑）。
 */
class KeyRotationDryRunTest {

    // 以下均为 64 hex（32 字节）测试假密钥，明显重复填充、非真实凭据，仅用于内存干跑。
    // 用 4×16 拼接避免长串计数错误；两个服务的 normalizeKey 都把 64 hex 解为 32 字节 AES 密钥。
    private static final String SIGN_OLD =
            "1111111111111111" + "1111111111111111" + "1111111111111111" + "1111111111111111";
    private static final String SIGN_NEW =
            "2222222222222222" + "2222222222222222" + "2222222222222222" + "2222222222222222";
    private static final String REC_OLD =
            "0123456789abcdef" + "0123456789abcdef" + "0123456789abcdef" + "0123456789abcdef";
    private static final String REC_NEW =
            "fedcba9876543210" + "fedcba9876543210" + "fedcba9876543210" + "fedcba9876543210";

    private MedicalRecord sampleRecord() {
        MedicalRecord r = new MedicalRecord();
        r.setRegistrationInfo("主诉：咳嗽三天");
        r.setPastMedicalHistory("既往：无");
        r.setCurrentMedicalHistory("现病史：发热");
        List<MedicalRecordDiagnosis> diags = new ArrayList<>();
        MedicalRecordDiagnosis d = new MedicalRecordDiagnosis();
        d.setDiagnosisName("急性上呼吸道感染");
        d.setDiagnosisCode("J06.9");
        d.setPrimary(true);
        diags.add(d);
        r.setDiagnoses(diags);
        r.setVersionNo(1);
        r.setPatientId(100L);
        r.setDoctorId(200L);
        r.setHospitalId(300L);
        r.setAppointmentId(400L);
        return r;
    }

    @Test
    @DisplayName("签名主密钥轮换：旧包裹私钥用新主密钥重包裹，公钥/历史签名/验真不变，错主密钥 fail-closed")
    void signMasterKeyRotation() throws Exception {
        DoctorSignatureService sig = new DoctorSignatureService();
        // sha256("test") 测试夹具；签名对象是病历 contentHash，轮换不改变它。
        String contentHash = "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08";

        // 医生在旧签名主密钥下注册：EC secp256r1 密钥对，私钥由旧主密钥 AES-256-GCM 包裹入库。
        DoctorSignatureService.KeyMaterial km = sig.generateKeyMaterial(SIGN_OLD);
        String pub = km.getPublicKeyBase64();
        String privCipherOld = km.getPrivateKeyCipher();

        // 旧主密钥签署 + 公钥验真。
        String signatureOld = sig.sign(contentHash, privCipherOld, SIGN_OLD);
        assertTrue(sig.verify(contentHash, signatureOld, pub));

        // === 离线轮换（runbook 第 6 节）：旧主密钥解包 EC 私钥 -> 新主密钥重新包裹 ===
        PrivateKey ecPrivateKey = sig.decryptPrivateKey(privCipherOld, SIGN_OLD);
        String privCipherNew = sig.encryptPrivateKey(ecPrivateKey, SIGN_NEW);
        assertNotEquals(privCipherOld, privCipherNew, "新主密钥重包裹后私钥密文必须变化");

        // 新主密钥下签署；同一 EC 公钥验真通过。
        String signatureNew = sig.sign(contentHash, privCipherNew, SIGN_NEW);
        assertTrue(sig.verify(contentHash, signatureNew, pub), "轮换后新签名验真通过");
        // 关键不变量：主密钥轮换只改私钥的静态包裹，EC 密钥对/公钥不变，历史签名与存证验真仍通过。
        assertTrue(sig.verify(contentHash, signatureOld, pub), "公钥未变，轮换前历史签名/存证验真仍通过");

        // fail-closed：旧密文不能用新主密钥解，新密文不能用旧主密钥解，错主密钥签署直接失败。
        assertThrows(Exception.class, () -> sig.decryptPrivateKey(privCipherOld, SIGN_NEW));
        assertThrows(Exception.class, () -> sig.decryptPrivateKey(privCipherNew, SIGN_OLD));
        assertThrows(Exception.class, () -> sig.sign(contentHash, privCipherOld, SIGN_NEW));
    }

    @Test
    @DisplayName("病历主密钥轮换：旧 ENC:v1 密文解密→新密钥重加密，明文/contentHash 不变，错密钥 fail-closed")
    void recordKeyRotation() {
        // 显式传密钥材料走 2-arg 轮换原语，不依赖 env/系统属性，测试可重复且无全局泄漏。
        MedicalRecordCryptoService crypto = new MedicalRecordCryptoService();
        MedicalRecord r = sampleRecord();
        String hashBefore = MedicalRecordHasher.hash(r);

        // 模拟 #86 明文迁移完成后、仍由旧病历主密钥保护的静态数据。
        String regOld = crypto.encrypt(r.getRegistrationInfo(), REC_OLD);
        String pastOld = crypto.encrypt(r.getPastMedicalHistory(), REC_OLD);
        String curOld = crypto.encrypt(r.getCurrentMedicalHistory(), REC_OLD);
        String diagJson = JSON.toJSONString(r.getDiagnoses());
        String diagTokenOld = crypto.encrypt(diagJson, REC_OLD);
        // medical_record.diagnoses 列在 #86 后存为加密 JSON 字符串标量 "ENC:v1:..."（含外层引号）。
        String diagScalarOld = JSON.toJSONString(diagTokenOld);
        String snapshotJson = "{\"versionNo\":1,\"registrationInfo\":\"主诉：咳嗽三天\"}";
        String snapOld = crypto.encrypt(snapshotJson, REC_OLD);

        for (String c : new String[]{regOld, pastOld, curOld, diagTokenOld, snapOld}) {
            assertTrue(c.startsWith(MedicalRecordCryptoService.PREFIX));
        }
        assertTrue(diagScalarOld.startsWith("\"" + MedicalRecordCryptoService.PREFIX));

        // === 离线轮换（runbook 第 7 节）：旧密钥解密 -> 新密钥重加密 ===
        String regNew = crypto.encrypt(crypto.decrypt(regOld, REC_OLD), REC_NEW);
        String pastNew = crypto.encrypt(crypto.decrypt(pastOld, REC_OLD), REC_NEW);
        String curNew = crypto.encrypt(crypto.decrypt(curOld, REC_OLD), REC_NEW);
        String snapNew = crypto.encrypt(crypto.decrypt(snapOld, REC_OLD), REC_NEW);

        // diagnoses 列是 JSON 字符串标量：先去外层引号取 token，轮换内层 token，再包回标量。
        String oldTokenUnquoted = JSON.parseObject(diagScalarOld, String.class);
        String diagPlain = crypto.decrypt(oldTokenUnquoted, REC_OLD);
        assertEquals(diagJson, diagPlain);
        String diagTokenNew = crypto.encrypt(diagPlain, REC_NEW);
        String diagScalarNew = JSON.toJSONString(diagTokenNew);

        // 新密钥解密，逐字段还原为原始明文。
        assertEquals(r.getRegistrationInfo(), crypto.decrypt(regNew, REC_NEW));
        assertEquals(r.getPastMedicalHistory(), crypto.decrypt(pastNew, REC_NEW));
        assertEquals(r.getCurrentMedicalHistory(), crypto.decrypt(curNew, REC_NEW));
        assertEquals(diagJson, crypto.decrypt(diagTokenNew, REC_NEW));
        assertEquals(snapshotJson, crypto.decrypt(snapNew, REC_NEW));

        // 轮换后按读路径重建病历：diagnoses 标量去引号 -> 新密钥解密 -> JSON 解析回列表。
        MedicalRecord after = sampleRecord();
        after.setRegistrationInfo(crypto.decrypt(regNew, REC_NEW));
        after.setPastMedicalHistory(crypto.decrypt(pastNew, REC_NEW));
        after.setCurrentMedicalHistory(crypto.decrypt(curNew, REC_NEW));
        String newTokenFromScalar = JSON.parseObject(diagScalarNew, String.class);
        List<MedicalRecordDiagnosis> rotatedDiags =
                JSON.parseArray(crypto.decrypt(newTokenFromScalar, REC_NEW), MedicalRecordDiagnosis.class);
        after.setDiagnoses(rotatedDiags);

        // 关键不变量：轮换只改静态包裹密钥，解密明文一致 => contentHash / 医生签名 / 存证口径不变。
        assertEquals(hashBefore, MedicalRecordHasher.hash(after),
                "病历主密钥轮换重加密后明文一致，contentHash/签名/存证口径必须不变");

        // fail-closed：旧密文不能用新密钥解，新密文不能用旧密钥解，绝不返回明文。
        assertThrows(IllegalStateException.class, () -> crypto.decrypt(regOld, REC_NEW));
        assertThrows(IllegalStateException.class, () -> crypto.decrypt(snapOld, REC_NEW));
        assertThrows(IllegalStateException.class, () -> crypto.decrypt(regNew, REC_OLD));

        // 幂等：已是 ENC:v1 的值再加密原样返回（不重复包裹、不依赖密钥）。
        assertEquals(regNew, crypto.encrypt(regNew, REC_NEW));
    }
}
