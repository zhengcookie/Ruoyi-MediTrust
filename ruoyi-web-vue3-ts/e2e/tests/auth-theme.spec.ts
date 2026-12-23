import { expect, test } from "@playwright/test";

const authPages = [
  { path: "/login", submit: ".login-btn" },
  { path: "/register", submit: ".register-btn" },
  { path: "/forgot-password", submit: ".submit-btn" },
];

const savedThemes = [
  { name: "forest", label: "森林绿", color: "rgb(46, 125, 50)" },
  { name: "default", label: "清新绿", color: "rgb(74, 158, 92)" },
];

for (const theme of savedThemes) {
  test(`已保存的${theme.label}在刷新并进入三个认证页后仍用于主按钮和链接`, async ({
    page,
  }) => {
    await page.goto("/login");
    await page.evaluate((name) => localStorage.setItem("theme", name), theme.name);

    for (const authPage of authPages) {
      await page.goto(authPage.path);
      await page.reload({ waitUntil: "domcontentloaded" });

      const background = page.locator(".animated-background");
      await expect(background).toHaveClass(new RegExp(`(?:^|\\s)${theme.name}(?:\\s|$)`));
      await expect
        .poll(() => page.evaluate(() => localStorage.getItem("theme")))
        .toBe(theme.name);

      const primaryButton = page.locator(`.medical-auth ${authPage.submit}`);
      await expect(primaryButton).toBeVisible();
      await expect(primaryButton).toHaveCSS("background-color", theme.color);
      await expect(primaryButton).toHaveCSS("border-color", theme.color);

      const links = page.locator(".medical-auth a");
      const linkCount = await links.count();
      expect(linkCount).toBeGreaterThan(0);
      for (let index = 0; index < linkCount; index += 1) {
        await expect(links.nth(index)).toHaveCSS("color", theme.color);
      }
      await expect(background).toHaveClass(new RegExp(`(?:^|\\s)${theme.name}(?:\\s|$)`));
    }
  });
}

test("认证页主题选择器复用共享选项、写入同一偏好并在刷新后保持", async ({ page }) => {
  for (const theme of savedThemes) {
    await page.goto("/login");
    await page.locator(".theme-switcher .el-button").click();
    const options = page.locator(".color-option:visible");
    await expect(options).toHaveCount(8);
    await expect(options.filter({ hasText: theme.label })).toHaveCount(1);
    await options.filter({ hasText: theme.label }).click();

    const background = page.locator(".animated-background");
    await expect(background).toHaveClass(new RegExp(`(?:^|\\s)${theme.name}(?:\\s|$)`));
    await expect(page.locator(".medical-auth .login-btn")).toHaveCSS("background-color", theme.color);
    expect(await page.evaluate(() => localStorage.getItem("theme"))).toBe(theme.name);

    await page.reload({ waitUntil: "domcontentloaded" });
    await expect(background).toHaveClass(new RegExp(`(?:^|\\s)${theme.name}(?:\\s|$)`));
    expect(await page.evaluate(() => localStorage.getItem("theme"))).toBe(theme.name);
  }
});
