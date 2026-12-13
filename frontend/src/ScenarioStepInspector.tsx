import { Button, Input, InputNumber, Select, Space, Switch } from "antd";
import { HttpRequestPicker } from "./HttpRequestPicker";
import { JsonField } from "./StepsEditor";
import { stepLabels } from "./scenarioFlow";
import type { Doc } from "./api";
import { AccountPicker } from "./AccountPicker";
export function ScenarioStepInspector({
  step,
  projectId,
  onChange,
  onBranch,
}: {
  step: Doc;
  projectId?: number;
  onChange: (patch: Doc) => void;
  onBranch: (key: string) => void;
}) {
  return (
    <div className="flow-inspector-fields">
      <div className="flow-inspector-heading">
        <h3>{stepLabels[step.type]}</h3>
        <Switch
          checked={step.enabled !== false}
          checkedChildren="启用"
          unCheckedChildren="停用"
          onChange={(enabled) => onChange({ enabled })}
        />
      </div>
      <label className="field">
        <span>{step.type === "SET_VARIABLE" ? "变量名" : "步骤名称"}</span>
        <Input
          value={step.name || ""}
          onChange={(e) => onChange({ name: e.target.value })}
        />
      </label>
      <label className="field">
        <span>失败处理</span>
        <Select
          style={{ width: "100%" }}
          value={step.onFailure || "STOP"}
          options={[
            { value: "STOP", label: "停止场景" },
            { value: "CONTINUE", label: "继续执行，仍记录失败" },
          ]}
          onChange={(onFailure) => onChange({ onFailure })}
        />
      </label>
      {step.type === "HTTP" && (
        <>
          <HttpRequestPicker
            suggestName
            step={step}
            scenarioProjectId={projectId}
            onChange={onChange}
          />
          <AccountPicker
            projectId={step.projectId || projectId}
            value={step.accountName}
            onChange={(accountName) => onChange({ accountName })}
          />
          <JsonField
            label="请求覆盖（headers / query / body）"
            value={step.overrides || {}}
            onChange={(overrides) => onChange({ overrides })}
          />
          <JsonField
            label="变量提取"
            value={step.extract || []}
            onChange={(extract) => onChange({ extract })}
          />
          <JsonField
            label="断言"
            value={step.assertions || []}
            onChange={(assertions) => onChange({ assertions })}
          />
        </>
      )}
      {step.type === "SET_VARIABLE" && (
        <JsonField
          label="变量值"
          value={step.value ?? null}
          onChange={(value) => onChange({ value })}
        />
      )}
      {step.type === "WAIT" && (
        <label className="field">
          <span>等待时间（毫秒）</span>
          <InputNumber
            min={0}
            max={60000}
            value={step.durationMs}
            onChange={(durationMs) => onChange({ durationMs })}
          />
        </label>
      )}
      {step.type === "TERMINATE" && (
        <label className="field">
          <span>结束状态</span>
          <Select
            style={{ width: "100%" }}
            value={step.result || "PASSED"}
            options={[
              { value: "PASSED", label: "成功" },
              { value: "FAILED", label: "失败" },
              { value: "SKIPPED", label: "跳过" },
            ]}
            onChange={(result) => onChange({ result })}
          />
        </label>
      )}
      {step.type === "IF" && (
        <>
          <JsonField
            label="判断条件"
            value={step.condition}
            onChange={(condition) => onChange({ condition })}
          />
          <Space wrap>
            <Button onClick={() => onBranch("then")}>添加成立分支步骤</Button>
            <Button onClick={() => onBranch("else")}>添加不成立分支步骤</Button>
          </Space>
        </>
      )}
      {step.type === "FOREACH" && (
        <>
          <JsonField
            label="遍历集合（数组或变量引用）"
            value={step.collection}
            onChange={(collection) => onChange({ collection })}
          />
          <label className="field">
            <span>当前项变量名</span>
            <Input
              value={step.itemName || "item"}
              onChange={(e) => onChange({ itemName: e.target.value })}
            />
          </label>
          <label className="field">
            <span>索引变量名</span>
            <Input
              value={step.indexName || "index"}
              onChange={(e) => onChange({ indexName: e.target.value })}
            />
          </label>
        </>
      )}
      {step.type === "POLL" && (
        <>
          <label className="field">
            <span>最大次数</span>
            <InputNumber
              min={1}
              max={100}
              value={step.maxIterations}
              onChange={(maxIterations) => onChange({ maxIterations })}
            />
          </label>
          <label className="field">
            <span>轮询间隔（毫秒）</span>
            <InputNumber
              min={0}
              max={60000}
              value={step.intervalMs}
              onChange={(intervalMs) => onChange({ intervalMs })}
            />
          </label>
          <label className="field">
            <span>总超时（毫秒）</span>
            <InputNumber
              min={1}
              max={600000}
              value={step.timeoutMs}
              onChange={(timeoutMs) => onChange({ timeoutMs })}
            />
          </label>
          <JsonField
            label="退出条件"
            value={step.until}
            onChange={(until) => onChange({ until })}
          />
        </>
      )}
      {["FOREACH", "POLL"].includes(step.type) && (
        <Button onClick={() => onBranch("children")}>添加循环内步骤</Button>
      )}
      <p className="muted small" style={{ marginTop: 20 }}>
        步骤 ID：{step.id}
      </p>
    </div>
  );
}
