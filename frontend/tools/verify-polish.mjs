import { chromium, firefox, webkit, expect } from "@playwright/test";
import { createServer } from "vite";
import AxeBuilder from "@axe-core/playwright";
import assert from "node:assert/strict";
import console from "node:console";
const origin = "http://127.0.0.1:5194",
  dir = "../docs/Frontend/phase-03/evidence/phase3f/accessibility/";
const server = await createServer({ server: { port: 5194, strictPort: true } });
await server.listen();
let scans = 0;
try {
  for (const engine of [chromium, firefox, webkit]) {
    const name = engine.name();
    const browser = await engine.launch(
      engine === chromium ? { channel: "chrome" } : {},
    );
    try {
      for (const theme of ["light", "dark"]) {
        const context = await browser.newContext({
          colorScheme: theme,
          reducedMotion: "reduce",
          viewport: { width: 390, height: 760 },
        });
        const p = await context.newPage();
        p.setDefaultTimeout(6000);
        const errors = [];
        p.on("console", (m) => {
          if (["error", "warning"].includes(m.type())) errors.push(m.text());
        });
        p.on("pageerror", (e) => errors.push(e.message));
        const btn = (s) => p.getByRole("button", { name: s, exact: true });
        const shot = (state) =>
          p.screenshot({ path: dir + [name, theme, state].join("-") + ".png" });
        async function scan(scope) {
          const { violations } = await new AxeBuilder({ page: p })
            .include(scope)
            .analyze();
          assert.deepEqual(
            violations.map((v) => [
              v.id,
              v.nodes[0].target,
              v.nodes[0].failureSummary,
            ]),
            [],
          );
          scans++;
        }
        async function fits() {
          expect(
            await p.evaluate(
              () =>
                globalThis.document.documentElement.scrollWidth <=
                globalThis.innerWidth,
            ),
          ).toBe(true);
        }
        await p.goto(origin);
        const select = p.getByLabel("Date range", { exact: true });
        await select.waitFor();
        await expect(p.locator("html")).toHaveAttribute("data-theme", theme);
        await p.evaluate(async () => {
          const fonts = globalThis.document.fonts;
          await fonts.ready;
          for (const family of [
            "DM Sans",
            "Plus Jakarta Sans",
            "JetBrains Mono",
          ])
            if (!(await fonts.load('16px "' + family + '"')).length)
              throw Error(family);
        });
        await select.focus();
        await select.press("l");
        await select.selectOption({ label: "Last 30 days" });
        await expect(select).toHaveValue("Last 30 days");
        await expect(select).toHaveCSS("appearance", "none");
        await p.getByRole("radio", { name: "Cards" }).press("ArrowDown");
        await expect(p.getByRole("radio", { name: "List" })).toBeChecked();
        const picker = p.getByLabel("Empty state example");
        const box = p.locator('[aria-label="Feedback showcase"]');
        for (let index = 0; index < 6; index++) {
          await picker.selectOption({ index });
          const label = await picker.locator("option:checked").innerText();
          const title = box.getByRole("heading", { name: label, exact: true });
          await title.evaluate((e) => e.scrollIntoView({ block: "center" }));
          await box.locator("img").evaluate(async (e) => {
            await e.decode();
            if (
              e.naturalWidth !== 1200 ||
              e.naturalHeight !== 896 ||
              Math.abs((e.width * 896) / 1200 - e.height) > 1
            )
              throw Error("Image dimensions");
          });
          await fits();
          await shot("390-empty" + index);
        }
        await scan('[aria-label="Feedback showcase"]');
        await btn("Change dates").press("Enter");
        await expect(p.getByText("Example reset")).toBeVisible();
        await p
          .locator(".lf-toast")
          .getByRole("button", { name: "Dismiss information" })
          .press("Space");
        await btn("Help").press("Enter");
        const done = btn("Done");
        await done.focus();
        const tip = p.getByRole("tooltip");
        await expect(tip).toBeVisible();
        const rect = await tip.boundingBox(),
          anchor = await done.boundingBox();
        assert(
          rect.y >= anchor.y + anchor.height - 1 && rect.y + rect.height <= 760,
        );
        await shot("390-tooltip");
        await scan("dialog");
        await done.press("Escape");
        await expect(tip).toHaveCount(0);
        await done.press("Escape");
        await expect(btn("Help")).toBeFocused();
        await btn("Clear draft").press("Enter");
        const dialog = p.getByRole("alertdialog");
        await dialog
          .getByRole("button", { name: "Clear draft" })
          .press("Space");
        await expect(dialog.getByRole("heading")).toBeFocused();
        await p.keyboard.press("Tab");
        await expect(dialog.getByRole("heading")).toBeFocused();
        await expect(dialog.getByRole("status")).toBeVisible();
        await shot("390-pending");
        await scan("dialog");
        await expect(dialog).toHaveCount(0);
        await expect(btn("Clear draft")).toBeFocused();
        await btn("Dismiss success").press("Enter");
        await p.setViewportSize({ width: 640, height: 480 });
        await p.evaluate(
          () => (globalThis.document.documentElement.style.fontSize = "200%"),
        );
        await fits();
        await select.evaluate((e) => e.scrollIntoView({ block: "center" }));
        await shot("640-type200");
        await p.goto(origin + "/__preview/navigation");
        const tabs = p.getByRole("tab");
        await tabs.first().waitFor();
        await p.setViewportSize({ width: 390, height: 760 });
        const rows = await tabs.evaluateAll((items) =>
          items.map((el) => el.offsetTop),
        );
        assert(rows[0] === rows[1] && rows[2] === rows[3] && rows[2] > rows[0]);
        await tabs.first().press("End");
        await tabs.last().press("Space");
        await expect(tabs.last()).toHaveAttribute("aria-selected", "true");
        await fits();
        await scan('[role="tablist"]');
        await p.setViewportSize({ width: 1280, height: 760 });
        await btn("Collapse sidebar").press("Enter");
        const link = p.getByRole("link", { name: "Link samples", exact: true });
        await link.focus();
        await expect(tip).toBeVisible();
        const label = await tip.boundingBox(),
          icon = await link.boundingBox();
        assert(label.x >= icon.x + icon.width && label.x + label.width <= 1280);
        await link.press("Escape");
        await expect(tip).toHaveCount(0);
        await expect(link).toBeFocused();
        assert.deepEqual(
          await p.evaluate(() =>
            globalThis.document.getAnimations().map((a) => a.playState),
          ),
          [],
        );
        await p.setViewportSize({ width: 640, height: 480 });
        await p.evaluate(
          () => (globalThis.document.documentElement.style.fontSize = "200%"),
        );
        await fits();
        await shot("640-nav200");
        assert.deepEqual(errors, []);
        console.log(name, theme, "passed", scans);
        await context.close();
      }
    } finally {
      await browser.close();
    }
  }
} finally {
  await server.close();
}
