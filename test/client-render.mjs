// 轻量渲染冒烟测试: 用假 React 钩子跑通 lib/client.js 的组件树(不依赖真实 React)。
import fs from 'node:fs';
import vm from 'node:vm';

const code = fs.readFileSync(new URL('../lib/client.js', import.meta.url), 'utf8');

const DATA = {
  ok: true, alive: true, port: 3081,
  gateway: {
    ok: true, listen: 3081, authed: true, upstream: '127.0.0.1:3080', clientIp: '10.0.111.99',
    config: { deviceTtlDays: 365, pairTtlSeconds: 90 },
    overlayCidrs: ['10.0.111.0/24', '198.18.0.0/15', '100.64.0.0/10'],
    port3080Exposed: false, dshCosign: true, sessions: 2, devices: 3, adminKeyPresent: true,
  },
  tunnelUrl: '', loginUrl: 'https://dsh.lengsu.top', publicSource: 'custom',
  activeRemote: { id: 'r1', label: '我的', baseUrl: 'https://dsh.lengsu.top' },
  remotes: [{ id: 'r1', label: '我的', baseUrl: 'https://dsh.lengsu.top' }],
  lanIps: ['192.168.31.2', '10.0.111.99'],
  lanQr: [{ ip: '192.168.31.2', qr: 'http://192.168.31.2:3081/__gw/qr' }],
};

const DEVICES = [
  { id: 'dev_a1', name: 'Android · Chrome', ua: 'Mozilla/5.0 (Linux; Android 17)', status: 'active', createdAt: '2026-10-01T01:00:00.000Z', expiresAt: '2027-10-01T01:00:00.000Z', lastActiveAt: '2026-10-18T09:07:15.295Z', createdIp: '192.168.31.193', lastIp: '10.0.111.2' },
  { id: 'dev_a2', name: 'Android · Chrome', ua: 'Mozilla/5.0 (Linux; Android 17)', status: 'active', createdAt: '2026-10-02T01:00:00.000Z', expiresAt: '2027-10-02T01:00:00.000Z', lastActiveAt: '2026-10-19T09:07:15.295Z', createdIp: '10.0.111.99', lastIp: '10.0.111.99' },
  { id: 'dev_b1', name: 'iPhone · Safari', ua: 'Mozilla/5.0 (iPhone; CPU iPhone OS 17_5)', status: 'active', createdAt: '2026-09-22T15:25:44.459Z', expiresAt: '2027-09-22T15:25:44.459Z', lastActiveAt: '2026-09-22T15:29:16.627Z', createdIp: '127.0.0.1', lastIp: '203.0.113.9' },
  { id: 'dev_c1', name: 'Windows · Edge', ua: 'Mozilla/5.0 (Windows NT 10.0)', status: 'revoked', createdAt: '2026-09-01T01:00:00.000Z', expiresAt: '2027-09-01T01:00:00.000Z', lastActiveAt: '2026-09-02T01:00:00.000Z', createdIp: '10.0.111.102', lastIp: '10.0.111.102' },
];

const KEY_SUMMARY = {
  ok: true,
  admin: { exists: true, ageDays: 1, mode: '600' },
  password: { exists: true, updatedAt: '2026-10-20T00:00:00.000Z' },
  sessions: { count: 2, ttlHours: 24 },
  devices: { active: 3, expired: 0, revoked: 1, total: 4, ttlDays: 365 },
  dshCosign: { ok: true },
};

