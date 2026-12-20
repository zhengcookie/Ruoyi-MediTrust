import { test, expect, type Locator, type Page } from "@playwright/test";
import path from "node:path";
import { seedCompletedRecord, seedEvidencedRecord } from "./seed";

const SHOTS = path.join(__dirname, "..", "screenshots");
// 动画关掉再截图，否则弹窗淡入过程中会拍到半透明的中间帧
const shot = (page: Page, name: string, fullPage = true) => page.screenshot({ path: path.join(SHOTS, name + ".png"), fullPage, animations: "disabled" });

// 控制台一报错就算失败：所有用例共享一个收集器，用例结束时断言为空。
const consoleErrors: string[] = [];

test.beforeEach(async ({ page }) => {
  page.on("console", (msg) => {
    if (msg.type() === "error") consoleErrors.push("[console] " + msg.text());
  });
  page.on("pageerror", (err) => consoleErrors.push("[pageerror] " + err.message));
  // 登录成功后有原生 alert，不接住会卡住页面
  page.on("dialog", (dialog) =>
    dialog.accept().catch(() => {
      /* 对话框可能已随导航消失 */
    })
  );
});

test.afterEach(async () => {
  const errors = consoleErrors.splice(0, consoleErrors.length);
  expect(errors, "页面控制台出现错误：\n" + errors.join("\n")).toEqual([]);
});

async function login(page: Page, name: string, userType: "1" | "2") {
  await page.goto("/login");
  await page.locator("#name").fill(name);
  await page.locator("#password").fill("Test123456");
  await page.locator(".el-radio", { hasText: userType === "2" ? "医生" : "病人" }).click();
  await page.locator(".login-btn").click();
  await page.waitForURL(userType === "2" ? "**/doctor**" : "**/patient**");
}

// 等 Vue 的入场过渡跑完再截图，否则标签会停在 scale(0) 的中间帧上
const settle = async (dialog: Locator) => {
  await expect(dialog.locator(".el-tag").first()).not.toHaveClass(/enter-active/);
  await expect(dialog.locator(".el-tag").first()).toBeVisible();
};

// 表格里按「病历ID」列定位行：医生表格第 1 列是复选框，患者表格第 1 列就是病历ID。
const recordRow = (page: Page, recordId: number, idColumn: number) =>
  page.locator(".el-table__body tr").filter({
    has: page.locator("td:nth-child(" + idColumn + ")", {
      hasText: new RegExp("^\\s*" + recordId + "\\s*$"),
    }),
  });

test("医生在界面上签署、上链存证、验真一条病历", async ({ page }) => {
  const recordId = await seedCompletedRecord();

  await login(page, "testdoc", "2");
  await page.goto("/doctor/records");
  await expect(page.locator(".el-table__body tr").first()).toBeVisible();

  const row = recordRow(page, recordId, 2);
  await expect(row).toHaveCount(1);
  // 未签署前应显示「已完成」并提供「签署」按钮
  await expect(row).toContainText("已完成");
  await shot(page, "01-doctor-records-before");

  await row.getByRole("button", { name: "签署" }).click();
  await expect(page.locator(".el-message--success").last()).toContainText("签署");
  await expect(row).toContainText("已签署");
  await shot(page, "02-doctor-signed");

  await row.getByRole("button", { name: "上链存证" }).click();
  // #101 起存证前必须显式确认告知（是否上链、上链哪些字段、不可删除），取消则不上链。
  const notice = page.locator(".el-message-box", { hasText: "上链存证告知" });
  await expect(notice).toBeVisible();
  await expect(notice).toContainText("contentHash");
  await notice.getByRole("button", { name: "我已知悉，继续存证" }).click();
  await expect(page.locator(".el-message--success", { hasText: "存证" }).last()).toContainText("存证");
  await expect(row).toContainText("已存证");
  await expect(row.locator(".tx-hash")).toContainText("0x");
  await shot(page, "03-doctor-evidenced");

  await row.getByRole("button", { name: "验真" }).click();
  const dialog = page.locator(".el-dialog", { hasText: "病历验真结果" });
  await expect(dialog).toBeVisible();
  await expect(dialog).toContainText("三项校验全部通过");
  await expect(dialog.locator(".el-tag", { hasText: "通过" })).toHaveCount(3);
  await expect(dialog).toContainText("0x");
  await settle(dialog);
  await shot(page, "04-doctor-verify-dialog", false);
});

test("患者在自己的病历页能验真并看到可信结论", async ({ page }) => {
  const recordId = await seedEvidencedRecord();

  await login(page, "zheng", "1");
  await page.goto("/patient/myMedical");
  await expect(page.locator(".el-table__body tr").first()).toBeVisible();
  await shot(page, "05-patient-my-medical");

  const row = recordRow(page, recordId, 1);
  await expect(row).toHaveCount(1);
  // 患者视角应直接看到「已存证」而不是空白
  await expect(row).toContainText("已存证");
  await row.getByRole("button", { name: "验真" }).click();
  const dialog = page.locator(".el-dialog", { hasText: "病历验真结果" });
  await expect(dialog).toBeVisible();
  await expect(dialog).toContainText("三项校验全部通过");
  await settle(dialog);
  await shot(page, "06-patient-verify-dialog", false);
});
