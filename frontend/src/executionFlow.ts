import type { Doc } from "./api";
export type ExecutionNodeState = {
  status: string;
  count: number;
  failed: number;
};
export function executionStates(
  records: Doc[],
  runStatus: string,
): Record<string, ExecutionNodeState> {
  const groups: Record<string, Doc[]> = {};
  for (const record of records) (groups[record.id] ||= []).push(record);
  return Object.fromEntries(
    Object.entries(groups).map(([id, group]) => {
      const active = ["QUEUED", "RUNNING"].includes(runStatus);
      const status =
        active && group.some((item) => item.status === "RUNNING")
          ? "RUNNING"
          : group.some((item) => item.status === "FAILED")
            ? "FAILED"
            : group.some((item) => item.status === "INTERRUPTED")
              ? "INTERRUPTED"
              : group.some((item) => item.status === "CANCELED")
                ? "CANCELED"
                : group.some((item) => item.status === "RUNNING")
                  ? runStatus === "PASSED"
                    ? "SKIPPED"
                    : runStatus
                  : group.some((item) => item.status === "PASSED")
                    ? "PASSED"
                    : "SKIPPED";
      return [
        id,
        {
          status,
          count: group.length,
          failed: group.filter((item) => item.status === "FAILED").length,
        },
      ];
    }),
  );
}
export function currentStep(records: Doc[]): string | undefined {
  const running = records.filter((record) => record.status === "RUNNING");
  const parentKeys = new Set(
    running.map((record) => record.parent).filter(Boolean),
  );
  return running.filter((record) => !parentKeys.has(record.key)).at(-1)?.id;
}
export const executionLabels: Record<string, string> = {
  RUNNING: "执行中",
  PASSED: "成功",
  FAILED: "失败",
  CANCELED: "已取消",
  INTERRUPTED: "已中断",
  SKIPPED: "跳过",
  PENDING: "待执行",
  NOT_RUN: "未执行",
  DISABLED: "已停用",
};
