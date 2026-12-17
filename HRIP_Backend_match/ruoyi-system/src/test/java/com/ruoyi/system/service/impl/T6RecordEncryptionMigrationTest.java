package com.ruoyi.system.service.impl;

import com.ruoyi.system.domain.MedicalRecord;
import com.ruoyi.system.domain.MedicalRecordDiagnosis;
import com.ruoyi.system.service.MedicalRecordCanonicalizer;
import com.ruoyi.system.service.MedicalRecordCryptoService;
import com.ruoyi.system.service.MedicalRecordHasher;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * #86 迁移幂等 + 迁移前后哈希/验真口径不变（纯逻辑验证，不依赖 DB）。
 */
class T6RecordEncryptionMigrationTest {

    private static final String KEY = "0123456789abcdef0123456789abcdef";

    private MedicalRecordCryptoService svc() {
        System.setProperty(MedicalRecordCryptoService.KEY_PROPERTY, KEY);
        return new MedicalRecordCryptoService();
    }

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
    @DisplayName("迁移幂等：明文加密一次后重复执行跳过（值不变）")
    void migrationIsIdempotent() {
        MedicalRecordCryptoService svc = svc();
        MedicalRecord r = sampleRecord();

        String encReg1 = svc.encrypt(r.getRegistrationInfo());
        String encPast1 = svc.encrypt(r.getPastMedicalHistory());
        String encCur1 = svc.encrypt(r.getCurrentMedicalHistory());
        String encDiag1 = svc.encryptDiagnoses(r.getDiagnoses());

        assertTrue(encReg1.startsWith(MedicalRecordCryptoService.PREFIX));
        assertTrue(encDiag1.startsWith(MedicalRecordCryptoService.PREFIX));

        // repeat "migration" on already encrypted values
        assertEquals(encReg1, svc.encrypt(encReg1));
        assertEquals(encPast1, svc.encrypt(encPast1));
        assertEquals(encCur1, svc.encrypt(encCur1));
        // diagnoses stored as encrypted JSON string scalar; encrypting the encrypted scalar is idempotent too
        assertEquals(encDiag1, svc.encrypt(encDiag1));

        // decrypt still returns original plaintext
        assertEquals(r.getRegistrationInfo(), svc.decrypt(encReg1));
        assertEquals(r.getPastMedicalHistory(), svc.decrypt(encPast1));
        assertEquals(r.getCurrentMedicalHistory(), svc.decrypt(encCur1));
    }

    @Test
    @DisplayName("迁移前后 contentHash 不变（哈希基于明文）")
    void hashUnchangedAfterMigration() {
        MedicalRecordCryptoService svc = svc();
        MedicalRecord before = sampleRecord();
        String hashBefore = MedicalRecordHasher.hash(before);

        // simulate migrated row: encrypted columns in DB, but read path decrypts
        MedicalRecord after = sampleRecord();
        after.setRegistrationInfo(svc.decrypt(svc.encrypt(before.getRegistrationInfo())));
        after.setPastMedicalHistory(svc.decrypt(svc.encrypt(before.getPastMedicalHistory())));
        after.setCurrentMedicalHistory(svc.decrypt(svc.encrypt(before.getCurrentMedicalHistory())));
        after.setDiagnoses(svc.decryptDiagnoses(svc.encryptDiagnoses(before.getDiagnoses())));

        String hashAfter = MedicalRecordHasher.hash(after);
        assertEquals(hashBefore, hashAfter, "迁移加密/解密后明文一致，contentHash 必须不变");
    }

    @Test
    @DisplayName("迁移前后版本快照哈希不变（快照基于明文）")
    void versionHashUnchangedAfterMigration() {
        MedicalRecordCryptoService svc = svc();
        MedicalRecord record = sampleRecord();
        Object snapshotPlain = MedicalRecordHasher.canonicalFields(record);
        String snapshotJson = MedicalRecordCanonicalizer.canonicalJson(snapshotPlain);
        String hashBefore = MedicalRecordHasher.hash(record);

        String snapshotEncrypted = svc.encrypt(snapshotJson); // migration encrypts snapshot column
        assertTrue(snapshotEncrypted.startsWith(MedicalRecordCryptoService.PREFIX));
        String snapshotDecrypted = svc.decrypt(snapshotEncrypted);

        assertEquals(snapshotJson, snapshotDecrypted, "快照迁移加密/解密后明文 JSON 必须不变");
        // same record content => same hash (hash is computed from canonical fields, not from snapshot column)
        assertEquals(hashBefore, MedicalRecordHasher.hash(record), "迁移不改变 contentHash 口径");
    }
}