const ACTIVITY = {
  ok: true,
  tasks: [
    {
      sessionId: 'sess-wait', title: '等待审批的会话', workspace: 'project', state: 'needs_input',
      pendingKinds: ['approval'], turn: 2, step: 3, tool: 'bash',
      startedAt: '2026-12-27T09:00:00.000Z', updatedAt: '2026-12-27T09:30:00.000Z',
      outcome: null, finishedAt: null, lastReply: '已经定位到问题，正在等你确认。',
    },
    {
      sessionId: 'sess-run', title: '正在运行的会话', workspace: 'app', state: 'running',
      pendingKinds: [], turn: 1, step: 4, tool: 'read',
      startedAt: '2026-12-27T09:10:00.000Z', updatedAt: '2026-12-27T09:31:00.000Z',
      outcome: null, finishedAt: null, lastReply: '正在整理任务概览与最近回复。',
    },
    {
      sessionId: 'sess-done', title: '已完成的会话', workspace: 'docs', state: 'completed',
      pendingKinds: [], turn: 1, step: 1, tool: null,
      startedAt: '2026-12-27T08:00:00.000Z', updatedAt: '2026-12-27T08:05:00.000Z',
      outcome: 'completed', finishedAt: '2026-12-27T08:05:00.000Z',
      lastReply: '已修复通知标题，任务概览会显示最近回复。',
    },
  ],
  events: [
    { eventId: 'evt-2', kind: 'session_finished', outcome: 'completed', sessionId: 'sess-done', sessionTitle: '已完成的会话', summary: '会话已完成', workspace: 'docs', createdAt: '2026-12-27T08:05:00.000Z', lastReply: '已修复通知标题，任务概览会显示最近回复。' },
    { eventId: 'evt-1', kind: 'needs_input', pendingKinds: ['approval'], sessionId: 'sess-wait', sessionTitle: '等待审批的会话', summary: '等待你批准操作', workspace: 'project', createdAt: '2026-12-27T09:30:00.000Z' },
  ],
  updatedAt: '2026-12-27T09:32:00.000Z',
};

function fakeFetch(url) {
  const s = String(url || '');
  let payload = { ok: true };
  if (s.includes('/api/gw/status')) payload = DATA;
  else if (s.includes('/api/gw/activity')) payload = ACTIVITY;
  else if (s.includes('/api/gw/devices')) payload = { ok: true, devices: DEVICES };
  else if (s.includes('/api/gw/keys')) payload = KEY_SUMMARY;
  else if (s.includes('/api/gw/logs')) payload = { ok: true, logs: [] };
  else if (s.includes('/api/gw/pair/create')) payload = { ok: true, token: 'pair-token-abcdefghijklmnop', expiresAt: Date.now() + 90000, ttlSeconds: 90 };
  else if (s.includes('/api/gw/notify/bots')) payload = { ok: true, connectedClients: 0, bots: { fallbackTimeoutSeconds: 30, notifyOnNeedsInput: true, notifyOnFinished: true, wecom: { enabled: false, configured: false, webhookPreview: '', insecureHttp: false }, dingtalk: { enabled: false, configured: false, webhookPreview: '', hasSecret: false, secretPreview: '', insecureHttp: false }, pendingCount: 0, lastResult: null } };
  else if (s.includes('/api/gw/config')) payload = { ok: true, config: { deviceTtlDays: 365, pairTtlSeconds: 90 } };
  return Promise.resolve({ ok: true, status: 200, json: async () => payload, text: async () => JSON.stringify(payload) });
}

// ---- 假 React ----
let hookIndex = 0;
let pass = { tab: 'qr', mode: 'panel', entryOpen: false };
let nullSeen = 0;
const hookLog = [];
let PanelType = null;

