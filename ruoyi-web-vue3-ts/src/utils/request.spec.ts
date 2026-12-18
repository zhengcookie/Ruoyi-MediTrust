import { describe, it, expect, vi, beforeEach } from "vitest";

const { messageMock, notificationMock } = vi.hoisted(() => ({
  messageMock: vi.fn(),
  notificationMock: { error: vi.fn() },
}));

vi.mock("element-plus", () => ({
  ElLoading: { service: vi.fn(() => ({ close: vi.fn() })) },
  ElMessage: messageMock,
  ElMessageBox: { confirm: vi.fn() },
  ElNotification: notificationMock,
}));

vi.mock("@/utils/auth", () => ({
  getToken: () => "",
}));

vi.mock("./errorCode", () => ({
  default: {
    "401": "认证失败",
    "403": "当前操作没有权限",
    "404": "访问资源不存在",
    "default": "系统未知错误",
  },
}));

vi.mock("@/stores/user", () => ({
  default: () => ({ LogOut: vi.fn() }),
}));

vi.mock("@/plugins/cache", () => ({
  default: {
    session: {
      getJSON: () => null,
      setJSON: vi.fn(),
    },
  },
}));

vi.mock("./ruoyi", () => ({
  blobValidate: vi.fn(),
  tansParams: vi.fn(() => ""),
}));

vi.mock("file-saver", () => ({
  saveAs: vi.fn(),
}));

import { Service } from "./request";

describe("request interceptor (issue #74)", () => {
  beforeEach(() => {
    messageMock.mockReset();
    notificationMock.error.mockReset();
  });

  function createServiceWithResponse(data: unknown, responseType?: string) {
    const service = new Service({ baseURL: "" });
    const adapter = vi.fn().mockResolvedValue({
      data,
      status: 200,
      statusText: "OK",
      headers: {},
      config: { responseType },
      request: { responseType },
    });
    service.instance.defaults.adapter = adapter as any;
    return service;
  }

  it("rejects concatenated/string payload instead of treating it as success", async () => {
    const body =
      '{"code":200,"available":false,"evidence":{"pending":1},"operations":{}}' +
      '{"msg":"java.io.IOException: The current thread was interrupted","code":500}';
    const service = createServiceWithResponse(body);

    await expect(service.requestT({ url: "/admin/evidenceSummary", method: "get" })).rejects.toThrow(
      "系统接口返回了无法解析的响应",
    );
    expect(messageMock).toHaveBeenCalled();
  });

  it("rejects business error code payloads", async () => {
    const service = createServiceWithResponse({ msg: "java.io.IOException: The current thread was interrupted", code: 500 });

    await expect(service.requestT({ url: "/admin/evidenceSummary", method: "get" })).rejects.toThrow(
      "java.io.IOException: The current thread was interrupted",
    );
  });

  it("passes through valid degraded object payload", async () => {
    const payload = {
      code: 200,
      available: false,
      evidence: { pending: 1, evidenced: 2, failed: 0, total: 3, successRate: 100 },
      operations: { users: { patient: 0, doctor: 0, admin: 1 }, appointmentStatus: {}, medicalRecordStatus: {} },
    };
    const service = createServiceWithResponse(payload);

    await expect(service.requestT({ url: "/admin/evidenceSummary", method: "get" })).resolves.toEqual(payload);
  });
});
