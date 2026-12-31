import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';

const VERSION = 1;
export const DEFAULT_FALLBACK_TIMEOUT_SECONDS = 30;
export const MIN_FALLBACK_TIMEOUT_SECONDS = 0;
export const MAX_FALLBACK_TIMEOUT_SECONDS = 3600;
const MAX_PENDING_TIMERS = 200;
const MAX_DELIVERED_IDS = 500;
const REQUEST_TIMEOUT_MS = 10_000;
const MAX_URL_LENGTH = 1024;
const MAX_SECRET_LENGTH = 256;

const DEFAULT_CONFIG = {
  version: VERSION,
  fallbackTimeoutSeconds: DEFAULT_FALLBACK_TIMEOUT_SECONDS,
  notifyOnNeedsInput: true,
  notifyOnFinished: true,
  wecom: { enabled: false, webhookUrl: '' },
  dingtalk: { enabled: false, webhookUrl: '', secret: '' },
};

function isLoopbackHost(hostname) {
  const host = String(hostname || '').toLowerCase();
  return host === 'localhost' || host === '127.0.0.1' || host === '::1' || host === '[::1]';
}

export function validateWebhookUrl(raw) {
  if (typeof raw !== 'string') return { ok: false, error: 'Webhook 地址必须是字符串' };
  const trimmed = raw.trim();
  if (!trimmed) return { ok: true, value: '', insecureHttp: false };
  if (trimmed.length > MAX_URL_LENGTH) return { ok: false, error: 'Webhook 地址过长' };
  if (/[\s\p{C}]/u.test(trimmed)) return { ok: false, error: 'Webhook 地址不能包含空白或控制字符' };
  let parsed;
  try {
    parsed = new URL(trimmed);
  } catch {
    return { ok: false, error: 'Webhook 地址格式无效' };
  }
  if (parsed.protocol !== 'https:' && parsed.protocol !== 'http:') {
    return { ok: false, error: 'Webhook 地址仅支持 http:// 或 https://' };
  }
  if (parsed.username || parsed.password) {
    return { ok: false, error: 'Webhook 地址不能包含用户名或口令' };
  }
  return {
    ok: true,
    value: parsed.toString(),
    insecureHttp: parsed.protocol === 'http:' && !isLoopbackHost(parsed.hostname),
  };
}

export function maskWebhookUrl(raw) {
  if (!raw) return '';
  try {
    const parsed = new URL(raw);
    const tailSource = parsed.searchParams.get('key')
      || parsed.searchParams.get('access_token')
      || parsed.pathname.split('/').filter(Boolean).pop()
      || '';
    const tail = tailSource.length > 4 ? tailSource.slice(-4) : tailSource;
    return tail ? `${parsed.protocol}//${parsed.host}/...${tail}` : `${parsed.protocol}//${parsed.host}/...`;
  } catch {
    return '已配置';
  }
}

export function maskSecret(raw) {
  const value = String(raw || '').trim();
  if (!value) return '';
  if (value.length <= 4) return '****';
  return `****${value.slice(-4)}`;
}

export function signDingTalkUrl(rawUrl, secret, timestampMs = Date.now()) {
  const url = new URL(rawUrl);
  const trimmedSecret = String(secret || '').trim();
  if (!trimmedSecret) return url.toString();
  const timestamp = String(timestampMs);
  const sign = crypto
    .createHmac('sha256', trimmedSecret)
    .update(`${timestamp}\n${trimmedSecret}`, 'utf8')
    .digest('base64');
  url.searchParams.set('timestamp', timestamp);
  url.searchParams.set('sign', sign);
  return url.toString();
}

function outcomeTitle(outcome) {
  switch (outcome) {
    case 'completed': return '任务已完成';
    case 'error': return '任务失败';
    case 'max_tokens': return '任务达到上限';
    case 'blocked': return '任务被阻止';
    case 'interrupted': return '任务已中断';
    default: return '任务已结束';
  }
}

function pendingDetail(pendingKinds) {
  if (!Array.isArray(pendingKinds) || pendingKinds.length === 0) return '';
  const labels = { approval: '审批', question: '回答', other: '处理' };
  return pendingKinds.map((kind) => labels[kind]).filter(Boolean).join(' / ');
}

function safeMarkdownLine(value, maxLen = 320) {
  return String(value ?? '')
    .replace(/\r?\n/g, '\n> ')
    .trim()
    .slice(0, maxLen);
}

