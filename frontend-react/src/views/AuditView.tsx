import { useCallback, useEffect, useMemo, useState } from "react";
import { Download, RefreshCw, Search } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Badge } from "@/components/ui/badge";
import { PageEmpty } from "@/components/PageEmpty";
import { PageHeader } from "@/components/PageHeader";
import { dateTime } from "@/components/RunPresentation";
import { api, type AuditEventRecord } from "@/utils/api";

export default function AuditView() {
  const [items, setItems] = useState<AuditEventRecord[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [query, setQuery] = useState("");
  const [outcome, setOutcome] = useState("ALL");

  const load = useCallback(async () => {
    setError("");
    try {
      setItems(await api.auditEvents());
    } catch (e) {
      setError(e instanceof Error ? e.message : "无法加载审计日志");
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  const rows = useMemo(() => {
    const q = query.trim().toLowerCase();
    return items.filter((item) => {
      if (outcome !== "ALL" && String(item.outcome || "").toUpperCase() !== outcome) return false;
      if (!q) return true;
      return `${item.action || ""} ${item.resourceType || ""} ${item.resourceId || ""} ${item.userId || ""} ${item.detail || ""}`
        .toLowerCase()
        .includes(q);
    });
  }, [items, outcome, query]);

  function exportJson() {
    const blob = new Blob([JSON.stringify(rows, null, 2)], { type: "application/json" });
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = url;
    a.download = `aster-audit-${new Date().toISOString().slice(0, 10)}.json`;
    a.click();
    URL.revokeObjectURL(url);
  }

  async function exportCsv() {
    setError("");
    try {
      const csv = await api.auditExportCsv({ outcome });
      const blob = new Blob([csv], { type: "text/csv;charset=utf-8" });
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a");
      a.href = url;
      a.download = `aster-audit-${new Date().toISOString().slice(0, 10)}.csv`;
      a.click();
      URL.revokeObjectURL(url);
    } catch (e) {
      setError(e instanceof Error ? e.message : "导出 CSV 失败");
    }
  }

  return (
    <div className="h-full overflow-y-auto">
      <div className="mx-auto max-w-6xl px-5 py-7 sm:px-8">
        <PageHeader
          title="审计日志"
          actions={
            <div className="flex flex-wrap gap-2">
              <Button variant="outline" size="sm" disabled={!rows.length} onClick={() => void exportCsv()}>
                <Download className="size-4" />导出 CSV
              </Button>
              <Button variant="outline" size="sm" disabled={!rows.length} onClick={exportJson}>
                <Download className="size-4" />导出 JSON
              </Button>
              <Button variant="outline" size="sm" onClick={() => void load()}>
                <RefreshCw className="size-4" />刷新
              </Button>
            </div>
          }
        />
        <p className="mb-4 text-sm text-muted-foreground">查看当前租户下的安全操作、权限决策和配置变更记录。</p>
        {error ? (
          <div role="alert" className="mb-4 rounded-md border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-700">
            {error}
          </div>
        ) : null}
        <div className="mb-3 flex flex-wrap items-center gap-2">
          <div className="relative min-w-48 flex-1">
            <Search className="absolute left-3 top-2.5 size-4 text-muted-foreground" />
            <input
              value={query}
              onChange={(e) => setQuery(e.target.value)}
              placeholder="搜索操作、资源、用户或详情"
              className="h-9 w-full rounded-md border bg-background pl-9 pr-3 text-sm outline-none focus:ring-2 focus:ring-ring/30"
            />
          </div>
          <select
            value={outcome}
            onChange={(e) => setOutcome(e.target.value)}
            className="h-9 rounded-md border bg-background px-3 text-sm"
          >
            <option value="ALL">全部结果</option>
            <option value="ALLOWED">已允许</option>
            <option value="DENIED">已拒绝</option>
          </select>
        </div>
        {loading ? (
          <p className="py-12 text-center text-sm text-muted-foreground">正在加载审计日志…</p>
        ) : rows.length === 0 ? (
          <PageEmpty title="暂无审计记录" description="产生认证、工具审批或配置变更后将在此记录。" />
        ) : (
          <div className="overflow-x-auto rounded-lg border bg-card">
            <table className="w-full min-w-[760px] text-left text-sm">
              <thead className="border-b bg-muted/40 text-xs text-muted-foreground">
                <tr>
                  <th className="px-4 py-3 font-medium">时间</th>
                  <th className="px-4 py-3 font-medium">操作</th>
                  <th className="px-4 py-3 font-medium">结果</th>
                  <th className="px-4 py-3 font-medium">用户</th>
                  <th className="px-4 py-3 font-medium">资源</th>
                  <th className="px-4 py-3 font-medium">详情</th>
                </tr>
              </thead>
              <tbody className="divide-y">
                {rows.map((item, idx) => (
                  <tr key={item.id || `${item.createdAt}-${idx}`}>
                    <td className="whitespace-nowrap px-4 py-3 text-xs text-muted-foreground">{dateTime(item.timestamp || item.createdAt)}</td>
                    <td className="px-4 py-3 font-mono text-xs">{item.action}</td>
                    <td className="px-4 py-3">
                      <Badge variant={String(item.outcome).toUpperCase() === "DENIED" ? "destructive" : "secondary"}>
                        {String(item.outcome).toUpperCase() === "DENIED" ? "已拒绝" : "已允许"}
                      </Badge>
                    </td>
                    <td className="px-4 py-3 text-xs">{item.userId || "anonymous"}</td>
                    <td className="px-4 py-3 text-xs text-muted-foreground">
                      {[item.resourceType, item.resourceId].filter(Boolean).join(" / ") || "—"}
                    </td>
                    <td className="max-w-xs truncate px-4 py-3 text-xs text-muted-foreground" title={item.detail || ""}>
                      {item.detail || "—"}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </div>
    </div>
  );
}
