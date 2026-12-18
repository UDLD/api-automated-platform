import React, { useEffect, useRef, useState } from "react";
import {
  App,
  Alert,
  Button,
  Empty,
  Input,
  InputNumber,
  Modal,
  Select,
  Space,
  Switch,
  Table,
  Tabs,
  Tag,
  Tooltip,
} from "antd";
import {
  PlusOutlined,
  ReloadOutlined,
  CopyOutlined,
  ApiOutlined,
} from "@ant-design/icons";
import { api as platformApi, time, type Doc } from "./api";
const api = (path: string, method = "GET", body?: unknown) =>
  platformApi("/mock" + path, method, body);
const methods = ["GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS"];
const initialRule = {
  name: "正常响应",
  priority: 100,
  enabled: true,
  isDefault: false,
  document: {
    conditions: [],
    status: 200,
    headers: { "Content-Type": "application/json" },
    body: '{\n  "message": "Mock response"\n}',
    delayMs: 0,
  },
};
function JsonField({
  label,
  value,
  onChange,
}: {
  label: string;
  value: unknown;
  onChange: (v: any) => void;
}) {
  const [text, setText] = useState(JSON.stringify(value, null, 2));
  useEffect(
    () =>
      setText((current) => {
        try {
          if (JSON.stringify(JSON.parse(current)) === JSON.stringify(value))
            return current;
        } catch {}
        return JSON.stringify(value, null, 2);
      }),
    [value],
  );
  return (
    <label className="mock-field">
      <span>{label}</span>
      <textarea
        rows={4}
        value={text}
        onChange={(e) => {
          setText(e.target.value);
          try {
            onChange(JSON.parse(e.target.value));
            e.target.setCustomValidity("");
          } catch {
            e.target.setCustomValidity("请输入有效 JSON");
          }
        }}
      />
    </label>
  );
}
export function MockPage({
  mode,
  canEdit,
}: {
  mode: "config" | "logs";
  canEdit: boolean;
}) {
  const { message, modal } = App.useApp();
  const root = useRef<HTMLDivElement>(null);
  const [endpoints, setEndpoints] = useState<Doc[]>([]),
    [endpointId, setEndpointId] = useState<number>(),
    [rules, setRules] = useState<Doc[]>([]),
    [search, setSearch] = useState(""),
    [error, setError] = useState(""),
    [busy, setBusy] = useState(false);
  const [editor, setEditor] = useState<"endpoint" | "rule">(),
    [form, setForm] = useState<Doc>({}),
    [curl, setCurl] = useState(""),
    [imported, setImported] = useState<Doc>();
  const [debug, setDebug] = useState<Doc>({
      method: "GET",
      path: "/",
      query: {},
      headers: {},
      body: null,
    }),
    [preview, setPreview] = useState<Doc>(),
    [actual, setActual] = useState<Doc>();
  const [logs, setLogs] = useState<Doc>({ items: [], total: 0 }),
    [logPage, setLogPage] = useState(1),
    [logStatus, setLogStatus] = useState<number>(),
    [logEndpoint, setLogEndpoint] = useState<number>(),
    [trace, setTrace] = useState("");
  const selected = useRef(endpointId);
  selected.current = endpointId;
  const logRequest = useRef(0);
  const endpoint = endpoints.find((e) => e.id === endpointId);
  async function act(task: () => Promise<unknown>) {
    setBusy(true);
    setError("");
    try {
      await task();
    } catch (e) {
      setError((e as Error).message);
      message.error((e as Error).message);
    } finally {
      setBusy(false);
    }
  }
  async function loadEndpoints() {
    const rows = await api("/endpoints");
    setEndpoints(rows);
    setEndpointId((old) =>
      rows.some((r: Doc) => r.id === old) ? old : rows[0]?.id,
    );
  }
  async function loadRules() {
    if (!endpointId) return;
    const rows = await api(`/endpoints/${endpointId}/rules`);
    if (selected.current === endpointId) setRules(rows);
  }
  async function loadLogs() {
    const request = ++logRequest.current;
    const data = await api(
      `/logs?page=${logPage - 1}${logEndpoint ? "&endpointId=" + logEndpoint : ""}${logStatus ? "&status=" + logStatus : ""}${trace ? "&traceId=" + encodeURIComponent(trace) : ""}`,
    );
    if (request === logRequest.current) setLogs(data);
  }
  useEffect(() => {
    act(loadEndpoints);
  }, []);
  useEffect(() => {
    let active = true;
    setRules([]);
    setPreview(undefined);
    setActual(undefined);
    if (endpointId) {
      api(`/endpoints/${endpointId}/rules`)
        .then((rows) => {
          if (active) setRules(rows);
        })
        .catch((e) => {
          if (active) setError(e.message);
        });
      const e = endpoints.find((e) => e.id === endpointId);
      if (e)
        setDebug({
          method: e.method,
          path: e.path.replace(/\{[^}]+}/g, "123"),
          query: {},
          headers: {},
          body: null,
        });
    }
    return () => {
      active = false;
    };
  }, [endpointId]);
  useEffect(() => {
    if (mode === "logs") act(loadLogs);
    return () => {
      logRequest.current++;
    };
  }, [mode, logPage, logStatus, logEndpoint, trace]);
  function open(kind: "endpoint" | "rule", row?: Doc) {
    setCurl("");
    setImported(undefined);
    setEditor(kind);
    setForm(
      row
        ? structuredClone(row)
        : kind === "endpoint"
          ? { name: "", method: "GET", path: "/", enabled: true }
          : structuredClone(initialRule),
    );
  }
  function validateJson() {
    const invalid =
      root.current?.querySelector<HTMLTextAreaElement>("textarea:invalid") ||
      document.querySelector<HTMLTextAreaElement>(
        ".mock-modal textarea:invalid",
      );
    if (invalid) {
      invalid.reportValidity();
      throw new Error("请修正 JSON 配置");
    }
  }
  async function save() {
    validateJson();
    if (editor === "endpoint") {
      const result = await api(
        form.id ? `/endpoints/${form.id}` : "/endpoints",
        form.id ? "PUT" : "POST",
        form,
      );
      await loadEndpoints();
      setEndpointId(result.id);
      setEditor(undefined);
      if (imported && !form.id) {
        setForm({
          ...structuredClone(initialRule),
          document: {
            ...initialRule.document,
            conditions: Object.entries(imported.query || {}).map(
              ([key, value]) => ({
                source: "QUERY",
                key,
                operator: "EQ",
                value,
              }),
            ),
          },
        });
        setEditor("rule");
        message.info("接口已保存，请配置响应规则后保存");
      }
    } else {
      await api(
        form.id ? `/rules/${form.id}` : `/endpoints/${endpointId}/rules`,
        form.id ? "PUT" : "POST",
        form,
      );
      await loadRules();
      setEditor(undefined);
    }
    message.success("已保存");
  }
  function remove(kind: "endpoints" | "rules", id: number) {
    modal.confirm({
      title: "确认删除？",
      content:
        kind === "endpoints"
          ? "该接口的响应规则也会删除，历史调用日志保留。"
          : "删除后不可恢复。",
      okButtonProps: { danger: true },
      onOk: async () => {
        try {
          await api(`/${kind}/${id}`, "DELETE");
          if (kind === "endpoints") await loadEndpoints();
          else await loadRules();
        } catch (e) {
          message.error((e as Error).message);
          throw e;
        }
      },
    });
  }
  async function copy(text: string) {
    try {
      await navigator.clipboard.writeText(text);
      message.success("已复制");
    } catch {
      modal.info({ title: "复制内容", content: <pre>{text}</pre> });
    }
  }
  async function callMock() {
    validateJson();
    if (
      !debug.path.startsWith("/") ||
      ["..", "//", "?", "#", "%", "\\"].some((x) => debug.path.includes(x))
    )
      throw new Error("请输入合法的 Mock 路径");
    const params = new URLSearchParams();
    Object.entries(debug.query || {}).forEach(([key, value]) => {
      if (Array.isArray(value))
        value.forEach((v) => params.append(key, String(v)));
      else params.set(key, String(value));
    });
    const headers: Record<string, string> = { ...debug.headers };
    if (
      debug.body !== null &&
      !Object.keys(headers).some((k) => k.toLowerCase() === "content-type")
    )
      headers["Content-Type"] = "application/json";
    const start = performance.now();
    const response = await fetch(
      `/mock-api${debug.path}${params.size ? "?" + params : ""}`,
      {
        method: debug.method,
        headers,
        redirect: "manual",
        credentials: "omit",
        signal: AbortSignal.timeout(20000),
        body:
          ["GET", "HEAD"].includes(debug.method) || debug.body === null
            ? undefined
            : JSON.stringify(debug.body),
      },
    );
    setActual({
      status: response.status,
      traceId: response.headers.get("X-Mock-Trace-Id"),
      durationMs: Math.round(performance.now() - start),
      headers: Object.fromEntries(response.headers.entries()),
      body: await response.text(),
    });
  }
  return (
    <div className="mock-page" ref={root}>
      <div className="page-heading">
        <div>
          <h1>{mode === "logs" ? "调用日志" : "Mock 配置"}</h1>
          <p>
            {mode === "logs"
              ? "查询 Mock 请求与响应，使用 Trace ID 定位调用。"
              : "配置独立的模拟接口，按条件返回成功、异常或慢响应。"}
          </p>
        </div>
        <Space>
          <Button
            icon={<ReloadOutlined />}
            loading={busy}
            onClick={() =>
              act(async () => {
                await loadEndpoints();
                if (mode === "logs") await loadLogs();
                else await loadRules();
              })
            }
          >
            刷新
          </Button>
          {mode === "config" && (
            <Button
              type="primary"
              icon={<PlusOutlined />}
              disabled={!canEdit}
              onClick={() => open("endpoint")}
            >
              新增 Mock 接口
            </Button>
          )}
        </Space>
      </div>
      {error && (
        <Alert
          type="error"
          showIcon
          title={error}
          closable
          onClose={() => setError("")}
        />
      )}
      {mode === "logs" ? (
        <section className="mock-panel">
          <div className="mock-filters">
            <Select
              allowClear
              placeholder="全部接口（含已删除接口日志）"
              style={{ minWidth: 240 }}
              value={logEndpoint}
              options={endpoints.map((e) => ({
                value: e.id,
                label: `${e.method} ${e.name}`,
              }))}
              onChange={(id) => {
                setLogEndpoint(id);
                setLogPage(1);
              }}
            />
            <InputNumber
              placeholder="HTTP 状态码"
              min={100}
              max={599}
              value={logStatus}
              onChange={(v) => {
                setLogStatus(v ?? undefined);
                setLogPage(1);
              }}
            />
            <Input.Search
              allowClear
              placeholder="Trace ID 精确查询"
              onSearch={(value) => {
                setTrace(value.trim());
                setLogPage(1);
              }}
              style={{ width: 320 }}
            />
            <span className="muted">保留7天，敏感字段已脱敏</span>
          </div>
          <Table
            rowKey="id"
            dataSource={logs.items}
            loading={busy}
            scroll={{ x: 900 }}
            pagination={{
              current: logPage,
              pageSize: 20,
              total: logs.total,
              onChange: setLogPage,
              showSizeChanger: false,
            }}
            columns={[
              { title: "时间", dataIndex: "createdAt", render: time },
              {
                title: "请求",
                render: (_: unknown, r: Doc) => (
                  <span>
                    <Tag>{r.method}</Tag>
                    {r.path}
                  </span>
                ),
              },
              {
                title: "状态",
                dataIndex: "status",
                render: (status: number) => (
                  <Tag color={status >= 400 ? "error" : "success"}>
                    {status}
                  </Tag>
                ),
              },
              {
                title: "命中规则",
                dataIndex: "ruleId",
                render: (value: number) => value || "未命中",
              },
              { title: "耗时 ms", dataIndex: "durationMs" },
              { title: "Trace ID", dataIndex: "traceId", ellipsis: true },
              {
                title: "详情",
                render: (_: unknown, r: Doc) => (
                  <Button
                    type="link"
                    onClick={() =>
                      modal.info({
                        title: "Mock 调用明细（脱敏）",
                        width: 850,
                        content: (
                          <pre className="mock-log-detail">
                            {JSON.stringify(r.document, null, 2)}
                          </pre>
                        ),
                      })
                    }
                  >
                    查看
                  </Button>
                ),
              },
            ]}
          />
        </section>
      ) : (
        <div className="mock-workbench">
          <section className="mock-panel mock-endpoints">
            <Input
              allowClear
              placeholder="搜索接口名称或路径"
              value={search}
              onChange={(e) => setSearch(e.target.value)}
            />
            <div className="mock-endpoint-count">
              共 {endpoints.length} 个 Mock 接口
            </div>
            {endpoints
              .filter((e) =>
                `${e.name} ${e.path}`
                  .toLowerCase()
                  .includes(search.toLowerCase()),
              )
              .map((e) => (
                <button
                  key={e.id}
                  className={`mock-endpoint ${e.id === endpointId ? "selected" : ""}`}
                  onClick={() => setEndpointId(e.id)}
                >
                  <span>
                    <Tag color={e.enabled ? "blue" : "default"}>{e.method}</Tag>
                    {!e.enabled && <small>已停用</small>}
                  </span>
                  <strong>{e.name}</strong>
                  <code>{e.path}</code>
                </button>
              ))}
            {!endpoints.length && (
              <Empty description="新增接口，开始配置 Mock" />
            )}
          </section>
          <section className="mock-panel mock-detail">
            {endpoint ? (
              <>
                <div className="mock-panel-title">
                  <div>
                    <h2>{endpoint.name}</h2>
                    <Tag>{endpoint.method}</Tag>
                    <code>{endpoint.path}</code>
                  </div>
                  <Space>
                    <Button
                      disabled={!canEdit}
                      onClick={() => open("endpoint", endpoint)}
                    >
                      编辑
                    </Button>
                    <Button
                      disabled={!canEdit}
                      onClick={() =>
                        act(async () => {
                          const e = await api(
                            `/endpoints/${endpoint.id}/copy`,
                            "POST",
                          );
                          await loadEndpoints();
                          setEndpointId(e.id);
                          message.success("已复制，副本默认停用");
                        })
                      }
                    >
                      复制
                    </Button>
                    <Button
                      danger
                      disabled={!canEdit}
                      onClick={() => remove("endpoints", endpoint.id)}
                    >
                      删除
                    </Button>
                  </Space>
                </div>
                <div className="mock-address">
                  <ApiOutlined />
                  <code>
                    {window.location.origin}/mock-api{endpoint.path}
                  </code>
                  <Tooltip title="复制调用地址">
                    <Button
                      size="small"
                      icon={<CopyOutlined />}
                      onClick={() =>
                        copy(
                          `${window.location.origin}/mock-api${endpoint.path}`,
                        )
                      }
                    />
                  </Tooltip>
                  <Button
                    size="small"
                    onClick={() =>
                      copy(
                        `curl -X ${endpoint.method} '${window.location.origin}/mock-api${endpoint.path.replace(/\{[^}]+}/g, "123")}'`,
                      )
                    }
                  >
                    Curl
                  </Button>
                </div>
                <Tabs
                  items={[
                    {
                      key: "rules",
                      label: `响应规则（${rules.length}）`,
                      children: (
                        <>
                          <div className="mock-panel-title">
                            <span className="muted">
                              优先级从小到大匹配；默认规则最后兜底。
                            </span>
                            <Button
                              type="primary"
                              disabled={!canEdit}
                              onClick={() => open("rule")}
                            >
                              新增规则
                            </Button>
                          </div>
                          <Table
                            size="small"
                            rowKey="id"
                            dataSource={rules}
                            pagination={false}
                            scroll={{ x: 650 }}
                            columns={[
                              { title: "规则", dataIndex: "name" },
                              { title: "优先级", dataIndex: "priority" },
                              {
                                title: "默认",
                                dataIndex: "isDefault",
                                render: (v: boolean) => (v ? "是" : "—"),
                              },
                              {
                                title: "状态",
                                render: (_: unknown, r: Doc) => (
                                  <Space>
                                    <Tag
                                      color={r.enabled ? "green" : "default"}
                                    >
                                      {r.enabled ? "启用" : "停用"}
                                    </Tag>
                                    <Tag>{r.document.status}</Tag>
                                    <span>{r.document.delayMs || 0} ms</span>
                                  </Space>
                                ),
                              },
                              {
                                title: "操作",
                                render: (_: unknown, r: Doc) => (
                                  <Space>
                                    <Button
                                      type="link"
                                      disabled={!canEdit}
                                      onClick={() => open("rule", r)}
                                    >
                                      编辑
                                    </Button>
                                    <Button
                                      type="link"
                                      disabled={!canEdit}
                                      onClick={() => {
                                        const draft = structuredClone(r);
                                        delete draft.id;
                                        delete draft.version;
                                        draft.name =
                                          String(draft.name).slice(0, 117) +
                                          " 副本";
                                        draft.enabled = false;
                                        draft.isDefault = false;
                                        open("rule", draft);
                                      }}
                                    >
                                      复制
                                    </Button>
                                    <Button
                                      type="link"
                                      danger
                                      disabled={!canEdit}
                                      onClick={() => remove("rules", r.id)}
                                    >
                                      删除
                                    </Button>
                                  </Space>
                                ),
                              },
                            ]}
                            locale={{
                              emptyText: (
                                <Empty description="保存响应规则后，接口才能返回模拟数据" />
                              ),
                            }}
                          />
                        </>
                      ),
                    },
                    {
                      key: "debug",
                      label: "匹配与调用调试",
                      children: (
                        <>
                          <div className="mock-grid">
                            <label className="mock-field">
                              <span>请求方法</span>
                              <Select
                                value={debug.method}
                                options={methods.map((value) => ({ value }))}
                                onChange={(method) =>
                                  setDebug({ ...debug, method })
                                }
                              />
                            </label>
                            <label className="mock-field">
                              <span>实际路径（替换路径参数）</span>
                              <Input
                                value={debug.path}
                                onChange={(e) =>
                                  setDebug({ ...debug, path: e.target.value })
                                }
                              />
                            </label>
                          </div>
                          <div className="mock-grid">
                            <JsonField
                              label="Query"
                              value={debug.query}
                              onChange={(query) =>
                                setDebug({ ...debug, query })
                              }
                            />
                            <JsonField
                              label="Header"
                              value={debug.headers}
                              onChange={(headers) =>
                                setDebug({ ...debug, headers })
                              }
                            />
                          </div>
                          <JsonField
                            label="JSON Body"
                            value={debug.body}
                            onChange={(body) => setDebug({ ...debug, body })}
                          />
                          <Space>
                            <Button
                              loading={busy}
                              onClick={() =>
                                act(async () => {
                                  validateJson();
                                  setPreview(
                                    await api("/preview", "POST", debug),
                                  );
                                })
                              }
                            >
                              预览匹配
                            </Button>
                            <Button
                              type="primary"
                              loading={busy}
                              onClick={() => act(callMock)}
                            >
                              实际调用
                            </Button>
                          </Space>
                          {preview && (
                            <div className="mock-result">
                              <h3>
                                {preview.rule
                                  ? "命中：" + preview.rule.name
                                  : "未命中响应规则"}
                              </h3>
                              <p>{preview.note}</p>
                              <pre>
                                {JSON.stringify(preview.diagnostics, null, 2)}
                              </pre>
                              <pre>{preview.rule?.document.body}</pre>
                            </div>
                          )}
                          {actual && (
                            <div className="mock-result">
                              <h3>
                                <Tag
                                  color={
                                    actual.status >= 400 ? "error" : "success"
                                  }
                                >
                                  HTTP {actual.status}
                                </Tag>
                                {actual.durationMs} ms
                              </h3>
                              <p>Trace ID：{actual.traceId || "—"}</p>
                              <pre>{actual.body}</pre>
                              <details>
                                <summary>响应 Header</summary>
                                <pre>
                                  {JSON.stringify(actual.headers, null, 2)}
                                </pre>
                              </details>
                            </div>
                          )}
                        </>
                      ),
                    },
                  ]}
                />
              </>
            ) : (
              <Empty description="选择或新增 Mock 接口" />
            )}
          </section>
        </div>
      )}
      <Modal
        className="mock-modal"
        open={!!editor}
        title={editor === "endpoint" ? "Mock 接口配置" : "响应规则配置"}
        width={850}
        confirmLoading={busy}
        onCancel={() => setEditor(undefined)}
        onOk={() => act(save)}
        destroyOnHidden
      >
        {editor === "endpoint" && (
          <>
            <label className="mock-field">
              <span>接口名称</span>
              <Input
                value={form.name}
                onChange={(e) => setForm({ ...form, name: e.target.value })}
              />
            </label>
            <div className="mock-grid">
              <label className="mock-field">
                <span>方法</span>
                <Select
                  value={form.method}
                  options={[
                    "GET",
                    "POST",
                    "PUT",
                    "PATCH",
                    "DELETE",
                    "HEAD",
                    "OPTIONS",
                  ].map((value) => ({ value }))}
                  onChange={(method) => setForm({ ...form, method })}
                />
              </label>
              <label className="mock-field">
                <span>路径</span>
                <Input
                  placeholder="/orders/{id}"
                  value={form.path}
                  onChange={(e) => setForm({ ...form, path: e.target.value })}
                />
              </label>
            </div>
            <Space>
              <Switch
                checked={form.enabled}
                onChange={(enabled) => setForm({ ...form, enabled })}
              />
              启用接口
            </Space>
            <label className="mock-field">
              <span>从 Curl 导入（不发送真实请求）</span>
              <Input.TextArea
                rows={4}
                value={curl}
                onChange={(e) => setCurl(e.target.value)}
              />
            </label>
            <Button
              onClick={() =>
                act(async () => {
                  const r = await api("/parse-curl", "POST", { curl });
                  setImported(r);
                  setForm({ ...form, method: r.method, path: r.path });
                  setDebug(r);
                  message.success("请求已解析，认证 Header 已移除");
                })
              }
            >
              解析 Curl
            </Button>
            {imported && <pre>{JSON.stringify(imported, null, 2)}</pre>}
          </>
        )}
        {editor === "rule" && (
          <>
            <div className="mock-grid">
              <label className="mock-field">
                <span>规则名称</span>
                <Input
                  value={form.name}
                  onChange={(e) => setForm({ ...form, name: e.target.value })}
                />
              </label>
              <label className="mock-field">
                <span>优先级（越小越优先）</span>
                <InputNumber
                  min={0}
                  max={100000}
                  value={form.priority}
                  onChange={(priority) => setForm({ ...form, priority })}
                />
              </label>
            </div>
            <Space>
              <Switch
                checked={form.enabled}
                onChange={(enabled) => setForm({ ...form, enabled })}
              />
              启用
              <Switch
                checked={form.isDefault}
                onChange={(isDefault) =>
                  setForm({
                    ...form,
                    isDefault,
                    document: {
                      ...form.document,
                      conditions: isDefault ? [] : form.document.conditions,
                    },
                  })
                }
              />
              默认规则
            </Space>
            <JsonField
              label={
                '匹配条件数组；例 [{"source":"QUERY","key":"status","operator":"EQ","value":"PAID"}]'
              }
              value={form.document?.conditions || []}
              onChange={(conditions) =>
                setForm({ ...form, document: { ...form.document, conditions } })
              }
            />
            <p className="muted">
              来源 PATH / QUERY / HEADER / BODY；BODY 的 key 使用 JSONPath。运算
              EQ / NE / CONTAINS / EXISTS。条件之间为 AND。
            </p>
            <div className="mock-grid">
              <label className="mock-field">
                <span>HTTP 状态码</span>
                <InputNumber
                  min={200}
                  max={599}
                  value={form.document?.status}
                  onChange={(status) =>
                    setForm({ ...form, document: { ...form.document, status } })
                  }
                />
              </label>
              <label className="mock-field">
                <span>延迟（0–10000ms）</span>
                <InputNumber
                  min={0}
                  max={10000}
                  value={form.document?.delayMs}
                  onChange={(delayMs) =>
                    setForm({
                      ...form,
                      document: { ...form.document, delayMs },
                    })
                  }
                />
              </label>
            </div>
            <JsonField
              label="响应 Header"
              value={form.document?.headers || {}}
              onChange={(headers) =>
                setForm({ ...form, document: { ...form.document, headers } })
              }
            />
            <label className="mock-field">
              <span>响应正文（JSON 或按 Content-Type 返回文本）</span>
              <Input.TextArea
                className="code"
                rows={7}
                value={form.document?.body}
                onChange={(e) =>
                  setForm({
                    ...form,
                    document: { ...form.document, body: e.target.value },
                  })
                }
              />
            </label>
          </>
        )}
      </Modal>
    </div>
  );
}
