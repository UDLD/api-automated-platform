import { useEffect, useRef, useState } from "react";
import { Button, Space } from "antd";
import { AimOutlined, MinusOutlined, PlusOutlined } from "@ant-design/icons";
import { buildFlow, type Position } from "./scenarioFlow";
import { executionLabels, type ExecutionNodeState } from "./executionFlow";
import type { Doc } from "./api";
export function ScenarioFlowCanvas({
  steps,
  selected,
  onSelect,
  onInsert,
  execution,
  executionFinished = false,
}: {
  steps: Doc[];
  selected?: string;
  onSelect: (id: string) => void;
  onInsert: (position: Position) => void;
  execution?: Record<string, ExecutionNodeState>;
  executionFinished?: boolean;
}) {
  const graph = buildFlow(steps);
  const [zoom, setZoom] = useState(0.9);
  const viewport = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const node = graph.nodes.find(
      (item) => item.stepId && item.stepId === selected,
    );
    if (node && viewport.current) {
      viewport.current.scrollTo(
        Math.max(0, node.x * zoom - viewport.current.clientWidth / 2),
        Math.max(0, node.y * zoom - 120),
      );
    }
  }, [selected]);
  const byId = new Map(graph.nodes.map((node) => [node.id, node]));
  return (
    <div className="flow-viewport" ref={viewport}>
      <svg
        className="flow-svg"
        width={graph.width * zoom}
        height={graph.height * zoom}
        viewBox={`0 0 ${graph.width} ${graph.height}`}
        aria-label="场景步骤流程图"
      >
        <defs>
          <marker
            id="flow-arrow"
            viewBox="0 0 10 10"
            refX="9"
            refY="5"
            markerWidth="6"
            markerHeight="6"
            orient="auto-start-reverse"
          >
            <path d="M 0 0 L 10 5 L 0 10 z" fill="#91a1b5" />
          </marker>
        </defs>
        {graph.edges.map((edge, index) => {
          const from = byId.get(edge.from)!,
            to = byId.get(edge.to)!;
          let path: string, labelX: number, labelY: number;
          if (edge.side) {
            const side = edge.side === "right" ? 1 : -1;
            const outer = from.x + side * (graph.width / 2 > 400 ? 190 : 165);
            const sx = from.x + (side * from.width) / 2,
              sy = from.y + from.height / 2;
            const tx = to.x + (side * to.width) / 2,
              ty = to.y + to.height / 2;
            path = `M ${sx} ${sy} H ${outer} V ${ty} H ${tx}`;
            labelX = outer + side * 8;
            labelY = (sy + ty) / 2;
          } else {
            const sy = from.y + from.height,
              ty = to.y;
            const middle = (sy + ty) / 2;
            path = `M ${from.x} ${sy} V ${middle} H ${to.x} V ${ty}`;
            labelX = (from.x + to.x) / 2 + 8;
            labelY = middle - 8;
          }
          return (
            <g key={index}>
              <path
                className="flow-edge"
                d={path}
                markerEnd="url(#flow-arrow)"
              />
              {edge.label && (
                <text className="flow-edge-label" x={labelX} y={labelY}>
                  {edge.label}
                </text>
              )}
            </g>
          );
        })}
        {graph.nodes.map((node) => (
          <g
            key={node.id}
            role={
              node.stepId || (!execution && node.position)
                ? "button"
                : undefined
            }
            tabIndex={
              node.stepId || (!execution && node.position) ? 0 : undefined
            }
            aria-label={
              node.title +
              (node.stepId ? (execution ? "，查看执行详情" : "，编辑步骤") : "")
            }
            className={`flow-node ${execution && node.stepId ? "execution-" + (node.enabled === false ? "DISABLED" : execution[node.stepId]?.status || (executionFinished ? "NOT_RUN" : "PENDING")).toLowerCase() : ""} flow-node-${node.type.toLowerCase()} ${node.stepId && selected === node.stepId ? "is-selected" : ""} ${node.enabled === false ? "is-disabled" : ""}`}
            transform={`translate(${node.x - node.width / 2},${node.y})`}
            onClick={() =>
              node.stepId
                ? onSelect(node.stepId)
                : !execution && node.position && onInsert(node.position)
            }
            onKeyDown={(event) => {
              if (event.key === "Enter" || event.key === " ") {
                event.preventDefault();
                node.stepId
                  ? onSelect(node.stepId)
                  : !execution && node.position && onInsert(node.position);
              }
            }}
          >
            <title>
              {node.title + (node.subtitle ? " · " + node.subtitle : "")}
            </title>
            {node.type === "IF" ? (
              <path
                className="flow-node-shape"
                d={`M 20 0 H ${node.width - 20} L ${node.width} 35 L ${node.width - 20} 70 H 20 L 0 35 Z`}
              />
            ) : (
              <rect
                className="flow-node-shape"
                width={node.width}
                height={node.height}
                rx={
                  ["START", "END", "TERMINATE"].includes(node.type)
                    ? 22
                    : node.type === "JOIN"
                      ? 7
                      : 8
                }
              />
            )}
            {node.type !== "JOIN" && (
              <>
                <text
                  className="flow-node-title"
                  x={node.width / 2}
                  y={node.subtitle ? 28 : 26}
                  textAnchor="middle"
                >
                  {execution && node.position
                    ? "空分支"
                    : node.title.length > 18
                      ? node.title.slice(0, 18) + "…"
                      : node.title}
                </text>
                {node.subtitle && (
                  <text
                    className="flow-node-subtitle"
                    x={node.width / 2}
                    y={49}
                    textAnchor="middle"
                  >
                    {execution && node.stepId
                      ? `${executionLabels[node.enabled === false ? "DISABLED" : execution[node.stepId]?.status || (executionFinished ? "NOT_RUN" : "PENDING")]} · ${execution[node.stepId]?.count || 0} 次`
                      : node.subtitle.length > 28
                        ? node.subtitle.slice(0, 28) + "…"
                        : node.subtitle}
                  </text>
                )}
              </>
            )}
          </g>
        ))}
      </svg>
      <div className="flow-zoom">
        <Space.Compact>
          <Button
            aria-label="缩小流程图"
            icon={<MinusOutlined />}
            onClick={() => setZoom((value) => Math.max(0.35, value - 0.1))}
          />
          <Button onClick={() => setZoom(1)}>{Math.round(zoom * 100)}%</Button>
          <Button
            aria-label="放大流程图"
            icon={<PlusOutlined />}
            onClick={() => setZoom((value) => Math.min(1.5, value + 0.1))}
          />
          <Button
            icon={<AimOutlined />}
            onClick={() => {
              setZoom(
                Math.min(
                  1,
                  Math.max(
                    0.35,
                    ((viewport.current?.clientWidth || 800) - 40) / graph.width,
                  ),
                ),
              );
              viewport.current?.scrollTo(0, 0);
            }}
          >
            适应
          </Button>
        </Space.Compact>
      </div>
    </div>
  );
}
