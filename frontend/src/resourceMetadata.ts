import { time } from "./api";

export const resourceMetadataColumns = [
  {
    title: "创建人",
    dataIndex: "createdBy",
    width: 140,
    render: (value?: string) => value || "—",
  },
  { title: "创建时间", dataIndex: "createdAt", width: 190, render: time },
];
