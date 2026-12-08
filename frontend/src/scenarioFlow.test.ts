import { describe, expect, it } from "vitest";
import {
  arrayAt,
  buildFlow,
  changeAt,
  duplicateStep,
  stepLocations,
} from "./scenarioFlow";
describe("scenario flow structure", () => {
  it("draws ordered steps, both condition branches and loop return edges", () => {
    const steps = [
      {
        id: "if",
        type: "IF",
        then: [{ id: "http", type: "HTTP" }],
        else: [
          {
            id: "loop",
            type: "FOREACH",
            children: [{ id: "wait", type: "WAIT" }],
          },
        ],
      },
      { id: "end", type: "TERMINATE" },
    ];
    const flow = buildFlow(steps);
    expect(flow.nodes.filter((n) => n.stepId).map((n) => n.stepId)).toEqual([
      "if",
      "http",
      "loop",
      "wait",
      "end",
    ]);
    expect(
      flow.edges.some(
        (e) => e.from === "if" && e.to === "http" && e.label === "成立",
      ),
    ).toBe(true);
    expect(
      flow.edges.some(
        (e) => e.from === "if" && e.to === "loop" && e.label === "不成立",
      ),
    ).toBe(true);
    expect(
      flow.edges.some(
        (e) => e.from === "wait" && e.to === "loop" && e.side === "right",
      ),
    ).toBe(true);
    const ids = new Set(flow.nodes.map((n) => n.id));
    expect(flow.edges.every((e) => ids.has(e.from) && ids.has(e.to))).toBe(
      true,
    );
    expect(flow.nodes.every((n) => n.x - n.width / 2 >= 0)).toBe(true);
  });
  it("inserts in an absent branch without mutating saved input", () => {
    const source = [{ id: "if", type: "IF" }];
    const next = changeAt(source, [0, "then"], (list) =>
      list.push({ id: "wait", type: "WAIT" }),
    );
    expect(arrayAt(next, [0, "then"])[0].id).toBe("wait");
    expect(source[0]).not.toHaveProperty("then");
    expect(
      stepLocations(next).find((item) => item.step.id === "wait")?.parent,
    ).toEqual([0, "then"]);
  });
  it("duplicates nested steps with independent IDs and preserves data", () => {
    const source = {
      id: "branch",
      type: "IF",
      then: [{ id: "request", type: "HTTP", apiId: 22 }],
      else: [],
    };
    const clone = duplicateStep(source);
    expect(clone.id).not.toBe(source.id);
    expect(clone.then[0].id).not.toBe(source.then[0].id);
    expect(clone.then[0].apiId).toBe(22);
    clone.then[0].apiId = 30;
    expect(source.then[0].apiId).toBe(22);
  });
  it("shows an empty insertion point and connects termination to global end", () => {
    expect(
      buildFlow([]).nodes.some(
        (node) => node.type === "EMPTY" && node.position?.path.length === 0,
      ),
    ).toBe(true);
    const flow = buildFlow([
      { id: "stop", type: "TERMINATE" },
      { id: "unreachable", type: "HTTP" },
    ]);
    const end = flow.nodes.find((node) => node.type === "END")!;
    expect(
      flow.edges.some((edge) => edge.from === "stop" && edge.to === end.id),
    ).toBe(true);
    expect(
      flow.edges.some(
        (edge) => edge.from === "stop" && edge.to === "unreachable",
      ),
    ).toBe(false);
  });
});
