import { fileURLToPath, URL } from "node:url";
import { defineConfig } from "vitest/config";
import vue from "@vitejs/plugin-vue";

// 单元测试只跑 src/。
// e2e/ 是独立的 Playwright 工程（自带 package.json），它的 *.spec.ts 用的是
// Playwright 的 test()，被 vitest 扫到会直接报错——这也正是复盘里"检查存在但没接进门禁"
// 的一个实例，见 docs/retro/2026-12-12-spec-15-rollout.md §3.7。
export default defineConfig({
  plugins: [vue()],
  resolve: {
    alias: {
      "@": fileURLToPath(new URL("./src", import.meta.url)),
    },
  },
  test: {
    environment: "jsdom",
    include: ["src/**/*.{test,spec}.{js,ts,jsx,tsx}"],
    // Element Plus 经 Vitest 外部化时，异步校验会绕过 Vite 的 CJS/ESM 默认导出转换，
    // 导致必填校验 Promise 静默通过。让组件库走同一套模块转换，按真实组件行为测试。
    server: {
      deps: {
        inline: [/element-plus/],
      },
    },
  },
});
