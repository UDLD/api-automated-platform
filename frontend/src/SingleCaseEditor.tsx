import { CaseVariableFields } from "./CaseVariableFields";
import { HttpRequestPicker } from "./HttpRequestPicker";
import { JsonField } from "./StepsEditor";
import type { Doc } from "./api";
import { AccountPicker } from "./AccountPicker";

export function SingleCaseEditor({
  document,
  projectId,
  onChange,
  environmentCode,
}: {
  document: Doc;
  projectId?: number;
  onChange: (document: Doc) => void;
  environmentCode?: string;
}) {
  const request = document.steps?.[0] || { id: "request", type: "HTTP" };
  const change = (patch: Doc) =>
    onChange({
      ...document,
      steps: [{ ...request, ...patch, id: "request", type: "HTTP" }],
    });
  return (
    <>
      <CaseVariableFields document={document} onChange={onChange} />
      <HttpRequestPicker
        step={request}
        scenarioProjectId={projectId}
        onChange={change}
      />
      <AccountPicker
        projectId={request.projectId || projectId}
        value={request.accountName}
        environmentCode={environmentCode}
        onChange={(accountName) => change({ accountName })}
      />
      <JsonField
        label="请求覆盖（headers / query / body / timeoutMs）"
        value={request.overrides || {}}
        onChange={(overrides) => change({ overrides })}
      />
      <JsonField
        label="变量提取（name / source / path 或 key）"
        value={request.extract || []}
        onChange={(extract) => change({ extract })}
      />
      <JsonField
        label="断言（source / operator / expected）"
        value={request.assertions || []}
        onChange={(assertions) => change({ assertions })}
      />
    </>
  );
}
