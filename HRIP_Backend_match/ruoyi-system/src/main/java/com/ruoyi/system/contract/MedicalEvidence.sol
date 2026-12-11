pragma solidity ^0.4.25;
pragma experimental ABIEncoderV2;

/**
 * T3 独立存证合约：只存病历版本的哈希/签名/回执元数据，不存明文。
 * 与旧 MedicalPlatform 并存（旧合约继续只读）。
 */
contract MedicalEvidence {

    struct Evidence {
        uint256 recordId;
        uint256 versionNo;
        string contentHash;      // SHA-256 hex
        string doctorSignature;  // doctor signature (base64/hex)
        string signerPubKey;     // doctor public key
        address submitter;       // backend account
        uint256 timestamp;
        bool exists;
    }

    // key = keccak256(recordId, versionNo, contentHash)
    mapping(bytes32 => Evidence) private evidences;
    mapping(uint256 => bytes32[]) private recordKeys;

    event EvidenceStored(bytes32 indexed key, uint256 indexed recordId, uint256 indexed versionNo, string contentHash, address submitter);

    function evidenceKey(uint256 recordId, uint256 versionNo, string contentHash) public pure returns (bytes32) {
        return keccak256(abi.encodePacked(recordId, versionNo, contentHash));
    }

    function storeEvidence(uint256 recordId, uint256 versionNo, string contentHash, string doctorSignature, string signerPubKey)
        public returns (bytes32)
    {
        require(recordId > 0, "recordId required");
        require(versionNo > 0, "versionNo required");
        require(bytes(contentHash).length > 0, "contentHash required");

        bytes32 key = evidenceKey(recordId, versionNo, contentHash);
        if (evidences[key].exists) {
            // idempotent: same record+version+hash returns existing key
            return key;
        }

        Evidence memory e = Evidence({
            recordId: recordId,
            versionNo: versionNo,
            contentHash: contentHash,
            doctorSignature: doctorSignature,
            signerPubKey: signerPubKey,
            submitter: msg.sender,
            timestamp: now,
            exists: true
        });
        evidences[key] = e;
        recordKeys[recordId].push(key);
        emit EvidenceStored(key, recordId, versionNo, contentHash, msg.sender);
        return key;
    }

    function getEvidence(uint256 recordId, uint256 versionNo, string contentHash)
        public view returns (uint256, uint256, string, string, string, address, uint256, bool)
    {
        bytes32 key = evidenceKey(recordId, versionNo, contentHash);
        Evidence memory e = evidences[key];
        return (e.recordId, e.versionNo, e.contentHash, e.doctorSignature, e.signerPubKey, e.submitter, e.timestamp, e.exists);
    }

    function hasEvidence(uint256 recordId, uint256 versionNo, string contentHash) public view returns (bool) {
        bytes32 key = evidenceKey(recordId, versionNo, contentHash);
        return evidences[key].exists;
    }
}
