package com.ruoyi.system.service;

import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.system.domain.MedicalRecord;
import com.ruoyi.system.domain.MedicalRecordEvidence;
import com.ruoyi.system.domain.MedicalRecordVersion;
import com.ruoyi.system.domain.MedicalUserProfile;
import com.ruoyi.system.mapper.MedicalRecordEvidenceMapper;
import com.ruoyi.system.mapper.MedicalRecordAuthorizationMapper;
import com.ruoyi.system.mapper.MedicalRecordMapper;
import com.ruoyi.system.mapper.MedicalRecordVersionMapper;
import com.ruoyi.system.mapper.MedicalUserProfileMapper;
import com.ruoyi.system.service.blockchain.BlockchainEvidenceGateway;
import com.ruoyi.system.service.blockchain.EvidenceOnChainReceipt;
import com.ruoyi.system.service.blockchain.EvidenceStoreCommand;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * T3 S3：病历签名 + 上链存证 + 验真（唯一链边界 = BlockchainEvidenceGateway）。
 */
@Service
public class MedicalRecordEvidenceService {

    private static final int CODE_OK = 200;
    private static final int CODE_BAD_REQUEST = 400;
    private static final int CODE_FORBIDDEN = 403;
    private static final int CODE_NOT_FOUND = 404;

    @Autowired
    private MedicalRecordMapper medicalRecordMapper;

    @Autowired
    private MedicalRecordVersionMapper versionMapper;

    @Autowired
    private MedicalRecordEvidenceMapper evidenceMapper;

    @Autowired(required = false)
    private MedicalRecordAuthorizationMapper authorizationMapper;

    @Autowired
    private MedicalUserProfileMapper profileMapper;

    @Autowired
    private IMedicalIdentityService identityService;

    @Autowired
    private MedicalAuditService auditService;

    @Autowired
    private BlockchainEvidenceGateway gateway;

    @Autowired
    private DoctorSignatureService signatureService;

    @Value("${meditrust.evidence.sign-master-key:}")
    private String signMasterKey;

    public JSONObject signRecord(Long recordId) {
        JSONObject out = new JSONObject();
        MedicalUserProfile profile = identityService.currentProfile();
        MedicalRecord record = medicalRecordMapper.selectMedicalRecordById(recordId);
        if (record == null) {
            out.put("code", CODE_NOT_FOUND);
            out.put("msg", "病历不存在");
            return out;
        }
        if (!MedicalAccessPolicy.sameId(profile.getInfoId(), record.getDoctorId())
                || !"doctor".equals(profile.getMedicalRole())) {
            auditService.accessDenied(profile.getMedicalRole(), profile.getRealName(), "record:sign:" + recordId);
            out.put("code", CODE_FORBIDDEN);
            out.put("msg", "只有责任医生可以签署病历");
            return out;
        }
        if (!MedicalRecord.STATUS_COMPLETED.equals(record.getStatus()) && !MedicalRecord.STATUS_SIGNED.equals(record.getStatus())) {
            out.put("code", CODE_BAD_REQUEST);
            out.put("msg", "只有已完成(COMPLETED)的病历可以签署，当前状态：" + record.getStatus());
            return out;
        }
        try {
            MedicalUserProfile doctorProfile = profileMapper.selectByInfoId(record.getDoctorId());
            if (doctorProfile == null) {
                out.put("code", CODE_BAD_REQUEST);
                out.put("msg", "未找到医生档案");
                return out;
            }
            String masterKey = signatureService.resolveMasterKey(signMasterKey);
            ensureDoctorKey(doctorProfile, masterKey);

            String hash = computeRecordHash(record);
            String signature = signatureService.sign(hash, doctorProfile.getSignPrivKeyCipher(), masterKey);

            Integer versionNo = record.getVersionNo() == null ? 1 : record.getVersionNo();
            record.setContentHash(hash);
            medicalRecordMapper.updateStatus(recordId, MedicalRecord.STATUS_SIGNED, versionNo, hash, String.valueOf(profile.getInfoId()));
            versionMapper.updateContentHashAndSignature(recordId, versionNo, hash, signature);

            // upsert evidence row as PENDING/SIGNED (not on-chain yet)
            MedicalRecordEvidence ev = evidenceMapper.selectByRecordAndVersion(recordId, versionNo);
            if (ev == null) {
                ev = new MedicalRecordEvidence();
                ev.setRecordId(recordId);
                ev.setVersionNo(versionNo);
                ev.setContentHash(hash);
                ev.setDoctorSignature(signature);
                ev.setSignerPubKey(doctorProfile.getSignPubKey());
                ev.setStatus(MedicalRecordEvidence.STATUS_PENDING);
                ev.setOperatorId(profile.getInfoId());
                evidenceMapper.insertEvidence(ev);
            } else {
                ev.setContentHash(hash);
                ev.setDoctorSignature(signature);
                ev.setSignerPubKey(doctorProfile.getSignPubKey());
                ev.setStatus(MedicalRecordEvidence.STATUS_PENDING);
                ev.setFailReason(null);
                ev.setOperatorId(profile.getInfoId());
                evidenceMapper.updateEvidence(ev);
            }

            out.put("code", CODE_OK);
            out.put("msg", "病历已签署");
            out.put("recordId", recordId);
            out.put("versionNo", versionNo);
            out.put("contentHash", hash);
            out.put("signature", signature);
            out.put("status", MedicalRecord.STATUS_SIGNED);
            return out;
        } catch (Exception e) {
            out.put("code", CODE_BAD_REQUEST);
            out.put("msg", "签署失败：" + safeMsg(e));
            return out;
        }
    }

