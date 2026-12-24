import type { MedicalVerifyResult } from "../api/medical";

export type VerificationOutcome = "TRUSTED" | "MISMATCH" | "CHAIN_UNAVAILABLE" | "REQUEST_FAILED";
export type VerificationTone = "success" | "error" | "warning" | "info";

export interface VerificationPresentation {
  outcome: VerificationOutcome;
  tone: VerificationTone;
  title: string;
  summary: string;
}

/** User-facing explanation for every reason code emitted by StrictEvidenceVerifier. */
export const VERIFICATION_REASON_TEXT: Record<string, string> = {
  VERSION_HASH_MISSING: "病历版本缺少存证哈希",
  SNAPSHOT_MISSING: "病历版本缺少可重算的规范快照",
  SNAPSHOT_INVALID: "病历规范快照无法解析，不能重算哈希",
  VERSION_HASH_MISMATCH: "重算的规范哈希与病历版本存证哈希不一致",
  RECORD_HASH_UNAVAILABLE: "当前病历无法生成规范哈希",
  RECORD_CONTENT_MISMATCH: "当前病历内容与存证版本不一致",
  RECORD_HASH_MISSING: "病历记录缺少存证哈希",
  RECORD_HASH_MISMATCH: "病历记录的存证哈希与版本不一致",
  EVIDENCE_HASH_MISSING: "存证记录缺少存证哈希",
  EVIDENCE_HASH_MISMATCH: "存证记录的存证哈希与版本不一致",
  SIGNER_PUBKEY_MISSING: "病历版本未固化医生签名公钥",
  SIGNATURE_MISSING: "病历缺少医生签名",
  SIGNATURE_MESSAGE_UNAVAILABLE: "缺少可验签的病历规范哈希",
  SIGNATURE_CONFLICT: "病历版本与存证记录中的医生签名不一致",
  SIGNATURE_INVALID: "医生签名无法通过病历版本固化的公钥验证",
  CHAIN_ANCHOR_MISSING: "存证记录未归属到已登记的机构存证合约",
  CHAIN_EVIDENCE_NOT_FOUND: "在对应机构的存证合约中未找到该病历版本的存证",
  CHAIN_HASH_EMPTY: "链上存证哈希为空",
  CHAIN_HASH_MISMATCH: "链上存证哈希与本地版本不一致",
  CHAIN_SIGNATURE_EMPTY: "链上医生签名为空",
  CHAIN_SIGNATURE_MISMATCH: "链上医生签名与本地不一致",
  CHAIN_PUBKEY_EMPTY: "链上存证公钥为空",
  CHAIN_PUBKEY_MISMATCH: "链上存证公钥与病历版本固化公钥不一致",
  TX_HASH_MISSING: "存证记录缺少交易哈希",
  TX_HASH_INVALID: "交易哈希格式无效（应为 0x 开头的 64 位十六进制）",
  TX_RECEIPT_MISSING: "链上节点未返回该交易的回执",
  TX_RECEIPT_STATUS_MISSING: "交易回执缺少执行状态",
  TX_RECEIPT_STATUS_INVALID: "交易回执执行状态格式无效",
  TX_RECEIPT_FAILED: "交易回执显示链上执行失败",
  TX_RECEIPT_TO_MISMATCH: "交易回执的接收合约与机构存证合约不一致",
  TX_RECEIPT_BLOCK_MISMATCH: "交易回执的区块高度与存证记录不一致",
  CHAIN_UNAVAILABLE: "无法连接链上节点、节点超时或返回异常",
};

export function verificationReasonLines(result: MedicalVerifyResult | null | undefined) {
  const seen = new Set<string>();
  const lines: Array<{ code: string; text: string }> = [];
  for (const raw of Array.isArray(result?.reasonCodes) ? result.reasonCodes : []) {
    if (typeof raw !== "string") continue;
    const code = raw.trim();
    if (!code || seen.has(code)) continue;
    seen.add(code);
    lines.push({ code, text: VERIFICATION_REASON_TEXT[code] || `未识别的校验原因（${code}）` });
  }
  return lines;
}

/**
 * The backend status is authoritative; the boolean checks are a second, fail-closed guard.
 * A non-200 response is an incomplete request (for example 403), never a verdict about the record.
 */
export function resolveVerificationPresentation(result: MedicalVerifyResult | null | undefined): VerificationPresentation {
  if (!result) {
    return { outcome: "REQUEST_FAILED", tone: "info", title: "无法完成验真", summary: "尚未取得验真结果，本次未执行可信性判断，请稍后重试。" };
  }
  if (typeof result.code === "number" && result.code !== 200) {
    const summary = result.msg?.trim() || "验真服务返回异常，本次未完成可信性判断，请稍后重试。";
    return { outcome: "REQUEST_FAILED", tone: "info", title: "无法完成验真", summary };
  }
  const reasons = verificationReasonLines(result);
  const allChecksPassed =
    result.trusted === true &&
    result.hashMatch === true &&
    result.signatureValid === true &&
    result.chainReceipt === true &&
    result.pubKeyChainMatch === true &&
    result.txReceiptVerified === true &&
    !result.chainError &&
    reasons.length === 0;
  const declaredStatus = result.verificationStatus;
  if (declaredStatus === "TRUSTED" && allChecksPassed) {
    return {
      outcome: "TRUSTED",
      tone: "success",
      title: "三项校验全部通过，病历可信",
      summary: "规范哈希、医生签名、链上存证公钥以及交易回执均一致。",
    };
  }
  if ((declaredStatus === "CHAIN_UNAVAILABLE" || (!declaredStatus && result.chainError)) && result.trusted !== true) {
    return {
      outcome: "CHAIN_UNAVAILABLE",
      tone: "warning",
      title: "链上服务暂不可用，验真未完成",
      summary: "本次无法完成链上核验，不代表病历被篡改，请稍后重试。",
    };
  }
  return {
    outcome: "MISMATCH",
    tone: "error",
    title: "校验未通过，存在明确不一致或无效的校验项",
    summary: "请勿直接采信该病历，请联系机构核查并核对下列原因。",
  };
}
