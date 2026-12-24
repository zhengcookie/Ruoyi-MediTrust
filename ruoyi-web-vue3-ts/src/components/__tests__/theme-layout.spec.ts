import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { createApp, nextTick } from "vue";
import { createMemoryHistory, createRouter } from "vue-router";
import ElementPlus from "element-plus";
import BaseLayout from "../BaseLayout.vue";

vi.mock("../UserInfo.vue", () => ({ default: { template: "<span class='account-stub' />" } }));
vi.mock("../SettingsDialog.vue", () => ({ default: { template: "<span />" } }));

async function waitFor(check: () => boolean) {
  for (let attempt = 0; attempt < 40; attempt++) {
    if (check()) return;
    await new Promise((resolve) => setTimeout(resolve, 10));
  }
  throw new Error("Timed out waiting for UI state");
}

describe("shared layout theme picker", () => {
  beforeEach(() => {
    localStorage.clear();
    document.body.innerHTML = "";
    document.documentElement.removeAttribute("style");
  });
  afterEach(() => {
    vi.restoreAllMocks();
    document.body.innerHTML = "";
    document.documentElement.removeAttribute("style");
  });

  it("restores the saved theme and uses the dropdown to switch, then restores medical blue", async () => {
    localStorage.setItem("theme", "forest");
    const router = createRouter({
      history: createMemoryHistory(),
      routes: [{ path: "/:pathMatch(.*)*", component: { template: "<div />" } }],
    });
    await router.push("/doctor/index");
    await router.isReady();
    const host = document.createElement("div");
    document.body.appendChild(host);
    const app = createApp({
      template: "<BaseLayout workspace='验证工作台'><p class='slot-test'>内容</p></BaseLayout>",
      components: { BaseLayout },
    });
    try {
      app.use(router).use(ElementPlus).mount(host);
      await waitFor(() => document.documentElement.style.getPropertyValue("--el-color-primary") === "#2e7d32");
      expect(host.querySelector(".medical-shell")?.classList.contains("forest")).toBe(true);
      expect(host.querySelector(".slot-test")?.textContent).toBe("内容");
      expect(host.querySelector("h1")?.textContent).toBe("验证工作台");

      (host.querySelector(".theme-button") as HTMLButtonElement).click();
      await waitFor(() => document.querySelectorAll(".theme-dropdown .theme-item").length === 8);
      const ocean = Array.from(document.querySelectorAll<HTMLElement>(".theme-dropdown .theme-item"))
        .find((el) => el.textContent?.includes("海洋蓝"));
      expect(ocean).toBeTruthy();
      ocean?.click();
      await nextTick();
      await waitFor(() => localStorage.getItem("theme") === "ocean");
      expect(document.documentElement.style.getPropertyValue("--el-color-primary")).toBe("#0277bd");
      expect(host.querySelector(".medical-shell")?.classList.contains("ocean")).toBe(true);
    } finally {
      app.unmount();
    }
  });

  it.each([
    ["/doctor/index", "/doctor/index"],
    ["/patient/myMedical", "/patient/personalInformation"],
    ["/admin/users", "/admin/index"],
  ])("links the brand to the role home instead of login for %s", async (initialPath, expectedHref) => {
    const router = createRouter({
      history: createMemoryHistory(),
      routes: [
        { path: "/", redirect: "/login" },
        { path: "/login", component: { template: "<div />" } },
        { path: "/:pathMatch(.*)*", component: { template: "<div />" } },
      ],
    });
    await router.push(initialPath);
    await router.isReady();
    const host = document.createElement("div");
    document.body.appendChild(host);
    const app = createApp({
      template: "<BaseLayout workspace='验证工作台'><p>内容</p></BaseLayout>",
      components: { BaseLayout },
    });
    try {
      app.use(router).use(ElementPlus).mount(host);
      await nextTick();
      expect(host.querySelector(".brand")?.getAttribute("href")).toBe(expectedHref);
    } finally {
      app.unmount();
    }
  });
});
