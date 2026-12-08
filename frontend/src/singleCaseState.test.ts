import { describe, expect, it } from "vitest";
import { reconcileEnvironment, displayValue } from "./singleCaseState";
describe("single case editing state", () => {
  it("keeps a supported environment and immediately replaces a removed one", () => {
    expect(reconcileEnvironment(["Test", "Pre"], "Pre")).toBe("Pre");
    expect(reconcileEnvironment(["Pre"], "Test")).toBe("Pre");
    expect(reconcileEnvironment([], "Test")).toBeUndefined();
    expect(reconcileEnvironment(["Pro"], undefined)).toBe("Pro");
  });
  it("displays text, JSON, false and null without losing their meaning", () => {
    expect(displayValue("Unauthorized")).toBe("Unauthorized");
    expect(displayValue(false)).toBe("false");
    expect(displayValue(null)).toBe("null");
    expect(displayValue(undefined)).toBe("—");
    expect(JSON.parse(displayValue({ ok: true }))).toEqual({ ok: true });
  });
});
