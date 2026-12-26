import { useCallback, useEffect, useState } from "react";
import { Bell, Plus, RefreshCw, Send, Trash2 } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Badge } from "@/components/ui/badge";
import { PageEmpty } from "@/components/PageEmpty";
import { PageHeader } from "@/components/PageHeader";
import { api, type WebhookRecord } from "@/utils/api";

const emptyForm = { url: "", channel: "feishu", eventFilter: "*", secret: "" };

export default function WebhooksView() {
  const [items, setItems] = useState<WebhookRecord[]>([]);
  const [loading, setLoading] = useState(true);
  const [showForm, setShowForm] = useState(false);
  const [form, setForm] = useState(emptyForm);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");

  const load = useCallback(async () => {
    setError("");
    try {
      setItems(await api.webhooks());
    } catch (e) {
      setError(e instanceof Error ? e.message : "无法加载通知渠道");
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  async function save() {
    if (!form.url.trim()) return;
    setError("");
    setNotice("");
    try {
      await api.createWebhook({
        url: form.url.trim(),
        channel: form.channel,
        eventFilter: form.eventFilter.trim() || "*",
        secret: form.secret.trim() || null,
        enabled: true,
      });
      setForm(emptyForm);
      setShowForm(false);
      setNotice("已添加通知渠道");
      await load();
    } catch (e) {
      setError(e instanceof Error ? e.message : "添加通知渠道失败");
    }
  }

  return (
    <div className="h-full overflow-y-auto">
      <div className="mx-auto max-w-5xl px-5 py-7 sm:px-8">
        <PageHeader
          title="通知与 Webhook"
          actions={
            <div className="flex gap-2">
              <Button size="sm" variant="outline" onClick={() => void load()}>
                <RefreshCw className="size-4" />刷新
              </Button>
              <Button size="sm" onClick={() => setShowForm((v) => !v)}>
                <Plus className="size-4" />新增渠道
              </Button>
            </div>
          }
        />
        <p className="mb-4 text-sm text-muted-foreground">
          支持将定时任务与运行事件推送至飞书、企业微信、钉钉、Slack 或通用 HTTPS Webhook（默认启用 SSRF 内网地址防护）。
        </p>
        {notice ? <div className="mb-4 rounded-md border border-emerald-200 bg-emerald-50 px-4 py-3 text-sm text-emerald-800">{notice}</div> : null}
        {error ? <div role="alert" className="mb-4 rounded-md border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-700">{error}</div> : null}

        {showForm ? (
          <form className="mb-6 grid gap-4 rounded-lg border bg-card p-5 md:grid-cols-2" onSubmit={(e) => { e.preventDefault(); void save(); }}>
            <div className="space-y-1">
              <Label>渠道类型</Label>
              <select className="h-9 w-full rounded-md border bg-background px-3 text-sm" value={form.channel} onChange={(e) => setForm({ ...form, channel: e.target.value })}>
                <option value="feishu">飞书机器人（Feishu）</option>
                <option value="wecom">企业微信（WeCom）</option>
                <option value="dingtalk">钉钉机器人（DingTalk）</option>
                <option value="slack">Slack Incoming Webhook</option>
                <option value="generic">通用 Webhook（HMAC 签名）</option>
              </select>
            </div>
            <div className="space-y-1">
              <Label>事件过滤</Label>
              <Input placeholder="* 或 schedule.completed" value={form.eventFilter} onChange={(e) => setForm({ ...form, eventFilter: e.target.value })} />
            </div>
            <div className="space-y-1 md:col-span-2">
              <Label>HTTPS Webhook URL</Label>
              <Input placeholder="https://open.feishu.cn/open-apis/bot/v2/hook/..." value={form.url} onChange={(e) => setForm({ ...form, url: e.target.value })} />
            </div>
            <div className="space-y-1 md:col-span-2">
              <Label>签名密钥 Secret（可选）</Label>
              <Input type="password" placeholder="用于生成 X-ASTER-Signature HMAC-SHA256 签名" value={form.secret} onChange={(e) => setForm({ ...form, secret: e.target.value })} />
            </div>
            <div className="flex gap-2 md:col-span-2">
              <Button type="submit" size="sm">保存</Button>
              <Button type="button" size="sm" variant="outline" onClick={() => setShowForm(false)}>取消</Button>
            </div>
          </form>
        ) : null}

        {loading ? (
          <p className="py-12 text-center text-sm text-muted-foreground">加载中…</p>
        ) : items.length === 0 ? (
          <PageEmpty title="暂无通知渠道" description="添加飞书、企微、钉钉、Slack 或通用 Webhook 以接收任务通知。" />
        ) : (
          <div className="space-y-3">
            {items.map((item) => (
              <div key={item.id} className="flex flex-wrap items-center gap-3 rounded-lg border bg-card px-4 py-3">
                <Bell className="size-4 shrink-0 text-muted-foreground" />
                <div className="min-w-0 flex-1">
                  <div className="flex flex-wrap items-center gap-2">
                    <Badge variant="secondary">{item.channel}</Badge>
                    <span className="truncate font-mono text-xs">{item.url}</span>
                    {item.secretConfigured ? <Badge variant="outline">已签名</Badge> : null}
                  </div>
                  <div className="mt-1 text-xs text-muted-foreground">事件：{item.eventFilter} · 最大重试 {item.maxRetries} 次</div>
                </div>
                <Button
                  size="sm"
                  variant="outline"
                  onClick={() => void api.testWebhook(item.id).then(() => setNotice("已发送测试通知")).catch((e) => setError(String(e)))}
                >
                  <Send className="size-3.5" />测试
                </Button>
                <Button size="icon-sm" variant="ghost" onClick={() => void api.deleteWebhook(item.id).then(load)}>
                  <Trash2 className="size-4" />
                </Button>
              </div>
            ))}
          </div>
        )}
      </div>
    </div>
  );
}
