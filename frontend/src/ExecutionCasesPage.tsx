import { useEffect, useState } from "react";
import { useNavigate } from "react-router-dom";
import { useQuery } from "@tanstack/react-query";
import {
  Alert,
  Button,
  Empty,
  Input,
  Select,
  Space,
  Spin,
  Table,
  Tag,
} from "antd";
import { api, labels, time, type Doc } from "./api";
import { environmentLabel } from "./environments";
import { executionLabels } from "./executionFlow";
import { executionCases } from "./executionCases";

export function ExecutionCasesPage({ runId }: { runId: number }) {
  const navigate = useNavigate();
  const [status, setStatus] = useState<string>(),
    [search, setSearch] = useState(""),
    [page, setPage] = useState(1);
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
  const cases: Doc[] = flow.data?.cases || [];
  useEffect(() => {
    if (cases.length === 1)
      navigate(`/runs/${runId}/flow?caseId=${cases[0].id}`, { replace: true });
  }, [flow.dataUpdatedAt, runId, navigate]);
  const rows = executionCases(
    cases,
    run.data?.results || [],
    run.data?.status || "QUEUED",
  );
  const filtered = rows.filter(
    (row) =>
      (!status || row.executionStatus === status) &&
      row.name.toLowerCase().includes(search.trim().toLowerCase()),
  );
  if (run.isLoading || flow.isLoading) return <Spin />;
  if (run.error || flow.error)
    return <Alert type="error" title={(run.error || flow.error)?.message} />;
  if (cases.length === 1) return <Spin />;
  return (
    <div className="execution-flow-page">
      <div className="execution-page-heading">
        <div>
          <h1>{run.data?.name || "用例执行结果"}</h1>
          <Space wrap>
            <Tag
              color={
                run.data?.status === "FAILED"
                  ? "error"
                  : run.data?.status === "PASSED"
                    ? "success"
                    : "default"
              }
            >
              {labels[run.data?.status] || run.data?.status}
            </Tag>
            <span className="muted">运行 #{runId}</span>
            <Tag>{environmentLabel(run.data?.environmentCode)}</Tag>
            <span className="muted">开始：{time(run.data?.startedAt)}</span>
          </Space>
        </div>
        <Space>
          <Button onClick={() => navigate("/runs")}>执行记录</Button>
          <Button loading={run.isFetching} onClick={() => run.refetch()}>
            刷新结果
          </Button>
        </Space>
      </div>
      {run.data?.errorSummary && (
        <Alert type="error" showIcon title={run.data.errorSummary} />
      )}
      <div className="execution-metrics">
        {[
          ["用例总数", rows.length],
          ["成功", rows.filter((r) => r.executionStatus === "PASSED").length],
          ["失败", rows.filter((r) => r.executionStatus === "FAILED").length],
          [
            "执行中 / 待执行",
            rows.filter((r) =>
              ["RUNNING", "PENDING"].includes(r.executionStatus),
            ).length,
          ],
        ].map(([label, value]) => (
          <div key={label}>
            <span>{label}</span>
            <strong>{value}</strong>
          </div>
        ))}
      </div>
      <section className="execution-case-overview">
        <div className="execution-case-overview-heading">
          <h2>用例执行结果列表</h2>
          <Space wrap>
            <Input
              aria-label="搜索执行用例"
              placeholder="搜索用例名称"
              allowClear
              value={search}
              onChange={(e) => {
                setSearch(e.target.value);
                setPage(1);
              }}
            />
            <Select
              aria-label="用例执行状态筛选"
              style={{ minWidth: 160 }}
              allowClear
              placeholder="全部执行状态"
              value={status}
              options={[
                "PASSED",
                "FAILED",
                "RUNNING",
                "PENDING",
                "NOT_RUN",
                "CANCELED",
                "INTERRUPTED",
                "SKIPPED",
              ].map((value) => ({
                value,
                label: executionLabels[value] || labels[value] || value,
              }))}
              onChange={(value) => {
                setStatus(value);
                setPage(1);
              }}
            />
            <Button
              onClick={() => {
                setStatus(undefined);
                setSearch("");
                setPage(1);
              }}
            >
              清空筛选
            </Button>
          </Space>
        </div>
        <p className="muted small">
          共 {rows.length} 个用例，当前展示 {filtered.length} 个。点击详情将在新
          Tab 打开该用例的执行流程；本页保留筛选条件。
        </p>
        <Table
          size="middle"
          rowKey="id"
          scroll={{ x: 850 }}
          dataSource={filtered}
          pagination={{
            current: page,
            pageSize: 20,
            onChange: setPage,
            showSizeChanger: false,
            hideOnSinglePage: true,
          }}
          locale={{
            emptyText: (
              <Empty
                description={
                  cases.length
                    ? "没有符合筛选条件的用例"
                    : "本次运行未生成用例快照，请检查运行错误"
                }
              />
            ),
          }}
          columns={[
            { title: "顺序", dataIndex: "order", width: 65 },
            {
              title: "用例名称",
              dataIndex: "name",
              render: (value: string, item: Doc) => (
                <a
                  href={`/runs/${runId}/flow?caseId=${item.id}`}
                  target="_blank"
                  rel="noopener noreferrer"
                >
                  {value}
                </a>
              ),
            },
            {
              title: "类型",
              dataIndex: "kind",
              render: (value: string) =>
                value === "SIMPLE_CASE" ? "接口用例" : "场景用例",
            },
            {
              title: "执行状态",
              dataIndex: "executionStatus",
              render: (value: string) => (
                <Tag
                  color={
                    value === "FAILED"
                      ? "error"
                      : value === "PASSED"
                        ? "success"
                        : value === "RUNNING"
                          ? "processing"
                          : "default"
                  }
                >
                  {executionLabels[value] || labels[value] || value}
                </Tag>
              ),
            },
            { title: "步骤调用数", dataIndex: "stepCount" },
            {
              title: "错误摘要",
              dataIndex: "error",
              ellipsis: true,
              render: (value: string) => value || "—",
            },
            {
              title: "操作",
              render: (_: unknown, item: Doc) => (
                <a
                  href={`/runs/${runId}/flow?caseId=${item.id}`}
                  target="_blank"
                  rel="noopener noreferrer"
                >
                  查看详情
                </a>
              ),
            },
          ]}
        />
        <p className="muted small">
          未执行可能由失败后停止、取消或跳过运行导致；待执行表示运行尚未结束且该用例没有执行结果。
        </p>
      </section>
    </div>
  );
}
