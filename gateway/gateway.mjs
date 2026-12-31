// DSH 独立网关: 监听 GW_PORT(默认 3081), 反代 DSH 本体(默认 127.0.0.1:3080).
// 安全模型 (统一门禁, 没有任何按来源 IP 的信任):
// 1. 除登录页/配对/二维码/最小状态外, 任何来源(本机回环、局域网、组网、隧道、公网)
//    都必须持有有效凭证: 网页会话 (gw_session) / 设备凭证 (gw_device) / 内部管理密钥 (x-gw-admin, 仅回环)
// 2. 一次性配对令牌 (默认 90 秒, 单次, 防重放) 是唯一可免输口令的凭证, 只能由已登录所有者签发
// 3. 持久化凭证与密钥: .gw_admin(内部管理密钥) / .gw_password(scrypt) / sessions.json(仅哈希) /
//    devices.json(仅哈希 + 到期时间); 全部 0600 + tmp/rename 原子写
// 4. 设备凭证服务端到期校验, 支持单台撤销与全部撤销; 改口令可同时撤销全部设备
// 5. 登录失败限流与指数退避（5次失败后锁定）
// 6. 结构化访问审计日志与自动轮转 (~/.dsh/gateway/access.log)
// 7. DSH 3080 端口暴露主动检测与防穿透警示
// 8. CORS 严格白名单收敛 (回环 + remotes.json 精确 origin)
// 9. 客户端 IP 仅用于展示/审计, 不参与任何鉴权判定; 只从可信代理读取转发头, 缺失即视为未知
// 10. 不再把 DSH launch token 拼进跳转 URL, 一律依赖代签 Cookie
import http from 'node:http';
import net from 'node:net';
import crypto from 'node:crypto';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { execFile } from 'node:child_process';
import { promisify } from 'node:util';
import { NotificationStore } from './notify-store.mjs';
import { BotNotifier } from './notify-bots.mjs';

const PORT = parseInt(process.env.GW_PORT || '3081', 10);
const BIND_HOST = process.env.GW_BIND || '0.0.0.0';
const UP_HOST = process.env.GW_UPSTREAM_HOST || '127.0.0.1';
const UP_PORT = parseInt(process.env.GW_UPSTREAM_PORT || '3080', 10);
const SESSION_TTL_MS = (parseInt(process.env.GW_SESSION_TTL_H || '24', 10) || 24) * 3600 * 1000;
const DIR = process.env.GW_DIR || path.join(os.homedir(), '.dsh', 'gateway');
const HASH_FILE = path.join(DIR, '.gw_password');
const PW_FILE = path.join(DIR, '.gw_secret');
const ADMIN_FILE = path.join(DIR, '.gw_admin');
const ID_FILE = path.join(DIR, '.gw_id');
const CONFIG_FILE = path.join(DIR, 'config.json');
const ACCESS_LOG_FILE = path.join(DIR, 'access.log');
const DEVICES_FILE = path.join(DIR, 'devices.json');
const SESSIONS_FILE = path.join(DIR, 'sessions.json');
const REMOTES_FILE = path.join(DIR, 'remotes.json');
const NOTIFICATIONS_FILE = path.join(DIR, 'notifications.json');
const NOTIFY_READS_FILE = path.join(DIR, 'notify-reads.json');
const NOTIFY_TASKS_CACHE_FILE = path.join(DIR, 'notify-tasks-cache.json');
const NOTIFY_BOTS_FILE = path.join(DIR, 'notify-bots.json');
const CRED_FILE = process.env.GW_CRED_FILE || path.join(os.homedir(), '.dsh', '.credentials.yaml');
const COOKIE_NAME = 'gw_session';
const DEVICE_COOKIE_NAME = 'gw_device';
const UP_ORIGIN = `http://${UP_HOST}:${UP_PORT}`;
const DAY_MS = 24 * 3600 * 1000;
const BUILD_ID = String(process.env.GW_BUILD_ID || 'dev').slice(0, 24);
const REQUIRE_HTTPS = ['1', 'true', 'yes', 'on'].includes(String(process.env.GW_REQUIRE_HTTPS || '').trim().toLowerCase());
const ADMIN_HEADER = 'x-gw-admin';
const CSRF_HEADER = 'x-gw-request';
const AUTH_HEADER = 'x-gw-auth';
const NOTIFICATION_STREAM_HEARTBEAT_MS = 15_000;
const NOTIFICATION_STREAM_REVALIDATE_MS = 30_000;
const NOTIFICATION_STREAM_MAX = 32;
const NOTIFICATION_STREAM_MAX_PER_CREDENTIAL = 8;
const NOTIFICATION_STREAM_MAX_BUFFER_BYTES = 256 * 1024;
const DEFAULT_NOTIFICATION_EVENT_LIMIT = 20;
const TASK_STALE_AFTER_MS = 60_000;
const NOTIFICATION_TASK_STATES = new Set(['running', 'needs_input', 'completed', 'failed', 'stopped']);
const NOTIFICATION_TASK_OUTCOMES = new Set(['completed', 'error', 'max_tokens', 'blocked', 'interrupted', 'aborted']);

fs.mkdirSync(DIR, { recursive: true });

const notificationStore = new NotificationStore({ file: NOTIFICATIONS_FILE });
const notificationStreams = new Set();
function connectedNotificationClientCount() {
  let count = 0;
  for (const stream of notificationStreams) {
    if (!stream.closed && stream.authType !== 'admin') count += 1;
  }
  return count;
}
function hasConnectedNotificationClient() {
  return connectedNotificationClientCount() > 0;
}
const botNotifier = new BotNotifier({
  file: NOTIFY_BOTS_FILE,
  hasConnectedClient: hasConnectedNotificationClient,
  onDelivery: (summary) => {
    const note = summary.results
      .map((item) => `${item.channel}:${item.ok ? 'ok' : `fail(${item.error})`}`)
      .join(', ');
    appendAccessLog({
      ip: 'internal',
      method: 'POST',
      path: '/__gw/notify/bots',
      status: summary.results.every((item) => item.ok) ? 'BOT_SENT' : 'BOT_FAIL',
      ua: '',
      note: `${summary.reason}${summary.eventId ? ` ${summary.eventId}` : ''} ${note}`.slice(0, 200),
    });
  },
});
let notificationTasks = [];
let notificationTasksUpdatedAtMs = 0;
let lastNotificationTasksJson = '';
let notificationReads = new Map();
let notificationReadsDirty = false;
loadNotificationReads();
loadNotificationTaskCache();

// 审计日志含来源 IP / 路径, 只允许本用户读取
try {
  if (fs.existsSync(ACCESS_LOG_FILE)) fs.chmodSync(ACCESS_LOG_FILE, 0o600);
} catch {}

// ---- 安全擦除历史明文密码文件 (.gw_secret) ----
function secureShredFile(filePath) {
  try {
    if (fs.existsSync(filePath)) {
      const stat = fs.statSync(filePath);
      const zeros = Buffer.alloc(stat.size);
      fs.writeFileSync(filePath, zeros);
      fs.unlinkSync(filePath);
      console.log(`[gw-security] ✓ securely shredded legacy plaintext secret file: ${filePath}`);
    }
  } catch (e) {
    console.error(`[gw-security] failed to shred ${filePath}:`, e.message);
  }
}

// 启动时立即安全擦除明文密码文件
secureShredFile(PW_FILE);

// ---- 密钥/凭证文件原子写 (0600, tmp + rename) ----
function writeSecretAtomic(filePath, text) {
  const tmp = `${filePath}.tmp-${process.pid}-${Date.now()}`;
  fs.writeFileSync(tmp, text, { mode: 0o600 });
  try {
    fs.renameSync(tmp, filePath);
  } catch (e) {
    try { fs.unlinkSync(tmp); } catch {}
    throw e;
  }
  try { fs.chmodSync(filePath, 0o600); } catch {}
}

function readSecretText(filePath) {
  try {
    return fs.readFileSync(filePath, 'utf8').trim();
  } catch {
    return '';
  }
}

// ---- 网关全局安全配置 (config.json) ----
// lanAuth 已废弃: 保留字段只为兼容旧文件, 不再参与任何鉴权判定。
const DEFAULT_CONFIG = { deviceTtlDays: 365, pairTtlSeconds: 90 };

function loadConfig() {
  const cfg = { ...DEFAULT_CONFIG };
  try {
    const parsed = JSON.parse(fs.readFileSync(CONFIG_FILE, 'utf8'));
    if (parsed && typeof parsed === 'object') {
      const ttl = Number(parsed.deviceTtlDays);
      if (Number.isInteger(ttl) && ttl >= 1 && ttl <= 3650) cfg.deviceTtlDays = ttl;
      const pair = Number(parsed.pairTtlSeconds);
      if (Number.isInteger(pair) && pair >= 30 && pair <= 600) cfg.pairTtlSeconds = pair;
      if (parsed.lanAuth === false) {
        console.warn('\x1b[33m[gw-security] config.lanAuth=false 已废弃并被忽略: 任何来源都必须通过口令或配对令牌校验\x1b[0m');
      }
    }
  } catch {
    /* 没有配置文件时使用默认值 */
  }
  const envTtl = parseInt(process.env.GW_DEVICE_TTL_D || '', 10);
  if (Number.isInteger(envTtl) && envTtl >= 1 && envTtl <= 3650) cfg.deviceTtlDays = envTtl;
  return cfg;
}

function saveConfig(cfg) {
  try {
    writeSecretAtomic(CONFIG_FILE, JSON.stringify(cfg, null, 2) + '\n');
  } catch (e) {
    console.error('[gw] saveConfig error:', e);
  }
}

let gwConfig = loadConfig();

function deviceTtlMs() {
  return gwConfig.deviceTtlDays * DAY_MS;
}

function pairTtlMs() {
  return gwConfig.pairTtlSeconds * 1000;
}

// ---- 内部管理密钥 (.gw_admin): 插件/脚本控制面凭证, 仅回环 peer + 正确头部才生效 ----
function ensureAdminToken() {
  const existing = readSecretText(ADMIN_FILE);
  if (existing) return existing;
  const token = crypto.randomBytes(32).toString('base64url');
  try {
    fs.writeFileSync(ADMIN_FILE, token + '\n', { mode: 0o600, flag: 'wx' });
    console.log(`[gw-security] ✓ internal admin key created: ${ADMIN_FILE} (0600)`);
    return token;
  } catch (e) {
    if (e && e.code === 'EEXIST') return readSecretText(ADMIN_FILE) || null;
    console.error('[gw-security] failed to create internal admin key:', (e && e.message) || e);
    return null;
  }
}

let adminKeyCache = { value: null, mtimeMs: -1 };

/** 读取内部管理密钥 (按 mtime 热重载, 轮换后立刻生效; 缺失即失败关闭). */
function adminKey() {
  try {
    const st = fs.statSync(ADMIN_FILE);
    if (st.mtimeMs !== adminKeyCache.mtimeMs) {
      adminKeyCache = { value: readSecretText(ADMIN_FILE) || null, mtimeMs: st.mtimeMs };
      if (adminKeyCache.value) console.log('[gw-security] internal admin key (re)loaded');
    }
    return adminKeyCache.value;
  } catch {
    adminKeyCache = { value: null, mtimeMs: -1 };
    return null;
  }
}

function safeEqual(a, b) {
  const left = Buffer.from(String(a || ''), 'utf8');
  const right = Buffer.from(String(b || ''), 'utf8');
  return left.length > 0 && left.length === right.length && crypto.timingSafeEqual(left, right);
}

function isLoopbackPeer(req) {
  const ip = String((req.socket && req.socket.remoteAddress) || '').replace(/^::ffff:/, '').trim();
  return ip === '127.0.0.1' || ip === '::1';
}

/** 内部管理密钥只认回环 peer: 即使密钥泄露也无法从公网/局域网使用. */
function isAdminRequest(req) {
  if (!isLoopbackPeer(req)) return false;
  const expected = adminKey();
  if (!expected) return false;
  return safeEqual(req.headers['x-gw-admin'], expected);
}

function rotateAdminKey() {
  const token = crypto.randomBytes(32).toString('base64url');
  writeSecretAtomic(ADMIN_FILE, token + '\n');
  adminKeyCache = { value: token, mtimeMs: -1 };
  console.log('[gw-security] internal admin key rotated');
  return token;
}

ensureAdminToken();

function ensureGatewayId() {
  const existing = readSecretText(ID_FILE);
  if (/^[0-9a-f]{32}$/.test(existing)) return existing;
  const id = crypto.randomBytes(16).toString('hex');
  try {
    fs.writeFileSync(ID_FILE, id + '\n', { mode: 0o600, flag: 'wx' });
    return id;
  } catch (e) {
    if (e && e.code === 'EEXIST') {
      const retry = readSecretText(ID_FILE);
      if (/^[0-9a-f]{32}$/.test(retry)) return retry;
    }
    return crypto.createHash('sha256').update('dsh-gw-id:' + (adminKey() || DIR)).digest('hex').slice(0, 32);
  }
}

const GATEWAY_ID = ensureGatewayId();

// ---- 密码加盐 scrypt 散列与旧 SHA-256 兼容验证 ----
function hashPasswordScrypt(pw) {
  const salt = crypto.randomBytes(16).toString('hex');
  const derived = crypto.scryptSync(pw, salt, 64, { N: 16384, r: 8, p: 1 }).toString('hex');
  return `scrypt$16384$8$1$${salt}$${derived}`;
}

function verifyPassword(pw, stored) {
  if (!stored || typeof stored !== 'string') return false;
  if (stored.startsWith('scrypt$')) {
    const parts = stored.split('$');
    if (parts.length !== 6) return false;
    const [, N, r, p, salt, hash] = parts;
    const derived = crypto.scryptSync(pw, salt, 64, { N: parseInt(N, 10), r: parseInt(r, 10), p: parseInt(p, 10) });
    const expected = Buffer.from(hash, 'hex');
    return expected.length === derived.length && crypto.timingSafeEqual(expected, derived);
  }
  // 兼容旧版纯 SHA-256 (64 hex)
  const h = crypto.createHash('sha256').update(pw, 'utf8').digest('hex');
  const expected = Buffer.from(stored, 'hex');
  const actual = Buffer.from(h, 'hex');
  const match = expected.length === actual.length && crypto.timingSafeEqual(expected, actual);
  if (match) {
    // 验证成功后升级为 scrypt
    try {
      persistPasswordHash(pw);
      console.log('[gw] auto-upgraded legacy SHA-256 hash to scrypt');
    } catch {}
  }
  return match;
}

function loadHash() {
  try {
    const h = fs.readFileSync(HASH_FILE, 'utf8').trim();
    return h ? h : null;
  } catch { return null; }
}

function makeRandomPassword(length = 12) {
  const alphabet = 'ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789';
  const bytes = crypto.randomBytes(length);
  let out = '';
  for (let i = 0; i < bytes.length; i++) out += alphabet[bytes[i] % alphabet.length];
  return out;
}

function persistPasswordHash(pw) {
  const hash = hashPasswordScrypt(pw);
  writeSecretAtomic(HASH_FILE, hash + '\n');
  passwordHash = hash;
  return hash;
}

let passwordHash = loadHash();
if (process.env.GW_PASSWORD) {
  persistPasswordHash(process.env.GW_PASSWORD);
  console.log('[gw] password updated from GW_PASSWORD');
}

if (!passwordHash) {
  const fresh = makeRandomPassword(12);
  passwordHash = persistPasswordHash(fresh);
  console.log(`\x1b[32m[gw] FIRST_START_PASSWORD=${fresh} (请妥善保存此密码，可在本机终端通过 gw.sh password <new> 重置)\x1b[0m`);
}

