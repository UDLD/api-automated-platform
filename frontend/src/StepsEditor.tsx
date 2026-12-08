import {
  Button,
  Input,
  InputNumber,
  Select,
  Space,
  Collapse,
  Alert,
} from "antd";
import {
  PlusOutlined,
  DeleteOutlined,
  ArrowUpOutlined,
  ArrowDownOutlined,
} from "@ant-design/icons";
import type { Doc } from "./api";
import { HttpRequestPicker } from "./HttpRequestPicker";
const types: Record<string, string> = {
  HTTP: "HTTP 请求",
  IF: "条件判断",
  FOREACH: "集合遍历",
  POLL: "条件轮询",
  SET_VARIABLE: "设置变量",
  WAIT: "等待",
  TERMINATE: "终止场景",
};
export function newStep(type = "HTTP"): Doc {
  return {
    id: "step_" + crypto.randomUUID().slice(0, 8),
    type,
    ...(type === "HTTP"
      ? {
          assertions: [{ source: "STATUS", operator: "EQ", expected: 200 }],
          extract: [],
          overrides: {},
        }
      : type === "IF"
        ? {
            condition: { operator: "EXISTS", left: "${vars.token}" },
            then: [],
            else: [],
          }
        : type === "FOREACH"
          ? { collection: "${vars.items}", children: [] }
          : type === "POLL"
            ? {
                maxIterations: 10,
                timeoutMs: 30000,
                intervalMs: 1000,
                until: {
                  operator: "EQ",
                  left: "${vars.status}",
                  right: "PAID",
                },
                children: [],
              }
            : type === "SET_VARIABLE"
              ? { name: "value", value: "" }
              : type === "WAIT"
                ? { durationMs: 1000 }
                : { result: "PASSED" }),
  };
}
export function JsonField({
  value,
  onChange,
  label,
}: {
  value: any;
  onChange: (v: any) => void;
  label?: string;
}) {
  return (
    <label className="field">
      <span>{label}</span>
      <Input.TextArea
        key={JSON.stringify(value)}
        defaultValue={JSON.stringify(value, null, 2)}
        autoSize={{ minRows: 3, maxRows: 15 }}
        className="code-input"
        onBlur={(e) => {
          try {
            onChange(JSON.parse(e.target.value));
            e.target.setCustomValidity("");
          } catch {
            e.target.setCustomValidity("请输入有效 JSON");
            e.target.reportValidity();
          }
        }}
      />
    </label>
  );
}
export function StepsEditor({
  value,
  onChange,
  projectId,
  depth = 0,
}: {
  value: Doc[];
  onChange: (v: Doc[]) => void;
  projectId?: number;
  depth?: number;
}) {
  const change = (i: number, patch: Doc) =>
    onChange(value.map((s, n) => (n === i ? { ...s, ...patch } : s)));
  const move = (i: number, d: number) => {
    const copy = [...value];
    [copy[i], copy[i + d]] = [copy[i + d], copy[i]];
    onChange(copy);
  };
  return (
    <div className="steps-editor">
      {!value.length && (
        <div className="empty-step">添加步骤，开始编排业务流程</div>
      )}
      <Collapse
        items={value.map((s, i) => ({
          key: s.id,
          label: (
            <Space>
              <span className="step-number">{i + 1}</span>
              <b>{s.name || types[s.type]}</b>
              <span className="muted">{s.id}</span>
            </Space>
          ),
          extra: (
            <Space onClick={(e) => e.stopPropagation()}>
              <Button
                aria-label="上移"
                size="small"
                icon={<ArrowUpOutlined />}
                disabled={i === 0}
                onClick={() => move(i, -1)}
              />
              <Button
                aria-label="下移"
                size="small"
                icon={<ArrowDownOutlined />}
                disabled={i === value.length - 1}
                onClick={() => move(i, 1)}
              />
              <Button
                aria-label="删除步骤"
                danger
                size="small"
                icon={<DeleteOutlined />}
                onClick={() => onChange(value.filter((_, n) => n !== i))}
              />
            </Space>
          ),
          children: (
            <div className="step-fields">
              <div className="form-grid">
                <label className="field">
                  <span>步骤名称</span>
                  <Input
                    value={s.name}
                    onChange={(e) => change(i, { name: e.target.value })}
                  />
                </label>
                <label className="field">
                  <span>失败后</span>
                  <Select
                    value={s.onFailure || "STOP"}
                    onChange={(v) => change(i, { onFailure: v })}
                    options={[
                      { value: "STOP", label: "停止场景" },
                      { value: "CONTINUE", label: "继续执行（仍记录失败）" },
                    ]}
                  />
                </label>
              </div>
              {s.type === "HTTP" && (
                <>
                  <HttpRequestPicker
                    step={s}
                    scenarioProjectId={projectId}
                    onChange={(patch) => change(i, patch)}
                  />
                  <JsonField
                    label="请求覆盖（headers / query / body）"
                    value={s.overrides || {}}
                    onChange={(v) => change(i, { overrides: v })}
                  />
                  <JsonField
                    label="提取变量：name、source、path"
                    value={s.extract || []}
                    onChange={(v) => change(i, { extract: v })}
                  />
                  <JsonField
                    label="断言：source、operator、expected"
                    value={s.assertions || []}
                    onChange={(v) => change(i, { assertions: v })}
                  />
                </>
              )}
              {s.type === "SET_VARIABLE" && (
                <>
                  <Input
                    addonBefore="变量名"
                    value={s.name}
                    onChange={(e) => change(i, { name: e.target.value })}
                  />
                  <JsonField
                    label="变量值（支持变量引用）"
                    value={s.value}
                    onChange={(v) => change(i, { value: v })}
                  />
                </>
              )}
              {s.type === "WAIT" && (
                <InputNumber
                  addonBefore="等待毫秒"
                  min={0}
                  max={60000}
                  value={s.durationMs}
                  onChange={(v) => change(i, { durationMs: v })}
                />
              )}
              {s.type === "TERMINATE" && (
                <Select
                  value={s.result}
                  onChange={(v) => change(i, { result: v })}
                  options={["PASSED", "FAILED", "SKIPPED"].map((v) => ({
                    value: v,
                    label: v,
                  }))}
                />
              )}
              {s.type === "IF" && (
                <>
                  <JsonField
                    label="判断条件"
                    value={s.condition}
                    onChange={(v) => change(i, { condition: v })}
                  />
                  <h4>条件成立</h4>
                  <StepsEditor
                    value={s.then || []}
                    onChange={(v) => change(i, { then: v })}
                    projectId={projectId}
                    depth={depth + 1}
                  />
                  <h4>条件不成立</h4>
                  <StepsEditor
                    value={s.else || []}
                    onChange={(v) => change(i, { else: v })}
                    projectId={projectId}
                    depth={depth + 1}
                  />
                </>
              )}
              {s.type === "FOREACH" && (
                <Input
                  addonBefore="集合"
                  value={s.collection}
                  onChange={(e) => change(i, { collection: e.target.value })}
                />
              )}
              {s.type === "POLL" && (
                <>
                  <Space wrap>
                    <InputNumber
                      addonBefore="最大次数"
                      value={s.maxIterations}
                      min={1}
                      max={100}
                      onChange={(v) => change(i, { maxIterations: v })}
                    />
                    <InputNumber
                      addonBefore="间隔 ms"
                      value={s.intervalMs}
                      min={0}
                      max={60000}
                      onChange={(v) => change(i, { intervalMs: v })}
                    />
                    <InputNumber
                      addonBefore="总超时 ms"
                      value={s.timeoutMs}
                      min={1}
                      max={600000}
                      onChange={(v) => change(i, { timeoutMs: v })}
                    />
                  </Space>
                  <JsonField
                    label="退出条件"
                    value={s.until}
                    onChange={(v) => change(i, { until: v })}
                  />
                </>
              )}
              {["FOREACH", "POLL"].includes(s.type) && (
                <>
                  <h4>循环步骤</h4>
                  <StepsEditor
                    value={s.children || []}
                    onChange={(v) => change(i, { children: v })}
                    projectId={projectId}
                    depth={depth + 1}
                  />
                </>
              )}
            </div>
          ),
        }))}
      />
      {depth < 10 ? (
        <Select
          className="add-step"
          value={undefined}
          placeholder={
            <>
              <PlusOutlined /> 添加步骤
            </>
          }
          options={Object.entries(types).map(([value, label]) => ({
            value,
            label,
          }))}
          onChange={(type) => onChange([...value, newStep(type)])}
        />
      ) : (
        <Alert type="warning" title="已达到最大嵌套深度" />
      )}
    </div>
  );
}
