import { createRef, useState } from "react";
import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { it, expect } from "vitest";
import {
  Input,
  Textarea,
  Select,
  Checkbox,
  RadioGroup,
  FormField,
} from "./Fields";
it("links unique stable labels and composes hints and errors without alerts", () => {
  const fields = (error: string) => (
    <>
      <span id="extra">Private</span>
      <FormField label="Alias" required hint="Choose carefully" error={error}>
        <Input aria-describedby="extra" />
      </FormField>
      <FormField label="Notes">
        <Textarea />
      </FormField>
    </>
  );
  const { rerender } = render(fields("Taken"));
  const alias = screen.getByRole("textbox", { name: "Alias" });
  expect(alias).toHaveAccessibleDescription("Private Choose carefully Taken");
  expect(alias).toBeInvalid();
  expect(alias).toBeRequired();
  expect(screen.getByLabelText("Notes").id).not.toBe(alias.id);
  expect(screen.queryByRole("alert")).toBeNull();
  const id = alias.id;
  rerender(fields(""));
  expect(alias.id).toBe(id);
  expect(alias).toHaveAccessibleDescription("Private Choose carefully");
});
it("keeps controlled password whitespace and forwards refs", async () => {
  const ref = createRef<HTMLInputElement>();
  function Password() {
    const [value, set] = useState("");
    return (
      <Input
        ref={ref}
        type="password"
        aria-label="Password"
        value={value}
        onChange={(e) => set(e.target.value)}
      />
    );
  }
  render(<Password />);
  await userEvent.type(screen.getByLabelText("Password"), "  pass  ");
  expect(ref.current).toHaveValue("  pass  ");
});
it("allows uncontrolled editing and protects readonly and disabled values", async () => {
  const user = userEvent.setup();
  render(
    <>
      <Textarea aria-label="Notes" defaultValue="Hi" />
      <Input readOnly aria-label="ID" value="a" />
      <Input disabled aria-label="Other" />
    </>,
  );
  await user.type(screen.getByLabelText("Notes"), "!");
  expect(screen.getByLabelText("Notes")).toHaveValue("Hi!");
  await user.type(screen.getByLabelText("ID"), "b");
  expect(screen.getByLabelText("ID")).toHaveValue("a");
  expect(screen.getByLabelText("Other")).toBeDisabled();
});
it("uses native select options and labels", async () => {
  render(
    <FormField label="Range">
      <Select>
        <option>Week</option>
        <option>Month</option>
      </Select>
    </FormField>,
  );
  const control = screen.getByRole("combobox", { name: "Range" });
  await userEvent.selectOptions(control, "Month");
  expect(control).toHaveValue("Month");
});
it("exposes mixed state and toggles through the label", async () => {
  render(<Checkbox label="All" indeterminate />);
  const box = screen.getByRole("checkbox");
  expect(box).toBePartiallyChecked();
  await userEvent.click(screen.getByText("All"));
  expect(box).toBeChecked();
  expect(box).not.toBePartiallyChecked();
});
const options = [
  { label: "First", value: "a" },
  { label: "Second", value: "b" },
];
it("keeps independent native groups and uncontrolled defaults", async () => {
  render(
    <>
      <RadioGroup legend="Left" options={options} defaultValue="a" />
      <RadioGroup legend="Right" options={options} defaultValue="b" />
    </>,
  );
  await userEvent.click(screen.getAllByLabelText("Second")[0]!);
  expect(screen.getAllByRole("radio", { checked: true })).toHaveLength(2);
  expect(screen.getByRole("group", { name: "Left" })).toBeVisible();
});
it("forwards controlled radio changes", async () => {
  function Group() {
    const [value, set] = useState("a");
    return (
      <RadioGroup
        legend="Mode"
        value={value}
        onChange={set}
        options={options}
      />
    );
  }
  render(<Group />);
  await userEvent.click(screen.getByLabelText("Second"));
  expect(screen.getByLabelText("Second")).toBeChecked();
  expect(screen.getByLabelText("First")).not.toBeChecked();
});