// ---- 设备凭证管理 (devices.json) ----
// 记录字段: { id, name, tokenHash, createdIp, createdAt, expiresAt, lastActiveAt, lastIp, status, ua, revokedAt?, expiredAt? }
// 服务端强制校验 expiresAt; 缺字段的历史记录按 createdAt + deviceTtlDays 补齐 (迁移前写 .bak)
function loadDevices() {
  let list;
  try {
    const parsed = JSON.parse(fs.readFileSync(DEVICES_FILE, 'utf8'));
    list = Array.isArray(parsed) ? parsed : [];
  } catch (e) {
    if (e && e.code !== 'ENOENT') {
      try { fs.renameSync(DEVICES_FILE, `${DEVICES_FILE}.corrupt-${Date.now()}`); } catch {}
      console.error('[gw-security] devices.json unreadable, started empty:', (e && e.message) || e);
    }
    return [];
  }
  let migrated = 0;
  for (const dev of list) {
    if (!dev || typeof dev !== 'object') continue;
    if (typeof dev.expiresAt !== 'string' || !Number.isFinite(Date.parse(dev.expiresAt))) {
      const created = Date.parse(dev.createdAt);
      const base = Number.isFinite(created) ? created : Date.now();
      dev.expiresAt = new Date(base + deviceTtlMs()).toISOString();
      migrated += 1;
    }
    if (typeof dev.tokenHash !== 'string' || !dev.tokenHash) {
      dev.status = 'revoked';
      dev.revokedAt = dev.revokedAt || new Date().toISOString();
    }
  }
  if (migrated > 0) {
    try {
      if (fs.existsSync(DEVICES_FILE)) fs.copyFileSync(DEVICES_FILE, `${DEVICES_FILE}.bak`);
      saveDevices(list);
      console.log(`[gw-security] devices.json migrated: ${migrated} record(s) got expiresAt (backup: devices.json.bak)`);
    } catch (e) {
      console.error('[gw] devices migration failed:', (e && e.message) || e);
    }
  }
  return list;
}

function saveDevices(list) {
  try {
    writeSecretAtomic(DEVICES_FILE, JSON.stringify(list, null, 2) + '\n');
  } catch (e) {
    console.error('[gw] saveDevices error:', e);
  }
}

function parseDeviceName(ua) {
  if (!ua) return '移动设备';
  let os = '未知设备';
  if (/iPhone/i.test(ua)) os = 'iPhone';
  else if (/iPad/i.test(ua)) os = 'iPad';
  else if (/Macintosh|Mac OS X/i.test(ua)) os = 'Mac';
  else if (/Android/i.test(ua)) os = 'Android';
  else if (/Windows/i.test(ua)) os = 'Windows';
  else if (/Linux/i.test(ua)) os = 'Linux';

  let browser = '';
  if (/MicroMessenger/i.test(ua)) browser = '微信';
  else if (/Chrome/i.test(ua) && !/Edg/i.test(ua)) browser = 'Chrome';
  else if (/Safari/i.test(ua) && !/Chrome/i.test(ua)) browser = 'Safari';
  else if (/Firefox/i.test(ua)) browser = 'Firefox';
  else if (/Edg/i.test(ua)) browser = 'Edge';

  return browser ? `${os} · ${browser}` : os;
}

function hashToken(tok) {
  return crypto.createHash('sha256').update(tok, 'utf8').digest('hex');
}

// ---- 一次性配对令牌 (Pairing Token) 管理 ----
// key: pairToken (base64url) -> { createdAt, expiresAt, used }
const pairingTokens = new Map();
const pairingAttempts = new Map();
const MAX_PAIRING_TOKENS = 8;
const MAX_PAIRING_ATTEMPTS = 24;

function expirePairingAttempts(now = Date.now()) {
  for (const attempt of pairingAttempts.values()) {
    if (attempt.status === 'pending' && attempt.expiresAt <= now) attempt.status = 'expired';
  }
}

function createPairingToken() {
  const token = crypto.randomBytes(32).toString('base64url');
  const pairId = 'pair_' + crypto.randomBytes(12).toString('base64url');
  const now = Date.now();
  expirePairingAttempts(now);
  // 一次只保留一个有效入口，重新生成或作废后旧码立刻不能再用。
  for (const [existingToken, existing] of pairingTokens) {
    pairingTokens.delete(existingToken);
    const prior = pairingAttempts.get(existing.pairId);
    if (prior && prior.status === 'pending') prior.status = 'superseded';
  }
  const record = {
    pairId,
    token,
    createdAt: now,
    expiresAt: now + pairTtlMs(),
    used: false,
  };
  pairingTokens.set(token, record);
  pairingAttempts.set(pairId, {
    id: pairId, token, status: 'pending',
    createdAt: now, expiresAt: record.expiresAt, deviceId: null,
  });
  // 未消费令牌上限, 避免长期运行堆积
  while (pairingTokens.size > MAX_PAIRING_TOKENS) {
    const oldest = pairingTokens.keys().next();
    if (oldest.done) break;
    pairingTokens.delete(oldest.value);
  }
  while (pairingAttempts.size > MAX_PAIRING_ATTEMPTS) {
    const oldest = pairingAttempts.keys().next();
    if (oldest.done) break;
    pairingAttempts.delete(oldest.value);
  }
  return record;
}

function consumePairingToken(token) {
  if (!token || typeof token !== 'string') return null;
  const record = pairingTokens.get(token);
  if (!record) return null;
  const now = Date.now();
  if (record.used || record.expiresAt <= now) {
    pairingTokens.delete(token);
    const attempt = pairingAttempts.get(record.pairId);
    if (attempt && attempt.status === 'pending') attempt.status = 'expired';
    return null;
  }
  // 消费即标记作废
  record.used = true;
  pairingTokens.delete(token);
  const attempt = pairingAttempts.get(record.pairId);
  if (attempt) attempt.status = 'consumed';
  return record;
}

function cancelPairingAttempt(pairId) {
  const attempt = pairingAttempts.get(pairId);
  if (!attempt) return null;
  expirePairingAttempts();
  if (attempt.status === 'pending') {
    attempt.status = 'cancelled';
    pairingTokens.delete(attempt.token);
  }
  return attempt;
}

function pairingAttemptView(pairId) {
  expirePairingAttempts();
  const attempt = pairingAttempts.get(pairId);
  if (!attempt) return null;
  const device = attempt.deviceId ? loadDevices().find((item) => item.id === attempt.deviceId) : null;
  return {
    ok: true,
    pairId: attempt.id,
    status: attempt.status === 'consumed' ? 'paired' : attempt.status,
    expiresAt: new Date(attempt.expiresAt).toISOString(),
    device: device ? {
      id: device.id,
      name: device.name,
      label: device.label || '',
      expiresAt: device.expiresAt,
    } : null,
  };
}

setInterval(() => {
  const now = Date.now();
  for (const [t, r] of pairingTokens) {
    if (r.expiresAt <= now || r.used) pairingTokens.delete(t);
  }
}, 30_000).unref();

// ---- 客户端 IP 提取 (仅用于展示/审计) 与 CIDR 工具 ----
function ipv4ToLong(ip) {
  const parts = ip.split('.');
  if (parts.length !== 4) return 0;
  return parts.reduce((acc, octet) => ((acc << 8) + (parseInt(octet, 10) & 0xff)) >>> 0, 0);
}

function inIpv4Cidr(ip, cidr) {
  const [netIp, bitsStr] = cidr.split('/');
  const bits = parseInt(bitsStr, 10);
  const mask = bits === 0 ? 0 : (~0 << (32 - bits)) >>> 0;
  return ((ipv4ToLong(ip) & mask) >>> 0) === ((ipv4ToLong(netIp) & mask) >>> 0);
}

function isPrivateLanIp(ip) {
  if (!ip) return false;
  if (ip === '127.0.0.1' || ip === '::1' || ip === 'localhost') return true;
  if (/^fe80:/i.test(ip) || /^fc00:/i.test(ip) || /^fd00:/i.test(ip)) return true;
  if (!net.isIPv4(ip)) return false;

  if (inIpv4Cidr(ip, '127.0.0.0/8')) return true;
  if (inIpv4Cidr(ip, '10.0.0.0/8')) return true;
  if (inIpv4Cidr(ip, '172.16.0.0/12')) return true;
  if (inIpv4Cidr(ip, '192.168.0.0/16')) return true;
  if (inIpv4Cidr(ip, '100.64.0.0/10')) return true; // Tailscale / CGNAT
  if (inIpv4Cidr(ip, '169.254.0.0/16')) return true; // Link-local
  return false;
}

// ---- 虚拟网卡/组网网段 (EasyTier、Clash tun 等): 仅用于前端"IP 来源"分类展示 ----
function longToIpv4(value) {
  const v = Number(value) >>> 0;
  return [(v >>> 24) & 0xff, (v >>> 16) & 0xff, (v >>> 8) & 0xff, v & 0xff].join('.');
}

function maskToPrefix(netmask) {
  const long = ipv4ToLong(netmask);
  let bits = 0;
  for (let i = 31; i >= 0; i -= 1) {
    if ((long >>> i) & 1) bits += 1;
    else break;
  }
  return bits;
}

let overlayCache = { at: 0, value: [] };

function overlayCidrs() {
  if (Date.now() - overlayCache.at < 60_000) return overlayCache.value;
  const out = new Set(['100.64.0.0/10', '198.18.0.0/15']);
  try {
    for (const [name, list] of Object.entries(os.networkInterfaces())) {
      if (!/^(utun|tun|tap|ppp|wg|zt|tailscale|clash|easy|meta)/i.test(name)) continue;
      for (const iface of list || []) {
        if (!iface || iface.family !== 'IPv4' || !iface.netmask) continue;
        const bits = maskToPrefix(iface.netmask);
        if (!Number.isInteger(bits) || bits < 0 || bits > 32) continue;
        const mask = bits === 0 ? 0 : (~0 << (32 - bits)) >>> 0;
        const netIp = longToIpv4((ipv4ToLong(iface.address) & mask) >>> 0);
        out.add(`${netIp}/${bits}`);
      }
    }
  } catch {}
  overlayCache = { at: Date.now(), value: Array.from(out) };
  return overlayCache.value;
}

/** 可信反向代理 (默认仅回环): 只有这些 peer 的转发头会被采信. */
const TRUSTED_PROXIES = (() => {
  const raw = String(process.env.GW_TRUSTED_PROXIES || '').trim();
  const items = raw ? raw.split(',') : ['127.0.0.1', '::1', '::ffff:127.0.0.1'];
  return items.map((s) => s.trim()).filter(Boolean);
})();

function ipInList(ip, list) {
  if (!ip) return false;
  for (const entry of list) {
    if (!entry) continue;
    if (entry === ip) return true;
    if (entry.includes('/') && net.isIPv4(ip)) {
      const [netIp, bitsStr] = entry.split('/');
      const bits = parseInt(bitsStr, 10);
      if (net.isIPv4(netIp) && Number.isInteger(bits) && bits >= 0 && bits <= 32 && inIpv4Cidr(ip, entry)) return true;
    }
  }
  return false;
}

function peerIp(req) {
  return String((req.socket && req.socket.remoteAddress) || '').replace(/^::ffff:/, '').trim();
}

function isTrustedProxy(ip) {
  return ipInList(ip, TRUSTED_PROXIES);
}

/**
 * 客户端 IP: 只用于展示/审计, 不参与任何鉴权判定.
 * - peer 命中可信代理: 采信 cf-connecting-ip / x-forwarded-for[0] / x-real-ip; 三者皆无 -> unknown
 * - peer 不在可信列表: 直接用 peer IP, 忽略全部转发头 (防伪造)
 */
function getClientIp(req) {
  const peer = peerIp(req);
  if (isTrustedProxy(peer)) {
    const cf = req.headers['cf-connecting-ip'];
    const xff = req.headers['x-forwarded-for'];
    const real = req.headers['x-real-ip'];
    const candidate =
      (typeof cf === 'string' && cf.trim()) ||
      (typeof xff === 'string' && xff.split(',')[0].trim()) ||
      (typeof real === 'string' && real.trim()) ||
      '';
    const clean = String(candidate).replace(/^::ffff:/, '').trim();
    if (clean && (net.isIPv4(clean) || net.isIPv6(clean))) return clean;
  }
  return peer || 'unknown';
}

// ---- 防暴力破解限流器: 三层桶 (client / peer / global) ----
// client 桶按客户端 IP, 转发头可被代理侧伪造; peer 桶按 socket 对端地址, 不可伪造;
// global 桶兜住"每次换一个 IP"的分布式尝试。任一层锁定即拒绝登录。
const RATE_LIMITS = {
  client: { threshold: 5, delays: [30, 60, 120, 300, 900] },
  peer: { threshold: 15, delays: [60, 120, 300, 600, 1800] },
};
const rateBuckets = { client: new Map(), peer: new Map() };
const GLOBAL_WINDOW_MS = 10 * 60 * 1000;
const GLOBAL_THRESHOLD = 60;
const GLOBAL_LOCK_MS = 5 * 60 * 1000;
let globalRate = { windowStart: 0, count: 0, lockedUntil: 0 };

function bucketState(scope, key) {
  if (!key) return { allowed: true };
  const record = rateBuckets[scope].get(key);
  if (!record) return { allowed: true };
  if (record.lockedUntil && record.lockedUntil > Date.now()) {
    return { allowed: false, remainSec: Math.ceil((record.lockedUntil - Date.now()) / 1000), scope };
  }
  return { allowed: true };
}

function checkLoginAllowed({ clientIp, peerIp }) {
  for (const [scope, key] of [['peer', peerIp], ['client', clientIp]]) {
    const state = bucketState(scope, key);
    if (!state.allowed) return state;
  }
  const now = Date.now();
  if (globalRate.lockedUntil && globalRate.lockedUntil > now) {
    return { allowed: false, remainSec: Math.ceil((globalRate.lockedUntil - now) / 1000), scope: 'global' };
  }
  return { allowed: true };
}

function bumpBucket(scope, key) {
  if (!key) return;
  const cfg = RATE_LIMITS[scope];
  const map = rateBuckets[scope];
  const record = map.get(key) || { count: 0, lockedUntil: 0, lastAt: 0 };
  record.count += 1;
  record.lastAt = Date.now();
  if (record.count >= cfg.threshold) {
    const exponent = Math.min(record.count - cfg.threshold, cfg.delays.length - 1);
    record.lockedUntil = Date.now() + cfg.delays[exponent] * 1000;
  }
  map.set(key, record);
}

function recordLoginFailure({ clientIp, peerIp }) {
  bumpBucket('client', clientIp);
  bumpBucket('peer', peerIp);
  const now = Date.now();
  if (!globalRate.windowStart || now - globalRate.windowStart > GLOBAL_WINDOW_MS) {
    globalRate = { windowStart: now, count: 0, lockedUntil: globalRate.lockedUntil || 0 };
  }
  globalRate.count += 1;
  if (globalRate.count >= GLOBAL_THRESHOLD) {
    globalRate.lockedUntil = now + GLOBAL_LOCK_MS;
    globalRate.windowStart = now;
    globalRate.count = 0;
  }
}

function resetLoginFailure({ clientIp, peerIp }) {
  if (clientIp) rateBuckets.client.delete(clientIp);
  if (peerIp) rateBuckets.peer.delete(peerIp);
}

setInterval(() => {
  const now = Date.now();
  for (const scope of ['client', 'peer']) {
    const map = rateBuckets[scope];
    for (const [key, rec] of map) {
      if (rec.lockedUntil && rec.lockedUntil <= now) map.delete(key);
      else if (!rec.lockedUntil && rec.lastAt && now - rec.lastAt > 60 * 60 * 1000) map.delete(key);
    }
  }
  if (globalRate.lockedUntil && globalRate.lockedUntil <= now) globalRate.lockedUntil = 0;
}, 60_000).unref();

// ---- 结构化安全访问审计日志 (access.log) ----
function appendAccessLog(event) {
  try {
    try {
      const st = fs.statSync(ACCESS_LOG_FILE);
      if (st.size > 2 * 1024 * 1024) {
        fs.renameSync(ACCESS_LOG_FILE, ACCESS_LOG_FILE + '.1');
      }
    } catch {}

    const entry = JSON.stringify({
      time: new Date().toISOString(),
      ...event,
    });
    fs.appendFileSync(ACCESS_LOG_FILE, entry + '\n', { encoding: 'utf8', mode: 0o600 });
  } catch (e) {
    console.error('[gw] log error:', e);
  }
}

