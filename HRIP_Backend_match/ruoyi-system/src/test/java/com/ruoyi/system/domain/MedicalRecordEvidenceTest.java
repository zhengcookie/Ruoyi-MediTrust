package com.ruoyi.system.domain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MedicalRecordEvidenceTest {

    @Test
    void seedLocalMarkerIsNotRealChainReceipt() {
        MedicalRecordEvidence ev = new MedicalRecordEvidence();
        ev.setStatus(MedicalRecordEvidence.STATUS_EVIDENCED);
        ev.setTxHash(MedicalRecordEvidence.SEED_TX_HASH);
        ev.setBlockNumber("0");
        ev.setContractAddress(MedicalRecordEvidence.SEED_CONTRACT_ADDRESS);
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

    @Test
    void clearReceiptClearsAllFourReceiptFieldsButKeepsStatus() {
        MedicalRecordEvidence ev = new MedicalRecordEvidence();
        ev.setStatus(MedicalRecordEvidence.STATUS_EVIDENCED);
        ev.setTxHash("0xabc123");
        ev.setBlockNumber("16");
        ev.setContractAddress("0xe235b36584d1f6e172e59f32c08221996241d384");
        ev.setEvidenceTime(1710000000L);
        ev.setFailReason("old");

        ev.clearReceipt();

        assertNull(ev.getTxHash());
        assertNull(ev.getBlockNumber());
        assertNull(ev.getContractAddress());
        assertNull(ev.getEvidenceTime());
        assertEquals(MedicalRecordEvidence.STATUS_EVIDENCED, ev.getStatus());
        assertEquals("old", ev.getFailReason());
        assertFalse(ev.isRealChainReceipt());
    }
}
