import { describe, expect, it } from "vitest";
import { executionCases } from "./executionCases";
describe("Job case result list", () => {
  const cases = [
    { id: 1, name: "接口用例", kind: "SIMPLE_CASE" },
    { id: 2, name: "场景用例", kind: "SCENARIO" },
  ];
  it("keeps every snapshot case even when fail-fast leaves a case unstarted", () => {
    const rows = executionCases(
      cases,
      [{ id: 1, status: "FAILED", error: "断言失败", steps: [{ id: "http" }] }],
      "FAILED",
    );
    expect(rows).toHaveLength(2);
    expect(rows[0]).toMatchObject({
      executionStatus: "FAILED",
      error: "断言失败",
      stepCount: 1,
    });
    expect(rows[1].executionStatus).toBe("NOT_RUN");
  });
  it("marks unstarted cases pending during the run and matches numeric/string IDs", () => {
    const rows = executionCases(
      cases,
      [{ id: "1", status: "PASSED" }],
      "RUNNING",
    );
    expect(rows.map((r) => r.executionStatus)).toEqual(["PASSED", "PENDING"]);
    expect(
      rows.filter((r) => r.executionStatus === "PASSED").map((r) => r.id),
    ).toEqual([1]);
    expect(cases[0]).not.toHaveProperty("executionStatus");
  });
});
