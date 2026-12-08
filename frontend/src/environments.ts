export const environmentOptions = [
  { value: "Test", label: "Test-测试" },
  { value: "Pre", label: "Pre-预发" },
  { value: "Pro", label: "Pro-生产" },
  { value: "Res", label: "Res-预留" },
];
export function environmentLabel(code?: string) {
  return environmentOptions.find((e) => e.value === code)?.label || code || "—";
}
export function supportedEnvironments(scene: {
  document?: { supportedEnvironments?: string[] };
}) {
  return scene.document?.supportedEnvironments || ["Test"];
}