export function formatBotMessage(event, { fallbackTimeoutSeconds = 0, test = false } = {}) {
  if (test) {
    const title = 'DSH 远程网关 · 机器人测试';
    const content = [
      `### ${title}`,
      '',
      '这是一条测试消息。当 Android App 未连接且超过设定时间后，任务提醒会推送到这里。',
      `> 当前未连接超时：**${fallbackTimeoutSeconds} 秒**`,
    ].join('\n');
    return { title, content };
  }

  const isNeedsInput = event.kind === 'needs_input';
  const title = isNeedsInput
    ? `DSH 等待你处理${pendingDetail(event.pendingKinds) ? `（${pendingDetail(event.pendingKinds)}）` : ''}`
    : `DSH ${outcomeTitle(event.outcome)}`;
  const sessionTitle = safeMarkdownLine(event.sessionTitle || event.sessionId || '未命名会话', 200);
  const lines = [
    `### ${title}`,
    '',
    `- **会话**：${sessionTitle}`,
  ];
  if (event.workspace) lines.push(`- **工作区**：${safeMarkdownLine(event.workspace, 200)}`);
  if (event.summary) lines.push(`- **状态**：${safeMarkdownLine(event.summary, 300)}`);
  if (event.lastReply) {
    lines.push('');
    lines.push(`> ${safeMarkdownLine(event.lastReply, 320)}`);
  }
  lines.push('');
  lines.push(fallbackTimeoutSeconds > 0
    ? `_${fallbackTimeoutSeconds} 秒内未检测到 App 在线，已转交机器人提醒_`
    : '_当前无 App 在线，已转交机器人提醒_');
  return { title, content: lines.join('\n') };
}

function cloneDefaultConfig() {
  return {
    version: VERSION,
    fallbackTimeoutSeconds: DEFAULT_CONFIG.fallbackTimeoutSeconds,
    notifyOnNeedsInput: DEFAULT_CONFIG.notifyOnNeedsInput,
    notifyOnFinished: DEFAULT_CONFIG.notifyOnFinished,
    wecom: { ...DEFAULT_CONFIG.wecom },
    dingtalk: { ...DEFAULT_CONFIG.dingtalk },
  };
}

function parseStoredConfig(raw) {
  const cfg = cloneDefaultConfig();
  if (!raw || typeof raw !== 'object') return cfg;
  const timeout = Number(raw.fallbackTimeoutSeconds);
  if (Number.isInteger(timeout) && timeout >= MIN_FALLBACK_TIMEOUT_SECONDS && timeout <= MAX_FALLBACK_TIMEOUT_SECONDS) {
    cfg.fallbackTimeoutSeconds = timeout;
  }
  if (typeof raw.notifyOnNeedsInput === 'boolean') cfg.notifyOnNeedsInput = raw.notifyOnNeedsInput;
  if (typeof raw.notifyOnFinished === 'boolean') cfg.notifyOnFinished = raw.notifyOnFinished;
  if (raw.wecom && typeof raw.wecom === 'object') {
    const urlCheck = validateWebhookUrl(raw.wecom.webhookUrl || '');
    cfg.wecom.webhookUrl = urlCheck.ok ? urlCheck.value : '';
    cfg.wecom.enabled = Boolean(raw.wecom.enabled) && Boolean(cfg.wecom.webhookUrl);
  }
  if (raw.dingtalk && typeof raw.dingtalk === 'object') {
    const urlCheck = validateWebhookUrl(raw.dingtalk.webhookUrl || '');
    cfg.dingtalk.webhookUrl = urlCheck.ok ? urlCheck.value : '';
    cfg.dingtalk.secret = typeof raw.dingtalk.secret === 'string' ? raw.dingtalk.secret.trim().slice(0, MAX_SECRET_LENGTH) : '';
    cfg.dingtalk.enabled = Boolean(raw.dingtalk.enabled) && Boolean(cfg.dingtalk.webhookUrl);
  }
  return cfg;
}

async function postWebhookJson(fetchImpl, url, payload) {
  const startedAt = Date.now();
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), REQUEST_TIMEOUT_MS);
  timer.unref?.();
  try {
    const response = await fetchImpl(url, {
      method: 'POST',
      headers: { 'content-type': 'application/json; charset=utf-8' },
      body: JSON.stringify(payload),
      signal: controller.signal,
    });
    const text = await response.text().catch(() => '');
    let body = null;
    try { body = text ? JSON.parse(text) : null; } catch { body = null; }
    const latencyMs = Date.now() - startedAt;
    if (!response.ok) {
      return {
        ok: false,
        status: response.status,
        error: body?.errmsg || text.slice(0, 160) || `HTTP ${response.status}`,
        latencyMs,
      };
    }
    if (body && typeof body === 'object' && typeof body.errcode === 'number' && body.errcode !== 0) {
      return {
        ok: false,
        status: response.status,
        error: `errcode=${body.errcode}${body.errmsg ? ` ${String(body.errmsg).slice(0, 120)}` : ''}`,
        latencyMs,
      };
    }
    return { ok: true, status: response.status, error: '', latencyMs };
  } catch (error) {
    return {
      ok: false,
      status: 0,
      error: error?.name === 'AbortError' ? '请求超时' : String((error && error.message) || error).slice(0, 160),
      latencyMs: Date.now() - startedAt,
    };
  } finally {
    clearTimeout(timer);
  }
}

