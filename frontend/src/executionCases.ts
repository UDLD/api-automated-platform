import type { Doc } from "./api";

export function executionCases(
  cases: Doc[],
  results: Doc[],
  runStatus: string,
): Doc[] {
  const active = ["QUEUED", "RUNNING"].includes(runStatus);
  return cases.map((item, index) => {
    const result = results.find(
      (value) => String(value.id) === String(item.id),
    );
    return {
      ...item,
      order: index + 1,
      executionStatus: result?.status || (active ? "PENDING" : "NOT_RUN"),
      error: result?.error || "",
      stepCount: result?.steps?.length || 0,
    };
  });
}
