import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { createApp, nextTick, type App as VueApp } from "vue";
import ElementPlus from "element-plus";

const mocks = vi.hoisted(() => ({
  requestLogout: vi.fn(),
  removeToken: vi.fn(),
  router: {
    currentRoute: { value: { path: "/doctor/index" } },
    push: vi.fn(),
    replace: vi.fn(),
  },
}));

vi.mock("@/api/login", () => ({ logout: mocks.requestLogout }));
vi.mock("@/utils/auth", () => ({ removeToken: mocks.removeToken }));
vi.mock("@/router", () => ({ default: mocks.router }));

import UserInfo from "../UserInfo.vue";

const sessionKeys = ["accountAddress", "name", "userId", "medicalRole", "sysUserId", "userType", "avatarPreview", "avatar"];

type UserInfoVm = {
  handleCommand: (command: string) => void;
  logout: () => Promise<void>;
};

function deferred() {
  let resolve!: () => void;
  let reject!: (reason?: unknown) => void;
  const promise = new Promise<void>((done, fail) => {
    resolve = done;
    reject = fail;
  });
  return { promise, resolve, reject };
}

async function mountUserInfo(path = "/doctor/index") {
  mocks.router.currentRoute.value.path = path;
  const host = document.createElement("div");
  document.body.appendChild(host);
  const app: VueApp = createApp(UserInfo);
  app.use(ElementPlus);
  const vm = app.mount(host) as unknown as UserInfoVm;
  await nextTick();
  return { app, host, vm };
}

describe("UserInfo account menu", () => {
  beforeEach(() => {
    localStorage.clear();
    mocks.requestLogout.mockReset().mockResolvedValue(undefined);
    mocks.removeToken.mockReset();
    mocks.router.push.mockReset();
    mocks.router.replace.mockReset().mockResolvedValue(undefined);
    vi.stubGlobal(
      "ResizeObserver",
      class {
        observe = vi.fn();
        unobserve = vi.fn();
        disconnect = vi.fn();
      }
    );
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
    document.body.innerHTML = "";
    localStorage.clear();
  });

  it.each([
    ["医生工作台", "/doctor/appointmentManagement", "/doctor/info"],
    ["患者工作台", "/patient/personalInformation", "/patient/personalInformation"],
    ["管理员工作台", "/admin/UserRoleManagement", "/admin/index"],
  ])("%s的个人主页入口留在当前角色的导航配置内", async (_label, path, destination) => {
    const { app, vm } = await mountUserInfo(path);
    try {
      vm.handleCommand("profile");
      expect(mocks.router.push).toHaveBeenCalledExactlyOnceWith(destination);
      expect(mocks.router.replace).not.toHaveBeenCalled();
    } finally {
      app.unmount();
    }
  });

  it("等待服务端退出完成后清理完整本地会话，但保留主题等外观偏好", async () => {
    for (const key of sessionKeys) localStorage.setItem(key, `value-of-${key}`);
    localStorage.setItem("theme", "forest");
    localStorage.setItem("ui-scale", "1.1");
    const pending = deferred();
    mocks.requestLogout.mockReturnValue(pending.promise);
    const { app, vm } = await mountUserInfo();
    try {
      const logout = vm.logout();
      expect(mocks.requestLogout).toHaveBeenCalledExactlyOnceWith();
      expect(mocks.removeToken).not.toHaveBeenCalled();
      expect(mocks.router.replace).not.toHaveBeenCalled();

      pending.resolve();
      await logout;
      expect(mocks.removeToken).toHaveBeenCalledTimes(1);
      for (const key of sessionKeys) expect(localStorage.getItem(key)).toBeNull();
      expect(localStorage.getItem("theme")).toBe("forest");
      expect(localStorage.getItem("ui-scale")).toBe("1.1");
      expect(mocks.router.replace).toHaveBeenCalledExactlyOnceWith("/login");
      expect(mocks.removeToken.mock.invocationCallOrder[0]).toBeGreaterThan(mocks.requestLogout.mock.invocationCallOrder[0]);
    } finally {
      app.unmount();
    }
  });

  it("服务端退出请求失败时仍清理会话并返回登录页", async () => {
    for (const key of sessionKeys) localStorage.setItem(key, `value-of-${key}`);
    localStorage.setItem("theme", "ocean");
    mocks.requestLogout.mockRejectedValue(new Error("token already expired"));
    const warning = vi.spyOn(console, "warn").mockImplementation(() => undefined);
    const { app, vm } = await mountUserInfo();
    try {
      await expect(vm.logout()).resolves.toBeUndefined();
      expect(warning).toHaveBeenCalledWith("退出登录请求失败，已清理本地会话");
      expect(mocks.removeToken).toHaveBeenCalledTimes(1);
      for (const key of sessionKeys) expect(localStorage.getItem(key)).toBeNull();
      expect(localStorage.getItem("theme")).toBe("ocean");
      expect(mocks.router.replace).toHaveBeenCalledExactlyOnceWith("/login");
    } finally {
      app.unmount();
    }
  });

  it("重复点击退出不会并发提交多次退出请求或重复导航", async () => {
    const pending = deferred();
    mocks.requestLogout.mockReturnValue(pending.promise);
    const { app, vm } = await mountUserInfo();
    try {
      const first = vm.logout();
      const duplicate = vm.logout();
      await expect(duplicate).resolves.toBeUndefined();
      expect(mocks.requestLogout).toHaveBeenCalledTimes(1);
      expect(mocks.removeToken).not.toHaveBeenCalled();

      pending.resolve();
      await first;
      expect(mocks.removeToken).toHaveBeenCalledTimes(1);
      expect(mocks.router.replace).toHaveBeenCalledExactlyOnceWith("/login");
    } finally {
      app.unmount();
    }
  });
});
