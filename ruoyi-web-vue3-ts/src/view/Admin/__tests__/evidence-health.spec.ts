import { afterEach, describe, expect, it, vi } from "vitest";
import { createApp, nextTick } from "vue";
import { createMemoryHistory, createRouter } from "vue-router";
import ElementPlus, { ElMessageBox } from "element-plus";

const api = vi.hoisted(() => ({
  getEvidenceHealth: vi.fn(),
  backfillEvidenceReceipt: vi.fn(),
  getContractRegistryList: vi.fn(),
  getActiveWriteContract: vi.fn(),
  switchContractWriteTarget: vi.fn(),
  rollbackContractWriteToV1: vi.fn(),
  reanchorEvidence: vi.fn(),
}));

vi.mock("@/api/medical", () => api);

import EvidenceHealth from "../EvidenceHealth.vue";

const settle = async () => {
  await nextTick();
  await new Promise((resolve) => setTimeout(resolve, 20));
  await nextTick();
};

const mountedApps: Array<{ app: ReturnType<typeof createApp>; host: HTMLElement }> = [];

let currentWriteVersion = "V1";
const registryContracts = [
  { id: 1, contractName: "MedicalEvidenceV1", contractVersion: "V1", contractAddress: "0xV1ADDR", role: "ACTIVE_WRITE" },
  { id: 2, contractName: "MedicalEvidenceV2", contractVersion: "V2", contractAddress: "0xV2ADDR", role: "READ_ONLY" },
];

async function mountView(anchorInvalidRows: unknown[] = []) {
  api.getEvidenceHealth.mockReset();
  api.backfillEvidenceReceipt.mockReset();
  api.getContractRegistryList.mockReset();
  api.getActiveWriteContract.mockReset();
  api.switchContractWriteTarget.mockReset();
  api.rollbackContractWriteToV1.mockReset();
  api.reanchorEvidence.mockReset();
  currentWriteVersion = "V1";
  registryContracts[0].role = "ACTIVE_WRITE";
  registryContracts[1].role = "READ_ONLY";

  api.getContractRegistryList.mockImplementation(() =>
    Promise.resolve({
      code: 200,
      contracts: registryContracts.map((c) => ({
        ...c,
        role: c.contractVersion === currentWriteVersion ? "ACTIVE_WRITE" : "READ_ONLY",
      })),
    })
  );
  api.getActiveWriteContract.mockImplementation(() =>
    Promise.resolve({
      code: 200,
      groupId: 1,
      activeWrite: { ...registryContracts.find((c) => c.contractVersion === currentWriteVersion), role: "ACTIVE_WRITE" },
    })
  );
  api.reanchorEvidence.mockResolvedValue({ code: 200, msg: "重锚定成功", reanchored: true, trusted: true });
  api.getEvidenceHealth.mockImplementation(({ category }: { category: string }) =>
    Promise.resolve({
      code: 200,
      summary: { HEALTHY: 3, MISSING_RECEIPT_ONLY: 1, ANCHOR_INVALID: 2, totalEvidenced: 6 },
      total:
        category === "MISSING_RECEIPT_ONLY"
          ? 1
          : category === "ANCHOR_INVALID"
            ? anchorInvalidRows.length
            : 0,
      pageNum: 1,
      pageSize: 20,
      rows:
        category === "MISSING_RECEIPT_ONLY"
          ? [
              {
                evidenceId: 42,
                id: 42,
                recordId: 7,
                versionNo: 1,
                category: "MISSING_RECEIPT_ONLY",
                repairable: true,
                anchorContractAddress: "0x1111111111111111111111111111111111111111",
                txHash: undefined,
                reasonCodes: ["TX_HASH_MISSING"],
              },
            ]
          : category === "ANCHOR_INVALID"
            ? anchorInvalidRows
            : [],
    })
  );

  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: "/:pathMatch(.*)*", component: EvidenceHealth }],
  });
  await router.push("/admin/history-health");
  await router.isReady();

  const host = document.createElement("div");
  document.body.appendChild(host);
  const app = createApp(EvidenceHealth);
  app.use(router);
  app.use(ElementPlus);
  app.mount(host);
  mountedApps.push({ app, host });
  await settle();
  return host;
}