// ---- DSH 3080 端口暴露主动检测 ----
function checkPort3080Exposure() {
  return new Promise((resolve) => {
    let lanIps = [];
    try {
      for (const list of Object.values(os.networkInterfaces())) {
        for (const iface of list || []) {
          if (iface && iface.family === 'IPv4' && !iface.internal) {
            lanIps.push(iface.address);
          }
        }
      }
    } catch {}

    const targetIp = lanIps.find((ip) => isPrivateLanIp(ip) && !ip.startsWith('127.'));
    if (!targetIp) {
      resolve({ exposed: false, checkedIp: 'none' });
      return;
    }

    const sock = new net.Socket();
    let settled = false;
    sock.setTimeout(1200);

    sock.on('connect', () => {
      if (!settled) {
        settled = true;
        sock.destroy();
        resolve({ exposed: true, checkedIp: targetIp });
      }
    });
    sock.on('timeout', () => {
      if (!settled) {
        settled = true;
        sock.destroy();
        resolve({ exposed: false, checkedIp: targetIp });
      }
    });
    sock.on('error', () => {
      if (!settled) {
        settled = true;
        sock.destroy();
        resolve({ exposed: false, checkedIp: targetIp });
      }
    });

    sock.connect(UP_PORT, targetIp);
  });
}

checkPort3080Exposure().then((res) => {
  if (res.exposed) {
    console.warn(`\x1b[31m[gw-security] ⚠️ 警告: 检测到 DSH 3080 端口已直接暴露在局域网 IP (${res.checkedIp})！\x1b[0m`);
  } else {
    console.log(`[gw-security] ✓ DSH 3080 端口受限状态正常（未向局域网暴露）`);
  }
});

// ---- DSH browser-auth 代签: 复刻 dsh-client-connection 的 cookie 算法 ----
const UP_AUTHORITY = `${UP_HOST}:${UP_PORT}`;
function b64urlEncode(buf) {
  return Buffer.from(buf).toString('base64').replaceAll('+', '-').replaceAll('/', '_').replace(/=+$/u, '');
}
function dshCookieName(authority) {
  return 'dsh-auth-' + b64urlEncode(crypto.createHash('sha256').update(authority).digest());
}
const DSH_COOKIE_NAME = dshCookieName(UP_AUTHORITY);
function dshSign(secret, body) {
  return crypto.createHmac('sha256', secret).update(body).digest();
}
function dshEncodeCookie(payload, secret) {
  const body = b64urlEncode(Buffer.from(JSON.stringify(payload), 'utf8'));
  return `v1.${body}.${b64urlEncode(dshSign(secret, body))}`;
}
function loadDshSecret() {
  try {
    const text = fs.readFileSync(CRED_FILE, 'utf8');
    const m = text.match(/client-connection\/browser-session:\s*\n(?:[ \t]+[^\n]*\n)*?[ \t]+secret:\s*([A-Za-z0-9_-]+)/);
    if (!m) return null;
    const raw = m[1];
    if (!/^[A-Za-z0-9_-]*$/.test(raw) || raw.length % 4 === 1) return null;
    const pad = '='.repeat((4 - (raw.length % 4)) % 4);
    const bytes = Buffer.from(raw.replaceAll('-', '+').replaceAll('_', '/') + pad, 'base64');
    if (bytes.byteLength !== 32) return null;
    if (b64urlEncode(bytes) !== raw) return null;
    return bytes;
  } catch { return null; }
}
// DSH 代签密钥按 mtime 热重载: DSH 轮换 secret 后不必重启网关
let dshSecret = null;
let dshSecretMtime = -1;

function refreshDshSecret(force = false) {
  try {
    const st = fs.statSync(CRED_FILE);
    if (!force && st.mtimeMs === dshSecretMtime) return dshSecret;
    dshSecretMtime = st.mtimeMs;
    const next = loadDshSecret();
    if (!next) console.log('\x1b[33m[gw-security] DSH browser secret NOT found: 登录/配对会提示不可用 (不回退到 Token 跳转)\x1b[0m');
    else console.log('[gw] DSH browser secret loaded, co-sign enabled');
    dshSecret = next;
  } catch {
    if (!dshSecret) console.log('\x1b[33m[gw-security] DSH credential file unreadable: 代签不可用\x1b[0m');
  }
  return dshSecret;
}

refreshDshSecret(true);

function dshAuthCookieHeader() {
  const secret = refreshDshSecret();
  if (!secret) return null;
  const now = Date.now();
  const payload = {
    version: 1,
    authority: UP_AUTHORITY,
    issuedAt: now,
    expiresAt: now + 30 * 24 * 3600 * 1000,
  };
  const val = dshEncodeCookie(payload, secret);
  return `${DSH_COOKIE_NAME}=${val}; Path=/; HttpOnly; SameSite=Lax; Max-Age=${30 * 24 * 3600}`;
}

function isReqHttps(req) {
  return (req.headers && req.headers['x-forwarded-proto'] === 'https') || !!(req.socket && req.socket.encrypted);
}

// ---- 会话存储 (sessions.json: 只保存 token 的 sha256, 不保存原始 Cookie) ----
// key: sha256(session token) -> { createdAt, expiresAt, lastSeenAt, ip, ua }
const sessions = new Map();
let sessionsDirty = false;

function loadSessions() {
  try {
    const parsed = JSON.parse(fs.readFileSync(SESSIONS_FILE, 'utf8'));
    const list = parsed && Array.isArray(parsed.sessions) ? parsed.sessions : [];
    const now = Date.now();
    let pruned = 0;
    for (const rec of list) {
      if (!rec || typeof rec.id !== 'string' || !/^[0-9a-f]{64}$/.test(rec.id)) continue;
      const exp = Date.parse(rec.expiresAt);
      if (!Number.isFinite(exp) || exp <= now) {
        pruned += 1;
        continue;
      }
      sessions.set(rec.id, {
        createdAt: typeof rec.createdAt === 'string' ? rec.createdAt : new Date(now).toISOString(),
        expiresAt: exp,
        lastSeenAt: typeof rec.lastSeenAt === 'string' ? rec.lastSeenAt : new Date(now).toISOString(),
        ip: typeof rec.ip === 'string' ? rec.ip : '',
        ua: typeof rec.ua === 'string' ? rec.ua.slice(0, 200) : '',
      });
    }
    console.log(`[gw] session store loaded: ${sessions.size} active${pruned ? `, pruned ${pruned} expired` : ''}`);
  } catch (e) {
    if (e && e.code !== 'ENOENT') {
      try { fs.renameSync(SESSIONS_FILE, `${SESSIONS_FILE}.corrupt-${Date.now()}`); } catch {}
      console.error('[gw-security] sessions.json unreadable, started empty:', (e && e.message) || e);
    }
  }
}

function persistSessions(force = false) {
  if (!force && !sessionsDirty) return;
  try {
    const list = [];
    for (const [id, rec] of sessions) {
      list.push({
        id,
        createdAt: rec.createdAt,
        expiresAt: new Date(rec.expiresAt).toISOString(),
        lastSeenAt: rec.lastSeenAt,
        ip: rec.ip,
        ua: rec.ua,
      });
    }
    writeSecretAtomic(SESSIONS_FILE, JSON.stringify({ version: 1, sessions: list }, null, 2) + '\n');
    sessionsDirty = false;
  } catch (e) {
    console.error('[gw] persistSessions error:', (e && e.message) || e);
  }
}

function addSession(token, req) {
  const now = Date.now();
  const id = hashToken(token);
  sessions.set(id, {
    createdAt: new Date(now).toISOString(),
    expiresAt: now + SESSION_TTL_MS,
    lastSeenAt: new Date(now).toISOString(),
    ip: getClientIp(req),
    ua: String((req && req.headers && req.headers['user-agent']) || '').slice(0, 200),
  });
  sessionsDirty = true;
  persistSessions(true);
  return id;
}

function dropSession(token) {
  if (!token) return false;
  const id = hashToken(token);
  if (!sessions.delete(id)) return false;
  sessionsDirty = true;
  persistSessions(true);
  return true;
}

function revokeAllSessions() {
  const count = sessions.size;
  sessions.clear();
  sessionsDirty = true;
  persistSessions(true);
  return count;
}

loadSessions();

setInterval(() => {
  const now = Date.now();
  let changed = false;
  for (const [id, rec] of sessions) {
    if (rec.expiresAt <= now) {
      sessions.delete(id);
      changed = true;
    }
  }
  if (changed) sessionsDirty = true;
  persistSessions();
}, 60_000).unref();

// 登录成功: 新建会话 (落盘仅哈希) + 种 Cookie (含 DSH 代签)
function setLoginCookies(res, req, secure) {
  const tok = crypto.randomBytes(32).toString('hex');
  addSession(tok, req);
  const parts = [`${COOKIE_NAME}=${tok}`, 'Path=/', 'HttpOnly', 'SameSite=Lax', `Max-Age=${Math.floor(SESSION_TTL_MS / 1000)}`];
  if (secure) parts.push('Secure');
  const cookies = [parts.join('; ')];
  const dsh = dshAuthCookieHeader();
  if (dsh) cookies.push(dsh + (secure ? '; Secure' : ''));
  res.setHeader('set-cookie', cookies);
  return tok;
}

// 为配对成功的设备签发专属设备凭证 (Cookie 生命周期 = 凭证剩余有效期)
function setDeviceCookies(res, deviceRawToken, expiresAtMs, secure) {
  const remainSec = Math.max(60, Math.floor((expiresAtMs - Date.now()) / 1000));
  const parts = [`${DEVICE_COOKIE_NAME}=${deviceRawToken}`, 'Path=/', 'HttpOnly', 'SameSite=Lax', `Max-Age=${remainSec}`];
  if (secure) parts.push('Secure');
  const cookies = [parts.join('; ')];
  const dsh = dshAuthCookieHeader();
  if (dsh) cookies.push(dsh + (secure ? '; Secure' : ''));
  res.setHeader('set-cookie', cookies);
}

function parseCookies(req) {
  const out = {};
  const raw = req.headers.cookie;
  if (!raw) return out;
  for (const part of raw.split(';')) {
    const i = part.indexOf('=');
    if (i < 0) continue;
    const name = part.slice(0, i).trim();
    if (!name) continue;
    let decoded = '';
    try {
      decoded = decodeURIComponent(part.slice(i + 1).trim());
    } catch {
      // 非法百分号编码: 丢弃该 Cookie, 绝不让解析异常冒泡 (未登录者可借此打崩进程)
      continue;
    }
    out[name] = decoded;
  }
  return out;
}

// 鉴权判定：普通会话 (gw_session) 或 独立设备凭证 (gw_device)，设备凭证强制校验到期
// 返回 'session' | 'device' | null, 供管理面区分权限
function sessionState(req) {
  const cookies = parseCookies(req);

  // 1. 网页会话 (sessions.json 只保存 token 哈希)
  const sessTok = cookies[COOKIE_NAME];
  if (sessTok && /^[0-9a-f]{64}$/.test(sessTok)) {
    const id = hashToken(sessTok);
    const rec = sessions.get(id);
    if (rec) {
      if (rec.expiresAt > Date.now()) {
        const now = Date.now();
        const last = Date.parse(rec.lastSeenAt);
        if (!Number.isFinite(last) || now - last > 5 * 60 * 1000) {
          rec.lastSeenAt = new Date(now).toISOString();
          sessionsDirty = true;
        }
        return 'session';
      }
      sessions.delete(id);
      sessionsDirty = true;
      persistSessions();
    }
  }

  // 2. 设备凭证 (服务端到期校验)
  const devTok = cookies[DEVICE_COOKIE_NAME];
  if (devTok && typeof devTok === 'string' && devTok.length >= 32) {
    const thash = hashToken(devTok);
    const devices = loadDevices();
    const hit = devices.find((d) => d.tokenHash === thash && d.status === 'active');
    if (hit) {
      const expiresAt = Date.parse(hit.expiresAt);
      if (!Number.isFinite(expiresAt) || expiresAt <= Date.now()) {
        hit.status = 'expired';
        hit.expiredAt = new Date().toISOString();
        saveDevices(devices);
        appendAccessLog({
          ip: getClientIp(req),
          method: req.method,
          path: '/',
          status: 'DEVICE_EXPIRED',
          ua: req.headers['user-agent'] || '',
          note: `device ${hit.id}`,
        });
        return null;
      }
      // 触碰活跃时间 (每 5 分钟更新一次避免频繁写盘)
      const now = Date.now();
      const last = hit.lastActiveAt ? Date.parse(hit.lastActiveAt) : 0;
      if (!Number.isFinite(last) || now - last > 5 * 60 * 1000) {
        hit.lastActiveAt = new Date(now).toISOString();
        hit.lastIp = getClientIp(req);
        saveDevices(devices);
      }
      return 'device';
    }
  }

  return null;
}

/**
 * 统一门禁: 内部管理密钥 (仅回环) / 网页会话 / 设备凭证.
 * 没有按来源 IP 的信任 —— 本机、局域网、组网、隧道、公网同一把尺子.
 */
function authenticated(req) {
  return credentialType(req) !== null;
}

/** 凭证类型: admin(内部管理密钥) | session(口令登录) | device(扫码设备) | null */
function credentialType(req) {
  if (isAdminRequest(req)) return 'admin';
  return sessionState(req);
}

// ---- Task / notification feed -------------------------------------------------
// Host plugins publish dissection of their live task state here through the
// loopback-only admin key. Notifications are durable and cursor-addressable;
// the unordered task snapshot is intentionally memory-only and marked stale if
// the Host stops refreshing it.

function notificationText(value, maxLength) {
  return String(value ?? '').replace(/\s+/gu, ' ').trim().slice(0, maxLength);
}

function upstreamReachable(timeoutMs = 1600) {
  return new Promise((resolve) => {
    let settled = false;
    const finish = (value) => {
      if (settled) return;
      settled = true;
      resolve(value);
    };
    const request = http.get({
      host: UP_HOST,
      port: UP_PORT,
      path: '/',
      headers: { accept: '*' },
    }, (response) => {
      response.resume();
      finish(response.statusCode >= 200 && response.statusCode < 600);
    });
    request.setTimeout(timeoutMs, () => {
      request.destroy();
      finish(false);
    });
    request.on('error', () => finish(false));
  });
}

function notificationIso(value) {
  const parsed = Date.parse(value);
  return Number.isFinite(parsed) ? new Date(parsed).toISOString() : null;
}

function normalizeNotificationTask(raw) {
  if (!raw || typeof raw !== 'object') return null;
  const sessionId = notificationText(raw.sessionId, 256);
  const state = String(raw.state || '');
  if (!sessionId || !NOTIFICATION_TASK_STATES.has(state)) return null;
  const pendingKinds = Array.isArray(raw.pendingKinds)
    ? [...new Set(raw.pendingKinds.filter((kind) => kind === 'approval' || kind === 'question' || kind === 'other'))].sort()
    : [];
  return {
    sessionId,
    title: notificationText(raw.title, 200),
    workspace: notificationText(raw.workspace, 200),
    state,
    pendingKinds,
    turn: Number.isSafeInteger(raw.turn) ? raw.turn : null,
    step: Number.isSafeInteger(raw.step) ? raw.step : null,
    tool: typeof raw.tool === 'string' ? notificationText(raw.tool, 80) : null,
    startedAt: notificationIso(raw.startedAt),
    updatedAt: notificationIso(raw.updatedAt),
    outcome: NOTIFICATION_TASK_OUTCOMES.has(raw.outcome) ? raw.outcome : null,
    finishedAt: notificationIso(raw.finishedAt),
    lastReply: notificationText(raw.lastReply, 320),
  };
}

