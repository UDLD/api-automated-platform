import type { Doc } from "./api";
export type StepPath = (string | number)[];
export type Position = { path: StepPath; index: number };
export const stepLabels: Record<string, string> = {
  HTTP: "HTTP 请求",
  IF: "条件判断",
  FOREACH: "集合遍历",
  POLL: "条件轮询",
  SET_VARIABLE: "设置变量",
  WAIT: "等待",
  TERMINATE: "终止场景",
};
export function stepLocations(
  steps: Doc[],
  path: StepPath = [],
): { step: Doc; path: StepPath; parent: StepPath; index: number }[] {
  return steps.flatMap((step, index) => {
    const current = [...path, index];
    return [
      { step, path: current, parent: path, index },
      ...["then", "else", "children"].flatMap((key) =>
        stepLocations(step[key] || [], [...current, key]),
      ),
    ];
  });
}
export function arrayAt(steps: Doc[], path: StepPath): Doc[] {
  let value: any = steps;
  for (const key of path) value = value[key];
  return value;
}
export function changeAt(
  steps: Doc[],
  path: StepPath,
  edit: (array: Doc[]) => void,
): Doc[] {
  const copy = structuredClone(steps);
  let target: any = copy;
  for (const key of path) {
    if (target[key] === undefined) target[key] = [];
    target = target[key];
  }
  edit(target);
  return copy;
}
export function duplicateStep(step: Doc): Doc {
  const copy = structuredClone(step);
  const visit = (node: Doc) => {
    node.id = "step_" + crypto.randomUUID().slice(0, 8);
    for (const key of ["then", "else", "children"])
      (node[key] || []).forEach(visit);
  };
  visit(copy);
  return copy;
}
export type FlowNode = {
  id: string;
  x: number;
  y: number;
  width: number;
  height: number;
  type: string;
  title: string;
  subtitle?: string;
  stepId?: string;
  position?: Position;
  enabled?: boolean;
};
export type FlowEdge = {
  from: string;
  to: string;
  label?: string;
  side?: "left" | "right";
};
export function buildFlow(steps: Doc[]) {
  const nodes: FlowNode[] = [],
    edges: FlowEdge[] = [];
  const widthOf = (list: Doc[]): number =>
    Math.max(
      260,
      ...list.map((step) =>
        step.type === "IF"
          ? widthOf(step.then || []) + widthOf(step.else || []) + 80
          : ["FOREACH", "POLL"].includes(step.type)
            ? widthOf(step.children || []) + 140
            : 260,
      ),
    );
  const width = widthOf(steps) + 160;
  let counter = 0;
  const anchor = (
    type: string,
    x: number,
    y: number,
    title: string,
    position?: Position,
  ) => {
    const id = type + "_" + counter++;
    nodes.push({
      id,
      x,
      y,
      width: type === "JOIN" ? 14 : 180,
      height: type === "JOIN" ? 14 : 42,
      type,
      title,
      position,
    });
    return id;
  };
  const link = (
    from: string | undefined,
    to: string,
    label?: string,
    side?: "left" | "right",
  ) => {
    if (from) edges.push({ from, to, label, side });
  };
  function sequence(
    list: Doc[],
    x: number,
    y: number,
    path: StepPath,
  ): { first: string; last?: string; bottom: number } {
    if (!list.length) {
      const id = anchor("EMPTY", x, y, "＋ 添加步骤", { path, index: 0 });
      return { first: id, last: id, bottom: y + 62 };
    }
    let first = "",
      previous: string | undefined,
      bottom = y;
    list.forEach((step, index) => {
      const current = [...path, index];
      const id = step.id;
      nodes.push({
        id,
        x,
        y: bottom,
        width: 230,
        height: 70,
        type: step.type,
        title: step.name || stepLabels[step.type],
        stepId: id,
        enabled: step.enabled !== false,
        subtitle:
          step.type === "HTTP"
            ? step.apiId
              ? "接口 #" + step.apiId
              : "请选择接口"
            : step.type === "IF"
              ? step.condition?.operator || "配置判断条件"
              : step.type === "WAIT"
                ? (step.durationMs || 0) + " ms"
                : step.type === "TERMINATE"
                  ? step.result || "PASSED"
                  : step.type === "SET_VARIABLE"
                    ? "vars." + (step.name || "value")
                    : step.type === "POLL"
                      ? "最多 " + step.maxIterations + " 次"
                      : String(step.collection || "配置集合"),
      });
      if (!first) first = id;
      link(previous, id);
      const top = bottom;
      if (step.type === "IF") {
        const leftWidth = widthOf(step.then || []),
          rightWidth = widthOf(step.else || []);
        const left = sequence(
          step.then || [],
          x - (rightWidth + 80) / 2,
          top + 130,
          [...current, "then"],
        );
        const right = sequence(
          step.else || [],
          x + (leftWidth + 80) / 2,
          top + 130,
          [...current, "else"],
        );
        link(id, left.first, "成立");
        link(id, right.first, "不成立");
        bottom = Math.max(left.bottom, right.bottom) + 25;
        const join = anchor("JOIN", x, bottom, "");
        link(left.last, join);
        link(right.last, join);
        previous = left.last || right.last ? join : undefined;
        bottom += 70;
      } else if (["FOREACH", "POLL"].includes(step.type)) {
        const child = sequence(step.children || [], x, top + 130, [
          ...current,
          "children",
        ]);
        link(id, child.first, "执行子步骤");
        link(child.last, id, "继续循环", "right");
        bottom = child.bottom + 30;
        const join = anchor("JOIN", x, bottom, "");
        link(id, join, "结束循环", "left");
        previous = join;
        bottom += 70;
      } else {
        previous = step.type === "TERMINATE" ? undefined : id;
        bottom += 125;
      }
    });
    return { first, last: previous, bottom };
  }
  const start = anchor("START", width / 2, 35, "开始");
  const content = sequence(steps, width / 2, 125, []);
  link(start, content.first);
  const end = anchor("END", width / 2, content.bottom + 15, "结束");
  link(content.last, end);
  for (const node of nodes.filter((item) => item.type === "TERMINATE"))
    link(node.id, end, "终止", "right");
  return { nodes, edges, width, height: content.bottom + 95 };
}
