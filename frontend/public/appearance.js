// Blocking head script. Only seed the existing CSS selector until React mounts.
(() => {
  let saved;
  try {
    saved = globalThis.localStorage.getItem("linkforge.appearance");
  } catch {
    // Storage is optional.
  }
  const dark =
    saved === "dark" ||
    (saved !== "light" &&
      globalThis.matchMedia?.("(prefers-color-scheme: dark)").matches);
  globalThis.document.documentElement.dataset.theme = dark ? "dark" : "light";
})();
