export function reconcileEnvironment(
  supported: string[],
  selected?: string,
): string | undefined {
  return selected && supported.includes(selected) ? selected : supported[0];
}
export function displayValue(value: unknown): string {
  if (value === undefined) return "—";
  return typeof value === "string" ? value : JSON.stringify(value, null, 2);
}
