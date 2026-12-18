import { resourceMetadataColumns } from "./resourceMetadata";
import { MockPage } from "./MockPage";
import { DashboardPage } from "./DashboardPage";
import { AccountPicker } from "./AccountPicker";
import { reserveExecutionTab } from "./executionTab";
import React, { useState, useEffect, useRef } from "react";
import { createRoot } from "react-dom/client";
import {
  BrowserRouter,
  NavLink,
  useLocation,
  useNavigate,
  useSearchParams,
} from "react-router-dom";
import {
  QueryClient,
  QueryClientProvider,
  useQuery,
  useQueryClient,
} from "@tanstack/react-query";
import {
  ConfigProvider,
  App as AntApp,
  Button,
  Input,
  InputNumber,
  Select,
  Space,
  Table,
  Tag,
  Modal,
  Form,
  Switch,
  Drawer,
  Collapse,
  Empty,
  Alert,
  Tabs,
  Spin,
  Tooltip,
} from "antd";
import zhCN from "antd/locale/zh_CN";
import {
  ApiOutlined,
  MenuFoldOutlined,
  MenuUnfoldOutlined,
  ExperimentOutlined,
  TeamOutlined,
  ApartmentOutlined,
  EnvironmentOutlined,
  ClockCircleOutlined,
  HistoryOutlined,
  PlusOutlined,
  PlayCircleOutlined,
  CopyOutlined,
  LogoutOutlined,
  ArrowRightOutlined,
  DeploymentUnitOutlined,
  BarChartOutlined,
  CloudServerOutlined,
  ControlOutlined,
  FileSearchOutlined,
  DownOutlined,
} from "@ant-design/icons";
import { api, login, time, labels, type Doc } from "./api";
import { StepsEditor, JsonField } from "./StepsEditor";
import {
  environmentOptions,
  environmentLabel,
  supportedEnvironments,
} from "./environments";
import { JobCasePicker } from "./JobCasePicker";
import { ProjectsPage } from "./ProjectsPage";
import { ImportApi } from "./ProjectTools";
import { MembersPage, roleLabels } from "./MembersPage";
import { SingleCaseEditor } from "./SingleCaseEditor";
import { SingleCasePage } from "./SingleCasePage";
import { ScenarioPage } from "./ScenarioPage";
import { ExecutionCasesPage } from "./ExecutionCasesPage";
import { ExecutionFlowPage } from "./ExecutionFlowPage";
import "./style.css";
const client = new QueryClient({
  defaultOptions: { queries: { retry: 1, refetchOnWindowFocus: false } },
});
const nav = [
  ["dashboard", "数据大盘", <BarChartOutlined />],
  ["projects", "项目管理", <DeploymentUnitOutlined />],
  ["apis", "接口管理", <ApiOutlined />],
  ["simple-cases", "接口用例", <ExperimentOutlined />],
  ["scenarios", "场景用例", <ApartmentOutlined />],
  ["inspection-jobs", "巡检 Job", <ClockCircleOutlined />],
  ["runs", "执行记录", <HistoryOutlined />],
  ["mock", "Mock 服务", <CloudServerOutlined />],
  ["members", "成员管理", <TeamOutlined />],
];
const titles: Record<string, [string, string]> = {
  mock: ["Mock 服务", "配置模拟接口与查询调用日志。"],
  dashboard: ["数据大盘", "查看用例资产与最近执行状态。"],
  members: ["成员管理", "管理全局账号与角色。"],
  projects: ["项目管理", "管理项目与环境配置。"],
  "simple-cases": [
    "接口用例",
    "针对单个接口配置请求、提取和断言，支持手动执行与巡检。",
  ],
  scenarios: ["场景用例", "将接口组织成业务流程，通过判断和循环验证完整链路。"],
  apis: ["接口管理", "按项目维护接口，保存后即可在任意项目的场景中引用。"],
  environments: ["环境配置", "集中管理服务地址、环境变量和敏感配置。"],
  "inspection-jobs": [
    "巡检 Job",
    "选择用例并设置调度，让核心链路持续接受检查。",
  ],
  runs: ["执行记录", "查看每一次执行的结果，定位到请求、断言和循环迭代。"],
};
function Status({ value }: { value: string }) {
  return (
    <Tag
      color={
        {
          PASSED: "success",
          FAILED: "error",
          RUNNING: "processing",
          QUEUED: "default",
          SKIPPED: "warning",
          INTERRUPTED: "error",
          CANCELED: "default",
        }[value]
      }
    >
      {labels[value] || value}
    </Tag>
  );
}
function StepPayload({ id }: { id: number }) {
  const data = useQuery<Doc>({
    queryKey: ["payload", id],
    queryFn: () => api(`/step-runs/${id}/payload`),
  });
  if (data.isLoading) return <Spin />;
  if (data.error) return <Alert type="error" title={data.error.message} />;
  const payload = data.data || {};
  return (
    <>
      {payload.expired && <Alert title="正文已按保留策略清理" />}
      {payload.assertions?.map((a: Doc, n: number) => (
        <div className="assertion" key={n}>
          <Tag color={a.passed ? "success" : "error"}>
            {a.passed ? "通过" : "失败"}
          </Tag>
          {a.source} {a.path}
          <p>
            预期：{JSON.stringify(a.expected)}　实际：{JSON.stringify(a.actual)}
          </p>
        </div>
      ))}
      <Tabs
        items={["request", "response", "extracts"]
          .filter((k) => payload[k])
          .map((k) => ({
            key: k,
            label: (
              { request: "请求", response: "响应", extracts: "提取变量" } as Doc
            )[k],
            children: (
              <pre className="payload">
                {JSON.stringify(payload[k], null, 2)}
              </pre>
            ),
          }))}
      />
    </>
  );
}
function StepTree({
  steps,
  parent = null,
}: {
  steps: Doc[];
  parent?: string | null;
}) {
  const children = steps
    .filter((s) => (s.parent || null) === parent)
    .sort((a, b) => String(a.startedAt).localeCompare(String(b.startedAt)));
  return (
    <Collapse
      items={children.map((s) => ({
        key: s.key,
        label: (
          <Space>
            <Status value={s.status} />
            <span>{s.name}</span>
            <span className="muted">
              {s.type} · 第 {s.iteration + 1} 次 · {s.durationMs ?? "…"} ms
            </span>
          </Space>
        ),
        children: (
          <>
            <p className="failure">{s.error}</p>
            {s.type === "HTTP" && s.stepRunId && (
              <StepPayload id={s.stepRunId} />
            )}
            {steps.some((child) => child.parent === s.key) && (
              <StepTree steps={steps} parent={s.key} />
            )}
          </>
        ),
      }))}
    />
  );
}
function Login({ done }: { done: () => void }) {
  const [busy, setBusy] = useState(false);
  const { message } = AntApp.useApp();

  return (
    <div className="login">
      <div className="login-story">
        <div className="brand">
          <DeploymentUnitOutlined /> API Flow
        </div>
        <h1>
          每一次请求，
          <br />
          都有据可查。
        </h1>
        <p>
          从单个接口到完整业务链路，
          <br />
          让测试与巡检成为日常。
        </p>
        <div className="request-line">
          <span>请求</span>
          <i />
          <span>验证</span>
          <i />
          <span>追踪</span>
        </div>
      </div>
      <div className="login-form">
        <h2>登录工作台</h2>
        <p className="muted">使用成员账号登录工作台</p>
        <Form
          layout="vertical"
          onFinish={async (v) => {
            setBusy(true);
            try {
              await login(v.username, v.password);
              done();
            } catch (e) {
              message.error((e as Error).message);
            } finally {
              setBusy(false);
            }
          }}
        >
          <Form.Item
            label="用户名"
            name="username"
            rules={[{ required: true }]}
          >
            <Input size="large" autoComplete="username" />
          </Form.Item>
          <Form.Item label="密码" name="password" rules={[{ required: true }]}>
            <Input.Password size="large" autoComplete="current-password" />
          </Form.Item>
          <Button
            block
            size="large"
            type="primary"
            htmlType="submit"
            loading={busy}
          >
            登录
          </Button>
        </Form>
      </div>
    </div>
  );
}
function sectionIsDefinition(section: string) {
  return ["apis", "scenarios", "simple-cases"].includes(section);
}
function Workspace() {
  const { message } = AntApp.useApp();
  const [sidebarCollapsed, setSidebarCollapsed] = useState(() => {
    try {
      return localStorage.getItem("apiflow.sidebar.collapsed") === "true";
    } catch {
      return false;
    }
  });
  useEffect(() => {
    try {
      localStorage.setItem(
        "apiflow.sidebar.collapsed",
        String(sidebarCollapsed),
      );
    } catch {}
  }, [sidebarCollapsed]);

  const [mockExpanded, setMockExpanded] = useState(true);
  const qc = useQueryClient();
  const navigate = useNavigate();
  const [filters, setFilters] = useSearchParams();
  const location = useLocation();
  const section = location.pathname.split("/")[1] || "projects";
  const singleEditor =
    section === "simple-cases" &&
    /^\/simple-cases\/(new|[0-9]+\/edit)\/?$/.test(location.pathname);
  const singleEditorId = Number(location.pathname.split("/")[2]) || undefined;
  const scenarioEditor =
    section === "scenarios" &&
    /^\/scenarios\/(new|[0-9]+\/edit)\/?$/.test(location.pathname);
  const scenarioEditorId = Number(location.pathname.split("/")[2]) || undefined;
  const executionView =
    section === "runs" &&
    /^\/runs\/[0-9]+\/(flow|cases)\/?$/.test(location.pathname);
  const executionRunId = Number(location.pathname.split("/")[2]);

  const definitionSection = sectionIsDefinition(section);
  const caseSection = ["scenarios", "simple-cases"].includes(section);
  const selectedProjectIds = (
    filters.get("projectIds") ||
    filters.get("projectId") ||
    ""
  )
    .split(",")
    .filter(Boolean)
    .map(Number)
    .filter(Number.isFinite);
  const [editorProject, setEditorProject] = useState<number>();
  const [identity, setIdentity] = useState<Doc>({});
  const canEdit = !!identity.permissions?.edit;
  const canManage = !!identity.permissions?.manageProjects;
  const canWrite = section === "environments" ? canManage : canEdit;
  const [importOpen, setImportOpen] = useState(false);
  const [logged, setLogged] = useState<boolean | null>(null);
  const [project, setProject] = useState<number>();
  const [editing, setEditing] = useState<Doc | null>(null);
  const [copySource, setCopySource] = useState<Doc>();
  const [open, setOpen] = useState(false);
  const [doc, setDoc] = useState<Doc>({});
  const [name, setName] = useState("");
  const [busy, setBusy] = useState(false);
  const [editorError, setEditorError] = useState("");
  const [report, setReport] = useState<number>();
  const [runTarget, setRunTarget] = useState<Doc>();
  const [executionEnvironment, setExecutionEnvironment] = useState<string>();
  const [runParams, setRunParams] = useState<Doc>({});
  const [jobNameInput, setJobNameInput] = useState(
    filters.get("jobName") || "",
  );
  const jobNameComposing = useRef(false);
  const jobNameFilter = filters.get("jobName") || "";
  useEffect(() => {
    setJobNameInput(jobNameFilter);
  }, [jobNameFilter]);
  function searchJobName(value: string) {
    const next = new URLSearchParams(filters);
    next.delete("jobId");
    if (value) next.set("jobName", value);
    else next.delete("jobName");
    setFilters(next, { replace: true });
    setPage(1);
  }
  const [page, setPage] = useState(1);
  const [selectedRuns, setSelectedRuns] = useState<React.Key[]>([]);
  const [deletingRuns, setDeletingRuns] = useState(false);
  useEffect(() => {
    if (section === "runs" && filters.has("jobId")) {
      const next = new URLSearchParams(filters);
      next.delete("jobId");
      setFilters(next, { replace: true });
    }
  }, [section, filters, setFilters]);

  useEffect(() => {
    setSelectedRuns([]);
  }, [section, page, filters.toString()]);

  const [search, setSearch] = useState("");
  const [preview, setPreview] = useState<string[]>([]);
  useEffect(() => {
    api("/me")
      .then((me) => {
        setIdentity(me);
        setLogged(true);
      })
      .catch(() => setLogged(false));
    const listener = () => setLogged(false);
    window.addEventListener("unauthorized", listener);
    return () => window.removeEventListener("unauthorized", listener);
  }, []);
  useEffect(() => {
    if (!logged) return;
    const timer = window.setInterval(
      () =>
        api<Doc>("/me")
          .then(setIdentity)
          .catch(() => {
            setIdentity({});
            setLogged(false);
          }),
      30000,
    );
    return () => window.clearInterval(timer);
  }, [logged]);
  const projects = useQuery<Doc[]>({
    queryKey: ["projects"],
    queryFn: () => api("/projects"),
    enabled: logged === true,
  });
  useEffect(() => {
    if (projects.data && !projects.data.some((p) => p.id === project))
      setProject(projects.data[0]?.id);
  }, [projects.data, project]);
  useEffect(() => {
    setPage(1);
    setSearch("");
  }, [section, project]);
  useEffect(() => {
    const id = Number(filters.get("projectId"));
    if (id && projects.data?.some((p) => p.id === id)) setProject(id);
  }, [filters, projects.data]);
  const resourceScope =
    section === "environments"
      ? String(project || "")
      : selectedProjectIds.join(",");
  const resources = useQuery<Doc[]>({
    queryKey: [
      "resources",
      section,
      resourceScope,
      section === "simple-cases" ? search : "",
    ],
    queryFn: () =>
      api(
        section === "environments"
          ? `/projects/${project}/environments`
          : section === "inspection-jobs"
            ? "/inspection-jobs"
            : section === "simple-cases"
              ? `/simple-cases?search=${encodeURIComponent(search)}${resourceScope ? "&projectIds=" + resourceScope : ""}`
              : `/${section}${resourceScope ? "?projectIds=" + resourceScope : ""}`,
      ),
    enabled:
      logged === true &&
      !["runs", "projects", "members", "dashboard", "mock"].includes(section) &&
      (section !== "environments" || !!project),
  });
  const jobScenarios = useQuery<Doc[]>({
    queryKey: ["job-scenarios"],
    queryFn: async () =>
      (
        await Promise.all([
          api<Doc[]>("/scenarios"),
          api<Doc[]>("/simple-cases"),
        ])
      ).flat(),
    enabled: logged === true,
  });
  const runs = useQuery<Doc>({
    queryKey: ["runs", page, filters.toString()],
    queryFn: () => api(`/runs?page=${page - 1}&${filters.toString()}`),
    enabled: logged === true && section === "runs" && !executionView,
    refetchInterval: 2000,
  });
  const detail = useQuery<Doc>({
    queryKey: ["run", report],
    queryFn: () => api(`/runs/${report}`),
    enabled: !!report && logged === true,
    refetchInterval: (q) =>
      ["QUEUED", "RUNNING"].includes(q.state.data?.status) ? 2000 : false,
  });
  async function act(fn: () => Promise<any>, success = "操作成功") {
    try {
      await fn();
      qc.invalidateQueries();
      message.success(success);
    } catch (e) {
      message.error((e as Error).message);
    }
  }
  const templates: Record<string, Doc> = {
    apis: {
      service: "default",
      method: "GET",
      path: "/health",
      headers: {},
      query: {},
      timeoutMs: 10000,
    },
    environments: {
      services: { default: "https://example.com" },
      variables: { tenant_id: "test" },
      secrets: {},
    },
    "simple-cases": {
      supportedEnvironments: ["Test"],
      steps: [
        {
          id: "request",
          type: "HTTP",
          overrides: {},
          extract: [],
          assertions: [{ source: "STATUS", operator: "EQ", expected: 200 }],
        },
      ],
    },
    scenarios: {
      schemaVersion: 1,
      steps: [],
      finally: [],
      supportedEnvironments: ["Test"],
    },
    "inspection-jobs": {
      scheduleType: "INTERVAL",
      intervalSeconds: 300,
      zoneId: "Asia/Shanghai",
      scenarioIds: [],
      environmentCode: "Test",
      enabled: false,
      timeoutSeconds: 1800,
    },
  };
  function editor(row?: Doc) {
    if (section === "scenarios") {
      if (row)
        window.open(
          `/scenarios/${row.id}/edit`,
          "_blank",
          "noopener,noreferrer",
        );
      else
        navigate(
          `/scenarios/new${selectedProjectIds.length === 1 ? "?projectId=" + selectedProjectIds[0] : ""}`,
        );
      return;
    }
    if (section === "simple-cases") {
      if (row)
        window.open(
          `/simple-cases/${row.id}/edit`,
          "_blank",
          "noopener,noreferrer",
        );
      else
        navigate(
          `/simple-cases/new${selectedProjectIds.length === 1 ? "?projectId=" + selectedProjectIds[0] : ""}`,
        );
      return;
    }
    setEditorError("");
    setCopySource(undefined);
    setEditorProject(
      row?.projectId ||
        (section === "environments"
          ? project
          : selectedProjectIds.length === 1
            ? selectedProjectIds[0]
            : undefined),
    );
    setEditing(row || null);
    setName(row?.name || "");
    setDoc(
      structuredClone(
        row
          ? section === "inspection-jobs"
            ? {
                ...row,
                scenarioIds: JSON.parse(row.scenarioIds),
                params: JSON.parse(row.paramsJson || "{}"),
              }
            : row.document
          : templates[section],
      ),
    );
    setPreview([]);
    setOpen(true);
  }
  function copyResource(row: Doc) {
    if (section === "scenarios") {
      navigate(`/scenarios/new?copyFrom=${row.id}`);
      return;
    }
    if (section === "simple-cases") {
      navigate(`/simple-cases/new?copyFrom=${row.id}`);
      return;
    }
    editor(row);
    setEditing(null);
    setCopySource(row);
    if (section === "inspection-jobs")
      setDoc(
        structuredClone({
          environmentCode: row.environmentCode,
          scenarioIds: JSON.parse(row.scenarioIds),
          params: JSON.parse(row.paramsJson || "{}"),
          scheduleType: row.scheduleType,
          intervalSeconds: row.intervalSeconds,
          cronExpression: row.cronExpression,
          zoneId: row.zoneId,
          timeoutSeconds: row.timeoutSeconds,
          failFast: row.failFast,
          enabled: false,
        }),
      );
    const existing = new Set(
      (resources.data || [])
        .filter((item) => item.projectId === row.projectId)
        .map((item) => item.name),
    );
    let index = 1,
      candidate = "";
    do {
      const suffix = index === 1 ? "（副本）" : `（副本${index}）`;
      candidate = String(row.name).slice(0, 120 - suffix.length) + suffix;
      index++;
    } while (existing.has(candidate));
    setName(candidate);
  }
  async function save() {
    const invalid =
      window.document.querySelector<HTMLTextAreaElement>("textarea:invalid");
    if (invalid) {
      invalid.reportValidity();
      return;
    }
    setEditorError("");
    setBusy(true);
    try {
      if (!name.trim()) throw new Error("请输入名称");
      const job = section === "inspection-jobs";
      if (!job && !editorProject) throw new Error("请选择所属项目");
      const body = job
        ? { ...doc, name, version: editing?.version }
        : {
            name,
            document: doc,
            version: editing?.version,
            revision: editing?.revision,
            ...(section === "scenarios" && editing
              ? { projectId: editorProject }
              : {}),
          };
      await api(
        editing
          ? job
            ? `/inspection-jobs/${editing.id}`
            : `/projects/${editing.projectId}/${section}/${editing.id}`
          : job
            ? "/inspection-jobs"
            : `/projects/${editorProject}/${section}`,
        editing ? (job ? "PATCH" : "PUT") : "POST",
        body,
      );
      qc.invalidateQueries();
      setOpen(false);
      message.success(copySource ? "副本已创建" : "已保存");
    } catch (e) {
      setEditorError((e as Error).message);
      message.error((e as Error).message);
    } finally {
      setBusy(false);
    }
  }
  if (logged === null)
    return (
      <div className="loading">
        <Spin size="large" />
      </div>
    );
  if (!logged)
    return (
      <Login
        done={() => {
          api<Doc>("/me").then((me) => {
            setIdentity(me);
            setLogged(true);
          });
          qc.invalidateQueries();
        }}
      />
    );
  const data =
    section === "runs"
      ? runs.data?.items || []
      : (resources.data || []).filter(
          (r) =>
            section === "simple-cases" || !search || r.name.includes(search),
        );
  return (
    <div className={`shell ${sidebarCollapsed ? "sidebar-collapsed" : ""}`}>
      <aside className="sidebar">
        <div className="sidebar-header">
          <div className="brand">
            <DeploymentUnitOutlined />
            {!sidebarCollapsed && <span>API Flow</span>}
          </div>
          <Button
            type="text"
            size="small"
            aria-label={sidebarCollapsed ? "展开侧边栏" : "收起侧边栏"}
            aria-expanded={!sidebarCollapsed}
            icon={
              sidebarCollapsed ? <MenuUnfoldOutlined /> : <MenuFoldOutlined />
            }
            onClick={() => setSidebarCollapsed((value) => !value)}
          />
        </div>
        <nav>
          {nav
            .filter(
              ([key]) =>
                key !== "members" || identity.permissions?.manageMembers,
            )
            .map(([key, label, icon]) =>
              key === "mock" ? (
                <div
                  className={`mock-nav-group ${section === "mock" ? "active" : ""}`}
                  key="mock"
                >
                  <Tooltip
                    title={sidebarCollapsed ? "Mock 服务" : undefined}
                    placement="right"
                  >
                    <button
                      className="mock-nav-parent"
                      aria-label="Mock 服务"
                      aria-expanded={mockExpanded}
                      onClick={() => setMockExpanded((value) => !value)}
                    >
                      {icon}
                      {!sidebarCollapsed && (
                        <>
                          <span>Mock 服务</span>
                          <DownOutlined
                            className={mockExpanded ? "expanded" : ""}
                          />
                        </>
                      )}
                    </button>
                  </Tooltip>
                  {mockExpanded && (
                    <div className="mock-nav-children">
                      {[
                        ["config", "Mock 配置", <ControlOutlined />],
                        ["logs", "调用日志", <FileSearchOutlined />],
                      ].map(([value, title, childIcon]) => (
                        <Tooltip
                          key={String(value)}
                          title={sidebarCollapsed ? title : undefined}
                          placement="right"
                        >
                          <NavLink
                            to={`/mock/${value}`}
                            aria-label={String(title)}
                          >
                            {childIcon}
                            {!sidebarCollapsed && <span>{title}</span>}
                          </NavLink>
                        </Tooltip>
                      ))}
                    </div>
                  )}
                </div>
              ) : (
                <Tooltip
                  key={String(key)}
                  title={sidebarCollapsed ? label : undefined}
                  placement="right"
                >
                  <NavLink to={"/" + key} aria-label={String(label)}>
                    {icon}
                    {!sidebarCollapsed && <span>{label}</span>}
                  </NavLink>
                </Tooltip>
              ),
            )}
        </nav>
        <div className="sidebar-foot">
          {!sidebarCollapsed && (
            <>
              <span className="live-dot" /> 测试与巡检工作台
            </>
          )}
          <Button
            aria-label="退出登录"
            type="text"
            icon={<LogoutOutlined />}
            onClick={() =>
              act(async () => {
                await api("/logout", "POST");
                setLogged(false);
                qc.clear();
              }, "已退出")
            }
          />
        </div>
      </aside>
      <main>
        <header className="topbar">
          <span>
            {section === "environments"
              ? projects.data?.find((p) => p.id === project)?.name || "环境管理"
              : "工作台"}{" "}
            <span className="crumb">/</span> {titles[section]?.[0]}
          </span>
          <Space>
            <span className="admin-badge">
              {identity.username} · {roleLabels[identity.role] || identity.role}
            </span>
          </Space>
        </header>
        <div
          className={
            scenarioEditor || executionView
              ? "content scenario-content"
              : "content"
          }
        >
          {section === "mock" ? (
            <MockPage
              key={location.pathname}
              mode={
                location.pathname.split("/")[2] === "logs" ? "logs" : "config"
              }
              canEdit={canEdit}
            />
          ) : section === "dashboard" ? (
            <DashboardPage />
          ) : section === "projects" ? (
            <ProjectsPage
              projects={projects.data || []}
              loading={projects.isLoading}
              error={projects.error}
              canManage={canManage}
            />
          ) : executionView &&
            location.pathname.replace(/\/$/, "").endsWith("/cases") ? (
            <ExecutionCasesPage key={executionRunId} runId={executionRunId} />
          ) : executionView ? (
            <ExecutionFlowPage
              key={executionRunId}
              runId={executionRunId}
              canEdit={canEdit}
            />
          ) : scenarioEditor ? (
            <ScenarioPage
              key={location.pathname + (filters.get("copyFrom") || "")}
              id={scenarioEditorId}
              projects={projects.data || []}
              canEdit={canEdit}
            />
          ) : singleEditor ? (
            <SingleCasePage
              key={location.pathname + (filters.get("copyFrom") || "")}
              id={singleEditorId}
              projects={projects.data || []}
              canEdit={canEdit}
            />
          ) : section === "members" ? (
            identity.permissions?.manageMembers ? (
              <MembersPage username={identity.username} />
            ) : (
              <Alert type="error" title="仅 Admin 可管理成员" />
            )
          ) : (
            <>
              {(definitionSection || section === "environments") && (
                <div className="project-filter">
                  <span>{definitionSection ? "项目筛选" : "所属项目"}</span>
                  <Select
                    aria-label="按项目筛选"
                    mode={definitionSection ? "multiple" : undefined}
                    allowClear={definitionSection}
                    showSearch
                    optionFilterProp="label"
                    style={{ minWidth: 280, maxWidth: 650 }}
                    placeholder={
                      definitionSection ? "全部项目（可多选）" : "选择项目"
                    }
                    value={definitionSection ? selectedProjectIds : project}
                    onChange={(value) => {
                      const f = new URLSearchParams(filters);
                      f.delete("projectId");
                      f.delete("projectIds");
                      if (definitionSection) {
                        const ids = Array.isArray(value) ? value : [];
                        if (ids.length) f.set("projectIds", ids.join(","));
                      } else {
                        setProject(value as number);
                        f.set("projectId", String(value));
                      }
                      setFilters(f);
                      setPage(1);
                    }}
                    options={projects.data?.map((p) => ({
                      value: p.id,
                      label: p.name,
                    }))}
                  />
                  {section === "environments" && (
                    <Button type="link" onClick={() => navigate("/projects")}>
                      返回项目管理
                    </Button>
                  )}
                </div>
              )}
              <div className="page-heading">
                <div>
                  <h1>{titles[section]?.[0]}</h1>
                  <p>{titles[section]?.[1]}</p>
                </div>
                {section === "apis" && (
                  <Button
                    disabled={!canEdit || !projects.data?.length}
                    onClick={() => setImportOpen(true)}
                  >
                    导入 OpenAPI
                  </Button>
                )}
                {!["runs", "environments"].includes(section) && (
                  <Button
                    type="primary"
                    size="large"
                    icon={<PlusOutlined />}
                    disabled={
                      !canWrite || (section === "environments" && !project)
                    }
                    onClick={() => editor()}
                  >
                    新建
                    {section === "inspection-jobs"
                      ? " Job"
                      : caseSection
                        ? section === "simple-cases"
                          ? "接口用例"
                          : "场景"
                        : section === "apis"
                          ? "接口"
                          : "环境"}
                  </Button>
                )}
              </div>
              {section === "environments" && !project ? (
                <div className="blank">
                  <Empty description="创建第一个项目，开始维护接口与自动化用例" />
                  <Button type="primary" onClick={() => navigate("/projects")}>
                    创建项目
                  </Button>
                </div>
              ) : (
                <>
                  {section === "inspection-jobs" && (
                    <div className="job-summary">
                      <ClockCircleOutlined />
                      <div>
                        <b>让核心业务链路按时接受检查</b>
                        <p>
                          每次巡检保存实际执行配置快照，结果独立保存。暂停 Job
                          不会终止已开始的运行。
                        </p>
                      </div>
                    </div>
                  )}
                  {(resources.error || runs.error) && (
                    <Alert
                      type="error"
                      showIcon
                      title={(resources.error || runs.error)?.message}
                    />
                  )}
                  {section === "runs" && (
                    <div className="run-filters">
                      <Input
                        aria-label="Job 名称搜索"
                        style={{ width: 240, flex: "0 0 240px" }}
                        placeholder="按 Job 名称搜索"
                        allowClear
                        value={jobNameInput}
                        onCompositionStart={() => {
                          jobNameComposing.current = true;
                        }}
                        onCompositionEnd={(event) => {
                          jobNameComposing.current = false;
                          setJobNameInput(event.currentTarget.value);
                          searchJobName(event.currentTarget.value);
                        }}
                        onChange={(event) => {
                          setJobNameInput(event.target.value);
                          if (!jobNameComposing.current)
                            searchJobName(event.target.value);
                        }}
                      />

                      <Select
                        allowClear
                        placeholder="全部状态"
                        value={filters.get("status") || undefined}
                        style={{ width: 140 }}
                        options={Object.entries(labels).map(
                          ([value, label]) => ({
                            value,
                            label,
                          }),
                        )}
                        onChange={(v) => {
                          const f = new URLSearchParams(filters);
                          if (v) f.set("status", v);
                          else f.delete("status");
                          setFilters(f);
                          setPage(1);
                        }}
                      />
                      <Select
                        allowClear
                        placeholder="全部触发方式"
                        value={filters.get("triggerType") || undefined}
                        style={{ width: 150 }}
                        options={[
                          { value: "SCHEDULED", label: "定时" },
                          { value: "MANUAL", label: "手动" },
                          { value: "RERUN", label: "重新运行" },
                        ]}
                        onChange={(v) => {
                          const f = new URLSearchParams(filters);
                          if (v) f.set("triggerType", v);
                          else f.delete("triggerType");
                          setFilters(f);
                          setPage(1);
                        }}
                      />
                      <Button onClick={() => setFilters({})}>清空筛选</Button>
                    </div>
                  )}
                  <section className="table-panel">
                    <div className="table-toolbar">
                      <Space>
                        <b>
                          {section === "runs"
                            ? "运行历史"
                            : "全部" +
                              (section === "inspection-jobs"
                                ? " Job"
                                : caseSection
                                  ? section === "simple-cases"
                                    ? "接口用例"
                                    : "场景"
                                  : section === "apis"
                                    ? "接口"
                                    : "环境")}
                        </b>
                        <span className="count">
                          {section === "runs"
                            ? runs.data?.total || 0
                            : data.length}
                        </span>
                      </Space>
                      {section === "runs" && canEdit && (
                        <Space>
                          <span className="muted">
                            已选择 {selectedRuns.length} 条
                          </span>
                          <Button
                            danger
                            loading={deletingRuns}
                            disabled={!selectedRuns.length}
                            onClick={() =>
                              Modal.confirm({
                                title: `删除选中的 ${selectedRuns.length} 条执行记录？`,
                                content:
                                  "将永久删除所选记录及其场景、步骤和请求响应明细，无法恢复。若有记录已不存在或仍在运行，本次将全部取消。",
                                okText: "批量删除",
                                okButtonProps: { danger: true },
                                onOk: async () => {
                                  setDeletingRuns(true);
                                  try {
                                    await api("/runs/batch-delete", "POST", {
                                      ids: selectedRuns,
                                    });
                                    setSelectedRuns([]);
                                    setPage(1);
                                    setReport(undefined);
                                    qc.removeQueries({ queryKey: ["run"] });
                                    await qc.invalidateQueries({
                                      queryKey: ["runs"],
                                    });
                                    message.success("所选执行记录已删除");
                                  } catch (error) {
                                    message.error((error as Error).message);
                                    throw error;
                                  } finally {
                                    setDeletingRuns(false);
                                  }
                                },
                              })
                            }
                          >
                            批量删除
                          </Button>
                        </Space>
                      )}
                      {!["runs", "environments"].includes(section) && (
                        <Input.Search
                          aria-label={
                            section === "simple-cases"
                              ? "按用例或接口搜索"
                              : "按名称搜索"
                          }
                          placeholder={
                            section === "simple-cases"
                              ? "用例名称 / 接口名称 / path"
                              : "按名称搜索"
                          }
                          value={search}
                          onChange={(e) => setSearch(e.target.value)}
                          style={{ width: 280 }}
                        />
                      )}
                    </div>
                    <Table<Doc>
                      rowKey="id"
                      rowSelection={
                        section === "runs" && canEdit
                          ? {
                              selectedRowKeys: selectedRuns,
                              onChange: setSelectedRuns,
                              getCheckboxProps: (row: Doc) => ({
                                disabled:
                                  deletingRuns ||
                                  ["QUEUED", "RUNNING"].includes(row.status),
                              }),
                            }
                          : undefined
                      }
                      dataSource={data}
                      loading={
                        section === "runs"
                          ? runs.isLoading
                          : resources.isLoading
                      }
                      scroll={{ x: section === "runs" ? 750 : 1600 }}
                      locale={{
                        emptyText: (
                          <Empty
                            description={
                              section === "runs"
                                ? "执行场景或巡检 Job 后，结果将在这里展示"
                                : "暂无记录，点击右上角创建"
                            }
                          />
                        ),
                      }}
                      pagination={
                        section === "runs"
                          ? {
                              current: page,
                              total: runs.data?.total,
                              pageSize: 20,
                              onChange: setPage,
                              showSizeChanger: false,
                            }
                          : { pageSize: 10 }
                      }
                      columns={
                        section === "runs"
                          ? [
                              {
                                title: "运行",
                                dataIndex: "name",
                                render: (v, r) => (
                                  <Button
                                    type="link"
                                    onClick={() =>
                                      window.open(
                                        `/runs/${r.id}/cases`,
                                        "_blank",
                                        "noopener,noreferrer",
                                      )
                                    }
                                  >
                                    {v} <span className="muted">#{r.id}</span>
                                  </Button>
                                ),
                              },
                              {
                                title: "状态",
                                dataIndex: "status",
                                render: (v) => <Status value={v} />,
                              },
                              {
                                title: "执行环境",
                                dataIndex: "environmentCode",
                                render: environmentLabel,
                              },
                              {
                                title: "触发方式",
                                dataIndex: "triggerType",
                                render: (v) =>
                                  v === "SCHEDULED" ? "定时" : "手动",
                              },
                              {
                                title: "结果",
                                render: (_, r) => (
                                  <span>
                                    {r.passedCount} 成功 / {r.failedCount} 失败
                                    / {r.totalCount} 总计
                                  </span>
                                ),
                              },
                              {
                                title: "创建时间",
                                dataIndex: "createdAt",
                                render: time,
                              },
                              {
                                title: "操作",
                                render: (_, r) => (
                                  <Space>
                                    <Button
                                      type="link"
                                      onClick={() =>
                                        window.open(
                                          `/runs/${r.id}/cases`,
                                          "_blank",
                                          "noopener,noreferrer",
                                        )
                                      }
                                    >
                                      查看详情
                                    </Button>
                                    <Button
                                      type="link"
                                      danger
                                      disabled={
                                        !canEdit ||
                                        ["QUEUED", "RUNNING"].includes(r.status)
                                      }
                                      onClick={() =>
                                        Modal.confirm({
                                          title: `删除执行记录 #${r.id}？`,
                                          content:
                                            "将永久删除该记录、场景结果、步骤及请求响应明细，无法恢复；不影响巡检 Job 和场景配置。",
                                          okText: "删除记录",
                                          okButtonProps: { danger: true },
                                          onOk: async () => {
                                            try {
                                              await api(
                                                `/runs/${r.id}`,
                                                "DELETE",
                                              );
                                              if (report === r.id)
                                                setReport(undefined);
                                              if (data.length === 1 && page > 1)
                                                setPage(page - 1);
                                              await qc.invalidateQueries({
                                                queryKey: ["runs"],
                                              });
                                              qc.removeQueries({
                                                queryKey: ["run", r.id],
                                              });
                                              message.success("执行记录已删除");
                                            } catch (error) {
                                              message.error(
                                                (error as Error).message,
                                              );
                                              throw error;
                                            }
                                          },
                                        })
                                      }
                                    >
                                      删除
                                    </Button>
                                  </Space>
                                ),
                              },
                            ]
                          : [
                              {
                                title: "名称",
                                dataIndex: "name",
                                render: (v, r) => (
                                  <div>
                                    <Button
                                      className="name-link"
                                      type="link"
                                      onClick={() => editor(r)}
                                    >
                                      {v}
                                    </Button>
                                    <div className="muted small">#{r.id}</div>
                                  </div>
                                ),
                              },
                              ...(definitionSection
                                ? [
                                    {
                                      title: "项目",
                                      render: (_: any, r: Doc) =>
                                        projects.data?.find(
                                          (p) => p.id === r.projectId,
                                        )?.name || `项目 #${r.projectId}`,
                                    },
                                  ]
                                : []),
                              ...(section === "apis"
                                ? [
                                    {
                                      title: "请求",
                                      render: (_: any, r: Doc) => (
                                        <Space>
                                          <Tag color="blue">
                                            {r.document.method}
                                          </Tag>
                                          <code>{r.document.path}</code>
                                        </Space>
                                      ),
                                    },
                                  ]
                                : section === "environments"
                                  ? [
                                      {
                                        title: "服务",
                                        render: (_: any, r: Doc) =>
                                          Object.keys(
                                            r.document.services || {},
                                          ).join("、"),
                                      },
                                      {
                                        title: "变量",
                                        render: (_: any, r: Doc) =>
                                          Object.keys(
                                            r.document.variables || {},
                                          ).length + " 个",
                                      },
                                    ]
                                  : caseSection
                                    ? [
                                        {
                                          title: "支持环境",
                                          render: (_: any, r: Doc) => (
                                            <Space wrap>
                                              {supportedEnvironments(r).map(
                                                (code) => (
                                                  <Tag key={code}>
                                                    {environmentLabel(code)}
                                                  </Tag>
                                                ),
                                              )}
                                            </Space>
                                          ),
                                        },
                                        {
                                          title: "步骤",
                                          render: (_: any, r: Doc) =>
                                            (r.document.steps || []).length +
                                            " 个主步骤",
                                        },
                                      ]
                                    : [
                                        {
                                          title: "执行环境",
                                          dataIndex: "environmentCode",
                                          render: environmentLabel,
                                        },
                                        {
                                          title: "调度",
                                          render: (_: any, r: Doc) =>
                                            r.scheduleType === "INTERVAL"
                                              ? `每 ${r.intervalSeconds} 秒`
                                              : r.cronExpression,
                                        },
                                        {
                                          title: "状态",
                                          render: (_: any, r: Doc) => (
                                            <Tag
                                              color={
                                                r.enabled
                                                  ? "processing"
                                                  : "default"
                                              }
                                            >
                                              {r.enabled ? "已启用" : "已暂停"}
                                            </Tag>
                                          ),
                                        },
                                        {
                                          title: "下次执行",
                                          dataIndex: "nextFireAt",
                                          render: time,
                                        },
                                      ]),
                              ...([
                                "projects",
                                "apis",
                                "scenarios",
                                "simple-cases",
                                "inspection-jobs",
                              ].includes(section)
                                ? resourceMetadataColumns
                                : []),
                              {
                                title: "操作",
                                render: (_, r) => (
                                  <Space>
                                    <Button
                                      type="link"
                                      disabled={!canWrite}
                                      onClick={() => editor(r)}
                                    >
                                      编辑
                                    </Button>
                                    {[
                                      "scenarios",
                                      "simple-cases",
                                      "apis",
                                      "inspection-jobs",
                                    ].includes(section) && (
                                      <Button
                                        type="link"
                                        icon={<CopyOutlined />}
                                        disabled={!canEdit}
                                        onClick={() => copyResource(r)}
                                      >
                                        复制
                                      </Button>
                                    )}
                                    {caseSection && (
                                      <Button
                                        type="link"
                                        disabled={!canEdit}
                                        icon={<PlayCircleOutlined />}
                                        onClick={() => {
                                          if (r.kind === "SIMPLE_CASE") {
                                            window.open(
                                              `/simple-cases/${r.id}/edit`,
                                              "_blank",
                                              "noopener,noreferrer",
                                            );
                                            return;
                                          }
                                          setRunTarget(r);
                                          const environments =
                                            supportedEnvironments(r);
                                          setExecutionEnvironment(
                                            environments.includes("Test")
                                              ? "Test"
                                              : environments[0],
                                          );
                                        }}
                                      >
                                        执行
                                      </Button>
                                    )}
                                    {[
                                      "scenarios",
                                      "simple-cases",
                                      "apis",
                                    ].includes(section) && (
                                      <Button
                                        type="link"
                                        danger
                                        disabled={!canEdit}
                                        onClick={() =>
                                          Modal.confirm({
                                            title: `删除${section === "apis" ? "接口" : section === "simple-cases" ? "接口用例" : "场景"}“${r.name}”？`,
                                            content:
                                              section === "apis"
                                                ? "删除后将从接口列表移除，历史执行记录保留。被场景引用或仍被排队、执行中的任务使用时不可删除。"
                                                : "删除后将从用例列表移除，历史执行记录保留。被巡检 Job 引用或仍在排队、执行中的场景不可删除。",
                                            okText:
                                              section === "apis"
                                                ? "删除接口"
                                                : "删除用例",
                                            okButtonProps: { danger: true },
                                            onOk: async () => {
                                              try {
                                                await api(
                                                  `/projects/${r.projectId}/${section}/${r.id}`,
                                                  "DELETE",
                                                );
                                                if (editing?.id === r.id)
                                                  setOpen(false);
                                                if (runTarget?.id === r.id)
                                                  setRunTarget(undefined);
                                                await qc.invalidateQueries();
                                                message.success(
                                                  section === "apis"
                                                    ? "接口已删除"
                                                    : "用例已删除",
                                                );
                                              } catch (error) {
                                                message.error(
                                                  (error as Error).message,
                                                );
                                                throw error;
                                              }
                                            },
                                          })
                                        }
                                      >
                                        删除
                                      </Button>
                                    )}
                                    {section === "inspection-jobs" && (
                                      <>
                                        <Button
                                          disabled={!canEdit}
                                          type="link"
                                          onClick={() =>
                                            act(async () => {
                                              const v = await api(
                                                `/inspection-jobs/${r.id}/runs`,
                                                "POST",
                                              );
                                              setReport(v.id);
                                            }, "已创建运行")
                                          }
                                        >
                                          立即执行
                                        </Button>
                                        <Button
                                          disabled={!canEdit}
                                          type="link"
                                          onClick={() =>
                                            act(() =>
                                              api(
                                                `/inspection-jobs/${r.id}/${r.enabled ? "pause" : "enable"}`,
                                                "POST",
                                              ),
                                            )
                                          }
                                        >
                                          {r.enabled ? "暂停" : "启用"}
                                        </Button>
                                        <Button
                                          type="link"
                                          onClick={() =>
                                            navigate(
                                              `/runs?jobName=${encodeURIComponent(r.name)}`,
                                            )
                                          }
                                        >
                                          历史
                                        </Button>
                                        <Button
                                          disabled={!canEdit}
                                          type="link"
                                          danger
                                          onClick={() =>
                                            Modal.confirm({
                                              title: "删除巡检 Job？",
                                              content:
                                                "保留历史运行记录，停止后续调度。",
                                              onOk: () =>
                                                act(
                                                  () =>
                                                    api(
                                                      `/inspection-jobs/${r.id}`,
                                                      "DELETE",
                                                    ),
                                                  "已删除",
                                                ),
                                            })
                                          }
                                        >
                                          删除
                                        </Button>
                                      </>
                                    )}
                                  </Space>
                                ),
                              },
                            ]
                      }
                    />
                  </section>
                  {section === "scenarios" && (
                    <div className="hint">
                      <ApartmentOutlined />{" "}
                      场景内顺序执行；登录令牌等数据通过变量传递。保存后即可执行或加入巡检
                      Job。
                    </div>
                  )}
                </>
              )}
            </>
          )}
        </div>
      </main>
      <ImportApi
        project={
          selectedProjectIds.length === 1 ? selectedProjectIds[0] : undefined
        }
        projects={projects.data || []}
        open={importOpen}
        onClose={() => setImportOpen(false)}
      />
      <Drawer
        title={
          copySource
            ? `复制${section === "apis" ? "接口" : section === "inspection-jobs" ? "巡检 Job" : section === "simple-cases" ? "接口用例" : "场景用例"}`
            : (editing ? (canWrite ? "编辑" : "查看") : "新建") +
              (titles[section]?.[0] || "")
        }
        size="large"
        styles={{ wrapper: { width: Math.min(window.innerWidth, 900) } }}
        open={open}
        onClose={() => setOpen(false)}
        extra={
          <Button
            disabled={!canWrite}
            type="primary"
            onClick={save}
            loading={busy}
          >
            {copySource ? "创建副本" : "保存"}
          </Button>
        }
      >
        {!canWrite ? (
          <>
            <Alert type="info" title="当前账号只有查看权限" />
            <h3>{name}</h3>
            <pre className="payload">{JSON.stringify(doc, null, 2)}</pre>
          </>
        ) : (
          <div className="editor">
            {editorError && (
              <Alert
                style={{ marginBottom: 20 }}
                showIcon
                type="error"
                title={editorError}
              />
            )}
            {copySource && (
              <Alert
                style={{ marginBottom: 20 }}
                showIcon
                type="info"
                title={`复制自“${copySource.name}”。修改后创建独立副本，原配置不变。`}
                description={
                  section === "inspection-jobs"
                    ? "副本默认暂停，保存后可手动启用调度。不复制执行历史或运行状态。"
                    : undefined
                }
              />
            )}
            <label className="field">
              <span>名称</span>
              <Input
                value={name}
                disabled={section === "environments"}
                onChange={(e) => setName(e.target.value)}
                placeholder="输入清晰、易识别的名称"
              />
            </label>
            {definitionSection && (
              <label className="field">
                <span>所属项目</span>
                <Select
                  aria-label="编辑所属项目"
                  disabled={
                    (!!editing && section !== "scenarios") || !!copySource
                  }
                  value={editorProject}
                  placeholder="选择所属项目"
                  showSearch
                  optionFilterProp="label"
                  options={projects.data?.map((p) => ({
                    value: p.id,
                    label: p.name,
                  }))}
                  onChange={setEditorProject}
                />
              </label>
            )}
            {section === "scenarios" &&
              editing &&
              editorProject !== editing.projectId && (
                <Alert
                  type="warning"
                  showIcon
                  title="保存后将迁移到所选项目"
                  description="场景编号及接口引用保持不变。后续执行使用新项目的环境变量和项目变量；巡检 Job 仍引用此场景，历史执行快照保留。"
                />
              )}
            {section === "environments" && (
              <>
                <JsonField
                  label="服务地址（服务标识 → URL）"
                  value={doc.services || {}}
                  onChange={(v) => setDoc({ ...doc, services: v })}
                />
                <JsonField
                  label="环境变量"
                  value={doc.variables || {}}
                  onChange={(v) => setDoc({ ...doc, variables: v })}
                />
                <JsonField
                  label="密钥（加密保存，已有值不回显）"
                  value={doc.secrets || {}}
                  onChange={(v) => setDoc({ ...doc, secrets: v })}
                />
              </>
            )}
            {section === "apis" && (
              <>
                <div className="form-grid">
                  <label className="field">
                    <span>HTTP 方法</span>
                    <Select
                      value={doc.method}
                      onChange={(v) => setDoc({ ...doc, method: v })}
                      options={[
                        "GET",
                        "POST",
                        "PUT",
                        "PATCH",
                        "DELETE",
                        "HEAD",
                        "OPTIONS",
                      ].map((v) => ({ value: v }))}
                    />
                  </label>
                  <label className="field">
                    <span>服务标识</span>
                    <Input
                      value={doc.service}
                      onChange={(e) =>
                        setDoc({ ...doc, service: e.target.value })
                      }
                    />
                  </label>
                </div>
                <label className="field">
                  <span>接口路径</span>
                  <Input
                    value={doc.path}
                    onChange={(e) => setDoc({ ...doc, path: e.target.value })}
                  />
                </label>
                <AccountPicker
                  projectId={editorProject}
                  value={doc.accountName}
                  inherit={false}
                  onChange={(accountName) => setDoc({ ...doc, accountName })}
                />
                <JsonField
                  label="请求头"
                  value={doc.headers || {}}
                  onChange={(v) => setDoc({ ...doc, headers: v })}
                />
                <JsonField
                  label="查询参数"
                  value={doc.query || {}}
                  onChange={(v) => setDoc({ ...doc, query: v })}
                />
                <JsonField
                  label="请求体"
                  value={doc.body ?? null}
                  onChange={(v) => setDoc({ ...doc, body: v })}
                />
              </>
            )}
            {caseSection && (
              <>
                <label className="field">
                  <span>支持环境（至少选择一个）</span>
                  <Select
                    aria-label="场景支持环境"
                    mode="multiple"
                    value={doc.supportedEnvironments || ["Test"]}
                    options={environmentOptions}
                    onChange={(codes) =>
                      setDoc({ ...doc, supportedEnvironments: codes })
                    }
                  />
                </label>
                <Alert
                  showIcon
                  type="info"
                  title={
                    section === "simple-cases"
                      ? "变量引用示例：${env.tenant_id}、${run.email}"
                      : "变量引用示例：${env.tenant_id}、${vars.token}、${loop.item.id}"
                  }
                />
                {section === "simple-cases" ? (
                  <SingleCaseEditor
                    document={doc}
                    projectId={editorProject}
                    onChange={setDoc}
                  />
                ) : (
                  <Tabs
                    items={[
                      {
                        key: "steps",
                        label: "主流程",
                        children: (
                          <StepsEditor
                            value={doc.steps || []}
                            onChange={(v) => setDoc({ ...doc, steps: v })}
                            projectId={editorProject}
                          />
                        ),
                      },
                      {
                        key: "finally",
                        label: "清理步骤",
                        children: (
                          <StepsEditor
                            value={doc.finally || []}
                            onChange={(v) => setDoc({ ...doc, finally: v })}
                            projectId={editorProject}
                          />
                        ),
                      },
                    ]}
                  />
                )}
              </>
            )}
            {section === "inspection-jobs" && (
              <>
                <label className="field">
                  <span>执行环境</span>
                  <Select
                    aria-label="巡检执行环境"
                    value={doc.environmentCode}
                    options={environmentOptions}
                    onChange={(code) =>
                      setDoc({ ...doc, environmentCode: code })
                    }
                  />
                </label>
                <JobCasePicker
                  ids={doc.scenarioIds || []}
                  environmentCode={doc.environmentCode}
                  scenarios={jobScenarios.data || []}
                  projects={projects.data || []}
                  onChange={(ids) => setDoc({ ...doc, scenarioIds: ids })}
                />
                <div className="form-grid">
                  <label className="field">
                    <span>调度类型</span>
                    <Select
                      value={doc.scheduleType}
                      onChange={(v) => setDoc({ ...doc, scheduleType: v })}
                      options={[
                        { value: "INTERVAL", label: "固定间隔" },
                        { value: "CRON", label: "Cron 表达式" },
                      ]}
                    />
                  </label>
                  <label className="field">
                    <span>时区</span>
                    <Input
                      value={doc.zoneId}
                      onChange={(e) =>
                        setDoc({ ...doc, zoneId: e.target.value })
                      }
                    />
                  </label>
                </div>
                {doc.scheduleType === "INTERVAL" ? (
                  <label className="field">
                    <span>间隔（秒，至少 10 秒）</span>
                    <InputNumber
                      min={10}
                      max={2592000}
                      value={doc.intervalSeconds}
                      onChange={(v) => setDoc({ ...doc, intervalSeconds: v })}
                    />
                  </label>
                ) : (
                  <label className="field">
                    <span>Cron（秒 分 时 日 月 周）</span>
                    <Input
                      placeholder="0 0 9 * * *"
                      value={doc.cronExpression}
                      onChange={(e) =>
                        setDoc({ ...doc, cronExpression: e.target.value })
                      }
                    />
                  </label>
                )}
                <Space>
                  <Button
                    onClick={() =>
                      act(
                        async () =>
                          setPreview(
                            await api("/schedules/preview", "POST", doc),
                          ),
                        "调度规则有效",
                      )
                    }
                  >
                    预览执行时间
                  </Button>
                  <Switch
                    checked={doc.enabled}
                    onChange={(v) => setDoc({ ...doc, enabled: v })}
                  />
                  <span>启用调度</span>
                </Space>
                {preview.length > 0 && (
                  <div className="schedule-preview">
                    {preview.map((t) => (
                      <div key={t}>
                        <ClockCircleOutlined /> {time(t)}
                      </div>
                    ))}
                  </div>
                )}
                <JsonField
                  label="运行参数（使用 ${run.name} 引用）"
                  value={doc.params || {}}
                  onChange={(v) => setDoc({ ...doc, params: v })}
                />
                <label className="field">
                  <span>Job 超时（秒）</span>
                  <InputNumber
                    min={1}
                    max={1800}
                    value={doc.timeoutSeconds}
                    onChange={(v) => setDoc({ ...doc, timeoutSeconds: v })}
                  />
                </label>
                <Space>
                  <Switch
                    checked={doc.failFast}
                    onChange={(v) => setDoc({ ...doc, failFast: v })}
                  />
                  用例失败后停止后续用例
                </Space>
                <Alert
                  type="info"
                  title="同一个 Job 禁止重叠执行；上一次未结束时，新触发记为跳过。"
                />
              </>
            )}
          </div>
        )}
      </Drawer>
      <Modal
        title={runTarget?.kind === "SIMPLE_CASE" ? "执行接口用例" : "执行场景"}
        open={!!runTarget}
        onCancel={() => setRunTarget(undefined)}
        onOk={() =>
          act(async () => {
            if (!executionEnvironment) throw new Error("请选择执行环境");
            const resultTab =
              runTarget!.kind === "SIMPLE_CASE"
                ? undefined
                : reserveExecutionTab();
            try {
              const r = await api(
                `/${runTarget!.kind === "SIMPLE_CASE" ? "simple-cases" : "scenarios"}/${runTarget!.id}/runs`,
                "POST",
                {
                  environmentCode: executionEnvironment,
                  params: runParams,
                },
              );
              setRunTarget(undefined);
              if (resultTab) {
                if (!resultTab.closed)
                  resultTab.location.replace(`/runs/${r.id}/flow`);
              } else setReport(r.id);
            } catch (error) {
              resultTab?.close();
              throw error;
            }
          }, "已创建运行")
        }
      >
        <p>执行当前保存的用例配置，结果独立保存为历史记录。</p>
        <JsonField label="运行参数" value={runParams} onChange={setRunParams} />
        <Select
          style={{ width: "100%" }}
          aria-label="手动执行环境"
          value={executionEnvironment}
          onChange={setExecutionEnvironment}
          placeholder="选择环境"
          options={environmentOptions.filter(
            (e) =>
              runTarget && supportedEnvironments(runTarget).includes(e.value),
          )}
        />
      </Modal>
      <Drawer
        title={`运行详情 #${report || ""}`}
        open={!!report}
        onClose={() => setReport(undefined)}
        styles={{ wrapper: { width: Math.min(window.innerWidth, 1000) } }}
        extra={
          detail.data &&
          ["RUNNING", "QUEUED"].includes(detail.data.status) && (
            <Button
              disabled={!canEdit}
              danger
              onClick={() =>
                act(() => api(`/runs/${report}/cancel`, "POST"), "已请求停止")
              }
            >
              停止运行
            </Button>
          )
        }
      >
        {detail.isLoading ? (
          <Spin />
        ) : detail.error ? (
          <Alert type="error" title={detail.error.message} />
        ) : (
          detail.data && (
            <>
              <div className="report-title">
                <h2>{detail.data.name}</h2>
                <Status value={detail.data.status} />
                <Tag>{environmentLabel(detail.data.environmentCode)}</Tag>
              </div>
              <div className="report-stats">
                <div>
                  <b>{detail.data.totalCount}</b>用例总数
                </div>
                <div>
                  <b className="success">{detail.data.passedCount}</b>成功
                </div>
                <div>
                  <b className="failure">{detail.data.failedCount}</b>失败
                </div>
                <div>
                  <b>{detail.data.skippedCount}</b>跳过 / 未完成
                </div>
              </div>
              <Button
                disabled={!canEdit}
                style={{ marginBottom: 20 }}
                onClick={() =>
                  act(async () => {
                    const run = await api(`/runs/${report}/rerun`, "POST");
                    setReport(run.id);
                  }, "已创建新运行")
                }
              >
                基于历史快照重新运行
              </Button>
              <p className="muted">
                开始：{time(detail.data.startedAt)}　结束：
                {time(detail.data.finishedAt)}
              </p>
              {detail.data.errorSummary && (
                <Alert type="error" title={detail.data.errorSummary} />
              )}
              <Collapse
                items={detail.data.results?.map((r: Doc, i: number) => ({
                  key: i,
                  label: (
                    <Space>
                      <Status value={r.status} />
                      <b>{r.name}</b>
                    </Space>
                  ),
                  children: (
                    <>
                      <p className="failure">{r.error}</p>
                      <StepTree steps={r.steps || []} />
                    </>
                  ),
                }))}
              />
              <Button
                style={{ marginTop: 20 }}
                onClick={() => {
                  setReport(undefined);
                  navigate("/runs");
                }}
                icon={<ArrowRightOutlined />}
              >
                查看全部执行记录
              </Button>
            </>
          )
        )}
      </Drawer>
    </div>
  );
}
createRoot(document.getElementById("root")!).render(
  <React.StrictMode>
    <ConfigProvider
      locale={zhCN}
      theme={{
        token: {
          colorPrimary: "#2458a4",
          borderRadius: 6,
          fontFamily: '"PingFang SC", "Microsoft YaHei", sans-serif',
          colorBgLayout: "#f4f6fa",
        },
      }}
    >
      <AntApp>
        <QueryClientProvider client={client}>
          <BrowserRouter>
            <Workspace />
          </BrowserRouter>
        </QueryClientProvider>
      </AntApp>
    </ConfigProvider>
  </React.StrictMode>,
);
