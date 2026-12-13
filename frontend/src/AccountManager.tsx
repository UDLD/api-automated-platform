import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import {
  App,
  Alert,
  Button,
  Input,
  InputNumber,
  Modal,
  Space,
  Table,
  Tag,
} from "antd";
import { api, time, type Doc } from "./api";
import { JsonField } from "./StepsEditor";
const statusLabels: Record<string, string> = {
  EMPTY: "未获取",
  VALID: "有效",
  EXPIRED: "已过期",
  REFRESH_DUE: "待刷新",
};
export function AccountManager({
  projectId,
  environmentId,
  readOnly,
}: {
  projectId: number;
  environmentId: number;
  readOnly: boolean;
}) {
  const { message, modal } = App.useApp(),
    qc = useQueryClient();
  const path = `/projects/${projectId}/environments/${environmentId}/accounts`;
  const query = useQuery<Doc[]>({
    queryKey: ["environment-accounts", environmentId],
    queryFn: () => api(path),
    refetchInterval: 10000,
  });
  const [editing, setEditing] = useState<Doc>(),
    [open, setOpen] = useState(false),
    [form, setForm] = useState<Doc>({}),
    [busy, setBusy] = useState(false),
    [error, setError] = useState("");
  function edit(row?: Doc) {
    setEditing(row);
    setForm(
      row
        ? { ...row, password: "", curl: "" }
        : {
            name: "",
            account: "",
            password: "",
            curl: "",
            expire_time: 30,
            header_mode: { authorization: "Bearer $.result.token" },
          },
    );
    setError("");
    setOpen(true);
  }
  async function action(task: () => Promise<unknown>, success: string) {
    setBusy(true);
    try {
      await task();
      await qc.invalidateQueries({
        queryKey: ["environment-accounts", environmentId],
      });
      message.success(success);
    } catch (e) {
      message.error((e as Error).message);
    } finally {
      setBusy(false);
    }
  }
  async function save() {
    setBusy(true);
    setError("");
    try {
      const invalid =
        document.querySelector<HTMLTextAreaElement>("textarea:invalid");
      if (invalid) {
        invalid.reportValidity();
        throw new Error("请修正 Header 提取规则 JSON");
      }
      await api(
        editing ? `${path}/${editing.id}` : path,
        editing ? "PATCH" : "POST",
        form,
      );
      setOpen(false);
      await qc.invalidateQueries({
        queryKey: ["environment-accounts", environmentId],
      });
      message.success("Account 已保存");
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setBusy(false);
    }
  }
  return (
    <div>
      <Space style={{ marginBottom: 16 }} wrap>
        <Button type="primary" disabled={readOnly} onClick={() => edit()}>
          新增 Account
        </Button>
        <span className="muted">
          按环境隔离；跨环境使用相同名称匹配，密码和 Token 不回显。
        </span>
      </Space>
      {query.error && <Alert type="error" title={query.error.message} />}
      <Table
        rowKey="id"
        size="small"
        loading={query.isLoading}
        dataSource={query.data || []}
        scroll={{ x: 1100 }}
        columns={[
          { title: "名称", dataIndex: "name" },
          { title: "登录账号", dataIndex: "account" },
          {
            title: "Token 状态",
            dataIndex: "token_status",
            render: (v: string) => (
              <Tag
                color={
                  v === "VALID"
                    ? "success"
                    : v === "EXPIRED"
                      ? "error"
                      : "default"
                }
              >
                {statusLabels[v] || v}
              </Tag>
            ),
          },
          {
            title: "认证 Header（脱敏）",
            dataIndex: "current_token",
            render: (v: Doc) =>
              Object.keys(v || {})
                .map((k) => `${k}: ******`)
                .join(", ") || "—",
          },
          { title: "有效期（分钟）", dataIndex: "expire_time" },
          { title: "最近刷新", dataIndex: "refreshed_at", render: time },
          { title: "预计过期", dataIndex: "expired_at", render: time },
          { title: "认证错误", dataIndex: "last_error", ellipsis: true },
          {
            title: "操作",
            render: (_: unknown, row: Doc) => (
              <Space wrap>
                <Button
                  type="link"
                  disabled={readOnly || busy}
                  onClick={() => edit(row)}
                >
                  编辑
                </Button>
                <Button
                  type="link"
                  disabled={readOnly || busy}
                  onClick={() =>
                    action(
                      () => api(`${path}/${row.id}/test`, "POST"),
                      "认证测试通过（结果已脱敏，未更新缓存）",
                    )
                  }
                >
                  测试认证
                </Button>
                <Button
                  type="link"
                  disabled={readOnly || busy}
                  onClick={() =>
                    action(
                      () => api(`${path}/${row.id}/refresh`, "POST"),
                      "Token 已刷新",
                    )
                  }
                >
                  立即刷新
                </Button>
                <Button
                  type="link"
                  danger
                  disabled={readOnly || busy}
                  onClick={() =>
                    modal.confirm({
                      title: `删除 Account “${row.name}”？`,
                      content:
                        "后续新执行将无法再选择此配置，已有执行快照保留原认证配置。",
                      onOk: () =>
                        action(
                          () => api(`${path}/${row.id}`, "DELETE"),
                          "Account 已删除",
                        ),
                    })
                  }
                >
                  删除
                </Button>
              </Space>
            ),
          },
        ]}
      />
      <Modal
        title={editing ? "编辑 Account" : "新增 Account"}
        open={open}
        width={900}
        onCancel={() => setOpen(false)}
        onOk={save}
        confirmLoading={busy}
        destroyOnHidden
      >
        {error && <Alert type="error" showIcon title={error} />}
        <div className="form-grid">
          <label className="field">
            <span>名称（同环境唯一）</span>
            <Input
              value={form.name}
              onChange={(e) => setForm({ ...form, name: e.target.value })}
            />
          </label>
          <label className="field">
            <span>登录账号 / 邮箱</span>
            <Input
              value={form.account}
              onChange={(e) => setForm({ ...form, account: e.target.value })}
            />
          </label>
          <label className="field">
            <span>密码（加密保存）</span>
            <Input.Password
              value={form.password}
              placeholder={editing ? "留空保留原密码" : "输入密码"}
              onChange={(e) => setForm({ ...form, password: e.target.value })}
            />
          </label>
          <label className="field">
            <span>Token 有效期（分钟）</span>
            <InputNumber
              min={1}
              max={43200}
              value={form.expire_time}
              onChange={(v) => setForm({ ...form, expire_time: v })}
            />
          </label>
        </div>
        <label className="field">
          <span>
            认证 Curl 模板（使用 {"${account}"} / {"${password}"})
          </span>
          <Input.TextArea
            className="code-input"
            rows={8}
            value={form.curl}
            placeholder={
              editing
                ? "已保存的模板不回显；留空保留，粘贴新 Curl 可替换"
                : "粘贴 curl --url ... -H ... --data-raw ..."
            }
            onChange={(e) => setForm({ ...form, curl: e.target.value })}
          />
        </label>
        <Button
          disabled={!form.curl || busy}
          onClick={() =>
            action(
              () => api(`${path}/parse-curl`, "POST", { curl: form.curl }),
              "Curl 已解析，可保存为认证模板",
            )
          }
        >
          导入 / 校验 Curl
        </Button>
        <JsonField
          label="Header 提取规则（Header 名 → JSONPath，可带 Bearer 前缀）"
          value={form.header_mode || {}}
          onChange={(v) => setForm({ ...form, header_mode: v })}
        />
        <Alert
          type="info"
          showIcon
          title="保存后在列表测试认证或立即刷新。模板不执行 shell；认证 Header 优先于请求中同名 Header。"
        />
      </Modal>
    </div>
  );
}
