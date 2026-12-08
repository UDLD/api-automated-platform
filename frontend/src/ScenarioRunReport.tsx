import { App, Alert, Button, Collapse, Spin, Tag } from "antd";
import { useQuery } from "@tanstack/react-query";
import { api, labels, type Doc } from "./api";
function StepDetail({ step }: { step: Doc }) {
  const detail = useQuery<Doc>({
    queryKey: ["scenario-step-payload", step.stepRunId, step.status],
    queryFn: () => api(`/step-runs/${step.stepRunId}/payload`),
    enabled: !!step.stepRunId && step.status !== "RUNNING",
  });
  return (
    <>
      {step.error && <Alert type="error" title={step.error} />}
      <p>耗时：{step.durationMs || 0} ms</p>
      {detail.error ? (
        <Alert type="error" title={detail.error.message} />
      ) : (
        <pre className="payload">
          {JSON.stringify(detail.data || step, null, 2)}
        </pre>
      )}
    </>
  );
}
export function ScenarioRunReport({
  runId,
  canEdit,
}: {
  runId: number;
  canEdit: boolean;
}) {
  const { message } = App.useApp();
  const run = useQuery<Doc>({
    queryKey: ["scenario-editor-run", runId],
    queryFn: () => api(`/runs/${runId}`),
    refetchInterval: (q) =>
      ["QUEUED", "RUNNING"].includes(q.state.data?.status) ? 1000 : false,
  });
  const active = ["QUEUED", "RUNNING"].includes(run.data?.status);
  return run.isLoading ? (
    <Spin />
  ) : run.error ? (
    <Alert type="error" title={run.error.message} />
  ) : (
    <>
      <div className="scenario-report-summary">
        <Tag
          color={
            run.data?.status === "PASSED"
              ? "success"
              : run.data?.status === "FAILED"
                ? "error"
                : "processing"
          }
        >
          {labels[run.data?.status] || run.data?.status}
        </Tag>
        <span>运行 #{runId}</span>
        <Button href="/runs" target="_blank" rel="noopener noreferrer">
          查看执行记录
        </Button>
        {active && canEdit && (
          <Button
            onClick={async () => {
              try {
                await api(`/runs/${runId}/cancel`, "POST");
                await run.refetch();
              } catch (error) {
                message.error((error as Error).message);
              }
            }}
          >
            停止运行
          </Button>
        )}
      </div>
      {run.data?.errorSummary && (
        <Alert type="error" title={run.data.errorSummary} />
      )}
      {run.data?.results?.map((result: Doc) => (
        <div key={result.scenarioRunId}>
          {result.error && <Alert type="error" title={result.error} />}
          <Collapse
            items={result.steps?.map((step: Doc, index: number) => ({
              key: step.stepRunId || index,
              label: `${step.name || step.id} · ${labels[step.status] || step.status} · 第 ${(step.iteration || 0) + 1} 次`,
              children: <StepDetail step={step} />,
            }))}
          />
        </div>
      ))}
    </>
  );
}
