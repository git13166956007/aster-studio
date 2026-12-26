import { useCallback, useEffect, useState } from "react";
import { Copy, KeyRound, Plus, RefreshCw, ShieldCheck, Trash2 } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Badge } from "@/components/ui/badge";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { PageHeader } from "@/components/PageHeader";
import { dateTime } from "@/components/RunPresentation";
import { api, type ApiKeyRecord, type AuthMe, type DlpPolicy, type TenantUser } from "@/utils/api";
import { clearAuthToken, getAuthToken, setAuthToken } from "@/utils/auth";

export default function SecurityView() {
  const [me, setMe] = useState<AuthMe | null>(null);
  const [keys, setKeys] = useState<ApiKeyRecord[]>([]);
  const [users, setUsers] = useState<TenantUser[]>([]);
  const [dlp, setDlp] = useState<DlpPolicy | null>(null);
  const [dlpPatternsText, setDlpPatternsText] = useState("");
  const [tokenInput, setTokenInput] = useState(() => getAuthToken());
  const [newUserId, setNewUserId] = useState("");
  const [newRoles, setNewRoles] = useState("user");
  const [createdKey, setCreatedKey] = useState("");
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const [busy, setBusy] = useState(false);

  const isAdmin = Boolean(me?.isAdmin || me?.roles?.some((r) => ["admin", "tenant_admin", "super_admin"].includes(r)));

  const load = useCallback(async () => {
    setError("");
    try {
      const profile = await api.authMe();
      setMe(profile);
      const admin = Boolean(profile.isAdmin || profile.roles?.some((r) => ["admin", "tenant_admin", "super_admin"].includes(r)));
      if (admin) {
        const [keyList, userList, policy] = await Promise.all([
          api.apiKeys(),
          api.authUsers().catch(() => []),
          api.dlpPolicy().catch(() => null),
        ]);
        setKeys(keyList);
        setUsers(userList);
        if (policy) {
          setDlp(policy);
          setDlpPatternsText((policy.customPatterns || []).join("\n"));
        }
      } else {
        setKeys([]);
        setUsers([]);
        setDlp(await api.dlpPolicy().catch(() => null));
      }
    } catch (e) {
      setError(e instanceof Error ? e.message : "无法获取当前身份信息");
    }
  }, []);

  async function saveDlpPolicy() {
    if (!dlp) return;
    setBusy(true);
    setError("");
    try {
      const customPatterns = dlpPatternsText.split("\n").map((line) => line.trim()).filter(Boolean);
      const saved = await api.updateDlpPolicy({
        mode: dlp.mode,
        detectSecrets: dlp.detectSecrets,
        detectPii: dlp.detectPii,
        customPatterns,
      });
      setDlp(saved);
      setDlpPatternsText((saved.customPatterns || []).join("\n"));
      setNotice("DLP 内容安全策略已保存");
    } catch (e) {
      setError(e instanceof Error ? e.message : "保存 DLP 策略失败");
    } finally {
      setBusy(false);
    }
  }

  useEffect(() => {
    void load();
  }, [load]);

  async function saveToken() {
    setAuthToken(tokenInput);
    setNotice(tokenInput.trim() ? "已保存浏览器访问凭据" : "已清除访问凭据");
    await load();
  }

  async function createKey() {
    if (!newUserId.trim()) return;
    setBusy(true);
    setError("");
    setCreatedKey("");
    try {
      const roles = newRoles.split(",").map((r) => r.trim()).filter(Boolean);
      const res = await api.createApiKey(newUserId.trim(), roles.length ? roles : ["user"]);
      setCreatedKey(res.apiKey);
      setNewUserId("");
      setNotice("已创建新的 API Key，请立即复制保存，关闭后无法再次查看明文。");
      await load();
    } catch (e) {
      setError(e instanceof Error ? e.message : "创建 API Key 失败");
    } finally {
      setBusy(false);
    }
  }

  async function revoke(keyHash: string) {
    setBusy(true);
    setError("");
    try {
      await api.revokeApiKey(keyHash);
      setNotice("已吊销该 API Key");
      await load();
    } catch (e) {
      setError(e instanceof Error ? e.message : "吊销失败");
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="h-full overflow-y-auto">
      <div className="mx-auto max-w-5xl px-5 py-7 sm:px-8">
        <PageHeader
          title="安全与密钥"
          actions={
            <Button variant="outline" size="sm" onClick={() => void load()}>
              <RefreshCw className="size-4" />刷新
            </Button>
          }
        />
        {notice ? (
          <div className="mb-4 rounded-md border border-emerald-200 bg-emerald-50 px-4 py-3 text-sm text-emerald-800">{notice}</div>
        ) : null}
        {error ? (
          <div role="alert" className="mb-4 rounded-md border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-700">{error}</div>
        ) : null}

        <section className="mb-6 rounded-lg border bg-card p-5">
          <div className="flex items-center gap-2 font-medium">
            <ShieldCheck className="size-4 text-muted-foreground" />
            当前身份
          </div>
          <div className="mt-3 flex flex-wrap items-center gap-3 text-sm">
            <span>用户：<strong className="font-mono">{me?.userId || "—"}</strong></span>
            <span>租户：<strong className="font-mono">{me?.tenantId || "—"}</strong></span>
            <span className="flex items-center gap-1">
              角色：
              {me?.roles?.length ? me.roles.map((role) => (
                <Badge key={role} variant="secondary">{role}</Badge>
              )) : <span className="text-muted-foreground">无</span>}
            </span>
          </div>
          <div className="mt-4 grid gap-3 sm:grid-cols-[1fr_auto_auto] sm:items-end">
            <div className="space-y-1">
              <Label htmlFor="browser-token">浏览器访问凭据（API Key 或 OIDC JWT）</Label>
              <Input
                id="browser-token"
                type="password"
                placeholder="输入 Bearer Token 或 API Key"
                value={tokenInput}
                onChange={(e) => setTokenInput(e.target.value)}
              />
            </div>
            <Button onClick={() => void saveToken()}>保存并验证</Button>
            <Button
              variant="outline"
              onClick={() => {
                setTokenInput("");
                clearAuthToken();
                void load();
              }}
            >
              清除
            </Button>
          </div>
        </section>

        {isAdmin ? (
          <section className="space-y-6">
          <div className="rounded-lg border bg-card p-5">
            <div className="flex items-center gap-2 font-medium">
              <KeyRound className="size-4 text-muted-foreground" />
              租户 API Key 与多级角色管理
            </div>
            <p className="mt-1 text-xs text-muted-foreground">签发后的密钥仅以 SHA-256 哈希存储，明文仅在创建时展示一次。支持角色：user / workspace_admin / auditor / tenant_admin / admin / super_admin。</p>

            {createdKey ? (
              <div className="mt-4 flex flex-wrap items-center gap-2 rounded-md border border-amber-300 bg-amber-50 p-3 text-sm">
                <code className="flex-1 break-all font-mono text-xs">{createdKey}</code>
                <Button
                  size="sm"
                  variant="outline"
                  onClick={() => {
                    void navigator.clipboard.writeText(createdKey);
                    setNotice("已复制到剪贴板");
                  }}
                >
                  <Copy className="size-3.5" />复制
                </Button>
              </div>
            ) : null}

            <form
              className="mt-4 grid gap-3 sm:grid-cols-[1fr_1fr_auto] sm:items-end"
              onSubmit={(e) => {
                e.preventDefault();
                void createKey();
              }}
            >
              <div className="space-y-1">
                <Label htmlFor="new-key-user">用户 ID</Label>
                <Input
                  id="new-key-user"
                  placeholder="例如 alice"
                  value={newUserId}
                  onChange={(e) => setNewUserId(e.target.value)}
                />
              </div>
              <div className="space-y-1">
                <Label htmlFor="new-key-roles">角色（逗号分隔）</Label>
                <Input
                  id="new-key-roles"
                  placeholder="user 或 admin,user"
                  value={newRoles}
                  onChange={(e) => setNewRoles(e.target.value)}
                />
                <div className="flex flex-wrap gap-1 pt-1">
                  {["user", "workspace_admin", "auditor", "tenant_admin", "admin"].map((preset) => (
                    <button
                      key={preset}
                      type="button"
                      className="rounded border px-1.5 py-0.5 text-[11px] text-muted-foreground hover:bg-muted"
                      onClick={() => setNewRoles(preset)}
                    >
                      {preset}
                    </button>
                  ))}
                </div>
              </div>
              <Button type="submit" disabled={busy || !newUserId.trim()}>
                <Plus className="size-4" />签发密钥
              </Button>
            </form>

            <div className="mt-5 overflow-x-auto rounded-md border">
              <table className="w-full min-w-[600px] text-left text-sm">
                <thead className="border-b bg-muted/40 text-xs text-muted-foreground">
                  <tr>
                    <th className="px-4 py-2.5 font-medium">哈希前缀</th>
                    <th className="px-4 py-2.5 font-medium">用户</th>
                    <th className="px-4 py-2.5 font-medium">角色</th>
                    <th className="px-4 py-2.5 font-medium">状态</th>
                    <th className="px-4 py-2.5 font-medium">创建时间</th>
                    <th className="px-4 py-2.5 font-medium text-right">操作</th>
                  </tr>
                </thead>
                <tbody className="divide-y">
                  {keys.map((item) => (
                    <tr key={item.keyHash}>
                      <td className="px-4 py-2.5 font-mono text-xs">{item.keyPreview}</td>
                      <td className="px-4 py-2.5 text-xs">{item.userId}</td>
                      <td className="px-4 py-2.5 text-xs">{item.roles.join(", ")}</td>
                      <td className="px-4 py-2.5">
                        <Badge variant={item.enabled ? "secondary" : "outline"}>
                          {item.enabled ? "有效" : "已吊销"}
                        </Badge>
                      </td>
                      <td className="px-4 py-2.5 text-xs text-muted-foreground">{dateTime(item.createdAt)}</td>
                      <td className="px-4 py-2.5 text-right">
                        {item.enabled ? (
                          <Button size="sm" variant="ghost" disabled={busy} onClick={() => void revoke(item.keyHash)}>
                            <Trash2 className="size-3.5" />吊销
                          </Button>
                        ) : null}
                      </td>
                    </tr>
                  ))}
                  {keys.length === 0 ? (
                    <tr>
                      <td colSpan={6} className="px-4 py-8 text-center text-muted-foreground">暂无已签发的 API Key</td>
                    </tr>
                  ) : null}
                </tbody>
              </table>
            </div>
          </div>

          {dlp ? (
            <div className="rounded-lg border bg-card p-5">
              <div className="font-medium">DLP 数据防泄露策略</div>
              <p className="mt-1 text-xs text-muted-foreground">在消息发往外部模型前及工具输出回传前检测密钥、身份证、手机号、邮箱与自定义正则。</p>
              <div className="mt-4 grid gap-4 sm:grid-cols-3">
                <label className="block space-y-1 text-sm">
                  <span className="text-muted-foreground">处置模式</span>
                  <select
                    value={dlp.mode}
                    onChange={(e) => setDlp({ ...dlp, mode: e.target.value as DlpPolicy["mode"] })}
                    className="h-9 w-full rounded-md border bg-background px-3 text-sm"
                  >
                    <option value="OFF">关闭（OFF）</option>
                    <option value="REDACT">自动脱敏（REDACT）</option>
                    <option value="BLOCK">直接拦截（BLOCK）</option>
                  </select>
                </label>
                <label className="flex items-center gap-2 pt-6 text-sm">
                  <input
                    type="checkbox"
                    checked={dlp.detectSecrets}
                    onChange={(e) => setDlp({ ...dlp, detectSecrets: e.target.checked })}
                  />
                  检测密钥（API Key / AWS Key / 私钥）
                </label>
                <label className="flex items-center gap-2 pt-6 text-sm">
                  <input
                    type="checkbox"
                    checked={dlp.detectPii}
                    onChange={(e) => setDlp({ ...dlp, detectPii: e.target.checked })}
                  />
                  检测个人信息（身份证 / 手机 / 邮箱 / 银行卡）
                </label>
              </div>
              <div className="mt-4 space-y-1">
                <Label htmlFor="dlp-custom-patterns">自定义敏感正则（每行一条）</Label>
                <textarea
                  id="dlp-custom-patterns"
                  rows={3}
                  value={dlpPatternsText}
                  onChange={(e) => setDlpPatternsText(e.target.value)}
                  placeholder="例如：CONFIDENTIAL-[0-9]{6}"
                  className="w-full rounded-md border bg-background px-3 py-2 font-mono text-xs outline-none focus:ring-2 focus:ring-ring/30"
                />
              </div>
              <div className="mt-4">
                <Button size="sm" disabled={busy} onClick={() => void saveDlpPolicy()}>保存 DLP 策略</Button>
              </div>
            </div>
          ) : null}

          <div className="rounded-lg border bg-card p-5">
            <div className="font-medium">租户成员目录（{users.length}）</div>
            <p className="mt-1 text-xs text-muted-foreground">基于当前租户已签发 API Key 汇总的成员与角色。</p>
            <div className="mt-3 flex flex-wrap gap-2">
              {users.map((u) => (
                <div key={u.userId} className="flex items-center gap-1.5 rounded-md border bg-muted/30 px-2.5 py-1 text-xs">
                  <span className="font-mono font-medium">{u.userId}</span>
                  <span className="text-muted-foreground">({u.roles.join(", ") || "user"})</span>
                </div>
              ))}
              {users.length === 0 ? <span className="text-xs text-muted-foreground">暂无成员记录</span> : null}
            </div>
          </div>
          </section>
        ) : null}
      </div>
    </div>
  );
}
