import console from "node:console";
import process from "node:process";
import { createServer } from "vite";
import { chromium, firefox, webkit, expect } from "@playwright/test";
import AxeBuilder from "@axe-core/playwright";
const origin = "http://127.0.0.1:5189",
  dir = "../docs/Frontend/phase-03/evidence/checkpoint-clipboard/";
const server = await createServer({
  server: { host: "127.0.0.1", port: 5189, strictPort: true, open: false },
});
await server.listen();
let issues = 0,
  scans = 0;
try {
  for (const engine of [chromium, firefox, webkit]) {
    const name = engine.name();
    const browser = await engine.launch(
      engine === chromium ? { channel: "chrome" } : {},
    );
    try {
      for (const denied of engine === chromium ? [false, true] : [false]) {
        const ctx = await browser.newContext({ reducedMotion: "reduce" });
        if (engine === chromium && !denied)
          await ctx.grantPermissions(["clipboard-read", "clipboard-write"], {
            origin,
          });
        const p = await ctx.newPage();
        p.setDefaultTimeout(5000);
        if (denied)
          await p.route(origin + "/", async (r) => {
            const response = await r.fetch();
            await r.fulfill({
              response,
              headers: {
                ...response.headers(),
                "permissions-policy": "clipboard-write=()",
              },
            });
          });
        await p.goto(origin);
        const btn = p.getByRole("button", { name: "Copy example URL" });
        const area = p.getByRole("region", { name: "Notifications" });
        await btn.waitFor();
        await p.evaluate(() => globalThis.document.fonts.ready);
        console.log(
          name,
          denied ? "denied" : "native",
          await p.evaluate(() => [
            globalThis.isSecureContext,
            typeof globalThis.navigator.clipboard?.writeText,
            globalThis.document.featurePolicy?.allowsFeature("clipboard-write"),
          ]),
        );
        for (const width of [320, 390, 768, 1280, 1440])
          for (const theme of ["Light", "Dark"]) {
            try {
              await p.setViewportSize({ width, height: 760 });
              await p.getByRole("button", { name: theme + " theme" }).click();
              await btn.evaluate((el) =>
                el.scrollIntoView({ block: "center" }),
              );
              await btn.focus();
              await p.keyboard.press(theme === "Light" ? "Enter" : "Space");
              await area.locator(".lf-toast").waitFor();
              const ok = await area
                .getByText("Link copied", { exact: true })
                .isVisible();
              const error = await area
                .getByText(/copy it manually/)
                .isVisible();
              if (ok === denied || error !== denied)
                throw Error(
                  "unexpected result success=" + ok + " error=" + error,
                );
              if (
                ok &&
                engine === chromium &&
                !(await p.evaluate(
                  async () =>
                    (await globalThis.navigator.clipboard.readText()) ===
                    "https://example.com/LinkForge",
                ))
              )
                throw Error("readback mismatch");
              await expect(btn).toBeFocused();
              if (
                await p.evaluate(
                  () =>
                    globalThis.document.documentElement.scrollWidth >
                    globalThis.innerWidth,
                )
              )
                throw Error("overflow");
              const key =
                name +
                "-" +
                width +
                "-" +
                theme +
                "-" +
                (ok ? "success" : "denied");
              await p.screenshot({ path: dir + key + ".png" });
              const { violations } = await new AxeBuilder({ page: p })
                .include('[aria-label="Notifications"]')
                .include('[aria-label="Component showcase"]')
                .analyze();
              scans++;
              if (violations.length)
                throw Error(violations.map((v) => v.id).join(","));
              await area.getByRole("button").click();
              console.log(key, "PASS");
            } catch (e) {
              console.log(name, width, theme, e.message.slice(0, 160));
              issues++;
              throw e;
            }
          }
        await ctx.close();
      }
    } catch (e) {
      console.log(name, "stopped", e.message.slice(0, 180));
      process.exitCode = 1;
    } finally {
      await browser.close();
    }
  }
} finally {
  await server.close();
}
console.log({ issues, scans });
if (scans !== 40) process.exitCode = 1;