function makeReact(withPanelCapture) {
  return {
    useState(init) {
      const idx = hookIndex++;
      hookLog.push([idx, init === null ? 'null' : Array.isArray(init) ? '[]' : typeof init === 'object' ? '{}' : String(init)]);
      let value = init;
      if (pass.mode === 'entry') {
        if (idx === 0) value = pass.entryOpen;
        else if (idx === 1) value = true;
        else if (init && typeof init === 'object' && init.phase === 'loading') value = { phase: 'ready', data: ACTIVITY, error: '' };
        return [value, () => {}];
      }
      if (init && typeof init === 'object' && init.kind === 'loading') value = { kind: 'ready', data: DATA, refreshing: false };
      else if (init && typeof init === 'object' && init.phase === 'loading') value = { phase: 'ready', data: ACTIVITY, error: '' };
      else if (init === 'loading') value = { kind: 'ready', data: DATA, refreshing: false };
      else if (['qr', 'tasks', 'settings', 'remotes'].includes(init)) value = pass.tab;
      else if (Array.isArray(init)) value = DEVICES;
      else if (init === null) { nullSeen += 1; if (nullSeen === 2) value = KEY_SUMMARY; }
      else if (init && typeof init === 'object') value = new Proxy({}, { get: () => true });
      if (pass.force && Object.prototype.hasOwnProperty.call(pass.force, idx)) value = pass.force[idx];
      return [value, () => {}];
    },
    useEffect() { hookIndex += 1; },
    useCallback(fn) { hookIndex += 1; return fn; },
    useMemo(fn) { hookIndex += 1; return fn(); },
    useRef(v) { hookIndex += 1; return { current: v }; },
    Fragment: 'Fragment',
    createElement(type, props, ...children) {
      if (withPanelCapture && typeof type === 'function' && type.name === 'GatewayPanel') PanelType = type;
      return { type, props: props || {}, children };
    },
  };
}

const ReactDOM = { createPortal(node) { return node; } };

const sandbox = {
  console, setTimeout, clearTimeout, setInterval, clearInterval,
  URL, Date, Math, JSON, Promise, Map, Set, RegExp, Error, Proxy, Number, String, Boolean, Array, Object,
  fetch: fakeFetch,
  window: {
    location: { host: '127.0.0.1:3080', protocol: 'http:', origin: 'http://127.0.0.1:3080', href: 'http://127.0.0.1:3080/' },
    addEventListener() {}, removeEventListener() {}, confirm: () => true, open: () => {},
  },
  document: {
    getElementById: () => null,
    createElement: () => ({ style: {}, appendChild() {}, setAttribute() {} }),
    head: { appendChild() {} },
    body: { appendChild() {}, removeChild() {} },
  },
  navigator: { clipboard: { writeText: async () => {} }, userAgent: 'node' },
};
sandbox.window.__ModuleLoader__ = { load(m) { sandbox.__mod = m; } };
vm.createContext(sandbox);
vm.runInContext(code, sandbox);
const mod = sandbox.__mod.factory((name) => (name === 'react' ? makeReact(true) : name === 'react-dom' ? ReactDOM : {}));
let Entry = null;
mod.apply({ slots: { inject(_n, fn) { fn(); }, register(_s, c) { Entry = c; return () => {}; } } });
if (!Entry) {
  console.error('✗ GatewayEntry 未注册');
  process.exit(1);
}

// 打开态渲染入口, 借此捕获 GatewayPanel 组件类型
pass = { mode: 'entry', entryOpen: true };
hookIndex = 0;
Entry({ wide: false });
if (!PanelType) {
  console.error('✗ 未捕获 GatewayPanel');
  process.exit(1);
}

function collectText(node, out = []) {
  if (node == null) return out;
  if (typeof node === 'string' || typeof node === 'number') { out.push(String(node)); return out; }
  if (Array.isArray(node)) { node.forEach((n) => collectText(n, out)); return out; }
  if (typeof node === 'object' && Array.isArray(node.children)) node.children.forEach((c) => collectText(c, out));
  return out;
}

function hasNode(node, predicate) {
  if (node == null) return false;
  if (Array.isArray(node)) return node.some((child) => hasNode(child, predicate));
  if (typeof node !== 'object') return false;
  if (predicate(node)) return true;
  return Array.isArray(node.children) && node.children.some((child) => hasNode(child, predicate));
}

