import { afterEach, describe, expect, it, vi } from "vitest";
import { createApp, nextTick } from "vue";
import { createMemoryHistory, createRouter } from "vue-router";
import ElementPlus, { ElMessageBox } from "element-plus";

const api = vi.hoisted(() => ({
  getEvidenceHealth: vi.fn(),
  backfillEvidenceReceipt: vi.fn(),
}));

vi.mock("@/api/medical", () => api);

import EvidenceHealth from "../EvidenceHealth.vue";

const settle = async () => {
  await nextTick();
  await new Promise((resolve) => setTimeout(resolve, 20));
  await nextTick();
};

const mountedApps: Array<{ app: ReturnType<typeof createApp>; host: HTMLElement }> = [];

async function mountView() {
  api.getEvidenceHealth.mockReset();
  api.backfillEvidenceReceipt.mockReset();
  api.getEvidenceHealth.mockImplementation(({ category }: { category: string }) =>
    Promise.resolve({
      code: 200,
      summary: { HEALTHY: 3, MISSING_RECEIPT_ONLY: 1, ANCHOR_INVALID: 2, totalEvidenced: 6 },
      total: category === "MISSING_RECEIPT_ONLY" ? 1 : 0,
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
