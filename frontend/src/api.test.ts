import { describe, it, expect } from "vitest";
import { newStep } from "./StepsEditor";
import { time, labels } from "./api";
describe("scenario editor contracts", () => {
  it("creates bounded poll and independent nested branches", () => {
    const poll = newStep("POLL");
    expect(poll.maxIterations).toBeLessThanOrEqual(100);
    expect(poll.timeoutMs).toBeGreaterThan(0);
    const a = newStep("IF"),
      b = newStep("IF");
    a.then.push(newStep("WAIT"));
    expect(b.then).toHaveLength(0);
    expect(a.id).not.toEqual(b.id);
  });
  it("creates HTTP assertions and variable-aware loops", () => {
    expect(newStep().assertions).toContainEqual({
      source: "STATUS",
      operator: "EQ",
      expected: 200,
    });
    expect(newStep("FOREACH").collection).toBe("${vars.items}");
  });
  it("handles absent timestamps and status labels", () => {
    expect(time()).toBe("—");
    expect(labels.INTERRUPTED).toBe("已中断");
  });
});
