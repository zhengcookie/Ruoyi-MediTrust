import { defineConfig } from "@playwright/test";

// 真实浏览器走一遍「签署 -> 上链存证 -> 验真」的界面流程。
// 用本机 Chrome（channel: 'chrome'），不额外下载浏览器。
export default defineConfig({
  testDir: "./tests",
  timeout: 90_000,
  expect: { timeout: 15_000 },
  fullyParallel: false,
  workers: 1,
  reporter: [["list"]],
  use: {
    baseURL: process.env.E2E_BASE_URL || "http://localhost:5173",
    channel: "chrome",
    headless: true,
    viewport: { width: 1440, height: 900 },
    actionTimeout: 15_000,
    trace: "off",
  },
});