function normalizeNotificationTasks(value) {
  if (!Array.isArray(value)) return [];
  return value.slice(0, 50).map(normalizeNotificationTask).filter(Boolean);
}

function notificationTaskSnapshot(nowMs = Date.now()) {
  const observedAt = notificationTasksUpdatedAtMs ? new Date(notificationTasksUpdatedAtMs).toISOString() : null;
  const stale = notificationTasksUpdatedAtMs === 0 || nowMs - notificationTasksUpdatedAtMs > TASK_STALE_AFTER_MS;
  return {
    tasks: notificationTasks,
    tasksUpdatedAt: observedAt,
    tasksStale: stale,
    freshness: {
      state: notificationTasksUpdatedAtMs === 0 ? 'unavailable' : stale ? 'stale' : 'live',
      observedAt,
      receivedAt: observedAt,
      reason: notificationTasksUpdatedAtMs === 0 ? 'host_not_reporting' : stale ? 'heartbeat_overdue' : null,
    },
  };
}

function loadNotificationTaskCache() {
  try {
    const parsed = JSON.parse(fs.readFileSync(NOTIFY_TASKS_CACHE_FILE, 'utf8'));
    if (!parsed || !Array.isArray(parsed.tasks)) return;
    notificationTasks = normalizeNotificationTasks(parsed.tasks);
    notificationTasksUpdatedAtMs = Number.isFinite(Date.parse(parsed.receivedAt)) ? Date.parse(parsed.receivedAt) : 0;
    lastNotificationTasksJson = JSON.stringify(notificationTasks);
  } catch (error) {
    if (error && error.code !== 'ENOENT') console.warn('[gw-notify] task cache unreadable, starting unavailable:', error.message);
  }
}

function persistNotificationTaskCache() {
  try {
    writeSecretAtomic(NOTIFY_TASKS_CACHE_FILE, JSON.stringify({
      version: 1,
      receivedAt: notificationTasksUpdatedAtMs ? new Date(notificationTasksUpdatedAtMs).toISOString() : null,
      tasks: notificationTasks,
    }) + '\n');
  } catch (error) {
    console.error('[gw-notify] could not persist task cache:', (error && error.message) || error);
  }
}

function loadNotificationReads() {
  try {
    const parsed = JSON.parse(fs.readFileSync(NOTIFY_READS_FILE, 'utf8'));
    if (parsed?.version !== 1 || !parsed.readers || typeof parsed.readers !== 'object') return;
    for (const [key, ids] of Object.entries(parsed.readers).slice(-256)) {
      if (!key || !Array.isArray(ids)) continue;
      notificationReads.set(key, [...new Set(ids.filter((id) => typeof id === 'string').slice(-500))]);
    }
  } catch (error) {
    if (error && error.code !== 'ENOENT') console.warn('[gw-notify] read receipts unreadable, starting empty:', error.message);
  }
}

function persistNotificationReads() {
  notificationReadsDirty = false;
  try {
    writeSecretAtomic(NOTIFY_READS_FILE, JSON.stringify({
      version: 1,
      readers: Object.fromEntries(notificationReads),
    }) + '\n');
  } catch (error) {
    console.error('[gw-notify] could not persist read receipts:', (error && error.message) || error);
  }
}

function currentReadEventIds(req) {
  const key = notificationReadCredentialKey(req);
  const retained = new Set(notificationStore.events.map((event) => event.eventId));
  const ids = (notificationReads.get(key) || []).filter((id) => retained.has(id));
  if (ids.length !== (notificationReads.get(key) || []).length) {
    if (ids.length === 0) notificationReads.delete(key);
    else notificationReads.set(key, ids);
    notificationReadsDirty = true;
  }
  return ids;
}

function markNotificationsRead(req, payload) {
  const retained = new Set(notificationStore.events.map((event) => event.eventId));
  const key = notificationReadCredentialKey(req);
  const existing = new Set(currentReadEventIds(req));
  const requested = payload?.all === true ? [...retained] : (Array.isArray(payload?.eventIds) ? payload.eventIds : []);
  for (const id of requested) {
    if (typeof id === 'string' && retained.has(id)) existing.add(id);
  }
  if (existing.size === 0) notificationReads.delete(key);
  else {
    notificationReads.delete(key);
    notificationReads.set(key, [...existing].slice(-500));
  }
  while (notificationReads.size > 256) notificationReads.delete(notificationReads.keys().next().value);
  notificationReadsDirty = true;
  persistNotificationReads();
  return [...existing];
}

function notificationReadCredentialKey(req) {
  const cookies = parseCookies(req);
  if (cookies[COOKIE_NAME]) return `s:${hashToken(cookies[COOKIE_NAME]).slice(0, 16)}`;
  if (cookies[DEVICE_COOKIE_NAME]) return `d:${hashToken(cookies[DEVICE_COOKIE_NAME]).slice(0, 16)}`;
  return notificationStreamCredentialKey(req);
}

function notificationStreamCredentialKey(req) {
  const cookies = parseCookies(req);
  if (cookies[COOKIE_NAME]) return `s:${hashToken(cookies[COOKIE_NAME]).slice(0, 16)}`;
  if (cookies[DEVICE_COOKIE_NAME]) return `d:${hashToken(cookies[DEVICE_COOKIE_NAME]).slice(0, 16)}`;
  if (req.headers[ADMIN_HEADER]) return `a:${hashToken(String(req.headers[ADMIN_HEADER])).slice(0, 16)}`;
  return `ip:${getClientIp(req)}`;
}

function notificationStreamStillAuthorized(stream) {
  if (stream.authType === 'admin') return isAdminRequest(stream.req);
  return credentialType(stream.req) !== null;
}

function closeNotificationStream(stream) {
  if (!stream || stream.closed) return;
  stream.closed = true;
  clearInterval(stream.heartbeat);
  clearInterval(stream.revalidate);
  notificationStreams.delete(stream);
  try {
    stream.revalidateOff?.();
    if (!stream.res.writableEnded) stream.res.end();
  } catch {
    /* the peer may have already closed */
  }
}

function revalidateNotificationStreams() {
  for (const stream of [...notificationStreams]) {
    if (!notificationStreamStillAuthorized(stream)) closeNotificationStream(stream);
  }
}

function writeSseEvent(res, eventName, data, id) {
  const lines = [];
  if (id !== undefined && id !== null) lines.push(`id: ${id}`);
  if (eventName) lines.push(`event: ${eventName}`);
  for (const line of JSON.stringify(data).split(/\r?\n/u)) lines.push(`data: ${line}`);
  return res.write(`${lines.join('\n')}\n\n`);
}

function broadcastNotificationEvents(events) {
  if (!Array.isArray(events) || events.length === 0) return;
  for (const stream of [...notificationStreams]) {
    if (stream.closed) continue;
    if (stream.res.writableLength > NOTIFICATION_STREAM_MAX_BUFFER_BYTES) {
      closeNotificationStream(stream);
      continue;
    }
    for (const event of events) {
      if (stream.closed) break;
      writeSseEvent(stream.res, 'notification', event, event.seq);
    }
  }
}

function openNotificationStream(req, res, url, clientIp, authType) {
  if (notificationStreams.size >= NOTIFICATION_STREAM_MAX) {
    sendJson(res, 429, { ok: false, error: 'too many notification streams' });
    return;
  }
  const credentialKey = notificationStreamCredentialKey(req);
  let sameCredential = 0;
  for (const stream of notificationStreams) if (stream.credentialKey === credentialKey) sameCredential += 1;
  if (sameCredential >= NOTIFICATION_STREAM_MAX_PER_CREDENTIAL) {
    sendJson(res, 429, { ok: false, error: 'too many notification streams for this credential' });
    return;
  }
  const afterRaw = url.searchParams.get('after');
  let after;
  if (afterRaw === null) {
    after = notificationStore.latestSeq();
  } else {
    const parsed = Number(afterRaw);
    if (!Number.isSafeInteger(parsed) || parsed < 0) {
      sendJson(res, 400, { ok: false, error: 'after must be a non-negative integer' });
      return;
    }
    after = parsed;
  }
  const initial = notificationStore.after(after);
  res.writeHead(200, {
    'content-type': 'text/event-stream; charset=utf-8',
    'cache-control': 'no-store, no-transform',
    'connection': 'keep-alive',
    'x-accel-buffering': 'no',
    'x-content-type-options': 'nosniff',
  });
  res.flushHeaders?.();
  const stream = {
    req, res, credentialKey, authType, clientIp, closed: false,
    heartbeat: null, revalidate: null, revalidateOff: null,
  };
  notificationStreams.add(stream);
  req.on('close', () => closeNotificationStream(stream));
  res.on('error', () => closeNotificationStream(stream));
  stream.heartbeat = setInterval(() => {
    if (stream.res.writableEnded) { closeNotificationStream(stream); return; }
    try { stream.res.write(': keepalive\n\n'); } catch { closeNotificationStream(stream); }
  }, NOTIFICATION_STREAM_HEARTBEAT_MS);
  stream.revalidate = setInterval(() => {
    if (!notificationStreamStillAuthorized(stream)) closeNotificationStream(stream);
  }, NOTIFICATION_STREAM_REVALIDATE_MS);
  stream.heartbeat.unref?.();
  stream.revalidate.unref?.();
  appendAccessLog({ ip: clientIp, method: 'GET', path: '/__gw/notify/stream', status: 'NOTIFY_STREAM', ua: req.headers['user-agent'] || '', note: `after=${after}` });
  if (authType !== 'admin') botNotifier.onClientConnected();
  res.write('retry: 3000\n\n');
  if (initial.gap) {
    writeSseEvent(res, 'resync', { latestSeq: initial.latestSeq, oldestSeq: initial.oldestSeq });
    closeNotificationStream(stream);
    return;
  }
  for (const event of initial.events) writeSseEvent(res, 'notification', event, event.seq);
}


function wantsJson(req) {
  if (req.url && req.url.startsWith('/api')) return true;
  const a = req.headers.accept || '';
  return a.includes('application/json') && !a.includes('text/html');
}

