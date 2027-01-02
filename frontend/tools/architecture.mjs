import ts from "typescript";
import path from "node:path";
import assert from "node:assert/strict";
const cfg = ts.getParsedCommandLineOfConfigFile("tsconfig.json", {}, ts.sys);
const graph = new Map();
const levels = ["shared", "features", "layouts", "pages", "app", "main.tsx"];
function check(from, to) {
  const [a, feature] = from.split("/"),
    [b, target, file] = to.split("/");
  assert(
    levels.indexOf(a) >= levels.indexOf(b) && levels.includes(b),
    from + " -> " + to,
  );
  if (b === "features" && (a !== b || feature !== target))
    assert(
      to.split("/").length === 3 && /^index\.tsx?$/.test(file ?? ""),
      "Private feature import: " + to,
    );
}
for (const file of cfg.fileNames) {
  const name = path.relative("src", file).split(path.sep).join("/");
  if (name.includes(".test")) continue;
  if (name !== "shared/api/transport.ts")
    assert(
      !/\bfetch\s*\(/.test(ts.sys.readFile(file)),
      name + " must use transport",
    );
  const edges = [];
  graph.set(name, edges);
  for (const { fileName: id } of ts.preProcessFile(
    ts.sys.readFile(file),
    true,
    true,
  ).importedFiles) {
    if (!id.startsWith(".") || id.endsWith(".css")) continue;
    // Vite resolves local WebP assets directly. Keep checking their layer and existence.
    if (id.endsWith(".webp")) {
      const asset = path.resolve(path.dirname(file), id);
      assert(ts.sys.fileExists(asset), id);
      check(name, path.relative("src", asset).split(path.sep).join("/"));
      continue;
    }
    const resolved = ts.resolveModuleName(
      id,
      file,
      cfg.options,
      ts.sys,
    ).resolvedModule;
    assert(resolved, id);
    const to = path
      .relative("src", resolved.resolvedFileName)
      .split(path.sep)
      .join("/");
    check(name, to);
    edges.push(to);
  }
}
const done = new Set();
function visit(name, stack = []) {
  if (done.has(name)) return;
  assert(!stack.includes(name), "Cycle " + [...stack, name].join(" -> "));
  for (const dep of graph.get(name) ?? []) visit(dep, [...stack, name]);
  done.add(name);
}
for (const key of graph.keys()) visit(key);
assert.throws(() => check("shared/a.ts", "features/auth/index.ts"));
assert.throws(() => check("pages/a.ts", "features/auth/private.ts"));
assert.throws(() =>
  check("features/auth/page.ts", "features/links/index.ts/internal.ts"),
);
globalThis.console.log("Checked modules", graph.size);
