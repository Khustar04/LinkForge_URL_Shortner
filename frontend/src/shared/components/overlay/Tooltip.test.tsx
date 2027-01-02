import { render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { it, expect } from "vitest";
import { Tooltip } from "./Tooltip";
it("adds a keyboard description and restores it on Escape without moving focus", async () => {
  const user = userEvent.setup();
  render(
    <>
      <span id="note">Existing</span>
      <Tooltip text="Extra context">
        <button aria-describedby="note">Info</button>
      </Tooltip>
    </>,
  );
  await user.tab();
  const b = screen.getByRole("button");
  expect(b).toHaveAccessibleDescription("Existing Extra context");
  await user.keyboard("{Escape}");
  expect(b).toHaveFocus();
  expect(b).toHaveAccessibleDescription("Existing");
  expect(screen.queryByRole("tooltip")).toBeNull();
});
it("stays open over the portal and closes when the pointer leaves", async () => {
  const user = userEvent.setup();
  render(
    <Tooltip text="Details">
      <button>Info</button>
    </Tooltip>,
  );
  await user.hover(screen.getByRole("button"));
  await user.hover(screen.getByRole("tooltip"));
  expect(screen.getByRole("tooltip")).toBeInTheDocument();
  await user.unhover(screen.getByRole("tooltip"));
  await waitFor(() => expect(screen.queryByRole("tooltip")).toBeNull());
});
