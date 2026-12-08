import { useState, useEffect } from "react";
import { useQueryClient } from "@tanstack/react-query";
import { App, Button, Input, Select, Modal, Space, Alert } from "antd";
import { api, type Doc } from "./api";
export function ImportApi({
  project,
  projects,
  open,
  onClose,
}: {
  project?: number;
  projects: Doc[];
  open: boolean;
  onClose: () => void;
}) {
  const [targetProject, setTargetProject] = useState<number | undefined>(
    project,
  );
  useEffect(() => {
    if (open) setTargetProject(project);
  }, [open, project]);
  const [text, setText] = useState("");
  const [service, setService] = useState("default");
  const [busy, setBusy] = useState(false);
  const { message } = App.useApp();
  const qc = useQueryClient();
  return (
    <Modal
      title="导入 OpenAPI 3"
      open={open}
      onCancel={onClose}
      confirmLoading={busy}
      okText="作为新接口导入"
      onOk={async () => {
        setBusy(true);
        try {
          if (!targetProject) throw new Error("请选择导入项目");
          const spec = JSON.parse(text);
          const result = await api(
            `/projects/${targetProject}/openapi`,
            "POST",
            {
              spec,
              service,
            },
          );
          message.success(`已导入 ${result.count} 个接口`);
          qc.invalidateQueries();
          onClose();
        } catch (e) {
          message.error((e as Error).message);
        } finally {
          setBusy(false);
        }
      }}
      width={760}
    >
      <Alert
        showIcon
        type="info"
        title="粘贴 OpenAPI 3 JSON 文档。接口作为新接口导入，不覆盖已有定义；导入后即可在场景中使用。"
      />
      <label className="field" style={{ marginTop: 20 }}>
        <span>导入到项目</span>
        <Select
          aria-label="导入所属项目"
          value={targetProject}
          placeholder="选择项目"
          options={projects.map((p) => ({ value: p.id, label: p.name }))}
          onChange={setTargetProject}
        />
      </label>
      <label className="field" style={{ marginTop: 20 }}>
        <span>环境服务标识</span>
        <Input value={service} onChange={(e) => setService(e.target.value)} />
      </label>
      <Input.TextArea
        aria-label="OpenAPI JSON"
        className="code-input"
        rows={16}
        value={text}
        onChange={(e) => setText(e.target.value)}
        placeholder='{"openapi":"3.0.3","paths":{...}}'
      />
    </Modal>
  );
}
