import { resourceMetadataColumns } from "./resourceMetadata";
import { useState } from "react";
import { useQueryClient } from "@tanstack/react-query";
import {
  App,
  Alert,
  Button,
  Descriptions,
  Drawer,
  Empty,
  Input,
  Modal,
  Space,
  Table,
} from "antd";
import { PlusOutlined, EnvironmentOutlined } from "@ant-design/icons";
import { api, time, type Doc } from "./api";
import { ProjectEnvironmentModal } from "./ProjectEnvironmentModal";
import { JsonField } from "./StepsEditor";
export function ProjectsPage({
  projects,
  loading,
  error,
  canManage,
}: {
  projects: Doc[];
  loading: boolean;
  error?: Error | null;
  canManage: boolean;
}) {
  const { message } = App.useApp();
  const qc = useQueryClient();
  const [search, setSearch] = useState("");
  const [editing, setEditing] = useState<Doc | null>(null);
  const [open, setOpen] = useState(false);
  const [name, setName] = useState("");
  const [description, setDescription] = useState("");
  const [variables, setVariables] = useState<Doc>({});
  const [busy, setBusy] = useState(false);
  const [detail, setDetail] = useState<Doc>();
  const [environmentProject, setEnvironmentProject] = useState<Doc>();
  function edit(row?: Doc) {
    setEditing(row || null);
    setName(row?.name || "");
    setDescription(row?.document.description || "");
    setVariables(row?.document.variables || {});
    setOpen(true);
  }
  async function save() {
    const invalid =
      document.querySelector<HTMLTextAreaElement>("textarea:invalid");
    if (invalid) {
      invalid.reportValidity();
      return;
    }
    setBusy(true);
    try {
      await api(
        editing ? `/projects/${editing.id}` : "/projects",
        editing ? "PATCH" : "POST",
        {
          name,
          version: editing?.version,
          document: { ...editing?.document, description, variables },
        },
      );
      setOpen(false);
      qc.invalidateQueries();
      message.success("项目已保存");
    } catch (e) {
      message.error((e as Error).message);
    } finally {
      setBusy(false);
    }
  }
  function remove(row: Doc) {
    Modal.confirm({
      title: `删除项目“${row.name}”？`,
      content:
        "项目及其接口、场景和环境将从列表移除，巡检将停用，历史执行记录保留。存在运行任务或跨项目引用时不可删除。",
      okText: "删除项目",
      okButtonProps: { danger: true },
      onOk: async () => {
        try {
          await api(`/projects/${row.id}`, "DELETE");
          qc.invalidateQueries();
          message.success("项目已删除");
        } catch (e) {
          message.error((e as Error).message);
          throw e;
        }
      },
    });
  }
  return (
    <>
      <div className="page-heading">
        <div>
          <h1>项目管理</h1>
          <p>维护项目资料，为每个项目配置独立的环境和变量。</p>
        </div>
        <Button
          type="primary"
          size="large"
          disabled={!canManage}
          icon={<PlusOutlined />}
          onClick={() => edit()}
        >
          创建项目
        </Button>
      </div>
      {error && <Alert type="error" title={error.message} />}
      <section className="table-panel">
        <div className="table-toolbar">
          <Space>
            <b>全部项目</b>
            <span className="count">{projects.length}</span>
          </Space>
          <Input.Search
            aria-label="搜索项目"
            placeholder="搜索项目名称或说明"
            value={search}
            onChange={(e) => setSearch(e.target.value)}
            style={{ width: 280 }}
          />
        </div>
        <Table<Doc>
          rowKey="id"
          loading={loading}
          dataSource={projects.filter((p) =>
            (p.name + " " + (p.document.description || ""))
              .toLowerCase()
              .includes(search.toLowerCase()),
          )}
          pagination={{ pageSize: 10 }}
          scroll={{ x: 1500 }}
          locale={{
            emptyText: (
              <Empty
                description={
                  projects.length
                    ? "未找到匹配项目"
                    : "暂无项目，请联系项目管理员创建"
                }
              />
            ),
          }}
          columns={[
            {
              title: "项目名称",
              dataIndex: "name",
              render: (v, r) => (
                <Button
                  type="link"
                  className="name-link"
                  onClick={async () => {
                    try {
                      setDetail(await api(`/projects/${r.id}`));
                    } catch (e) {
                      message.error((e as Error).message);
                    }
                  }}
                >
                  {v}
                </Button>
              ),
            },
            {
              title: "项目说明",
              render: (_, r) => r.document.description || "—",
            },
            {
              title: "项目变量",
              render: (_, r) =>
                `${Object.keys(r.document.variables || {}).length} 个`,
            },
            ...resourceMetadataColumns,
            {
              title: "操作",
              render: (_, r) => (
                <Space wrap>
                  <Button
                    disabled={!canManage}
                    type="link"
                    onClick={() => edit(r)}
                  >
                    编辑
                  </Button>
                  <Button
                    type="link"
                    icon={<EnvironmentOutlined />}
                    onClick={() => setEnvironmentProject(r)}
                  >
                    {canManage ? "配置环境" : "查看环境"}
                  </Button>
                  <Button
                    disabled={!canManage}
                    type="link"
                    danger
                    onClick={() => remove(r)}
                  >
                    删除
                  </Button>
                </Space>
              ),
            },
          ]}
        />
      </section>
      {environmentProject && (
        <ProjectEnvironmentModal
          key={environmentProject.id}
          project={environmentProject}
          readOnly={!canManage}
          onClose={() => setEnvironmentProject(undefined)}
        />
      )}
      <Drawer
        title={editing ? "修改项目" : "创建项目"}
        open={open}
        onClose={() => setOpen(false)}
        extra={
          <Button type="primary" loading={busy} onClick={save}>
            保存项目
          </Button>
        }
        styles={{ wrapper: { width: Math.min(window.innerWidth, 650) } }}
      >
        <label className="field">
          <span>项目名称</span>
          <Input
            aria-label="项目名称"
            maxLength={120}
            value={name}
            onChange={(e) => setName(e.target.value)}
          />
        </label>
        <label className="field">
          <span>项目说明</span>
          <Input.TextArea
            aria-label="项目说明"
            rows={3}
            value={description}
            onChange={(e) => setDescription(e.target.value)}
          />
        </label>
        <JsonField
          label="项目变量（使用 ${project.name} 引用）"
          value={variables}
          onChange={setVariables}
        />
      </Drawer>
      <Drawer
        title="项目详情"
        open={!!detail}
        onClose={() => setDetail(undefined)}
      >
        {detail && (
          <>
            <Descriptions
              column={1}
              items={[
                { key: "id", label: "项目编号", children: detail.id },
                { key: "name", label: "项目名称", children: detail.name },
                {
                  key: "description",
                  label: "说明",
                  children: detail.document.description || "—",
                },
              ]}
            />
            <pre className="payload">
              {JSON.stringify(detail.document.variables || {}, null, 2)}
            </pre>
            <Button
              type="primary"
              icon={<EnvironmentOutlined />}
              onClick={() => {
                setEnvironmentProject(detail);
                setDetail(undefined);
              }}
            >
              {canManage ? "配置环境" : "查看环境"}
            </Button>
          </>
        )}
      </Drawer>
    </>
  );
}
