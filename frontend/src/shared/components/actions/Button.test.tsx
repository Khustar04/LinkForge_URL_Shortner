import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { expect, it, vi } from "vitest";
import { Button, IconButton } from "./Button";
it("requires explicit submit and activates a default action by keyboard", async () => {
  const user = userEvent.setup(),
    action = vi.fn(),
    submit = vi.fn();
  render(
    <form
      onSubmit={(e) => {
        e.preventDefault();
        submit();
      }}
    >
      <Button leading="+" trailing="!" onClick={action}>
        Add
      </Button>
      <Button type="submit">Save</Button>
    </form>,
  );
  await user.tab();
  await user.keyboard("{Enter}");
  expect(action).toHaveBeenCalledOnce();
  expect(submit).not.toHaveBeenCalled();
  await user.click(screen.getByRole("button", { name: "Save" }));
  expect(submit).toHaveBeenCalledOnce();
});
it("keeps the busy name and prevents duplicate or disabled activation", async () => {
  const action = vi.fn(),
    user = userEvent.setup();
  render(
    <>
      <Button loading onClick={action}>
        Saving
      </Button>
      <Button disabled onClick={action}>
        Wait
      </Button>
    </>,
  );
  expect(
    screen.getByRole("button", { name: "Saving", busy: true }),
  ).toBeDisabled();
  for (const b of screen.getAllByRole("button")) await user.click(b);
  expect(action).not.toHaveBeenCalled();
});
it("names the icon action once and hides decorative content", () => {
  render(
    <IconButton label="Copy">
      <svg role="img" aria-label="Sheets" />
    </IconButton>,
  );
  expect(screen.getByRole("button", { name: "Copy" })).toBeEnabled();
  expect(screen.queryByRole("img")).toBeNull();
});
