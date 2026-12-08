import type { ReactNode } from "react";
import { Tooltip } from "antd";
import { InfoCircleOutlined } from "@ant-design/icons";

export function HelpTip({
  label,
  content,
}: {
  label: string;
  content: ReactNode;
}) {
  return (
    <Tooltip
      title={content}
      trigger={["hover", "focus"]}
      styles={{ root: { maxWidth: 440 } }}
    >
      <button type="button" className="help-tip" aria-label={label}>
        <InfoCircleOutlined />
      </button>
    </Tooltip>
  );
}
