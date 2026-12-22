package com.ruoyi.system.service.blockchain;

import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.system.domain.MedicalRecordEvidence;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 回执投影：seed 占位行在列表、元数据、验真响应里都不能冒充链上证据。 */
class EvidenceReceiptProjectionTest {

    private final EvidenceReceiptProjection projection = new EvidenceReceiptProjection();

    private MedicalRecordEvidence seedMarker() {
        MedicalRecordEvidence ev = new MedicalRecordEvidence();
        ev.setStatus(MedicalRecordEvidence.STATUS_EVIDENCED);
        ev.setTxHash(MedicalRecordEvidence.SEED_TX_HASH);
        ev.setBlockNumber("0");
        ev.setContractAddress(MedicalRecordEvidence.SEED_CONTRACT_ADDRESS);
        ev.setEvidenceTime(123L);
        return ev;
    }

    private MedicalRecordEvidence realReceipt() {
        MedicalRecordEvidence ev = new MedicalRecordEvidence();
        ev.setStatus(MedicalRecordEvidence.STATUS_EVIDENCED);
        ev.setTxHash("0xabc123");
        ev.setBlockNumber("16");
        ev.setContractAddress("0xe235b36584d1f6e172e59f32c08221996241d384");
        ev.setEvidenceTime(1710000000L);
        ev.setFailReason(null);
        return ev;
    }

    @Test
    void seedMarkerListProjectionIsPendingOnly() {
        JSONObject out = new JSONObject();
        projection.applyListProjection(out, seedMarker());
        assertEquals(MedicalRecordEvidence.STATUS_PENDING, out.getString("evidenceStatus"));
        assertFalse(out.containsKey("txHash"));
        assertFalse(out.containsKey("blockNumber"));
        assertFalse(out.containsKey("evidenceTime"));
    }

    @Test
    void seedMarkerVerifyProjectionHidesAllReceiptFields() {
        JSONObject out = new JSONObject();
        projection.applyVerifyProjection(out, seedMarker());
        assertEquals(MedicalRecordEvidence.STATUS_PENDING, out.getString("evidenceStatus"));
        assertFalse(out.containsKey("txHash"));
        assertFalse(out.containsKey("blockNumber"));
        assertFalse(out.containsKey("contractAddress"));
        assertFalse(out.containsKey("evidenceTime"));
    }

    @Test
    void realReceiptIsProjectedUnchanged() {
        MedicalRecordEvidence ev = realReceipt();
        JSONObject list = new JSONObject();
        projection.applyListProjection(list, ev);
        assertEquals(MedicalRecordEvidence.STATUS_EVIDENCED, list.getString("evidenceStatus"));
        assertEquals("0xabc123", list.getString("txHash"));
        assertEquals("16", list.getString("blockNumber"));
        assertEquals(1710000000L, list.getLongValue("evidenceTime"));

        JSONObject verify = new JSONObject();
        projection.applyVerifyProjection(verify, ev);
        assertEquals(MedicalRecordEvidence.STATUS_EVIDENCED, verify.getString("evidenceStatus"));
        assertEquals("0xabc123", verify.getString("txHash"));
        assertEquals("16", verify.getString("blockNumber"));
        assertEquals(ev.getContractAddress(), verify.getString("contractAddress"));
        assertEquals(1710000000L, verify.getLongValue("evidenceTime"));
        assertTrue(verify.containsKey("failReason"));
    }

    @Test
    void failedEvidenceKeepsFailureButNoReceipt() {
        MedicalRecordEvidence ev = new MedicalRecordEvidence();
        ev.setStatus(MedicalRecordEvidence.STATUS_FAILED);
        ev.setFailReason("chain timeout");
        ev.setTxHash("0xabc123");
        ev.setBlockNumber("16");
        ev.setContractAddress("0xe235");
        ev.setEvidenceTime(1710000000L);
        JSONObject out = new JSONObject();
        projection.applyVerifyProjection(out, ev);
        assertEquals(MedicalRecordEvidence.STATUS_FAILED, out.getString("evidenceStatus"));
        assertEquals("chain timeout", out.getString("failReason"));
        assertFalse(out.containsKey("txHash"));
        assertFalse(out.containsKey("blockNumber"));
        assertFalse(out.containsKey("contractAddress"));
        assertFalse(out.containsKey("evidenceTime"));
    }

    @Test
    void failedEvidenceListProjectionKeepsFailureButNoReceipt() {
        MedicalRecordEvidence ev = new MedicalRecordEvidence();
        ev.setStatus(MedicalRecordEvidence.STATUS_FAILED);
        ev.setFailReason("chain timeout");
        ev.setTxHash("0xabc123");
        ev.setBlockNumber("16");
        ev.setContractAddress("0xe235");
        ev.setEvidenceTime(1710000000L);
        JSONObject out = new JSONObject();
        projection.applyListProjection(out, ev);
        assertEquals(MedicalRecordEvidence.STATUS_FAILED, out.getString("evidenceStatus"));
        assertEquals("chain timeout", out.getString("failReason"));
        assertFalse(out.containsKey("txHash"));
        assertFalse(out.containsKey("blockNumber"));
        assertFalse(out.containsKey("contractAddress"));
        assertFalse(out.containsKey("evidenceTime"));
    }

    @Test
    void failedEvidenceListProjectionWithoutReasonStillReportsFailed() {
        MedicalRecordEvidence ev = new MedicalRecordEvidence();
        ev.setStatus(MedicalRecordEvidence.STATUS_FAILED);
        JSONObject out = new JSONObject();
        projection.applyListProjection(out, ev);
        assertEquals(MedicalRecordEvidence.STATUS_FAILED, out.getString("evidenceStatus"));
        assertFalse(out.containsKey("txHash"));
    }
}
