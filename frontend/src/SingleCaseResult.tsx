import { useQuery } from "@tanstack/react-query";
import { Alert, Descriptions, Spin, Table, Tabs, Tag } from "antd";
import { api, labels, time, type Doc } from "./api";
import { environmentLabel } from "./environments";
import { displayValue } from "./singleCaseState";

export function SingleCaseResult({ run }: { run: Doc }) {
  const caseResult = run.results?.[0];
  const step = caseResult?.steps?.[0];
  const payload = useQuery<Doc>({
    queryKey: ["debug-payload", step?.stepRunId, step?.status],
    queryFn: () => api(`/step-runs/${step.stepRunId}/payload`),
    enabled: !!step?.stepRunId && step?.status !== "RUNNING",
  });
  const data = payload.data || {};
  const response = data.response;
  const request = data.request;
  const assertions: Doc[] = data.assertions || [];
  const active = ["QUEUED", "RUNNING"].includes(run.status);
  const errors = [
    ...new Set(
      [run.errorSummary, caseResult?.error, step?.error].filter(Boolean),
    ),
  ];
  const passed = assertions.filter((item) => item.passed).length;
  const visibleErrors = errors.filter(
    (error) =>
      !errors.some(
        (other) => other !== error && String(other).includes(String(error)),
      ),
  );
  const color =
    run.status === "PASSED"
      ? "success"
      : run.status === "FAILED"
        ? "error"
        : active
          ? "processing"
          : "default";
  const body = (value: unknown) => (
    <pre className="payload debug-body">{displayValue(value)}</pre>
  );
  return (
    <div className="single-case-result">
      <div className="debug-result-heading">
        <Tag color={color}>{labels[run.status] || run.status}</Tag>
        <Tag>{environmentLabel(run.environmentCode)}</Tag>
        <span className="muted">运行 #{run.id}</span>
      </div>
      <div className="debug-metrics">
        <div>
          <span>HTTP 状态码</span>
          <strong>
            {response?.status ?? (active ? "等待响应" : "无响应")}
          </strong>
        </div>
        <div>
          <span>请求耗时</span>
          <strong>
            {response?.durationMs !== undefined
              ? response.durationMs + " ms"
              : "—"}
          </strong>
        </div>
        <div>
          <span>断言通过</span>
          <strong>
            {assertions.length
              ? passed + " / " + assertions.length
              : "未配置 / 无结果"}
          </strong>
        </div>
      </div>
      {active && (
        <Alert
          showIcon
          type="info"
          title={run.status === "QUEUED" ? "等待执行" : "正在请求接口"}
          description="执行完成后自动更新响应和断言，无需刷新。"
        />
      )}
      {visibleErrors.map((error) => (
        <Alert key={error as string} showIcon type="error" title={error} />
      ))}
      {payload.error && <Alert type="error" title={payload.error.message} />}
      {step?.authenticationWarning && (
        <Alert
          type="warning"
          showIcon
          title={step.authenticationWarning}
          description="本次使用仍在有效期内的缓存认证信息。"
        />
      )}
      {data.expired && (
        <Alert type="warning" title="该次验证的请求响应明细已清理。" />
      )}
      {request && (
        <div className="debug-request-url">
          <Tag>{request.method}</Tag>
          <code>{request.url}</code>
        </div>
      )}
      <p className="muted small">
        开始：{time(run.startedAt)}　结束：{time(run.finishedAt)}
      </p>
      {payload.isLoading ? (
        <Spin />
      ) : !step?.stepRunId ? (
        !active && !errors.length ? (
          <Alert type="warning" title="暂无 HTTP 请求明细" />
        ) : null
      ) : (
        !data.expired && (
          <Tabs
            defaultActiveKey={
              run.status === "FAILED" && assertions.some((a) => !a.passed)
                ? "assertions"
                : "body"
            }
            items={[
              {
                key: "body",
                label: "响应正文",
                children: response ? (
                  body(response.body)
                ) : (
                  <p className="muted">未收到响应，请查看错误信息。</p>
                ),
              },
              {
                key: "assertions",
                label: `断言结果（${passed}/${assertions.length}）`,
                children: (
                  <Table<Doc>
                    size="small"
                    rowKey={(_, index) => String(index)}
                    pagination={false}
                    scroll={{ x: 650 }}
                    dataSource={assertions}
                    columns={[
                      {
                        title: "结果",
                        dataIndex: "passed",
                        render: (value) => (
                          <Tag color={value ? "success" : "error"}>
                            {value ? "通过" : "失败"}
                          </Tag>
                        ),
                      },
                      {
                        title: "来源 / 字段",
                        render: (_, item) => (
                          <span>
                            {item.source}
                            <br />
                            <code>{item.path || item.key || "—"}</code>
                          </span>
                        ),
                      },
                      {
                        title: "规则",
                        dataIndex: "operator",
                        render: (value) => value || "—",
                      },
                      {
                        title: "预期",
                        dataIndex: "expected",
                        render: (value) => (
                          <pre className="debug-cell">
                            {displayValue(value)}
                          </pre>
                        ),
                      },
                      {
                        title: "实际",
                        dataIndex: "actual",
                        render: (value) => (
                          <pre className="debug-cell">
                            {displayValue(value)}
                          </pre>
                        ),
                      },
                      {
                        title: "说明",
                        dataIndex: "error",
                        render: (value) => value || "—",
                      },
                    ]}
                    locale={{ emptyText: "未配置断言或请求尚未进入断言阶段" }}
                  />
                ),
              },
              {
                key: "request",
                label: "请求详情",
                children: request ? (
                  <>
                    <Descriptions
                      size="small"
                      column={1}
                      items={[
                        {
                          key: "method",
                          label: "方法",
                          children: request.method,
                        },
                        {
                          key: "url",
                          label: "地址",
                          children: (
                            <span className="debug-break">{request.url}</span>
                          ),
                        },
                      ]}
                    />
                    <h4>请求头</h4>
                    {body(request.headers)}
                    <h4>请求体</h4>
                    {request.body ? (
                      body(request.body)
                    ) : (
                      <p className="muted">无请求体</p>
                    )}
                  </>
                ) : (
                  <p className="muted">暂无请求明细</p>
                ),
              },
              {
                key: "headers",
                label: "响应头",
                children: response ? (
                  body(response.headers)
                ) : (
                  <p className="muted">暂无响应头</p>
                ),
              },
            ]}
          />
        )
      )}
      <p className="muted small">
        结果来自本次执行快照，修改配置不会改变以上结果；重新验证后更新。
      </p>
    </div>
  );
}
