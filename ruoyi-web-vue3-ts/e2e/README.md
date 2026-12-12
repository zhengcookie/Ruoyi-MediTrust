# 存证链路浏览器回归（Playwright）

真实 Chrome 走一遍「医生签署 → 上链存证 → 验真 → 患者验真」的界面流程，
任何一条 `console.error` / `pageerror` 都会让用例失败。

## 前置

后端（8085）、前端 dev server（5173）、MySQL、Redis、FISCO 节点都要在跑：

```
一键启动.bat
```

测试账号（seed 脚本里硬编码）：`testdoc`（医生，info id 2）、`zheng`（病人，info id 3），
密码都是 `Test123456`。

## 运行

```
cd ruoyi-web-vue3-ts/e2e
npm install          # 只装 @playwright/test，用本机 Chrome，不下载浏览器
npx playwright test tests/record-evidence.spec.ts
```

## 产出

截图落在 `e2e/screenshots/`：01 未签署 → 02 已签署 → 03 已存证 → 04 医生验真弹窗
→ 05 患者病历页 → 06 患者验真弹窗。

## 为什么单独一个 npm 工程

主前端是 vite@3.2.11 + @vitejs/plugin-vue@3.2.0，把 `@playwright/test` 装进去会 ERESOLVE
（peer 冲突）。所以 e2e 自带 `package.json`，与主工程依赖互不干扰。

## 数据准备

`tests/seed.ts` 只负责造数据（登录 → 建预约 → 建病历 → 完成病历），
签署 / 上链 / 验真这些**被测动作必须由界面点击触发**。
