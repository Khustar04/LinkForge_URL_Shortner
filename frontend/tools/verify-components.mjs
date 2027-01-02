// Run after npm run verify, which clears Playwright's output directory.
import process from "node:process";
import { URL } from "node:url";
import console from "node:console";
import { createServer } from "vite";
import { chromium, firefox, webkit, expect } from "@playwright/test";
import AxeBuilder from "@axe-core/playwright";
import assert from "node:assert/strict";
const server = await createServer({
  server: { host: "127.0.0.1", port: 5187, strictPort: true, open: false },
});
const origin = "http://127.0.0.1:5187",
  dir = "test-results/phase3c/";
await server.listen();
let failures = 0;
async function run(engine) {
  const name = engine.name(),
    browser = await engine.launch(
      name === "chromium" ? { channel: "chrome" } : {},
    );
  try {
    for (const width of [320, 390, 768, 1280, 1440]) {
      const context = await browser.newContext({
        viewport: { width, height: 1000 },
        reducedMotion: "reduce",
        locale: "en-US",
        serviceWorkers: "block",
      });
      const page = await context.newPage(),
        outside = [],
        errors = [];
      page.setDefaultTimeout(5000);
      await page.route("**/*", (route) => {
        const u = new URL(route.request().url());
        if (u.origin === origin) return route.continue();
        outside.push(u.origin);
        return route.abort();
      });
      page.on("pageerror", (e) => errors.push(e.message));
      await page.goto(origin);
      const box = page.getByRole("region", { name: "Component showcase" }),
        tip = page.getByRole("tooltip"),
        btn = (label) => box.getByRole("button", { name: label, exact: true }),
        info = btn("About fixtures"),
        action = btn("Create link");
      await box.waitFor();
      await page.evaluate(() => globalThis.document.fonts.ready);
      for (const theme of ["light", "dark"]) {
        const key = name + "-" + width + "-" + theme;
        try {
          await page
            .getByRole("button", {
              name: theme === "dark" ? "Dark theme" : "Light theme",
            })
            .click();
          await expect(page.locator("html")).toHaveAttribute(
            "data-theme",
            theme,
          );
          await page.mouse.move(1, 1);
          await box.evaluate((e) => e.scrollIntoView());
          await box.screenshot({ path: dir + key + ".png" });
          const issues = await box.evaluate((el) => {
            const bad = [];
            const document = el.ownerDocument,
              window = document.defaultView;
            const metrics = [...el.querySelectorAll("dd")].map(
              (item) => item.getBoundingClientRect().top,
            );
            if (
              window.innerWidth >= 768 &&
              Math.abs(metrics[0] - metrics[1]) > 1
            )
              bad.push(["metric baselines", metrics]);
            if (document.documentElement.scrollWidth > window.innerWidth)
              bad.push("overflow");
            for (const item of el.querySelectorAll(
              "button, input, select,textarea, label:has(input),h2,h3,dt,dd,p",
            )) {
              const r = item.getBoundingClientRect();
              if (
                r.right > window.innerWidth + 1 ||
                r.left < 0 ||
                item.scrollWidth > item.clientWidth + 2 ||
                item.scrollHeight > item.clientHeight + 2
              )
                bad.push([
                  item.tagName,
                  item.textContent.slice(0, 25),
                  item.scrollWidth,
                  item.clientWidth,
                  item.scrollHeight,
                  item.clientHeight,
                ]);
              if (
                item.matches(
                  "button,select,textarea,input:not([type=checkbox],[type=radio]),label",
                ) &&
                (r.width < 44 || r.height < 44)
              )
                bad.push(["target", item.outerHTML.slice(0, 60)]);
            }
            return bad;
          });
          const scan = async () => {
            const a = await new AxeBuilder({ page })
              .include('[aria-label="Component showcase"]')
              .include('[role="tooltip"]')
              .analyze();
            return a.violations.map((v) => [
              v.id,
              v.nodes.map((n) => [n.target, n.failureSummary]),
            ]);
          };
          const violations = await scan();
          if (violations.length || issues.length) {
            console.log(
              key,
              JSON.stringify({ violations, issues }).slice(0, 700),
            );
            failures++;
          }
          await expect(action).toHaveCSS("transition-duration", "0s");
          await expect(btn("Disabled")).toBeDisabled();
          await expect(btn("Saving")).toBeDisabled();
          await expect(box.getByLabel("Custom alias")).toHaveAttribute(
            "aria-invalid",
            "true",
          );
          await action.focus();
          await page.keyboard.press("Shift+Tab");
          await expect(info).toBeFocused();
          await expect(info).toHaveCSS("outline-width", "3px");
          await expect(tip).toBeVisible();
          const rect = await tip.boundingBox();
          assert(
            rect &&
              rect.x >= 0 &&
              rect.x + rect.width <= width + 1 &&
              rect.y >= 0 &&
              rect.y + rect.height <= 1001,
            "tooltip position " + JSON.stringify(rect),
          );
          if (width === 320 || width === 1280) {
            await page.screenshot({ path: dir + key + "-focus-tooltip.png" });
            const extra = await scan();
            assert.equal(extra.length, 0, JSON.stringify(extra).slice(0, 300));
          }
          await page.keyboard.press("Escape");
          await expect(tip).toHaveCount(0);
          await expect(info).toBeFocused();
          await page.keyboard.press("Tab");
          await expect(action).toBeFocused();
          await expect(action).toHaveCSS("outline-width", "3px");
          const check = box.getByRole("checkbox", { name: "Include details" });
          await check.focus();
          await page.keyboard.press("Space");
          await expect(check).not.toBeChecked();
          await page.keyboard.press("Space");
          const radio = box.getByLabel("Cards");
          await radio.focus();
          await page.keyboard.press("ArrowDown");
          await expect(box.getByLabel("List", { exact: true })).toBeChecked();
          await page.keyboard.press("ArrowUp");
          await info.hover();
          await tip.hover();
          await expect(tip).toBeVisible();
          await page.keyboard.press("Escape");
          await page.mouse.move(1, 1);
          if (width === 1280) {
            await box
              .getByText("Actions", { exact: true })
              .locator("..")
              .locator("..")
              .screenshot({ path: dir + key + "-disabled-loading.png" });
            await box
              .getByText("Text fields", { exact: true })
              .locator("..")
              .locator("..")
              .screenshot({ path: dir + key + "-invalid.png" });
            await page.emulateMedia({ reducedMotion: "no-preference" });
            await action.evaluate((e) => e.scrollIntoView({ block: "center" }));
            await action.hover();
            await expect(action).toHaveCSS(
              "transform",
              "matrix(1, 0, 0, 1, 0, -2)",
            );
            await page.screenshot({ path: dir + key + "-hover.png" });
            await page.mouse.down();
            await expect(action).toHaveCSS("transform", /0\.97/);
            await page.screenshot({ path: dir + key + "-active.png" });
            await page.mouse.up();
            await page.emulateMedia({ reducedMotion: "reduce" });
          }
          const wraps = await box
            .locator("dt")
            .last()
            .evaluate((el) => {
              const original = el.textContent;
              el.textContent = "UnbrokenMetricLabel".repeat(6);
              const fits =
                el.scrollWidth <= el.clientWidth + 1 &&
                el.ownerDocument.documentElement.scrollWidth <=
                  el.ownerDocument.defaultView.innerWidth;
              el.textContent = original;
              return fits;
            });
          assert(wraps, "long label overflow");
          assert.deepEqual(outside, []);
          assert.deepEqual(errors, []);
          console.log(key, "done", issues.length, violations.length);
        } catch (e) {
          failures++;
          console.log(key, "ERROR", e.message.slice(0, 400));
          await page.mouse.up();
          await page.emulateMedia({ reducedMotion: "reduce" });
        }
      }
      await context.close();
    }
  } finally {
    await browser.close();
  }
}
try {
  const results = await Promise.allSettled(
    [chromium, firefox, webkit].map(run),
  );
  for (const r of results) if (r.status === "rejected") throw r.reason;
} finally {
  await server.close();
}
console.log("failures", failures);
if (failures) process.exitCode = 1;
