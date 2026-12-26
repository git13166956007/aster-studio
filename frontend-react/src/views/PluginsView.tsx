import { useCallback, useEffect, useState } from "react";
import { Package, Play, RefreshCw, Trash2 } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Badge } from "@/components/ui/badge";
import { PageEmpty } from "@/components/PageEmpty";
import { PageHeader } from "@/components/PageHeader";
import { ResourceGrid } from "@/components/ResourceGrid";
import { api, type PluginDetail } from "@/utils/api";

export default function PluginsView() {
  const [items, setItems] = useState<PluginDetail[]>([]);
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");

  const load = useCallback(async () => {
    setError("");
    try {
      setItems(await api.pluginDetails());
    } catch (e) {
      setError(e instanceof Error ? e.message : "无法加载插件列表");
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  async function runAction(action: "load" | "reload" | "unload") {
    setBusy(true);
    setError("");
    setNotice("");
    try {
      if (action === "load") await api.loadPlugins();
      if (action === "reload") await api.reloadPlugins();
      if (action === "unload") await api.unloadPlugins();
      setNotice(action === "load" ? "插件加载完成" : action === "reload" ? "插件重载完成" : "已卸载动态插件");
      await load();
    } catch (e) {
      setError(e instanceof Error ? e.message : "插件操作失败");
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="h-full overflow-y-auto">
      <div className="mx-auto max-w-6xl px-5 py-7 sm:px-8">
        <PageHeader
          title="插件管理"
          actions={
            <div className="flex flex-wrap gap-2">
              <Button variant="outline" size="sm" disabled={busy} onClick={() => void runAction("load")}>
                <Play className="size-4" />加载插件
              </Button>
              <Button variant="outline" size="sm" disabled={busy} onClick={() => void runAction("reload")}>
                <RefreshCw className="size-4" />重载
              </Button>
              <Button variant="outline" size="sm" disabled={busy} onClick={() => void runAction("unload")}>
                <Trash2 className="size-4" />卸载动态插件
              </Button>
            </div>
          }
        />
        <p className="mb-4 text-sm text-muted-foreground">查看运行时已加载的核心模块与外部动态插件状态（仅管理员可执行加载/重载/卸载）。</p>
        {notice ? (
          <div className="mb-4 rounded-md border border-emerald-200 bg-emerald-50 px-4 py-3 text-sm text-emerald-800">{notice}</div>
        ) : null}
        {error ? (
          <div role="alert" className="mb-4 rounded-md border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-700">{error}</div>
        ) : null}
        {loading ? (
          <p className="py-12 text-center text-sm text-muted-foreground">正在加载插件…</p>
        ) : items.length === 0 ? (
          <PageEmpty title="暂无插件" description="运行时未报告任何已加载插件。" />
        ) : (
          <ResourceGrid>
            {items.map((item) => (
              <div key={item.id} className="rounded-lg border bg-card p-4">
                <div className="flex items-center justify-between gap-2">
                  <div className="flex items-center gap-2 font-medium">
                    <Package className="size-4 text-muted-foreground" />
                    <span className="truncate">{item.id}</span>
                  </div>
                  <Badge variant={item.dynamic ? "default" : "secondary"}>
                    {item.dynamic ? "动态插件" : "内置"}
                  </Badge>
                </div>
                {item.version ? (
                  <div className="mt-1 text-xs text-muted-foreground">版本：{item.version}</div>
                ) : null}
                {item.description ? (
                  <p className="mt-2 line-clamp-2 text-xs text-muted-foreground">{item.description}</p>
                ) : null}
                {item.dependencies?.length ? (
                  <div className="mt-2 text-xs text-muted-foreground">
                    依赖：{item.dependencies.join(", ")}
                  </div>
                ) : null}
              </div>
            ))}
          </ResourceGrid>
        )}
      </div>
    </div>
  );
}
