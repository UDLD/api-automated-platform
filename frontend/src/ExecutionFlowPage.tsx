import { useEffect, useState } from "react";
import { useNavigate, useSearchParams } from "react-router-dom";
import { useQuery } from "@tanstack/react-query";
import {
  App,
  Alert,
  Button,
  Empty,
  Space,
  Spin,
  Switch,
  Tabs,
  Tag,
} from "antd";
import { api, labels, time, type Doc } from "./api";
import { environmentLabel } from "./environments";
import { ScenarioFlowCanvas } from "./ScenarioFlowCanvas";
import { ExecutionStepDetail } from "./ExecutionStepDetail";
import { currentStep, executionStates, executionLabels } from "./executionFlow";
import { stepLocations } from "./scenarioFlow";

export function ExecutionFlowPage({
  runId,
  canEdit,
}: {
  runId: number;
  canEdit: boolean;
}) {
  const navigate = useNavigate(),
    { message } = App.useApp();
  const [params] = useSearchParams();
  const requestedCaseId = Number(params.get("caseId")) || undefined;
  const run = useQuery<Doc>({
    queryKey: ["execution-flow-run", runId],
    queryFn: () => api(`/runs/${runId}`),
    refetchInterval: (q) =>
      ["QUEUED", "RUNNING"].includes(q.state.data?.status) ? 1000 : false,
  });
  const flow = useQuery<Doc>({
    queryKey: ["execution-flow-definition", runId],
    queryFn: () => api(`/runs/${runId}/flow`),
  });
  const [caseId, setCaseId] = useState<number | undefined>(
      Number(params.get("caseId")) || undefined,
    ),
    [area, setArea] = useState("steps"),
    [selected, setSelected] = useState<string>(),
    [follow, setFollow] = useState(true),
    [busy, setBusy] = useState(false);
  const cases: Doc[] = flow.data?.cases || [];
  useEffect(() => {
    if (cases.length > 1 && !requestedCaseId)
      navigate(`/runs/${runId}/cases`, { replace: true });
  }, [flow.dataUpdatedAt, requestedCaseId, runId, navigate]);
  const blueprint = cases.find((item) => item.id === caseId) || cases[0];
  const result = run.data?.results?.find(
    (item: Doc) => String(item.id) === String(blueprint?.id),
  );
  const records: Doc[] = result?.steps || [];
  const active = ["QUEUED", "RUNNING"].includes(run.data?.status);
  const caseActive =
    active && (!result || ["QUEUED", "RUNNING"].includes(result.status));
  const displayedStatus = result?.status || (active ? "PENDING" : "NOT_RUN");
  const states = executionStates(records, run.data?.status || "QUEUED");
  const document = blueprint?.document || {};
  const all = stepLocations(document.steps || []).concat(
    stepLocations(document.finally || []),
  );
  const selectedStep = all.find((item) => item.step.id === selected)?.step;
  const leaf = active ? currentStep(records) : undefined;
  useEffect(() => {
    if (!cases.length) return;
    if (follow && active && !requestedCaseId) {
      const runningCase = run.data?.results?.find(
        (item: Doc) => item.status === "RUNNING",
      );
      if (
        runningCase &&
        cases.some((item) => String(item.id) === String(runningCase.id)) &&
        String(blueprint?.id) !== String(runningCase.id)
      ) {
        setCaseId(Number(runningCase.id));
        return;
      }
    }
    if (!caseId) {
      const failedCase =
        !active &&
        run.data?.results?.find(
          (item: Doc) =>
            item.status === "FAILED" &&
            cases.some((c) => String(c.id) === String(item.id)),
        );
      setCaseId(failedCase ? Number(failedCase.id) : blueprint.id);
      return;
    }
    if (follow) {
      const target = active
        ? currentStep(records)
        : records.filter((item) => item.status === "FAILED").at(-1)?.id ||
          records
            .filter((item) =>
              stepLocations(document.steps || []).some(
                (node) => node.step.id === item.id,
              ),
            )
            .at(-1)?.id;
      if (target) {
        setSelected(target);
        setArea(
          stepLocations(document.finally || []).some(
            (item) => item.step.id === target,
          )
            ? "finally"
            : "steps",
        );
      }
    }
  }, [run.dataUpdatedAt, flow.dataUpdatedAt, follow, caseId]);
  const completed = all.filter(
    (item) => states[item.step.id] && states[item.step.id].status !== "RUNNING",
  ).length;
  const failures = all.filter(
    (item) => states[item.step.id]?.status === "FAILED",
  ).length;
  const waiting = all.filter((item) => !states[item.step.id]).length;
  async function stop() {
    try {
      setBusy(true);
      await api(`/runs/${runId}/cancel`, "POST");
      await run.refetch();
      message.info("已请求停止运行");
    } catch (error) {
      message.error((error as Error).message);
    } finally {
      setBusy(false);
    }
  }
  async function rerun() {
    try {
      setBusy(true);
      const value = await api<Doc>(`/runs/${runId}/rerun`, "POST");
      navigate(`/runs/${value.id}/flow`);
    } catch (error) {
      message.error((error as Error).message);
    } finally {
      setBusy(false);
    }
  }
  if (run.isLoading || flow.isLoading) return <Spin />;
  if (run.error || flow.error)
    return <Alert type="error" title={(run.error || flow.error)?.message} />;
  if (cases.length > 1 && !requestedCaseId) return <Spin />;
  return (
    <div className="execution-flow-page">
      <div className="execution-page-heading">
        <div>
          <h1>{blueprint?.name || run.data?.name || "执行结果"}</h1>
          <Space>
            <Tag
              color={
                displayedStatus === "PASSED"
                  ? "success"
                  : displayedStatus === "FAILED"
                    ? "error"
                    : displayedStatus === "RUNNING"
                      ? "processing"
                      : "default"
              }
            >
              {executionLabels[displayedStatus] ||
                labels[displayedStatus] ||
                displayedStatus}
            </Tag>
            <span className="muted">运行 #{runId}</span>
            {cases.length > 1 && (
              <span className="muted">所属运行：{run.data?.name}</span>
            )}
            <Tag>{environmentLabel(run.data?.environmentCode)}</Tag>
          </Space>
        </div>
        <Space wrap>
          {cases.length > 1 && (
            <Button onClick={() => navigate(`/runs/${runId}/cases`)}>
              用例结果列表
            </Button>
          )}
          <Button onClick={() => navigate("/runs")}>执行记录</Button>
          {blueprint?.kind === "SIMPLE_CASE" && (
            <Button
              href={`/simple-cases/${blueprint.id}/edit`}
              target="_blank"
              rel="noopener noreferrer"
            >
              编辑用例
            </Button>
          )}
          {blueprint?.kind === "SCENARIO" && (
            <Button
              href={`/scenarios/${blueprint.id}/edit`}
              target="_blank"
              rel="noopener noreferrer"
            >
              编辑场景
            </Button>
          )}
          {active && canEdit ? (
            <Button danger loading={busy} onClick={stop}>
              {cases.length > 1 ? "停止整次运行" : "停止运行"}
            </Button>
          ) : (
            canEdit && (
              <Button loading={busy} onClick={rerun}>
                {cases.length > 1 ? "按快照重新执行全部用例" : "按快照重新执行"}
              </Button>
            )
          )}
        </Space>
      </div>
      {blueprint && (
        <h2 className="execution-current-case">当前用例：{blueprint.name}</h2>
      )}
      <div className="execution-metrics">
        <div>
          <span>已执行节点</span>
          <strong>
            {completed} / {all.length}
          </strong>
        </div>
        <div>
          <span>当前步骤</span>
          <strong>
            {leaf
              ? all.find((item) => item.step.id === leaf)?.step.name || leaf
              : caseActive
                ? "等待执行"
                : "执行结束"}
          </strong>
        </div>
        <div>
          <span>失败节点</span>
          <strong>{failures}</strong>
        </div>
        <div>
          <span>{caseActive ? "待执行节点" : "未执行节点"}</span>
          <strong>{waiting}</strong>
        </div>
      </div>
      {run.data?.errorSummary && (
        <Alert type="error" showIcon title={run.data.errorSummary} />
      )}
      {result?.error && <Alert type="error" showIcon title={result.error} />}
      <div className="execution-flow-toolbar">
        <Tabs
          activeKey={area}
          onChange={(value) => {
            setArea(value);
            setFollow(false);
            setSelected(undefined);
          }}
          items={[
            { key: "steps", label: "主流程" },
            { key: "finally", label: "清理流程" },
          ]}
        />
        <Space>
          <Switch
            aria-label="跟随执行步骤"
            checked={follow}
            onChange={setFollow}
          />
          <span>跟随执行</span>
        </Space>
      </div>
      <div className="execution-legend">
        {[
          "RUNNING",
          "PASSED",
          "FAILED",
          active ? "PENDING" : "NOT_RUN",
          "SKIPPED",
        ].map((status) => (
          <span key={status}>
            <i className={`execution-dot dot-${status.toLowerCase()}`} />
            {executionLabels[status]}
          </span>
        ))}
        <span className="muted">
          未执行包含未命中分支、停用或提前结束的节点
        </span>
      </div>
      {!cases.length ? (
        <Empty description="本次运行没有可视化流程快照，请查看错误信息或执行记录" />
      ) : (
        <div className="execution-flow-workbench">
          <ScenarioFlowCanvas
            steps={document[area] || []}
            selected={selected}
            execution={states}
            executionFinished={
              !active ||
              (result && !["QUEUED", "RUNNING"].includes(result.status))
            }
            onSelect={(id) => {
              setSelected(id);
              setFollow(false);
            }}
            onInsert={() => {}}
          />
          <aside className="execution-detail-panel">
            {selectedStep ? (
              <ExecutionStepDetail
                key={blueprint.id + ":" + selectedStep.id}
                step={selectedStep}
                records={records.filter((item) => item.id === selectedStep.id)}
              />
            ) : (
              <Empty
                image={Empty.PRESENTED_IMAGE_SIMPLE}
                description="点击节点查看请求、响应、断言和循环迭代"
              />
            )}
          </aside>
        </div>
      )}
      <p className="muted small execution-snapshot-note">
        流程来自本次执行快照，后续编辑不会改变此页面。开始：
        {time(run.data?.startedAt)}　结束：{time(run.data?.finishedAt)}
        。循环节点显示累计执行次数，点击查看每次结果。
      </p>
    </div>
  );
}
