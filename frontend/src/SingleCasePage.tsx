import { HelpTip } from "./HelpTip";
import { useEffect, useState } from "react";
import { useLocation, useNavigate, useSearchParams } from "react-router-dom";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { App, Alert, Button, Input, Select, Space, Spin, Tag } from "antd";
import { api, type Doc } from "./api";
import { SingleCaseResult } from "./SingleCaseResult";
import { reconcileEnvironment } from "./singleCaseState";
import { SingleCaseEditor } from "./SingleCaseEditor";
import { JsonField } from "./StepsEditor";
import { environmentOptions } from "./environments";

export function SingleCasePage({
  id,
  projects,
  canEdit,
}: {
  id?: number;
  projects: Doc[];
  canEdit: boolean;
}) {
  const navigate = useNavigate();
  const pageState = useLocation().state;
  const [params] = useSearchParams();
  const copyFrom = Number(params.get("copyFrom")) || undefined;
  const sourceId = id || copyFrom;
  const { message } = App.useApp();
  const qc = useQueryClient();
  const source = useQuery<Doc>({
    queryKey: ["single-case", sourceId],
    queryFn: () => api(`/simple-cases/${sourceId}`),
    enabled: !!sourceId,
  });
  const [initialized, setInitialized] = useState(!sourceId);
  const [saved, setSaved] = useState<Doc>();
  const [name, setName] = useState("");
  const [document, setDocument] = useState<Doc>({
    supportedEnvironments: ["Test"],
    steps: [
      {
        id: "request",
        type: "HTTP",
        projectId: Number(params.get("projectId")) || undefined,
        overrides: {},
        extract: [],
        assertions: [{ source: "STATUS", operator: "EQ", expected: 200 }],
      },
    ],
  });
  const request = document.steps?.[0];
  const projectId = request?.apiId ? request.projectId : undefined;
  const [environment, setEnvironment] = useState<string>(
    pageState?.environment || "Test",
  );
  const [runParams, setRunParams] = useState<Doc>(pageState?.runParams || {});
  const [runId, setRunId] = useState<number | undefined>(
    Number(params.get("runId")) || undefined,
  );
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  useEffect(() => {
    if (source.data && !initialized) {
      setSaved(copyFrom ? undefined : source.data);
      setName(source.data.name + (copyFrom ? "（副本）" : ""));
      const loaded = structuredClone(source.data.document);
      if (loaded.steps?.[0] && !loaded.steps[0].projectId)
        loaded.steps[0].projectId = source.data.projectId;
      setDocument(loaded);
      setEnvironment(
        pageState?.environment ||
          source.data.document.supportedEnvironments?.[0] ||
          "Test",
      );
      setInitialized(true);
    }
  }, [source.data, initialized, copyFrom]);
  const supported = document.supportedEnvironments || [];
  const effectiveEnvironment = reconcileEnvironment(supported, environment);
  useEffect(() => {
    setEnvironment(
      (current) =>
        reconcileEnvironment(document.supportedEnvironments || [], current) ||
        "",
    );
  }, [document.supportedEnvironments]);
  const result = useQuery<Doc>({
    queryKey: ["single-debug-run", runId],
    queryFn: () => api(`/runs/${runId}`),
    enabled: !!runId,
    refetchInterval: (query) =>
      ["QUEUED", "RUNNING"].includes(query.state.data?.status) ? 1000 : false,
  });
  const active = ["QUEUED", "RUNNING"].includes(result.data?.status);
  async function save(execute: boolean) {
    setError("");
    setBusy(true);
    try {
      const invalid =
        window.document.querySelector<HTMLTextAreaElement>("textarea:invalid");
      if (invalid) {
        invalid.reportValidity();
        throw new Error("请修正 JSON 配置");
      }
      if (!name.trim()) throw new Error("请填写用例名称");
      if (!request?.apiId || !projectId)
        throw new Error("请选择接口，用例所属项目将自动同步");
      if (execute && !effectiveEnvironment)
        throw new Error("请选择用例支持的执行环境");
      const value = await api<Doc>(
        saved
          ? `/projects/${saved.projectId}/simple-cases/${saved.id}`
          : `/projects/${projectId}/simple-cases`,
        saved ? "PUT" : "POST",
        { name: name.trim(), revision: saved?.revision, document },
      );
      setSaved(value);
      qc.setQueryData(["single-case", value.id], value);
      await qc.invalidateQueries({ queryKey: ["resources"] });
      await qc.invalidateQueries({ queryKey: ["job-scenarios"] });
      if (execute) {
        const run = await api<Doc>(`/simple-cases/${value.id}/runs`, "POST", {
          environmentCode: effectiveEnvironment,
          params: runParams,
        });
        setRunId(run.id);
        navigate(`/simple-cases/${value.id}/edit?runId=${run.id}`, {
          replace: true,
          state: { environment: effectiveEnvironment, runParams },
        });
        message.success("已保存并开始验证");
      } else {
        if (!id) navigate(`/simple-cases/${value.id}/edit`, { replace: true });
        message.success("已保存");
      }
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setBusy(false);
    }
  }
  if (!initialized && source.isLoading) return <Spin />;
  if (source.error) return <Alert type="error" title={source.error.message} />;
  return (
    <>
      <div className="page-heading">
        <div>
          <h1>
            {id ? "编辑接口用例" : copyFrom ? "复制接口用例" : "新建接口用例"}
          </h1>
          <p>配置请求后保存并验证，在本页查看结果。</p>
        </div>
        <Space wrap>
          <Button onClick={() => navigate("/simple-cases")}>返回列表</Button>
          <Button disabled={!canEdit || busy} onClick={() => save(false)}>
            保存
          </Button>
          <Button
            type="primary"
            disabled={!canEdit || active || !effectiveEnvironment}
            loading={busy}
            onClick={() => save(true)}
          >
            保存并执行
          </Button>
        </Space>
      </div>
      {error && (
        <Alert
          type="error"
          showIcon
          title={error}
          style={{ marginBottom: 16 }}
        />
      )}
      <div className="single-case-workbench">
        <section className="single-case-panel">
          <h2>
            用例配置
            <HelpTip
              label="用例配置说明"
              content="一个用例对应一次 HTTP 请求，可使用环境变量和运行参数，在本页查看手动验证结果。"
            />
          </h2>
          <label className="field">
            <span>名称</span>
            <Input
              aria-label="接口用例名称"
              disabled={!canEdit}
              value={name}
              onChange={(e) => setName(e.target.value)}
            />
          </label>
          <p className="muted">
            用例所属项目：
            <Tag>
              {projectId
                ? projects.find((project) => project.id === projectId)?.name ||
                  "#" + projectId
                : "选择接口后自动确定"}
            </Tag>
          </p>
          <label className="field">
            <span>支持环境</span>
            <Select
              aria-label="接口用例支持环境"
              mode="multiple"
              style={{ width: "100%" }}
              disabled={!canEdit}
              value={document.supportedEnvironments}
              options={environmentOptions}
              onChange={(supportedEnvironments) =>
                setDocument({ ...document, supportedEnvironments })
              }
            />
          </label>
          {canEdit ? (
            <SingleCaseEditor
              document={document}
              projectId={projectId}
              environmentCode={effectiveEnvironment}
              onChange={setDocument}
            />
          ) : (
            <pre className="payload">{JSON.stringify(document, null, 2)}</pre>
          )}
        </section>
        <section className="single-case-panel">
          <h2>
            执行验证
            <HelpTip
              label="执行验证说明"
              content="本页手动验证不展示在执行记录列表中，巡检 Job 运行仍正常展示。"
            />
          </h2>
          <label className="field">
            <span>执行环境</span>
            <Select
              aria-label="验证执行环境"
              placeholder="请先选择支持环境"
              style={{ width: "100%" }}
              value={effectiveEnvironment}
              options={environmentOptions.filter((e) =>
                document.supportedEnvironments?.includes(e.value),
              )}
              onChange={setEnvironment}
            />
          </label>
          <JsonField
            label="验证运行参数"
            value={runParams}
            onChange={setRunParams}
          />
          <Space style={{ marginBottom: 16 }}>
            <Button
              type="primary"
              disabled={!canEdit || active || !effectiveEnvironment}
              loading={busy}
              onClick={() => save(true)}
            >
              保存并执行验证
            </Button>
            {active && canEdit && (
              <Button
                onClick={async () => {
                  try {
                    await api(`/runs/${runId}/cancel`, "POST");
                    await result.refetch();
                  } catch (e) {
                    message.error((e as Error).message);
                  }
                }}
              >
                停止验证
              </Button>
            )}
          </Space>
          <h3>本次验证结果 {runId ? `#${runId}` : ""}</h3>
          {result.isLoading ? (
            <Spin />
          ) : result.error ? (
            <Alert type="error" title={result.error.message} />
          ) : result.data ? (
            <SingleCaseResult key={result.data.id} run={result.data} />
          ) : (
            <p className="muted">
              选择环境并点击“保存并执行”，在这里查看请求、响应和断言。
            </p>
          )}
        </section>
      </div>
    </>
  );
}
