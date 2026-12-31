/* dsh-gateway-ctl browser half: modern remote gateway manager & QR connect dialog.
 * Loaded via `window.__ModuleLoader__.load({ id, factory })`.
 * Plain JavaScript (React.createElement) styled in 「简白天蓝」 (Clean White & Sky Blue).
 * Security: Pairing Token + Device Credential, Zero Plaintext Secret.
 */
window.__ModuleLoader__.load({
  id: 'dsh-gateway-ctl',
  factory: (require) => {
    const React = require('react');
    const ReactDOM = require('react-dom');
    const h = React.createElement;
    const module = { exports: {} };
    const exports = module.exports;

    const inject = ['slots'];

    // Semantic host tokens only: the dialog follows the DSH light/dark theme.
    const styles = `
        .dsh-gw-dialog {overflow-wrap:anywhere;overscroll-behavior:contain;max-height:calc(100dvh - 40px)!important}
        .dsh-gw-dialog *, .dsh-gw-dialog *::before, .dsh-gw-dialog *::after {box-sizing:border-box}
        .dsh-gw-dialog .dsh-gw-btn {display:inline-flex;align-items:center;justify-content:center;gap:6px;min-height:34px;font-family:inherit;text-decoration:none;cursor:pointer;user-select:none;white-space:nowrap;transition:background-color .12s,border-color .12s,color .12s}
        .dsh-gw-dialog .dsh-gw-btn:hover:not(:disabled) {filter:none!important;transform:none!important}
        .dsh-gw-dialog .dsh-gw-btn:active:not(:disabled) {transform:none!important;opacity:.78}
        .dsh-gw-dialog .dsh-gw-btn:disabled {opacity:.5;cursor:not-allowed}
        .dsh-gw-dialog button:focus-visible, .dsh-gw-dialog a:focus-visible, .dsh-gw-dialog input:focus-visible {outline:2px solid var(--dsw-alias-brand-primary);outline-offset:2px}
        .dsh-gw-status,.dsh-gw-card {flex-wrap:wrap}
        .dsh-gw-error {position:sticky;top:0;z-index:2;display:flex;align-items:center;justify-content:space-between;padding:10px;margin-bottom:12px;border-radius:8px;background:color-mix(in srgb,var(--dsw-alias-state-error-primary) 9%,var(--dsw-alias-bg-layer-1));color:var(--dsw-alias-state-error-primary);font-size:13px}
        .dsh-gw-error button {color:inherit;border:0;background:transparent}
        .dsh-gw-input {transition:border-color .12s,background-color .12s}
        .dsh-gw-input:focus {outline:2px solid var(--dsw-alias-brand-primary);outline-offset:1px;box-shadow:none!important;background:var(--dsw-alias-bg-layer-1)!important;border-color:var(--dsw-alias-brand-primary)!important}
        .dsh-gw-card {transition:border-color .12s,background-color .12s}
        .dsh-gw-card:hover {border-color:var(--dsw-alias-border-l1)!important;box-shadow:none!important}
        .dsh-gw-scroll {scrollbar-width:thin;scrollbar-color:var(--dsw-alias-border-l2) transparent}
        .dsh-gw-scroll::-webkit-scrollbar {width:7px}
        .dsh-gw-scroll::-webkit-scrollbar-thumb {background:var(--dsw-alias-border-l2);border-radius:6px}
        @keyframes dshGwScaleIn {from {opacity:0} to {opacity:1}}
        @keyframes dshGwSpin {from {transform:rotate(0deg)} to {transform:rotate(360deg)}}
        @media(pointer:coarse) {.dsh-gw-dialog .dsh-gw-btn {min-height:44px}}
        @media(max-width:520px){
          .dsh-gw-dialog {padding:16px!important;border-radius:14px!important}
          .dsh-gw-pair {flex-direction:column;padding:10px!important}
          .dsh-gw-pair>div:first-child {align-self:center}
          .dsh-gw-dialog .dsh-gw-btn {white-space:normal;min-height:40px}
          .dsh-gw-tab-grid {grid-template-columns:repeat(2,minmax(0,1fr))!important}
          .dsh-gw-dialog .dsh-gw-tab-btn {padding:8px 4px!important;font-size:12px!important}
          .dsh-gw-dialog input {font-size:16px!important}
        }
        @media(prefers-reduced-motion:reduce){.dsh-gw-dialog,.dsh-gw-dialog *,.dsh-gw-btn {animation:none!important;transition:none!important}}
      `;


    // ---- SVG Icons ----
    function PhoneIcon(size) {
      return h('svg', { width: size || 18, height: size || 18, viewBox: '0 0 24 24', fill: 'none', stroke: 'currentColor', strokeWidth: 1.8, strokeLinecap: 'round', strokeLinejoin: 'round' },
        h('rect', { x: 5, y: 2, width: 14, height: 20, rx: 3, ry: 3 }),
        h('line', { x1: 12, y1: 18, x2: 12.01, y2: 18, strokeWidth: 2.5 })
      );
    }
    function GlobeIcon(size) {
      return h('svg', { width: size || 16, height: size || 16, viewBox: '0 0 24 24', fill: 'none', stroke: 'currentColor', strokeWidth: 1.8, strokeLinecap: 'round', strokeLinejoin: 'round' },
        h('circle', { cx: 12, cy: 12, r: 10 }),
        h('line', { x1: 2, y1: 12, x2: 22, y2: 12 }),
        h('path', { d: 'M12 2a15.3 15.3 0 0 1 4 10 15.3 15.3 0 0 1-4 10 15.3 15.3 0 0 1-4-10 15.3 15.3 0 0 1 4-10z' })
      );
    }
    function WifiIcon(size) {
      return h('svg', { width: size || 16, height: size || 16, viewBox: '0 0 24 24', fill: 'none', stroke: 'currentColor', strokeWidth: 1.8, strokeLinecap: 'round', strokeLinejoin: 'round' },
        h('path', { d: 'M5 12.55a11 11 0 0 1 14.08 0' }),
        h('path', { d: 'M1.42 9a16 16 0 0 1 21.16 0' }),
        h('path', { d: 'M8.53 16.11a6 6 0 0 1 6.95 0' }),
        h('line', { x1: 12, y1: 20, x2: 12.01, y2: 20, strokeWidth: 2.5 })
      );
    }
    function ShieldKeyIcon(size) {
      return h('svg', { width: size || 16, height: size || 16, viewBox: '0 0 24 24', fill: 'none', stroke: 'currentColor', strokeWidth: 1.8, strokeLinecap: 'round', strokeLinejoin: 'round' },
        h('path', { d: 'M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z' }),
        h('circle', { cx: 12, cy: 10, r: 2 }),
        h('path', { d: 'M12 12v3' })
      );
    }
    function CopyIcon(size) {
      return h('svg', { width: size || 14, height: size || 14, viewBox: '0 0 24 24', fill: 'none', stroke: 'currentColor', strokeWidth: 1.8, strokeLinecap: 'round', strokeLinejoin: 'round' },
        h('rect', { x: 9, y: 9, width: 13, height: 13, rx: 2, ry: 2 }),
        h('path', { d: 'M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1' })
      );
    }
    function CheckIcon(size) {
      return h('svg', { width: size || 14, height: size || 14, viewBox: '0 0 24 24', fill: 'none', stroke: 'currentColor', strokeWidth: 2.2, strokeLinecap: 'round', strokeLinejoin: 'round' },
        h('polyline', { points: '20 6 9 17 4 12' })
      );
    }
    function ExternalLinkIcon(size) {
      return h('svg', { width: size || 14, height: size || 14, viewBox: '0 0 24 24', fill: 'none', stroke: 'currentColor', strokeWidth: 1.8, strokeLinecap: 'round', strokeLinejoin: 'round' },
        h('path', { d: 'M18 13v6a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h6' }),
        h('polyline', { points: '15 3 21 3 21 9' }),
        h('line', { x1: 10, y1: 14, x2: 21, y2: 3 })
      );
    }
    function TrashIcon(size) {
      return h('svg', { width: size || 14, height: size || 14, viewBox: '0 0 24 24', fill: 'none', stroke: 'currentColor', strokeWidth: 1.8, strokeLinecap: 'round', strokeLinejoin: 'round' },
        h('polyline', { points: '3 6 5 6 21 6' }),
        h('path', { d: 'M19 6v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6m3 0V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2' })
      );
    }
    function PlusIcon(size) {
      return h('svg', { width: size || 14, height: size || 14, viewBox: '0 0 24 24', fill: 'none', stroke: 'currentColor', strokeWidth: 2, strokeLinecap: 'round' },
        h('line', { x1: 12, y1: 5, x2: 12, y2: 19 }),
        h('line', { x1: 5, y1: 12, x2: 19, y2: 12 })
      );
    }
    function RefreshIcon(size, spin) {
      return h('svg', {
        width: size || 14, height: size || 14, viewBox: '0 0 24 24', fill: 'none', stroke: 'currentColor', strokeWidth: 1.8, strokeLinecap: 'round', strokeLinejoin: 'round',
        style: spin ? { animation: 'dshGwSpin 0.9s linear infinite' } : undefined,
      },
        h('polyline', { points: '23 4 23 10 17 10' }),
        h('path', { d: 'M20.49 15a9 9 0 1 1-2.12-9.36L23 10' })
      );
    }
    function PlayIcon(size) {
      return h('svg', { width: size || 13, height: size || 13, viewBox: '0 0 24 24', fill: 'currentColor', stroke: 'none' },
        h('polygon', { points: '5 3 19 12 5 21 5 3' })
      );
    }
    function StopIcon(size) {
      return h('svg', { width: size || 13, height: size || 13, viewBox: '0 0 24 24', fill: 'currentColor', stroke: 'none' },
        h('rect', { x: 5, y: 5, width: 14, height: 14, rx: 2 })
      );
    }
    function CloseIcon(size) {
      return h('svg', { width: size || 16, height: size || 16, viewBox: '0 0 24 24', fill: 'none', stroke: 'currentColor', strokeWidth: 2, strokeLinecap: 'round' },
        h('line', { x1: 18, y1: 6, x2: 6, y2: 18 }),
        h('line', { x1: 6, y1: 6, x2: 18, y2: 18 })
      );
    }
    function WhaleGirlIcon(size) {
      const iconSize = size || 18;
      return h('svg', {
        width: iconSize,
        height: iconSize,
        viewBox: '0 0 256 256',
        style: { display: 'block', flexShrink: 0 },
        focusable: 'false',
        'aria-hidden': 'true',
      },
        h('rect', { x: 6, y: 6, width: 244, height: 244, rx: 56, fill: '#082033' }),
        h('circle', { cx: 210, cy: 52, r: 48, fill: '#0C3651' }),
        h('circle', { cx: 34, cy: 214, r: 58, fill: '#0A2D44' }),
        h('g', { fill: 'none', stroke: '#4BC8E8', strokeWidth: 3, opacity: 0.55 },
          h('circle', { cx: 42, cy: 72, r: 8 }),
          h('circle', { cx: 219, cy: 135, r: 5 }),
          h('circle', { cx: 207, cy: 101, r: 3 })
        ),
        h('path', { fill: '#185A84', d: 'M128 34C80 34 52 65 56 111C58 139 45 158 24 177C57 181 84 171 96 154C101 179 112 198 128 212C144 198 155 179 160 154C172 171 199 181 232 177C211 158 198 139 200 111C204 65 176 34 128 34Z' }),
        h('path', { fill: 'none', stroke: '#2C84B2', strokeWidth: 8, strokeLinecap: 'round', d: 'M78 112C79 84 92 65 111 53' }),
        h('path', { fill: 'none', stroke: '#2C84B2', strokeWidth: 8, strokeLinecap: 'round', d: 'M179 112C178 84 166 66 148 53' }),
        h('path', { fill: '#F0FBFF', d: 'M82 212C88 192 106 181 128 181C150 181 168 192 174 212L174 242L82 242Z' }),
        h('path', { fill: '#39C4E7', d: 'M98 184L128 207L158 184L148 180L128 197L108 180Z' }),
        h('path', { fill: '#067FA9', d: 'M122 207L128 218L134 207L128 201Z' }),
        h('ellipse', { cx: 128, cy: 126, rx: 55, ry: 56, fill: '#FFE4D4' }),
        h('path', { fill: '#2676A3', d: 'M73 113C74 77 93 50 128 50C163 50 182 77 183 113C174 93 160 84 145 82C141 94 135 103 128 109C121 103 115 94 111 82C96 84 82 93 73 113Z' }),
        h('path', { fill: 'none', stroke: '#48B9E0', strokeWidth: 7, strokeLinecap: 'round', d: 'M99 71C108 62 118 58 128 57' }),
        h('path', { fill: '#5BD9F4', d: 'M172 83C171 66 159 52 139 43C149 33 166 31 174 38C183 31 199 33 209 42C188 51 175 66 172 83Z' }),
        h('path', { fill: 'none', stroke: '#D3FAFF', strokeWidth: 4, strokeLinecap: 'round', opacity: 0.9, d: 'M174 44C180 38 187 36 194 37' }),
        h('ellipse', { cx: 105, cy: 132, rx: 13, ry: 17, fill: '#09283B' }),
        h('ellipse', { cx: 151, cy: 132, rx: 13, ry: 17, fill: '#09283B' }),
        h('circle', { cx: 101, cy: 126, r: 4, fill: '#FFFFFF' }),
        h('circle', { cx: 147, cy: 126, r: 4, fill: '#FFFFFF' }),
        h('circle', { cx: 109, cy: 139, r: 2, fill: '#5CD5F0' }),
        h('circle', { cx: 155, cy: 139, r: 2, fill: '#5CD5F0' }),
        h('ellipse', { cx: 84, cy: 153, rx: 10, ry: 5, fill: '#F5A8B8', opacity: 0.7 }),
        h('ellipse', { cx: 172, cy: 153, rx: 10, ry: 5, fill: '#F5A8B8', opacity: 0.7 }),
        h('path', { fill: 'none', stroke: '#8D4E5B', strokeWidth: 4, strokeLinecap: 'round', d: 'M119 157Q128 166 137 157' }),
        h('g', { fill: 'none', stroke: '#57D5F2', strokeWidth: 4, strokeLinecap: 'round', opacity: 0.75 },
          h('path', { d: 'M34 46C34 40 39 36 45 36' }),
          h('path', { d: 'M44 32C44 28 47 25 51 25' })
        )
      );
    }

    function usableLanIps(ips) {
      return (ips || []).filter((ip) => !/^198\.18\./.test(ip) && !/^169\.254\./.test(ip));
    }

    function ipToLongSafe(ip) {
      const parts = String(ip).split('.');
      if (parts.length !== 4) return null;
      let n = 0;
      for (const part of parts) {
        const v = Number(part);
        if (!Number.isInteger(v) || v < 0 || v > 255) return null;
        n = ((n << 8) + v) >>> 0;
      }
      return n;
    }

    function inCidrList(ip, cidrs) {
      const target = ipToLongSafe(ip);
      if (target === null) return false;
      for (const cidr of cidrs || []) {
        const text = String(cidr || '');
        const slash = text.indexOf('/');
        if (slash < 0) continue;
        const net = ipToLongSafe(text.slice(0, slash));
        const bits = Number(text.slice(slash + 1));
        if (net === null || !Number.isInteger(bits) || bits < 0 || bits > 32) continue;
        const mask = bits === 0 ? 0 : (~0 << (32 - bits)) >>> 0;
        if (((target & mask) >>> 0) === ((net & mask) >>> 0)) return true;
      }
      return false;
    }

    // ---- IP 来源分类 (纯展示: 本机 / 组网·代理 / 局域网 / 公网) ----
    // overlayCidrs 来自网关 (虚拟网卡 + CGNAT 段), 用于把 EasyTier/Clash 这类组网来源单独标出来
    function classifyIp(ip, overlayCidrs) {
      const value = String(ip || '');
      if (!value || value === 'unknown' || value === '-') return { label: '未知', title: '网关未能识别来源 IP', color: 'var(--dsw-alias-label-secondary)', bg: 'var(--dsw-alias-bg-layer-2)', border: 'var(--dsw-alias-border-l2)' };
      if (/^127\./.test(value) || value === '::1' || value === 'localhost') return { label: '本机', title: '本机回环地址', color: 'var(--dsw-alias-brand-primary)', bg: 'color-mix(in srgb,var(--dsw-alias-brand-primary) 9%,var(--dsw-alias-bg-layer-1))', border: 'color-mix(in srgb,var(--dsw-alias-brand-primary) 30%,var(--dsw-alias-bg-layer-1))' };
      const overlayLike = inCidrList(value, overlayCidrs)
        || /^(169\.254\.|198\.(18|19)\.)/.test(value)
        || /^(fc|fd|fe80)/i.test(value);
      if (overlayLike) return { label: '组网/代理', title: 'EasyTier / Clash tun / CGNAT 等虚拟网段', color: 'var(--dsw-alias-state-warn-primary)', bg: 'color-mix(in srgb,var(--dsw-alias-state-warn-primary) 9%,var(--dsw-alias-bg-layer-1))', border: 'color-mix(in srgb,var(--dsw-alias-state-warn-primary) 30%,var(--dsw-alias-bg-layer-1))' };
      if (/^(10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.)/.test(value)) return { label: '局域网', title: '局域网私网地址', color: 'var(--dsw-alias-state-success-primary)', bg: 'color-mix(in srgb,var(--dsw-alias-state-success-primary) 9%,var(--dsw-alias-bg-layer-1))', border: 'color-mix(in srgb,var(--dsw-alias-state-success-primary) 30%,var(--dsw-alias-bg-layer-1))' };
      return { label: '公网', title: '公网地址', color: 'var(--dsw-alias-brand-primary)', bg: 'color-mix(in srgb,var(--dsw-alias-brand-primary) 9%,var(--dsw-alias-bg-layer-1))', border: 'color-mix(in srgb,var(--dsw-alias-brand-primary) 30%,var(--dsw-alias-bg-layer-1))' };
    }

    // ---- 设备按浏览器指纹分组 (UA 相同视为同一「浏览器指纹」) ----
    function fingerprintOf(dev) {
      const name = String((dev && dev.name) || '未知设备');
      const ua = String((dev && dev.ua) || '');
      return ua ? name + '\u0000' + ua : name;
    }

    function groupDevices(list) {
      const map = new Map();
      for (const dev of list) {
        const key = fingerprintOf(dev);
        if (!map.has(key)) {
          map.set(key, { key, label: dev.name || '未知设备', devices: [], ips: [], lastActiveAt: '' });
        }
        const group = map.get(key);
        group.devices.push(dev);
        for (const ip of [dev.createdIp, dev.lastIp]) {
          if (ip && group.ips.indexOf(ip) < 0) group.ips.push(ip);
        }
        const stamp = dev.lastActiveAt || dev.createdAt || '';
        if (stamp > group.lastActiveAt) group.lastActiveAt = stamp;
      }
      return Array.from(map.values()).sort((a, b) => (a.lastActiveAt < b.lastActiveAt ? 1 : -1));
    }

    async function checkedJson(response) {
      const result = await response.json();
      if (!response.ok || result.ok === false) throw new Error(result.error || `HTTP ${response.status}`);
      return result;
    }

    // ---- 改动型请求: 统一带 x-gw-request, 网关与插件都会校验 (也是一道 CSRF 防线) ----
    function postJson(path, body) {
      const init = {
        method: 'POST',
        headers: { 'content-type': 'application/json', 'x-gw-request': '1' },
      };
      if (body !== undefined) init.body = JSON.stringify(body);
      return fetch(path, { ...init, signal: AbortSignal.timeout(30000) });
    }

    // ---- Gateway Status Hook ----
    function useGwStatus(open) {
      const [state, setState] = React.useState({ kind: 'loading' });
      const refresh = React.useCallback(() => {
        setState((prev) => ({ ...prev, refreshing: true }));
        return fetch('/api/gw/status', { cache: 'no-store', signal: AbortSignal.timeout(12000) })
          .then((r) => r.ok ? r.json() : Promise.reject(new Error('HTTP ' + r.status)))
          .then((data) => { setState({ kind: 'ready', data, refreshing: false }); return data; })
          .catch((e) => {
            setState({ kind: 'error', error: String((e && e.message) || e), refreshing: false });
            return null;
          });
      }, []);

      React.useEffect(() => {
        if (!open) return;
        refresh();
      }, [open, refresh]);

      return [state, refresh];
    }

    // ---- Task activity + notification helpers ----
    const ACTIVITY_POLL_MS = 3000;
    const ACTIVITY_ENTRY_POLL_MS = 10000;
    const ACTIVITY_SEEN_KEY = 'dsh-gateway:last-seen-notification';
    let sessionOpener = null;

    function isValidSessionId(value) {
      return typeof value === 'string' && /^[A-Za-z0-9_-]{1,128}$/.test(value);
    }

    function openGatewaySession(sessionId) {
      if (sessionOpener === null || !isValidSessionId(sessionId)) return false;
      try {
        sessionOpener(sessionId);
        return true;
      } catch (error) {
        console.warn('dsh-gateway: could not open session', error);
        return false;
      }
    }

    function readSeenEventId() {
      try { return window.localStorage.getItem(ACTIVITY_SEEN_KEY) || ''; } catch { return ''; }
    }

    function markActivityEventsSeen(events) {
      const latest = Array.isArray(events) ? events[0]?.eventId : '';
      if (!latest) return;
      try { window.localStorage.setItem(ACTIVITY_SEEN_KEY, latest); } catch { /* storage may be blocked */ }
    }

    function countUnreadActivity(events, readEventIds) {
      if (!Array.isArray(events) || events.length === 0) return 0;
      if (Array.isArray(readEventIds)) {
        const read = new Set(readEventIds);
        return events.filter((event) => event && !read.has(event.eventId)).length;
      }
      const seen = readSeenEventId();
      if (!seen) return events.length;
      const index = events.findIndex((event) => event && event.eventId === seen);
      return index < 0 ? events.length : index;
    }

    function useActivityFeed(intervalMs) {
      const [state, setState] = React.useState({ phase: 'loading', data: null, error: '' });
      const refresh = React.useCallback(() => {
        return fetch('/api/gw/activity', { cache: 'no-store', signal: AbortSignal.timeout(8000) })
          .then(checkedJson)
          .then((data) => {
            setState({ phase: 'ready', data, error: '' });
            return data;
          })
          .catch((error) => {
            const message = String((error && error.message) || error);
            setState((previous) => ({
              phase: previous.data ? 'ready' : 'error',
              data: previous.data,
              error: message,
            }));
            return null;
          });
      }, []);
      React.useEffect(() => {
        let active = true;
        const load = () => { if (active) refresh(); };
        load();
        const timer = setInterval(load, intervalMs);
        return () => { active = false; clearInterval(timer); };
      }, [intervalMs, refresh]);
      return [state, refresh];
    }

    function installSessionDeepLink(ctx) {
      if (ctx === null || typeof ctx !== 'object' || typeof ctx.inject !== 'function') return;
      ctx.inject(['uiWorkspace'], (scope) => {
        const opener = (sessionId) => scope.uiWorkspace.openSession(sessionId);
        sessionOpener = opener;
        const bridge = (sessionId) => openGatewaySession(sessionId);
        const startSession = () => {
          if (sessionOpener !== opener) return false;
          try {
            if (typeof scope.uiWorkspace?.startSession !== 'function') return false;
            scope.uiWorkspace.startSession();
            return true;
          } catch (error) {
            console.warn('dsh-gateway: could not start session', error);
            return false;
          }
        };
        if (typeof window !== 'undefined') {
          window.__dshGatewayOpenSession = bridge;
          window.__dshGatewayStartSession = startSession;
        }
        if (typeof window !== 'undefined' && window.location) {
          try {
            const url = new URL(window.location.href);
            const sessionId = url.searchParams.get('dsh_session');
            if (isValidSessionId(sessionId)) {
              url.searchParams.delete('dsh_session');
              if (window.history && typeof window.history.replaceState === 'function') {
                window.history.replaceState(window.history.state, '', `${url.pathname}${url.search}${url.hash}`);
              }
              setTimeout(() => {
                if (!openGatewaySession(sessionId)) console.warn('dsh-gateway: session deep link could not be opened', sessionId);
              }, 0);
            }
          } catch (error) {
            console.warn('dsh-gateway: invalid session deep link', error);
          }
        }
        return () => {
          if (sessionOpener === opener) sessionOpener = null;
          if (typeof window === 'undefined') return;
          if (window.__dshGatewayOpenSession === bridge) delete window.__dshGatewayOpenSession;
          if (window.__dshGatewayStartSession === startSession) delete window.__dshGatewayStartSession;
        };
      });
    }

    // ---- Main Gateway Panel Modal (「简白天蓝」主题) ----
    function GatewayPanel(props) {
      const onClose = props.onClose;
      const [status, refresh] = useGwStatus(true);
      const data = status.kind === 'ready' ? status.data : null;
      // 网关会告诉面板: 当前凭证是口令会话/内部密钥 (可管理) 还是扫码设备 (只读)
      const canManage = !!data && data.canManage !== false;
      const ensureCanManage = () => {
        if (canManage) return true;
        setApiError('当前是扫码设备（只读）：修改口令 / 撤销设备 / 轮换密钥请用网关口令登录后再操作。');
        return false;
      };

      const [activeTab, setActiveTab] = React.useState('tasks'); // 工作台优先，扫码是连接动作
      const [qrMode, setQrMode] = React.useState('remote'); // 'remote' | 'lan'
      const [selectedLanIp, setSelectedLanIp] = React.useState(null);
      const [busy, setBusy] = React.useState('');

      // Pairing Token state (一次性配对令牌)
      const [pairToken, setPairToken] = React.useState('');
      const [pairId, setPairId] = React.useState('');
      const [pairReceipt, setPairReceipt] = React.useState(undefined);
      const [pairExpiresAt, setPairExpiresAt] = React.useState(0);
      const [pairCountdown, setPairCountdown] = React.useState(0);
      const [pairLoading, setPairLoading] = React.useState(false);

      // Copy feedback states
      const [copiedUrl, setCopiedUrl] = React.useState(false);
      const [copiedRawUrl, setCopiedRawUrl] = React.useState(false);
      const [copiedLan, setCopiedLan] = React.useState('');
      const [copiedRemoteId, setCopiedRemoteId] = React.useState('');

      // 设备凭证有效期 / 密钥总览 / 操作错误提示
      const [ttlDays, setTtlDays] = React.useState(365);
      const [keySummary, setKeySummary] = React.useState(null);
      const [apiError, setApiError] = React.useState('');
      const [confirmRequest, setConfirmRequest] = React.useState(undefined);
      const confirmReturnFocusRef = React.useRef(null);
      const closeConfirm = () => {
        const previous = confirmReturnFocusRef.current;
        confirmReturnFocusRef.current = null;
        setConfirmRequest(undefined);
        if (previous && typeof previous.focus === 'function') setTimeout(() => previous.focus(), 0);
      };
      const askConfirm = (title, detail, confirmLabel, action) => {
        if (!ensureCanManage()) return;
        if (typeof document !== 'undefined') confirmReturnFocusRef.current = document.activeElement;
        setConfirmRequest({ title, detail, confirmLabel, action });
      };
      const [revokeOnPwChange, setRevokeOnPwChange] = React.useState(false);
      const [groupOpen, setGroupOpen] = React.useState({});

      // Device management & Audit logs states
      const [devices, setDevices] = React.useState([]);
      const [devicesLoading, setDevicesLoading] = React.useState(false);
      const [editingDeviceId, setEditingDeviceId] = React.useState('');
      const [editingDeviceLabel, setEditingDeviceLabel] = React.useState('');
      const [auditLogs, setAuditLogs] = React.useState([]);
      const [showLogs, setShowLogs] = React.useState(false);
      const [showLan, setShowLan] = React.useState(false);

      // Password edit form states (不存明文，纯 scrypt 重设)
      const [editPwOpen, setEditPwOpen] = React.useState(false);
      const [newPw1, setNewPw1] = React.useState('');
      const [newPw2, setNewPw2] = React.useState('');
      const [editPwErr, setEditPwErr] = React.useState('');
      const [pwNotice, setPwNotice] = React.useState('');
      const [pwNoticeType, setPwNoticeType] = React.useState('info');

      // Remote address add form states
      const [addOpen, setAddOpen] = React.useState(false);
      const [editingRemoteId, setEditingRemoteId] = React.useState('');
      const [addLabel, setAddLabel] = React.useState('');
      const [addUrl, setAddUrl] = React.useState('');
      const [addErr, setAddErr] = React.useState('');

      // QR fallback state
      const dialogRef = React.useRef(null);
      React.useEffect(() => {
        const previous = document.activeElement;
        dialogRef.current?.focus();
        return () => previous?.focus?.();
      }, []);

      function handleDialogKey(event) {
        if (event.isComposing) return;
        if (event.key === 'Escape') {
          event.stopPropagation();
          onClose();
        }
        if (event.key !== 'Tab') return;
        const controls = [...event.currentTarget.querySelectorAll('button:enabled, input:enabled, a[href], select:enabled')]
          .filter(control => control.getClientRects().length);
        const first = controls[0];
        const last = controls.at(-1);
        if (event.target === (event.shiftKey ? first : last) || event.target === event.currentTarget) {
          event.preventDefault();
          (event.shiftKey ? last : first)?.focus();
        }
      }

      async function copyToClipboard(text, onSuccess) {
        if (!text) return;
        const field = document.createElement('textarea');
        try {
          if (navigator.clipboard?.writeText) await navigator.clipboard.writeText(text);
          else {
            field.value = text;
            field.style.cssText = 'position:fixed;opacity:0';
            dialogRef.current.appendChild(field);
            field.select();
            if (!document.execCommand('copy')) throw new Error('浏览器不支持复制');
          }
          onSuccess();
        } catch (error) {
          setApiError(`复制失败，请检查剪贴板权限或手动复制。${error.message}`);
        } finally {
          field.remove();
        }
      }

      const [qrError, setQrError] = React.useState(false);

      // 所有管理调用统一走同源接口 (DSH → 插件 → 内部管理密钥), 不再跨源直连 3081

      // 生成全新一次性配对令牌 (Pairing Token)
      const refreshPairToken = React.useCallback(() => {
        if (!canManage) {
          setApiError('扫码设备只读：扫码配对令牌需要在已通过口令登录的面板里生成。');
          return;
        }
        setPairLoading(true);
        setQrError(false);
        setCopiedUrl(false);
        setPairToken('');
        setPairExpiresAt(0);
        setPairCountdown(0);
        setApiError('');
        postJson('/api/gw/pair/create')
          .then(checkedJson)
          .then((d) => {
            if (!d.token || !(d.expiresAt > Date.now())) throw new Error('未收到有效配对码，请重试');
            setPairToken(d.token);
            setPairId(d.pairId || '');
            setPairReceipt(null);
            setPairExpiresAt(d.expiresAt);
            setPairCountdown(Math.max(0, Math.ceil((d.expiresAt - Date.now()) / 1000)));
          })
          .catch((e) => setApiError('生成配对令牌失败: ' + String((e && e.message) || e)))
          .finally(() => setPairLoading(false));
      }, [canManage]);

      const cancelPairToken = () => {
        if (!pairId || busy) return;
        setBusy('pair');
        setApiError('');
        postJson('/api/gw/pair/cancel', { pairId })
          .then(checkedJson)
          .then(() => {
            setPairToken('');
            setPairExpiresAt(0);
            setPairCountdown(0);
          })
          .catch((error) => setApiError('二维码暂时不能作废：' + error.message))
          .finally(() => setBusy(''));
      };

      // 配对 Token 倒计时计时器
      React.useEffect(() => {
        if (!pairExpiresAt) return;
        const timer = setInterval(() => {
          const remain = Math.max(0, Math.ceil((pairExpiresAt - Date.now()) / 1000));
          setPairCountdown(remain);
          if (remain <= 0) {
            clearInterval(timer);
          }
        }, 1000);
        return () => clearInterval(timer);
      }, [pairExpiresAt]);

      // 扫码是用户明确触发的动作；普通刷新和打开面板不再静默签发新凭证。
      React.useEffect(() => {
        if (!canManage || !pairId || !pairToken || activeTab !== 'qr') return;
        let alive = true;
        const poll = () => {
          fetch(`/api/gw/pair/status?id=${encodeURIComponent(pairId)}`, { cache: 'no-store' })
            .then((response) => response.ok ? response.json() : Promise.reject(new Error('HTTP ' + response.status)))
            .then((result) => {
              if (!alive) return;
              if (result.status === 'paired') {
                setPairReceipt(result);
                setPairToken('');
                setPairExpiresAt(0);
                setPairCountdown(0);
              } else if (['expired', 'cancelled', 'superseded'].includes(result.status)) {
                setPairToken('');
                setPairExpiresAt(0);
                setPairCountdown(0);
              }
            })
            .catch(() => {});
        };
        poll();
        const timer = setInterval(poll, 1500);
        return () => { alive = false; clearInterval(timer); };
      }, [canManage, pairId, pairToken, activeTab]);

      // 同步设备凭证有效期
      React.useEffect(() => {
        const cfg = data && data.gateway && data.gateway.config;
        if (cfg && typeof cfg.deviceTtlDays === 'number') setTtlDays(cfg.deviceTtlDays);
      }, [data]);

      // 密钥/凭证总览
      const fetchKeySummary = React.useCallback(() => {
        fetch('/api/gw/keys', { cache: 'no-store' })
          .then(checkedJson)
          .then((d) => { if (d && d.ok) setKeySummary(d); })
          .catch((error) => setApiError('读取凭证状态失败：' + error.message));
      }, []);

      // 保存设备凭证有效期
      const handleSaveTtl = () => {
        if (!ensureCanManage()) return;
        if (!Number.isInteger(Number(ttlDays)) || ttlDays < 1 || ttlDays > 3650) {
          setApiError('设备有效期请输入 1 到 3650 之间的整数。');
          return;
        }
        setBusy('ttl');
        setApiError('');
        postJson('/api/gw/config', { deviceTtlDays: Number(ttlDays) })
          .then(checkedJson)
          .then((d) => {
            if (d && d.ok && d.config) {
              setTtlDays(d.config.deviceTtlDays);
              refresh();
              fetchKeySummary();
            }
          })
          .catch((e) => setApiError('保存失败: ' + String((e && e.message) || e)))
          .finally(() => setBusy(''));
      };

      // 轮换内部管理密钥
      const handleRotateKey = () => {
        askConfirm('轮换内部管理密钥？', '插件会立即使用新密钥，旧密钥马上失效。已打开的自动操作可能需要更新配置。', '轮换密钥', () => {
          setBusy('rotateKey');
          setApiError('');
          postJson('/api/gw/keys/rotate')
            .then(checkedJson)
            .then(() => { fetchKeySummary(); refresh(); })
            .catch((e) => setApiError('轮换失败: ' + String((e && e.message) || e)))
            .finally(() => setBusy(''));
        });
      };

      // 强制全部会话重新登录
      const handleRevokeSessions = () => {
        askConfirm('让所有浏览器重新登录？', '包括当前这一台。手机上的扫码设备凭证不会因此撤销，但已经登录的网页会话会立即退出。', '让全部会话失效', () => {
          setBusy('revokeSessions');
          setApiError('');
          postJson('/api/gw/sessions/revoke')
            .then(checkedJson)
            .then(() => { fetchKeySummary(); refresh(); })
            .catch((e) => setApiError('操作失败: ' + String((e && e.message) || e)))
            .finally(() => setBusy(''));
        });
      };

      // 获取已授权设备列表
      const fetchDevices = React.useCallback(() => {
        setDevicesLoading(true);
        fetch('/api/gw/devices', { cache: 'no-store' })
          .then(checkedJson)
          .then((d) => {
            if (d && d.ok && Array.isArray(d.devices)) setDevices(d.devices);
          })
          .catch((e) => setApiError('读取设备失败: ' + String((e && e.message) || e)))
          .finally(() => setDevicesLoading(false));
      }, []);

      const saveDeviceLabel = (deviceId) => {
        if (!ensureCanManage()) return;
        setBusy('rename_' + deviceId);
        setApiError('');
        postJson('/api/gw/devices/update', { deviceId, label: editingDeviceLabel.trim() })
          .then(checkedJson)
          .then(() => {
            setEditingDeviceId('');
            setEditingDeviceLabel('');
            fetchDevices();
          })
          .catch((e) => setApiError('设备备注未保存：' + String((e && e.message) || e)))
          .finally(() => setBusy(''));
      };

      // 撤销设备授权 (单台 / 一组 / 全部)
      const postRevoke = (payload, busyKey) => {
        if (!canManage) {
          setApiError('扫码设备只读：撤销设备需要在已通过口令登录的面板里操作。');
          return Promise.resolve();
        }
        setBusy(busyKey);
        setApiError('');
        return postJson('/api/gw/devices/revoke', payload)
          .then(checkedJson)
          .then(() => { fetchDevices(); fetchKeySummary(); })
          .catch((e) => setApiError('撤销失败: ' + String((e && e.message) || e)))
          .finally(() => setBusy(''));
      };

      const handleRevokeDevice = (deviceId) => {
        askConfirm('撤销这台设备？', '它会立即退出，并断开当前的通知连接。以后需要重新扫码配对。', '撤销这台设备', () => {
          void postRevoke({ deviceId }, 'revoke_' + deviceId);
        });
      };

      const handleRevokeGroup = async (ids) => {
        askConfirm(`撤销这组 ${ids.length} 台设备？`, '这些设备会立即退出，并断开各自的连接。以后每一台都需要重新扫码。', '撤销这一组', async () => {
          let completed = 0;
          setBusy('revoke_group');
          setApiError('');
          try {
            for (const id of ids) {
              await postJson('/api/gw/devices/revoke', { deviceId: id }).then(checkedJson);
              completed++;
            }
          } catch (error) {
            setApiError(`已处理 ${completed}/${ids.length} 台，撤销中断，请核对设备列表。${error.message}`);
          } finally {
            fetchDevices();
            fetchKeySummary();
            setBusy('');
          }
        });
      };

      const handleRevokeAll = () => {
        askConfirm('撤销全部已配对设备？', '所有手机和平板都会立即退出通知和网页会话，需要重新扫码才能访问。', '撤销全部设备', () => {
          void postRevoke({ all: true }, 'revoke_all');
        });
      };

      // 获取最近审计日志
      const fetchAuditLogs = () => {
        fetch('/api/gw/logs', { cache: 'no-store' })
          .then(checkedJson)
          .then((d) => {
            if (d && d.ok && Array.isArray(d.logs)) setAuditLogs(d.logs);
          })
          .catch((e) => setApiError('读取日志失败: ' + String((e && e.message) || e)));
      };



      // 切换到安全 Tab 时加载设备列表
      React.useEffect(() => {
        if (data?.alive && activeTab === 'settings') {
          fetchDevices();
          fetchKeySummary();
        }
      }, [activeTab, data?.alive, fetchDevices, fetchKeySummary]);

      const [activity, refreshActivity] = useActivityFeed(ACTIVITY_POLL_MS);
      const activityReadIds = Array.isArray(activity.data && activity.data.readEventIds) ? activity.data.readEventIds : null;
      const unreadActivity = activity.phase === 'ready'
        ? countUnreadActivity(activity.data && activity.data.events, activityReadIds) : 0;
      const markActivityRead = (payload) => {
        setApiError('');
        postJson('/api/gw/notify/read', payload)
          .then(checkedJson)
          .then(() => refreshActivity())
          .catch((error) => setApiError('未能保存通知已读状态：' + error.message));
      };

      // Control actions: start | stop | restart
      const handleControl = (action) => {
        if (!ensureCanManage() || busy) return;
        const perform = () => {
          setBusy(action);
          setApiError('');
          postJson('/api/gw/control', { action })
            .then(checkedJson)
            .then(refresh)
            .then(next => {
              if (action === 'restart' && next?.alive && next.canManage !== false) refreshPairToken();
            })
            .catch(error => setApiError(`网关操作未确认，请刷新状态后重试。${error.message}`))
            .finally(() => setBusy(''));
        };
        if (action === 'start') {
          perform();
          return;
        }
        askConfirm(action === 'stop' ? '停止网关？' : '重启网关？', '这台网关上的远程会话会被中断，已建立的网页连接需要重新加载。', action === 'stop' ? '停止网关' : '重启网关', perform);
      };

      // 纯加盐 scrypt 重设密码（零明文）
      const handleSaveCustomPassword = () => {
        setEditPwErr('');
        if (newPw1.length < 6) {
          setEditPwErr('口令长度至少需 6 位');
          return;
        }
        if (newPw1 !== newPw2) {
          setEditPwErr('两次输入的口令不一致');
          return;
        }
        if (!ensureCanManage()) return;
        setBusy('savePw');
        postJson('/api/gw/password', { password: newPw1, revokeDevices: revokeOnPwChange })
          .then(checkedJson)
          .then((d) => {
            if (d && d.ok) {
              setEditPwOpen(false);
              setNewPw1('');
              setNewPw2('');
              setPwNotice(d.devicesRevoked > 0
                ? '口令已更新，并撤销了 ' + d.devicesRevoked + ' 台设备（需重新扫码）'
                : '口令已更新（加盐 scrypt），全部会话已失效');
              setPwNoticeType('success');
              fetchDevices();
              fetchKeySummary();
              refresh();
            } else {
              throw new Error((d && d.error) || '修改失败');
            }
          })
          .catch((e) => setEditPwErr(String((e && e.message) || e)))
          .finally(() => setBusy(''));
      };

      // Remote address operations (add, remove, activate)
      const handleRemoteOp = async (op, extra, alreadyConfirmed = false) => {
        if (!ensureCanManage() || busy) return;
        if (op === 'remove' && !alreadyConfirmed) {
          askConfirm('删除这个访问地址？', '若它正在使用，网关会切换到其他可用地址。通过旧地址打开的链接不会自动迁移。', '删除地址', () => { void handleRemoteOp('remove', extra, true); });
          return;
        }
        setBusy('remote');
        setAddErr('');
        setApiError('');
        let added = false;
        try {
          const result = await postJson('/api/gw/remotes', { op, ...extra }).then(checkedJson);
          if (op === 'add' || op === 'update') {
            added = true;
            setAddOpen(false);
            setAddLabel('');
            setAddUrl('');
            setEditingRemoteId('');
            if (op === 'add' && result.remote?.id && result.activeId !== result.remote.id) {
              await postJson('/api/gw/remotes', { op: 'activate', id: result.remote.id }).then(checkedJson);
            }
          }
        } catch (error) {
          if (op === 'add' && !added) setAddErr(error.message);
          else setApiError((added ? '地址已保存，启用失败：' : '地址操作失败：') + error.message);
        } finally {
          await refresh();
          setBusy('');
        }
      };

      // Computations for URLs
      const wanUrl = (data && data.loginUrl) || '';
      const lanList = data ? usableLanIps(data.lanIps) : [];
      const currentLanIp = selectedLanIp || (lanList.length > 0 ? lanList[0] : '');
      const lanUrl = currentLanIp ? `http://${currentLanIp}:3081` : '';

      // Base Target URL (原始地址)
      const baseTargetUrl = qrMode === 'remote' ? wanUrl : lanUrl;

      // Scan URL: 一律使用一次性配对令牌 (任何来源都要先过凭证校验, 没有免密直连)
      const scanUrl = (() => {
        if (!baseTargetUrl) return '';
        if (pairToken && pairCountdown > 0) {
          const origin = new URL(baseTargetUrl).origin;
          return `${origin}/__gw/pair?t=${pairToken}`;
        }
        return '';
      })();

      // QR Image URL: 统一由插件本地生成 (同源 /api/gw/qr), 不再跨源直连 3081
      const qrImageUrl = scanUrl ? `/api/gw/qr?u=${encodeURIComponent(scanUrl)}` : '';

      // Quick Tunnel info
      const quickUrl = (data && data.tunnelUrl) || '';
      const isQuickActive = !data ? false : (!data.activeRemote && Boolean(quickUrl));

      // -------------------------------------------------------------
      // Render: Status Pill & Controls (简白天蓝)
      // -------------------------------------------------------------
      function renderStatusBar() {
        const isAlive = data && data.alive;
        return h('div', {
          className: 'dsh-gw-status',
          style: {
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'space-between',
            background: 'var(--dsw-alias-bg-layer-2)',
            border: '1px solid var(--dsw-alias-border-l2)',
            borderRadius: 12,
            padding: '10px 14px',
            marginBottom: 16,
            gap: 12,
          },
        },
          h('div', { style: { display: 'flex', alignItems: 'center', gap: 10, minWidth: 0 } },
            h('div', {
              style: {
                width: 10,
                height: 10,
                borderRadius: '50%',
                background: isAlive ? 'var(--dsw-alias-brand-primary)' : 'var(--dsw-alias-state-warn-primary)',
                boxShadow: isAlive ? '0 0 10px rgba(2, 132, 199, 0.6)' : 'none',
                animation: isAlive ? 'dshGwPulse 2.5s infinite' : 'none',
                flexShrink: 0,
              },
            }),
            h('div', { style: { minWidth: 0 } },
              h('div', { style: { fontSize: 13, fontWeight: 600, color: 'var(--dsw-alias-label-primary)', lineHeight: 1.3 } },
                isAlive ? '网关运行中 (:3081)' : '网关已停止'
              ),
              h('div', { style: { fontSize: 11, color: 'var(--dsw-alias-label-secondary)', whiteSpace: 'nowrap', overflow: 'hidden', textOverflow: 'ellipsis' } },
                isAlive
                  ? (data.publicSource === 'custom' && data.activeRemote ? `公网: ${data.activeRemote.label} (${data.activeRemote.baseUrl})` : (quickUrl ? `Quick Tunnel 临时外网` : '仅局域网直连'))
                  : '启动网关后即可扫码或远程访问'
              )
            )
          ),
          h('div', { style: { display: 'flex', gap: 6, flexShrink: 0 } },
            canManage && (isAlive ? [
              h('button', {
                key: 'restart',
                type: 'button',
                className: 'dsh-gw-btn',
                disabled: !!busy || !canManage,
                onClick: () => handleControl('restart'),
                style: {
                  background: 'var(--dsw-alias-bg-layer-1)',
                  border: '1px solid var(--dsw-alias-border-l2)',
                  borderRadius: 8,
                  padding: '5px 10px',
                  fontSize: 12,
                  fontWeight: 500,
                  color: 'var(--dsw-alias-label-primary)',
                  boxShadow: '0 1px 2px rgba(0,0,0,0.04)',
                },
              }, RefreshIcon(13, busy === 'restart'), busy === 'restart' ? '重启中…' : '重启'),
              h('button', {
                key: 'stop',
                type: 'button',
                className: 'dsh-gw-btn',
                disabled: !!busy || !canManage,
                onClick: () => handleControl('stop'),
                style: {
                  background: 'color-mix(in srgb,var(--dsw-alias-state-error-primary) 9%,var(--dsw-alias-bg-layer-1))',
                  border: '1px solid color-mix(in srgb,var(--dsw-alias-state-error-primary) 30%,var(--dsw-alias-bg-layer-1))',
                  borderRadius: 8,
                  padding: '5px 10px',
                  fontSize: 12,
                  fontWeight: 500,
                  color: 'var(--dsw-alias-state-error-primary)',
                },
              }, StopIcon(12), '停止')
            ] : h('button', {
              type: 'button',
              className: 'dsh-gw-btn',
              disabled: !!busy || !canManage,
              onClick: () => handleControl('start'),
              style: {
                background: 'var(--dsw-alias-brand-primary)',
                border: 'none',
                borderRadius: 8,
                padding: '6px 14px',
                fontSize: 12,
                fontWeight: 600,
                color: '#ffffff',
                boxShadow: '0 2px 8px rgba(2, 132, 199, 0.35)',
              },
            }, PlayIcon(12), busy === 'start' ? '启动中…' : '启动网关'))
          )
        );
      }

      // -------------------------------------------------------------
      // Render: Tab 1 扫码连接 (一次性安全配对令牌)
      // -------------------------------------------------------------
      function renderQrTab() {
        if (!data || !data.alive) {
          return h('div', {
            style: {
              background: 'var(--dsw-alias-bg-layer-2)',
              border: '1px dashed var(--dsw-alias-border-l2)',
              borderRadius: 16,
              padding: '36px 20px',
              textAlign: 'center',
              display: 'flex',
              flexDirection: 'column',
              alignItems: 'center',
              gap: 12,
            },
          },
            h('div', {
              style: {
                width: 52,
                height: 52,
                borderRadius: 16,
                background: 'color-mix(in srgb,var(--dsw-alias-brand-primary) 9%,var(--dsw-alias-bg-layer-1))',
                border: '1px solid color-mix(in srgb,var(--dsw-alias-brand-primary) 30%,var(--dsw-alias-bg-layer-1))',
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'center',
                color: 'var(--dsw-alias-brand-primary)',
              },
            }, WhaleGirlIcon(44)),
            h('div', { style: { fontSize: 16, fontWeight: 600, color: 'var(--dsw-alias-label-primary)' } }, '网关尚未启动'),
            h('div', { style: { fontSize: 13, color: 'var(--dsw-alias-label-secondary)', maxWidth: 320, lineHeight: 1.5 } },
              '扫码连接需要网关进程提供反向代理与鉴权服务，请先启动网关。'
            ),
          );
        }

        if (!canManage) return h('p', null, '请在已用口令登录的设备上生成配对码。');
        if (pairReceipt && pairReceipt.status === 'paired' && pairReceipt.device) {
          const device = pairReceipt.device;
          const expiry = String(device.expiresAt || '').slice(0, 10);
          return h('div', { style: { display: 'flex', flexDirection: 'column', gap: 12, padding: '18px 0 4px' } },
            h('span', { role: 'status', style: { fontSize: 18, fontWeight: 600 } }, '已连接一台设备'),
            h('span', { style: { fontSize: 14 } }, device.label || device.name || '新设备'),
            h('span', { style: { fontSize: 12, color: 'var(--dsw-alias-label-secondary)' } }, `此设备可以查看会话与任务，不能修改网关设置。有效期至 ${expiry}。`),
            h('div', { style: { display: 'flex', gap: 8, alignItems: 'center' } },
              h('button', { type: 'button', className: 'dsh-gw-btn', style: { background: 'var(--dsw-alias-brand-primary)', color: '#ffffff', border: 'none', borderRadius: 8, padding: '8px 12px' }, onClick: refreshPairToken }, '连接另一台设备'),
              h('button', { type: 'button', className: 'dsh-gw-btn', onClick: () => { setPairReceipt(null); setActiveTab('settings'); } }, '查看设备')
            )
          );
        }
        const isTokenActive = !!scanUrl && !pairLoading;
        const pairStatus = pairLoading ? '生成中…' : qrError ? '二维码加载失败' : isTokenActive ? '等待扫码' : pairToken ? '配对已过期' : '等待生成配对码';

        return h('div', { style: { display: 'flex', flexDirection: 'column', gap: 14 } },
          // 模式切换: 公网远程 vs 局域网直连 (单个矢量图标)
          h('div', {
            style: {
              display: 'grid',
              gridTemplateColumns: '1fr 1fr',
              gap: 6,
              background: 'var(--dsw-alias-bg-layer-2)',
              padding: 4,
              borderRadius: 12,
              border: '1px solid var(--dsw-alias-border-l2)',
            },
          },
            h('button', {
              type: 'button',
              className: 'dsh-gw-btn dsh-gw-tab-btn' + (qrMode === 'remote' ? ' active' : ''),
              onClick: () => { setQrMode('remote'); setQrError(false); },
              style: {
                border: qrMode === 'remote' ? '1px solid color-mix(in srgb,var(--dsw-alias-brand-primary) 30%,var(--dsw-alias-bg-layer-1))' : '1px solid transparent',
                borderRadius: 9,
                padding: '8px 12px',
                fontSize: 13,
                fontWeight: qrMode === 'remote' ? 600 : 500,
                background: qrMode === 'remote' ? 'var(--dsw-alias-bg-layer-1)' : 'transparent',
                color: qrMode === 'remote' ? 'var(--dsw-alias-brand-primary)' : 'var(--dsw-alias-label-secondary)',
                boxShadow: qrMode === 'remote' ? '0 2px 6px rgba(2, 132, 199, 0.12)' : 'none',
              },
            }, GlobeIcon(15), '公网'),
            h('button', {
              type: 'button',
              className: 'dsh-gw-btn dsh-gw-tab-btn' + (qrMode === 'lan' ? ' active' : ''),
              onClick: () => { setQrMode('lan'); setQrError(false); },
              style: {
                border: qrMode === 'lan' ? '1px solid color-mix(in srgb,var(--dsw-alias-brand-primary) 30%,var(--dsw-alias-bg-layer-1))' : '1px solid transparent',
                borderRadius: 9,
                padding: '8px 12px',
                fontSize: 13,
                fontWeight: qrMode === 'lan' ? 600 : 500,
                background: qrMode === 'lan' ? 'var(--dsw-alias-bg-layer-1)' : 'transparent',
                color: qrMode === 'lan' ? 'var(--dsw-alias-brand-primary)' : 'var(--dsw-alias-label-secondary)',
                boxShadow: qrMode === 'lan' ? '0 2px 6px rgba(2, 132, 199, 0.12)' : 'none',
              },
            }, WifiIcon(15), '局域网')
          ),

          qrMode === 'lan' && !lanList.length && h('p', { role: 'status' }, '未检测到可用局域网地址，请检查网络后重新打开。'),
          // 局域网模式多网卡选择
          qrMode === 'lan' && lanList.length > 1 && h('div', {
            style: {
              display: 'flex',
              alignItems: 'center',
              gap: 8,
              fontSize: 12,
              color: 'var(--dsw-alias-label-secondary)',
            },
          },
            h('span', null, '选择本机网卡:'),
            h('div', { style: { display: 'flex', gap: 6, flexWrap: 'wrap' } },
              lanList.map((ip) => h('button', {
                key: ip,
                type: 'button',
                className: 'dsh-gw-btn',
                onClick: () => { setSelectedLanIp(ip); setQrError(false); },
                style: {
                  border: ip === currentLanIp ? '1px solid var(--dsw-alias-brand-primary)' : '1px solid var(--dsw-alias-border-l2)',
                  background: ip === currentLanIp ? 'color-mix(in srgb,var(--dsw-alias-brand-primary) 9%,var(--dsw-alias-bg-layer-1))' : 'var(--dsw-alias-bg-layer-1)',
                  color: ip === currentLanIp ? 'var(--dsw-alias-brand-primary)' : 'var(--dsw-alias-label-secondary)',
                  borderRadius: 6,
                  padding: '3px 8px',
                  fontSize: 12,
                  fontFamily: 'monospace',
                  fontWeight: ip === currentLanIp ? 600 : 400,
                },
              }, ip))
            )
          ),

          // 未配置公网提示
          qrMode === 'remote' && !wanUrl && h('div', {
            style: {
              background: 'color-mix(in srgb,var(--dsw-alias-state-warn-primary) 9%,var(--dsw-alias-bg-layer-1))',
              border: '1px solid color-mix(in srgb,var(--dsw-alias-state-warn-primary) 30%,var(--dsw-alias-bg-layer-1))',
              borderRadius: 12,
              padding: '16px',
              textAlign: 'center',
              display: 'flex',
              flexDirection: 'column',
              alignItems: 'center',
              gap: 8,
            },
          },
            h('div', { style: { fontSize: 14, fontWeight: 600, color: 'var(--dsw-alias-state-warn-primary)' } }, '未配置公网外网地址'),
            h('div', { style: { fontSize: 12, color: 'var(--dsw-alias-state-warn-primary)', maxWidth: 360 } },
              '请前往「外网地址」添加 Cloudflare 隧道域名，或启动 Quick Tunnel 临时外网。'
            ),
            h('button', {
              type: 'button',
              className: 'dsh-gw-btn',
              onClick: () => setActiveTab('remotes'),
              style: {
                marginTop: 4,
                background: 'color-mix(in srgb,var(--dsw-alias-state-warn-primary) 9%,var(--dsw-alias-bg-layer-1))',
                border: '1px solid color-mix(in srgb,var(--dsw-alias-state-warn-primary) 30%,var(--dsw-alias-bg-layer-1))',
                color: 'var(--dsw-alias-state-warn-primary)',
                borderRadius: 8,
                padding: '6px 14px',
                fontSize: 12,
                fontWeight: 600,
              },
            }, '前往配置外网地址 →')
          ),

          // 二维码左右双列卡片 (「简白天蓝」一次性安全配对)
          canManage && Boolean(baseTargetUrl) && h('div', {
            className: 'dsh-gw-pair',
            style: {
              background: 'var(--dsw-alias-bg-layer-2)',
              border: '1px solid var(--dsw-alias-border-l2)',
              borderRadius: 16,
              padding: 14,
              display: 'flex',
              gap: 16,
              alignItems: 'stretch',
              boxShadow: '0 2px 6px rgba(0, 0, 0, 0.02)',
            },
          },
            // 左列：二维码容器
            h('div', {
              style: {
                width: 150,
                flexShrink: 0,
                background: 'var(--dsw-alias-bg-layer-1)',
                border: '1px solid var(--dsw-alias-border-l2)',
                borderRadius: 12,
                padding: '10px',
                display: 'flex',
                flexDirection: 'column',
                alignItems: 'center',
                justifyContent: 'center',
                boxShadow: '0 4px 14px -2px rgba(2, 132, 199, 0.08)',
                boxSizing: 'border-box',
                position: 'relative',
              },
            },
              qrError || !isTokenActive ? h('div', {
                style: {
                  width: 126,
                  height: 126,
                  display: 'flex',
                  flexDirection: 'column',
                  alignItems: 'center',
                  justifyContent: 'center',
                  gap: 6,
                  color: 'var(--dsw-alias-label-secondary)',
                  fontSize: 11,
                  textAlign: 'center',
                },
              },
                h('span', { style: { fontSize: 22 } }, '⌛'),
                h('span', { style: { fontWeight: 600 } }, pairStatus),
                h('button', {
                  type: 'button',
                  className: 'dsh-gw-btn',
                  disabled: pairLoading,
                  onClick: refreshPairToken,
                  style: {
                    background: 'var(--dsw-alias-brand-primary)',
                    border: 'none',
                    color: '#ffffff',
                    borderRadius: 6,
                    padding: '3px 8px',
                    fontSize: 11,
                    fontWeight: 600,
                  },
                }, pairToken ? '重新生成' : '生成二维码')
              ) : h('img', {
                key: qrImageUrl,
                src: qrImageUrl,
                alt: '扫码远程连接',
                onError: () => setQrError(true),
                style: {
                  width: 126,
                  height: 126,
                  display: 'block',
                  borderRadius: 4,
                  imageRendering: 'crisp-edges',
                },
              }),
              h('div', {
                style: {
                  marginTop: 6,
                  fontSize: 11,
                  color: 'var(--dsw-alias-label-secondary)',
                  display: 'flex',
                  alignItems: 'center',
                  gap: 3,
                  userSelect: 'none',
                },
              }, isTokenActive ? `一次性配对 (${pairCountdown}s)` : pairStatus)
            ),

            // 右列：地址信息、主操作与安全配对说明
            h('div', {
              style: {
                flex: 1,
                minWidth: 0,
                display: 'flex',
                flexDirection: 'column',
                justifyContent: 'space-between',
                gap: 8,
              },
            },
              // 1. 顶部状态说明
              h('div', {
                style: {
                  display: 'flex',
                  alignItems: 'center',
                  justifyContent: 'space-between',
                  gap: 8,
                },
              },
                h('div', { style: { display: 'flex', alignItems: 'center', gap: 6, minWidth: 0 } },
                  h('span', {
                    style: {
                      background: 'color-mix(in srgb,var(--dsw-alias-brand-primary) 9%,var(--dsw-alias-bg-layer-1))',
                      border: '1px solid color-mix(in srgb,var(--dsw-alias-brand-primary) 30%,var(--dsw-alias-bg-layer-1))',
                      color: 'var(--dsw-alias-brand-primary)',
                      borderRadius: 6,
                      padding: '2px 7px',
                      fontSize: 11,
                      fontWeight: 600,
                      whiteSpace: 'nowrap',
                    },
                  }, qrMode === 'remote' ? '公网远程' : '局域网直连'),
                  h('span', {
                    style: {
                      fontSize: 12,
                      color: 'var(--dsw-alias-label-secondary)',
                      whiteSpace: 'nowrap',
                      overflow: 'hidden',
                      textOverflow: 'ellipsis',
                    },
                  }, pairStatus)
                ),
                h('div', { style: { display: 'flex', alignItems: 'center', gap: 4 } },
                  isTokenActive && h('button', {
                    type: 'button',
                    className: 'dsh-gw-btn',
                    disabled: pairLoading || busy === 'pair',
                    onClick: cancelPairToken,
                    style: { background: 'transparent', border: 'none', color: 'var(--dsw-alias-label-secondary)', borderRadius: 8, padding: '3px 6px', fontSize: 11 },
                  }, '作废'),
                  h('button', {
                    type: 'button',
                    className: 'dsh-gw-btn',
                    disabled: pairLoading,
                    onClick: refreshPairToken,
                    title: '生成全新一次性配对令牌',
                  style: {
                    background: 'var(--dsw-alias-bg-layer-1)',
                    border: '1px solid var(--dsw-alias-border-l2)',
                    color: 'var(--dsw-alias-brand-primary)',
                    borderRadius: 14,
                    padding: '3px 9px',
                    fontSize: 11,
                    fontWeight: 600,
                  },
                  }, RefreshIcon(12, pairLoading), isTokenActive ? `${pairCountdown}s` : '生成配对码')
                )
              ),

              // 2. 目标地址单行展示框
              h('div', {
                style: {
                  background: 'var(--dsw-alias-bg-layer-1)',
                  border: '1px solid var(--dsw-alias-border-l2)',
                  borderRadius: 8,
                  padding: '5px 8px',
                  fontFamily: 'monospace',
                  fontSize: 11.5,
                  color: 'var(--dsw-alias-label-primary)',
                  overflow: 'hidden',
                  textOverflow: 'ellipsis',
                  whiteSpace: 'nowrap',
                  boxShadow: '0 1px 2px rgba(0,0,0,0.02)',
                },
              }, scanUrl || pairStatus),

              // 3. 核心复制按钮 (主按钮)
              h('button', {
                type: 'button',
                className: 'dsh-gw-btn',
                disabled: !isTokenActive,
                onClick: () => {
                  if (Date.now() >= pairExpiresAt) return setPairCountdown(0);
                  copyToClipboard(scanUrl, () => {
                    setCopiedUrl(true);
                    setTimeout(() => setCopiedUrl(false), 2000);
                  });
                },
                style: {
                  width: '100%',
                  background: copiedUrl ? 'color-mix(in srgb,var(--dsw-alias-state-success-primary) 9%,var(--dsw-alias-bg-layer-1))' : 'var(--dsw-alias-brand-primary)',
                  border: copiedUrl ? '1px solid color-mix(in srgb,var(--dsw-alias-state-success-primary) 30%,var(--dsw-alias-bg-layer-1))' : 'none',
                  color: copiedUrl ? 'var(--dsw-alias-state-success-primary)' : '#ffffff',
                  borderRadius: 8,
                  padding: '7px 12px',
                  fontSize: 12.5,
                  fontWeight: 600,
                  boxShadow: copiedUrl ? 'none' : '0 2px 6px rgba(2, 132, 199, 0.28)',
                },
              }, copiedUrl ? [CheckIcon(14), '已复制配对链接'] : [CopyIcon(14), '复制一次性配对链接']),

              // 4. 次级按钮行 (打开浏览器 & 复制原地址)
              h('div', { style: { display: 'flex', gap: 6 } },
                h('button', {
                  type: 'button',
                  className: 'dsh-gw-btn',
                  title: '复制不带配对凭证的原地址（需手动输入口令）',
                  onClick: () => copyToClipboard(baseTargetUrl, () => {
                    setCopiedRawUrl(true);
                    setTimeout(() => setCopiedRawUrl(false), 2000);
                  }),
                  style: {
                    flex: 1,
                    background: copiedRawUrl ? 'color-mix(in srgb,var(--dsw-alias-state-success-primary) 9%,var(--dsw-alias-bg-layer-1))' : 'var(--dsw-alias-bg-layer-1)',
                    border: copiedRawUrl ? '1px solid color-mix(in srgb,var(--dsw-alias-state-success-primary) 30%,var(--dsw-alias-bg-layer-1))' : '1px solid var(--dsw-alias-border-l2)',
                    color: copiedRawUrl ? 'var(--dsw-alias-state-success-primary)' : 'var(--dsw-alias-label-secondary)',
                    borderRadius: 7,
                    padding: '5px 8px',
                    fontSize: 11.5,
                  },
                }, copiedRawUrl ? '已复制' : '复制登录地址'),
                h('a', {
                  className: 'dsh-gw-btn', href: baseTargetUrl, target: '_blank', rel: 'noopener noreferrer',
                  style: {
                    flex: 1,
                    background: 'var(--dsw-alias-bg-layer-1)',
                    border: '1px solid var(--dsw-alias-border-l2)',
                    color: 'var(--dsw-alias-label-primary)',
                    borderRadius: 7,
                    padding: '5px 8px',
                    fontSize: 11.5,
                  },
                }, ExternalLinkIcon(12), '打开登录页')
              ),

              // 5. 底部安全架构说明
              h('div', {
                style: {
                  background: 'color-mix(in srgb,var(--dsw-alias-brand-primary) 9%,var(--dsw-alias-bg-layer-1))',
                  border: '1px solid color-mix(in srgb,var(--dsw-alias-brand-primary) 30%,var(--dsw-alias-bg-layer-1))',
                  borderRadius: 8,
                  padding: '6px 9px',
                  fontSize: 11,
                  color: 'var(--dsw-alias-brand-primary)',
                  lineHeight: 1.4,
                  display: 'flex',
                  alignItems: 'center',
                  gap: 6,
                },
              },
                h('span', { style: { flexShrink: 0 } }, ShieldKeyIcon(14)),
                h('span', null, '配对链接仅可使用一次，请勿转发给他人。')
              )
            )
          ),

          h('div', {
            style: {
              width: '100%',
              fontSize: 12,
              color: 'var(--dsw-alias-label-secondary)',
              textAlign: 'center',
              lineHeight: 1.4,
            },
          }, qrMode === 'remote'
            ? '🔒 公网访问已受保护，手机扫码将授权当前设备进入，可在「安全与设置」中随时撤销。'
            : '🔒 局域网直连同样需要一次性配对令牌：任何来源（本机 / 局域网 / 隧道）都先过凭证校验。'
          )
        );
      }

      // -------------------------------------------------------------
      // Render: Tab 2 外网地址管理 (「简白天蓝」)
      // -------------------------------------------------------------
      function renderRemotesTab() {
        const remotes = (data && data.remotes) || [];
        const activeId = (data && data.activeRemote && data.activeRemote.id) || null;

        return h('div', { style: { display: 'flex', flexDirection: 'column', gap: 14 } },
          h('div', { style: { fontSize: 13, color: 'var(--dsw-alias-label-secondary)', lineHeight: 1.5 } },
            '管理用于外网访问的域名。扫码与远程链接将优先使用当前选中的地址。'
          ),

          // 地址卡片列表
          h('div', { style: { display: 'flex', flexDirection: 'column', gap: 8 } },
            remotes.map((r) => {
              const isActive = r.id === activeId;
              return h('div', {
                key: r.id,
                className: 'dsh-gw-card',
                style: {
                  background: isActive ? 'color-mix(in srgb,var(--dsw-alias-brand-primary) 9%,var(--dsw-alias-bg-layer-1))' : 'var(--dsw-alias-bg-layer-1)',
                  border: isActive ? '1.5px solid var(--dsw-alias-brand-primary)' : '1px solid var(--dsw-alias-border-l2)',
                  borderRadius: 14,
                  padding: '12px 14px',
                  display: 'flex',
                  alignItems: 'center',
                  justifyContent: 'space-between',
                  gap: 12,
                  boxShadow: isActive ? '0 4px 14px -2px rgba(2, 132, 199, 0.12)' : '0 1px 3px rgba(0, 0, 0, 0.02)',
                },
              },
                h('div', { style: { minWidth: 0, display: 'flex', alignItems: 'center', gap: 10 } },
                  h('div', {
                    style: {
                      width: 34,
                      height: 34,
                      borderRadius: 10,
                      background: isActive ? 'color-mix(in srgb,var(--dsw-alias-brand-primary) 9%,var(--dsw-alias-bg-layer-1))' : 'var(--dsw-alias-bg-layer-2)',
                      display: 'flex',
                      alignItems: 'center',
                      justifyContent: 'center',
                      color: isActive ? 'var(--dsw-alias-brand-primary)' : 'var(--dsw-alias-label-secondary)',
                      flexShrink: 0,
                    },
                  }, GlobeIcon(18)),
                  h('div', { style: { minWidth: 0 } },
                    h('div', { style: { display: 'flex', alignItems: 'center', gap: 8 } },
                      h('span', { style: { fontSize: 13, fontWeight: 600, color: 'var(--dsw-alias-label-primary)' } }, r.label || '未命名地址'),
                      isActive && h('span', {
                        style: {
                          background: 'var(--dsw-alias-brand-primary)',
                          color: '#ffffff',
                          borderRadius: 6,
                          padding: '1px 6px',
                          fontSize: 10,
                          fontWeight: 600,
                        },
                      }, '当前使用')
                    ),
                    h('div', {
                      style: {
                        fontFamily: 'monospace',
                        fontSize: 12,
                        color: 'var(--dsw-alias-label-secondary)',
                        overflow: 'hidden',
                        textOverflow: 'ellipsis',
                        whiteSpace: 'nowrap',
                      },
                    }, r.baseUrl)
                  )
                ),
                h('div', { style: { display: 'flex', gap: 6, flexShrink: 0 } },
                  !isActive && h('button', {
                    type: 'button',
                    className: 'dsh-gw-btn',
                    disabled: !!busy || !canManage,
                    onClick: () => handleRemoteOp('activate', { id: r.id }),
                    style: {
                      background: 'var(--dsw-alias-brand-primary)',
                      border: 'none',
                      borderRadius: 8,
                      padding: '5px 10px',
                      fontSize: 12,
                      fontWeight: 500,
                      color: '#ffffff',
                      boxShadow: '0 2px 6px rgba(2, 132, 199, 0.25)',
                    },
                  }, '设为使用'),
                  h('button', {
                    type: 'button', className: 'dsh-gw-btn', disabled: !!busy || !canManage,
                    onClick: () => {
                      setEditingRemoteId(r.id);
                      setAddLabel(r.label || '');
                      setAddUrl(r.baseUrl || '');
                      setAddErr('');
                      setAddOpen(true);
                    },
                    style: { background: 'var(--dsw-alias-bg-layer-2)', border: '1px solid var(--dsw-alias-border-l2)', borderRadius: 8, padding: '5px 8px', fontSize: 12, color: 'var(--dsw-alias-label-secondary)' },
                  }, '编辑'),
                  h('button', {
                    type: 'button',
                    className: 'dsh-gw-btn',
                    onClick: () => copyToClipboard(r.baseUrl, () => {
                      setCopiedRemoteId(r.id);
                      setTimeout(() => setCopiedRemoteId(''), 1500);
                    }),
                    style: {
                      background: copiedRemoteId === r.id ? 'color-mix(in srgb,var(--dsw-alias-state-success-primary) 9%,var(--dsw-alias-bg-layer-1))' : 'var(--dsw-alias-bg-layer-2)',
                      border: copiedRemoteId === r.id ? '1px solid color-mix(in srgb,var(--dsw-alias-state-success-primary) 30%,var(--dsw-alias-bg-layer-1))' : '1px solid var(--dsw-alias-border-l2)',
                      color: copiedRemoteId === r.id ? 'var(--dsw-alias-state-success-primary)' : 'var(--dsw-alias-label-primary)',
                      borderRadius: 8,
                      padding: '5px 8px',
                      fontSize: 12,
                    },
                  }, copiedRemoteId === r.id ? CheckIcon(13) : CopyIcon(13)),
                  h('button', {
                    type: 'button',
                    className: 'dsh-gw-btn',
                    disabled: !!busy || !canManage,
                    title: '删除此地址',
                    onClick: () => handleRemoteOp('remove', { id: r.id }),
                    style: {
                      background: 'color-mix(in srgb,var(--dsw-alias-state-error-primary) 9%,var(--dsw-alias-bg-layer-1))',
                      border: '1px solid color-mix(in srgb,var(--dsw-alias-state-error-primary) 30%,var(--dsw-alias-bg-layer-1))',
                      color: 'var(--dsw-alias-state-error-primary)',
                      borderRadius: 8,
                      padding: '5px 8px',
                      fontSize: 12,
                    },
                  }, TrashIcon(13))
                )
              );
            })
          ),

          // Cloudflare Quick Tunnel 卡片
          h('div', {
            className: 'dsh-gw-card',
            style: {
              background: isQuickActive ? 'color-mix(in srgb,var(--dsw-alias-state-warn-primary) 9%,var(--dsw-alias-bg-layer-1))' : 'var(--dsw-alias-bg-layer-1)',
              border: isQuickActive ? '1.5px solid var(--dsw-alias-state-warn-primary)' : '1px solid var(--dsw-alias-border-l2)',
              borderRadius: 14,
              padding: '12px 14px',
              display: 'flex',
              alignItems: 'center',
              justifyContent: 'space-between',
              gap: 12,
            },
          },
            h('div', { style: { minWidth: 0, display: 'flex', alignItems: 'center', gap: 10 } },
              h('div', {
                style: {
                  width: 34,
                  height: 34,
                  borderRadius: 10,
                  background: 'color-mix(in srgb,var(--dsw-alias-state-warn-primary) 9%,var(--dsw-alias-bg-layer-1))',
                  display: 'flex',
                  alignItems: 'center',
                  justifyContent: 'center',
                  color: 'var(--dsw-alias-state-warn-primary)',
                  flexShrink: 0,
                },
              }, h('span', { style: { fontSize: 16 } }, '⚡')),
              h('div', { style: { minWidth: 0 } },
                h('div', { style: { display: 'flex', alignItems: 'center', gap: 8 } },
                  h('span', { style: { fontSize: 13, fontWeight: 600, color: 'var(--dsw-alias-label-primary)' } }, 'Cloudflare Quick Tunnel (临时)'),
                  isQuickActive && h('span', {
                    style: {
                      background: 'var(--dsw-alias-state-warn-primary)',
                      color: '#ffffff',
                      borderRadius: 6,
                      padding: '1px 6px',
                      fontSize: 10,
                      fontWeight: 600,
                    },
                  }, '当前使用')
                ),
                h('div', {
                  style: {
                    fontFamily: 'monospace',
                    fontSize: 12,
                    color: 'var(--dsw-alias-label-secondary)',
                    overflow: 'hidden',
                    textOverflow: 'ellipsis',
                    whiteSpace: 'nowrap',
                  },
                }, quickUrl || '未启动 (无自定义地址时自动拉起)')
              )
            ),
            h('div', { style: { display: 'flex', gap: 6, flexShrink: 0 } },
              quickUrl && !isQuickActive && h('button', {
                type: 'button',
                className: 'dsh-gw-btn',
                disabled: !!busy || !canManage,
                onClick: () => handleRemoteOp('activate', { id: null }),
                style: {
                  background: 'color-mix(in srgb,var(--dsw-alias-state-warn-primary) 9%,var(--dsw-alias-bg-layer-1))',
                  border: '1px solid color-mix(in srgb,var(--dsw-alias-state-warn-primary) 30%,var(--dsw-alias-bg-layer-1))',
                  color: 'var(--dsw-alias-state-warn-primary)',
                  borderRadius: 8,
                  padding: '5px 10px',
                  fontSize: 12,
                  fontWeight: 600,
                },
              }, '切至临时隧道')
            )
          ),

          // 新增自定义外网地址表单
          !addOpen ? h('button', {
            type: 'button',
            className: 'dsh-gw-btn',
            disabled: !!busy || !canManage,
            onClick: () => { setEditingRemoteId(''); setAddLabel(''); setAddUrl(''); setAddOpen(true); setAddErr(''); },
            style: {
              background: 'color-mix(in srgb,var(--dsw-alias-brand-primary) 9%,var(--dsw-alias-bg-layer-1))',
              border: '1px dashed color-mix(in srgb,var(--dsw-alias-brand-primary) 30%,var(--dsw-alias-bg-layer-1))',
              borderRadius: 12,
              padding: '12px',
              fontSize: 13,
              fontWeight: 600,
              color: 'var(--dsw-alias-brand-primary)',
              width: '100%',
              justifyContent: 'center',
            },
          }, PlusIcon(15), '添加自定义外网域名') : h('div', {
            style: {
              background: 'var(--dsw-alias-bg-layer-2)',
              border: '1px solid color-mix(in srgb,var(--dsw-alias-brand-primary) 30%,var(--dsw-alias-bg-layer-1))',
              borderRadius: 14,
              padding: 16,
              display: 'flex',
              flexDirection: 'column',
              gap: 10,
              boxShadow: '0 4px 12px rgba(2, 132, 199, 0.06)',
            },
          },
            h('div', { style: { fontSize: 13, fontWeight: 600, color: 'var(--dsw-alias-label-primary)' } }, editingRemoteId ? '编辑访问地址' : '添加自定义外网地址'),
            h('input', {
              className: 'dsh-gw-input',
              placeholder: '备注名称（如：家里固定域名）',
              value: addLabel,
              onChange: (e) => setAddLabel(e.target.value),
              style: {
                width: '100%',
                background: 'var(--dsw-alias-bg-layer-1)',
                border: '1px solid var(--dsw-alias-border-l2)',
                borderRadius: 10,
                padding: '9px 12px',
                fontSize: 13,
                color: 'var(--dsw-alias-label-primary)',
                boxSizing: 'border-box',
              },
            }),
            h('input', {
              className: 'dsh-gw-input',
              placeholder: '公网地址（如：https://dsh.example.com）',
              value: addUrl,
              onChange: (e) => setAddUrl(e.target.value),
              style: {
                width: '100%',
                background: 'var(--dsw-alias-bg-layer-1)',
                border: '1px solid var(--dsw-alias-border-l2)',
                borderRadius: 10,
                padding: '9px 12px',
                fontSize: 13,
                color: 'var(--dsw-alias-label-primary)',
                boxSizing: 'border-box',
              },
            }),
            h('div', { style: { fontSize: 11, color: 'var(--dsw-alias-label-secondary)', lineHeight: 1.4 } },
              '💡 需预先在 Cloudflare Zero Trust 或其他穿透服务中，将此域名反向代理至本机 3081 端口。'
            ),
            addErr && h('div', { style: { fontSize: 12, color: 'var(--dsw-alias-state-error-primary)' } }, addErr),
            h('div', { style: { display: 'flex', gap: 8, justifyContent: 'flex-end', marginTop: 4 } },
              h('button', {
                type: 'button',
                className: 'dsh-gw-btn',
                onClick: () => { setAddOpen(false); setEditingRemoteId(''); setAddErr(''); },
                style: {
                  background: 'var(--dsw-alias-bg-layer-1)',
                  border: '1px solid var(--dsw-alias-border-l2)',
                  borderRadius: 8,
                  padding: '7px 14px',
                  fontSize: 13,
                  color: 'var(--dsw-alias-label-secondary)',
                },
              }, '取消'),
              h('button', {
                type: 'button',
                className: 'dsh-gw-btn',
                disabled: !!busy || !addUrl.trim(),
                onClick: () => handleRemoteOp(editingRemoteId ? 'update' : 'add',
                  editingRemoteId ? { id: editingRemoteId, label: addLabel.trim(), baseUrl: addUrl.trim() } : { label: addLabel.trim(), baseUrl: addUrl.trim() }),
                style: {
                  background: 'var(--dsw-alias-brand-primary)',
                  border: 'none',
                  borderRadius: 8,
                  padding: '7px 16px',
                  fontSize: 13,
                  fontWeight: 600,
                  color: '#ffffff',
                  boxShadow: '0 2px 8px rgba(2, 132, 199, 0.35)',
                },
              }, busy === 'remote' ? '保存中…' : (editingRemoteId ? '保存修改' : '保存并设为当前使用'))
            )
          )
        );
      }

      // -------------------------------------------------------------
      // Render: Tab 3 安全设置 (设备管理 & 零明文口令安全)
      // -------------------------------------------------------------
      function renderSettingsTab() {
        const lan = data ? usableLanIps(data.lanIps) : [];
        const overlayCidrs = (data && data.gateway && data.gateway.overlayCidrs) || [];
        const gatewayInfo = (data && data.gateway) || {};
        const exposed = Boolean(gatewayInfo.port3080Exposed);
        const activeDevices = devices.filter((d) => d.status === 'active');
        const deadDevices = devices.filter((d) => d.status !== 'active').length;
        const groups = groupDevices(activeDevices);
        const ks = keySummary || {};
        const ksAdmin = ks.admin || {};
        const ksSessions = ks.sessions || {};
        const ksDevices = ks.devices || {};
        const ksPassword = ks.password || {};
        const pwUpdatedAt = ksPassword.updatedAt ? String(ksPassword.updatedAt).slice(0, 16).replace('T', ' ') : '未知';

        // ---- 紧凑版式: 每块一张卡片, 一行标题 + 一行状态, 详情按需展开 ----
        const card = {
          background: 'var(--dsw-alias-bg-layer-1)',
          border: '1px solid var(--dsw-alias-border-l2)',
          borderRadius: 12,
          padding: '9px 11px',
          display: 'flex',
          flexDirection: 'column',
          gap: 7,
        };
        const head = { display: 'flex', alignItems: 'center', gap: 6, flexWrap: 'wrap' };
        const titleStyle = { fontSize: 13, fontWeight: 600, color: 'var(--dsw-alias-label-primary)', display: 'flex', alignItems: 'center', gap: 6, flex: 1, minWidth: 0 };
        const chip = (bg, border, color) => ({
          background: bg, border: `1px solid ${border}`, color,
          borderRadius: 20, padding: '1px 7px', fontSize: 10.5, fontWeight: 600, whiteSpace: 'nowrap',
        });
        const btn = { background: 'var(--dsw-alias-bg-layer-2)', border: '1px solid var(--dsw-alias-border-l2)', borderRadius: 7, padding: '3px 8px', fontSize: 11, color: 'var(--dsw-alias-label-secondary)' };
        const linkBtn = { background: 'color-mix(in srgb,var(--dsw-alias-brand-primary) 9%,var(--dsw-alias-bg-layer-1))', border: '1px solid color-mix(in srgb,var(--dsw-alias-brand-primary) 30%,var(--dsw-alias-bg-layer-1))', borderRadius: 7, padding: '3px 9px', fontSize: 11, fontWeight: 600, color: 'var(--dsw-alias-brand-primary)' };
        const dangerBtn = { background: 'color-mix(in srgb,var(--dsw-alias-state-error-primary) 9%,var(--dsw-alias-bg-layer-1))', border: '1px solid color-mix(in srgb,var(--dsw-alias-state-error-primary) 30%,var(--dsw-alias-bg-layer-1))', borderRadius: 7, padding: '3px 8px', fontSize: 10.5, fontWeight: 500, color: 'var(--dsw-alias-state-error-primary)' };
        const muted = { fontSize: 11.5, color: 'var(--dsw-alias-label-secondary)', lineHeight: 1.5 };
        const field = { background: '#ffffff', border: '1px solid var(--dsw-alias-border-l2)', borderRadius: 6, padding: '4px 8px', fontSize: 12, color: 'var(--dsw-alias-label-primary)', boxSizing: 'border-box' };

        const renderDevices = () => h('div', { style: card },
          h('div', { style: head },
            h('span', { style: titleStyle }, PhoneIcon(15), '设备'),
            h('span', { style: chip('color-mix(in srgb,var(--dsw-alias-brand-primary) 9%,var(--dsw-alias-bg-layer-1))', 'color-mix(in srgb,var(--dsw-alias-brand-primary) 30%,var(--dsw-alias-bg-layer-1))', 'var(--dsw-alias-brand-primary)') }, `活跃 ${activeDevices.length}`),
            deadDevices > 0 && h('span', { style: chip('var(--dsw-alias-bg-layer-2)', 'var(--dsw-alias-border-l2)', 'var(--dsw-alias-label-secondary)'), title: '已撤销 / 已过期，记录见审计日志' }, `已失效 ${deadDevices}`),
            h('button', { type: 'button', className: 'dsh-gw-btn', onClick: fetchDevices, disabled: devicesLoading, style: btn }, RefreshIcon(11, devicesLoading), '刷新'),
            canManage && activeDevices.length > 0 && h('button', {
              type: 'button', className: 'dsh-gw-btn', onClick: handleRevokeAll, disabled: !!busy, style: dangerBtn,
            }, busy === 'revoke_all' ? '撤销中…' : '撤销全部')
          ),
          activeDevices.length === 0
            ? h('div', { style: muted }, '暂无已授权设备：手机扫码配对后在此列出（扫码设备为只读凭证）')
            : h('div', { style: { display: 'flex', flexDirection: 'column', gap: 5 } },
              groups.map((group) => {
                const open = groupOpen[group.key] === true;
                return h('div', { key: group.key, style: { border: '1px solid var(--dsw-alias-bg-layer-2)', borderRadius: 9, overflow: 'hidden' } },
                  h('div', {
                    onClick: () => setGroupOpen((prev) => ({ ...prev, [group.key]: !open })),
                    style: {
                      display: 'flex', alignItems: 'center', gap: 6, padding: '5px 8px', flexWrap: 'wrap', cursor: 'pointer',
                      background: open ? 'color-mix(in srgb,var(--dsw-alias-brand-primary) 9%,var(--dsw-alias-bg-layer-1))' : 'var(--dsw-alias-bg-layer-2)',
                    },
                  },
                    h('span', { style: { fontSize: 12, fontWeight: 600, color: 'var(--dsw-alias-label-primary)' } }, group.label),
                    h('span', { style: chip('var(--dsw-alias-bg-layer-1)', 'color-mix(in srgb,var(--dsw-alias-brand-primary) 30%,var(--dsw-alias-bg-layer-1))', 'var(--dsw-alias-brand-primary)') }, `${group.devices.length} 台`),
                    group.ips.map((ip) => {
                      const meta = classifyIp(ip, overlayCidrs);
                      return h('span', {
                        key: ip,
                        title: meta.title,
                        style: { ...chip(meta.bg, meta.border, meta.color), fontFamily: 'monospace', fontWeight: 500 },
                      }, `${ip} · ${meta.label}`);
                    }),
                    h('span', { style: { marginLeft: 'auto', fontSize: 10.5, color: 'var(--dsw-alias-label-secondary)' } }, String(group.lastActiveAt || '').slice(5, 16).replace('T', ' ')),
                    canManage && h('button', {
                      type: 'button',
                      className: 'dsh-gw-btn',
                      disabled: !!busy,
                      onClick: (e) => { if (e && e.stopPropagation) e.stopPropagation(); handleRevokeGroup(group.devices.map((d) => d.id)); },
                      style: dangerBtn,
                    }, busy === 'revoke_group' ? '撤销中…' : '整组撤销')
                  ),
                  open && h('div', { style: { display: 'flex', flexDirection: 'column', gap: 4, padding: '5px 8px', borderTop: '1px solid var(--dsw-alias-bg-layer-2)' } },
                    group.devices.map((dev) => {
                      const exp = Date.parse(dev.expiresAt);
                      const leftDays = Number.isFinite(exp) ? Math.ceil((exp - Date.now()) / 86400000) : -1;
                      return h('div', { key: dev.id, style: { display: 'flex', flexDirection: 'column', gap: 6, padding: '4px 0' } },
                        h('div', { style: { display: 'flex', alignItems: 'center', gap: 8, fontSize: 11, color: 'var(--dsw-alias-label-secondary)', flexWrap: 'wrap' } },
                          h('span', { style: { fontWeight: 600, color: 'var(--dsw-alias-label-primary)' } }, dev.label || dev.name || '未命名设备'),
                          h('span', null, `有效至 ${String(dev.expiresAt || '?').slice(0, 10)}${leftDays >= 0 ? `（剩 ${leftDays} 天）` : ''}`),
                          h('span', { style: { color: 'var(--dsw-alias-label-secondary)' } }, `${dev.createdIp || '-'} → ${dev.lastIp || dev.createdIp || '-'}`),
                          canManage && h('div', { style: { display: 'flex', gap: 5, marginLeft: 'auto' } },
                            h('button', {
                              type: 'button', className: 'dsh-gw-btn', disabled: !!busy,
                              onClick: () => { setEditingDeviceId(dev.id); setEditingDeviceLabel(dev.label || ''); },
                              style: { ...btn, padding: '3px 8px' },
                            }, '备注'),
                            h('button', {
                              type: 'button', className: 'dsh-gw-btn', disabled: !!busy,
                              onClick: () => handleRevokeDevice(dev.id),
                              style: { ...dangerBtn, padding: '3px 8px' },
                            }, busy === 'revoke_' + dev.id ? '撤销中…' : '撤销')
                          )
                        ),
                        editingDeviceId === dev.id && h('div', { style: { display: 'flex', gap: 6, alignItems: 'center', flexWrap: 'wrap' } },
                          h('input', {
                            className: 'dsh-gw-input', value: editingDeviceLabel, maxLength: 60,
                            placeholder: '给这台设备起个容易认出的名字',
                            'aria-label': '设备备注',
                            onChange: (e) => setEditingDeviceLabel(e.target.value),
                            style: { ...field, flex: '1 1 160px', padding: '6px 9px' },
                          }),
                          h('button', {
                            type: 'button', className: 'dsh-gw-btn', disabled: !!busy,
                            onClick: () => saveDeviceLabel(dev.id),
                            style: { ...linkBtn, padding: '6px 10px' },
                          }, busy === 'rename_' + dev.id ? '保存中…' : '保存备注'),
                          h('button', {
                            type: 'button', className: 'dsh-gw-btn',
                            onClick: () => { setEditingDeviceId(''); setEditingDeviceLabel(''); },
                            style: { ...btn, padding: '6px 9px' },
                          }, '取消')
                        )
                      );
                    })
                  )
                );
              })
            )
        );

        const renderPolicy = () => h('div', { style: card },
          h('div', { style: head },
            h('span', { style: titleStyle }, WifiIcon(15), '访问策略'),
            h('span', { style: chip('color-mix(in srgb,var(--dsw-alias-brand-primary) 9%,var(--dsw-alias-bg-layer-1))', 'color-mix(in srgb,var(--dsw-alias-brand-primary) 30%,var(--dsw-alias-bg-layer-1))', 'var(--dsw-alias-brand-primary)'), title: '本机、局域网、EasyTier、隧道、公网一律先过口令或配对令牌' }, '全部来源需登录'),
            h('span', {
              title: exposed ? 'DSH 3080 被局域网直接监听，请只暴露 3081' : 'DSH 3080 未向外暴露',
              style: chip(exposed ? 'color-mix(in srgb,var(--dsw-alias-state-error-primary) 9%,var(--dsw-alias-bg-layer-1))' : 'color-mix(in srgb,var(--dsw-alias-state-success-primary) 9%,var(--dsw-alias-bg-layer-1))', exposed ? 'color-mix(in srgb,var(--dsw-alias-state-error-primary) 30%,var(--dsw-alias-bg-layer-1))' : 'color-mix(in srgb,var(--dsw-alias-state-success-primary) 30%,var(--dsw-alias-bg-layer-1))', exposed ? 'var(--dsw-alias-state-error-primary)' : 'var(--dsw-alias-state-success-primary)'),
            }, exposed ? '3080 暴露' : '3080 仅本机'),
            lan.length > 0 && h('button', {
              type: 'button', className: 'dsh-gw-btn', style: btn, onClick: () => setShowLan(!showLan),
            }, showLan ? '收起入口' : `入口 ${lan.length}`)
          ),
          exposed && h('div', { style: { fontSize: 11.5, color: 'var(--dsw-alias-state-error-primary)' } }, '检测到 3080 被局域网直接监听：请只对外暴露 3081，禁止映射 3080。'),
          canManage && h('div', { style: { display: 'flex', alignItems: 'center', gap: 6, flexWrap: 'wrap' } },
            h('span', { style: muted }, '设备凭证有效期'),
            h('input', {
              className: 'dsh-gw-input', type: 'number', min: 1, max: 3650, value: ttlDays,
              onChange: (e) => setTtlDays(e.target.value),
              style: { ...field, width: 68 },
            }),
            h('span', { style: muted }, '天（仅影响新签发的设备）'),
            h('button', { type: 'button', className: 'dsh-gw-btn', disabled: !!busy, onClick: handleSaveTtl, style: linkBtn }, busy === 'ttl' ? '保存中…' : '保存')
          ),
          showLan && lan.length > 0 && h('div', { style: { display: 'flex', flexDirection: 'column', gap: 4 } },
            lan.map((ip) => {
              const u = `http://${ip}:3081`;
              return h('div', { key: ip, style: { display: 'flex', alignItems: 'center', gap: 6, fontSize: 11.5 } },
                h('span', { style: { fontFamily: 'monospace', color: 'var(--dsw-alias-label-primary)', flex: 1, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' } }, u),
                h('button', { type: 'button', className: 'dsh-gw-btn', style: btn, onClick: () => { try { window.open(u, '_blank'); } catch (e) {} } }, '打开'),
                h('button', {
                  type: 'button', className: 'dsh-gw-btn', style: btn,
                  onClick: () => copyToClipboard(u, () => { setCopiedLan(u); setTimeout(() => setCopiedLan(''), 1500); }),
                }, copiedLan === u ? '已复制' : '复制')
              );
            })
          )
        );

        const renderKeys = () => h('div', { style: card },
          h('div', { style: head },
            h('span', { style: titleStyle }, ShieldKeyIcon(15), '凭证与密钥'),
            h('span', {
              title: '内部管理密钥（仅回环的插件/脚本可用），文件 0600',
              style: chip(ksAdmin.exists ? 'color-mix(in srgb,var(--dsw-alias-state-success-primary) 9%,var(--dsw-alias-bg-layer-1))' : 'color-mix(in srgb,var(--dsw-alias-state-error-primary) 9%,var(--dsw-alias-bg-layer-1))', ksAdmin.exists ? 'color-mix(in srgb,var(--dsw-alias-state-success-primary) 30%,var(--dsw-alias-bg-layer-1))' : 'color-mix(in srgb,var(--dsw-alias-state-error-primary) 30%,var(--dsw-alias-bg-layer-1))', ksAdmin.exists ? 'var(--dsw-alias-state-success-primary)' : 'var(--dsw-alias-state-error-primary)'),
            }, `密钥 ${ksAdmin.exists ? `${ksAdmin.ageDays} 天` : '缺失'}`),
            h('span', { style: chip('var(--dsw-alias-bg-layer-2)', 'var(--dsw-alias-border-l2)', 'var(--dsw-alias-label-secondary)'), title: '浏览器登录会话数 / 有效期' }, `会话 ${ksSessions.count || 0}`),
            h('span', { style: chip('var(--dsw-alias-bg-layer-2)', 'var(--dsw-alias-border-l2)', 'var(--dsw-alias-label-secondary)'), title: '活跃 / 过期 / 已撤销' }, `设备 ${ksDevices.active || 0}/${ksDevices.expired || 0}/${ksDevices.revoked || 0}`),
            h('button', { type: 'button', className: 'dsh-gw-btn', onClick: fetchKeySummary, style: btn }, RefreshIcon(11), '刷新')
          ),
          h('div', { style: { display: 'flex', alignItems: 'center', gap: 6, flexWrap: 'wrap' } },
            h('span', { style: muted, title: '只显示状态，不显示任何密钥值' }, `口令更新 ${pwUpdatedAt}`),
            h('span', { style: { flex: 1 } }),
            canManage && h('button', { type: 'button', className: 'dsh-gw-btn', disabled: !!busy || !canManage, onClick: handleRotateKey, style: linkBtn }, busy === 'rotateKey' ? '轮换中…' : '轮换密钥'),
            canManage && h('button', { type: 'button', className: 'dsh-gw-btn', disabled: !!busy || !canManage, onClick: handleRevokeSessions, style: btn }, busy === 'revokeSessions' ? '处理中…' : '强制重登')
          )
        );

        const renderPassword = () => h('div', { style: card },
          h('div', { style: head },
            h('span', { style: titleStyle }, ShieldKeyIcon(15), '主口令'),
            h('span', { style: chip('color-mix(in srgb,var(--dsw-alias-state-success-primary) 9%,var(--dsw-alias-bg-layer-1))', 'color-mix(in srgb,var(--dsw-alias-state-success-primary) 30%,var(--dsw-alias-bg-layer-1))', 'var(--dsw-alias-state-success-primary)'), title: '磁盘只存不可逆加盐 scrypt 哈希' }, 'scrypt'),
            !editPwOpen && canManage && h('button', {
              type: 'button', className: 'dsh-gw-btn', disabled: !!busy || !canManage,
              onClick: () => { setEditPwOpen(true); setEditPwErr(''); setPwNotice(''); },
              style: linkBtn,
            }, '重设')
          ),
          pwNotice && h('div', { style: { fontSize: 11.5, color: pwNoticeType === 'success' ? 'var(--dsw-alias-state-success-primary)' : 'var(--dsw-alias-state-error-primary)' } }, pwNotice),
          data && !canManage && h('div', { style: muted }, '扫码设备只读：改口令请用网关口令登录（/__gw/login）。'),
          editPwOpen && h('div', { style: { display: 'flex', flexDirection: 'column', gap: 6 } },
            h('input', {
              className: 'dsh-gw-input', type: 'password', placeholder: '输入新口令（至少 6 位）', value: newPw1,
              onChange: (e) => setNewPw1(e.target.value), style: field,
            }),
            h('input', {
              className: 'dsh-gw-input', type: 'password', placeholder: '再次输入新口令以确认', value: newPw2,
              onChange: (e) => setNewPw2(e.target.value), style: field,
            }),
            editPwErr && h('div', { style: { fontSize: 11.5, color: 'var(--dsw-alias-state-error-primary)' } }, editPwErr),
            h('label', { style: { display: 'flex', alignItems: 'center', gap: 6, fontSize: 11.5, color: 'var(--dsw-alias-label-secondary)' } },
              h('input', { type: 'checkbox', checked: revokeOnPwChange, onChange: (e) => setRevokeOnPwChange(Boolean(e.target.checked)) }),
              '可选：同时撤销全部已配对设备（撤销后需重新扫码配对）'
            ),
            h('div', { style: { display: 'flex', gap: 6, justifyContent: 'flex-end' } },
              h('button', { type: 'button', className: 'dsh-gw-btn', onClick: () => setEditPwOpen(false), style: btn }, '取消'),
              h('button', {
                type: 'button', className: 'dsh-gw-btn', disabled: !!busy || !newPw1, onClick: handleSaveCustomPassword,
                style: linkBtn,
              }, busy === 'savePw' ? '保存中…' : '更新口令')
            )
          )
        );

        const renderLogs = () => h('div', { style: card },
          h('div', { style: head },
            h('span', { style: titleStyle }, GlobeIcon(15), '审计日志'),
            h('button', {
              type: 'button', className: 'dsh-gw-btn', style: btn,
              onClick: () => { if (!showLogs) fetchAuditLogs(); setShowLogs(!showLogs); },
            }, showLogs ? '收起' : '查看最近日志')
          ),
          showLogs && h('div', {
            style: {
              maxHeight: 150, overflowY: 'auto', background: 'var(--dsw-alias-bg-layer-2)', border: '1px solid var(--dsw-alias-border-l2)',
              borderRadius: 8, padding: 6, fontSize: 11, fontFamily: 'monospace', display: 'flex', flexDirection: 'column', gap: 3,
            },
          },
            auditLogs.length === 0
              ? h('div', { style: { color: 'var(--dsw-alias-label-secondary)' } }, '暂无审计日志')
              : auditLogs.slice(0, 20).map((l, idx) => {
                const isFail = l.status && (l.status.includes('FAIL') || l.status.includes('RATE_LIMIT') || l.status.includes('DENIED') || l.status.includes('INVALID') || l.status.includes('REJECTED'));
                return h('div', {
                  key: idx,
                  style: {
                    display: 'flex', alignItems: 'center', gap: 6, color: isFail ? 'var(--dsw-alias-state-error-primary)' : 'var(--dsw-alias-label-primary)',
                    padding: '1px 3px', borderRadius: 4, background: isFail ? 'rgba(239, 68, 68, 0.06)' : 'transparent',
                  },
                },
                  h('span', { style: { color: 'var(--dsw-alias-label-secondary)', flexShrink: 0 } }, (l.time || '').slice(11, 19)),
                  h('span', { style: { flexShrink: 0 } }, l.ip || '-'),
                  h('span', { style: { flexShrink: 0, color: isFail ? 'var(--dsw-alias-state-error-primary)' : 'var(--dsw-alias-brand-primary)' } }, l.status || '-'),
                  h('span', { style: { color: 'var(--dsw-alias-label-secondary)', overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' } }, l.note ? `(${l.note})` : (l.path || ''))
                );
              })
          )
        );

        return h('div', { style: { display: 'flex', flexDirection: 'column', gap: 8 } },
          renderDevices(),
          renderPolicy(),
          renderKeys(),
          renderPassword(),
          renderLogs()
        );
      }

      function formatActivityTime(value) {
        const date = new Date(value);
        if (!Number.isFinite(date.getTime())) return '';
        const age = Date.now() - date.getTime();
        if (age >= 0 && age < 60_000) return '刚刚';
        if (age >= 0 && age < 3_600_000) return `${Math.max(1, Math.floor(age / 60_000))} 分钟前`;
        if (age >= 0 && age < 86_400_000) return `${Math.floor(age / 3_600_000)} 小时前`;
        const pad = (number) => String(number).padStart(2, '0');
        return `${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`;
      }

      function formatActivityDuration(startValue, endValue) {
        const start = Date.parse(startValue);
        const end = Date.parse(endValue);
        if (!Number.isFinite(start) || !Number.isFinite(end) || end < start) return '';
        const seconds = Math.max(0, Math.round((end - start) / 1000));
        if (seconds < 60) return `用时 ${Math.max(1, seconds)} 秒`;
        const minutes = Math.floor(seconds / 60);
        if (minutes < 60) return `用时 ${minutes} 分 ${seconds % 60} 秒`;
        return `用时 ${Math.floor(minutes / 60)} 小时 ${minutes % 60} 分`;
      }

      function taskIsActive(task) {
        return task.state === 'needs_input' || task.state === 'running';
      }

      function taskStatusText(task) {
        if (task.state === 'needs_input') {
          const labels = { approval: '审批', question: '回答', other: '处理' };
          const detail = (Array.isArray(task.pendingKinds) ? task.pendingKinds : []).map((kind) => labels[kind]).filter(Boolean).join('/');
          return detail ? `等待你：${detail}` : '等待你处理';
        }
        if (task.state === 'running') return '运行中';
        if (task.state === 'completed') return '已完成';
        if (task.outcome === 'max_tokens') return '达到上限';
        if (task.state === 'failed') return '失败';
        if (task.outcome === 'aborted') return '已停止';
        if (task.outcome === 'blocked') return '被阻止';
        if (task.outcome === 'interrupted') return '已中断';
        return '已停止';
      }

      function taskStatusStyle(task) {
        const tone = task.state === 'needs_input' ? 'state-warn-primary'
          : task.state === 'running' ? 'brand-primary'
          : task.state === 'completed' ? 'state-success-primary'
          : task.state === 'failed' ? 'state-error-primary'
          : 'label-secondary';
        return {
          color: `var(--dsw-alias-${tone})`,
          background: `color-mix(in srgb,var(--dsw-alias-${tone}) 11%,var(--dsw-alias-bg-layer-1))`,
          border: `1px solid color-mix(in srgb,var(--dsw-alias-${tone}) 28%,var(--dsw-alias-bg-layer-1))`,
        };
      }

      function taskProgressText(task) {
        const parts = [];
        if (Number.isFinite(task.turn)) parts.push(`第 ${task.turn} 轮`);
        if (Number.isFinite(task.step)) parts.push(`第 ${task.step} 步`);
        if (task.tool) parts.push(`工具 ${task.tool}`);
        if (parts.length === 0 && task.state === 'running') return '正在启动…';
        return parts.join(' · ');
      }

      function openActivitySession(sessionId) {
        if (openGatewaySession(sessionId)) {
          if (typeof onClose === 'function') onClose();
        } else {
          setApiError('无法打开该会话：会话可能已归档，或当前页面暂不支持跳转。');
        }
      }

      function renderActivityStat(label, value, tone) {
        const muted = value === 0;
        const color = `var(--dsw-alias-${muted ? 'label-secondary' : tone})`;
        return h('div', {
          key: label,
          style: {
            flex: '1 1 0',
            minWidth: 0,
            padding: '8px 10px',
            borderRadius: 10,
            background: muted ? 'var(--dsw-alias-bg-layer-1)' : `color-mix(in srgb,${color} 8%,var(--dsw-alias-bg-layer-1))`,
            border: `1px solid ${muted ? 'var(--dsw-alias-border-l2)' : `color-mix(in srgb,${color} 24%,var(--dsw-alias-border-l2))`}`,
          },
        },
          h('span', { style: { display: 'block', fontSize: 17, fontWeight: 700, lineHeight: 1.1, color } }, String(value)),
          h('span', { style: { display: 'block', marginTop: 3, fontSize: 11, color: 'var(--dsw-alias-label-secondary)', whiteSpace: 'nowrap' } }, label)
        );
      }

      function renderActivitySection(title, count, children, emptyText) {
        return h('section', { style: { display: 'flex', flexDirection: 'column', gap: 7 } },
          h('div', { style: { display: 'flex', alignItems: 'baseline', gap: 6 } },
            h('span', { style: { fontSize: 12, fontWeight: 600 } }, title),
            h('span', { style: { fontSize: 11, color: 'var(--dsw-alias-label-secondary)' } }, String(count))
          ),
          count > 0
            ? children
            : h('div', { style: { padding: '7px 2px', fontSize: 11.5, color: 'var(--dsw-alias-label-secondary)' } }, emptyText)
        );
      }

      function renderActivityTask(task) {
        const title = task.title || (task.sessionId || '').slice(0, 12) || '未命名会话';
        const progress = taskIsActive(task) ? taskProgressText(task) : '';
        const finished = !taskIsActive(task);
        const lastReply = typeof task.lastReply === 'string' ? task.lastReply.trim() : '';
        const duration = finished ? formatActivityDuration(task.startedAt, task.finishedAt || task.updatedAt) : '';
        return h('button', {
          key: task.sessionId,
          type: 'button',
          title: '打开会话',
          'aria-label': `打开会话 ${title}`,
          onClick: () => openActivitySession(task.sessionId),
          style: {
            display: 'flex',
            flexDirection: 'column',
            alignItems: 'stretch',
            gap: 7,
            width: '100%',
            padding: '11px 12px',
            borderRadius: 12,
            border: '1px solid var(--dsw-alias-border-l2)',
            background: 'var(--dsw-alias-bg-layer-1)',
            color: 'inherit',
            textAlign: 'left',
            cursor: 'pointer',
            fontFamily: 'inherit',
          },
        },
          h('span', { style: { display: 'flex', alignItems: 'flex-start', gap: 8, minWidth: 0 } },
            h('span', { style: { ...taskStatusStyle(task), flexShrink: 0, padding: '2px 8px', borderRadius: 999, fontSize: 10.5, fontWeight: 600, whiteSpace: 'nowrap' } }, taskStatusText(task)),
            h('span', { style: { flex: 1, minWidth: 0 } },
              h('strong', { style: { display: 'block', fontSize: 13, fontWeight: 600, lineHeight: 1.45, overflowWrap: 'anywhere' } }, title),
              h('span', { style: { display: 'flex', flexWrap: 'wrap', gap: '2px 8px', marginTop: 3, fontSize: 11, color: 'var(--dsw-alias-label-secondary)' } },
                task.workspace && h('span', null, task.workspace),
                task.updatedAt && h('span', null, `${finished ? '结束' : '更新'} ${formatActivityTime(task.updatedAt)}`),
                duration && h('span', null, duration)
              )
            ),
            h('span', { 'aria-hidden': true, style: { flexShrink: 0, color: 'var(--dsw-alias-label-secondary)', fontSize: 15, lineHeight: '18px' } }, '›')
          ),
          progress && h('span', { style: { fontSize: 11.5, color: 'var(--dsw-alias-label-secondary)' } }, progress),
          lastReply && h('span', {
            style: {
              display: 'block',
              padding: '7px 9px',
              borderRadius: 8,
              borderLeft: '2px solid color-mix(in srgb,var(--dsw-alias-brand-primary) 48%,var(--dsw-alias-border-l2))',
              background: 'color-mix(in srgb,var(--dsw-alias-brand-primary) 4%,var(--dsw-alias-bg-layer-1))',
            },
          },
            h('span', { style: { display: 'block', fontSize: 10.5, color: 'var(--dsw-alias-label-secondary)', marginBottom: 2 } }, '最近回复'),
            h('span', { style: { display: 'block', fontSize: 11.5, lineHeight: 1.65, overflowWrap: 'anywhere' } }, lastReply)
          ),
          finished && !lastReply && h('span', { style: { fontSize: 11.5, color: 'var(--dsw-alias-label-secondary)', fontStyle: 'italic' } },
            task.state === 'completed' ? '这一轮没有文字回复' : '没有可显示的回复摘录')
        );
      }

      function renderActivityEvent(event) {
        const title = event.sessionTitle || (event.sessionId || '').slice(0, 12) || '会话';
        const lastReply = typeof event.lastReply === 'string' ? event.lastReply.trim() : '';
        const unread = activityReadIds ? !activityReadIds.includes(event.eventId) : false;
        const tone = event.kind === 'needs_input' ? 'state-warn-primary'
          : event.outcome === 'completed' ? 'state-success-primary'
          : 'state-error-primary';
        return h('button', {
          key: event.eventId,
          type: 'button',
          title: '打开会话',
          'aria-label': `${unread ? '未读，' : ''}打开通知 ${title}`,
          onClick: () => {
            if (unread) markActivityRead({ eventIds: [event.eventId] });
            openActivitySession(event.sessionId);
          },
          style: {
            display: 'flex',
            alignItems: 'flex-start',
            gap: 9,
            width: '100%',
            padding: '9px 2px',
            border: 'none',
            borderTop: '1px solid var(--dsw-alias-border-l2)',
            background: 'transparent',
            color: 'inherit',
            textAlign: 'left',
            cursor: 'pointer',
            fontFamily: 'inherit',
          },
        },
          h('span', { 'aria-hidden': true, style: { width: 6, height: 6, marginTop: 6, borderRadius: 999, background: `var(--dsw-alias-${tone})`, flexShrink: 0 } }),
          h('span', { style: { flex: 1, minWidth: 0, textAlign: 'left' } },
            h('span', { style: { display: 'flex', alignItems: 'baseline', gap: 8 } },
              h('strong', { style: { flex: 1, minWidth: 0, fontSize: 12.5, fontWeight: 600, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' } }, title),
              h('time', { dateTime: event.createdAt, style: { flexShrink: 0, fontSize: 11, color: 'var(--dsw-alias-label-secondary)', fontVariantNumeric: 'tabular-nums' } }, formatActivityTime(event.createdAt))
            ),
            h('span', { style: { display: 'block', marginTop: 2, fontSize: 11.5, color: 'var(--dsw-alias-label-secondary)' } },
              `${unread ? '未读 · ' : ''}${event.summary || '会话提醒'}${event.workspace ? ` · ${event.workspace}` : ''}`),
            lastReply && h('span', {
              style: {
                display: '-webkit-box',
                WebkitBoxOrient: 'vertical',
                WebkitLineClamp: 2,
                overflow: 'hidden',
                marginTop: 4,
                fontSize: 11.5,
                lineHeight: 1.6,
                color: 'var(--dsw-alias-label-secondary)',
              },
            }, lastReply)
          )
        );
      }

      function renderTasksTab() {
        const data = activity.data;
        if (!data && activity.phase !== 'error') {
          return h('p', { role: 'status', style: { fontSize: 12, color: 'var(--dsw-alias-label-secondary)' } }, '正在读取任务…');
        }
        if (!data) {
          return h('div', { style: { display: 'flex', flexDirection: 'column', alignItems: 'flex-start', gap: 8, fontSize: 12, color: 'var(--dsw-alias-label-secondary)' } },
            h('span', null, `任务读取失败：${activity.error || '未知错误'}`),
            h('button', { type: 'button', className: 'dsh-gw-btn', onClick: () => { void refreshActivity(); } }, '重试')
          );
        }
        const tasks = Array.isArray(data.tasks) ? data.tasks : [];
        const events = Array.isArray(data.events) ? data.events : [];
        const waiting = tasks.filter((task) => task.state === 'needs_input').length;
        const running = tasks.filter((task) => task.state === 'running').length;
        const ended = tasks.filter((task) => !taskIsActive(task));
        const freshness = data.freshness?.state || (data.tasksStale ? 'stale' : ((data.tasksUpdatedAt || data.updatedAt) ? 'live' : 'unavailable'));
        const observedAt = data.freshness?.observedAt || data.tasksUpdatedAt || data.updatedAt;
        return h('div', { style: { display: 'flex', flexDirection: 'column', gap: 12 } },
          h('div', { style: { display: 'flex', alignItems: 'center', gap: 10, minWidth: 0 } },
            h('span', { style: { flex: 1, minWidth: 0 } },
              h('span', { style: { display: 'block', fontSize: 15, fontWeight: 600 } }, waiting > 0 ? `${waiting} 项需要你处理` : (running > 0 ? `${running} 个任务正在运行` : '现在没有待处理任务')),
              h('span', { style: { display: 'block', marginTop: 2, fontSize: 12, lineHeight: 1.4, color: 'var(--dsw-alias-label-secondary)' } },
                freshness === 'live' ? `更新于 ${formatActivityTime(observedAt)}` : freshness === 'stale' ? `状态已过期 · 上次更新于 ${formatActivityTime(observedAt)}` : '还没有收到电脑端的任务状态')
            ),
            h('button', { type: 'button', className: 'dsh-gw-btn', onClick: () => { void refreshActivity(); }, 'aria-label': '刷新任务概览' }, RefreshIcon(12), '刷新')
          ),
          h('p', { style: { margin: 0, fontSize: 12, color: 'var(--dsw-alias-label-secondary)' } },
            `${tasks.length} 个任务 · ${waiting} 待处理 · ${running} 运行中 · ${ended.length} 已结束`),
          freshness === 'stale' && h('div', { role: 'status', style: { padding: '9px 10px', borderRadius: 8, background: 'color-mix(in srgb,var(--dsw-alias-state-warn-primary) 9%,var(--dsw-alias-bg-layer-1))', color: 'var(--dsw-alias-state-warn-primary)', fontSize: 12, lineHeight: 1.5 } },
            '电脑端心跳已超时，下面保留的是上次结果，不代表当前正在运行。请确认电脑和 DSH 仍然在线。'),
          freshness === 'unavailable' && h('div', { role: 'status', style: { padding: '9px 10px', borderRadius: 8, background: 'var(--dsw-alias-bg-layer-2)', color: 'var(--dsw-alias-label-secondary)', fontSize: 12 } },
            '还没有收到电脑端的任务。请确认网关与 DSH 插件均已更新并启动。'),
          activity.error && h('div', { role: 'alert', style: { fontSize: 12, color: 'var(--dsw-alias-state-warn-primary)' } },
            `刷新失败，显示上次结果：${activity.error}`),
          renderActivitySection(
            '进行中',
            tasks.filter(taskIsActive).length,
            h('div', { style: { display: 'flex', flexDirection: 'column', gap: 8 } }, tasks.filter(taskIsActive).map(renderActivityTask)),
            '当前没有运行中或等待处理的会话。'
          ),
          renderActivitySection(
            '最近结果',
            ended.length,
            h('div', { style: { display: 'flex', flexDirection: 'column', gap: 8 } }, ended.map(renderActivityTask)),
            '最近还没有已结束的会话。'
          ),
          h('div', { style: { display: 'flex', alignItems: 'baseline', gap: 6 } },
            h('span', { style: { fontSize: 12, fontWeight: 600 } }, '最近通知'),
            h('span', { style: { fontSize: 11, color: 'var(--dsw-alias-label-secondary)' } }, `未读 ${unreadActivity} · 共 ${events.length}`),
            unreadActivity > 0 && h('button', { type: 'button', className: 'dsh-gw-btn', style: { marginLeft: 'auto', padding: '2px 6px', fontSize: 11 }, onClick: () => markActivityRead({ all: true }) }, '全部已读')
          ),
          events.length === 0
            ? h('p', { style: { margin: 0, fontSize: 12, color: 'var(--dsw-alias-label-secondary)' } }, '还没有通知。')
            : h('div', { style: { display: 'flex', flexDirection: 'column', marginTop: -8 } }, events.slice(0, 8).map(renderActivityEvent)),
          observedAt && h('div', { style: { fontSize: 11, color: 'var(--dsw-alias-label-secondary)' } }, `数据更新于 ${formatActivityTime(observedAt)}`)
        );
      }
      // -------------------------------------------------------------
      // 主弹窗 Return (「简白天蓝」现代科技纯白弹窗)
      // -------------------------------------------------------------
      return h('div', {
        style: {
          position: 'fixed',
          inset: 0,
          zIndex: 10000,
          display: 'flex',
          alignItems: 'center',
          justifyContent: 'center',
          padding: 16,
          boxSizing: 'border-box',
        },
      },
        // 清透浅灰色背景遮罩
        h('div', {
          onClick: onClose,
          style: {
            position: 'absolute',
            inset: 0,
            background: 'color-mix(in srgb,var(--dsw-alias-label-primary) 18%,transparent)',
          },
        }),

        // 简白天蓝主卡片
        h('div', {
          role: 'dialog', ref: dialogRef, tabIndex: -1, 'aria-modal': true, onKeyDown: handleDialogKey,
          inert: confirmRequest ? '' : undefined,
          'aria-label': '远程访问与网关',
          className: 'dsh-gw-scroll dsh-gw-dialog',
          style: {
            position: 'relative',
            width: 548,
            maxWidth: '100%',
            maxHeight: 'calc(100vh - 40px)',
            overflowY: 'auto',
            background: 'var(--dsw-alias-bg-layer-1)',
            color: 'var(--dsw-alias-label-primary)',
            border: '1px solid var(--dsw-alias-border-l2)',
            borderRadius: 16,
            padding: '24px 24px 20px',
            fontSize: 14,
            boxShadow: '0 18px 48px rgba(0, 0, 0, 0.16)',
            boxSizing: 'border-box',
            animation: 'dshGwScaleIn 0.22s cubic-bezier(0.16, 1, 0.3, 1)',
          },
        },
          // 标题栏
          h('div', {
            style: {
              display: 'flex',
              alignItems: 'flex-start',
              justifyContent: 'space-between',
              marginBottom: 16,
              gap: 12,
            },
          },
            h('div', { style: { display: 'flex', alignItems: 'center', gap: 12 } },
              h('div', {
                style: {
                  width: 42,
                  height: 42,
                  borderRadius: 12,
                  background: 'color-mix(in srgb,var(--dsw-alias-brand-primary) 9%,var(--dsw-alias-bg-layer-1))',
                  border: '1px solid color-mix(in srgb,var(--dsw-alias-brand-primary) 30%,var(--dsw-alias-bg-layer-1))',
                  display: 'flex',
                  alignItems: 'center',
                  justifyContent: 'center',
                  color: 'var(--dsw-alias-brand-primary)',
                },
              }, WhaleGirlIcon(36)),
              h('div', null,
                h('h2', {
                  style: {
                    margin: 0,
                    fontSize: 18,
                    fontWeight: 600,
                    color: 'var(--dsw-alias-label-primary)',
                    letterSpacing: '-0.01em',
                  },
                }, 'DSH 远程'),
                h('p', {
                  style: {
                    margin: '3px 0 0',
                    fontSize: 12,
                    color: 'var(--dsw-alias-label-secondary)',
                  },
                }, '处理任务，接续会话，管理连接。')
              )
            ),
            h('button', {
              type: 'button',
              className: 'dsh-gw-btn',
              onClick: onClose,
              title: '关闭',
              'aria-label': '关闭',
              style: {
                width: 32,
                height: 32,
                borderRadius: '50%',
                border: 'none',
                background: 'var(--dsw-alias-bg-layer-2)',
                color: 'var(--dsw-alias-label-secondary)',
                padding: 0,
              },
            }, CloseIcon(16))
          ),

          // 扫码设备只读提示 (权限由网关强制, 这里把原因与出口讲清楚)
          data && !canManage && h('div', {
            style: {
              background: 'color-mix(in srgb,var(--dsw-alias-state-warn-primary) 9%,var(--dsw-alias-bg-layer-1))',
              border: '1px solid color-mix(in srgb,var(--dsw-alias-state-warn-primary) 30%,var(--dsw-alias-bg-layer-1))',
              color: 'var(--dsw-alias-state-warn-primary)',
              borderRadius: 10,
              padding: '8px 10px',
              fontSize: 12,
              lineHeight: 1.5,
              marginBottom: 10,
            },
          },
            h('div', { style: { fontWeight: 600, marginBottom: 2 } }, '此设备是扫码配对设备（只读）'),
            h('div', null, '浏览不受影响；修改口令、撤销设备、轮换密钥、改配置需要网关口令。'),
            h('a', {
              href: '/__gw/login',
              target: '_blank',
              rel: 'noreferrer',
              style: { color: 'var(--dsw-alias-brand-primary)', fontWeight: 600 },
            }, '用口令登录 →')
          ),

          // 状态栏
          data && renderStatusBar(),
          status.kind === 'loading' && h('p', { role: 'status' }, '正在读取网关状态…'),

          // 天蓝胶囊分段导航器 (严格单一矢量图标)
          h('div', {
            style: {
              display: 'grid',
              gridTemplateColumns: 'repeat(4, 1fr)',
              background: 'var(--dsw-alias-bg-layer-2)',
              borderRadius: 12,
              padding: 3,
              marginBottom: 16,
              gap: 4,
              border: '1px solid var(--dsw-alias-border-l2)',
            },
            className: 'dsh-gw-tab-grid',
          },
            [
              { key: 'tasks', label: unreadActivity > 0 ? `工作台 · ${unreadActivity}` : '工作台', icon: PhoneIcon(14) },
              { key: 'qr', label: '连接', icon: PhoneIcon(14) },
              { key: 'remotes', label: '网络地址', icon: GlobeIcon(14) },
              { key: 'settings', label: '设备与安全', icon: ShieldKeyIcon(14) },
            ].map((t) => {
              const active = activeTab === t.key;
              return h('button', {
                key: t.key,
                type: 'button',
                className: 'dsh-gw-btn dsh-gw-tab-btn' + (active ? ' active' : ''),
                'aria-pressed': active,
                onClick: () => setActiveTab(t.key),
                style: {
                  border: 'none',
                  borderRadius: 9,
                  padding: '8px 10px',
                  fontSize: 13,
                  fontWeight: active ? 600 : 500,
                  background: active ? 'color-mix(in srgb,var(--dsw-alias-brand-primary) 12%,var(--dsw-alias-bg-layer-1))' : 'transparent',
                  color: active ? 'var(--dsw-alias-brand-primary)' : 'var(--dsw-alias-label-secondary)',
                  boxShadow: 'none',
                },
              }, t.icon, t.label);
            })
          ),

          // Tab 内容
          status.kind === 'error' && h('div', {
            style: {
              background: 'color-mix(in srgb,var(--dsw-alias-state-error-primary) 9%,var(--dsw-alias-bg-layer-1))',
              border: '1px solid color-mix(in srgb,var(--dsw-alias-state-error-primary) 30%,var(--dsw-alias-bg-layer-1))',
              borderRadius: 10,
              padding: '10px 14px',
              fontSize: 12,
              color: 'var(--dsw-alias-state-error-primary)',
              marginBottom: 12,
            },
          }, '获取网关状态异常：', status.error, h('button', { type: 'button', disabled: status.refreshing, onClick: refresh }, '重试')),
          apiError && h('div', { role: 'alert', className: 'dsh-gw-error' }, apiError,
            h('button', { type: 'button', className: 'dsh-gw-btn', onClick: () => setApiError(''), 'aria-label': '关闭提示' }, CloseIcon(14))),

          data && activeTab === 'qr' && renderQrTab(),
          data && activeTab === 'remotes' && renderRemotesTab(),
          data && activeTab === 'settings' && renderSettingsTab(),
          data && activeTab === 'tasks' && renderTasksTab()
        ),
        confirmRequest && h('div', {
          role: 'alertdialog', 'aria-modal': true, 'aria-label': confirmRequest.title,
          style: {
            position: 'fixed', inset: 0, zIndex: 10001, display: 'flex', alignItems: 'center', justifyContent: 'center',
            padding: 16, background: 'color-mix(in srgb,var(--dsw-alias-label-primary) 22%,transparent)',
          },
          onClick: (event) => { if (event.target === event.currentTarget) closeConfirm(); },
          onKeyDown: (event) => {
            if (event.key === 'Escape') { event.stopPropagation(); closeConfirm(); return; }
            if (event.key !== 'Tab') return;
            const controls = [...event.currentTarget.querySelectorAll('button:enabled, input:enabled, a[href]')]
              .filter((control) => control.getClientRects().length);
            const first = controls[0];
            const last = controls.at(-1);
            if (event.target === (event.shiftKey ? first : last) || event.target === event.currentTarget) {
              event.preventDefault();
              (event.shiftKey ? last : first)?.focus();
            }
          },
        },
          h('div', {
            style: {
              width: 380, maxWidth: '100%', padding: 20, borderRadius: 14,
              background: 'var(--dsw-alias-bg-layer-1)', color: 'var(--dsw-alias-label-primary)',
              border: '1px solid var(--dsw-alias-border-l2)', boxShadow: '0 18px 48px rgba(0,0,0,0.18)',
            },
          },
            h('h3', { style: { margin: 0, fontSize: 16, fontWeight: 600 } }, confirmRequest.title),
            h('p', { style: { margin: '8px 0 0', fontSize: 13, lineHeight: 1.6, color: 'var(--dsw-alias-label-secondary)' } }, confirmRequest.detail),
            h('div', { style: { display: 'flex', justifyContent: 'flex-end', gap: 8, marginTop: 18 } },
              h('button', {
                type: 'button', className: 'dsh-gw-btn', autoFocus: true,
                onClick: () => closeConfirm(),
                style: { border: '1px solid var(--dsw-alias-border-l2)', background: 'var(--dsw-alias-bg-layer-1)', color: 'var(--dsw-alias-label-primary)', borderRadius: 8, padding: '8px 12px' },
              }, '取消'),
              h('button', {
                type: 'button', className: 'dsh-gw-btn',
                onClick: () => {
                  const request = confirmRequest;
                  closeConfirm();
                  void request.action();
                },
                style: { border: '1px solid transparent', background: 'var(--dsw-alias-brand-primary)', color: '#ffffff', borderRadius: 8, padding: '8px 12px', fontWeight: 600 },
              }, confirmRequest.confirmLabel)
            )
          )
        )
      );
    }

    // ---- Sidebar Footer Action Entry Component ----
    function GatewayEntry(props) {
      const [open, setOpen] = React.useState(false);
      const [alive, setAlive] = React.useState(false);

      React.useEffect(() => {

        let mounted = true;
        fetch('/api/gw/status', { cache: 'no-store', signal: AbortSignal.timeout(12000) })
          .then((r) => r.ok ? r.json() : null)
          .then((d) => {
            if (mounted && d) setAlive(Boolean(d.alive));
          })
          .catch(() => {});
        return () => { mounted = false; };
      }, [open]);

      const [activity] = useActivityFeed(ACTIVITY_ENTRY_POLL_MS);
      const unreadActivity = activity.phase === 'ready'
        ? countUnreadActivity(activity.data && activity.data.events, activity.data && activity.data.readEventIds) : 0;
      const entryTitle = unreadActivity > 0
        ? `远程网关（${unreadActivity} 条未读通知${alive ? '，运行中' : ''}）`
        : alive ? '远程网关（运行中）' : '远程网关（未运行）';

      return h(
        React.Fragment, null,
        h('style', null, styles),
        h('button', {
          type: 'button',
          title: entryTitle,
          'aria-label': entryTitle,
          onClick: () => setOpen(true),
          className: 'dsh-gw-btn',
          style: {
            position: 'relative',
            width: 36,
            height: 36,
            borderRadius: '50%',
            border: 'none',
            background: open ? 'color-mix(in srgb,var(--dsw-alias-brand-primary) 9%,var(--dsw-alias-bg-layer-1))' : 'transparent',
            color: open ? 'var(--dsw-alias-brand-primary)' : 'var(--dsw-alias-label-secondary, #8b949e)',
            cursor: 'pointer',
            padding: 0,
          },
        },
          WhaleGirlIcon(props.wide ? 20 : 22),
          alive && unreadActivity === 0 && h('span', {
            style: {
              position: 'absolute',
              top: 6,
              right: 6,
              width: 6,
              height: 6,
              borderRadius: '50%',
              background: 'var(--dsw-alias-brand-primary)',
              boxShadow: '0 0 6px rgba(2, 132, 199, 0.8)',
            },
          }),
          unreadActivity > 0 && h('span', {
            'aria-hidden': true,
            style: {
              position: 'absolute',
              top: -3,
              right: -4,
              minWidth: 16,
              height: 16,
              padding: '0 4px',
              boxSizing: 'border-box',
              borderRadius: 999,
              background: 'var(--dsw-alias-state-error-primary)',
              color: '#ffffff',
              fontSize: 10,
              fontWeight: 700,
              lineHeight: '16px',
              textAlign: 'center',
            },
          }, unreadActivity > 99 ? '99+' : String(unreadActivity))
        ),
        open && ReactDOM.createPortal(
          h(GatewayPanel, { onClose: () => setOpen(false) }),
          document.body
        )
      );
    }

    // Cordis plugin lifecycle apply
    function apply(ctx) {
      installSessionDeepLink(ctx);
      ctx.slots.inject('sidebar.footer.action', () => {
        let dispose;
        try {
          dispose = ctx.slots.register(
            { name: 'sidebar.footer.action', id: 'gateway-ctl' },
            GatewayEntry
          );
        } catch (e) {
          console.error('网关入口注册失败', e);
          return () => {};
        }
        return () => { if (dispose) dispose(); };
      });
    }

    exports.apply = apply;
    exports.inject = inject;
    return module.exports;
  },
});
