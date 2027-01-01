/* eslint-env node */
// Isolated demonstration only. Uses the existing MockMvc bridge, never the real backend.
const { chromium } = require('playwright');
const { spawn, spawnSync } = require('node:child_process');
const { mkdtempSync, readFileSync, rmSync, existsSync } = require('node:fs');
const { tmpdir } = require('node:os');
const { join, resolve, delimiter } = require('node:path');
const net = require('node:net');
const assert = require('node:assert/strict');

const repo = resolve(__dirname, '../..');
const web = join(repo, 'ruoyi-web-vue3-ts');
const backend = join(repo, 'HRIP_Backend_match/guideline-mvc-test');
const apiPort = 51971, vitePort = 51972;
const origin = `http://127.0.0.1:${vitePort}`;
const children = [];
let browser, temp;
const output = [];

function checkPort(port) {
  return new Promise((resolve, reject) => {
    const server = net.createServer();
    server.once('error', e => reject(new Error(`Port ${port} unavailable: ${e.message}`)));
    server.listen({ host: '127.0.0.1', port, exclusive: true }, () => server.close(resolve));
  });
}
function start(command, args, options) {
  const p = spawn(command, args, { ...options, stdio: ['ignore', 'pipe', 'pipe'], windowsHide: true });
  children.push(p);
  p.stdout.on('data', b => output.push(b.toString()));
  p.stderr.on('data', b => output.push(b.toString()));
  p.on('error', e => output.push(String(e)));
  return p;
}
async function waitPort(port, p) {
  const until = Date.now() + 60000;
  while (Date.now() < until) {
    if (p.exitCode !== null || p.signalCode !== null) throw new Error(`Process exited: ${output.join('').slice(-4000)}`);
    const open = await new Promise(resolve => {
      const s = net.connect(port, '127.0.0.1');
      s.once('connect', () => { s.destroy(); resolve(true); });
      s.once('error', () => resolve(false));
    });
    if (open) return;
    await new Promise(resolve => setTimeout(resolve, 200));
  }
  throw new Error(`Timed out waiting for ${port}: ${output.join('').slice(-4000)}`);
}
async function main() {
  await checkPort(apiPort); await checkPort(vitePort);
  const report = readFileSync(join(backend, 'target/surefire-reports/TEST-com.ruoyi.test.GuidelineMvcTest.xml'), 'utf8');
  const cpMatch = report.match(/<property name="java\.class\.path" value="([^"]*)"\s*\/>/);
  assert(cpMatch, 'Run GuidelineMvcTest first to generate the Surefire classpath report');
  const cp = cpMatch[1].replace(/&amp;/g, '&').replace(/&quot;/g, '"').replace(/&lt;/g, '<').replace(/&gt;/g, '>');
  for (const entry of cp.split(delimiter).filter(e => e.endsWith('.jar') || e.endsWith('test-classes'))) assert(existsSync(entry), `Missing classpath entry: ${entry}`);
  temp = mkdtempSync(join(tmpdir(), 'guideline-bridge-'));
  const compiled = spawnSync('javac', ['-encoding', 'UTF-8', '-cp', cp, '-d', temp, join(backend, 'browser-harness/Bridge.java')], { encoding: 'utf8' });
  assert.equal(compiled.status, 0, `javac failed: ${compiled.stderr || compiled.error}`);
  const bridge = start('java', ['-cp', `${temp}${delimiter}${cp}`, 'com.ruoyi.test.Bridge', String(apiPort)], { cwd: repo });
  await waitPort(apiPort, bridge);
  const vite = start(process.execPath, [join(web, 'node_modules/vite/bin/vite.js'), '--config', join(web, 'browser-harness/vite.config.mjs')], {
    cwd: web, env: { ...process.env, HARNESS_API_PORT: String(apiPort), HARNESS_VITE_PORT: String(vitePort), HTTP_PROXY: '', HTTPS_PROXY: '', ALL_PROXY: '', NO_PROXY: '127.0.0.1' }
  });
  await waitPort(vitePort, vite);
  browser = await chromium.launch({ headless: true, executablePath: process.env.HARNESS_CHROMIUM || undefined, args: ['--no-proxy-server', '--host-resolver-rules=MAP * ~NOTFOUND, EXCLUDE 127.0.0.1', '--disable-background-networking'] });
  const context = await browser.newContext({ serviceWorkers: 'block' });
  const unexpected = [];
  await context.route('**/*', async route => {
    const url = route.request().url();
    if (new URL(url).origin !== origin) { unexpected.push(url); await route.abort('blockedbyclient'); }
    else await route.continue();
  });
  await context.routeWebSocket('**/*', ws => {
    const url = new URL(ws.url());
    if (url.protocol !== 'ws:' || url.hostname !== '127.0.0.1' || url.port !== String(vitePort)) {
      unexpected.push(ws.url()); ws.close();
    } else ws.connectToServer();
  });
  const page = await context.newPage();
  const responses = [];
  page.on('response', response => { if (response.url().includes('/medical/guidelines')) responses.push(response); });
  await page.goto(origin, { waitUntil: 'networkidle' });
  const field = name => page.locator('.el-form-item').filter({ has: page.getByText(name, { exact: true }) }).locator('input, textarea');
  await field('标题').fill('虚构示例规范');
  await field('来源').fill('演示机构');
  await field('版本').fill('demo-1');
  const quote = '示例文本：蓝色星球上的虚构流程需要记录观察结果。';
  await field('指南原文').fill(quote);
  await page.getByRole('button', { name: '导入', exact: true }).click();
  await page.getByRole('row').filter({ hasText: '虚构示例规范' }).waitFor();
  assert(responses.some(r => r.request().method() === 'POST' && r.status() === 200 && new URL(r.url()).pathname === '/medical/guidelines'), 'import did not reach controller');
  console.log('PASS import visible and bridge returned 200');
  await page.getByRole('button', { name: 'doctor', exact: true }).click();
  const question = page.getByPlaceholder('输入原文中连续出现的文本');
  await question.fill('蓝色星球');
  await page.getByRole('button', { name: '查询', exact: true }).click();
  await page.getByText('模型不可用，无法提供回答。可选择演示回答查看匹配原文。').waitFor();
  assert.equal(await page.locator('blockquote').count(), 0);
  console.log('PASS unconfigured model unavailable without citation');
  await page.getByText('使用演示回答（仅展示匹配原文，不是模型生成）').click();
  await page.getByRole('button', { name: '查询', exact: true }).click();
  await page.getByText('演示回答', { exact: true }).waitFor();
  assert.equal(await page.locator('blockquote').innerText(), quote);
  assert(await page.getByText('指南：虚构示例规范（demo-1）').isVisible());
  assert(await page.getByText(/片段：paragraph-1/).isVisible());
  console.log('PASS doctor demo response and exact original citation');
  await question.fill('不存在的虚构关键词');
  await page.getByRole('button', { name: '查询', exact: true }).click();
  await page.getByText('没有匹配的启用指南，无法提供回答。').waitFor();
  assert.equal(await page.locator('blockquote').count(), 0);
  console.log('PASS no evidence and no citation');
  await page.getByRole('button', { name: 'patient', exact: true }).click();
  await page.getByPlaceholder('输入原文中连续出现的文本').fill('蓝色星球');
  const denied = page.waitForResponse(r => new URL(r.url()).pathname === '/medical/guidelines/qa' && r.request().method() === 'POST');
  await page.getByRole('button', { name: '查询', exact: true }).click();
  assert.equal((await denied).status(), 403);
  await page.getByText('查询失败，请检查服务或权限后重试。').waitFor();
  assert.equal(await page.locator('blockquote').count(), 0);
  assert.deepEqual(unexpected, [], `Unexpected browser network requests: ${unexpected.join(', ')}`);
  console.log('PASS patient denied 403; no unexpected browser requests');
  await context.close();
}
main().catch(e => { console.error(e); process.exitCode = 1; }).finally(async () => {
  if (browser) await browser.close();
  for (const p of children.reverse()) if (p.exitCode === null && p.signalCode === null) p.kill();
  await Promise.all(children.map(p => p.exitCode !== null || p.signalCode !== null ? Promise.resolve() : new Promise(resolve => p.once('exit', resolve))));
  if (temp) rmSync(temp, { recursive: true, force: true });
});