let failed = 0;
const expectations = {
  qr: ['公网远程', '局域网', '一次性配对 (90s)', '复制一次性配对链接', '/__gw/pair?t=pairTok123'],
  remotes: ['管理用于外网访问的域名', '我的'],
  tasks: [
    '工作台', '全部 3', '待处理 1', '需要你', '已结束', '进行中', '1 项需要你处理',
    '等待你：审批', '等待审批的会话', '第 2 轮 · 第 3 步 · 工具 bash',
    '运行中', '正在运行的会话', '已完成', '已完成的会话',
    '最近回复', '已经定位到问题，正在等你确认。', '已修复通知标题，任务概览会显示最近回复。',
    '最近结果', '最近通知', '等待你批准操作', '已完成', '已结束',
  ],
  settings: [
    '设备', '活跃 3', '已失效 1', '撤销全部',
    '访问策略', '全部来源需登录', '3080 仅本机', '入口 2',
    '凭证与密钥', '轮换密钥', '强制重登',
    '主口令', '审计日志',
    'Android · Chrome', '2 台',
    '192.168.31.193 · 局域网', '10.0.111.2 · 组网/代理', '203.0.113.9 · 公网', '127.0.0.1 · 本机',
  ],
};

for (const tab of Object.keys(expectations)) {
  try {
    pass = { mode: 'panel', tab, entryOpen: false, force: tab === 'qr' ? { 7: 'pairTok123', 10: Date.now() + 60000, 11: 90 } : {} };
    hookIndex = 0;
    nullSeen = 0;
    const tree = PanelType({ onClose: () => {} });
    if (process.env.GW_DUMP_HOOKS === tab) console.log(hookLog.map((x) => x.join(':')).join(' '));
    const joined = collectText(tree).join(' | ');
    if (process.env.GW_DUMP_TEXT === tab) console.log(joined);
    const missing = expectations[tab].filter((m) => !joined.includes(m));
    if (missing.length) {
      console.error(`✗ tab=${tab}: 缺少 ${JSON.stringify(missing)}\n  实际片段: ${joined.slice(0, 500)}`);
      failed += 1;
    } else {
      console.log(`✓ tab=${tab}: 渲染正常`);
    }
  } catch (e) {
    console.error(`✗ tab=${tab}: 渲染抛错\n${(e && e.stack) || e}`);
    failed += 1;
  }
}

// 工作台的新搜索/筛选控件、页签语义与配对初始态必须可达。
try {
  pass = { mode: 'panel', tab: 'tasks', entryOpen: false, force: {} };
  hookIndex = 0;
  nullSeen = 0;
  const tasksTree = PanelType({ onClose: () => {} });
  const treeCheck = [
    ['tablist', hasNode(tasksTree, (node) => node.props?.role === 'tablist')],
    ['任务搜索', hasNode(tasksTree, (node) => node.props?.['aria-label'] === '搜索任务')],
    ['状态筛选', hasNode(tasksTree, (node) => String(node.props?.className || '').includes('dsh-gw-filter-chip'))],
  ].filter(([, present]) => !present).map(([name]) => name);
  if (treeCheck.length) throw new Error(`缺少 ${treeCheck.join('、')}`);

  pass = { mode: 'panel', tab: 'qr', entryOpen: false, force: {} };
  hookIndex = 0;
  nullSeen = 0;
  const qrStartTree = PanelType({ onClose: () => {} });
  const qrStartText = collectText(qrStartTree).join(' | ');
  if (!qrStartText.includes('生成配对二维码') || qrStartText.includes('复制一次性配对链接')) {
    throw new Error('未生成配对码时应显示起步按钮且不提前展示二维码面板');
  }
  console.log('✓ 工作台搜索/筛选、本地 tab 语义与配对起步态正常');
} catch (e) {
  console.error(`✗ 插件自适应结构测试失败\n${(e && e.stack) || e}`);
  failed += 1;
}

// 只读(扫码设备)态: 必须出现只读横幅与口令登出入口
try {
  DATA.canManage = false;
  pass = { mode: 'panel', tab: 'settings', entryOpen: false, force: {} };
  hookIndex = 0;
  nullSeen = 0;
  const tree = PanelType({ onClose: () => {} });
  const joined = collectText(tree).join(' | ');
  const need = ['此设备是扫码配对设备（只读）', '用口令登录 →'];
  const missing = need.filter((m) => !joined.includes(m));
  if (missing.length) {
    console.error(`✗ 只读态缺少 ${JSON.stringify(missing)}`);
    failed += 1;
  } else {
    console.log('✓ 只读态（扫码设备）横幅正常');
  }
} catch (e) {
  console.error(`✗ 只读态渲染抛错\n${(e && e.stack) || e}`);
  failed += 1;
} finally {
  DATA.canManage = true;
}

