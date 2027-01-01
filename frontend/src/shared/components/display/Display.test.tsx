import { fireEvent, render, screen } from "@testing-library/react";
import { it, expect } from "vitest";
import { Avatar, Badge, Divider, Card, MetricCard } from "./Display";
it("composes passive cards around real actions and text statuses", () => {
  render(
    <Card header={<h2>Links</h2>} footer={<a href="/">Home</a>}>
      <Badge tone="success">Active</Badge>
    </Card>,
  );
  expect(screen.getByRole("heading")).toHaveTextContent("Links");
  expect(screen.getByText("Active")).toBeVisible();
  expect(screen.getByRole("link")).toHaveTextContent("Home");
  expect(screen.queryByRole("button")).toBeNull();
});
it("distinguishes unavailable metrics from true zero", () => {
  render(
    <>
      <MetricCard label="Count" value={0} />
      <MetricCard label="Daily" value={null} description="No report" />
    </>,
  );
  expect(screen.getByText("0")).toBeVisible();
  expect(screen.getByText("No data")).toBeVisible();
  expect(screen.getByText("No report")).toBeVisible();
});
it("excludes decorative rules and exposes vertical orientation", () => {
  render(
    <>
      <Divider decorative />
      <Divider vertical />
    </>,
  );
  expect(screen.getByRole("separator")).toHaveAttribute(
    "aria-orientation",
    "vertical",
  );
});
it("keeps a Unicode grapheme and last initial and rejects external images", () => {
  const { container } = render(
    <Avatar name="👩‍💻 Lina 王" src="//example.org/a.png" />,
  );
  expect(container.querySelector("img")).toBeNull();
  expect(screen.getByRole("img")).toHaveTextContent("👩‍💻王");
});
it("falls back on load error and suppresses repeated announcements", () => {
  const { container, rerender } = render(
    <Avatar name="Kai Li" src="/avatars/k.webp" />,
  );
  const picture = container.querySelector("img");
  if (!picture) throw Error("Expected local image");
  fireEvent.error(picture);
  expect(screen.getByRole("img")).toHaveTextContent("KL");
  rerender(<Avatar name="" decorative />);
  expect(screen.queryByRole("img")).toBeNull();
  expect(screen.getByText("?")).toBeVisible();
});
