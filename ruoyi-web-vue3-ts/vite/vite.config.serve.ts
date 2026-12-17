import { defineConfig } from "vite";

// Dev server proxies /dev-api; the built dist served by `vite preview` uses
// /prod-api (see .env.production) and needs its own proxy entry.
const proxy = {
  "^/dev-api": {
    target: `http://localhost:8085/`,
    changeOrigin: true,
    rewrite: (path) => path.replace(/^\/dev-api/, ""),
  },
  "^/prod-api": {
    target: `http://localhost:8085/`,
    changeOrigin: true,
    rewrite: (path) => path.replace(/^\/prod-api/, ""),
  },
};

// https://vitejs.dev/config/
export default defineConfig({
  envPrefix: "VITE_", //环境变量默认前缀
  server: {
    // 服务器主机名，默认是 localhost
    host: "localhost",
    // 是否开启自动打开浏览器
    open: true,
    proxy,
  },
  preview: {
    // 一键启动.bat 用 vite preview 托管已构建的 dist，与开发端口保持一致
    host: "localhost",
    port: 5173,
    open: true,
    proxy,
  },
});