    public JSONObject evidenceRecord(Long recordId) {
        JSONObject out = new JSONObject();
        MedicalUserProfile profile = identityService.currentProfile();
        MedicalRecord record = medicalRecordMapper.selectMedicalRecordById(recordId);
        if (record == null) {
            out.put("code", CODE_NOT_FOUND);
            out.put("msg", "病历不存在");
            return out;
        }
        if (!MedicalAccessPolicy.sameId(profile.getInfoId(), record.getDoctorId())
                || !"doctor".equals(profile.getMedicalRole())) {
            auditService.accessDenied(profile.getMedicalRole(), profile.getRealName(), "record:evidence:" + recordId);
            out.put("code", CODE_FORBIDDEN);
            out.put("msg", "只有责任医生可以发起存证");
            return out;
        }
        if (!MedicalRecord.STATUS_SIGNED.equals(record.getStatus()) && !MedicalRecord.STATUS_EVIDENCED.equals(record.getStatus())) {
            out.put("code", CODE_BAD_REQUEST);
            out.put("msg", "只有已签署(SIGNED)的病历可以上链存证，当前状态：" + record.getStatus());
            return out;
        }
        Integer versionNo = record.getVersionNo() == null ? 1 : record.getVersionNo();
        String hash = record.getContentHash();
        MedicalRecordVersion version = versionMapper.selectByRecordAndVersion(recordId, versionNo);
        if (hash == null || hash.isEmpty()) {
            hash = version != null ? version.getContentHash() : null;
        }
        if (hash == null || hash.isEmpty()) {
            hash = computeRecordHash(record);
        }
        String signature = version != null ? version.getDoctorSignature() : null;
        MedicalRecordEvidence existing = evidenceMapper.selectByRecordAndVersion(recordId, versionNo);
        if (signature == null && existing != null) {
            signature = existing.getDoctorSignature();
        }
        String signerPubKey = existing != null ? existing.getSignerPubKey() : null;
        if (signerPubKey == null) {
            MedicalUserProfile doctorProfile = profileMapper.selectByInfoId(record.getDoctorId());
            signerPubKey = doctorProfile != null ? doctorProfile.getSignPubKey() : null;
        }
        if (signature == null || signature.isEmpty()) {
            out.put("code", CODE_BAD_REQUEST);
            out.put("msg", "缺少医生签名，请先签署");
            return out;
        }

        // idempotent: already evidenced for same record+version+hash
        if (existing != null && MedicalRecordEvidence.STATUS_EVIDENCED.equals(existing.getStatus())
                && hash.equals(existing.getContentHash())) {
            out.put("code", CODE_OK);
            out.put("msg", "已存在上链存证（幂等返回）");
            fillEvidenceOut(out, existing, record.getStatus());
            out.put("idempotent", true);
            return out;
        }

        try {
            EvidenceStoreCommand cmd = new EvidenceStoreCommand();
            cmd.setRecordId(recordId);
            cmd.setVersionNo(versionNo);
            cmd.setContentHash(hash);
            cmd.setDoctorSignature(signature);
            cmd.setSignerPubKey(signerPubKey);
            cmd.setOperatorId(profile.getInfoId());
            EvidenceOnChainReceipt receipt = gateway.storeEvidence(cmd);

            MedicalRecordEvidence ev = existing != null ? existing : new MedicalRecordEvidence();
            ev.setRecordId(recordId);
            ev.setVersionNo(versionNo);
            ev.setContentHash(hash);
            ev.setDoctorSignature(signature);
            ev.setSignerPubKey(signerPubKey);
            ev.setTxHash(receipt.getTxHash());
            ev.setBlockNumber(receipt.getBlockNumber());
            ev.setContractAddress(receipt.getContractAddress());
            ev.setEvidenceTime(receipt.getEvidenceTime());
            ev.setStatus(receipt.getStatus() != null ? receipt.getStatus() : MedicalRecordEvidence.STATUS_EVIDENCED);
            ev.setFailReason(null);
            ev.setOperatorId(profile.getInfoId());
            if (existing == null) {
                evidenceMapper.insertEvidence(ev);
            } else {
                evidenceMapper.updateEvidence(ev);
            }

            medicalRecordMapper.updateStatus(recordId, MedicalRecord.STATUS_EVIDENCED, versionNo, hash, String.valueOf(profile.getInfoId()));
            out.put("code", CODE_OK);
            out.put("msg", "病历已上链存证");
            fillEvidenceOut(out, ev, MedicalRecord.STATUS_EVIDENCED);
            out.put("idempotent", false);
            return out;
        } catch (Exception e) {
            MedicalRecordEvidence ev = existing != null ? existing : new MedicalRecordEvidence();
            ev.setRecordId(recordId);
            ev.setVersionNo(versionNo);
            ev.setContentHash(hash);
            ev.setDoctorSignature(signature);
            ev.setSignerPubKey(signerPubKey);
            ev.setStatus(MedicalRecordEvidence.STATUS_FAILED);
            ev.setFailReason(safeMsg(e));
            ev.setOperatorId(profile.getInfoId());
            if (existing == null) {
                evidenceMapper.insertEvidence(ev);
            } else {
                evidenceMapper.updateEvidence(ev);
            }
            out.put("code", CODE_BAD_REQUEST);
            out.put("msg", "存证失败，可重试：" + safeMsg(e));
            out.put("status", MedicalRecordEvidence.STATUS_FAILED);
            return out;
        }
    }

