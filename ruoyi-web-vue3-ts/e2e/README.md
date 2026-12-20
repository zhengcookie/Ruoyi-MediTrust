# 存证链路浏览器回归（Playwright）

真实 Chrome 走一遍「医生签署 → 上链存证 → 验真 → 患者验真」的界面流程，
任何一条 `console.error` / `pageerror` 都会让用例失败。

## 前置

后端（8085）、前端 dev server（5173）、MySQL、Redis、FISCO 节点都要在跑：

```
一键启动.bat
```

测试账号（seed 脚本里硬编码）：`testdoc`（医生，info id 2）、`zheng`（病人，info id 3），
密码都是 `Test123456`（可用 `E2E_PATIENT_NAME` / `E2E_DOCTOR_NAME` / `E2E_PASSWORD` / `E2E_BASE_URL` 覆盖）。

运行环境还需满足：
- `sys.account.captchaEnabled=false`：仓库开发库默认是 `true`，而本套用例的接口登录与页面登录都不填图形验证码，需要在被测库里关闭（不要改共享开发库，用一次性副本）。
- `testdoc` 的签名私钥密文必须是用当前 `MEDITRUST_SIGN_MASTER_KEY` 包裹的；健康检查 `/captchaImage` 返回 200 不代表私钥能解开，密钥不匹配时签署会返回 `签署失败：Tag mismatch!`。
- 真正上链存证需要链上已部署 MedicalEvidence 且 `FISCO_EVIDENCE_ADDRESS` 指向它；示例环境见 `deploy/local-demo/RUNBOOK.md`。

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

`tests/seed.ts` 只负责造数据（登录 → 查医生/启用中的医院与科室 → 带稳定 ID 建预约 → 建带 1 条主诊断的病历 → 完成病历），
存证前的「上链存证告知」由用例在界面上确认（点击「我已知悉，继续存证」），
签署 / 上链 / 验真这些**被测动作必须由界面点击触发**。
