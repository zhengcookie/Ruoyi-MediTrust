import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { createApp, defineComponent, h, nextTick } from "vue";
import { createMemoryHistory, createRouter, type Router } from "vue-router";
import ElementPlus from "element-plus";
const settle = async () => { await nextTick(); await nextTick(); };
import WorkspaceNav from "../WorkspaceNav.vue";
import { defaultTheme, themes } from "../../constants/themes";
import { applyTheme } from "../../utils/theme";

const chart = vi.hoisted(() => ({ setOption: vi.fn(), resize: vi.fn(), dispose: vi.fn() }));
const api = vi.hoisted(() => ({
  getUserStatistics: vi.fn(),
  getBlockchainInfo: vi.fn(),
}));

vi.mock("echarts", () => ({ init: vi.fn(() => chart) }));
vi.mock("@/api/medical", () => api);

import DoctorHome from "../../view/Doctor/DoctorHome.vue";
import PatientHome from "../../view/Patient/PatientHome.vue";
import AdminHome from "../../view/Admin/AdminHome.vue";
import DoctorOverview from "../../view/Doctor/index.vue";

// Keep the real workspace navigation and role scripts; only replace their host.
vi.mock("../BaseLayout.vue", () => ({
  default: defineComponent({
    name: "BaseLayout",
    setup(_, { slots }) {
      return () => h("div", { class: "test-layout" }, [slots.sidebar?.(), slots.default?.()]);
    },
  }),
}));
vi.mock("../UserInfo.vue", () => ({ default: { template: "<span />" } }));
vi.mock("../SettingsDialog.vue", () => ({ default: { template: "<span />" } }));

async function makeRouter(path: string) {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: "/:pathMatch(.*)*", component: { template: "<div />" } }],
  });
  await router.push(path);
  await router.isReady();
  return router;
}

async function mountComponent(component: Parameters<typeof createApp>[0], router?: Router) {
  const host = document.createElement("div");
  document.body.appendChild(host);
  const app = createApp(component);
  app.use(ElementPlus);
  if (router) app.use(router);
  app.mount(host);
  await settle();
  await new Promise((resolve) => setTimeout(resolve, 0));
  return { app, host };
}

describe("MediTrust shared workspace navigation", () => {
  beforeEach(() => {
    localStorage.clear();
    document.documentElement.removeAttribute("style");
    vi.stubGlobal(
      "ResizeObserver",
      class {
        observe = vi.fn();
        unobserve = vi.fn();
        disconnect = vi.fn();
      }
    );
    vi.clearAllMocks();
  });
  afterEach(() => {
    vi.unstubAllGlobals();
    document.body.innerHTML = "";
    document.documentElement.removeAttribute("style");
  });

  it("maps a theme to both Element Plus and legacy tokens and keeps all eight options", () => {
    expect(themes).toHaveLength(8);
    expect(defaultTheme.name).toBe("ocean");
    applyTheme("default");
    const root = document.documentElement.style;
    expect(root.getPropertyValue("--el-color-primary")).toBe("#4a9e5c");
    expect(root.getPropertyValue("--primary-color-rgb")).toBe("74, 158, 92");
    expect(root.getPropertyValue("--el-color-primary-light-9")).toBe("#edf5ef");
    expect(root.getPropertyValue("--el-color-primary-dark-2")).toBe("#3b7e4a");
    expect(root.getPropertyValue("--header-background")).toBe("#ffffff");
  });

  it("renders active state from the actual route in the shared Element Plus menu", async () => {
    const router = await makeRouter("/doctor/appointmentManagement");
    const items = [
      { path: "/doctor/index", label: "首页", icon: { template: "<span>icon</span>" } },
      { path: "/doctor/appointmentManagement", label: "挂号预约", icon: { template: "<span>icon</span>" } },
    ];
    const host = document.createElement("div");
    const app = createApp({ render: () => h(WorkspaceNav, { items }) });
    try {
      app.use(ElementPlus).use(router).mount(host);
      await nextTick();
      const active = host.querySelector(".workspace-menu .is-active");
      expect(active?.textContent).toContain("挂号预约");
      const menuItems = host.querySelectorAll(".workspace-menu .el-menu-item");
      expect(menuItems).toHaveLength(2);
      expect(Array.from(menuItems).map((el) => el.getAttribute("aria-label"))).toEqual(["首页", "挂号预约"]);
      expect(Array.from(menuItems).map((el) => el.getAttribute("title"))).toEqual(["首页", "挂号预约"]);
    } finally {
      app.unmount();
    }
  });

  it.each([
    ["doctor", DoctorHome, ["首页", "个人信息", "挂号预约", "病历管理", "指南问答", "健康大屏"]],
    ["patient", PatientHome, ["个人信息", "数据管理", "病历管理"]],
    ["admin", AdminHome, ["概览", "用户角色", "机构字典", "病历元数据", "审计日志", "运营汇总", "历史体检", "指南管理"]],
  ])("%s keeps its own menu configuration through the shared navigator", async (_role, Home, labels) => {
    const { app, host } = await mountComponent(Home, await makeRouter("/doctor/index"));
    try {
      const actual = Array.from(host.querySelectorAll(".workspace-menu .el-menu-item")).map((el) => el.textContent?.trim());
      expect(actual).toEqual(labels);
    } finally {
      app.unmount();
    }
  });
});

describe("doctor overview", () => {
  it("keeps the two original API queries, data values, chart order and cleanup", async () => {
    api.getUserStatistics.mockResolvedValue({ appointment: 7, medicalRecord: 4, patient: 12 });
    api.getBlockchainInfo.mockResolvedValue({ blockNumber: 123, transactionCount: 456 });
    const { app, host } = await mountComponent(DoctorOverview);
    try {
      expect(api.getUserStatistics).toHaveBeenCalledTimes(1);
      expect(api.getBlockchainInfo).toHaveBeenCalledTimes(1);
      expect(Array.from(host.querySelectorAll(".metric-value")).map((el) => el.textContent)).toEqual(["7", "4"]);
      expect(Array.from(host.querySelectorAll(".chain-value")).map((el) => el.textContent)).toEqual(["123", "456"]);
      const sections = host.querySelectorAll(".overview > section");
      expect(sections).toHaveLength(2);
      expect(sections[0].classList.contains("medical-section")).toBe(true);
      expect(sections[1].classList.contains("chain-section")).toBe(true);
      const options = chart.setOption.mock.calls.map(([option]) => option);
      expect(options[0].series[0].data.map((bar: { value: number }) => bar.value)).toEqual([7, 4]);
      expect(options[1].series[0].data.map((slice: { value: number }) => slice.value)).toEqual([123, 456]);
    } finally {
      app.unmount();
    }
    expect(chart.dispose).toHaveBeenCalledTimes(2);
  });

  it("shows availability and error states without charting failed responses", async () => {
    api.getUserStatistics.mockRejectedValueOnce(new Error("offline"));
    api.getBlockchainInfo.mockResolvedValueOnce(undefined);
    const consoleError = vi.spyOn(console, "error").mockImplementation(() => undefined);
    const { app, host } = await mountComponent(DoctorOverview);
    try {
      expect(host.querySelectorAll('[role="alert"]')).toHaveLength(2);
      expect(host.querySelectorAll(".chart-message")).toHaveLength(2);
      expect(chart.setOption).not.toHaveBeenCalled();
    } finally {
      app.unmount();
      consoleError.mockRestore();
    }
  });
});
