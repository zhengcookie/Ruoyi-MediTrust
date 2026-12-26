# Issue #126 结论：SDK 2.9.1 预签名 txHash 的可行性与事件回扫兜底

## 结论

**可行**（有条件）：`fisco-bcos-java-sdk:2.9.1` 允许在广播之前本地构造并签名原始交易，预算出的
`keccak256(RLP(已签名字节))` 与节点计算交易哈希的口径一致。因此「先持久化 `pending_tx_hash`，
再广播**同一份** signedData」可以用来应对「节点已收包但客户端超时」；但节点 SDK 缓存、节点版本、
签名账户任一环节不满足时仍可能预算失败或与回执不一致，所以对账任务保留**事件回扫兜底**，
并在回执哈希与预算不一致时把结果视为未知、保持 PENDING。

## 源码依据（本机 `%USERPROFILE%/.m2/repository/org/fisco-bcos/java-sdk/fisco-bcos-java-sdk/2.9.1/fisco-bcos-java-sdk-2.9.1-sources.jar`）

| 关注点 | SDK 2.9.1 实现 |
| --- | --- |
| 原始交易字段 | `TransactionProcessor.createSignedTransaction(to,data,keyPair)` 经 `TransactionBuilderService.createTransaction` 组装 `RawTransaction`：`gasPrice=GAS_PRICE`、`gasLimit=GAS_LIMIT`、`blockLimit=client.getBlockLimit()`、`value=0`、`data=A B I 编码的 storeEvidence(...)`、`chainId`、`groupID`，`randomid=new BigInteger(250, ThreadLocalRandom.current())` |
| 签名与哈希 | `TransactionEncoderService.encodeAndSign(raw, keyPair)` 先 `encode(raw,null)` 做 RLP，随后 `cryptoSuite.hash(...)`（Keccak256）签名；返回的 `signedData` 即已签名交易的十六进制编码 |
| 节点口径 | 同一 SDK 的 `TransactionProcessor.sendTransactionAsyncAndGetHash` 在广播后正是用 `cryptoSuite.hash(Hex.decode(Numeric.cleanHexPrefix(signedData)))` 得到交易哈希 |
| 发送 | `Client.sendRawTransactionAndGetReceipt(signedData)` 直接把已编码交易交给节点，不再重新组装/重新随机 `randomid` |
| ABI | `MedicalEvidence.storeEvidence(recordId,versionNo,contentHash,doctorSignature,signerPubKey)` 等价于 `new Function(MedicalEvidence.FUNC_STOREEVIDENCE, [Uint256, Uint256, Utf8String, Utf8String, Utf8String], emptyList)`，可用实例化 `FunctionEncoder(cryptoSuite).encode(function)` 在本地编码 |

关键前提：**哈希必须在广播前确定且此后不能再变**。随机数 `randomid` 只生成一次；`blockLimit`、`chainId`、`groupId` 在签名前读取并写入同一份 `RawTransaction`；调用方只把该 `signedData` 原样发送一次。

## 实现位置

- `HRIP_Backend_match/ruoyi-system/src/main/java/com/ruoyi/system/service/blockchain/TrackedEvidenceGateway.java`：
  预签名写链边界 `storeEvidenceTrackingPendingHash(groupId, contractAddress, command, pendingHashObserver)`。
  契约：必须预签名并计算哈希 → 调用观察者且只有观察者正常返回才广播 → 只广播一次。
- `HRIP_Backend_match/ruoyi-system/src/main/java/com/ruoyi/system/service/impl/FiscoBlockchainEvidenceGateway.java`：
  `buildRawTransaction` + `TransactionEncoderService.encodeAndSign` + `cryptoSuite.hash` 预算哈希；
  `storeEvidenceTrackingPendingHash` 先 `observer.accept(predictedHash)` 再由 `Client.sendRawTransactionAndGetReceipt(signedData)` 广播；
  广播回执的 `transactionHash` 与预算值不同即抛错、不当作成功。预签名所需的节点信息（`blockLimit`/`chainId`/`groupId`/`cryptoSuite`）读不到时，
  在**调用观察者之前**抛出 `PreBroadcastEvidenceException`（表示未广播）；由服务层决定回退旧存证路径，绝不会出现「记录了哈希却发了另一笔交易」。
  旧路径失败或超时同样保持 PENDING、没有 `pending_tx_hash`，交由对账按事件回扫兜底定位。