export class BotNotifier {
  constructor({
    file,
    hasConnectedClient = () => false,
    fetchImpl = fetch,
    now = () => Date.now(),
    logger = console,
    onDelivery = null,
  }) {
    this.file = file;
    this.hasConnectedClient = hasConnectedClient;
    this.fetchImpl = fetchImpl;
    this.now = now;
    this.logger = logger;
    this.onDelivery = onDelivery;
    this.config = this.load();
    this.pending = new Map();
    this.delivered = new Set();
    this.lastResult = null;
  }

  load() {
    try {
      const parsed = JSON.parse(fs.readFileSync(this.file, 'utf8'));
      return parseStoredConfig(parsed);
    } catch (error) {
      if (error && error.code !== 'ENOENT') {
        this.logger.warn?.('[gw-bots] notify-bots.json unreadable, starting with defaults:', error.message);
      }
      return cloneDefaultConfig();
    }
  }

  persist() {
    fs.mkdirSync(path.dirname(this.file), { recursive: true });
    const temp = `${this.file}.tmp-${process.pid}-${this.now()}`;
    fs.writeFileSync(temp, JSON.stringify(this.config, null, 2) + '\n', { mode: 0o600 });
    try {
      fs.renameSync(temp, this.file);
    } catch (error) {
      try { fs.unlinkSync(temp); } catch {}
      throw error;
    }
    try { fs.chmodSync(this.file, 0o600); } catch {}
  }

  hasEnabledChannel() {
    return (this.config.wecom.enabled && Boolean(this.config.wecom.webhookUrl))
      || (this.config.dingtalk.enabled && Boolean(this.config.dingtalk.webhookUrl));
  }

  shouldNotifyEvent(event) {
    if (!event || typeof event !== 'object') return false;
    if (event.kind === 'needs_input') return this.config.notifyOnNeedsInput;
    if (event.kind === 'session_finished') return this.config.notifyOnFinished;
    return false;
  }

  publicConfig() {
    const wecomCheck = validateWebhookUrl(this.config.wecom.webhookUrl);
    const dingtalkCheck = validateWebhookUrl(this.config.dingtalk.webhookUrl);
    return {
      fallbackTimeoutSeconds: this.config.fallbackTimeoutSeconds,
      notifyOnNeedsInput: this.config.notifyOnNeedsInput,
      notifyOnFinished: this.config.notifyOnFinished,
      wecom: {
        enabled: this.config.wecom.enabled,
        configured: Boolean(this.config.wecom.webhookUrl),
        webhookPreview: maskWebhookUrl(this.config.wecom.webhookUrl),
        insecureHttp: Boolean(this.config.wecom.webhookUrl && wecomCheck.ok && wecomCheck.insecureHttp),
      },
      dingtalk: {
        enabled: this.config.dingtalk.enabled,
        configured: Boolean(this.config.dingtalk.webhookUrl),
        webhookPreview: maskWebhookUrl(this.config.dingtalk.webhookUrl),
        hasSecret: Boolean(this.config.dingtalk.secret),
        secretPreview: maskSecret(this.config.dingtalk.secret),
        insecureHttp: Boolean(this.config.dingtalk.webhookUrl && dingtalkCheck.ok && dingtalkCheck.insecureHttp),
      },
      pendingCount: this.pending.size,
      lastResult: this.lastResult,
    };
  }

