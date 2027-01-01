import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { createApp, defineComponent, h, nextTick, type App as VueApp } from "vue";
import ElementPlus from "element-plus";
import type { MedicalVerifyResult } from "../../api/medical";

const api = vi.hoisted(() => ({
  getMedicalRecordByIdentityNumber: vi.fn(),
  getMedicalRecordList: vi.fn(),
  completeMedicalRecord: vi.fn(),
  createMedicalRecord: vi.fn(),
  updateMedicalRecord: vi.fn(),
  deleteMedicalRecord: vi.fn(),
  getAllPatientsName: vi.fn(),
  getAppointmentsList: vi.fn(),
  signMedicalRecord: vi.fn(),
  evidenceMedicalRecord: vi.fn(),
  verifyMedicalRecord: vi.fn(),
  getDiagnosisDictionary: vi.fn(),
  getAllDoctorsName: vi.fn(),
  getMedicalRecordAuthorizations: vi.fn(),
  authorizeMedicalRecord: vi.fn(),
  revokeMedicalRecordAuthorization: vi.fn(),
  getMyAuditLogs: vi.fn(),
}));
vi.mock("@/api/medical", () => api);

import MedicalVerifyDialog from "../MedicalVerifyDialog.vue";
import DoctorRecords from "../../view/Doctor/MedicalRecords.vue";
import PatientMedical from "../../view/Patient/MyMedical.vue";
import { VERIFICATION_REASON_TEXT } from "../../utils/evidenceVerification";

const TX_HASH = `0x${"a".repeat(64)}`;
const ANCHOR = "0x1111111111111111111111111111111111111111";
const record = {
  recordId: 123,
  appointmentId: 21,
  patientId: 31,
  doctorId: 41,
  patientName: "测试患者",
  doctorName: "测试医生",
  hospitalName: "示例医院",
  department: "呼吸内科",
  registrationInfo: "复诊",
  pastMedicalHistory: "既往体健",
  currentMedicalHistory: "咳嗽三天",
  diagnoses: [{ diagnosisName: "急性上呼吸道感染", diagnosisCode: "J06.9", primary: true }],
  templateVersion: "outpatient-v1",
  canonicalVersion: 2,
  status: "EVIDENCED",
  evidenceStatus: "EVIDENCED",
  versionNo: 1,
  isFilled: true,
  createTime: 1790000000000,
};

const trusted: MedicalVerifyResult = {
  code: 200,
  recordId: 123,
  versionNo: 1,
  canonicalVersion: 2,
  templateVersion: "outpatient-v1",
  trusted: true,
  hashMatch: true,
  signatureValid: true,
  chainReceipt: true,
  pubKeyChainMatch: true,
  txReceiptVerified: true,
  verificationStatus: "TRUSTED",
  reasonCodes: [],
  contentHash: `0x${"b".repeat(64)}`,
  recomputedHash: `0x${"b".repeat(64)}`,
  txHash: TX_HASH,
  blockNumber: "42",
  contractAddress: ANCHOR,
  anchorContractAddress: ANCHOR,
  groupId: 1,
};
const mismatch: MedicalVerifyResult = {
  ...trusted,
  trusted: false,
  hashMatch: false,
  verificationStatus: "MISMATCH",
  reasonCodes: ["VERSION_HASH_MISMATCH", "TX_RECEIPT_BLOCK_MISMATCH"],
};
const unavailable: MedicalVerifyResult = {
  ...trusted,
  trusted: false,
  chainReceipt: false,
  pubKeyChainMatch: false,
  txReceiptVerified: false,
  verificationStatus: "CHAIN_UNAVAILABLE",
  reasonCodes: ["CHAIN_UNAVAILABLE"],
  chainError: "connect timed out",
};

async function settle() {
  await Promise.resolve();
  await nextTick();
  await new Promise((resolve) => setTimeout(resolve, 0));
  await nextTick();
}

async function waitForOutcome() {
  await vi.waitFor(() => {
    expect(document.body.querySelector(".verification-outcome")).toBeTruthy();
  }, { timeout: 3000 });
  await settle();
}