// 关闭态的侧栏入口
try {
  pass = { mode: 'entry', entryOpen: false };
  hookIndex = 0;
  const entryTree = Entry({ wide: false });
  if (!JSON.stringify(entryTree).includes('2 条未读通知')) {
    throw new Error('侧栏入口没有显示未读通知徽标');
  }
  console.log('✓ 侧栏入口(关闭态)与未读徽标渲染正常');
} catch (e) {
  console.error(`✗ 侧栏入口渲染抛错\n${(e && e.stack) || e}`);
  failed += 1;
}

// 会话深链与 WebView 桥：通过 uiWorkspace 打开已有会话或发起新会话。
try {
  const opened = [];
  const starts = [];
  const uiWorkspace = {
    openSession(sessionId) { opened.push(sessionId); },
    startSession(...args) { starts.push(args); },
  };
  let disposeDeepLink = null;
  const deepLinkCtx = {
    inject(deps, callback) {
      if (!deps.includes('uiWorkspace')) return;
      const dispose = callback({ uiWorkspace });
      if (typeof dispose === 'function') disposeDeepLink = dispose;
    },
    slots: { inject(_name, callback) { callback(); }, register() { return () => {}; } },
  };
  sandbox.window.location = {
    host: '127.0.0.1:3080', protocol: 'http:', origin: 'http://127.0.0.1:3080',
    href: 'http://127.0.0.1:3080/?dsh_session=sess-42&keep=1',
  };
  let replacedHref = '';
  sandbox.window.history = { state: null, replaceState(_state, _title, href) { replacedHref = href; } };
  mod.apply(deepLinkCtx);
  await new Promise((resolve) => setTimeout(resolve, 0));
  if (opened.length !== 1 || opened[0] !== 'sess-42') throw new Error(`deep link opened ${JSON.stringify(opened)}`);
  if (replacedHref !== '/?keep=1') throw new Error(`deep link URL not cleaned: ${replacedHref}`);
  if (sandbox.window.__dshGatewayOpenSession('sess-99') !== true || opened.at(-1) !== 'sess-99') throw new Error('global session bridge failed');
  if (sandbox.window.__dshGatewayOpenSession('bad id') !== false) throw new Error('invalid session id must be rejected');
  if (opened.length !== 2) throw new Error('invalid session id reached uiWorkspace');
  const start = sandbox.window.__dshGatewayStartSession;
  if (start() !== true || starts.length !== 1 || starts[0].length !== 0) throw new Error('expected one synchronous startSession() dispatch');
  const originalStart = uiWorkspace.startSession;
  delete uiWorkspace.startSession;
  if (start() !== false) throw new Error('missing startSession must return false');
  const failure = new Error('start failed');
  uiWorkspace.startSession = () => { throw failure; };
  let warning;
  sandbox.console = { ...console, warn(_message, error) { warning = error; } };
  try {
    if (start() !== false || warning !== failure) throw new Error('startSession failure not reported');
  } finally {
    sandbox.console = console;
  }
  uiWorkspace.startSession = originalStart;
  disposeDeepLink?.();
  if (sandbox.window.__dshGatewayStartSession || sandbox.window.__dshGatewayOpenSession) throw new Error('session bridges not removed');
  if (start() !== false || starts.length !== 1) throw new Error('disposed bridge started a session');
  console.log('✓ 会话深链与 WebView 全局桥正常');
} catch (e) {
  console.error(`✗ 会话深链测试失败\n${(e && e.stack) || e}`);
  failed += 1;
}

process.exit(failed === 0 ? 0 : 1);
