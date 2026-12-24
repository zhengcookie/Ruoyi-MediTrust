import { describe, expect, it } from "vitest";
import type { MedicalVerifyResult } from "../../api/medical";
import {
  VERIFICATION_REASON_TEXT,
  resolveVerificationPresentation,
  verificationReasonLines,
} from "../evidenceVerification";

const trusted: MedicalVerifyResult = {
  code: 200,
  trusted: true,
  hashMatch: true,
  signatureValid: true,
  chainReceipt: true,
  pubKeyChainMatch: true,
  txReceiptVerified: true,
  verificationStatus: "TRUSTED",
  reasonCodes: [],
};

describe("病历验真结果展示", () => {
  it("只有全部独立校验通过时才显示绿色的可信结论", () => {
    const view = resolveVerificationPresentation(trusted);
    expect(view).toMatchObject({ outcome: "TRUSTED", tone: "success" });
    expect(view.title).toContain("病历可信");
    expect(view.summary).toContain("交易回执");
  });

  it("明确不一致显示红色受质疑结论，不沿用链上异常文案", () => {
    const view = resolveVerificationPresentation({
      ...trusted,
      trusted: false,
      hashMatch: false,
      verificationStatus: "MISMATCH",
      reasonCodes: ["VERSION_HASH_MISMATCH", "EVIDENCE_HASH_MISMATCH"],
    });
    expect(view).toMatchObject({ outcome: "MISMATCH", tone: "error" });
    expect(view.title).toContain("校验未通过");
    expect(view.title).not.toContain("病历可信");
    expect(view.summary).not.toContain("暂不可用");
    expect(verificationReasonLines({ verificationStatus: "MISMATCH", reasonCodes: ["VERSION_HASH_MISMATCH"] })).toEqual([
      { code: "VERSION_HASH_MISMATCH", text: VERIFICATION_REASON_TEXT.VERSION_HASH_MISMATCH },
    ]);
  });

  it("网络或节点异常显示黄色未完成结论，明确不代表病历被篡改", () => {
    const view = resolveVerificationPresentation({
      ...trusted,
      trusted: false,
      chainReceipt: false,
      pubKeyChainMatch: false,
      txReceiptVerified: false,
      verificationStatus: "CHAIN_UNAVAILABLE",
      reasonCodes: ["CHAIN_UNAVAILABLE"],
      chainError: "connect timed out",
    });
    expect(view).toMatchObject({ outcome: "CHAIN_UNAVAILABLE", tone: "warning" });
    expect(view.title).toContain("验真未完成");
    expect(view.summary).toContain("不代表病历被篡改");
    expect(view.title).not.toContain("病历可信");
    expect(verificationReasonLines({ reasonCodes: ["CHAIN_UNAVAILABLE"] })).toEqual([
      { code: "CHAIN_UNAVAILABLE", text: VERIFICATION_REASON_TEXT.CHAIN_UNAVAILABLE },
    ]);
  });

  it("后端声明可信但布尔检查不全时失败关闭，不把它展示为可信", () => {
    const view = resolveVerificationPresentation({ ...trusted, txReceiptVerified: false });
    expect(view.outcome).toBe("MISMATCH");
    expect(view.tone).toBe("error");
    expect(view.title).not.toContain("病历可信");
  });

  it("明确不匹配同时遭遇链异常时仍展示红色不匹配，而不是仅显示链不可用", () => {
    const view = resolveVerificationPresentation({
      ...trusted,
      trusted: false,
      hashMatch: false,
      verificationStatus: "MISMATCH",
      reasonCodes: ["VERSION_HASH_MISMATCH", "CHAIN_UNAVAILABLE"],
      chainError: "connect timed out",
    });
    expect(view).toMatchObject({ outcome: "MISMATCH", tone: "error" });
  });

  it("403 权限拒绝是请求未完成，不是篡改或任何三种验真结论", () => {
    const view = resolveVerificationPresentation({ code: 403, msg: "无权限查看该病历验真结果" });
    expect(view).toMatchObject({ outcome: "REQUEST_FAILED", tone: "info" });
    expect(view.title).toContain("无法完成验真");
    expect(view.summary).toContain("无权限查看该病历验真结果");
    expect(view.title).not.toContain("校验未通过");
  });

  it("未知原因保留机器码，缺失原因列表按空处理，重复原因去重", () => {
    expect(VERIFICATION_REASON_TEXT.CHAIN_SIGNATURE_EMPTY).toContain("签名为空");
    expect(verificationReasonLines({ reasonCodes: ["FUTURE_REASON", "FUTURE_REASON", ""] })).toEqual([
      { code: "FUTURE_REASON", text: "未识别的校验原因（FUTURE_REASON）" },
    ]);
    expect(verificationReasonLines(trusted)).toEqual([]);
  });
});
