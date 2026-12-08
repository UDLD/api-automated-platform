// Open during the click gesture, before any async save or execution request.
export function reserveExecutionTab() {
  const tab = window.open("about:blank", "_blank");
  if (!tab) throw new Error("请允许此站点打开新标签页后重试");
  tab.opener = null;
  tab.document.title = "正在创建执行记录";
  tab.document.body.textContent = "正在创建执行记录，请稍候…";
  return tab;
}
