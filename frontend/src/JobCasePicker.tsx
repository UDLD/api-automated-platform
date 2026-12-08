import { Alert, Empty, Select } from "antd";
import type { Doc } from "./api";
import { environmentLabel, supportedEnvironments } from "./environments";
export function JobCasePicker({
  ids,
  environmentCode,
  scenarios,
  projects,
  onChange,
}: {
  ids: number[];
  environmentCode?: string;
  scenarios: Doc[];
  projects: Doc[];
  onChange: (ids: number[]) => void;
}) {
  const projectName = (id: number) =>
    projects.find((p) => p.id === id)?.name || `项目 #${id}`;
  const unsupported = ids.filter((id) => {
    const scene = scenarios.find((s) => s.id === id);
    return (
      !scene || !supportedEnvironments(scene).includes(environmentCode || "")
    );
  });
  return (
    <>
      <label className="field">
        <span>选择用例（支持接口用例 / 场景，跨项目按顺序执行）</span>
        <Select
          aria-label="巡检用例多选"
          mode="multiple"
          showSearch
          optionFilterProp="label"
          value={ids}
          options={scenarios.map((scene) => ({
            value: scene.id,
            label: `[${scene.kind === "SIMPLE_CASE" ? "接口用例" : "场景"}] ${projectName(scene.projectId)} / ${scene.name} · #${scene.id}`,
            disabled: !supportedEnvironments(scene).includes(
              environmentCode || "",
            ),
          }))}
          onChange={onChange}
        />
      </label>
      {unsupported.length > 0 && (
        <Alert
          showIcon
          type="error"
          title={`所选用例不支持 ${environmentLabel(environmentCode)} 或不可用，请移除：${unsupported.map((id) => scenarios.find((s) => s.id === id)?.name || "#" + id).join("、")}`}
        />
      )}
      {!ids.length && (
        <Empty
          image={Empty.PRESENTED_IMAGE_SIMPLE}
          description="请选择支持当前执行环境的用例"
        />
      )}
    </>
  );
}
