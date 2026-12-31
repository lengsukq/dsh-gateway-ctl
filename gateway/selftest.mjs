// DSH 远程网关自检 (零依赖): node gateway/selftest.mjs
// 在临时 GW_DIR + 随机端口 + 假 upstream 上验证"统一门禁 / 持久化凭证 / 设备到期"的全部断言。
// 任何一条失败都会以非零状态退出, 便于 CI 或部署前手工跑一遍。
import { spawn } from 'node:child_process';
import http from 'node:http';
import net from 'node:net';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import crypto from 'node:crypto';

const GATEWAY = fileURLToPath(new URL('./gateway.mjs', import.meta.url));
const results = [];
let failed = 0;

function check(name, ok, detail = '') {
  results.push({ name, ok: Boolean(ok), detail });
  if (!ok) failed += 1;
  const mark = ok ? '\x1b[32m✓\x1b[0m' : '\x1b[31m✗\x1b[0m';
  console.log(`${mark} ${name}${ok || !detail ? '' : `\n    ${detail}`}`);
}

function freePort() {
  return new Promise((resolve, reject) => {
    const srv = net.createServer();
    srv.once('error', reject);
    srv.listen(0, '127.0.0.1', () => {
      const { port } = srv.address();
      srv.close(() => resolve(port));
    });
  });
}

function startUpstream() {
  return new Promise((resolve) => {
    const server = http.createServer((req, res) => {
      if (req.url === '/__upload') {
        const hash = crypto.createHash('sha256');
        let size = 0;
        req.on('data', (chunk) => { size += chunk.length; hash.update(chunk); });
        req.on('end', () => {
          res.writeHead(200, { 'content-type': 'application/json; charset=utf-8' });
          res.end(JSON.stringify({
            size,
            sha256: hash.digest('hex'),
            contentLength: req.headers['content-length'] || null,
            transferEncoding: req.headers['transfer-encoding'] || null,
          }));
        });
        req.on('error', () => res.destroy());
        return;
      }
      res.writeHead(200, { 'content-type': 'text/plain; charset=utf-8' });
      res.end(`UPSTREAM_OK ${req.url}`);
    });
    server.listen(0, '127.0.0.1', () => resolve({ server, port: server.address().port }));
  });
}

function startGateway(dir, port, upstreamPort, bind = '127.0.0.1') {
  const child = spawn(process.execPath, [GATEWAY], {
    env: { ...process.env, GW_BIND: bind, GW_REQUIRE_HTTPS: '0', GW_DIR: dir, GW_PORT: String(port), GW_UPSTREAM_PORT: String(upstreamPort), GW_BUILD_ID: 'selftest-build' },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  const state = { child, out: '' };
  child.stdout.on('data', (d) => { state.out += String(d); });
  child.stderr.on('data', (d) => { state.out += String(d); });
  return state;
}

async function waitForGateway(port, state, timeoutMs = 8000) {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    if (state && state.child.exitCode !== null) throw new Error(`gateway exited early:\n${state.out}`);
    try {
      const res = await fetch(`http://127.0.0.1:${port}/__gw/status`, { redirect: 'manual' });
      if (res.ok) return;
    } catch {
      /* not up yet */
    }
    await new Promise((r) => setTimeout(r, 120));
  }
  throw new Error(`gateway did not answer on :${port}\n${state ? state.out : ''}`);
}

function stopGateway(state) {
  return new Promise((resolve) => {
    if (!state || state.child.exitCode !== null) {
      resolve();
      return;
    }
    state.child.once('exit', () => resolve());
    state.child.kill('SIGTERM');
    setTimeout(() => {
      try { state.child.kill('SIGKILL'); } catch {}
    }, 2000).unref();
  });
}

async function call(port, method, pathname, options = {}) {
  const headers = { ...(options.headers || {}) };
  if (options.cookie) headers.cookie = options.cookie;
  if (method !== 'GET' && !options.noCsrf && !headers['x-gw-request']) headers['x-gw-request'] = '1';
  if (options.body !== undefined && !headers['content-type']) headers['content-type'] = 'application/json';
  const res = await fetch(`http://127.0.0.1:${port}${pathname}`, {
    method,
    headers,
    body: options.body,
    redirect: 'manual',
  });
  const text = await res.text();
  const setCookies = typeof res.headers.getSetCookie === 'function' ? res.headers.getSetCookie() : [];
  return { status: res.status, headers: res.headers, text, setCookies };
}

function pickCookie(setCookies, name) {
  for (const raw of setCookies) {
    const first = raw.split(';')[0];
    const eq = first.indexOf('=');
    if (eq < 0) continue;
    if (first.slice(0, eq).trim() === name) return first.trim();
  }
  return '';
}

function upgradeAttempt(port, headers) {
  return new Promise((resolve) => {
    const req = http.request({
      host: '127.0.0.1',
      port,
      path: '/',
      headers: {
        Connection: 'Upgrade',
        Upgrade: 'websocket',
        'Sec-WebSocket-Key': 'dGhlIHNhbXBsZSBub25jZQ==',
        'Sec-WebSocket-Version': '13',
        ...headers,
      },
    });
    req.on('response', (res) => resolve(res.statusCode));
    req.on('upgrade', (res, socket) => {
      socket.destroy();
      resolve(res.statusCode);
    });
    req.on('error', () => resolve(0));
    req.end();
  });
}

async function openSse(port, pathname, cookie) {
  const controller = new AbortController();
  const response = await fetch(`http://127.0.0.1:${port}${pathname}`, {
    headers: { cookie },
    signal: controller.signal,
  });
  const reader = response.body.getReader();
  const decoder = new TextDecoder();
  let buffer = '';
  let done = false;

  async function next(timeoutMs = 4000) {
    const deadline = Date.now() + timeoutMs;
    for (;;) {
      const boundary = buffer.indexOf('\n\n');
      if (boundary >= 0) {
        const block = buffer.slice(0, boundary);
        buffer = buffer.slice(boundary + 2);
        const event = { event: 'message', id: '', data: null };
        const dataLines = [];
        let hasFields = false;
        for (const line of block.split('\n')) {
          if (line.startsWith('event:')) { event.event = line.slice(6).trim(); hasFields = true; }
          else if (line.startsWith('id:')) { event.id = line.slice(3).trim(); hasFields = true; }
          else if (line.startsWith('data:')) { dataLines.push(line.slice(5).trimStart()); hasFields = true; }
        }
        if (!hasFields) continue;
        if (event.event === 'retry') continue;
        const text = dataLines.join('\n');
        try { event.data = JSON.parse(text); } catch { event.data = text; }
        return event;
      }
      if (done) return { done: true };
      const remaining = deadline - Date.now();
      if (remaining <= 0) throw new Error('SSE wait timeout');
      const chunk = await Promise.race([
        reader.read(),
        new Promise((_, reject) => setTimeout(() => reject(new Error('SSE wait timeout')), remaining)),
      ]);
      if (chunk.done) { done = true; continue; }
      buffer += decoder.decode(chunk.value, { stream: true });
    }
  }

  return { response, next, close: () => controller.abort() };
}

function readJson(file, fallback = null) {
  try {
    return JSON.parse(fs.readFileSync(file, 'utf8'));
  } catch {
    return fallback;
  }
}

const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'gw-selftest-'));
const port = await freePort();
const upstream = await startUpstream();
let gw = null;

