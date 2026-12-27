pragma solidity ^0.4.25;
pragma experimental ABIEncoderV2;

/**
 * T10 / #128 存证合约 V2：在 V1 读取 ABI 与 EvidenceStored 事件布局不变的前提下，
 * 增加 owner 两步转移、提交账户白名单、医生公钥登记/吊销、参数格式校验、
 * (recordId, versionNo) 防分叉、同 key 严格幂等、暂停开关与只读分页版本枚举视图。
 * 不存储病历明文，不在链上做 secp256r1 验签（链下由后端严格验签）。
 */
contract MedicalEvidenceV2 {

    uint256 public constant MAX_SIGNATURE_BYTES = 512;
    uint256 public constant MAX_PUBKEY_BYTES = 256;
    // 单次分页返回的最大版本条数上限，防止返回数组过大触发区块 gas 上限
    uint256 public constant MAX_PAGE_SIZE = 100;

    struct Evidence {
        uint256 recordId;
        uint256 versionNo;
        string contentHash;
        string doctorSignature;
        string signerPubKey;
        address submitter;
        uint256 timestamp;
        bool exists;
    }

    address public owner;
    address public pendingOwner;
    bool public paused;

    mapping(address => bool) public submitters;
    mapping(bytes32 => bool) private doctorKeyStatus;

    // key = keccak256(abi.encodePacked(recordId, versionNo, contentHash))
    mapping(bytes32 => Evidence) private evidences;
    mapping(uint256 => bytes32[]) private recordKeys;
    // (recordId, versionNo) -> 首次存证的 evidenceKey，防止同版本多哈希分叉
    mapping(uint256 => mapping(uint256 => bytes32)) public primaryKeyOf;

    event EvidenceStored(bytes32 indexed key, uint256 indexed recordId, uint256 indexed versionNo, string contentHash, address submitter);
    event OwnershipTransferred(address indexed previousOwner, address indexed newOwner);
    event SubmitterUpdated(address indexed submitter, bool allowed);
    event DoctorKeyRegistered(string signerPubKey);
    event DoctorKeyRevoked(string signerPubKey);
    event Paused(address account);
    event Unpaused(address account);

    modifier onlyOwner() {
        require(msg.sender == owner, "only owner");
        _;
    }

    modifier onlySubmitter() {
        require(submitters[msg.sender], "submitter not allowed");
        _;
    }

    modifier whenNotPaused() {
        require(!paused, "contract paused");
        _;
    }

    constructor() public {
        owner = msg.sender;
        emit OwnershipTransferred(address(0), msg.sender);
    }

    function transferOwnership(address newOwner) external onlyOwner {
        require(newOwner != address(0), "new owner required");
        pendingOwner = newOwner;
    }

    function acceptOwnership() external {
        require(msg.sender == pendingOwner, "only pending owner");
        address previousOwner = owner;
        owner = msg.sender;
        pendingOwner = address(0);
        emit OwnershipTransferred(previousOwner, msg.sender);
    }

    function addSubmitter(address submitter) external onlyOwner {
        require(submitter != address(0), "submitter required");
        submitters[submitter] = true;
        emit SubmitterUpdated(submitter, true);
    }

    function removeSubmitter(address submitter) external onlyOwner {
        submitters[submitter] = false;
        emit SubmitterUpdated(submitter, false);
    }

    function registerDoctorKey(string signerPubKey) external onlyOwner {
        _requireValidPubKey(signerPubKey);
        doctorKeyStatus[keccak256(bytes(signerPubKey))] = true;
        emit DoctorKeyRegistered(signerPubKey);
    }

    function revokeDoctorKey(string signerPubKey) external onlyOwner {
        _requireValidPubKey(signerPubKey);
        doctorKeyStatus[keccak256(bytes(signerPubKey))] = false;
        emit DoctorKeyRevoked(signerPubKey);
    }

    function isDoctorKeyRegistered(string signerPubKey) public view returns (bool) {
        return doctorKeyStatus[keccak256(bytes(signerPubKey))];
    }

    function pause() external onlyOwner {
        paused = true;
        emit Paused(msg.sender);
    }

    function unpause() external onlyOwner {
        paused = false;
        emit Unpaused(msg.sender);
    }

    function evidenceKey(uint256 recordId, uint256 versionNo, string contentHash) public pure returns (bytes32) {
        return keccak256(abi.encodePacked(recordId, versionNo, contentHash));
    }

    function storeEvidence(uint256 recordId, uint256 versionNo, string contentHash, string doctorSignature, string signerPubKey)
        public whenNotPaused onlySubmitter returns (bytes32)
    {
        require(recordId > 0, "recordId required");
        require(versionNo > 0, "versionNo required");
        require(_isHex64(contentHash), "invalid contentHash");
        require(bytes(doctorSignature).length > 0 && bytes(doctorSignature).length <= MAX_SIGNATURE_BYTES, "invalid doctorSignature");
        _requireValidPubKey(signerPubKey);
        require(doctorKeyStatus[keccak256(bytes(signerPubKey))], "signerPubKey not registered");

        bytes32 key = evidenceKey(recordId, versionNo, contentHash);
        if (evidences[key].exists) {
            Evidence memory existing = evidences[key];
            require(keccak256(bytes(existing.doctorSignature)) == keccak256(bytes(doctorSignature)), "doctorSignature mismatch");
            require(keccak256(bytes(existing.signerPubKey)) == keccak256(bytes(signerPubKey)), "signerPubKey mismatch");
            return key;
        }

        bytes32 primaryKey = primaryKeyOf[recordId][versionNo];
        require(primaryKey == bytes32(0), "version hash conflict");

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
        primaryKeyOf[recordId][versionNo] = key;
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
        return evidences[evidenceKey(recordId, versionNo, contentHash)].exists;
    }

    function getRecordVersionCount(uint256 recordId) public view returns (uint256) {
        return recordKeys[recordId].length;
    }

    // 按索引取单条；批量分页请用 getRecordVersions
    function getRecordVersionAt(uint256 recordId, uint256 index) public view returns (uint256 versionNo, bytes32 key) {
        require(index < recordKeys[recordId].length, "index out of range");
        bytes32 itemKey = recordKeys[recordId][index];
        return (evidences[itemKey].versionNo, itemKey);
    }

    // 有界分页视图：单次最多返回 MAX_PAGE_SIZE 条；offset 越界或 limit 为 0 返回空数组，limit 超上限自动截断
    function getRecordVersions(uint256 recordId, uint256 offset, uint256 limit)
        public view returns (uint256[] versionNos, bytes32[] keys)
    {
        uint256 total = recordKeys[recordId].length;
        if (offset >= total || limit == 0) {
            return (new uint256[](0), new bytes32[](0));
        }
        if (limit > MAX_PAGE_SIZE) {
            limit = MAX_PAGE_SIZE;
        }
        uint256 end = offset + limit;
        if (end > total) {
            end = total;
        }
        uint256 count = end - offset;
        versionNos = new uint256[](count);
        keys = new bytes32[](count);
        for (uint256 i = 0; i < count; i++) {
            bytes32 itemKey = recordKeys[recordId][offset + i];
            versionNos[i] = evidences[itemKey].versionNo;
            keys[i] = itemKey;
        }
    }

    function getVersionPrimaryHashKey(uint256 recordId, uint256 versionNo) public view returns (bytes32) {
        return primaryKeyOf[recordId][versionNo];
    }

    function _requireValidPubKey(string signerPubKey) internal pure {
        uint256 len = bytes(signerPubKey).length;
        require(len > 0 && len <= MAX_PUBKEY_BYTES, "invalid signerPubKey");
    }

    function _isHex64(string value) internal pure returns (bool) {
        bytes memory b = bytes(value);
        if (b.length != 64) {
            return false;
        }
        for (uint256 i = 0; i < 64; i++) {
            byte c = b[i];
            bool digit = c >= 0x30 && c <= 0x39;
            bool lower = c >= 0x61 && c <= 0x66;
            bool upper = c >= 0x41 && c <= 0x46;
            if (!digit && !lower && !upper) {
                return false;
            }
        }
        return true;
    }
}