    public JSONObject verifyRecord(Long recordId) {
        JSONObject out = new JSONObject();
        MedicalUserProfile profile = identityService.currentProfile();
        MedicalRecord record = medicalRecordMapper.selectMedicalRecordById(recordId);
        if (record == null) {
            out.put("code", CODE_NOT_FOUND);
            out.put("msg", "病历不存在");
            return out;
        }
        boolean explicitlyAuthorized = false;
        if ("doctor".equals(profile.getMedicalRole()) && record.getId() != null
                && !MedicalAccessPolicy.sameId(profile.getInfoId(), record.getDoctorId())) {
            com.ruoyi.system.domain.MedicalRecordAuthorization auth =
                    authorizationMapper == null ? null : authorizationMapper.selectActive(recordId, profile.getInfoId());
            explicitlyAuthorized = auth != null;
        }
        boolean allowed = MedicalAccessPolicy.canViewMedicalRecord(profile.getMedicalRole(), profile.getInfoId(),
                record.getPatientId(), record.getDoctorId(), explicitlyAuthorized);
        // 管理员不读病历正文；验真接口返回的是哈希/回执元数据，但计算过程会读取记录内容，默认仍按策略拒绝。
        if (!allowed) {
            out.put("code", CODE_FORBIDDEN);
            out.put("msg", "无权限查看该病历验真结果");
            return out;
        }

        Integer versionNo = record.getVersionNo() == null ? 1 : record.getVersionNo();
        MedicalRecordEvidence ev = evidenceMapper.selectByRecordAndVersion(recordId, versionNo);
        MedicalRecordVersion version = versionMapper.selectByRecordAndVersion(recordId, versionNo);
        String currentHash = computeRecordHash(record);
        String storedHash = record.getContentHash();
        if ((storedHash == null || storedHash.isEmpty()) && version != null) {
            storedHash = version.getContentHash();
        }
        if ((storedHash == null || storedHash.isEmpty()) && ev != null) {
            storedHash = ev.getContentHash();
        }
        boolean hashMatch = storedHash != null && storedHash.equals(currentHash);

        String signature = ev != null ? ev.getDoctorSignature() : (version != null ? version.getDoctorSignature() : null);
        String pubKey = ev != null ? ev.getSignerPubKey() : null;
        if (pubKey == null && record.getDoctorId() != null) {
            MedicalUserProfile doctor = profileMapper.selectByInfoId(record.getDoctorId());
            pubKey = doctor != null ? doctor.getSignPubKey() : null;
        }
        boolean signatureValid = signature != null && pubKey != null
                && signatureService.verify(storedHash != null ? storedHash : currentHash, signature, pubKey);
        boolean chainReceipt = ev != null && MedicalRecordEvidence.STATUS_EVIDENCED.equals(ev.getStatus())
                && ev.getTxHash() != null && !ev.getTxHash().isEmpty();

        out.put("code", CODE_OK);
        out.put("recordId", recordId);
        out.put("versionNo", versionNo);
        out.put("status", record.getStatus());
        out.put("contentHash", storedHash != null ? storedHash : currentHash);
        out.put("recomputedHash", currentHash);
        out.put("hashMatch", hashMatch);
        out.put("signatureValid", signatureValid);
        out.put("chainReceipt", chainReceipt);
        if (ev != null) {
            out.put("txHash", ev.getTxHash());
            out.put("blockNumber", ev.getBlockNumber());
            out.put("contractAddress", ev.getContractAddress());
            out.put("evidenceTime", ev.getEvidenceTime());
            out.put("evidenceStatus", ev.getStatus());
            out.put("failReason", ev.getFailReason());
        }
        out.put("trusted", hashMatch && signatureValid && chainReceipt);
        return out;
    }