- `HRIP_Backend_match/ruoyi-system/src/main/java/com/ruoyi/system/service/MedicalRecordEvidenceService.java`：
  观察者把预算哈希写入独立的 `pending_tx_hash`（短事务 + PENDING 乐观守卫）；写入失败/租约已丢则抛异常，网关不广播。
  只有对账/回读确认成功后才把 `tx_hash` 从 `pending_tx_hash` 转正并清空 `pending_tx_hash`。

## 失败情形与回扫兜底

1. **回执 txHash 与预算不一致 / 预签名回退旧路径后客户端超时 / 历史 PENDING 行没有 `pending_tx_hash`**：
   `MedicalRecordEvidenceService.reconcileEvidence` 在没有可查回执时调用 `queryEvidenceWithTxAt(group, anchorAddress, recordId, versionNo, contentHash)`
   （或默认地址的 `queryEvidenceWithTx`）。`FiscoBlockchainEvidenceGateway.fillTxFromEventWithClient` 从链尖向前最多 `fisco.tx-recovery.max-blocks`（默认 1000）个区块，
   按 `anchor 合约地址 + topic[1] == keccak(pad32(recordId) || pad32(versionNo) || contentHash UTF-8)` 扫描 `EvidenceStored` 事件，
   定位成功回执的原始交易后再 `queryTransactionReceipt` 取原始 status/to/blockNumber。
2. **事件回扫负缓存已移除**：旧实现把「窗口内没找到」也写入 LRU 缓存，会让后续对账永远看不到新落块的交易；#126 只缓存命中的位置，未命中每次重新回扫。
3. **回执成功也不直接信任**：必须按目标合约地址回读 `getEvidence` 且链上 `contentHash/doctorSignature/signerPubKey` 与本地版本快照逐字一致、本地验签通过，
   才把证据行 PENDING→EVIDENCED 并把病历推进为 EVIDENCED；回读不一致只告警保持 PENDING，不重发。

## 对账状态机（摘要）

- PENDING → 查 `pending_tx_hash` 回执：status `0x0` → 回读核对 → EVIDENCED；非 0 → FAILED、`retryable=false`、`failCode=RECEIPT_REVERT`、永不自动重发；
  status 为空 → 继续观察。
- 查不到回执：未满确认宽限期（`meditrust.evidence.reconcile.grace-seconds`，默认 60 秒，从 `first_sent_at` 起算）只观察。
- 超过宽限期且无回执：自动重试次数（`retry_count`，上限 `...max-auto-retries`，默认 3）未达上限时，按 `next_retry_at` 退避到点后重发；
  退避从 `...retry-base-seconds`（默认 60 秒）开始每次翻倍，封顶 `...retry-max-backoff-minutes`（默认 30 分钟）。
  达到上限仍无回执 → FAILED、`retryable=false`、`failCode=MAX_RETRY_EXCEEDED` 转人工。
- 多实例：`EvidenceReconciliationTask` 每轮先抢 Redis 批次锁 `meditrust:evidence:reconcile:batch`（SET NX + 有限 TTL），
  每条再用与手工存证相同格式的 per-row 锁 `meditrust:evidence:lock:g{gid}:r{recordId}:v{versionNo}:h{hash}`；锁拿不到直接跳过，Redis 不可用失败关闭不写链。
- 历史已确认的真实回执保护：`MedicalRecordEvidenceMapper.xml` 的 `updateEvidence` 对 `tx_hash/block_number/contract_address/evidence_time` 使用
  `CASE WHEN status='EVIDENCED' AND tx_hash LIKE '0x%' AND ... THEN 旧值 ELSE 新值 END`，任何后续失败/重试/过期租约/重签更新都不会清空已确认回执（seed 占位 marker 不在此保护内）。

## 验证

- 自动化测试见 `HRIP_Backend_match/ruoyi-system/src/test/java/com/ruoyi/system/service/impl/Issue126ReconcileSqlTest.java`：
  「首次发送超时但链上实际成功」→首次 PENDING，对账后 EVIDENCED 且 store 调用数不增；revert 回执→FAILED/retryable=false 无重发；
  宽限期内不重发、超宽限后退避递增、最多 3 次后 `MAX_RETRY_EXCEEDED`；多实例并发抢批次锁只有一个执行者；失败尝试不清空已确认 tx_hash；
  `pending_tx_hash` 转正与预算哈希一致（`Issue126TrackedHashTest`）。
- 测试环境未连接真实 FISCO 节点：预签名哈希口径以 SDK 2.9.1 源码 + 本地真实 ECDSA 签名的确定性验证为准；事件回扫用网关单测/内存链验证。