function deny(req, res) {
  if (wantsJson(req)) {
    res.writeHead(401, { 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store' });
    res.end(JSON.stringify({ error: 'gateway auth required', login: '/__gw/login' }));
  } else {
    res.writeHead(303, { location: '/__gw/login', 'cache-control': 'no-store' });
    res.end();
  }
}

function clearSessionCookie(res, req) {
  const tok = parseCookies(req)[COOKIE_NAME];
  if (tok) dropSession(tok);
  res.setHeader('set-cookie', [
    `${COOKIE_NAME}=; Path=/; HttpOnly; SameSite=Lax; Max-Age=0`,
    `${DEVICE_COOKIE_NAME}=; Path=/; HttpOnly; SameSite=Lax; Max-Age=0`,
    // 一并清掉 DSH 代签 Cookie, 避免登出后仍留一枚 30 天的旁路凭证
    `${DSH_COOKIE_NAME}=; Path=/; HttpOnly; SameSite=Lax; Max-Age=0`,
  ]);
}

const WHALE_GIRL_LOGO_SVG = `<svg viewBox="0 0 256 256" aria-hidden="true" focusable="false" xmlns="http://www.w3.org/2000/svg">
<defs>
    <linearGradient id="dshGwOcean" x1="0" y1="18" x2="0" y2="147" gradientUnits="userSpaceOnUse">
      <stop stop-color="#6DFAFF"/><stop offset=".44" stop-color="#219DF9"/><stop offset="1" stop-color="#3540BA"/>
    </linearGradient>
    <linearGradient id="dshGwTress" x1="0" y1="96" x2="0" y2="233" gradientUnits="userSpaceOnUse">
      <stop stop-color="#F4FFFF"/><stop offset=".53" stop-color="#85EBFF"/><stop offset="1" stop-color="#4684F1"/>
    </linearGradient>
    <linearGradient id="dshGwIris" x1="0" y1="150" x2="0" y2="197" gradientUnits="userSpaceOnUse">
      <stop stop-color="#211456"/><stop offset=".5" stop-color="#364ED8"/><stop offset="1" stop-color="#19ECEC"/>
    </linearGradient>
    <linearGradient id="dshGwSkin" x1="0" y1="115" x2="0" y2="215" gradientUnits="userSpaceOnUse">
      <stop stop-color="#FFBEAD"/><stop offset=".53" stop-color="#FFF2E4"/><stop offset="1" stop-color="#FFE2D4"/>
    </linearGradient>
  </defs>
  <!-- Swimming curls and sailor collar -->
  <path fill="#18295E" d="M29 136 Q23 189 6 196 Q5 205 24 211 L16 216 Q25 238 78 232 Q102 250 128 250 Q161 248 178 232 Q226 239 241 216 L233 211 Q252 205 250 196 Q231 183 226 131Z"/>
  <path fill="#1F6AD1" d="M38 144 Q34 188 14 199 Q28 208 44 198 L25 218 Q45 233 85 222 L98 236 Q131 253 173 220 Q218 233 232 218 L213 198 Q229 208 242 199 Q220 177 219 138Z"/>
  <path fill="#6CF5FF" d="M24 199 Q39 185 43 168 L53 189 Q43 200 24 199 M34 218 L50 211 Q134 232 216 210 L222 218 Q183 230 163 218 Q129 261 88 219 Q48 228 34 218"/>
  <!-- Tail and whale hood -->
  <path fill="#152862" d="M104 43 Q108 32 93 30 Q69 27 66 7 Q66 2 73 2 Q106 0 119 18 Q131 6 159 7 Q168 7 164 15 Q156 33 136 34 L129 43Z"/>
  <path fill="#55E7FF" d="M110 39 Q114 27 94 24 Q78 21 74 8 Q106 8 118 29 Q128 14 157 13 Q151 25 133 28 Q124 29 124 39Z"/>
  <path fill="#FFFFFF" d="M77 9 Q98 8 110 22 Q95 14 80 15Z M130 21 Q139 13 156 13 L151 17Z"/>
  <path fill="#17285F" d="M24 109 C34 5 218 -1 232 108 Q250 121 254 152 Q255 170 226 158 C218 211 183 235 127 235 Q42 235 30 158 Q2 173 2 153 Q4 125 24 109Z"/>
  <path fill="url(#dshGwOcean)" d="M30 113 C43 9 215 16 226 114 Q246 130 248 154 Q242 161 218 143 L201 175 L54 175 L37 141 Q22 157 9 155 Q9 133 30 113Z"/>
  <path fill="#3649BD" d="M10 151 Q28 142 35 115 Q46 106 61 122 L40 144 L31 142 Q13 158 10 151 M246 151 Q230 144 221 116 L193 125 L218 146 L225 142 Q243 157 246 151"/>
  <path fill="#9DF9FF" d="M41 84 C68 24 170 18 209 81 Q135 13 41 84"/>
  <path fill="#FFFFFF" d="M67 61 Q95 41 102 49 Q106 55 77 65 Q64 71 67 61 M53 77 a5 4 0 1 0 10 0 a5 4 0 1 0 -10 0 M179 65 Q187 64 190 55 Q191 64 199 65 Q191 67 190 75 Q188 67 179 65"/>
  <path fill="#182458" d="M49 98 a8 10 0 1 0 16 0 a8 10 0 1 0 -16 0 M191 98 a8 10 0 1 0 16 0 a8 10 0 1 0 -16 0 M112 77 Q128 86 144 77 Q148 75 146 81 Q131 97 111 82 Q106 76 112 77"/>
  <path fill="#FFFFFF" d="M52 95 a3 3 0 1 0 6 0 a3 3 0 1 0 -6 0 M194 95 a3 3 0 1 0 6 0 a3 3 0 1 0 -6 0"/>
  <path fill="#18295E" d="M26 133 Q128 46 230 133 Q229 152 215 161 Q131 136 39 161 Q27 152 26 133"/>
  <path fill="#F6FEFF" d="M32 135 Q128 56 224 135 L217 151 Q130 89 39 151Z"/>
  <path fill="#AADFFF" d="M36 144 Q125 71 220 143 L216 152 L42 156Z"/>
  <!-- Face and sea-foam fringe -->
  <path fill="#203571" d="M36 150 Q126 60 220 148 C223 188 198 237 128 237 Q40 237 36 150"/>
  <path fill="url(#dshGwSkin)" d="M47 155 Q130 85 210 153 C213 200 176 229 128 230 Q55 229 47 155"/>
  <path fill="#FF96A3" d="M59 193 a15 7 0 1 0 30 0 a15 7 0 1 0 -30 0 M167 193 a15 7 0 1 0 30 0 a15 7 0 1 0 -30 0"/>
  <path fill="#FFFFFF" d="M66 192 l3 -3 l-1 5Z M73 192 l3 -3 l-1 5Z M179 192 l3 -3 l-1 5Z M186 192 l3 -3 l-1 5Z"/>
  <path fill="#702B51" d="M112 197 Q128 200 144 197 Q142 215 128 215 Q115 215 112 197"/>
  <path fill="#FF7489" d="M118 205 Q128 200 138 205 Q127 219 118 205"/>
  <path fill="#242049" d="M65 153 Q69 155 74 154 Q89 138 106 152 C119 165 114 196 93 196 Q71 196 72 163 Q65 160 65 153 M191 153 Q187 155 182 154 Q167 138 150 152 C137 165 142 196 163 196 Q185 196 184 163 Q191 160 191 153"/>
  <path fill="url(#dshGwIris)" d="M77 173 a16 20 0 1 0 32 0 a16 20 0 1 0 -32 0 M147 173 a16 20 0 1 0 32 0 a16 20 0 1 0 -32 0"/>
  <path fill="#24205E" d="M85 166 a9 13 0 1 0 18 0 a9 13 0 1 0 -18 0 M153 166 a9 13 0 1 0 18 0 a9 13 0 1 0 -18 0"/>
  <path fill="#96FFFF" d="M80 178 Q93 191 106 178 Q95 205 80 178 M150 178 Q163 191 176 178 Q163 205 150 178"/>
  <path fill="#FFFFFF" d="M78 161 a7 7 0 1 0 14 0 a7 7 0 1 0 -14 0 M148 161 a7 7 0 1 0 14 0 a7 7 0 1 0 -14 0 M98 175 l5 -2 l2 -6 l2 6 l5 2 l-5 2 l-2 6 l-2 -6Z M168 175 l5 -2 l2 -6 l2 6 l5 2 l-5 2 l-2 6 l-2 -6Z"/>
  <path fill="#225393" d="M40 144 Q125 65 216 142 Q224 194 231 201 Q210 219 194 201 Q186 187 198 152 L183 146 L186 151 Q157 148 145 132 L153 147 Q118 147 106 128 Q93 144 70 150 L73 143 L60 155 Q81 206 49 208 Q35 207 25 200 Q41 187 40 144"/>
  <path fill="url(#dshGwTress)" d="M45 145 Q125 72 211 144 Q216 190 225 200 Q194 211 198 183 L204 151 Q185 145 173 133 L177 143 Q150 136 135 113 Q133 129 144 141 Q113 138 106 117 Q92 138 79 141 L86 128 L55 153 Q77 213 34 199 Q47 178 45 145"/>
  <path fill="#FFFFFF" d="M57 144 Q88 111 120 113 L113 120 L107 115 L94 128 L97 121 L78 133 L80 129Z M129 110 Q160 107 193 135 L165 122 L170 129 L144 116 L151 126Z M48 154 Q57 166 52 187Z M209 155 L207 188 Q201 174 209 155"/>
  <!-- Compass-star pin -->
  <path fill="#784052" d="M201 107 Q207 122 227 128 Q209 136 202 155 Q195 135 176 130 Q195 123 201 107"/>
  <path fill="#FFB342" d="M201 114 Q206 125 219 129 Q206 134 202 147 Q197 135 184 130 Q195 126 201 114"/>
  <path fill="#FFF9BB" d="M201 114 L202 130 L184 130 Q196 125 201 114 M202 130 L219 129 Q207 134 202 147Z"/>
</svg>`;

const AUTH_PAGE_STYLES = `
    :root {
      color-scheme: light dark;
      --page: #EEF4F8;
      --page-glow: rgba(15, 126, 152, 0.10);
      --surface: rgba(255, 255, 255, 0.94);
      --field-bg: #F5F9FB;
      --text: #11222C;
      --muted: #526875;
      --line: #D7E3EA;
      --field-line: #C3D4DE;
      --action: #0A6B8A;
      --action-end: #0F849E;
      --action-hover: #085A75;
      --action-pressed: #06495F;
      --action-soft: rgba(10, 107, 138, 0.10);
      --on-action: #FFFFFF;
      --badge-bg: #E2F1F7;
      --error: #A62B35;
      --error-surface: #FFF0F1;
      --shadow: 0 20px 50px rgba(17, 34, 44, 0.08), 0 2px 8px rgba(17, 34, 44, 0.04);
    }
    @media (prefers-color-scheme: dark) {
      :root {
        --page: #0B151D;
        --page-glow: rgba(122, 200, 226, 0.10);
        --surface: rgba(19, 36, 46, 0.94);
        --field-bg: #0E1C25;
        --text: #E8F2F7;
        --muted: #9DB5C3;
        --line: #273D4A;
        --field-line: #324C5C;
        --action: #7AC8E2;
        --action-end: #5BB6D6;
        --action-hover: #94D5EA;
        --action-pressed: #6AB8D4;
        --action-soft: rgba(122, 200, 226, 0.14);
        --on-action: #0B222E;
        --badge-bg: #173342;
        --error: #FFA4B0;
        --error-surface: #3A2229;
        --shadow: 0 24px 56px rgba(0, 0, 0, 0.36), 0 2px 10px rgba(0, 0, 0, 0.22);
      }
    }
    * { box-sizing: border-box; }
    body {
      display: flex;
      flex-direction: column;
      margin: 0;
      min-block-size: 100vh;
      min-block-size: 100svh;
      padding: clamp(1.25rem, 5vw, 3rem);
      background:
        radial-gradient(46rem 30rem at 50% 0%, var(--page-glow), transparent 72%),
        var(--page);
      color: var(--text);
      font: 0.96875rem/1.55 -apple-system, BlinkMacSystemFont, "Segoe UI", system-ui, sans-serif;
      -webkit-font-smoothing: antialiased;
      overflow-wrap: anywhere;
    }
    .auth-card {
      inline-size: 100%;
      max-inline-size: 24.5rem;
      margin: auto;
      padding: clamp(1.75rem, 5vw, 2.25rem);
      background: var(--surface);
      border: 1px solid var(--line);
      border-radius: 1.5rem;
      box-shadow: var(--shadow);
    }
    .brand {
      display: flex;
      flex-direction: column;
      align-items: center;
      text-align: center;
      gap: 0.875rem;
    }
    .brand-mark {
      display: grid;
      place-items: center;
      inline-size: 4.5rem;
      block-size: 4.5rem;
      padding: 0.5rem;
      border-radius: 1.25rem;
      background: var(--badge-bg);
      border: 1px solid var(--line);
    }
    .brand-mark svg { display: block; inline-size: 100%; block-size: 100%; }
    .brand-pill {
      display: inline-flex;
      align-items: center;
      padding: 0.22rem 0.7rem;
      border-radius: 999px;
      background: var(--action-soft);
      color: var(--action);
      font-size: 0.75rem;
      font-weight: 600;
      letter-spacing: 0.02em;
    }
    h1 {
      margin: 0.75rem 0 0.35rem;
      font-size: 1.5rem;
      font-weight: 700;
      letter-spacing: -0.02em;
      line-height: 1.25;
      text-align: center;
    }
    .subtitle {
      margin: 0;
      color: var(--muted);
      font-size: 0.875rem;
      text-align: center;
    }
    .auth-content { margin-block-start: 1.5rem; }
    .auth-form { display: grid; gap: 1rem; }
    label {
      display: block;
      margin-block-end: 0.45rem;
      color: var(--muted);
      font-size: 0.8125rem;
      font-weight: 600;
    }
    .password-row {
      display: flex;
      align-items: center;
      background: var(--field-bg);
      border: 1px solid var(--field-line);
      border-radius: 0.875rem;
      padding-inline: 0.875rem 0.375rem;
      transition: border-color 150ms ease, box-shadow 150ms ease;
    }
    .password-row:focus-within {
      border-color: var(--action);
      box-shadow: 0 0 0 3px var(--action-soft);
    }
    .password-row.is-invalid {
      border-color: var(--error);
      box-shadow: 0 0 0 3px rgba(166, 43, 53, 0.12);
    }
    input, button { font: inherit; }
    input {
      flex: 1 1 auto;
      min-inline-size: 0;
      min-block-size: 3rem;
      padding: 0.625rem 0;
      border: 0;
      background: transparent;
      color: var(--text);
      outline: none;
    }
    input:disabled { opacity: 0.6; }
    .visibility-toggle {
      display: inline-grid;
      place-items: center;
      flex: none;
      inline-size: 2.5rem;
      block-size: 2.5rem;
      padding: 0;
      border: 0;
      border-radius: 0.625rem;
      background: transparent;
      color: var(--muted);
      cursor: pointer;
    }
    .visibility-toggle[hidden] { display: none; }
    .visibility-toggle svg { inline-size: 1.2rem; block-size: 1.2rem; }
    .primary-action {
      display: inline-flex;
      align-items: center;
      justify-content: center;
      inline-size: 100%;
      min-block-size: 3.125rem;
      padding: 0.75rem 1rem;
      border: 0;
      border-radius: 0.875rem;
      background: linear-gradient(135deg, var(--action), var(--action-end));
      color: var(--on-action);
      font-weight: 650;
      text-decoration: none;
      cursor: pointer;
      box-shadow: 0 6px 16px var(--action-soft);
    }
    .primary-action:disabled {
      background: var(--field-bg);
      color: var(--muted);
      border: 1px solid var(--line);
      box-shadow: none;
      cursor: not-allowed;
      font-variant-numeric: tabular-nums;
    }
    @media (hover: hover) {
      .visibility-toggle:hover { background: var(--action-soft); color: var(--action); }
      .primary-action:hover:not(:disabled) { filter: brightness(1.06); }
    }
    .visibility-toggle:active { background: var(--action-soft); }
    .primary-action:active:not(:disabled) { transform: scale(0.988); }
    .primary-action:focus-visible, .visibility-toggle:focus-visible {
      outline: 3px solid var(--action);
      outline-offset: 2px;
    }
    .feedback {
      margin: 0;
      padding: 0.625rem 0.875rem;
      border-radius: 0.75rem;
      background: var(--error-surface);
      color: var(--error);
      font-size: 0.875rem;
      font-weight: 500;
    }
    .password-row + .feedback { margin-block-start: 0.625rem; }
    .recovery-note {
      margin-block-start: 0.875rem;
      color: var(--muted);
      font-size: 0.8125rem;
      text-align: center;
    }
    @media (prefers-reduced-motion: no-preference) {
      .primary-action, .visibility-toggle { transition: transform 120ms ease-out, filter 120ms ease-out, background-color 120ms ease-out; }
    }
  `;

function authPage({ heading, description, content }) {
  return `<!doctype html>
<html lang="zh-CN">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <meta name="color-scheme" content="light dark">
  <title>${heading} · DSH 远程网关</title>
  <style>${AUTH_PAGE_STYLES}</style>
</head>
<body>
  <main class="auth-card">
    <header>
      <div class="brand">
        <span class="brand-mark" aria-hidden="true">${WHALE_GIRL_LOGO_SVG}</span>
        <span class="brand-pill">DSH 远程网关</span>
      </div>
      <h1>${heading}</h1>
      <p class="subtitle">${description}</p>
    </header>
    <div class="auth-content">${content}</div>
  </main>
</body>
</html>`;
}

const EYE_OPEN_SVG = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M2.5 12s3.5-6.5 9.5-6.5 9.5 6.5 9.5 6.5-3.5 6.5-9.5 6.5-9.5-6.5-9.5-6.5Z"/><circle cx="12" cy="12" r="2.75"/></svg>';
const EYE_CLOSED_SVG = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M3 3l18 18"/><path d="M10.6 10.6a2.75 2.75 0 0 0 3.8 3.8"/><path d="M9.9 5.7A9.7 9.7 0 0 1 12 5.5c6 0 9.5 6.5 9.5 6.5a15.3 15.3 0 0 1-3.3 4.1"/><path d="M6.3 6.3A15.4 15.4 0 0 0 2.5 12s3.5 6.5 9.5 6.5c1.5 0 2.9-.3 4.1-.9"/></svg>';

const PASSWORD_VISIBILITY_SCRIPT = `<script>
  (function () {
    const input = document.getElementById('pw');
    const toggle = document.getElementById('pwToggle');
    const eyeOpen = ${JSON.stringify(EYE_OPEN_SVG)};
    const eyeClosed = ${JSON.stringify(EYE_CLOSED_SVG)};
    toggle.addEventListener('click', function () {
      const reveal = input.type === 'password';
      input.type = reveal ? 'text' : 'password';
      toggle.innerHTML = reveal ? eyeClosed : eyeOpen;
      toggle.setAttribute('aria-label', reveal ? '隐藏口令' : '显示口令');
    });
    toggle.hidden = false;
  })();
</script>`;

function lockCountdownScript(lockedSec) {
  return `<script>
    (function () {
      const countdown = document.getElementById('lock-countdown');
      let remaining = ${lockedSec};
      const timer = setInterval(function () {
        remaining--;
        if (remaining <= 0) {
          clearInterval(timer);
          location.reload();
        } else {
          countdown.textContent = remaining;
        }
      }, 1000);
    })();
  </script>`;
}

function loginPage({ error, lockedSec = 0 } = {}) {
  const locked = lockedSec > 0;
  const wrongPassword = error === 'password';
  return authPage({
    heading: '口令登录',
    description: '输入网关访问口令，继续访问 DSH。',
    content: `
      <form class="auth-form" method="post" action="/__gw/login">
        ${locked ? '<p class="feedback" role="alert">尝试次数过多，登录已暂时锁定。请等待解锁后再试。</p>' : ''}
        ${error === 'unavailable' ? '<p class="feedback" role="alert">暂时无法登录。请确认电脑上的 DSH 已启动，再重试。</p>' : ''}
        <div>
          <label for="pw">网关访问口令</label>
          <div class="password-row${wrongPassword ? ' is-invalid' : ''}">
            <input id="pw" name="password" type="password" placeholder="请输入访问口令" autocomplete="current-password" autocapitalize="none" autocorrect="off" spellcheck="false" enterkeyhint="go" required${locked ? ' disabled' : ''}${wrongPassword ? ' aria-invalid="true" aria-describedby="password-error"' : ''}>
            ${locked ? '' : `<button type="button" class="visibility-toggle" id="pwToggle" aria-controls="pw" aria-label="显示口令" hidden>${EYE_OPEN_SVG}</button>`}
          </div>
          ${wrongPassword ? '<p class="feedback" id="password-error" role="alert">口令错误，请核对后重新输入。</p>' : ''}
        </div>
        <button type="submit" class="primary-action"${locked ? ' disabled' : ''}>${locked ? `已锁定 · <span id="lock-countdown">${lockedSec}</span> 秒` : '登录'}</button>
      </form>
      ${locked ? lockCountdownScript(lockedSec) : PASSWORD_VISIBILITY_SCRIPT}`,
  });
}

function pairErrorPage({ unavailable = false } = {}) {
  return authPage({
    heading: unavailable ? '配对暂不可用' : '配对二维码已失效',
    description: unavailable
      ? '请确认电脑上的 DSH 已启动，再刷新配对二维码并重新扫码。'
      : '这个二维码已过期或已被使用。请在电脑端刷新配对二维码，再用手机重新扫码。',
    content: `
      <a class="primary-action" href="/__gw/login">改用口令登录</a>
      ${unavailable ? '<p class="recovery-note">口令登录也需要电脑上的 DSH 正常运行。</p>' : ''}`,
  });
}

function readBody(req, limit = 4096) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let size = 0;
    req.on('data', (c) => {
      size += c.length;
      if (size > limit) {
        reject(new Error('body too large'));
        req.destroy();
        return;
      }
      chunks.push(c);
    });
    req.on('end', () => resolve(Buffer.concat(chunks).toString('utf8')));
    req.on('error', reject);
  });
}