    public String computeRecordHash(MedicalRecord record) {
        Map<String, Object> canonical = new LinkedHashMap<String, Object>();
        canonical.put("recordId", record.getId());
        canonical.put("versionNo", record.getVersionNo() == null ? 1 : record.getVersionNo());
        canonical.put("appointmentId", record.getAppointmentId());
        canonical.put("patientId", record.getPatientId());
        canonical.put("doctorId", record.getDoctorId());
        canonical.put("hospitalId", record.getHospitalId());
        canonical.put("departmentId", record.getDepartmentId());
        canonical.put("patientName", record.getPatientName());
        canonical.put("doctorName", record.getDoctorName());
        canonical.put("hospitalName", record.getHospitalName());
        canonical.put("department", record.getDepartment());
        canonical.put("registrationInfo", record.getRegistrationInfo());
        canonical.put("pastMedicalHistory", record.getPastMedicalHistory());
        canonical.put("currentMedicalHistory", record.getCurrentMedicalHistory());
        return MedicalRecordCanonicalizer.sha256Hex(canonical);
    }

    private void ensureDoctorKey(MedicalUserProfile doctorProfile, String masterKey) throws Exception {
        if (doctorProfile.getSignPubKey() != null && !doctorProfile.getSignPubKey().isEmpty()
                && doctorProfile.getSignPrivKeyCipher() != null && !doctorProfile.getSignPrivKeyCipher().isEmpty()) {
            return;
        }
        DoctorSignatureService.KeyMaterial km = signatureService.generateKeyMaterial(masterKey);
        doctorProfile.setSignPubKey(km.getPublicKeyBase64());
        doctorProfile.setSignPrivKeyCipher(km.getPrivateKeyCipher());
        profileMapper.updateProfile(doctorProfile);
    }

    private void fillEvidenceOut(JSONObject out, MedicalRecordEvidence ev, String recordStatus) {
        out.put("recordId", ev.getRecordId());
        out.put("versionNo", ev.getVersionNo());
        out.put("contentHash", ev.getContentHash());
        out.put("txHash", ev.getTxHash());
        out.put("blockNumber", ev.getBlockNumber());
        out.put("contractAddress", ev.getContractAddress());
        out.put("evidenceTime", ev.getEvidenceTime());
        out.put("evidenceStatus", ev.getStatus());
        out.put("status", recordStatus);
    }

    private String safeMsg(Exception e) {
        String m = e.getMessage();
        if (m == null || m.trim().isEmpty()) {
            return e.getClass().getSimpleName();
        }
        return m.length() > 300 ? m.substring(0, 300) : m;
    }
}
