import { HelpTip } from "./HelpTip";
import { Input } from "antd";
import { JsonField } from "./StepsEditor";
import type { Doc } from "./api";
export function CaseVariableFields({
  document,
  onChange,
}: {
  document: Doc;
  onChange: (doc: Doc) => void;
}) {
  return (
    <>
      <h3>
        用例变量
        <HelpTip
          label="用例变量说明"
          content={
            <>
              <p>内置变量每次执行生成一次，同次请求、提取和断言中保持一致。</p>
              <span>
                日期：{"${sys.date}"}、{"${sys.dateCompact}"}；时间：
                {"${sys.datetime}"}；年月日：{"${sys.year}"} / {"${sys.month}"}{" "}
                / {"${sys.day}"}；时间戳：{"${sys.timestamp}"} /{" "}
                {"${sys.timestampMs}"}；随机：{"${sys.random6}"}、
                {"${sys.randomInt}"}、{"${sys.uuid}"}。
              </span>{" "}
              <p>
                按 JSON 字段顺序解析，可引用 env、project、run、sys
                和前面已定义的 vars 变量；敏感凭据请使用环境密钥。
              </p>{" "}
            </>
          }
        />
      </h3>
      <label className="field">
        <span>日期时区</span>
        <Input
          aria-label="变量日期时区"
          value={document.variableTimezone ?? "Asia/Shanghai"}
          onChange={(e) =>
            onChange({ ...document, variableTimezone: e.target.value })
          }
        />
      </label>
      <JsonField
        label="自定义变量（JSON 对象，使用 vars.变量名引用）"
        value={document.variables || {}}
        onChange={(variables) => onChange({ ...document, variables })}
      />
    </>
  );
}
