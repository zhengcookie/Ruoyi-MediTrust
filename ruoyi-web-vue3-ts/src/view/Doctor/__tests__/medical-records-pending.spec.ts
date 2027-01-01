import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { createApp, nextTick, type App as VueApp } from "vue";
import ElementPlus from "element-plus";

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
}));

vi.mock("@/api/medical", () => api);

import MedicalRecords from "../MedicalRecords.vue";

const actionableRecord = {
  recordId: 11,
  patientName: "测试患者",
  doctorName: "测试医生",
  hospitalName: "示例医院",
  department: "呼吸内科",
  status: "SIGNED",
  versionNo: 1,
  evidenceStatus: null,
  canEdit: false,
  canSign: true,
  canEvidence: true,
  createTime: 1790000000000,
};

function deferred<T>() {
  let resolve!: (value: T) => void;
  let reject!: (reason?: unknown) => void;
  const promise = new Promise<T>((res, rej) => { resolve = res; reject = rej; });
  return { promise, resolve, reject };
}

async function settle() {
  await Promise.resolve();
  await nextTick();
  await new Promise((resolve) => setTimeout(resolve, 0));
  await nextTick();
}

function buttonNamed(root: ParentNode, label: RegExp) {
  const button = Array.from(root.querySelectorAll("button")).find((item) => label.test(item.textContent?.trim() || ""));
  if (!(button instanceof HTMLButtonElement)) throw new Error(`找不到按钮：${label}`);
  return button;
}

describe("#125 签署/存证按钮请求期间防连点", () => {
  let mounted: VueApp | undefined;

  beforeEach(() => {
    localStorage.clear();
    vi.stubGlobal("ResizeObserver", class { observe = vi.fn(); unobserve = vi.fn(); disconnect = vi.fn(); });
    for (const fn of Object.values(api)) fn.mockReset();
    api.getMedicalRecordList.mockResolvedValue([{ ...actionableRecord }]);
    api.getMedicalRecordByIdentityNumber.mockResolvedValue({ ...actionableRecord });
    api.getDiagnosisDictionary.mockResolvedValue([]);
    api.getAppointmentsList.mockResolvedValue([]);
  });

  afterEach(() => {
    vi.useRealTimers();
    mounted?.unmount();
    mounted = undefined;
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
    document.body.innerHTML = "";
    document.body.removeAttribute("style");
    localStorage.clear();
  });

  async function mountRecords() {
    const host = document.createElement("div");
    document.body.appendChild(host);
    mounted = createApp(MedicalRecords);
    mounted.use(ElementPlus);
    mounted.mount(host);
    await settle();
    return host;
  }

  it("签署点击后立即禁用并显示 loading，连点只发一次请求，响应后恢复", async () => {
    const pending = deferred<any>();
    api.signMedicalRecord.mockReturnValue(pending.promise);
    const host = await mountRecords();
    const button = buttonNamed(host, /^签署$/);
    button.click();
    await nextTick();
    expect(button.disabled).toBe(true);
    expect(button.classList.contains("is-loading")).toBe(true);
    expect(button.querySelector(".el-icon.is-loading, .is-loading")).not.toBeNull();
    button.click();
    await nextTick();
    expect(api.signMedicalRecord).toHaveBeenCalledExactlyOnceWith(11);
    pending.resolve({ code: 200, msg: "签署成功" });
    await settle();
    const refreshed = buttonNamed(host, /^签署$/);
    expect(refreshed.disabled).toBe(false);
    expect(refreshed.classList.contains("is-loading")).toBe(false);
  });

  it("签署请求失败后按钮恢复可用，可再次发起请求", async () => {
    const pending = deferred<any>();
    api.signMedicalRecord.mockReturnValueOnce(pending.promise).mockReturnValueOnce(Promise.resolve({ code: 200, msg: "签署成功" }));
    const host = await mountRecords();
    const button = buttonNamed(host, /^签署$/);
    button.click();
    await nextTick();
    pending.reject(new Error("网络失败"));
    await settle();
    expect(button.disabled).toBe(false);
    expect(button.classList.contains("is-loading")).toBe(false);
    button.click();
    await settle();
    expect(api.signMedicalRecord).toHaveBeenCalledTimes(2);
  });

  it("存证需先确认：确认框展示期间禁用且连点只弹一个确认框；确认后立即 loading 且只发一次，取消不发请求", async () => {
    const host = await mountRecords();
    const button = buttonNamed(host, /^上链存证$/);
    button.click();
    button.click();
    await settle();
    await settle();
    expect(button.disabled).toBe(true);
    const confirmButtons = Array.from(document.body.querySelectorAll(".el-message-box button"));
    expect(confirmButtons.filter((b) => b.textContent?.trim() === "我已知悉，继续存证")).toHaveLength(1);
    expect(api.evidenceMedicalRecord).not.toHaveBeenCalled();
    const confirm = confirmButtons.find((b) => b.textContent?.trim() === "我已知悉，继续存证") as HTMLButtonElement;
    const pending = deferred<any>();
    api.evidenceMedicalRecord.mockReturnValue(pending.promise);
    confirm.click();
    await nextTick();
    await nextTick();
    expect(api.evidenceMedicalRecord).toHaveBeenCalledExactlyOnceWith(11);
    expect(button.disabled).toBe(true);
    expect(button.classList.contains("is-loading")).toBe(true);
    button.click();
    await nextTick();
    expect(api.evidenceMedicalRecord).toHaveBeenCalledExactlyOnceWith(11);
    pending.resolve({ code: 200, msg: "病历已上链存证" });
    await settle();
    expect(button.disabled).toBe(false);
    expect(button.classList.contains("is-loading")).toBe(false);
  });

  it("存证确认框取消时不发送请求并恢复按钮", async () => {
    const host = await mountRecords();
    const button = buttonNamed(host, /^上链存证$/);
    button.click();
    await settle();
    const cancel = Array.from(document.body.querySelectorAll(".el-message-box button")).find((b) => b.textContent?.trim() === "取消") as HTMLButtonElement;
    cancel.click();
    await settle();
    expect(api.evidenceMedicalRecord).not.toHaveBeenCalled();
    expect(button.disabled).toBe(false);
  });

  it("签署请求超时后按钮恢复可用", async () => {
    const pending = deferred<any>();
    api.signMedicalRecord.mockReturnValue(pending.promise);
    const host = await mountRecords();
    vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout"] });
    const button = buttonNamed(host, /^签署$/);
    button.click();
    await nextTick();
    expect(button.disabled).toBe(true);
    await vi.advanceTimersByTimeAsync(30000);
    await nextTick();
    expect(button.disabled).toBe(false);
    expect(button.classList.contains("is-loading")).toBe(false);
  });

  it("存证请求超时后按钮恢复可用", async () => {
    const pending = deferred<any>();
    api.evidenceMedicalRecord.mockReturnValue(pending.promise);
    const host = await mountRecords();
    const button = buttonNamed(host, /^上链存证$/);
    button.click();
    await settle();
    vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout"] });
    const confirm = Array.from(document.body.querySelectorAll(".el-message-box button")).find((b) => b.textContent?.trim() === "我已知悉，继续存证") as HTMLButtonElement;
    confirm.click();
    await nextTick();
    await nextTick();
    expect(api.evidenceMedicalRecord).toHaveBeenCalledExactlyOnceWith(11);
    expect(button.disabled).toBe(true);
    await vi.advanceTimersByTimeAsync(30000);
    await nextTick();
    expect(button.disabled).toBe(false);
    expect(button.classList.contains("is-loading")).toBe(false);
  });
});
