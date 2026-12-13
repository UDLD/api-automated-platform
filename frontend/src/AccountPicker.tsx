import { useEffect, useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { Alert, Select, Space } from "antd";
import { api, type Doc } from "./api";
import { environmentOptions } from "./environments";
export function AccountPicker({
  projectId,
  value,
  onChange,
  environmentCode,
  inherit = true,
}: {
  projectId?: number;
  value?: string;
  onChange: (value: string | undefined) => void;
  environmentCode?: string;
  inherit?: boolean;
}) {
  const [preview, setPreview] = useState(environmentCode || "Test");
  useEffect(() => {
    if (environmentCode) setPreview(environmentCode);
  }, [environmentCode]);
  const environments = useQuery<Doc[]>({
    queryKey: [projectId, "environments"],
    queryFn: () => api(`/projects/${projectId}/environments`),
    enabled: !!projectId,
  });
  const env = environments.data?.find((e) => e.code === preview);
  const accounts = useQuery<Doc[]>({
    queryKey: ["environment-accounts", env?.id],
    queryFn: () =>
      api(`/projects/${projectId}/environments/${env!.id}/accounts`),
    enabled: !!env?.id,
  });
  const missing =
    !!value &&
    !accounts.isFetching &&
    !!accounts.data &&
    !accounts.data.some((a) => a.name === value);
  return (
    <div className="field">
      <span>Account 认证（可选）</span>
      <Space wrap>
        {!environmentCode && (
          <Select
            aria-label="Account 配置查看环境"
            style={{ width: 140 }}
            value={preview}
            options={environmentOptions}
            onChange={setPreview}
          />
        )}
        <Select
          aria-label="HTTP Account"
          style={{ minWidth: 260 }}
          disabled={!projectId}
          value={value === undefined ? (inherit ? "__inherit__" : "") : value}
          options={[
            ...(inherit
              ? [{ value: "__inherit__", label: "沿用接口模板 Account" }]
              : []),
            { value: "", label: "不使用 Account" },
            ...(accounts.data || []).map((a) => ({
              value: a.name,
              label: a.name,
            })),
            ...(missing
              ? [{ value, label: `${value}（当前环境未配置）` }]
              : []),
          ]}
          onChange={(v) => onChange(v === "__inherit__" ? undefined : v)}
        />
      </Space>
      <span className="muted small">
        执行时使用接口项目中所选执行环境的同名 Account，不跨环境回退。
      </span>
      {missing && (
        <Alert
          type="warning"
          title="此环境缺少同名 Account，执行时会报配置错误。"
        />
      )}
      {(accounts.error || environments.error) && (
        <Alert
          type="error"
          title={(accounts.error || environments.error)?.message}
        />
      )}
    </div>
  );
}