/** 改写透传头: Host/Origin/Referer 指回 loopback 上游, 让 DSH 信任围栏放行. */
function upstreamHeaders(req, incomingHost) {
  const h = { ...req.headers };
  h.host = `${UP_HOST}:${UP_PORT}`;
  for (const k of ['origin', 'referer']) {
    if (typeof h[k] === 'string' && incomingHost) {
      h[k] = h[k].split(incomingHost).join(`${UP_HOST}:${UP_PORT}`);
    }
  }
  h['x-forwarded-host'] = incomingHost;
  h['x-forwarded-proto'] = isReqHttps(req) ? 'https' : 'http';
  // 内部头一律先剥离再由网关注入, 客户端无法冒充身份
  delete h[ADMIN_HEADER];
  delete h[CSRF_HEADER];
  delete h[AUTH_HEADER];
  const authType = credentialType(req);
  if (authType) h[AUTH_HEADER] = authType;
  delete h['proxy-authorization'];
  delete h['proxy-authenticate'];
  if (req.__gwInject) h['accept-encoding'] = 'identity';
  return h;
}

function proxyHttp(req, res) {
  const incomingHost = req.headers.host || '';
  const pathname = new URL(req.url || '/', 'http://x').pathname;
  const clientIp = getClientIp(req);
  const headersIn = upstreamHeaders(req, incomingHost);
  const reqCookies = parseCookies(req);
  let extraDshSetCookie = null;
  if (!reqCookies[DSH_COOKIE_NAME] && headersIn[AUTH_HEADER]) {
    const dsh = dshAuthCookieHeader();
    if (dsh) {
      const pair = dsh.split(';')[0];
      headersIn.cookie = headersIn.cookie ? `${headersIn.cookie}; ${pair}` : pair;
      extraDshSetCookie = dsh + (isReqHttps(req) ? '; Secure' : '');
    }
  }

  const opts = {
    host: UP_HOST,
    port: UP_PORT,
    method: req.method,
    path: req.url,
    headers: headersIn,
  };

  const up = http.request(opts, (upRes) => {
    let headers = { ...upRes.headers };
    if (upRes.statusCode >= 300 && upRes.statusCode < 400 && headers.location) {
      headers.location = headers.location.split(`${UP_HOST}:${UP_PORT}`).join(incomingHost);
    }
    if (extraDshSetCookie) {
      const prev = headers['set-cookie'];
      headers['set-cookie'] = Array.isArray(prev) ? [...prev, extraDshSetCookie] : prev ? [prev, extraDshSetCookie] : [extraDshSetCookie];
    }
    res.writeHead(upRes.statusCode || 200, headers);
    upRes.on('error', () => res.destroy());
    upRes.pipe(res);
  });

  // 上传可以在任意字节处断开。请求体流式转发，绝不整包缓存；客户端离开或
  // 上游失败时同时释放另一端，避免半开的连接和临时资源一直挂着。
  let settled = false;
  const fail = (err) => {
    if (settled) return;
    settled = true;
    console.error(`[gw] upstream error for ${req.url}:`, err.message);
    appendAccessLog({ ip: clientIp, method: req.method, path: pathname, status: 'UPSTREAM_ERROR', ua: req.headers['user-agent'] || '', note: err.message });
    if (!res.headersSent && !res.destroyed) {
      res.writeHead(502, { 'content-type': 'text/plain; charset=utf-8' });
      res.end(`gateway bad gateway: upstream ${UP_HOST}:${UP_PORT} unreachable\n`);
    } else if (!res.destroyed) {
      res.destroy();
    }
  };
  up.on('error', (err) => {
    fail(err);
  });
  up.on('response', () => { settled = true; });
  up.on('close', () => {
    if (!res.writableEnded && !res.destroyed) res.destroy();
  });
  res.on('close', () => {
    if (!res.writableEnded && !up.destroyed) up.destroy();
  });
  res.on('error', () => {
    if (!up.destroyed) up.destroy();
  });
  req.on('error', () => {
    if (!up.destroyed) up.destroy();
  });

  req.pipe(up);
}

function proxyUpgrade(req, socket, head) {
  const incomingHost = req.headers.host || '';
  const lines = [`${req.method} ${req.url} HTTP/${req.httpVersion}`];
  const h = upstreamHeaders(req, incomingHost);
  for (const [k, v] of Object.entries(h)) {
    if (Array.isArray(v)) {
      for (const item of v) lines.push(`${k}: ${item}`);
    } else if (v !== undefined) {
      lines.push(`${k}: ${v}`);
    }
  }
  const up = net.connect(UP_PORT, UP_HOST, () => {
    up.write(lines.join('\r\n') + '\r\n\r\n');
    if (head && head.length) up.write(head);
    socket.pipe(up);
    up.pipe(socket);
  });
  up.on('error', () => socket.destroy());
  socket.on('error', () => up.destroy());
}

let qrcodeLib = null;
async function qrPngBuffer(text) {
  if (!qrcodeLib) {
    try {
      const qm = await import('./node_modules/qrcode/lib/index.js');
      qrcodeLib = qm.default || qm;
    } catch {
      const qm = await import('qrcode');
      qrcodeLib = qm.default || qm;
    }
  }
  return qrcodeLib.toBuffer(text, { width: 360, margin: 2, errorCorrectionLevel: 'M' });
}

// ---- 响应辅助 ----
const HTML_SECURITY_HEADERS = {
  'x-content-type-options': 'nosniff',
  'referrer-policy': 'no-referrer',
  'x-frame-options': 'DENY',
  'content-security-policy':
    "default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; img-src 'self' data:; connect-src 'self'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'",
};

function sendJson(res, code, value) {
  res.writeHead(code, {
    'content-type': 'application/json; charset=utf-8',
    'cache-control': 'no-store',
    'x-content-type-options': 'nosniff',
    'referrer-policy': 'no-referrer',
  });
  res.end(JSON.stringify(value));
}

function sendHtml(res, code, html) {
  res.writeHead(code, {
    'content-type': 'text/html; charset=utf-8',
    'cache-control': 'no-store',
    ...HTML_SECURITY_HEADERS,
  });
  res.end(html);
}

function homeRedirect(req, res) {
  res.writeHead(303, {
    location: '/',
    'cache-control': 'no-store',
    'referrer-policy': 'no-referrer',
  });
  res.end();
}

// 受信任 Origin: 回环 + remotes.json 里精确配置的外网地址 (不再私网通吃)
/** 本次请求自身的 origin (网关在边缘直接收到原始 Host) */
function requestOrigin(req) {
  const host = String(req.headers.host || '').trim();
  if (!host) return null;
  return `${isReqHttps(req) ? 'https' : 'http'}://${host}`;
}

/** Origin/Referer 必须与本次请求同源; 无头 (curl / 脚本) 放行 */
function originAllowed(req) {
  const raw = req.headers.origin || req.headers.referer || '';
  if (!raw) return true;
  try {
    return new URL(raw).origin === requestOrigin(req);
  } catch {
    return false;
  }
}

/** 改动型端点必须带 x-gw-request: 1 (HTML 表单无法设置 -> 跨站 CSRF 直接失效) */
function csrfHeaderOk(req) {
  return String(req.headers[CSRF_HEADER] || '') === '1';
}

const MUTATING_GW_PATHS = new Set([
  '/__gw/pair/create',
  '/__gw/pair/cancel',
  '/__gw/password',
  '/__gw/devices/revoke',
  '/__gw/devices/update',
  '/__gw/config',
  '/__gw/admin/rotate-key',
  '/__gw/admin/reload',
  '/__gw/admin/revoke-sessions',
  '/__gw/notify/read',
  '/__gw/notify/bots',
  '/__gw/notify/bots/test',
]);

function readRemoteAddresses() {
  let contents;
  try {
    contents = fs.readFileSync(REMOTES_FILE, 'utf8');
  } catch (error) {
    if (error.code === 'ENOENT') return [];
    throw error;
  }
  const { remotes } = JSON.parse(contents);
  if (!Array.isArray(remotes)) throw new Error('Invalid remotes.json: expected remotes array');
  return remotes.filter(remote => typeof remote?.baseUrl === 'string' && remote.baseUrl.trim())
    .map(({ baseUrl, label }) => ({ baseUrl, label: typeof label === 'string' ? label : '' }));
}

// gw.sh appends logs and tunnel.url may still contain a previous tunnel's URL.
const runFile = promisify(execFile);
async function currentQuickTunnel(port) {
  const pidFile = path.join(DIR, 'tunnel.pid');
  try {
    const pid = (await fs.promises.readFile(pidFile, 'utf8')).trim();
    if (!/^[1-9]\d{0,9}$/.test(pid)) return null;
    const { stdout } = await runFile('ps', ['-p', pid, '-o', 'command='], { timeout: 1000 });
    const command = stdout.trim().match(/^(?:\S*\/)?cloudflared tunnel --url http:\/\/127\.0\.0\.1:(\d+)(?:\s|$)/);
    if (!command || Number(command[1]) !== port) return null;
    const { mtimeMs } = await fs.promises.stat(pidFile);
    const log = await fs.promises.open(path.join(DIR, 'tunnel.log'), 'r');
    try {
      const { size } = await log.stat();
      const buffer = Buffer.alloc(Math.min(size, 64 * 1024));
      await log.read(buffer, 0, buffer.length, size - buffer.length);
      for (const line of buffer.toString().split('\n').reverse()) {
        const match = line.match(/^(\S+)\s+INF\s+\|\s+(https:\/\/[a-z0-9-]+\.trycloudflare\.com)\s+\|/i);
        if (match) return Date.parse(match[1]) >= Math.floor(mtimeMs / 1000) * 1000 ? match[2] : null;
      }
    } finally {
      await log.close();
    }
  } catch (error) {
    // Missing files or an exited tunnel are normal when using a custom remote.
    if (error.code !== 'ENOENT' && error.code !== 1) console.warn('[gw] tunnel discovery:', error.message);
  }
  return null;
}

async function discoverAddresses({ address, port }) {
  const discovered = [];
  const wildcard = address === '0.0.0.0' || address === '::';
  if (!REQUIRE_HTTPS) {
    const hosts = new Set();
    for (const iface of Object.values(os.networkInterfaces()).flat()) {
      if (!iface || iface.internal || (!wildcard && iface.address !== address)) continue;
      const ip = iface.address;
      if (net.isIPv4(ip) && isPrivateLanIp(ip) && !ip.startsWith('169.254.')) hosts.add(ip);
      if (address !== '0.0.0.0' && net.isIPv6(ip) && /^f[cd]/i.test(ip)) hosts.add(`[${ip}]`);
    }
    for (const host of hosts) discovered.push({ baseUrl: `http://${host}:${port}`, label: '局域网' });
  }
  if (wildcard || address === '127.0.0.1') {
    const baseUrl = await currentQuickTunnel(port);
    if (baseUrl) discovered.push({ baseUrl, label: 'Quick Tunnel' });
  }
  return discovered;
}

function isTrustedOrigin(origin) {
  if (!origin) return false;
  try {
    const u = new URL(origin);
    const host = u.hostname;
    if (host === 'localhost' || host === '127.0.0.1' || host === '::1') return true;
    try {
      return readRemoteAddresses().some(({ baseUrl }) => new URL(baseUrl).origin === origin);
    } catch {}
  } catch {}
  return false;
}

/** 密钥/凭证总览: 只返回元信息, 绝不返回任何密钥或哈希值. */
function secretSummary() {
  const now = Date.now();
  let admin = { exists: false };
  try {
    const st = fs.statSync(ADMIN_FILE);
    admin = {
      exists: true,
      updatedAt: new Date(st.mtimeMs).toISOString(),
      ageDays: Math.floor((now - st.mtimeMs) / DAY_MS),
      mode: (st.mode & 0o777).toString(8),
    };
  } catch {}
  let password = { exists: false };
  try {
    const st = fs.statSync(HASH_FILE);
    password = { exists: true, updatedAt: new Date(st.mtimeMs).toISOString() };
  } catch {}
  const devices = loadDevices();
  let active = 0;
  let expired = 0;
  let revoked = 0;
  for (const d of devices) {
    const exp = Date.parse(d.expiresAt);
    if (d.status === 'revoked') revoked += 1;
    else if (d.status === 'expired' || !Number.isFinite(exp) || exp <= now) expired += 1;
    else active += 1;
  }
  let oldestIssuedAt = null;
  let lastSeenAt = null;
  for (const rec of sessions.values()) {
    if (!oldestIssuedAt || rec.createdAt < oldestIssuedAt) oldestIssuedAt = rec.createdAt;
    if (!lastSeenAt || rec.lastSeenAt > lastSeenAt) lastSeenAt = rec.lastSeenAt;
  }
  return {
    admin,
    password,
    sessions: {
      count: sessions.size,
      oldestIssuedAt,
      lastSeenAt,
      ttlHours: Math.round(SESSION_TTL_MS / 3600000),
    },
    devices: { active, expired, revoked, total: devices.length, ttlDays: gwConfig.deviceTtlDays },
    dshCosign: { ok: Boolean(refreshDshSecret()) },
    trustedProxies: TRUSTED_PROXIES,
    bind: BIND_HOST,
  };
}

function configPayload() {
  return {
    deviceTtlDays: gwConfig.deviceTtlDays,
    pairTtlSeconds: gwConfig.pairTtlSeconds,
  };
}