  updateConfig(input) {
    if (!input || typeof input !== 'object') {
      return { ok: false, error: '配置内容无效' };
    }
    const next = {
      version: VERSION,
      fallbackTimeoutSeconds: this.config.fallbackTimeoutSeconds,
      notifyOnNeedsInput: this.config.notifyOnNeedsInput,
      notifyOnFinished: this.config.notifyOnFinished,
      wecom: { ...this.config.wecom },
      dingtalk: { ...this.config.dingtalk },
    };
    const changes = [];

    if (input.fallbackTimeoutSeconds !== undefined) {
      const timeout = Number(input.fallbackTimeoutSeconds);
      if (!Number.isInteger(timeout) || timeout < MIN_FALLBACK_TIMEOUT_SECONDS || timeout > MAX_FALLBACK_TIMEOUT_SECONDS) {
        return { ok: false, error: `fallbackTimeoutSeconds 需为 ${MIN_FALLBACK_TIMEOUT_SECONDS}-${MAX_FALLBACK_TIMEOUT_SECONDS} 的整数（秒）` };
      }
      next.fallbackTimeoutSeconds = timeout;
      changes.push(`fallbackTimeoutSeconds=${timeout}`);
    }
    if (input.notifyOnNeedsInput !== undefined) {
      if (typeof input.notifyOnNeedsInput !== 'boolean') return { ok: false, error: 'notifyOnNeedsInput 需为布尔值' };
      next.notifyOnNeedsInput = input.notifyOnNeedsInput;
      changes.push(`notifyOnNeedsInput=${next.notifyOnNeedsInput}`);
    }
    if (input.notifyOnFinished !== undefined) {
      if (typeof input.notifyOnFinished !== 'boolean') return { ok: false, error: 'notifyOnFinished 需为布尔值' };
      next.notifyOnFinished = input.notifyOnFinished;
      changes.push(`notifyOnFinished=${next.notifyOnFinished}`);
    }

    if (input.wecom !== undefined) {
      if (!input.wecom || typeof input.wecom !== 'object') return { ok: false, error: 'wecom 配置格式无效' };
      if (input.wecom.webhookUrl !== undefined) {
        const checked = validateWebhookUrl(input.wecom.webhookUrl);
        if (!checked.ok) return { ok: false, error: `企业微信：${checked.error}` };
        next.wecom.webhookUrl = checked.value;
        changes.push(checked.value ? 'wecom.webhookUrl=updated' : 'wecom.webhookUrl=cleared');
      }
      if (input.wecom.enabled !== undefined) {
        if (typeof input.wecom.enabled !== 'boolean') return { ok: false, error: 'wecom.enabled 需为布尔值' };
        next.wecom.enabled = input.wecom.enabled;
        changes.push(`wecom.enabled=${next.wecom.enabled}`);
      }
      if (!next.wecom.webhookUrl && input.wecom.enabled === true) {
        return { ok: false, error: '启用企业微信机器人前请先填写 Webhook 地址' };
      }
      if (!next.wecom.webhookUrl) next.wecom.enabled = false;
    }

    if (input.dingtalk !== undefined) {
      if (!input.dingtalk || typeof input.dingtalk !== 'object') return { ok: false, error: 'dingtalk 配置格式无效' };
      if (input.dingtalk.webhookUrl !== undefined) {
        const checked = validateWebhookUrl(input.dingtalk.webhookUrl);
        if (!checked.ok) return { ok: false, error: `钉钉：${checked.error}` };
        next.dingtalk.webhookUrl = checked.value;
        changes.push(checked.value ? 'dingtalk.webhookUrl=updated' : 'dingtalk.webhookUrl=cleared');
      }
      if (input.dingtalk.secret !== undefined) {
        if (typeof input.dingtalk.secret !== 'string') return { ok: false, error: '钉钉加签密钥必须是字符串' };
        const trimmed = input.dingtalk.secret.trim();
        if (trimmed.length > MAX_SECRET_LENGTH) return { ok: false, error: '钉钉加签密钥过长' };
        next.dingtalk.secret = trimmed;
        changes.push(trimmed ? 'dingtalk.secret=updated' : 'dingtalk.secret=cleared');
      }
      if (input.dingtalk.enabled !== undefined) {
        if (typeof input.dingtalk.enabled !== 'boolean') return { ok: false, error: 'dingtalk.enabled 需为布尔值' };
        next.dingtalk.enabled = input.dingtalk.enabled;
        changes.push(`dingtalk.enabled=${next.dingtalk.enabled}`);
      }
      if (!next.dingtalk.webhookUrl && input.dingtalk.enabled === true) {
        return { ok: false, error: '启用钉钉机器人前请先填写 Webhook 地址' };
      }
      if (!next.dingtalk.webhookUrl) next.dingtalk.enabled = false;
    }

    this.config = next;
    this.persist();
    if (!this.hasEnabledChannel()) this.cancelAllPending();
    return { ok: true, config: this.publicConfig(), changes };
  }

