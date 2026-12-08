import { useState } from "react";
import { useQuery } from "@tanstack/react-query";
import {
  Alert,
  Button,
  DatePicker,
  Input,
  Progress,
  Select,
  Space,
  Table,
  Tag,
  Tooltip,
} from "antd";
import { ReloadOutlined } from "@ant-design/icons";
import { api, time, type Doc } from "./api";
const types = [
  { value: "SIMPLE_CASE", label: "接口用例" },
  { value: "SCENARIO", label: "场景用例" },
];
const states: Record<string, string> = {
  PASSED: "成功",
  FAILED: "失败",
  UNEXECUTED: "未执行",
  CANCELED: "已取消",
  INTERRUPTED: "已中断",
  SKIPPED: "已跳过",
};
export function DashboardPage() {
  const [kind, setKind] = useState<string>(),
    [creator, setCreator] = useState<string>(),
    [dates, setDates] = useState<any>(null),
    [status, setStatus] = useState<string | undefined>("FAILED"),
    [search, setSearch] = useState(""),
    [page, setPage] = useState(1);
  const params = new URLSearchParams({
    page: String(page - 1),
    pageSize: "20",
  });
  if (kind) params.set("caseType", kind);
  if (creator) params.set("creator", creator);
  if (status) params.set("status", status);
  if (search) params.set("search", search);
  if (dates?.[0]) params.set("from", dates[0].startOf("day").toISOString());
  if (dates?.[1])
    params.set("to", dates[1].add(1, "day").startOf("day").toISOString());
  const query = useQuery<Doc>({
    queryKey: ["dashboard", params.toString()],
    queryFn: () => api("/dashboard?" + params),
    refetchInterval: 30000,
  });
  const data = query.data,
    m = data?.metrics || {},
    people: Doc[] = data?.people || [],
    max = Math.max(1, ...people.map((p) => p.total));
  const reset = () => setPage(1);
  return (
    <div className="dashboard-page">
      <div className="dashboard-heading">
        <div>
          <h1>数据大盘</h1>
          <p>从用例资产到最近执行结果，快速定位需要介入的测试。</p>
        </div>
        <Space>
          <span className="muted">更新于 {time(data?.updatedAt)}</span>
          <Button
            icon={<ReloadOutlined />}
            loading={query.isFetching}
            onClick={() => query.refetch()}
          >
            刷新
          </Button>
        </Space>
      </div>
      {query.error && (
        <Alert type="error" showIcon title={query.error.message} />
      )}
      <div className="dashboard-assets">
        {[
          ["当前项目", m.projects],
          ["当前接口", m.apis],
          ["当前用例", m.allCases],
        ].map(([label, value]) => (
          <div key={label}>
            <span>{label}</span>
            <strong>{value ?? "—"}</strong>
          </div>
        ))}
      </div>
      <div className="dashboard-filters">
        <Select
          aria-label="用例类型筛选"
          allowClear
          placeholder="全部用例类型"
          value={kind}
          options={types}
          onChange={(v) => {
            setKind(v);
            reset();
          }}
        />
        <Select
          aria-label="创建人筛选"
          showSearch
          allowClear
          placeholder="全部创建人"
          value={creator}
          options={(data?.creators || []).map((v: string) => ({
            value: v,
            label: v,
          }))}
          onChange={(v) => {
            setCreator(v);
            reset();
          }}
        />
        <DatePicker.RangePicker
          aria-label="用例创建日期范围"
          value={dates}
          onChange={(v) => {
            setDates(v);
            reset();
          }}
        />
        <span className="muted">按用例创建日期筛选</span>
        <Button
          onClick={() => {
            setKind(undefined);
            setCreator(undefined);
            setDates(null);
            setStatus(undefined);
            setSearch("");
            reset();
          }}
        >
          清空筛选
        </Button>
      </div>
      <div className="dashboard-health">
        <section className="dashboard-rate">
          <h2>当前用例成功率</h2>
          <Progress
            type="circle"
            percent={m.successRate ?? 0}
            format={() =>
              m.successRate == null ? "暂无结果" : m.successRate + "%"
            }
            strokeColor="#16836c"
            size={150}
          />
          <p>最近一次已结束执行 · 成功 /（成功 + 失败）</p>
          <span className="muted">
            包含手动验证和巡检，不限制执行日期与环境
          </span>
        </section>
        <section className="dashboard-breakdown">
          <h2>
            筛选范围内的用例 <b>{m.cases ?? "—"}</b>
          </h2>
          <div className="dashboard-kind">
            <span>
              接口用例 <strong>{m.simpleCases ?? "—"}</strong>
            </span>
            <span>
              场景用例 <strong>{m.scenarios ?? "—"}</strong>
            </span>
          </div>
          <div className="dashboard-status">
            {[
              ["PASSED", "成功", m.passed],
              ["FAILED", "失败", m.failed],
              ["UNEXECUTED", "未执行", m.unexecuted],
            ].map(([key, label, value]) => (
              <button
                key={key}
                className={"dashboard-status-" + key}
                onClick={() => {
                  setStatus(String(key));
                  reset();
                  document
                    .getElementById("dashboard-cases")
                    ?.scrollIntoView({ behavior: "smooth" });
                }}
              >
                <span>{label}</span>
                <strong>{value ?? "—"}</strong>
                <small>查看用例</small>
              </button>
            ))}
          </div>
          <p className="muted">
            取消、中断、跳过：{m.other ?? 0}{" "}
            个，不计入成功率。执行记录被删除后，按剩余记录重新计算。
          </p>
        </section>
      </div>
      <section className="dashboard-section">
        <h2>
          人员用例分布 <span>按创建人统计，点击人员可筛选</span>
        </h2>
        <Table
          rowKey="creator"
          size="small"
          loading={query.isLoading}
          dataSource={people}
          pagination={{ pageSize: 8, hideOnSinglePage: true }}
          columns={[
            {
              title: "创建人",
              dataIndex: "creator",
              render: (v: string) => (
                <Button
                  type="link"
                  onClick={() => {
                    setCreator(v);
                    reset();
                  }}
                >
                  {v}
                </Button>
              ),
            },
            {
              title: "用例总数",
              dataIndex: "total",
              render: (v: number) => (
                <div className="dashboard-person-bar">
                  <strong>{v}</strong>
                  <Progress
                    percent={(v / max) * 100}
                    showInfo={false}
                    size="small"
                  />
                </div>
              ),
            },
            { title: "接口用例", dataIndex: "simpleCases" },
            { title: "场景用例", dataIndex: "scenarios" },
            {
              title: "当前失败",
              dataIndex: "failed",
              render: (v: number) => (
                <span style={{ color: v ? "#c33d46" : undefined }}>{v}</span>
              ),
            },
          ]}
        />
      </section>
      <section className="dashboard-section" id="dashboard-cases">
        <div className="dashboard-list-heading">
          <h2>
            用例状态清单 <span>失败优先</span>
          </h2>
          <Space wrap>
            <Input.Search
              aria-label="搜索用例名称"
              placeholder="搜索用例名称"
              allowClear
              value={search}
              onChange={(e) => {
                setSearch(e.target.value);
                reset();
              }}
            />
            <Select
              aria-label="最近执行状态筛选"
              allowClear
              placeholder="全部执行状态"
              value={status}
              onChange={(v) => {
                setStatus(v);
                reset();
              }}
              options={Object.entries(states).map(([value, label]) => ({
                value,
                label,
              }))}
            />
            <Button
              danger
              onClick={() => {
                setStatus("FAILED");
                reset();
              }}
            >
              只看失败
            </Button>
          </Space>
        </div>
        <Table
          rowKey="id"
          size="middle"
          loading={query.isFetching}
          dataSource={data?.items || []}
          scroll={{ x: 1050 }}
          pagination={{
            current: page,
            pageSize: 20,
            total: data?.total || 0,
            onChange: setPage,
            showSizeChanger: false,
          }}
          columns={[
            {
              title: "用例名称",
              dataIndex: "name",
              render: (v: string, r: Doc) => (
                <a
                  href={`/${r.kind === "SCENARIO" ? "scenarios" : "simple-cases"}/${r.id}/edit`}
                  target="_blank"
                  rel="noopener noreferrer"
                >
                  {v}
                </a>
              ),
            },
            {
              title: "类型",
              dataIndex: "kind",
              render: (v: string) => types.find((t) => t.value === v)?.label,
            },
            { title: "所属项目", dataIndex: "projectName" },
            { title: "创建人", dataIndex: "creator" },
            { title: "创建时间", dataIndex: "createdAt", render: time },
            {
              title: "最近结果",
              dataIndex: "status",
              render: (v: string) => (
                <Tag
                  color={
                    v === "FAILED"
                      ? "error"
                      : v === "PASSED"
                        ? "success"
                        : "default"
                  }
                >
                  {states[v] || v}
                </Tag>
              ),
            },
            {
              title: "执行环境",
              dataIndex: "environmentCode",
              render: (v: string) => v || "—",
            },
            { title: "执行结束", dataIndex: "finishedAt", render: time },
            {
              title: "失败原因",
              dataIndex: "error",
              ellipsis: true,
              render: (v: string) => <Tooltip title={v}>{v || "—"}</Tooltip>,
            },
            {
              title: "操作",
              render: (_: unknown, r: Doc) =>
                r.runId ? (
                  <a
                    href={`/runs/${r.runId}/flow?caseId=${r.id}`}
                    target="_blank"
                    rel="noopener noreferrer"
                  >
                    查看结果
                  </a>
                ) : (
                  "—"
                ),
            },
          ]}
        />
      </section>
    </div>
  );
}
