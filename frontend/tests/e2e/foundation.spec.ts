import { test, expect } from "@playwright/test";
import AxeBuilder from "@axe-core/playwright";

test.beforeEach(async ({ page, baseURL }) => {
  await page.route("**/*", async (route) => {
    const origin = new URL(route.request().url()).origin;
    if (origin === baseURL) return route.continue();

    await route.abort();
  });

  page.on("request", (request) =>
    expect(new URL(request.url()).origin).toBe(baseURL),
  );
});
test("navigation and deep link recovery", async ({ page }) => {
  await page.goto("/");
  await page.getByText("About", { exact: true }).click();
  await expect(page).toHaveTitle("About | LinkForge");
  await page.reload();
  await expect(page.getByRole("heading", { level: 1 })).toBeFocused();
  await page.goto("/unknown");
  await expect(page.getByText("Page not found")).toBeVisible();
  await page.getByText("Home", { exact: true }).click();
  await expect(page.getByText("Infrastructure")).toBeVisible();
});
test("no private flash", async ({ page }) => {
  await page.addInitScript(() => {
    new MutationObserver((records) => {
      for (const record of records)
        for (const node of record.addedNodes)
          if (
            node.nodeName !== "SCRIPT" &&
            node.textContent?.includes("Link details")
          )
            document.documentElement.dataset.leaked = "true";
    }).observe(document, { childList: true, subtree: true });
  });
  await page.goto("/app/links/by/new");
  await expect(page).toHaveURL(/\/login$/);
  await expect(page.getByText("Sign in")).toBeVisible();
  await expect(page.locator("html")).not.toHaveAttribute("data-leaked", "true");
});
for (const width of [320, 390, 768, 1280, 1440]) {
  test(
    "responsive theme and accessibility " + width,
    async ({ page }, info) => {
      await page.setViewportSize({ width, height: 900 });
      await page.emulateMedia({ reducedMotion: "reduce" });
      await page.goto("/");
      await expect(page.locator("html")).toHaveAttribute("lang", "en");
      await expect(page.getByRole("main")).toHaveCount(1);
      await expect(page.getByRole("heading", { level: 1 })).toHaveCount(1);
      const grid = page.getByRole("region", { name: "Connectivity" });
      expect(
        await grid.evaluate(
          (el) => getComputedStyle(el).gridTemplateColumns.split(" ").length,
        ),
      ).toBe(width < 768 ? 1 : 2);
      expect(
        await page.evaluate(() => document.documentElement.scrollWidth),
      ).toBeLessThanOrEqual(width);
      const toggle = page.getByRole("button", { name: "Dark theme" });
      await expect(toggle).toHaveCSS("transition-duration", "0s");
      await expect(page.locator("body")).toHaveCSS(
        "background-color",
        "rgb(249, 248, 245)",
      );
      for (const theme of ["light", "dark"]) {
        if (theme === "dark") {
          await page.keyboard.press("Shift+Tab");
          await expect(toggle).toBeFocused();
          await expect(toggle).toHaveCSS("outline-width", "3px");
          await page.keyboard.press("Space");
          await expect(page.locator("body")).toHaveCSS(
            "background-color",
            "rgb(20, 18, 29)",
          );
        }
        await expect(
          page.getByRole("button", { name: "Check health" }),
        ).toHaveCSS(
          "background-color",
          theme === "dark" ? "rgb(178, 157, 255)" : "rgb(112, 71, 235)",
        );
        expect(
          await page
            .locator("a,button,h1,h2")
            .evaluateAll((els) =>
              els.every(
                (el) =>
                  el.scrollWidth <= el.clientWidth + 1 ||
                  getComputedStyle(el).display === "inline",
              ),
            ),
        ).toBe(true);
        const result = await new AxeBuilder({ page }).analyze();
        expect(result.violations.map((v) => v.id)).toEqual([]);
        await page.screenshot({ path: info.outputPath(theme + ".png") });
      }
    },
  );
}