function clickButtonNamed(label: string) {
  const button = Array.from(document.body.querySelectorAll("button")).find((item) => item.textContent?.trim() === label);
  if (!(button instanceof HTMLButtonElement)) throw new Error(`找不到按钮：${label}`);
  button.click();
}

describe("医生端与患者端共用验真弹窗的实际页面行为", () => {
  let mounted: VueApp | undefined;
  let host: HTMLDivElement | undefined;

  beforeEach(() => {
    localStorage.clear();
    localStorage.setItem("name", "测试医生");
    vi.stubGlobal("ResizeObserver", class { observe = vi.fn(); unobserve = vi.fn(); disconnect = vi.fn(); });
    for (const fn of Object.values(api)) fn.mockReset();
    api.getMedicalRecordList.mockResolvedValue([record]);
    api.getMedicalRecordByIdentityNumber.mockResolvedValue({ ...record });
    api.getDiagnosisDictionary.mockResolvedValue([]);
    api.getAppointmentsList.mockResolvedValue([]);
    api.getMyAuditLogs.mockResolvedValue({ rows: [], total: 0 });
    api.getMedicalRecordAuthorizations.mockResolvedValue([]);
    api.getAllDoctorsName.mockResolvedValue([]);
    vi.spyOn(console, "log").mockImplementation(vi.fn());
  });

  afterEach(() => {
    mounted?.unmount();
    mounted = undefined;
    host = undefined;
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
    document.body.innerHTML = "";
    document.body.removeAttribute("style");
    localStorage.clear();
  });

  async function mountPage(component: Parameters<typeof createApp>[0], result: MedicalVerifyResult) {
    api.verifyMedicalRecord.mockResolvedValue(result);
    host = document.createElement("div");
    document.body.appendChild(host);
    mounted = createApp(component);
    mounted.use(ElementPlus);
    mounted.mount(host);
    await settle();
    clickButtonNamed("验真");
    await waitForOutcome();
    expect(api.verifyMedicalRecord).toHaveBeenCalledExactlyOnceWith(123);
  }

  const roles = [
    { label: "医生端", component: DoctorRecords },
    { label: "患者端", component: PatientMedical },
  ];

  for (const role of roles) {
    describe(role.label, () => {
      it("全量校验一致时显示绿色可信结论和全部独立检查", async () => {
        await mountPage(role.component, trusted);
        const root = document.body;
        const alert = root.querySelector(".verification-outcome");
        expect(alert?.classList.contains("el-alert--success")).toBe(true);
        expect(alert?.textContent).toContain("三项校验全部通过，病历可信");
        expect(root.textContent).toContain("规范哈希、医生签名、链上存证公钥以及交易回执均一致");
        for (const label of ["哈希一致", "签名有效", "链上存证", "链上公钥一致", "交易回执"]) {
          expect(root.textContent).toContain(label);
        }
        expect(root.querySelectorAll(".el-descriptions .el-tag--success").length).toBeGreaterThanOrEqual(5);
        expect(root.textContent).toContain(TX_HASH);
        expect(root.textContent).toContain(ANCHOR);
      });

      it("确定不一致时显示红色校验未通过结论与逐项机器码解释", async () => {
        await mountPage(role.component, mismatch);
        const root = document.body;
        const alert = root.querySelector(".verification-outcome");
        expect(alert?.classList.contains("el-alert--error")).toBe(true);
        expect(alert?.textContent).toContain("校验未通过，存在明确不一致或无效的校验项");
        expect(root.textContent).not.toContain("病历可信");
        expect(root.textContent).not.toContain("链上服务暂不可用，验真未完成");
        expect(root.textContent).toContain("未通过原因");
        expect(root.textContent).toContain("VERSION_HASH_MISMATCH");
        expect(root.textContent).toContain(VERIFICATION_REASON_TEXT.VERSION_HASH_MISMATCH);
        expect(root.textContent).toContain("TX_RECEIPT_BLOCK_MISMATCH");
        expect(root.textContent).toContain(VERIFICATION_REASON_TEXT.TX_RECEIPT_BLOCK_MISMATCH);
        expect(root.textContent).toContain(TX_HASH);
        expect(root.textContent).toContain(ANCHOR);
      });

      it("链节点超时时显示黄色未完成结论，保留错误详情且不指称篡改", async () => {
        await mountPage(role.component, unavailable);
        const root = document.body;
        const alert = root.querySelector(".verification-outcome");
        expect(alert?.classList.contains("el-alert--warning")).toBe(true);
        expect(alert?.textContent).toContain("链上服务暂不可用，验真未完成");
        expect(root.textContent).toContain("不代表病历被篡改");
        expect(root.textContent).toContain("未完成原因");
        expect(root.textContent).toContain("CHAIN_UNAVAILABLE");
        expect(root.textContent).toContain(VERIFICATION_REASON_TEXT.CHAIN_UNAVAILABLE);
        expect(root.textContent).toContain("链上节点错误详情：connect timed out");
        expect(root.textContent).not.toContain("病历可信");
        expect(root.textContent).not.toContain("校验未通过");
        expect(root.querySelector(".verification-outcome.el-alert--error")).toBeNull();
        const warningTags = Array.from(root.querySelectorAll(".el-descriptions .el-tag--warning"));
        expect(warningTags.map((tag) => tag.textContent?.trim())).toEqual(["不可用", "不可用", "不可用"]);
      });
    });
  }

  it("确定不一致与节点超时并存时，已知不一致仍标不通过，未完成的回执才标不可用", async () => {
    const mixed: MedicalVerifyResult = {
      ...trusted,
      trusted: false,
      chainReceipt: false,
      txReceiptVerified: false,
      verificationStatus: "MISMATCH",
      reasonCodes: ["CHAIN_HASH_MISMATCH", "CHAIN_UNAVAILABLE"],
      chainError: "connect timed out",
    };
    host = document.createElement("div");
    document.body.appendChild(host);
    mounted = createApp(defineComponent({
      setup() {
        return () => h(MedicalVerifyDialog, {
          modelValue: true,
          verifyResult: mixed,
          "onUpdate:modelValue": () => undefined,
        });
      },
    }));
    mounted.use(ElementPlus);
    mounted.mount(host);
    await waitForOutcome();
    const root = document.body;
    expect(root.querySelector(".verification-outcome.el-alert--error")).toBeTruthy();
    expect(root.querySelector(".verification-outcome.el-alert--warning")).toBeNull();
    const rows = Array.from(root.querySelectorAll(".el-descriptions__cell.el-descriptions__content"));
    const rowLabel = (label: string) => rows.find((row) => row.previousElementSibling?.textContent?.trim() === label);
    expect(rowLabel("链上存证")?.querySelector(".el-tag--danger")?.textContent).toBe("不通过");
    expect(rowLabel("链上公钥一致")?.querySelector(".el-tag--success")?.textContent).toBe("通过");
    expect(rowLabel("交易回执")?.querySelector(".el-tag--warning")?.textContent).toBe("不可用");
    expect(root.textContent).toContain("CHAIN_HASH_MISMATCH");
    expect(root.textContent).toContain("CHAIN_UNAVAILABLE");
    expect(root.textContent).toContain("未通过原因");
  });

  it("403 权限拒绝只显示请求未完成，不生成任何不通过或篡改判断", async () => {
    host = document.createElement("div");
    document.body.appendChild(host);
    mounted = createApp(defineComponent({
      setup() {
        return () => h(MedicalVerifyDialog, {
          modelValue: true,
          verifyResult: { code: 403, msg: "无权限查看该病历验真结果" },
          "onUpdate:modelValue": () => undefined,
        });
      },
    }));
    mounted.use(ElementPlus);
    mounted.mount(host);
    await waitForOutcome();
    const root = document.body;
    expect(root.querySelector(".verification-outcome.el-alert--info")).toBeTruthy();
    expect(root.textContent).toContain("无法完成验真");
    expect(root.textContent).toContain("无权限查看该病历验真结果");
    expect(root.textContent).not.toContain("校验未通过");
    expect(root.textContent).not.toContain("不通过");
    expect(root.textContent).not.toContain("病历可信");
    expect(root.querySelector(".verification-reasons")).toBeNull();
  });
});
