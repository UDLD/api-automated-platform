import {
  Alert,
  Descriptions,
  Empty,
  Select,
  Spin,
  Table,
  Tabs,
  Tag,
} from "antd";
import { useEffect, useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { api, labels, time, type Doc } from "./api";
import { displayValue } from "./singleCaseState";
export function ExecutionStepDetail({
  step,
  records,
}: {
  step: Doc;
  records: Doc[];
}) {
  const [selected, setSelected] = useState<number>();
  useEffect(() => {
    setSelected(undefined);
  }, [step.id]);
  const occurrence: Doc =
    records.find((item) => item.stepRunId === selected) || records.at(-1) || {};
  const payload = useQuery<Doc>({
    queryKey: ["execution-step", occurrence?.stepRunId, occurrence?.status],
    queryFn: () => api(`/step-runs/${occurrence?.stepRunId}/payload`),
    enabled: !!occurrence?.stepRunId && occurrence.status !== "RUNNING",
  });
  const data = payload.data || {};
  const json = (value: unknown) => (
    <pre className="payload execution-payload">{displayValue(value)}</pre>
  );
  return (
    <div className="execution-step-detail">
      <h3>{step.name || step.id}</h3>
      <p className="muted small">步骤 ID：{step.id}</p>
      {!records.length ? (
        <Empty
          image={Empty.PRESENTED_IMAGE_SIMPLE}
          description={
            step.enabled === false
              ? "该步骤已停用"
              : "该步骤尚未执行，或所在分支未命中"
          }
        />
      ) : (
        <>
          <label className="field">
            <span>执行次数 / 循环迭代</span>
            <Select
              style={{ width: "100%" }}
              value={occurrence?.stepRunId}
              onChange={setSelected}
              options={records.map((record, index) => ({
                value: record.stepRunId,
                label: `第 ${index + 1} 次 · 迭代 ${(record.iteration || 0) + 1} · ${labels[record.status] || record.status}`,
              }))}
            />
          </label>
          <Descriptions
            size="small"
            column={1}
            items={[
              {
                key: "status",
                label: "状态",
                children: (
                  <Tag
                    color={
                      occurrence.status === "FAILED"
                        ? "error"
                        : occurrence.status === "PASSED"
                          ? "success"
                          : "processing"
                    }
                  >
                    {labels[occurrence.status] || occurrence.status}
                  </Tag>
                ),
              },
              {
                key: "duration",
                label: "耗时",
                children:
                  occurrence.status === "RUNNING"
                    ? "执行中"
                    : (occurrence.durationMs || 0) + " ms",
              },
              {
                key: "started",
                label: "开始",
                children: time(occurrence.startedAt),
              },
              {
                key: "finished",
                label: "结束",
                children: time(occurrence.finishedAt),
              },
            ]}
          />
          {occurrence.error && (
            <Alert type="error" showIcon title={occurrence.error} />
          )}
          {occurrence.authenticationWarning && (
            <Alert
              type="warning"
              showIcon
              title={occurrence.authenticationWarning}
              description="本次使用仍在有效期内的缓存认证信息。"
            />
          )}
          {occurrence.status === "RUNNING" ? (
            <Alert
              showIcon
              type="info"
              title="正在执行此步骤"
              description="完成后自动显示请求响应和断言结果。"
            />
          ) : payload.isLoading ? (
            <Spin />
          ) : payload.error ? (
            <Alert type="error" title={payload.error.message} />
          ) : data.expired ? (
            <Alert type="warning" title="该步骤正文已按保留策略清理" />
          ) : (
            <Tabs
              items={[
                {
                  key: "response",
                  label: "响应",
                  children: data.response ? (
                    <>
                      <Tag>HTTP {data.response.status}</Tag>
                      <p className="muted">
                        耗时：{data.response.durationMs} ms
                      </p>
                      {json(data.response.body)}
                    </>
                  ) : (
                    <p className="muted">此步骤无 HTTP 响应</p>
                  ),
                },
                {
                  key: "assertions",
                  label: "断言",
                  children: (
                    <Table<Doc>
                      size="small"
                      pagination={false}
                      rowKey={(_, index) => String(index)}
                      dataSource={data.assertions || []}
                      scroll={{ x: 450 }}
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
                          title: "来源 / 规则",
                          render: (_, row) => (
                            <span>
                              {row.source} {row.path || row.key}
                              <br />
                              {row.operator}
                            </span>
                          ),
                        },
                        {
                          title: "预期",
                          dataIndex: "expected",
                          render: (value) => json(value),
                        },
                        {
                          title: "实际",
                          dataIndex: "actual",
                          render: (value) => json(value),
                        },
                      ]}
                      locale={{ emptyText: "无断言" }}
                    />
                  ),
                },
                {
                  key: "request",
                  label: "请求",
                  children: data.request ? (
                    <>
                      <p className="execution-url">
                        <Tag>{data.request.method}</Tag>
                        {data.request.url}
                      </p>
                      <h4>请求头</h4>
                      {json(data.request.headers)}
                      <h4>请求体</h4>
                      {json(data.request.body)}
                    </>
                  ) : (
                    <p className="muted">此步骤无 HTTP 请求</p>
                  ),
                },
                {
                  key: "details",
                  label: "步骤详情",
                  children: json(occurrence),
                },
              ]}
            />
          )}
        </>
      )}
    </div>
  );
}