  cancelAllPending() {
    const count = this.pending.size;
    for (const entry of this.pending.values()) clearTimeout(entry.timer);
    this.pending.clear();
    return count;
  }

  onClientConnected() {
    return this.cancelAllPending();
  }

  scheduleEvents(events) {
    if (!Array.isArray(events) || events.length === 0) return 0;
    if (!this.hasEnabledChannel()) return 0;
    if (this.hasConnectedClient()) return 0;
    let scheduled = 0;
    for (const event of events) {
      if (!this.shouldNotifyEvent(event)) continue;
      const eventId = String(event.eventId || '');
      if (!eventId || this.delivered.has(eventId) || this.pending.has(eventId)) continue;
      const delayMs = this.config.fallbackTimeoutSeconds * 1000;
      if (delayMs <= 0) {
        scheduled += 1;
        void this.dispatchEvent(event);
        continue;
      }
      while (this.pending.size >= MAX_PENDING_TIMERS) {
        const oldestKey = this.pending.keys().next().value;
        const oldest = this.pending.get(oldestKey);
        if (oldest) clearTimeout(oldest.timer);
        this.pending.delete(oldestKey);
      }
      const timer = setTimeout(() => {
        this.pending.delete(eventId);
        if (!this.hasEnabledChannel() || !this.shouldNotifyEvent(event)) return;
        if (this.hasConnectedClient()) return;
        void this.dispatchEvent(event);
      }, delayMs);
      timer.unref?.();
      this.pending.set(eventId, { event, timer, dueAt: this.now() + delayMs });
      scheduled += 1;
    }
    return scheduled;
  }

  async dispatchToChannels(message, channels, reason, eventId = null) {
    const tasks = [];
    if (channels.includes('wecom')) {
      const url = this.config.wecom.webhookUrl;
      tasks.push(
        postWebhookJson(this.fetchImpl, url, {
          msgtype: 'markdown',
          markdown: { content: message.content },
        }).then((result) => ({ channel: 'wecom', ...result })),
      );
    }
    if (channels.includes('dingtalk')) {
      const signedUrl = signDingTalkUrl(this.config.dingtalk.webhookUrl, this.config.dingtalk.secret, this.now());
      tasks.push(
        postWebhookJson(this.fetchImpl, signedUrl, {
          msgtype: 'markdown',
          markdown: { title: message.title, text: message.content },
        }).then((result) => ({ channel: 'dingtalk', ...result })),
      );
    }
    const settled = await Promise.all(tasks);
    const summary = {
      at: new Date(this.now()).toISOString(),
      reason,
      eventId,
      results: settled,
    };
    this.lastResult = summary;
    if (typeof this.onDelivery === 'function') {
      try { this.onDelivery(summary); } catch {}
    }
    return summary;
  }

  async dispatchEvent(event) {
    const channels = [];
    if (this.config.wecom.enabled && this.config.wecom.webhookUrl) channels.push('wecom');
    if (this.config.dingtalk.enabled && this.config.dingtalk.webhookUrl) channels.push('dingtalk');
    if (channels.length === 0) return null;
    const eventId = String(event.eventId || '');
    if (eventId) {
      this.delivered.add(eventId);
      while (this.delivered.size > MAX_DELIVERED_IDS) {
        this.delivered.delete(this.delivered.values().next().value);
      }
    }
    const message = formatBotMessage(event, { fallbackTimeoutSeconds: this.config.fallbackTimeoutSeconds });
    return this.dispatchToChannels(message, channels, 'fallback', eventId || null);
  }

  async testSend(target = 'all') {
    const channels = [];
    const wantWecom = target === 'all' || target === 'wecom';
    const wantDingtalk = target === 'all' || target === 'dingtalk';
    if (wantWecom && this.config.wecom.webhookUrl) channels.push('wecom');
    if (wantDingtalk && this.config.dingtalk.webhookUrl) channels.push('dingtalk');
    if (channels.length === 0) {
      return { ok: false, error: target === 'wecom' ? '请先配置企业微信 Webhook 地址' : target === 'dingtalk' ? '请先配置钉钉 Webhook 地址' : '请先配置至少一个机器人 Webhook 地址' };
    }
    const message = formatBotMessage(null, { fallbackTimeoutSeconds: this.config.fallbackTimeoutSeconds, test: true });
    const summary = await this.dispatchToChannels(message, channels, 'test', null);
    return {
      ok: summary.results.every((item) => item.ok),
      results: summary.results,
      config: this.publicConfig(),
    };
  }

  pendingCount() {
    return this.pending.size;
  }

  dispose() {
    this.cancelAllPending();
  }
}
