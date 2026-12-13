import { useEffect, useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { App, Alert, Button, Empty, Input, Modal, Spin, Tabs } from "antd";
import { AccountManager } from "./AccountManager";
import { api, type Doc } from "./api";

export function ProjectEnvironmentModal({
  project,
  readOnly = false,
  onClose,
}: {
  project: Doc;
  readOnly?: boolean;
  onClose: () => void;
}) {
  const { message } = App.useApp();
  const qc = useQueryClient();
  const environments = useQuery<Doc[]>({
    queryKey: [project.id, "environments"],
    queryFn: () => api(`/projects/${project.id}/environments`),
  });
  const [selected, setSelected] = useState<number>();
  const [area, setArea] = useState("settings");
  const [editing, setEditing] = useState<Doc>();
  const [name, setName] = useState("");
  const [services, setServices] = useState("{}");
  const [variables, setVariables] = useState("{}");
  const [secrets, setSecrets] = useState("{}");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  function select(environment?: Doc) {
    setSelected(environment?.id);
    setEditing(environment);
    setName(environment?.name || "");
    setServices(
      JSON.stringify(
        environment?.document.services || { default: "" },
        null,
        2,
      ),
    );
    setVariables(
      JSON.stringify(environment?.document.variables || {}, null, 2),
    );
    setSecrets(JSON.stringify(environment?.document.secrets || {}, null, 2));
    setError("");
  }
  useEffect(() => {
    if (selected === undefined && !environments.isFetching && environments.data)
      select(environments.data[0]);
  }, [environments.data, environments.isFetching, selected]);
  function object(value: string, label: string) {
    let parsed: unknown;
    try {
      parsed = JSON.parse(value);
    } catch {
      throw new Error(`${label}必须为有效 JSON`);
    }
    if (parsed === null || Array.isArray(parsed) || typeof parsed !== "object")
      throw new Error(`${label}必须为 JSON 对象`);
    return parsed as Doc;
  }
  async function save() {
    setError("");
    setBusy(true);
    try {
      if (!name.trim()) throw new Error("请输入环境名称");
      const document = {
        ...editing?.document,
        services: object(services, "服务地址"),
        variables: object(variables, "环境变量"),
        secrets: object(secrets, "密钥"),
      };
      for (const [service, address] of Object.entries(document.services)) {
        if (typeof address !== "string" || !address.trim())
          throw new Error(`请填写服务 ${service} 的地址`);
        try {
          const url = new URL(address);
          if (
            !["http:", "https:"].includes(url.protocol) ||
            url.username ||
            url.password
          )
            throw new Error();
        } catch {
          throw new Error(
            `服务 ${service} 需要有效的 HTTP(S) 地址，账号凭据请配置在密钥中`,
          );
        }
      }
      const saved = await api<Doc>(
        editing
          ? `/projects/${project.id}/environments/${editing.id}`
          : `/projects/${project.id}/environments`,
        editing ? "PUT" : "POST",
        { name: name.trim(), version: editing?.version, document },
      );
      select(saved);
      qc.invalidateQueries({ queryKey: [project.id, "environments"] });
      qc.invalidateQueries({ queryKey: ["resources", "environments"] });
      message.success("环境已保存");
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setBusy(false);
    }
  }
  return (
    <Modal
      title={`${project.name} · 配置环境`}
      open
      onCancel={onClose}
      width={1120}
      footer={
        <>
          <Button onClick={onClose}>关闭</Button>
          <Button
            type="primary"
            loading={busy}
            disabled={
              readOnly ||
              selected === undefined ||
              environments.isError ||
              area !== "settings"
            }
            onClick={save}
          >
            保存环境
          </Button>
        </>
      }
    >
      <div className="environment-modal">
        <aside className="environment-list">
          <p className="muted small">固定四套环境，分别配置地址和变量。</p>
          {environments.isLoading ? (
            <Spin />
          ) : environments.error ? (
            <Alert
              type="error"
              title={environments.error.message}
              action={
                <Button onClick={() => environments.refetch()}>重试</Button>
              }
            />
          ) : (
            <div className="environment-options">
              {environments.data?.map((env) => (
                <button
                  key={env.id}
                  type="button"
                  disabled={busy}
                  className={selected === env.id ? "selected" : ""}
                  onClick={() => select(env)}
                >
                  {env.name}
                </button>
              ))}
              {!environments.data?.length && (
                <Empty
                  image={Empty.PRESENTED_IMAGE_SIMPLE}
                  description="固定环境尚未初始化"
                />
              )}
            </div>
          )}
        </aside>
        <div className="environment-form">
          <Tabs
            activeKey={area}
            onChange={setArea}
            items={[
              { key: "settings", label: "环境配置" },
              { key: "accounts", label: "Account 管理" },
            ]}
          />
          {area === "accounts" && selected !== undefined && (
            <AccountManager
              key={selected}
              projectId={project.id}
              environmentId={selected}
              readOnly={readOnly}
            />
          )}
          {area === "settings" && selected !== undefined && (
            <>
              <h3>{name}</h3>
              {error && (
                <Alert
                  style={{ marginBottom: 16 }}
                  showIcon
                  type="error"
                  title={error}
                />
              )}
              <label className="field">
                <span>环境名称</span>
                <Input
                  aria-label="环境名称"
                  maxLength={120}
                  value={name}
                  disabled
                  placeholder="固定环境名称"
                  onChange={(e) => setName(e.target.value)}
                />
              </label>
              <label className="field">
                <span>服务地址（服务标识 → URL）</span>
                <Input.TextArea
                  aria-label="环境服务地址"
                  className="code-input"
                  autoSize={{ minRows: 3, maxRows: 8 }}
                  value={services}
                  disabled={busy || readOnly}
                  onChange={(e) => setServices(e.target.value)}
                />
              </label>
              <label className="field">
                <span>环境变量</span>
                <Input.TextArea
                  aria-label="环境变量配置"
                  className="code-input"
                  autoSize={{ minRows: 3, maxRows: 8 }}
                  value={variables}
                  disabled={busy || readOnly}
                  onChange={(e) => setVariables(e.target.value)}
                />
              </label>
              <label className="field">
                <span>密钥（加密保存，已有值不回显）</span>
                <Input.TextArea
                  aria-label="环境密钥配置"
                  className="code-input"
                  autoSize={{ minRows: 3, maxRows: 8 }}
                  value={secrets}
                  disabled={busy || readOnly}
                  onChange={(e) => setSecrets(e.target.value)}
                />
              </label>
              <p className="muted small">
                保留 ****** 可继续使用已有密钥；新增或修改密钥时填写新值。
              </p>
            </>
          )}
        </div>
      </div>
    </Modal>
  );
}
