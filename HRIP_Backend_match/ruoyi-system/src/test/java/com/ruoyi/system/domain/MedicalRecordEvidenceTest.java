package com.ruoyi.system.domain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MedicalRecordEvidenceTest {

    @Test
    void seedLocalMarkerIsNotRealChainReceipt() {
        MedicalRecordEvidence ev = new MedicalRecordEvidence();
        ev.setStatus(MedicalRecordEvidence.STATUS_EVIDENCED);
        ev.setTxHash("demo-local-seed-not-onchain");
        ev.setBlockNumber("0");
        ev.setContractAddress("demo-local-seed");
        assertFalse(ev.isRealChainReceipt());
    }

    @Test
    void realChainReceiptRecognized() {
        MedicalRecordEvidence ev = new MedicalRecordEvidence();
        ev.setStatus(MedicalRecordEvidence.STATUS_EVIDENCED);
        ev.setTxHash("0xabc123");
        ev.setBlockNumber("12");
        ev.setContractAddress("0xe235b36584d1f6e172e59f32c08221996241d384");
        assertTrue(ev.isRealChainReceipt());
    }

    @Test
    void failedStatusNotReal() {
        MedicalRecordEvidence ev = new MedicalRecordEvidence();
        ev.setStatus(MedicalRecordEvidence.STATUS_FAILED);
        ev.setTxHash("0xabc123");
        ev.setContractAddress("0xe235b36584d1f6e172e59f32c08221996241d384");
        assertFalse(ev.isRealChainReceipt());
    }
}
