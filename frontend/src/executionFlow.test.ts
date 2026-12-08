import { describe, expect, it } from "vitest";
import { currentStep, executionStates } from "./executionFlow";
describe("execution flow aggregation", () => {
  it("follows the deepest running leaf, not its enclosing control step", () => {
    expect(
      currentStep([
        { id: "if", key: "a", status: "RUNNING" },
        { id: "loop", key: "b", parent: "a", status: "RUNNING" },
        { id: "http", key: "c", parent: "b", status: "RUNNING" },
      ]),
    ).toBe("http");
  });
  it("counts iterations and preserves an earlier failure after later success", () => {
    const states = executionStates(
      [
        { id: "http", status: "FAILED" },
        { id: "http", status: "PASSED" },
        { id: "http", status: "RUNNING" },
      ],
      "RUNNING",
    );
    expect(states.http).toEqual({ status: "RUNNING", count: 3, failed: 1 });
    expect(
      executionStates(
        [
          { id: "http", status: "FAILED" },
          { id: "http", status: "PASSED" },
        ],
        "FAILED",
      ).http.status,
    ).toBe("FAILED");
  });
  it("never leaves stale blue nodes after cancellation or interruption", () => {
    expect(
      executionStates([{ id: "wait", status: "RUNNING" }], "INTERRUPTED").wait
        .status,
    ).toBe("INTERRUPTED");
    expect(
      executionStates([{ id: "wait", status: "RUNNING" }], "CANCELED").wait
        .status,
    ).toBe("CANCELED");
    expect(executionStates([], "PASSED")).toEqual({});
  });
});
