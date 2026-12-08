import { useEffect, useState } from "react";
import { useNavigate, useSearchParams } from "react-router-dom";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import {
  Alert,
  App,
  Button,
  Drawer,
  Empty,
  Input,
  Modal,
  Select,
  Space,
  Spin,
  Tabs,
} from "antd";
import {
  ApiOutlined,
  BranchesOutlined,
  ReloadOutlined,
  SwapOutlined,
  EditOutlined,
  HourglassOutlined,
  StopOutlined,
  CopyOutlined,
  DeleteOutlined,
  ArrowUpOutlined,
  ArrowDownOutlined,
  SettingOutlined,
  UndoOutlined,
  RedoOutlined,
  PlayCircleOutlined,
} from "@ant-design/icons";
import { api, type Doc } from "./api";
import { reserveExecutionTab } from "./executionTab";
import { environmentOptions } from "./environments";
import { reconcileEnvironment } from "./singleCaseState";
import { newStep, JsonField } from "./StepsEditor";
import { CaseVariableFields } from "./CaseVariableFields";
import { HelpTip } from "./HelpTip";
import { ScenarioFlowCanvas } from "./ScenarioFlowCanvas";
import { ScenarioStepInspector } from "./ScenarioStepInspector";
import { ScenarioRunReport } from "./ScenarioRunReport";
import {
  arrayAt,
  changeAt,
  duplicateStep,
  stepLabels,
  stepLocations,
  type Position,
} from "./scenarioFlow";
const palette = [
  ["HTTP", <ApiOutlined />],
  ["IF", <BranchesOutlined />],
  ["FOREACH", <SwapOutlined />],
  ["POLL", <ReloadOutlined />],
  ["SET_VARIABLE", <EditOutlined />],
  ["WAIT", <HourglassOutlined />],
  ["TERMINATE", <StopOutlined />],
] as const;
export function ScenarioPage({
  id,
  projects,
  canEdit,
}: {
  id?: number;
  projects: Doc[];
  canEdit: boolean;
}) {
  const navigate = useNavigate(),
    qc = useQueryClient(),
    { message } = App.useApp();
  const [params] = useSearchParams();
  const copyFrom = Number(params.get("copyFrom")) || undefined,
    sourceId = id || copyFrom;
  const source = useQuery<Doc>({
    queryKey: ["scenario", sourceId],
    queryFn: () => api(`/scenarios/${sourceId}`),
    enabled: !!sourceId,
  });
  const [loaded, setLoaded] = useState(!sourceId),
    [saved, setSaved] = useState<Doc>();
  const [name, setName] = useState(""),
    [project, setProject] = useState<number | undefined>(
      Number(params.get("projectId")) || undefined,
    );
  const [doc, setDoc] = useState<Doc>({
    steps: [],
    finally: [],
    supportedEnvironments: ["Test"],
  });
  const [area, setArea] = useState("steps"),
    [selected, setSelected] = useState<string>(),
    [insertion, setInsertion] = useState<Position>();
  const [settings, setSettings] = useState(false),
    [execute, setExecute] = useState(false),
    [environment, setEnvironment] = useState("Test"),
    [runParams, setRunParams] = useState<Doc>({});
  const [busy, setBusy] = useState(false),
    [error, setError] = useState(""),
    [runId, setRunId] = useState<number | undefined>(
      Number(params.get("runId")) || undefined,
    );
  useEffect(() => {
    if (source.data && !loaded) {
      setSaved(copyFrom ? undefined : source.data);
      setName(source.data.name + (copyFrom ? "（副本）" : ""));
      setProject(source.data.projectId);
      setDoc(structuredClone(source.data.document));
      setLoaded(true);
    }
  }, [source.data, loaded, copyFrom]);
  const dirty =
    loaded &&
    (saved
      ? name !== saved.name ||
        project !== saved.projectId ||
        JSON.stringify(doc) !== JSON.stringify(saved.document)
      : !!name.trim() ||
        (doc.steps || []).length > 0 ||
        (doc.finally || []).length > 0);
  useEffect(() => {
    if (!dirty) return;
    const beforeUnload = (event: BeforeUnloadEvent) => {
      event.preventDefault();
      event.returnValue = "";
    };
    window.addEventListener("beforeunload", beforeUnload);
    return () => window.removeEventListener("beforeunload", beforeUnload);
  }, [dirty]);
  const back = () => {
    if (!dirty) {
      navigate("/scenarios");
      return;
    }
    Modal.confirm({
      title: "离开场景编辑？",
      content: "当前修改尚未保存，离开后将丢失。",
      okText: "放弃修改并离开",
      onOk: () => navigate("/scenarios"),
    });
  };
  const steps: Doc[] = doc[area] || [];
  const locations = stepLocations(steps),
    current = locations.find((item) => item.step.id === selected);
  const effectiveEnvironment = reconcileEnvironment(
    doc.supportedEnvironments || [],
    environment,
  );
  const [past, setPast] = useState<Doc[][]>([]),
    [future, setFuture] = useState<Doc[][]>([]);
  const replaceSteps = (next: Doc[]) => {
    setPast((previous) => [...previous.slice(-49), structuredClone(steps)]);
    setFuture([]);
    setDoc({ ...doc, [area]: next });
  };
  function undo() {
    if (!past.length) return;
    setFuture((previous) => [structuredClone(steps), ...previous]);
    setDoc({ ...doc, [area]: past[past.length - 1] });
    setPast((previous) => previous.slice(0, -1));
    setSelected(undefined);
    setInsertion(undefined);
  }
  function redo() {
    if (!future.length) return;
    setPast((previous) => [...previous, structuredClone(steps)]);
    setDoc({ ...doc, [area]: future[0] });
    setFuture((previous) => previous.slice(1));
    setSelected(undefined);
    setInsertion(undefined);
  }
  function add(type: string) {
    if (!canEdit) return;
    const position =
      insertion ||
      (current
        ? { path: current.parent, index: current.index + 1 }
        : { path: [], index: steps.length });
    if (position.path.length / 2 > 10) {
      message.error("嵌套不能超过 10 层");
      return;
    }
    if (
      stepLocations(doc.steps || []).length +
        stepLocations(doc.finally || []).length >=
      500
    ) {
      message.error("最多配置 500 个步骤");
      return;
    }
    const value = newStep(type);
    replaceSteps(
      changeAt(steps, position.path, (list) =>
        list.splice(position.index, 0, value),
      ),
    );
    setSelected(value.id);
    setInsertion(undefined);
  }
  function patch(value: Doc) {
    if (current)
      replaceSteps(
        changeAt(steps, current.parent, (list) => {
          list[current.index] = { ...list[current.index], ...value };
        }),
      );
  }
  function move(delta: number) {
    if (!current) return;
    replaceSteps(
      changeAt(steps, current.parent, (list) => {
        const target = current.index + delta;
        if (target < 0 || target >= list.length) return;
        [list[current.index], list[target]] = [
          list[target],
          list[current.index],
        ];
      }),
    );
  }
  async function persist(run: boolean) {
    let resultTab: Window | undefined;
    setBusy(true);
    setError("");
    try {
      const invalid =
        window.document.querySelector<HTMLTextAreaElement>("textarea:invalid");
      if (invalid) {
        invalid.reportValidity();
        throw new Error("请修正 JSON 配置");
      }
      if (!name.trim() || !project) throw new Error("请填写场景名称和所属项目");
      if (run && !effectiveEnvironment) throw new Error("请选择支持的执行环境");
      if (run) resultTab = reserveExecutionTab();
      const result = await api<Doc>(
        saved
          ? `/projects/${saved.projectId}/scenarios/${saved.id}`
          : `/projects/${project}/scenarios`,
        saved ? "PUT" : "POST",
        {
          name: name.trim(),
          document: doc,
          projectId: project,
          revision: saved?.revision,
        },
      );
      setSaved(result);
      qc.setQueryData(["scenario", result.id], result);
      await qc.invalidateQueries({ queryKey: ["resources"] });
      await qc.invalidateQueries({ queryKey: ["job-scenarios"] });
      if (run) {
        const created = await api<Doc>(`/scenarios/${result.id}/runs`, "POST", {
          environmentCode: effectiveEnvironment,
          params: runParams,
        });
        setExecute(false);
        message.success("已保存并开始执行");
        if (resultTab && !resultTab.closed)
          resultTab.location.replace(`/runs/${created.id}/flow`);
        if (!id) navigate(`/scenarios/${result.id}/edit`, { replace: true });
        return;
      }
      if (!id) navigate(`/scenarios/${result.id}/edit`, { replace: true });
      message.success(run ? "已保存并开始执行" : "场景已保存");
    } catch (e) {
      resultTab?.close();
      setError((e as Error).message);
    } finally {
      setBusy(false);
    }
  }
  if (!loaded && source.isLoading) return <Spin />;
  if (source.error) return <Alert type="error" title={source.error.message} />;
  return (
    <div className="scenario-page">
      <h1 className="sr-only">场景编排</h1>
      <div className="scenario-page-heading">
        <div className="scenario-metadata">
          <Input
            aria-label="场景名称"
            placeholder="输入场景名称"
            disabled={!canEdit}
            value={name}
            onChange={(e) => setName(e.target.value)}
          />
          <Select
            aria-label="场景所属项目"
            placeholder="所属项目"
            disabled={!canEdit}
            showSearch
            optionFilterProp="label"
            value={project}
            options={projects.map((p) => ({ value: p.id, label: p.name }))}
            onChange={setProject}
          />
          <Select
            aria-label="场景支持环境"
            mode="multiple"
            placeholder="支持环境"
            disabled={!canEdit}
            value={doc.supportedEnvironments}
            options={environmentOptions}
            onChange={(supportedEnvironments) =>
              setDoc({ ...doc, supportedEnvironments })
            }
          />
        </div>
        <Space className="scenario-header-actions">
          <Button onClick={back}>返回列表</Button>
          <Button icon={<SettingOutlined />} onClick={() => setSettings(true)}>
            场景设置
          </Button>
          <Button
            disabled={!canEdit}
            loading={busy}
            onClick={() => persist(false)}
          >
            保存
          </Button>
          <Button
            type="primary"
            icon={<PlayCircleOutlined />}
            disabled={!canEdit}
            onClick={() => setExecute(true)}
          >
            保存并执行
          </Button>
        </Space>
      </div>
      {saved && project !== saved.projectId && (
        <Alert
          type="warning"
          showIcon
          title="保存后迁移所属项目，后续执行使用新项目变量与环境，原接口引用和历史快照保留。"
        />
      )}
      {error && (
        <Alert
          type="error"
          showIcon
          title={error}
          style={{ marginBottom: 12 }}
        />
      )}
      <div className="scenario-flow-toolbar">
        <Tabs
          activeKey={area}
          onChange={(key) => {
            setArea(key);
            setPast([]);
            setFuture([]);
            setSelected(undefined);
            setInsertion(undefined);
          }}
          items={[
            {
              key: "steps",
              label: `主流程（${stepLocations(doc.steps || []).length}）`,
            },
            {
              key: "finally",
              label: `清理流程（${stepLocations(doc.finally || []).length}）`,
            },
          ]}
        />
        <Space>
          <Button
            aria-label="撤销步骤编辑"
            disabled={!canEdit || !past.length}
            icon={<UndoOutlined />}
            onClick={undo}
          >
            撤销
          </Button>
          <Button
            aria-label="重做步骤编辑"
            disabled={!canEdit || !future.length}
            icon={<RedoOutlined />}
            onClick={redo}
          >
            重做
          </Button>
        </Space>
        <span className="muted small">
          选择节点配置，按顺序自动连线
          <HelpTip
            label="流程编排说明"
            content="左侧点击添加步骤，默认插入选中节点之后。判断和循环请先选择对应分支。清理流程独立执行，连接关系由步骤结构自动生成。"
          />
        </span>
      </div>
      <div
        className={`scenario-workbench ${current ? "has-selection" : "no-selection"}`}
      >
        <aside className="flow-palette">
          <h3>添加步骤</h3>
          {palette.map(([type, icon]) => (
            <Button
              key={type}
              disabled={!canEdit}
              icon={icon}
              onClick={() => add(type)}
            >
              {stepLabels[type]}
            </Button>
          ))}
          <Button
            type="dashed"
            disabled={!canEdit}
            onClick={() => {
              setSelected(undefined);
              setInsertion({ path: [], index: steps.length });
            }}
          >
            添加到流程末尾
          </Button>
          <p className="muted small">
            {insertion
              ? "已选择插入位置，点击步骤类型添加。"
              : current
                ? "新增步骤将插入选中节点之后。"
                : "点击步骤类型开始编排。"}
          </p>
        </aside>
        <ScenarioFlowCanvas
          steps={steps}
          selected={selected}
          onSelect={(id) => {
            setSelected(id);
            setInsertion(undefined);
          }}
          onInsert={(position) => {
            setInsertion(position);
            setSelected(undefined);
          }}
        />
        <aside className="flow-inspector">
          {current ? (
            <>
              <div className="flow-node-actions">
                <Button
                  type="link"
                  size="small"
                  onClick={() => setSelected(undefined)}
                >
                  收起配置
                </Button>
                <Space.Compact>
                  <Button
                    aria-label="上移步骤"
                    disabled={!canEdit || current.index === 0}
                    icon={<ArrowUpOutlined />}
                    onClick={() => move(-1)}
                  />
                  <Button
                    aria-label="下移步骤"
                    disabled={
                      !canEdit ||
                      current.index ===
                        arrayAt(steps, current.parent).length - 1
                    }
                    icon={<ArrowDownOutlined />}
                    onClick={() => move(1)}
                  />
                  <Button
                    aria-label="复制步骤"
                    disabled={!canEdit}
                    icon={<CopyOutlined />}
                    onClick={() => {
                      const copy = duplicateStep(current.step);
                      replaceSteps(
                        changeAt(steps, current.parent, (list) =>
                          list.splice(current.index + 1, 0, copy),
                        ),
                      );
                      setSelected(copy.id);
                    }}
                  />
                  <Button
                    aria-label="删除步骤"
                    danger
                    disabled={!canEdit}
                    icon={<DeleteOutlined />}
                    onClick={() =>
                      Modal.confirm({
                        title: "删除此步骤及其分支？",
                        onOk: () => {
                          replaceSteps(
                            changeAt(steps, current.parent, (list) =>
                              list.splice(current.index, 1),
                            ),
                          );
                          setSelected(undefined);
                        },
                      })
                    }
                  />
                </Space.Compact>
              </div>
              {canEdit ? (
                <ScenarioStepInspector
                  key={current.step.id}
                  step={current.step}
                  projectId={project}
                  onChange={patch}
                  onBranch={(key) => {
                    setInsertion({
                      path: [...current.path, key],
                      index: (current.step[key] || []).length,
                    });
                    message.info("已选择分支，请在左侧添加步骤");
                  }}
                />
              ) : (
                <pre className="payload">
                  {JSON.stringify(current.step, null, 2)}
                </pre>
              )}
            </>
          ) : (
            <div className="flow-inspector-empty">
              <Empty
                image={Empty.PRESENTED_IMAGE_SIMPLE}
                description={
                  insertion
                    ? "请在左侧选择要添加的步骤类型"
                    : "点击画布中的步骤，在这里编辑配置"
                }
              />
            </div>
          )}
        </aside>
      </div>
      <Drawer
        title="场景设置"
        open={settings}
        onClose={() => setSettings(false)}
        styles={{ wrapper: { width: 520 } }}
      >
        {canEdit ? (
          <CaseVariableFields document={doc} onChange={setDoc} />
        ) : (
          <pre>{JSON.stringify(doc.variables || {}, null, 2)}</pre>
        )}
      </Drawer>
      <Modal
        title="执行场景"
        open={execute}
        onCancel={() => setExecute(false)}
        onOk={() => persist(true)}
        confirmLoading={busy}
        okText="保存并执行"
        okButtonProps={{ disabled: !canEdit || !effectiveEnvironment }}
      >
        <label className="field">
          <span>执行环境</span>
          <Select
            aria-label="场景执行环境"
            style={{ width: "100%" }}
            value={effectiveEnvironment}
            options={environmentOptions.filter((option) =>
              doc.supportedEnvironments?.includes(option.value),
            )}
            onChange={setEnvironment}
          />
        </label>
        <JsonField label="运行参数" value={runParams} onChange={setRunParams} />
        <p className="muted">保存当前修改后执行，结果会展示在执行记录中。</p>
      </Modal>
      <Drawer
        title="场景执行结果"
        open={!!runId}
        onClose={() => setRunId(undefined)}
        styles={{ wrapper: { width: Math.min(window.innerWidth, 760) } }}
      >
        {runId && <ScenarioRunReport runId={runId} canEdit={canEdit} />}
      </Drawer>
    </div>
  );
}
