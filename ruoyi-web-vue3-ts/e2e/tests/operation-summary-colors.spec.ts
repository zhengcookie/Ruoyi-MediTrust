import { expect, test } from "@playwright/test";

// Component test fixture, not a substitute for a real admin API or role check.
const summaryFixture = {
  code: 200,
  available: true,
  evidence: {
    pending: 3,
    evidenced: 7,
    failed: 2,
    total: 12,
    successRate: 77.78,
    latestEvidenceTime: 1798000000,
  },
  operations: {
    users: { patient: 4, doctor: 2, admin: 1 },
    appointmentStatus: { COMPLETED: 5 },
    medicalRecordStatus: { SIGNED: 7 },
  },
};

test("运营汇总仅给已存证和存证失败着语义色，待上链和成功率保持中性色", async ({ page }) => {
  const summaryRequests: string[] = [];
  await page.route("**/dev-api/admin/evidenceSummary", async (route) => {
    summaryRequests.push(route.request().url());
    await route.fulfill({
      status: 200,
      contentType: "application/json",
      body: JSON.stringify(summaryFixture),
    });
  });

  await page.goto("/e2e/harness/operation-summary.html");
  await expect(page.getByRole("heading", { name: "运营汇总" })).toBeVisible();
  await expect(page.locator(".stat-card")).toHaveCount(4);
  await expect(page.locator(".stat-value.success")).toHaveText("7");
  await expect(page.locator(".stat-value.danger")).toHaveText("2");
  await expect(page.locator(".el-alert")).toHaveCount(0);
  expect(summaryRequests).toHaveLength(1);

  await expect.soft(page.locator(".stat-value.success")).toHaveCSS("color", "rgb(103, 194, 58)");
  await expect.soft(page.locator(".stat-value.danger")).toHaveCSS("color", "rgb(245, 108, 108)");

  const neutralColors = await page
    .locator(".stat-value:not(.success):not(.danger)")
    .evaluateAll((elements) => elements.map((element) => getComputedStyle(element).color));
  expect(neutralColors).toHaveLength(2);
  expect(new Set(neutralColors).size).toBe(1);
});