afterEach(() => {
  vi.restoreAllMocks();
  while (mountedApps.length) {
    const entry = mountedApps.pop()!;
    entry.app.unmount();
    entry.host.remove();
  }
});

describe("#127 T09 历史已存证三摞体检页面", () => {
  it("展示三摞统计与仅缺回执明细，点击补登经二次确认后调用原交易补登接口", async () => {
    const confirmSpy = vi.spyOn(ElMessageBox, "confirm").mockResolvedValue("confirm" as never);
    api.backfillEvidenceReceipt.mockResolvedValue({ code: 200, msg: "已补登链上原始交易哈希与区块高度（未发送新交易）", repaired: true });

    const host = await mountView();
    expect(api.getEvidenceHealth).toHaveBeenCalledWith(
      expect.objectContaining({ category: "MISSING_RECEIPT_ONLY" })
    );
    expect(host.textContent).toContain("仅缺回执");
    expect(host.textContent).toContain("锚定异常");
    expect(host.textContent).toContain("TX_HASH_MISSING");

    const button = Array.from(host.querySelectorAll("button")).find((b) =>
      b.textContent?.includes("补登原回执")
    );
    expect(button).toBeTruthy();
    button!.click();
    await settle();

    expect(confirmSpy).toHaveBeenCalledTimes(1);
    expect(api.backfillEvidenceReceipt).toHaveBeenCalledWith(42, expect.any(String));
  });

  it("链暂不可达作为独立第四桶展示并支持页签切换查询", async () => {
    const host = await mountView();
    expect(host.textContent).toContain("链暂不可达");
    const tab = Array.from(host.querySelectorAll(".el-tabs__item")).find((el) =>
      el.textContent?.includes("链暂不可达")
    ) as HTMLElement | undefined;
    expect(tab).toBeTruthy();
    tab!.click();
    await settle();
    expect(api.getEvidenceHealth).toHaveBeenCalledWith(
      expect.objectContaining({ category: "CHAIN_UNAVAILABLE" })
    );
  });

  it("非 200 业务码时展示错误提示而不伪造成功", async () => {
    const host = await mountView();
    expect(host.textContent).toContain("TX_HASH_MISSING");
    api.getEvidenceHealth.mockResolvedValueOnce({ code: 500, msg: "体检服务异常" });
    const reload = Array.from(host.querySelectorAll("button")).find((b) => b.textContent?.includes("重新体检"));
    expect(reload).toBeTruthy();
    reload!.click();
    await settle();
    expect(host.textContent).toContain("体检服务异常");
  });
});

