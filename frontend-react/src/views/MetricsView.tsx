import { useCallback, useEffect, useState } from "react";
import { RefreshCw } from "lucide-react";
import { Link } from "react-router-dom";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { dateTime } from "@/components/RunPresentation";
import { api, type ModelSummary, type ModelUsage, type QuotaBreakdown, type RunSummary, type ScopedQuota, type TenantQuota } from "@/utils/api";

type UsageRow = { model: ModelSummary; usage?: ModelUsage; error?: string };
const number = (value: number) => new Intl.NumberFormat("zh-CN").format(value);
const money = (value: number) => `$${value.toFixed(value > 0 && value < 0.01 ? 6 : 4)}`;

export default function MetricsView() {
  const [runs, setRuns] = useState<RunSummary[]>([]);
  const [rows, setRows] = useState<UsageRow[]>([]);
  const [quota, setQuota] = useState<TenantQuota | null>(null);
  const [breakdown, setBreakdown] = useState<QuotaBreakdown | null>(null);
  const [scopeTypeDraft, setScopeTypeDraft] = useState<"WORKSPACE" | "USER">("WORKSPACE");
  const [scopeIdDraft, setScopeIdDraft] = useState("");
  const [scopeTokenDraft, setScopeTokenDraft] = useState("0");
  const [scopeCostDraft, setScopeCostDraft] = useState("0");
  const [tokenLimitDraft, setTokenLimitDraft] = useState("0");
  const [costLimitDraft, setCostLimitDraft] = useState("0");
  const [savingQuota, setSavingQuota] = useState(false);
  const [quotaNotice, setQuotaNotice] = useState("");
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const load = useCallback(async () => {
    setError("");
    try {
      const [runItems, models, quotaData, breakdownData] = await Promise.all([
        api.runs(),
        api.models(),
        api.quota().catch(() => null),
        api.quotaBreakdown().catch(() => null),
      ]);
      setRuns(runItems);
      if (quotaData) {
        setQuota(quotaData);
        setTokenLimitDraft(String(quotaData.dailyTokenLimit ?? 0));
        setCostLimitDraft(String(quotaData.dailyCostLimitUsd ?? 0));
      }
      setBreakdown(breakdownData);
      setRows(await Promise.all(models.map(async (model) => {
        try { return { model, usage: await api.modelUsage(model.id) }; }
        catch { return { model, error: "用量加载失败" }; }
      })));
    } catch (e) { setError(e instanceof Error ? e.message : "无法加载统计数据"); }
    finally { setLoading(false); }
  }, []);
  const saveScopedQuota = async () => {
    if (!scopeIdDraft.trim()) return;
    setSavingQuota(true);
    setQuotaNotice("");
    setError("");
    try {
      const body = {
        dailyTokenLimit: Math.max(0, Math.floor(Number(scopeTokenDraft) || 0)),
        dailyCostLimitUsd: Math.max(0, Number(scopeCostDraft) || 0),
      };
      if (scopeTypeDraft === "WORKSPACE") {
        await api.updateWorkspaceQuota(scopeIdDraft.trim(), body);
      } else {
        await api.updateUserQuota(scopeIdDraft.trim(), body);
      }
      setScopeIdDraft("");
      setQuotaNotice("子级配额已保存。");
      await load();
    } catch (e) {
      setError(e instanceof Error ? e.message : "保存子级配额失败");
    } finally {
      setSavingQuota(false);
    }
  };
  const saveQuota = async () => {
    setSavingQuota(true);
    setQuotaNotice("");
    setError("");
    try {
      const dailyTokenLimit = Math.max(0, Math.floor(Number(tokenLimitDraft) || 0));
      const dailyCostLimitUsd = Math.max(0, Number(costLimitDraft) || 0);
      const saved = await api.updateQuota({ dailyTokenLimit, dailyCostLimitUsd });
      setQuota(saved);
      setTokenLimitDraft(String(saved.dailyTokenLimit));
      setCostLimitDraft(String(saved.dailyCostLimitUsd));
      setQuotaNotice("配额已保存。");
    } catch (e) {
      setError(e instanceof Error ? e.message : "保存配额失败");
    } finally {
      setSavingQuota(false);
    }
  };
  useEffect(() => { void load(); }, [load]);
  const count = (status: string) => runs.filter((run) => run.status?.toUpperCase() === status).length;
  const unknownPrice = rows.some(({ model, usage, error }) => error || (usage && usage.requestCount > 0 && (model.inputPricePerMillionTokens == null || model.outputPricePerMillionTokens == null)));
  const cost = rows.reduce((sum, row) => sum + (row.usage?.estimatedCostUsd || 0), 0);
  const tokens = rows.reduce((sum, row) => sum + (row.usage?.totalTokens || 0), 0);
  const promptTotal = rows.reduce((sum, row) => sum + (row.usage?.promptTokens || 0), 0);
  const cachedTotal = rows.reduce((sum, row) => sum + (row.usage?.cachedPromptTokens || 0), 0);
  const cacheRate = promptTotal > 0 ? `${Math.round((cachedTotal / promptTotal) * 100)}%` : "0%";
  const calls = rows.reduce((sum, row) => sum + (row.usage?.requestCount || 0), 0);
  return <div className="h-full overflow-y-auto"><div className="mx-auto max-w-6xl px-5 py-7 sm:px-8">
    <div className="mb-7 flex flex-wrap items-start justify-between gap-4"><div><h1 className="text-xl font-semibold tracking-tight">运行统计与成本</h1><p className="mt-1.5 text-sm text-muted-foreground">查看任务执行情况，以及各模型累计用量和估算费用。</p></div><Button variant="outline" size="sm" onClick={() => void load()}><RefreshCw className="size-4" />刷新</Button></div>
    {error && <div role="alert" className="mb-4 rounded-md border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-700">{error}</div>}
    {loading ? <p className="py-12 text-center text-sm text-muted-foreground">正在加载统计数据…</p> : <>
      <section><div className="mb-3 flex items-end justify-between"><div><h2 className="font-semibold">运行情况</h2><p className="mt-1 text-xs text-muted-foreground">根据保存的运行状态统计，包含聊天、计划和子任务；异常中断的旧任务状态可能未更新。</p></div><Link className="text-sm text-primary hover:underline" to="/runs">查看运行记录</Link></div>
        <div className="grid grid-cols-2 gap-3 sm:grid-cols-4">{[["全部运行", runs.length], ["进行中", count("RUNNING")], ["已完成", count("COMPLETED")], ["失败", count("FAILED")]].map(([label, value]) => <div key={label} className="rounded-lg border bg-card px-4 py-4"><div className="text-sm text-muted-foreground">{label}</div><div className="mt-2 text-2xl font-semibold tabular-nums">{number(Number(value))}</div></div>)}</div>
      </section>
      <section className="mt-8"><div><h2 className="font-semibold">模型用量与成本</h2><p className="mt-1 text-xs leading-5 text-muted-foreground">统计当前模型配置关联的累计用量；Token 可能由系统估算。费用按调用时的价格估算，过去未配置价格的用量可能未计费，不等于供应商账单；已删除模型不计入。</p></div>
        <div className="mt-3 grid grid-cols-1 gap-3 sm:grid-cols-4">{[["成功的模型请求", number(calls)], ["累计 Token", number(tokens)], ["缓存命中 Token", `${number(cachedTotal)}（${cacheRate}）`], ["已记录的估算费用", unknownPrice ? "部分数据未计价" : money(cost)]].map(([label, value]) => <div key={label} className="rounded-lg border bg-card px-4 py-4"><div className="text-sm text-muted-foreground">{label}</div><div className="mt-2 text-xl font-semibold tabular-nums">{value}</div></div>)}</div>
        {unknownPrice && <p className="mt-3 text-sm text-amber-700">部分已使用的模型未配置完整价格，无法准确计算总费用。请在<Link to="/models" className="underline underline-offset-2">模型设置</Link>中检查价格；历史费用不会自动重新计算。</p>}
        <div className="mt-4 overflow-x-auto rounded-lg border bg-card"><table className="w-full min-w-[720px] text-left text-sm"><thead className="border-b bg-muted/40 text-xs text-muted-foreground"><tr><th className="px-4 py-3 font-medium">模型</th><th className="px-4 py-3 font-medium">请求</th><th className="px-4 py-3 font-medium">输入 / 输出 Token</th><th className="px-4 py-3 font-medium">估算费用</th><th className="px-4 py-3 font-medium">最近使用</th></tr></thead><tbody className="divide-y">{rows.map(({ model, usage, error: usageError }) => <tr key={model.id}><td className="px-4 py-3"><div className="font-medium">{model.name || model.model}</div><div className="mt-0.5 text-xs text-muted-foreground">{model.model}</div></td><td className="px-4 py-3 tabular-nums">{usage ? number(usage.requestCount) : "—"}</td><td className="px-4 py-3 tabular-nums">{usage ? `${number(usage.promptTokens)} / ${number(usage.completionTokens)}` : "—"}</td><td className="px-4 py-3">{usageError || !usage ? "加载失败" : model.inputPricePerMillionTokens == null || model.outputPricePerMillionTokens == null ? "未配置价格" : money(usage.estimatedCostUsd)}</td><td className="px-4 py-3 text-muted-foreground">{dateTime(usage?.lastUsedAt)}</td></tr>)}{!rows.length && <tr><td colSpan={5} className="px-4 py-8 text-center text-muted-foreground">暂无模型配置。</td></tr>}</tbody></table></div>
      </section>
      {quota && (
        <section className="mt-8">
          <div className="rounded-lg border bg-card p-5">
            <div className="flex flex-wrap items-start justify-between gap-3">
              <div>
                <h2 className="font-semibold">租户每日配额（Token / 费用上限）</h2>
                <p className="mt-1 text-xs text-muted-foreground">租户 {quota.tenantId} · UTC 日期 {quota.usageDate} · 设为 0 表示不限制。</p>
              </div>
              <div className="text-right text-xs text-muted-foreground tabular-nums">
                <div>今日已用 Token：{number(quota.tokensUsedToday)}{quota.dailyTokenLimit > 0 ? ` / ${number(quota.dailyTokenLimit)}` : "（不限）"}</div>
                <div className="mt-0.5">今日估算费用：{money(quota.costUsedTodayUsd)}{quota.dailyCostLimitUsd > 0 ? ` / ${money(quota.dailyCostLimitUsd)}` : "（不限）"}</div>
              </div>
            </div>
            <div className="mt-4 grid grid-cols-1 gap-4 sm:grid-cols-3">
              <label className="block space-y-1.5 text-sm">
                <span className="text-muted-foreground">每日 Token 上限</span>
                <Input type="number" min={0} step={1000} value={tokenLimitDraft} onChange={(e) => setTokenLimitDraft(e.target.value)} />
              </label>
              <label className="block space-y-1.5 text-sm">
                <span className="text-muted-foreground">每日费用上限（USD）</span>
                <Input type="number" min={0} step={0.1} value={costLimitDraft} onChange={(e) => setCostLimitDraft(e.target.value)} />
              </label>
              <div className="flex items-end gap-3">
                <Button size="sm" disabled={savingQuota} onClick={() => void saveQuota()}>{savingQuota ? "保存中…" : "保存配额"}</Button>
                {quotaNotice && <span className="text-xs text-emerald-700">{quotaNotice}</span>}
              </div>
            </div>
          </div>

          {breakdown && (
            <div className="mt-4 rounded-lg border bg-card p-5">
              <h3 className="font-semibold">三级配额与用量明细（租户 → 工作区 → 用户）</h3>
              <p className="mt-1 text-xs text-muted-foreground">按工作区或用户设置每日上限（0 表示不限）；超额将在调用模型前自动拦截。</p>
              <div className="mt-4 grid grid-cols-1 gap-3 sm:grid-cols-5 sm:items-end">
                <label className="block space-y-1 text-xs">
                  <span className="text-muted-foreground">层级</span>
                  <select
                    value={scopeTypeDraft}
                    onChange={(e) => setScopeTypeDraft(e.target.value as "WORKSPACE" | "USER")}
                    className="h-9 w-full rounded-md border bg-background px-2 text-sm"
                  >
                    <option value="WORKSPACE">工作区</option>
                    <option value="USER">用户</option>
                  </select>
                </label>
                <label className="block space-y-1 text-xs">
                  <span className="text-muted-foreground">ID（工作区 ID 或用户 ID）</span>
                  <Input value={scopeIdDraft} onChange={(e) => setScopeIdDraft(e.target.value)} placeholder="如 default 或 alice" />
                </label>
                <label className="block space-y-1 text-xs">
                  <span className="text-muted-foreground">每日 Token 上限</span>
                  <Input type="number" min={0} step={1000} value={scopeTokenDraft} onChange={(e) => setScopeTokenDraft(e.target.value)} />
                </label>
                <label className="block space-y-1 text-xs">
                  <span className="text-muted-foreground">每日费用上限（USD）</span>
                  <Input type="number" min={0} step={0.1} value={scopeCostDraft} onChange={(e) => setScopeCostDraft(e.target.value)} />
                </label>
                <Button size="sm" disabled={savingQuota || !scopeIdDraft.trim()} onClick={() => void saveScopedQuota()}>设置配额</Button>
              </div>
              <div className="mt-4 grid gap-4 md:grid-cols-2">
                {(["工作区", "用户"] as const).map((label) => {
                  const list: ScopedQuota[] = label === "工作区" ? breakdown.workspaces : breakdown.users;
                  return (
                    <div key={label} className="overflow-x-auto rounded-md border">
                      <div className="border-b bg-muted/40 px-3 py-2 text-xs font-medium text-muted-foreground">{label}级明细（{list.length}）</div>
                      <table className="w-full text-left text-xs">
                        <tbody className="divide-y">
                          {list.map((item) => (
                            <tr key={`${item.scopeType}-${item.scopeId}`}>
                              <td className="px-3 py-2 font-mono">{item.scopeId}</td>
                              <td className="px-3 py-2 tabular-nums">
                                {number(item.tokensUsedToday)}{item.dailyTokenLimit > 0 ? ` / ${number(item.dailyTokenLimit)}` : " tok"}
                              </td>
                              <td className="px-3 py-2 tabular-nums">
                                {money(item.costUsedTodayUsd)}{item.dailyCostLimitUsd > 0 ? ` / ${money(item.dailyCostLimitUsd)}` : ""}
                              </td>
                            </tr>
                          ))}
                          {list.length === 0 && (
                            <tr><td colSpan={3} className="px-3 py-4 text-center text-muted-foreground">暂无{label}用量记录</td></tr>
                          )}
                        </tbody>
                      </table>
                    </div>
                  );
                })}
              </div>
            </div>
          )}
        </section>
      )}
    </>}
  </div></div>;
}