// ---- HTTP 服务核心路由调度 ----
const server = http.createServer(async (req, res) => {
  try {
    const url = new URL(req.url || '/', 'http://gw.invalid');
    const clientIp = getClientIp(req);
    const peer = peerIp(req);
    const ua = req.headers['user-agent'] || '';

    // 可选强制 HTTPS: 防止 FRP/裸端口把口令与 Cookie 明文暴露在公网
    if (REQUIRE_HTTPS && !isReqHttps(req) && !isLoopbackPeer(req)) {
      appendAccessLog({ ip: clientIp, method: req.method, path: url.pathname, status: 'INSECURE_REJECTED', ua, note: 'GW_REQUIRE_HTTPS=1' });
      sendHtml(res, 426, '<!doctype html><meta charset="utf-8"><title>需要 HTTPS</title><p style="font:14px -apple-system,sans-serif;padding:24px;line-height:1.6">此网关已启用强制 HTTPS：请通过 HTTPS 隧道（Cloudflare Tunnel / 反向代理）访问，避免口令与会话 Cookie 在公网明文传输。</p>');
      return;
    }

    // CORS 支持: 仅在受信任的 Origin 列表里才放行，杜绝泛反射
    if (url.pathname.startsWith('/__gw/')) {
      const origin = req.headers.origin;
      if (origin && isTrustedOrigin(origin)) {
        res.setHeader('Access-Control-Allow-Origin', origin);
        res.setHeader('Access-Control-Allow-Credentials', 'true');
        res.setHeader('Access-Control-Allow-Methods', 'GET, POST, OPTIONS');
        res.setHeader('Access-Control-Allow-Headers', `Content-Type, Authorization, ${ADMIN_HEADER}, ${CSRF_HEADER}`);
      }
      if (req.method === 'OPTIONS') {
        res.writeHead(origin && isTrustedOrigin(origin) ? 204 : 403);
        res.end();
        return;
      }
    }

    if (url.pathname === '/__gw/ping') {
      res.writeHead(req.method === 'HEAD' ? 204 : 405, { 'cache-control': 'no-store', allow: 'HEAD' });
      res.end();
      return;
    }

    const authType = credentialType(req);
    const authed = authType !== null;
    const canManage = authType === 'admin' || authType === 'session';
    if (url.pathname === '/__gw/remotes') {
      if (req.method !== 'GET') return sendJson(res, 405, { error: 'GET only' });
      if (!authed) return sendJson(res, 401, { error: 'gateway authentication required' });
      return sendJson(res, 200, { remotes: readRemoteAddresses(), discovered: await discoverAddresses(server.address()) });
    }
    if (url.pathname === '/__gw/access') {
      if (req.method !== 'GET') return sendJson(res, 405, { ok: false, error: 'GET only' });
      if (!authed) return sendJson(res, 401, { ok: false, code: 'AUTH_REQUIRED', error: 'gateway authentication required' });
      const cookies = parseCookies(req);
      let device = null;
      let expiresAt = null;
      if (authType === 'device') {
        const token = cookies[DEVICE_COOKIE_NAME] || '';
        const hit = token ? loadDevices().find((item) => item.tokenHash === hashToken(token)) : null;
        if (hit) {
          device = { id: hit.id, name: hit.name, label: hit.label || '', expiresAt: hit.expiresAt };
          expiresAt = hit.expiresAt;
        }
      } else if (authType === 'session') {
        const rec = sessions.get(hashToken(cookies[COOKIE_NAME] || ''));
        if (rec) expiresAt = new Date(rec.expiresAt).toISOString();
      }
      const upstreamUp = await upstreamReachable();
      sendJson(res, 200, {
        ok: true,
        authType,
        canManage,
        expiresAt,
        device,
        capabilities: {
          overview: true,
          readState: true,
          pairReceipt: true,
          deviceLabel: true,
          connectionHealth: true,
        },
        health: { upstream: upstreamUp ? 'up' : 'down', checkedAt: new Date().toISOString() },
      });
      return;
    }

    // 改动型管理端点: 同源校验 + 必须带自定义头 (HTML 表单无法设置 -> 跨站 CSRF 失效)
    if (req.method !== 'GET' && MUTATING_GW_PATHS.has(url.pathname)) {
      if (!originAllowed(req)) {
        appendAccessLog({ ip: clientIp, method: req.method, path: url.pathname, status: 'CSRF_REJECTED', ua, note: 'origin mismatch' });
        sendJson(res, 403, { ok: false, error: 'cross-origin request rejected' });
        return;
      }
      if (!csrfHeaderOk(req)) {
        appendAccessLog({ ip: clientIp, method: req.method, path: url.pathname, status: 'CSRF_REJECTED', ua, note: `missing ${CSRF_HEADER}` });
        sendJson(res, 403, { ok: false, error: `missing ${CSRF_HEADER}: 1 header` });
        return;
      }
    }

    // ==========================================
    // 任务进度 / 会话通知 (Cookie 鉴权, 由原生 APK 的登录态复用)
    // ==========================================
    if (url.pathname === '/__gw/notify/publish') {
      if (req.method !== 'POST') {
        sendJson(res, 405, { ok: false, error: 'POST only' });
        return;
      }
      if (authType !== 'admin') {
        sendJson(res, 403, { ok: false, error: 'loopback admin credential required' });
        return;
      }
      let payload;
      try {
        payload = JSON.parse(await readBody(req, 512 * 1024));
      } catch {
        sendJson(res, 400, { ok: false, error: 'invalid JSON body' });
        return;
      }
      if (Array.isArray(payload?.tasks)) {
        notificationTasks = normalizeNotificationTasks(payload.tasks);
        notificationTasksUpdatedAtMs = Date.now();
        const tasksJson = JSON.stringify(notificationTasks);
        if (tasksJson !== lastNotificationTasksJson) {
          lastNotificationTasksJson = tasksJson;
          persistNotificationTaskCache();
        } else {
          // 心跳也要让手机知道观察仍然新鲜，但任务没变时不必重复写盘。
          try { fs.utimesSync(NOTIFY_TASKS_CACHE_FILE, new Date(), new Date()); } catch {}
        }
      }
      const published = notificationStore.publish(payload?.events);
      broadcastNotificationEvents(published.events);
      botNotifier.scheduleEvents(published.events);
      sendJson(res, 200, {
        ok: true,
        added: published.added,
        duplicates: published.duplicates,
        latestSeq: published.latestSeq,
        tasks: notificationTasks.length,
      });
      return;
    }

    if (url.pathname === '/__gw/notify/snapshot') {
      if (req.method !== 'GET') {
        sendJson(res, 405, { ok: false, error: 'GET only' });
        return;
      }
      if (!authed) {
        sendJson(res, 401, { ok: false, error: 'notification authentication required' });
        return;
      }
      sendJson(res, 200, {
        ok: true,
        latestSeq: notificationStore.latestSeq(),
        oldestSeq: notificationStore.events[0]?.seq ?? null,
        events: notificationStore.recent(DEFAULT_NOTIFICATION_EVENT_LIMIT),
        ...notificationTaskSnapshot(),
        readEventIds: currentReadEventIds(req),
        generatedAt: new Date().toISOString(),
      });
      return;
    }

    if (url.pathname === '/__gw/notify/read') {
      if (req.method !== 'POST') {
        sendJson(res, 405, { ok: false, error: 'POST only' });
        return;
      }
      if (!authed) {
        sendJson(res, 401, { ok: false, code: 'AUTH_REQUIRED', error: 'notification authentication required' });
        return;
      }
      let payload;
      try { payload = JSON.parse(await readBody(req, 16 * 1024)); } catch {
        sendJson(res, 400, { ok: false, code: 'BAD_JSON', error: 'invalid JSON body' });
        return;
      }
      if (payload?.all !== true && !Array.isArray(payload?.eventIds)) {
        sendJson(res, 400, { ok: false, code: 'BAD_READ_REQUEST', error: 'eventIds or all:true required' });
        return;
      }
      sendJson(res, 200, { ok: true, readEventIds: markNotificationsRead(req, payload) });
      return;
    }

    if (url.pathname === '/__gw/notify/stream') {
      if (req.method !== 'GET') {
        sendJson(res, 405, { ok: false, error: 'GET only' });
        return;
      }
      if (!authed) {
        sendJson(res, 401, { ok: false, error: 'notification authentication required' });
        return;
      }
      openNotificationStream(req, res, url, clientIp, authType);
      return;
    }

    if (url.pathname === '/__gw/notify/bots') {
      if (!canManage) {
        sendJson(res, 403, { ok: false, error: 'password required', need: 'session', login: '/__gw/login' });
        return;
      }
      if (req.method === 'GET') {
        sendJson(res, 200, {
          ok: true,
          bots: botNotifier.publicConfig(),
          connectedClients: connectedNotificationClientCount(),
        });
        return;
      }
      if (req.method !== 'POST') {
        sendJson(res, 405, { ok: false, error: 'GET or POST only' });
        return;
      }
      let payload;
      try {
        payload = JSON.parse(await readBody(req, 32 * 1024));
      } catch {
        sendJson(res, 400, { ok: false, error: 'invalid JSON body' });
        return;
      }
      const updated = botNotifier.updateConfig(payload);
      if (!updated.ok) {
        sendJson(res, 400, { ok: false, error: updated.error });
        return;
      }
      if (updated.changes.length > 0) {
        appendAccessLog({
          ip: clientIp,
          method: 'POST',
          path: '/__gw/notify/bots',
          status: 'BOT_CONFIG_UPDATED',
          ua,
          note: updated.changes.join(', ').slice(0, 200),
        });
      }
      sendJson(res, 200, {
        ok: true,
        bots: updated.config,
        connectedClients: connectedNotificationClientCount(),
      });
      return;
    }

    if (url.pathname === '/__gw/notify/bots/test') {
      if (req.method !== 'POST') {
        sendJson(res, 405, { ok: false, error: 'POST only' });
        return;
      }
      if (!canManage) {
        sendJson(res, 403, { ok: false, error: 'password required', need: 'session', login: '/__gw/login' });
        return;
      }
      let payload = {};
      try {
        const raw = await readBody(req, 4 * 1024);
        if (raw.trim()) payload = JSON.parse(raw) || {};
      } catch {
        sendJson(res, 400, { ok: false, error: 'invalid JSON body' });
        return;
      }
      const channel = payload.channel === 'wecom' || payload.channel === 'dingtalk' ? payload.channel : 'all';
      const result = await botNotifier.testSend(channel);
      sendJson(res, result.ok ? 200 : 400, {
        ...result,
        connectedClients: connectedNotificationClientCount(),
      });
      return;
    }

    if (url.pathname.startsWith('/__gw/notify/')) {
      sendJson(res, 404, { ok: false, error: 'not found' });
      return;
    }

    // ==========================================
    // 公开端点 1: 一次性 Pairing Token 消费 (扫码配对)
    // 令牌是唯一可免输口令的凭证: 由已登录所有者签发, 一次性, 防重放
    // ==========================================
    if (url.pathname === '/__gw/pair') {
      if (req.method !== 'GET') {
        sendJson(res, 405, { ok: false, error: 'GET only' });
        return;
      }
      if (!refreshDshSecret()) {
        appendAccessLog({ ip: clientIp, method: 'GET', path: '/__gw/pair', status: 'PAIR_UNAVAILABLE', ua, note: 'dsh browser secret missing' });
        sendHtml(res, 503, pairErrorPage({ unavailable: true }));
        return;
      }
      const record = consumePairingToken(url.searchParams.get('t'));
      if (!record) {
        appendAccessLog({ ip: clientIp, method: 'GET', path: '/__gw/pair', status: 'PAIR_INVALID', ua, note: 'token expired or reused' });
        sendHtml(res, 400, pairErrorPage());
        return;
      }

      // 生成独立设备专属 Token (32 字节高熵随机器)
      const deviceRawToken = crypto.randomBytes(32).toString('base64url');
      const deviceId = 'dev_' + Date.now().toString(36) + Math.floor(Math.random() * 0x1000).toString(36);
      const deviceName = parseDeviceName(ua);
      const devices = loadDevices();
      const now = Date.now();
      const expiresAt = now + deviceTtlMs();

      devices.push({
        id: deviceId,
        name: deviceName,
        tokenHash: hashToken(deviceRawToken),
        createdIp: clientIp,
        createdAt: new Date(now).toISOString(),
        expiresAt: new Date(expiresAt).toISOString(),
        lastActiveAt: new Date(now).toISOString(),
        lastIp: clientIp,
        status: 'active',
        ua,
      });
      saveDevices(devices);
      const pairingAttempt = pairingAttempts.get(record.pairId);
      if (pairingAttempt) pairingAttempt.deviceId = deviceId;

      // 种入专属 HttpOnly 设备凭证 Cookie，并代签 DSH 访问凭证
      setDeviceCookies(res, deviceRawToken, expiresAt, isReqHttps(req));
      appendAccessLog({ ip: clientIp, method: 'GET', path: '/__gw/pair', status: 'PAIR_SUCCESS', ua, note: `paired device: ${deviceName} (${deviceId})` });
      homeRedirect(req, res);
      return;
    }

    // ==========================================
    // 管理端点 1: 签发一次性 Pairing Token (需有效凭证)
    // ==========================================
    if (url.pathname === '/__gw/pair/create') {
      if (req.method !== 'POST') {
        sendJson(res, 405, { ok: false, error: 'POST only' });
        return;
      }
      if (!canManage) {
        sendJson(res, 403, { ok: false, error: 'password required', need: 'session', login: '/__gw/login' });
        return;
      }
      const pairRec = createPairingToken();
      appendAccessLog({ ip: clientIp, method: 'POST', path: '/__gw/pair/create', status: 'PAIR_CREATED', ua });
      sendJson(res, 200, {
        ok: true,
        pairId: pairRec.pairId,
        token: pairRec.token,
        expiresAt: pairRec.expiresAt,
        ttlSeconds: gwConfig.pairTtlSeconds,
      });
      return;
    }

    if (url.pathname === '/__gw/pair/status') {
      if (req.method !== 'GET') {
        sendJson(res, 405, { ok: false, error: 'GET only' });
        return;
      }
      if (!canManage) {
        sendJson(res, 403, { ok: false, code: 'AUTH_REQUIRED', error: 'password required', need: 'session', login: '/__gw/login' });
        return;
      }
      const view = pairingAttemptView(String(url.searchParams.get('id') || ''));
      if (!view) {
        sendJson(res, 404, { ok: false, code: 'PAIR_UNKNOWN', error: '配对记录已失效，请生成新二维码' });
        return;
      }
      sendJson(res, 200, view);
      return;
    }

    if (url.pathname === '/__gw/pair/cancel') {
      if (req.method !== 'POST') {
        sendJson(res, 405, { ok: false, error: 'POST only' });
        return;
      }
      if (!canManage) {
        sendJson(res, 403, { ok: false, code: 'AUTH_REQUIRED', error: 'password required', need: 'session', login: '/__gw/login' });
        return;
      }
      let payload = {};
      try { payload = JSON.parse(await readBody(req)); } catch { payload = {}; }
      const attempt = cancelPairingAttempt(String(payload?.pairId || ''));
      if (!attempt) {
        sendJson(res, 404, { ok: false, code: 'PAIR_UNKNOWN', error: '配对记录已失效' });
        return;
      }
      sendJson(res, 200, pairingAttemptView(attempt.id));
      return;
    }

    // ==========================================
    // 设备管理 (查询 / 撤销单台 / 撤销全部)
    // ==========================================
    if (url.pathname === '/__gw/devices') {
      if (!canManage) {
        sendJson(res, 403, { ok: false, error: 'password required', need: 'session', login: '/__gw/login' });
        return;
      }
      // 脱敏输出，不泄露 tokenHash
      const devices = loadDevices().map(({ tokenHash, ...safe }) => safe);
      sendJson(res, 200, { ok: true, devices });
      return;
    }

    if (url.pathname === '/__gw/devices/update') {
      if (req.method !== 'POST') {
        sendJson(res, 405, { ok: false, error: 'POST only' });
        return;
      }
      if (!canManage) {
        sendJson(res, 403, { ok: false, code: 'AUTH_REQUIRED', error: 'password required', need: 'session', login: '/__gw/login' });
        return;
      }
      let body;
      try { body = JSON.parse(await readBody(req)); } catch {
        sendJson(res, 400, { ok: false, code: 'BAD_JSON', error: 'invalid JSON body' });
        return;
      }
      const deviceId = String(body?.deviceId || body?.id || '').trim();
      const label = String(body?.label ?? '').replace(/[\u0000-\u001F\u007F]/g, '').trim().slice(0, 60);
      const devices = loadDevices();
      const hit = devices.find((item) => item.id === deviceId);
      if (!hit) {
        sendJson(res, 404, { ok: false, code: 'DEVICE_NOT_FOUND', error: '设备不存在' });
        return;
      }
      hit.label = label;
      hit.labelUpdatedAt = new Date().toISOString();
      saveDevices(devices);
      appendAccessLog({ ip: clientIp, method: 'POST', path: '/__gw/devices/update', status: 'DEVICE_RENAMED', ua, note: `device ${deviceId}` });
      const { tokenHash, ...safe } = hit;
      sendJson(res, 200, { ok: true, device: safe });
      return;
    }

    if (url.pathname === '/__gw/devices/revoke') {
      if (req.method !== 'POST') {
        sendJson(res, 405, { ok: false, error: 'POST only' });
        return;
      }
      if (!canManage) {
        sendJson(res, 403, { ok: false, error: 'password required', need: 'session', login: '/__gw/login' });
        return;
      }
      let body = {};
      try { body = JSON.parse(await readBody(req)); } catch { body = {}; }
      const devices = loadDevices();
      const stamp = new Date().toISOString();
      let revoked = 0;
      if (body && body.all === true) {
        for (const d of devices) {
          if (d.status === 'active') {
            d.status = 'revoked';
            d.revokedAt = stamp;
            revoked += 1;
          }
        }
      } else {
        const deviceId = String((body && body.deviceId) || '').trim();
        if (!deviceId) {
          sendJson(res, 400, { ok: false, error: 'missing deviceId (或 {"all":true})' });
          return;
        }
        const hit = devices.find((d) => d.id === deviceId);
        if (hit && hit.status === 'active') {
          hit.status = 'revoked';
          hit.revokedAt = stamp;
          revoked = 1;
        }
      }
      if (revoked > 0) {
        saveDevices(devices);
        revalidateNotificationStreams();
      }
      appendAccessLog({ ip: clientIp, method: 'POST', path: '/__gw/devices/revoke', status: 'DEVICE_REVOKED', ua, note: `revoked ${revoked} device(s)` });
      sendJson(res, 200, { ok: true, revoked });
      return;
    }

    // ==========================================
    // 公开端点 2: 口令登录 (唯一的人工凭证入口)
    // ==========================================
    if (url.pathname === '/__gw/login') {
      if (req.method === 'POST') {
        const limit = checkLoginAllowed({ clientIp, peerIp: peer });
        if (!limit.allowed) {
          appendAccessLog({ ip: clientIp, method: 'POST', path: '/__gw/login', status: 'RATE_LIMIT', ua, note: `locked remain ${limit.remainSec}s (scope=${limit.scope})` });
          sendHtml(res, 429, loginPage({ lockedSec: limit.remainSec }));
          return;
        }

        let body = '';
        try { body = await readBody(req); } catch { res.writeHead(413); res.end(); return; }
        const pw = new URLSearchParams(body).get('password') || '';
        const ok = verifyPassword(pw, passwordHash);

        if (ok) {
          resetLoginFailure({ clientIp, peerIp: peer });
          if (!refreshDshSecret()) {
            appendAccessLog({ ip: clientIp, method: 'POST', path: '/__gw/login', status: 'LOGIN_NO_COSIGN', ua });
            sendHtml(res, 503, loginPage({ error: 'unavailable' }));
            return;
          }
          setLoginCookies(res, req, isReqHttps(req));
          appendAccessLog({ ip: clientIp, method: 'POST', path: '/__gw/login', status: 'LOGIN_OK', ua });
          homeRedirect(req, res);
        } else {
          recordLoginFailure({ clientIp, peerIp: peer });
          const afterLimit = checkLoginAllowed({ clientIp, peerIp: peer });
          const lockedSec = !afterLimit.allowed ? afterLimit.remainSec : 0;
          appendAccessLog({ ip: clientIp, method: 'POST', path: '/__gw/login', status: 'LOGIN_FAIL', ua, note: lockedSec > 0 ? `now locked ${lockedSec}s` : 'bad password' });
          sendHtml(res, 200, loginPage(lockedSec > 0 ? { lockedSec } : { error: 'password' }));
        }
        return;
      }

      if (authed) {
        homeRedirect(req, res);
        return;
      }

      const limit = checkLoginAllowed({ clientIp, peerIp: peer });
      sendHtml(res, 200, loginPage({ lockedSec: limit.allowed ? 0 : limit.remainSec }));
      return;
    }

    if (url.pathname === '/__gw/logout') {
      clearSessionCookie(res, req);
      appendAccessLog({ ip: clientIp, method: req.method, path: '/__gw/logout', status: 'LOGOUT', ua });
      sendHtml(res, 200, '<!doctype html><meta charset="utf-8"><title>已退出</title><p style="font:14px -apple-system,sans-serif;padding:24px">已退出登录。<a href="/__gw/login">重新登录</a></p>');
      return;
    }

    // ==========================================
    // 管理端点 2: 重设口令 (仅存 scrypt 哈希) / 读取配置
    // ==========================================
    if (url.pathname === '/__gw/password') {
      if (req.method !== 'POST') {
        sendJson(res, 405, { ok: false, error: 'POST only' });
        return;
      }
      if (!canManage) {
        sendJson(res, 403, { ok: false, error: 'password required', need: 'session', login: '/__gw/login' });
        return;
      }
      let body = '';
      try { body = await readBody(req); } catch { res.writeHead(413); res.end(); return; }
      let parsed = null;
      try { parsed = JSON.parse(body); } catch { parsed = null; }
      const pw = parsed ? String((parsed && parsed.password) || '') : (new URLSearchParams(body).get('password') || '');
      const revokeDevices = Boolean(parsed && parsed.revokeDevices === true);
      if (pw.length < 6 || pw.length > 128) {
        sendJson(res, 400, { ok: false, error: '口令长度需 6-128 位' });
        return;
      }
      persistPasswordHash(pw);
      const sessionsCleared = revokeAllSessions();
      let devicesRevoked = 0;
      if (revokeDevices) {
        const devices = loadDevices();
        const stamp = new Date().toISOString();
        for (const d of devices) {
          if (d.status === 'active') {
            d.status = 'revoked';
            d.revokedAt = stamp;
            devicesRevoked += 1;
          }
        }
        if (devicesRevoked > 0) saveDevices(devices);
      }
      revalidateNotificationStreams();
      appendAccessLog({
        ip: clientIp,
        method: 'POST',
        path: '/__gw/password',
        status: 'PASSWORD_CHANGED',
        ua,
        note: `sessions cleared: ${sessionsCleared}, devices revoked: ${devicesRevoked}`,
      });
      sendJson(res, 200, { ok: true, sessionsCleared, devicesRevoked });
      return;
    }

    if (url.pathname === '/__gw/config') {
      if (!canManage) {
        sendJson(res, 403, { ok: false, error: 'password required', need: 'session', login: '/__gw/login' });
        return;
      }
      if (req.method === 'POST') {
        let body = '';
        try { body = await readBody(req); } catch { res.writeHead(400); res.end(); return; }
        try {
          const parsed = JSON.parse(body) || {};
          const changes = [];
          if (parsed.deviceTtlDays !== undefined) {
            const ttl = Number(parsed.deviceTtlDays);
            if (!Number.isInteger(ttl) || ttl < 1 || ttl > 3650) {
              sendJson(res, 400, { ok: false, error: 'deviceTtlDays 需为 1-3650 的整数' });
              return;
            }
            gwConfig.deviceTtlDays = ttl;
            changes.push(`deviceTtlDays=${ttl}`);
          }
          if (parsed.pairTtlSeconds !== undefined) {
            const pair = Number(parsed.pairTtlSeconds);
            if (!Number.isInteger(pair) || pair < 30 || pair > 600) {
              sendJson(res, 400, { ok: false, error: 'pairTtlSeconds 需为 30-600 的整数' });
              return;
            }
            gwConfig.pairTtlSeconds = pair;
            changes.push(`pairTtlSeconds=${pair}`);
          }
          if (parsed.lanAuth !== undefined) {
            sendJson(res, 400, { ok: false, error: 'lanAuth 已废弃: 任何来源都必须通过口令或配对令牌校验' });
            return;
          }
          if (changes.length > 0) {
            saveConfig(gwConfig);
            appendAccessLog({ ip: clientIp, method: 'POST', path: '/__gw/config', status: 'CONFIG_UPDATED', ua, note: changes.join(', ') });
          }
        } catch {
          sendJson(res, 400, { ok: false, error: 'bad json' });
          return;
        }
      }
      sendJson(res, 200, { ok: true, config: configPayload() });
      return;
    }

    // ==========================================
    // 管理端点 3: 密钥/凭证总览与轮换
    // ==========================================
    if (url.pathname === '/__gw/admin/keys') {
      if (!canManage) {
        sendJson(res, 403, { ok: false, error: 'password required', need: 'session', login: '/__gw/login' });
        return;
      }
      sendJson(res, 200, { ok: true, ...secretSummary() });
      return;
    }

    if (url.pathname === '/__gw/admin/rotate-key') {
      if (req.method !== 'POST') {
        sendJson(res, 405, { ok: false, error: 'POST only' });
        return;
      }
      if (!canManage) {
        sendJson(res, 403, { ok: false, error: 'password required', need: 'session', login: '/__gw/login' });
        return;
      }
      rotateAdminKey();
      revalidateNotificationStreams();
      appendAccessLog({ ip: clientIp, method: 'POST', path: '/__gw/admin/rotate-key', status: 'KEY_ROTATED', ua });
      sendJson(res, 200, { ok: true, rotatedAt: new Date().toISOString() });
      return;
    }

    if (url.pathname === '/__gw/admin/reload') {
      if (req.method !== 'POST') {
        sendJson(res, 405, { ok: false, error: 'POST only' });
        return;
      }
      if (!canManage) {
        sendJson(res, 403, { ok: false, error: 'password required', need: 'session', login: '/__gw/login' });
        return;
      }
      const reloaded = [];
      gwConfig = loadConfig();
      reloaded.push('config');
      const nextHash = loadHash();
      if (nextHash) {
        passwordHash = nextHash;
        reloaded.push('password');
      }
      refreshDshSecret(true);
      reloaded.push('dsh-cosign');
      const sessionsCleared = revokeAllSessions();
      appendAccessLog({ ip: clientIp, method: 'POST', path: '/__gw/admin/reload', status: 'ADMIN_RELOAD', ua, note: `reloaded: ${reloaded.join(',')}; sessions cleared: ${sessionsCleared}` });
      sendJson(res, 200, { ok: true, reloaded, sessionsCleared });
      return;
    }

    if (url.pathname === '/__gw/admin/revoke-sessions') {
      if (req.method !== 'POST') {
        sendJson(res, 405, { ok: false, error: 'POST only' });
        return;
      }
      if (!canManage) {
        sendJson(res, 403, { ok: false, error: 'password required', need: 'session', login: '/__gw/login' });
        return;
      }
      const revoked = revokeAllSessions();
      revalidateNotificationStreams();
      appendAccessLog({ ip: clientIp, method: 'POST', path: '/__gw/admin/revoke-sessions', status: 'SESSIONS_REVOKED', ua, note: `revoked ${revoked} session(s)` });
      sendJson(res, 200, { ok: true, revoked });
      return;
    }

    // ==========================================
    // 管理端点 4: 审计日志 (最近 50 条)
    // ==========================================
    if (url.pathname === '/__gw/logs') {
      if (!canManage) {
        sendJson(res, 403, { ok: false, error: 'password required', need: 'session', login: '/__gw/login' });
        return;
      }
      let logs = [];
      try {
        if (fs.existsSync(ACCESS_LOG_FILE)) {
          const lines = fs.readFileSync(ACCESS_LOG_FILE, 'utf8').trim().split('\n').filter(Boolean);
          logs = lines.slice(-50).map((l) => {
            try { return JSON.parse(l); } catch { return { raw: l }; }
          }).reverse();
        }
      } catch (e) {
        console.error('[gw] read logs error:', e);
      }
      sendJson(res, 200, { ok: true, logs });
      return;
    }

    // ==========================================
    // 公开端点 3: 状态 (最小字段; 携带凭证时返回全量)
    // ==========================================
    if (url.pathname === '/__gw/status') {
      const base = { ok: true, listen: PORT, gatewayId: GATEWAY_ID, authed, authType, canManage, buildId: BUILD_ID, time: new Date().toISOString() };
      if (!canManage) {
        sendJson(res, 200, base);
        return;
      }
      const exposure = await checkPort3080Exposure();
      sendJson(res, 200, {
        ...base,
        upstream: `${UP_HOST}:${UP_PORT}`,
        bind: BIND_HOST,
        clientIp,
        peer: peer,
        isPrivateLan: isPrivateLanIp(clientIp),
        config: configPayload(),
        overlayCidrs: overlayCidrs(),
        requireHttps: REQUIRE_HTTPS,
        port3080Exposed: exposure.exposed,
        port3080CheckedIp: exposure.checkedIp,
        dshCosign: Boolean(refreshDshSecret()),
        sessions: sessions.size,
        devices: loadDevices().filter((d) => d.status === 'active').length,
        adminKeyPresent: Boolean(adminKey()),
      });
      return;
    }

    // ==========================================
    // 公开端点 4: 二维码图片
    // ==========================================
    if (url.pathname === '/__gw/qr') {
      const target = url.searchParams.get('u') || `http://${clientIp === 'unknown' ? '127.0.0.1' : clientIp}:${PORT}`;
      if (!/^https?:\/\/[^/]+(\/.*)?$/.test(target) || target.length > 512) {
        res.writeHead(400, { 'x-content-type-options': 'nosniff' });
        res.end('bad url');
        return;
      }
      try {
        const png = await qrPngBuffer(target);
        res.writeHead(200, { 'content-type': 'image/png', 'cache-control': 'no-store', 'content-length': png.length, 'x-content-type-options': 'nosniff' });
        res.end(png);
      } catch (e) {
        res.writeHead(500, { 'content-type': 'text/plain; charset=utf-8' });
        res.end('qr unavailable\n');
      }
      return;
    }

    // 管理面与浏览面分离: 插件控制面 (/api/gw/*) 只允许管理员级凭证。
    // 任务面板只需要只读 GET; 它们与设备本来就能看到的 DSH 页面内容同级。
    const deviceReadableGwApi = authType === 'device' && (
      (req.method === 'GET' && (url.pathname === '/api/gw/status' || url.pathname === '/api/gw/activity'))
      || (req.method === 'POST' && url.pathname === '/api/gw/notify/read')
    );
    if (url.pathname.startsWith('/api/gw/') && !canManage && !deviceReadableGwApi) {
      appendAccessLog({ ip: clientIp, method: req.method, path: url.pathname, status: 'DENIED', ua, note: 'device credential on plugin control plane' });
      sendJson(res, 403, { ok: false, error: 'password required', need: 'session', login: '/__gw/login' });
      return;
    }

    // 统一门禁: 其余一切 (含 DSH 页面、静态资源、API、WebSocket) 都必须持有有效凭证
    if (!authed) {
      if (url.pathname === '/' || url.pathname === '/index.html') {
        appendAccessLog({ ip: clientIp, method: req.method, path: url.pathname, status: 'AUTH_REQUIRED', ua });
        res.writeHead(303, { location: '/__gw/login', 'cache-control': 'no-store', 'referrer-policy': 'no-referrer' });
        res.end();
        return;
      }
      appendAccessLog({ ip: clientIp, method: req.method, path: url.pathname, status: 'DENIED', ua });
      deny(req, res);
      return;
    }

    proxyHttp(req, res);
  } catch (e) {
    if (!res.headersSent) res.writeHead(500);
    res.end('gateway error\n');
  }
});

