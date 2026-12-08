import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import {
  Alert,
  Button,
  Input,
  Modal,
  Select,
  Space,
  Switch,
  Table,
  Tag,
} from "antd";
import { api, type Doc } from "./api";

export const roleLabels: Record<string, string> = {
  VIEWER: "查看",
  EDITOR: "编辑",
  PROJECT_ADMIN: "项目管理员（所有项目）",
  ADMIN: "Admin",
};
export function MembersPage({ username }: { username: string }) {
  const qc = useQueryClient();
  const members = useQuery<Doc[]>({
    queryKey: ["members"],
    queryFn: () => api("/members"),
  });
  const [search, setSearch] = useState("");
  const [editing, setEditing] = useState<Doc>();
  const [open, setOpen] = useState(false);
  const [form, setForm] = useState<Doc>({});
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  function edit(row?: Doc) {
    setEditing(row);
    setForm(
      row
        ? { ...row, password: "" }
        : { username: "", role: "VIEWER", enabled: true, password: "" },
    );
    setError("");
    setOpen(true);
  }
  async function save() {
    setBusy(true);
    setError("");
    try {
      await api(
        editing ? `/members/${editing.id}` : "/members",
        editing ? "PATCH" : "POST",
        form,
      );
      setOpen(false);
      qc.invalidateQueries({ queryKey: ["members"] });
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setBusy(false);
    }
  }
  const self = editing?.username === username;
  return (
    <>
      <div className="page-heading">
        <div>
          <h1>成员管理</h1>
          <p>账号使用全局角色，对所有项目生效。</p>
        </div>
        <Button type="primary" onClick={() => edit()}>
          创建成员
        </Button>
      </div>
      <Alert
        type="info"
        showIcon
        title="查看：只读；编辑：维护接口、场景及 Job 并执行；项目管理员：另外管理所有项目与环境；Admin：另外管理账号与权限。"
      />
      {members.error && <Alert type="error" title={members.error.message} />}
      <section className="table-panel" style={{ marginTop: 20 }}>
        <div className="table-toolbar">
          <b>全部成员</b>
          <Input.Search
            aria-label="搜索成员"
            placeholder="搜索用户名"
            style={{ width: 280 }}
            value={search}
            onChange={(e) => setSearch(e.target.value)}
          />
        </div>
        <Table<Doc>
          rowKey="id"
          loading={members.isLoading}
          dataSource={members.data?.filter((m) =>
            m.username.toLowerCase().includes(search.toLowerCase()),
          )}
          columns={[
            { title: "用户名", dataIndex: "username" },
            {
              title: "全局角色",
              dataIndex: "role",
              render: (role) => roleLabels[role],
            },
            {
              title: "状态",
              render: (_, row) => (
                <Tag color={row.enabled ? "success" : "default"}>
                  {row.enabled ? "启用" : "禁用"}
                </Tag>
              ),
            },
            {
              title: "操作",
              render: (_, row) =>
                row.builtIn ? (
                  <span className="muted">部署配置管理</span>
                ) : (
                  <Button type="link" onClick={() => edit(row)}>
                    编辑
                  </Button>
                ),
            },
          ]}
        />
      </section>
      <Modal
        title={editing ? "编辑成员" : "创建成员"}
        open={open}
        onCancel={() => setOpen(false)}
        footer={
          <Space>
            <Button onClick={() => setOpen(false)}>取消</Button>
            <Button type="primary" loading={busy} onClick={save}>
              保存成员
            </Button>
          </Space>
        }
      >
        {error && <Alert type="error" title={error} />}
        <label className="field">
          <span>用户名</span>
          <Input
            aria-label="成员用户名"
            disabled={!!editing}
            value={form.username}
            onChange={(e) => setForm({ ...form, username: e.target.value })}
          />
        </label>
        <label className="field">
          <span>全局角色</span>
          <Select
            aria-label="成员角色"
            style={{ width: "100%" }}
            disabled={self}
            value={form.role}
            options={Object.entries(roleLabels).map(([value, label]) => ({
              value,
              label,
            }))}
            onChange={(role) => setForm({ ...form, role })}
          />
        </label>
        <label className="field">
          <span>
            {editing
              ? "重置密码（留空保留原密码）"
              : "密码（至少 12 字符，最多 72 字节）"}
          </span>
          <Input.Password
            aria-label="成员密码"
            autoComplete="new-password"
            value={form.password}
            onChange={(e) => setForm({ ...form, password: e.target.value })}
          />
        </label>
        <label className="field">
          <span>启用账号</span>
          <Switch
            disabled={self}
            checked={form.enabled}
            onChange={(enabled) => setForm({ ...form, enabled })}
          />
        </label>
        {self && (
          <p className="muted">自己的角色与启用状态需由其他 Admin 调整。</p>
        )}
      </Modal>
    </>
  );
}
