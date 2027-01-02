import { render, screen } from "@testing-library/react";
import { it, expect } from "vitest";
import { Illustration } from "./Illustration";
const asset = { src: "/favicon.svg", width: 80, height: 80 };
it("reserves space and lazy loads an informative local illustration", () => {
  render(<Illustration {...asset} alt="LinkForge mark" />);
  const image = screen.getByRole("img", { name: "LinkForge mark" });
  expect(image).toHaveAttribute("width", "80");
  expect(image).toHaveAttribute("height", "80");
  expect(image).toHaveAttribute("loading", "lazy");
  expect(image).toHaveClass("max-w-full", "h-auto");
});
it("keeps an eager decorative illustration out of the accessible name", () => {
  render(<Illustration {...asset} decorative loading="eager" />);
  expect(screen.queryByRole("img")).toBeNull();
  expect(screen.getByAltText("")).toHaveAttribute("loading", "eager");
});
it.each(["//outside.test/x", "https://outside.test/x", "/../outside"])(
  "rejects unsafe source %s",
  (src) => {
    expect(() =>
      render(<Illustration {...asset} src={src} decorative />),
    ).toThrow("local illustration");
  },
);
it("rejects blank informative text", () => {
  expect(() => render(<Illustration {...asset} alt=" " />)).toThrow(
    "description",
  );
});
it("rejects invalid dimensions", () => {
  expect(() =>
    render(<Illustration {...asset} height={0} decorative />),
  ).toThrow("size");
});
