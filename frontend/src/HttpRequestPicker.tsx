import { Alert, Select } from "antd";
import { useQuery } from "@tanstack/react-query";
import { api, type Doc } from "./api";
export function HttpRequestPicker({
  step,
  onChange,
  scenarioProjectId,
  suggestName = false,
}: {
  step: Doc;
  onChange: (patch: Doc) => void;
  scenarioProjectId?: number;
  suggestName?: boolean;
}) {
  const projectId = step.projectId || scenarioProjectId;
  const projects = useQuery<Doc[]>({
    queryKey: ["projects"],
    queryFn: () => api("/projects"),
  });
  const interfaces = useQuery<Doc[]>({
    queryKey: ["http-apis", projectId],
    queryFn: () => api(`/apis?projectId=${projectId}`),
    enabled: !!projectId,
  });
  const crossProject = !!projectId && projectId !== scenarioProjectId;
  return (
    <>
      <div className="form-grid">
        <label className="field">
          <span>接口所属项目</span>
          <Select
            aria-label="HTTP 接口所属项目"
            showSearch
            optionFilterProp="label"
            value={projectId}
            placeholder="选择项目"
            options={projects.data?.map((p) => ({
              value: p.id,
              label: p.name,
            }))}
            onChange={(v) =>
              onChange({
                projectId: v,
                apiId: undefined,
                environmentId: undefined,
                accountName: undefined,
              })
            }
          />
        </label>
        <label className="field">
          <span>HTTP 接口</span>
          <Select
            aria-label="HTTP 接口"
            showSearch
            optionFilterProp="label"
            disabled={!projectId}
            value={step.apiId}
            placeholder="选择接口，保存后即可使用"
            options={interfaces.data?.map((a) => ({
              value: a.id,
              label: `${a.document.method} ${a.document.path} · ${a.name}`,
            }))}
            onChange={(v) =>
              onChange({
                projectId,
                apiId: v,
                accountName: undefined,
                ...(suggestName && !step.name
                  ? { name: interfaces.data?.find((api) => api.id === v)?.name }
                  : {}),
              })
            }
          />
        </label>
      </div>
      {crossProject && (
        <Alert
          type="info"
          showIcon
          title="跨项目请求自动使用接口所属项目中与本次执行相同的 Test / Pre / Pro / Res 环境。"
        />
      )}
      {interfaces.error && (
        <Alert type="error" title={interfaces.error?.message} />
      )}
    </>
  );
}
