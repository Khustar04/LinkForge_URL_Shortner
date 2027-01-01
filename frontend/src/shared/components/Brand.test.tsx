import { render, screen } from "@testing-library/react";
import { it, expect } from "vitest";
import { BrandMark, BrandLockup } from "./Brand";
it.each([false, true])(
  "names a standalone mark and hides repeated artwork (mono %s)",
  (monochrome) => {
    const { rerender } = render(<BrandMark monochrome={monochrome} />);
    expect(screen.getByRole("img", { name: "LinkForge" })).toBeVisible();
    rerender(<BrandLockup monochrome={monochrome} />);
    expect(screen.queryByRole("img")).toBeNull();
    expect(screen.getByText("LinkForge")).toBeVisible();
    expect(screen.getByText("Small links. Big possibilities.")).toBeVisible();
  },
);