server.on('upgrade', (req, socket, head) => {
  try {
    socket.on('error', () => {});
    if (!authenticated(req)) {
      try { socket.write('HTTP/1.1 401 Unauthorized\r\ncontent-length: 0\r\nconnection: close\r\n\r\n'); } catch {}
      socket.destroy();
      return;
    }
    proxyUpgrade(req, socket, head);
  } catch (e) {
    console.error('[gw-security] upgrade failed:', (e && e.message) || e);
    try { socket.destroy(); } catch {}
  }
});

server.on('clientError', (_err, socket) => socket.destroy());
server.listen(PORT, BIND_HOST, () => {
  console.log(`[gw] listen ${BIND_HOST}:${PORT} -> ${UP_HOST}:${UP_PORT} (uniform gate: login / pairing token / device credential)`);
  console.log(`[gw-security] ✓ 所有来源(含本机回环)都必须通过口令或配对令牌校验; 内部管理密钥: ${ADMIN_FILE}`);
});
// 网关没有守护进程: 任何漏网异常都只记录不退出, 避免一次坏请求变成停机
process.on('uncaughtException', (err) => {
  console.error('[gw-security] uncaughtException (kept alive):', (err && err.stack) || err);
  appendAccessLog({ ip: 'internal', method: '-', path: '-', status: 'UNCAUGHT', ua: '', note: String((err && err.message) || err).slice(0, 200) });
});
process.on('unhandledRejection', (reason) => {
  console.error('[gw-security] unhandledRejection (kept alive):', reason);
  appendAccessLog({ ip: 'internal', method: '-', path: '-', status: 'UNHANDLED_REJECTION', ua: '', note: String((reason && reason.message) || reason).slice(0, 200) });
});
process.on('SIGTERM', () => {
  botNotifier.dispose();
  for (const stream of [...notificationStreams]) closeNotificationStream(stream);
  server.close(() => process.exit(0));
});