describe("#130 合约写入目标切换、回滚与逐条重锚定", () => {
  const anchorRows = [
    {
      evidenceId: 101,
      id: 101,
      recordId: 9,
      versionNo: 1,
      category: "ANCHOR_INVALID",
      repairable: false,
      reanchorable: true,
      localFactsClean: true,
      anchorContractAddress: "0xV1ADDR",
      txHash: "0x" + "a".repeat(64),
      reasonCodes: ["ANCHOR_ON_OTHER_CONTRACT"],
    },
    {
      evidenceId: 102,
      id: 102,
      recordId: 10,
      versionNo: 1,
      category: "ANCHOR_INVALID",
      repairable: false,
      reanchorable: false,
      localFactsClean: false,
      anchorContractAddress: "0xV1ADDR",
      txHash: "0x" + "b".repeat(64),
      reasonCodes: ["SIGNATURE_INVALID"],
    },
  ];

  function findButton(host: HTMLElement, label: string) {
    return Array.from(host.querySelectorAll("button")).find((b) => b.textContent?.includes(label));
  }

  it("切换写入目标到 V2 与一键回滚 V1 都需二次确认，确认后调用接口并刷新", async () => {
    const confirmSpy = vi.spyOn(ElMessageBox, "confirm").mockResolvedValue("confirm" as never);
    const host = await mountView();
    api.switchContractWriteTarget.mockImplementation(() => {
      currentWriteVersion = "V2";
      return Promise.resolve({ code: 200, contractId: 2 });
    });
    api.rollbackContractWriteToV1.mockImplementation(() => {
      currentWriteVersion = "V1";
      return Promise.resolve({ code: 200, contractId: 1, contractVersion: "V1" });
    });
    expect(host.textContent).toContain("当前写入合约");
    expect(host.textContent).toContain("V1");

    const switchBtn = findButton(host, "切换到 V2");
    expect(switchBtn).toBeTruthy();
    switchBtn!.click();
    await settle();
    expect(confirmSpy).toHaveBeenCalledTimes(1);
    expect(api.switchContractWriteTarget).toHaveBeenCalledWith(2);
    expect(host.textContent).toContain("当前写入合约");
    expect(host.textContent).toContain("V2");

    const rollbackBtn = findButton(host, "一键回滚到 V1");
    expect(rollbackBtn).toBeTruthy();
    rollbackBtn!.click();
    await settle();
    expect(confirmSpy).toHaveBeenCalledTimes(2);
    expect(api.rollbackContractWriteToV1).toHaveBeenCalledTimes(1);
  });

  it("取消切换确认时不调用切换接口", async () => {
    vi.spyOn(ElMessageBox, "confirm").mockRejectedValue("cancel");
    const host = await mountView();
    const switchBtn = findButton(host, "切换到 V2");
    expect(switchBtn).toBeTruthy();
    switchBtn!.click();
    await settle();
    expect(api.switchContractWriteTarget).not.toHaveBeenCalled();
  });

  it("ANCHOR_INVALID 行逐条确认后重锚定；签名无效行提示由责任医生重签且不提供重锚定按钮", async () => {
    const confirmSpy = vi.spyOn(ElMessageBox, "confirm").mockResolvedValue("confirm" as never);
    const host = await mountView(anchorRows);
    api.reanchorEvidence.mockResolvedValue({ code: 200, msg: "重锚定成功", reanchored: true, trusted: true });
    const healthCallsBefore = api.getEvidenceHealth.mock.calls.length;
    const tab = Array.from(host.querySelectorAll(".el-tabs__item")).find((el) =>
      el.textContent?.includes("锚定异常")
    ) as HTMLElement | undefined;
    expect(tab).toBeTruthy();
    tab!.click();
    await settle();

    expect(host.textContent).toContain("本地原始签名");
    const buttons = Array.from(host.querySelectorAll("button")).filter((b) =>
      b.textContent?.includes("重锚定到当前写入合约")
    );
    expect(buttons.length).toBe(1);
    buttons[0].click();
    await settle();

    expect(confirmSpy).toHaveBeenCalledTimes(1);
    expect(String(confirmSpy.mock.calls[0][0])).toContain("9");
    expect(api.reanchorEvidence).toHaveBeenCalledWith(101, expect.any(String));
    expect(host.querySelector(".el-alert--error")).toBeNull();
    expect(api.getEvidenceHealth.mock.calls.length).toBeGreaterThan(healthCallsBefore);
  });

  it("重锚定返回非 200（如本地签名污染需重签）时在页面展示错误且不伪造成功", async () => {
    vi.spyOn(ElMessageBox, "confirm").mockResolvedValue("confirm" as never);
    api.reanchorEvidence.mockResolvedValue({
      code: 400,
      msg: "本地原始医生签名缺失或验签失败，请由责任医生重新签署后再存证",
      requireResign: true,
    });

    const host = await mountView([anchorRows[0]]);
    api.reanchorEvidence.mockResolvedValue({
      code: 400,
      msg: "本地原始医生签名缺失或验签失败，请由责任医生重新签署后再存证",
      requireResign: true,
    });
    const tab = Array.from(host.querySelectorAll(".el-tabs__item")).find((el) =>
      el.textContent?.includes("锚定异常")
    ) as HTMLElement | undefined;
    tab!.click();
    await settle();

    const btn = findButton(host, "重锚定到当前写入合约");
    expect(btn).toBeTruthy();
    btn!.click();
    await settle();

    expect(api.reanchorEvidence).toHaveBeenCalledWith(101, expect.any(String));
    expect(host.textContent).toContain("重新签署后再存证");
  });
});