// 预置 config.json: 故意写 lanAuth:false, 验证它已完全失效
fs.writeFileSync(
  path.join(dir, 'config.json'),
  JSON.stringify({ lanAuth: false, deviceTtlDays: 365, pairTtlSeconds: 90 }, null, 2) + '\n',
  { mode: 0o600 },
);

try {
  gw = startGateway(dir, port, upstream.port);
  await waitForGateway(port, gw);

  const bootLog = gw.out;
  const password = (bootLog.match(/FIRST_START_PASSWORD=([A-Za-z0-9]+)/) || [])[1] || '';
  const adminKeyPath = path.join(dir, '.gw_admin');
  const adminKey = fs.readFileSync(adminKeyPath, 'utf8').trim();
  const admin = { 'x-gw-admin': adminKey };

  check('首次启动生成随机口令', password.length >= 12, bootLog);
  check('内部管理密钥文件存在且 0600', fs.existsSync(adminKeyPath) && (fs.statSync(adminKeyPath).mode & 0o777) === 0o600, adminKeyPath);

  // 1) 公开状态只给最小字段
  const status = await call(port, 'GET', '/__gw/status');
  const statusBody = JSON.parse(status.text);
  check('公开 /__gw/status 仅最小字段', status.status === 200 && statusBody.ok === true && typeof statusBody.gatewayId === 'string' && statusBody.gatewayId.length === 32 && !('upstream' in statusBody) && !('clientIp' in statusBody) && !('config' in statusBody), status.text);

  // 2) 回环无凭证 = 拒绝 (核心回归: 修复前 200)
  const cfgNoAuth = await call(port, 'GET', '/__gw/config');
  check('回环无凭证 /__gw/config → 403', cfgNoAuth.status === 403, `${cfgNoAuth.status} ${cfgNoAuth.text}`);

  // 3) 内部管理密钥可用
  const cfgAdmin = await call(port, 'GET', '/__gw/config', { headers: admin });
  const cfgAdminBody = JSON.parse(cfgAdmin.text);
  check('内部密钥 /__gw/config → 200', cfgAdmin.status === 200 && cfgAdminBody.config.deviceTtlDays === 365, cfgAdmin.text);

  const statusAdmin = await call(port, 'GET', '/__gw/status', { headers: admin });
  const statusAdminBody = JSON.parse(statusAdmin.text);
  check('全量状态带 buildId / canManage', statusAdminBody.buildId === 'selftest-build' && statusAdminBody.canManage === true, statusAdmin.text);

  // 4) 设备列表: 无凭证 403, 有凭证且无 tokenHash
  const devNoAuth = await call(port, 'GET', '/__gw/devices');
  const devAdmin = await call(port, 'GET', '/__gw/devices', { headers: admin });
  check('无凭证 /__gw/devices → 403', devNoAuth.status === 403, String(devNoAuth.status));
  check('有密钥 /__gw/devices → 200 且不含 tokenHash', devAdmin.status === 200 && !devAdmin.text.includes('tokenHash'), devAdmin.text.slice(0, 160));

  // 5) 页面门禁
  const rootNoAuth = await call(port, 'GET', '/');
  check('无凭证 / → 303 /__gw/login', rootNoAuth.status === 303 && rootNoAuth.headers.get('location') === '/__gw/login', `${rootNoAuth.status} ${rootNoAuth.headers.get('location')}`);

  // 6) 伪造转发头不能换到任何特权 (凭证不看 IP)
  const rootSpoof = await call(port, 'GET', '/', { headers: { 'cf-connecting-ip': '203.0.113.7', 'x-forwarded-for': '10.0.111.99' } });
  check('伪造 cf-connecting-ip / XFF 仍被拦', rootSpoof.status === 303 && rootSpoof.headers.get('location') === '/__gw/login', String(rootSpoof.status));

  // 7) 口令登录 (错误 → 正确)
  const badLogin = await call(port, 'POST', '/__gw/login', { body: 'password=nope', headers: { 'content-type': 'application/x-www-form-urlencoded' } });
  const okLogin = await call(port, 'POST', '/__gw/login', { body: `password=${encodeURIComponent(password)}`, headers: { 'content-type': 'application/x-www-form-urlencoded' } });
  const sessionCookie = pickCookie(okLogin.setCookies, 'gw_session');
  const dshCookie = pickCookie(okLogin.setCookies, 'dsh-auth-' + 'x');
  const hasCosign = okLogin.setCookies.some((c) => c.startsWith('dsh-auth-'));
  check('错误口令返回登录页', badLogin.status === 200 && badLogin.text.includes('口令错误'), String(badLogin.status));
  check('正确口令 → 303 / 且 URL 不含 token=', okLogin.status === 303 && okLogin.headers.get('location') === '/', `${okLogin.status} ${okLogin.headers.get('location')}`);
  check('登录同时代签 DSH Cookie', hasCosign && !dshCookie, okLogin.setCookies.map((c) => c.split('=')[0]).join(','));

  // 8) 会话放行 + 代理
  const rootAuthed = await call(port, 'GET', '/', { cookie: sessionCookie });
  const proxiedApi = await call(port, 'GET', '/api/gw/status', { cookie: sessionCookie });
  check('会话 Cookie 放行页面', rootAuthed.status === 200 && rootAuthed.text.includes('UPSTREAM_OK'), `${rootAuthed.status} ${rootAuthed.text.slice(0, 60)}`);
  check('缺失 DSH Cookie 时自动补签', rootAuthed.setCookies.some((c) => c.startsWith('dsh-auth-')), rootAuthed.setCookies.join(','));
  check('会话 Cookie 放行 /api 代理', proxiedApi.status === 200, String(proxiedApi.status));

  const uploadBody = crypto.randomBytes(2 * 1024 * 1024 + 137);
  const uploadHash = crypto.createHash('sha256').update(uploadBody).digest('hex');
  const uploadRes = await fetch(`http://127.0.0.1:${port}/__upload`, {
    method: 'POST',
    headers: { cookie: sessionCookie, 'content-type': 'application/octet-stream' },
    body: uploadBody,
  });
  const uploadReply = await uploadRes.json();
  check('上传正文按字节透传', uploadRes.status === 200 && uploadReply.size === uploadBody.length && uploadReply.sha256 === uploadHash, JSON.stringify(uploadReply));
  const uploadChunked = await new Promise((resolve, reject) => {
    const request = http.request({
      host: '127.0.0.1', port, path: '/__upload', method: 'POST',
      headers: { cookie: sessionCookie, 'content-type': 'multipart/form-data; boundary=gw-selftest', 'transfer-encoding': 'chunked' },
    }, (response) => {
      let text = '';
      response.on('data', (chunk) => { text += chunk; });
      response.on('end', () => resolve({ status: response.statusCode, body: JSON.parse(text) }));
    });
    request.on('error', reject);
    for (let offset = 0; offset < uploadBody.length; offset += 64 * 1024) {
      request.write(uploadBody.subarray(offset, Math.min(offset + 64 * 1024, uploadBody.length)));
    }
    request.end();
  });
  check('分块上传保留边界与长度', uploadChunked.status === 200 && uploadChunked.body.sha256 === uploadHash && uploadChunked.body.contentLength === null && uploadChunked.body.transferEncoding === 'chunked', JSON.stringify(uploadChunked.body));

  // 9) sessions.json 只存哈希
  const sessionsFile = path.join(dir, 'sessions.json');
  const sessionsRaw = fs.readFileSync(sessionsFile, 'utf8');
  const sessionToken = sessionCookie.split('=')[1];
  const sessionsParsed = JSON.parse(sessionsRaw);
  check('sessions.json 不保存原始 Cookie', !sessionsRaw.includes(sessionToken) && sessionsParsed.sessions.length >= 1, sessionsRaw.slice(0, 200));
  check('sessions.json 为 0600', (fs.statSync(sessionsFile).mode & 0o777) === 0o600, String(fs.statSync(sessionsFile).mode & 0o777));

  // 10) 重启后会话仍有效 (持久化)
  const localOnly = await call(port, 'GET', '/__gw/remotes', { cookie: sessionCookie });
  check('回环监听不公布局域网地址', localOnly.text === JSON.stringify({ remotes: [], discovered: [] }), localOnly.text);
  await stopGateway(gw);
  gw = startGateway(dir, port, upstream.port, '0.0.0.0');
  await waitForGateway(port, gw);
  const adminKeyAfterRestart = fs.readFileSync(adminKeyPath, 'utf8').trim();
  const statusAfterRestart = JSON.parse((await call(port, 'GET', '/__gw/status')).text);
  const rootAfterRestart = await call(port, 'GET', '/', { cookie: sessionCookie });
  check('网关重启后会话仍有效', rootAfterRestart.status === 200 && rootAfterRestart.text.includes('UPSTREAM_OK'), `${rootAfterRestart.status}`);
  check('内部管理密钥与 gatewayId 跨重启保持不变', adminKeyAfterRestart === adminKey && statusAfterRestart.gatewayId === statusBody.gatewayId, adminKeyAfterRestart.slice(0, 6));

  // 11) 配对令牌: 创建 → 消费 → 重放
  const pairCreate = await call(port, 'POST', '/__gw/pair/create', { headers: admin });
  const pairCreated = JSON.parse(pairCreate.text);
  const pairToken = pairCreated.token;
  const pairUse = await call(port, 'GET', `/__gw/pair?t=${encodeURIComponent(pairToken)}`);
  const deviceCookie = pickCookie(pairUse.setCookies, 'gw_device');
  const pairReplay = await call(port, 'GET', `/__gw/pair?t=${encodeURIComponent(pairToken)}`);
  check('配对令牌签发 (POST + 密钥)', pairCreate.status === 200 && typeof pairToken === 'string' && pairToken.length >= 32, pairCreate.text);
  check('扫码消费 → 303 / 并种设备凭证', pairUse.status === 303 && pairUse.headers.get('location') === '/' && deviceCookie.startsWith('gw_device='), `${pairUse.status} ${deviceCookie.slice(0, 20)}`);
  check('配对令牌重放 → 400', pairReplay.status === 400, String(pairReplay.status));
  const pairStatus = await call(port, 'GET', `/__gw/pair/status?id=${encodeURIComponent(pairCreated.pairId || '')}`, { headers: admin });
  const pairStatusBody = JSON.parse(pairStatus.text);
  check('配对回执确认设备与有效期', pairStatus.status === 200 && pairStatusBody.status === 'paired' && typeof pairStatusBody.device?.id === 'string' && typeof pairStatusBody.device?.expiresAt === 'string', pairStatus.text);
  const pairCancelled = await call(port, 'POST', '/__gw/pair/create', { headers: admin });
  const pairCancelledBody = JSON.parse(pairCancelled.text);
  const pairCancel = await call(port, 'POST', '/__gw/pair/cancel', { headers: admin, body: JSON.stringify({ pairId: pairCancelledBody.pairId }) });
  const cancelledUse = await call(port, 'GET', `/__gw/pair?t=${encodeURIComponent(pairCancelledBody.token || '')}`);
  check('作废二维码立即失效', JSON.parse(pairCancel.text).status === 'cancelled' && cancelledUse.status === 400, `${pairCancel.text} / ${cancelledUse.status}`);
  check('配对记录要求管理凭证', (await call(port, 'GET', `/__gw/pair/status?id=${encodeURIComponent(pairCreated.pairId || '')}`)).status === 403);
  const accessDevice = await call(port, 'GET', '/__gw/access', { cookie: deviceCookie });
  const accessDeviceBody = JSON.parse(accessDevice.text);
  check('连接摘要识别扫码设备且不返回凭证', accessDevice.status === 200 && accessDeviceBody.canManage === false && accessDeviceBody.device?.id === pairStatusBody.device?.id && !accessDevice.text.includes(deviceCookie.split('=')[1]), accessDevice.text.slice(0, 300));
  check('连接摘要要求登录且报告上游', (await call(port, 'GET', '/__gw/access')).status === 401 && accessDeviceBody.health?.upstream === 'up', accessDevice.text.slice(0, 200));
  const renameDevice = await call(port, 'POST', '/__gw/devices/update', { headers: admin, body: JSON.stringify({ deviceId: pairStatusBody.device?.id, label: '我的随身设备' }) });
  const listedRenamed = await call(port, 'GET', '/__gw/devices', { headers: admin });
  check('设备备注只改标签并可读回', renameDevice.status === 200 && JSON.parse(renameDevice.text).device?.label === '我的随身设备' && JSON.parse(listedRenamed.text).devices.some((d) => d.id === pairStatusBody.device?.id && d.label === '我的随身设备'), renameDevice.text);

  const ping = await call(port, 'HEAD', '/__gw/ping');
  check('公开 HEAD ping → 204', ping.status === 204 && !ping.text && ping.headers.get('cache-control') === 'no-store', String(ping.status));
  check('GET ping → 405', (await call(port, 'GET', '/__gw/ping')).status === 405);
  fs.writeFileSync(path.join(dir, 'tunnel.url'), 'https://old.trycloudflare.com');
  fs.writeFileSync(path.join(dir, 'tunnel.pid'), String(process.pid));
  fs.writeFileSync(path.join(dir, 'tunnel.log'), `${new Date().toISOString()} INF | https://old.trycloudflare.com |\n`);
  const emptyRemotes = await call(port, 'GET', '/__gw/remotes', { cookie: sessionCookie });
  const privateHosts = new Set(Object.values(os.networkInterfaces()).flat()
    .filter(i => !i.internal && i.family === 'IPv4' && /^(10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.|100\.(6[4-9]|[7-9]\d|1[01]\d|12[0-7])\.)/.test(i.address))
    .map(i => i.address));
  const discovered = [...privateHosts].map(host => ({ baseUrl: `http://${host}:${port}`, label: '局域网' }));
  check('发现地址与配置分离，排除失效隧道', emptyRemotes.status === 200 && emptyRemotes.text === JSON.stringify({ remotes: [], discovered }), emptyRemotes.text);
  const origin = discovered[0]?.baseUrl || 'https://old.trycloudflare.com';
  check('发现地址不授予 CORS', (await call(port, 'OPTIONS', '/__gw/remotes', { headers: { origin } })).status === 403);
  const address = { baseUrl: 'https://gateway.example.org', label: '测试' };
  fs.writeFileSync(path.join(dir, 'remotes.json'), JSON.stringify({ remotes: [{ ...address, id: 'private' }] }));
  check('无凭证 remotes → 401', (await call(port, 'GET', '/__gw/remotes')).status === 401);
  check('POST remotes → 405', (await call(port, 'POST', '/__gw/remotes', { cookie: deviceCookie })).status === 405);
  const deviceRemotes = await call(port, 'GET', '/__gw/remotes', { cookie: deviceCookie });
  check('设备凭证只获取地址和标签', deviceRemotes.status === 200 && deviceRemotes.text === JSON.stringify({ remotes: [address], discovered }), deviceRemotes.text);

  const deviceRoot = await call(port, 'GET', '/', { cookie: deviceCookie });
  check('设备凭证放行页面', deviceRoot.status === 200, String(deviceRoot.status));

  // 最小权限: 扫码设备只能浏览, 管理面必须口令会话
  const devListAsDevice = await call(port, 'GET', '/__gw/devices', { cookie: deviceCookie });
  check('设备凭证访问设备管理 → 403 need session', devListAsDevice.status === 403 && devListAsDevice.text.includes('password required'), `${devListAsDevice.status} ${devListAsDevice.text}`);
  const devPwAsDevice = await call(port, 'POST', '/__gw/password', { cookie: deviceCookie, body: JSON.stringify({ password: 'device-cannot-change' }) });
  check('设备凭证改口令 → 403', devPwAsDevice.status === 403, String(devPwAsDevice.status));
  const devStatus = await call(port, 'GET', '/__gw/status', { cookie: deviceCookie });
  const devStatusBody = JSON.parse(devStatus.text);
  check('设备凭证只拿到最小状态且 canManage=false', devStatusBody.canManage === false && devStatusBody.authType === 'device' && !('upstream' in devStatusBody), devStatus.text);
  const sessList = await call(port, 'GET', '/__gw/devices', { cookie: sessionCookie });
  check('口令会话访问设备管理 → 200', sessList.status === 200, String(sessList.status));
  const proxiedAsDevice = await call(port, 'GET', '/api/gw/status', { cookie: deviceCookie });
  check('设备凭证只读 /api/gw/status 放行', proxiedAsDevice.status === 200, String(proxiedAsDevice.status));
  const activityAsDevice = await call(port, 'GET', '/api/gw/activity', { cookie: deviceCookie });
  check('设备凭证只读 /api/gw/activity 放行', activityAsDevice.status === 200, String(activityAsDevice.status));
  const controlAsDevice = await call(port, 'POST', '/api/gw/control', { cookie: deviceCookie, body: JSON.stringify({ action: 'status' }) });
  check('设备凭证仍不能调用 /api/gw/* 管理 API', controlAsDevice.status === 403, String(controlAsDevice.status));

  // 11b) 任务快照与通知流
  const noAuthSnapshot = await call(port, 'GET', '/__gw/notify/snapshot');
  check('通知快照要求登录', noAuthSnapshot.status === 401, String(noAuthSnapshot.status));
  const sessionPublish = await call(port, 'POST', '/__gw/notify/publish', {
    cookie: sessionCookie,
    body: JSON.stringify({ events: [] }),
  });
  check('通知 publish 只允许回环管理员', sessionPublish.status === 403, String(sessionPublish.status));

  const sampleTask = {
    sessionId: 's-demo', title: '演示会话', workspace: 'project', state: 'needs_input',
    pendingKinds: ['question'], turn: 2, step: 1, tool: 'bash',
    startedAt: new Date(Date.now() - 2000).toISOString(), updatedAt: new Date().toISOString(),
    outcome: null, finishedAt: null, lastReply: '已修复通知标题。',
    ignored: 'must-not-reach-clients',
  };
  const sampleEvents = [
    {
      eventId: 'evt-1', kind: 'needs_input', pendingKinds: ['approval'],
      sessionId: 's-demo', sessionTitle: '演示会话', workspace: 'project',
      summary: '等待你批准操作', createdAt: new Date().toISOString(),
    },
    {
      eventId: 'evt-2', kind: 'session_finished', outcome: 'completed',
      sessionId: 's-other', sessionTitle: '另一个会话',
      summary: '会话已完成', createdAt: new Date().toISOString(),
      lastReply: '验证已通过，并补充了回归测试。',
    },
  ];
  const published = await call(port, 'POST', '/__gw/notify/publish', {
    headers: admin,
    body: JSON.stringify({ tasks: [sampleTask], events: sampleEvents }),
  });
  const publishedBody = JSON.parse(published.text);
  check('管理员可发布任务快照与通知', published.status === 200 && publishedBody.ok === true && publishedBody.added === 2 && publishedBody.latestSeq === 2, published.text);
  const duplicatePublish = await call(port, 'POST', '/__gw/notify/publish', {
    headers: admin, body: JSON.stringify({ events: sampleEvents }),
  });
  const duplicateBody = JSON.parse(duplicatePublish.text);
  check('相同 eventId 重试不会重复入库', duplicatePublish.status === 200 && duplicateBody.added === 0 && duplicateBody.duplicates === 2, duplicatePublish.text);

  const snapshot = await call(port, 'GET', '/__gw/notify/snapshot', { cookie: sessionCookie });
  const snapshotBody = JSON.parse(snapshot.text);
  check('任务快照可按 Cookie 读取且字段被收紧', snapshot.status === 200 && snapshotBody.tasks.length === 1 && snapshotBody.tasks[0].sessionId === 's-demo' && snapshotBody.tasks[0].ignored === undefined && snapshotBody.tasks[0].lastReply === '已修复通知标题。', snapshot.text.slice(0, 300));
  check('通知快照带 seq 与最近事件', snapshotBody.latestSeq === 2 && snapshotBody.events.length === 2 && snapshotBody.events[0].eventId === 'evt-2' && snapshotBody.events[0].lastReply === '验证已通过，并补充了回归测试。', snapshot.text.slice(0, 300));
  check('任务快照新鲜度可判断', snapshotBody.tasksStale === false && typeof snapshotBody.tasksUpdatedAt === 'string' && snapshotBody.freshness?.state === 'live', snapshot.text.slice(0, 300));
  const snapshotAsDevice = await call(port, 'GET', '/__gw/notify/snapshot', { cookie: deviceCookie });
  check('设备凭证可读取通知快照', snapshotAsDevice.status === 200, String(snapshotAsDevice.status));
  const markRead = await call(port, 'POST', '/__gw/notify/read', { cookie: deviceCookie, body: JSON.stringify({ eventIds: ['evt-2'] }) });
  const readAfter = await call(port, 'GET', '/__gw/notify/snapshot', { cookie: deviceCookie });
  const readAsSession = await call(port, 'GET', '/__gw/notify/snapshot', { cookie: sessionCookie });
  check('已读只属于当前凭证并持久化接口结果', markRead.status === 200 && JSON.parse(readAfter.text).readEventIds.includes('evt-2') && !JSON.parse(readAsSession.text).readEventIds.includes('evt-2'), `${markRead.text} / ${readAfter.text.slice(0, 150)}`);
  check('已读接口拒绝未登录与跨站请求', (await call(port, 'POST', '/__gw/notify/read', { body: '{}' })).status === 401 && (await call(port, 'POST', '/__gw/notify/read', { cookie: deviceCookie, body: JSON.stringify({ all: true }), noCsrf: true })).status === 403);
  const hostRead = await call(port, 'POST', '/__gw/notify/read', { cookie: sessionCookie, headers: admin, body: JSON.stringify({ eventIds: ['evt-1'] }) });
  const readWithCookie = await call(port, 'GET', '/__gw/notify/snapshot', { cookie: sessionCookie });
  check('宿主代读保留真实浏览器凭证的已读位置', hostRead.status === 200 && JSON.parse(readWithCookie.text).readEventIds.includes('evt-1'), hostRead.text);

  const sse = await openSse(port, '/__gw/notify/stream?after=1', sessionCookie);
  check('通知流返回 text/event-stream', sse.response.status === 200 && String(sse.response.headers.get('content-type')).startsWith('text/event-stream'), String(sse.response.status));
  const replayed = await sse.next();
  check('SSE 按 after 游标重放遗漏通知', replayed.event === 'notification' && replayed.data?.seq === 2 && replayed.data?.eventId === 'evt-2', JSON.stringify(replayed));
  const liveEvent = {
    eventId: 'evt-3', kind: 'session_finished', outcome: 'completed',
    sessionId: 's-live', sessionTitle: '实时会话', summary: '会话已完成', createdAt: new Date().toISOString(),
  };
  const livePublish = await call(port, 'POST', '/__gw/notify/publish', { headers: admin, body: JSON.stringify({ events: [liveEvent] }) });
  const livePublishedBody = JSON.parse(livePublish.text);
  check('实时通知获得下一个 seq', livePublish.status === 200 && livePublishedBody.latestSeq === 3, livePublish.text);
  const live = await sse.next();
  check('SSE 实时推送新通知', live.event === 'notification' && live.data?.seq === 3 && live.data?.eventId === 'evt-3', JSON.stringify(live));
  sse.close();

  // 11b) 离线机器人提醒（企业微信 + 钉钉 + 自定义超时）
  const botCalls = [];
  const botServer = http.createServer((req, res) => {
    let body = '';
    req.on('data', (chunk) => { body += chunk; });
    req.on('end', () => {
      botCalls.push({ url: req.url, body: JSON.parse(body || '{}') });
      res.writeHead(200, { 'content-type': 'application/json; charset=utf-8' });
      res.end(JSON.stringify({ errcode: 0, errmsg: 'ok' }));
    });
  });
  await new Promise((resolve) => botServer.listen(0, '127.0.0.1', resolve));
  const botPort = botServer.address().port;
  const dingSecret = 'SEC-selftest-secret';
  try {
    const botNoAuth = await call(port, 'GET', '/__gw/notify/bots');
    const botDevice = await call(port, 'GET', '/__gw/notify/bots', { cookie: deviceCookie });
    check('机器人配置拒绝未登录与设备凭证', botNoAuth.status === 403 && botDevice.status === 403, `${botNoAuth.status}/${botDevice.status}`);

    const botSave = await call(port, 'POST', '/__gw/notify/bots', {
      headers: admin,
      body: JSON.stringify({
        fallbackTimeoutSeconds: 1,
        wecom: { enabled: true, webhookUrl: `http://127.0.0.1:${botPort}/wecom?key=secret-wecom-token-1234` },
        dingtalk: { enabled: true, webhookUrl: `http://127.0.0.1:${botPort}/dingtalk?access_token=secret-ding-token-5678`, secret: dingSecret },
      }),
    });
    const botSaveBody = JSON.parse(botSave.text);
    check(
      '机器人配置保存并返回脱敏预览',
      botSave.status === 200
        && botSaveBody.bots.fallbackTimeoutSeconds === 1
        && botSaveBody.bots.wecom.configured === true
        && botSaveBody.bots.dingtalk.hasSecret === true
        && !botSave.text.includes('secret-wecom-token')
        && !botSave.text.includes('secret-ding-token')
        && !botSave.text.includes(dingSecret),
      botSave.text,
    );

    const botTest = await call(port, 'POST', '/__gw/notify/bots/test', {
      headers: admin,
      body: JSON.stringify({ channel: 'all' }),
    });
    check('机器人测试发送同时触达企微与钉钉', botTest.status === 200 && JSON.parse(botTest.text).ok === true && botCalls.length === 2, `${botTest.status} calls=${botCalls.length} ${botTest.text}`);
    const dingCall = botCalls.find((item) => item.url.startsWith('/dingtalk'));
    const dingUrl = new URL(`http://127.0.0.1:${botPort}${dingCall?.url || ''}`);
    const dingTs = dingUrl.searchParams.get('timestamp') || '';
    const dingSign = dingUrl.searchParams.get('sign') || '';
    const expectedSign = crypto.createHmac('sha256', dingSecret).update(`${dingTs}\n${dingSecret}`, 'utf8').digest('base64');
    check('钉钉测试请求携带正确的 HMAC-SHA256 签名', Boolean(dingTs && dingSign && dingSign === expectedSign), dingCall?.url || '');

    // 无 App SSE 连接时：先等待 1s 超时，再转交机器人
    botCalls.length = 0;
    const offlineEvent = {
      eventId: 'evt-bot-offline',
      kind: 'needs_input',
      pendingKinds: ['approval'],
      sessionId: 's-bot',
      sessionTitle: '离线提醒测试',
      summary: '等待你批准操作',
      createdAt: new Date().toISOString(),
    };
    await call(port, 'POST', '/__gw/notify/publish', { headers: admin, body: JSON.stringify({ events: [offlineEvent] }) });
    await new Promise((r) => setTimeout(r, 250));
    check('超时前不会立即推送机器人', botCalls.length === 0, String(botCalls.length));
    await new Promise((r) => setTimeout(r, 1100));
    check('App 未连接超时后自动推送企微与钉钉', botCalls.length === 2 && botCalls.some((c) => c.url.startsWith('/wecom') && c.body.msgtype === 'markdown') && botCalls.some((c) => c.url.startsWith('/dingtalk') && c.body.msgtype === 'markdown'), JSON.stringify(botCalls));

    // 在超时窗口内 App 连上 SSE：取消待转交定时器
    botCalls.length = 0;
    const cancelEvent = {
      eventId: 'evt-bot-cancel',
      kind: 'session_finished',
      outcome: 'completed',
      sessionId: 's-bot-2',
      sessionTitle: '重连取消测试',
      summary: '已完成',
      createdAt: new Date().toISOString(),
    };
    await call(port, 'POST', '/__gw/notify/publish', { headers: admin, body: JSON.stringify({ events: [cancelEvent] }) });
    const cancelSse = await openSse(port, '/__gw/notify/stream', sessionCookie);
    await new Promise((r) => setTimeout(r, 1200));
    cancelSse.close();
    check('超时前 App 重连会自动取消机器人补发', botCalls.length === 0, String(botCalls.length));
    await call(port, 'POST', '/__gw/notify/bots', {
      headers: admin,
      body: JSON.stringify({ wecom: { enabled: false }, dingtalk: { enabled: false } }),
    });
  } finally {
    await new Promise((resolve) => botServer.close(resolve));
  }

  // 12) 设备凭证到期 (服务端校验)
  const devicesFile = path.join(dir, 'devices.json');
  const deviceList = readJson(devicesFile, []);
  const past = new Date(Date.now() - 60_000).toISOString();
  for (const d of deviceList) d.expiresAt = past;
  fs.writeFileSync(devicesFile, JSON.stringify(deviceList, null, 2) + '\n', { mode: 0o600 });
  const expiredRoot = await call(port, 'GET', '/', { cookie: deviceCookie });
  check('过期设备凭证被拒绝', expiredRoot.status === 303 && expiredRoot.headers.get('location') === '/__gw/login', String(expiredRoot.status));
  const expiredStatus = readJson(devicesFile, []).map((d) => d.status);
  check('过期设备被标记 status=expired', expiredStatus.includes('expired'), JSON.stringify(expiredStatus));

  // 13) 撤销全部设备
  const pair2 = await call(port, 'POST', '/__gw/pair/create', { headers: admin });
  const token2 = JSON.parse(pair2.text).token;
  const pair2Use = await call(port, 'GET', `/__gw/pair?t=${encodeURIComponent(token2)}`);
  const device2 = pickCookie(pair2Use.setCookies, 'gw_device');
  const revokedStream = await openSse(port, '/__gw/notify/stream', device2);
  const revokeAll = await call(port, 'POST', '/__gw/devices/revoke', { headers: admin, body: JSON.stringify({ all: true }) });
  const device2Root = await call(port, 'GET', '/', { cookie: device2 });
  check('撤销全部设备 → revoked>0', revokeAll.status === 200 && JSON.parse(revokeAll.text).revoked >= 1, revokeAll.text);
  check('撤销后设备凭证立即失效', device2Root.status === 303, String(device2Root.status));
  const revokedStreamEnd = await revokedStream.next();
  revokedStream.close();
  check('撤销设备会断开其通知流', revokedStreamEnd.done === true, JSON.stringify(revokedStreamEnd));

  // 14) 密钥轮换
  const rotate = await call(port, 'POST', '/__gw/admin/rotate-key', { headers: admin });
  const cfgOldKey = await call(port, 'GET', '/__gw/config', { headers: admin });
  const newKey = fs.readFileSync(adminKeyPath, 'utf8').trim();
  const cfgNewKey = await call(port, 'GET', '/__gw/config', { headers: { 'x-gw-admin': newKey } });
  check('轮换内部密钥 → 200', rotate.status === 200 && newKey !== adminKey, rotate.text);

  // CSRF: 跨站 Origin / 缺自定义头都必须被拒
  const csrfMissing = await call(port, 'POST', '/__gw/config', { headers: { 'x-gw-admin': newKey }, body: JSON.stringify({ deviceTtlDays: 365 }), noCsrf: true });
  check('缺 x-gw-request → 403', csrfMissing.status === 403, `${csrfMissing.status} ${csrfMissing.text}`);
  const csrfCross = await call(port, 'POST', '/__gw/config', { headers: { 'x-gw-admin': newKey, origin: 'https://evil.example' }, body: JSON.stringify({ deviceTtlDays: 365 }) });
  check('跨站 Origin → 403', csrfCross.status === 403, `${csrfCross.status} ${csrfCross.text}`);
  const csrfSame = await call(port, 'POST', '/__gw/config', { headers: { 'x-gw-admin': newKey, origin: `http://127.0.0.1:${port}` }, body: JSON.stringify({ deviceTtlDays: 365 }) });
  check('同源 Origin + 自定义头 → 200', csrfSame.status === 200, `${csrfSame.status} ${csrfSame.text}`);
  check('旧密钥立即失效 (403)', cfgOldKey.status === 403, String(cfgOldKey.status));
  check('新密钥立即生效 (200)', cfgNewKey.status === 200, String(cfgNewKey.status));

  // 15) 配置: lanAuth 已废弃, deviceTtlDays 可改
  const cfgPost = await call(port, 'POST', '/__gw/config', { headers: { 'x-gw-admin': newKey }, body: JSON.stringify({ deviceTtlDays: 30 }) });
  const cfgLanAuth = await call(port, 'POST', '/__gw/config', { headers: { 'x-gw-admin': newKey }, body: JSON.stringify({ lanAuth: false }) });
  check('deviceTtlDays 可设置', cfgPost.status === 200 && JSON.parse(cfgPost.text).config.deviceTtlDays === 30, cfgPost.text);
  check('lanAuth 写入被明确拒绝', cfgLanAuth.status === 400, `${cfgLanAuth.status} ${cfgLanAuth.text}`);

  // 16) 密钥总览不泄露秘密
  const keys = await call(port, 'GET', '/__gw/admin/keys', { headers: { 'x-gw-admin': newKey } });
  const keysBody = JSON.parse(keys.text);
  check('密钥总览只返回元信息', keys.status === 200 && keysBody.admin.exists === true && !keys.text.includes(newKey) && !keys.text.includes(sessionToken), keys.text.slice(0, 200));
  check('密钥总览包含会话/设备计数', typeof keysBody.sessions.count === 'number' && typeof keysBody.devices.active === 'number', JSON.stringify(keysBody.sessions));

  // 17) 强制全部会话重新登录
  const revokeSessions = await call(port, 'POST', '/__gw/admin/revoke-sessions', { headers: { 'x-gw-admin': newKey } });
  const rootAfterRevoke = await call(port, 'GET', '/', { cookie: sessionCookie });
  check('撤销全部会话 → 原会话失效', revokeSessions.status === 200 && rootAfterRevoke.status === 303, `${revokeSessions.text} / ${rootAfterRevoke.status}`);

  // 18) WebSocket 门禁
  const wsNoAuth = await upgradeAttempt(port, {});
  check('WebSocket 无凭证 → 401', wsNoAuth === 401, String(wsNoAuth));

  // 18b) 畸形 Cookie 不允许打崩进程 (HTTP 与 WebSocket 两条路径)
  const badCookie = await call(port, 'GET', '/', { headers: { cookie: 'gw_session=%E0%A4%A; gw_device=%ZZ' } });
  const aliveAfterBadCookie = await call(port, 'GET', '/__gw/status');
  check('畸形 Cookie 按未登录处理且进程存活', badCookie.status === 303 && aliveAfterBadCookie.status === 200, `${badCookie.status}/${aliveAfterBadCookie.status}`);
  const wsBadCookie = await upgradeAttempt(port, { cookie: 'gw_session=%E0%A4%A' });
  const aliveAfterWs = await call(port, 'GET', '/__gw/status');
  check('WS + 畸形 Cookie → 401 且进程存活', wsBadCookie === 401 && aliveAfterWs.status === 200, `${wsBadCookie}/${aliveAfterWs.status}`);

  // 18c) 登出同时清掉 DSH 代签 Cookie
  const relogin = await call(port, 'POST', '/__gw/login', { body: `password=${encodeURIComponent(password)}`, headers: { 'content-type': 'application/x-www-form-urlencoded' } });
  const reloginCookie = pickCookie(relogin.setCookies, 'gw_session');
  const logout = await call(port, 'GET', '/__gw/logout', { cookie: reloginCookie });
  const clearedDsh = logout.setCookies.some((c) => c.startsWith('dsh-auth-') && /Max-Age=0/i.test(c));
  check('登出清理 DSH 代签 Cookie', logout.status === 200 && clearedDsh, logout.setCookies.map((c) => c.split(';')[0]).join(' | '));

  // 18d) 审计日志权限
  const accessLogPath = path.join(dir, 'access.log');
  check('access.log 为 0600', (fs.statSync(accessLogPath).mode & 0o777) === 0o600, String(fs.statSync(accessLogPath).mode & 0o777));

  // 19) 口令登录限流 (放最后, 会把 127.0.0.1 锁住)
  let lastStatus = 200;
  for (let i = 0; i < 6; i += 1) {
    const r = await call(port, 'POST', '/__gw/login', { body: 'password=definitely-wrong', headers: { 'content-type': 'application/x-www-form-urlencoded' } });
    lastStatus = r.status;
  }
  check('连续失败后返回 429 锁定', lastStatus === 429, String(lastStatus));

  // 19b) 换着 X-Forwarded-For 也不能绕过: peer 桶兜底
  let rotateLast = 200;
  for (let i = 0; i < 16; i += 1) {
    const r = await call(port, 'POST', '/__gw/login', {
      body: 'password=still-wrong',
      headers: { 'content-type': 'application/x-www-form-urlencoded', 'x-forwarded-for': `203.0.113.${i + 1}` },
    });
    rotateLast = r.status;
  }
  check('轮换 XFF 仍被 peer 桶锁定 (429)', rotateLast === 429, String(rotateLast));
} catch (error) {
  check('自检未抛异常', false, String((error && error.stack) || error));
} finally {
  await stopGateway(gw);
  await new Promise((resolve) => upstream.server.close(resolve));
  if (process.env.GW_SELFTEST_KEEP === '1') console.log(`\n[selftest] 保留临时目录: ${dir}`);
  else fs.rmSync(dir, { recursive: true, force: true });
}

const total = results.length;
console.log(`\n${failed === 0 ? '\x1b[32m' : '\x1b[31m'}${total - failed}/${total} 断言通过\x1b[0m`);
process.exit(failed === 0 ? 0 : 1);
