/* eslint-env node */
import { defineConfig } from 'vite';
import vue from '@vitejs/plugin-vue';
import { fileURLToPath } from 'node:url';

const root = fileURLToPath(new URL('.', import.meta.url));
const src = fileURLToPath(new URL('../src', import.meta.url));
export default defineConfig({
  root, envDir: root, plugins: [vue()], resolve: { alias: { '@': src } },
  define: { 'import.meta.env.VITE_APP_BASE_API': '""' },
  server: { host: '127.0.0.1', strictPort: true, port: Number(process.env.HARNESS_VITE_PORT),
    proxy: { '/medical/guidelines': { target: `http://127.0.0.1:${process.env.HARNESS_API_PORT}`, configure(proxy) {
      proxy.on('proxyReq', (req, incoming) => { req.setHeader('X-Test-Role', incoming.headers['x-test-role'] || 'patient'); });
    } } } },
});
