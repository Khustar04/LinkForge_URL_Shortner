import { expect, it } from "vitest";
import { target } from "./proxy";
it("defaults to local Spring", () =>
  expect(target()).toBe("http://127.0.0.1:8080"));
it.each([
  "https://example.com",
  "http://127.0.0.1:8080@evil.example",
  "http://localhost:7777",
  "//evil.test",
  "http://127.0.0.1:8080/other",
])("rejects %s", (value) => expect(() => target(value)).toThrow());
