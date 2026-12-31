import test from 'node:test';
import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import {
  BotNotifier,
  formatBotMessage,
  maskSecret,
  maskWebhookUrl,
  signDingTalkUrl,
  validateWebhookUrl,
} from '../gateway/notify-bots.mjs';

function tempFile() {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'gw-bots-test-'));
  return { dir, file: path.join(dir, 'notify-bots.json') };
}

test('validateWebhookUrl accepts https and loopback http, rejects bad schemes and credentials', () => {
  assert.equal(validateWebhookUrl('https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=abc123').insecureHttp, false);
  assert.equal(validateWebhookUrl('http://127.0.0.1:9999/hook').insecureHttp, false);
  assert.equal(validateWebhookUrl('http://192.168.1.5:9999/hook').insecureHttp, true);
  assert.equal(validateWebhookUrl('ftp://example.com/hook').ok, false);
  assert.equal(validateWebhookUrl('https://user:pass@example.com/hook').ok, false);
  assert.equal(validateWebhookUrl('https://example.com/bad path').ok, false);
  assert.equal(validateWebhookUrl('').value, '');
});

test('maskWebhookUrl and maskSecret never expose raw tokens', () => {
  const wecom = 'https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=super-secret-key-9876';
  const maskedUrl = maskWebhookUrl(wecom);
  assert.equal(maskedUrl.includes('super-secret'), false);
  assert.ok(maskedUrl.endsWith('9876'));
  assert.equal(maskSecret('SECabcdef1234'), '****1234');
  assert.equal(maskSecret('abc'), '****');
  assert.equal(maskSecret(''), '');
});

test('signDingTalkUrl appends exact HMAC-SHA256 timestamp and signature', () => {
  const base = 'https://oapi.dingtalk.com/robot/send?access_token=tok123';
  const secret = 'SECtestsecret';
  const ts = 1735520000000;
  const signed = new URL(signDingTalkUrl(base, secret, ts));
  const expected = crypto.createHmac('sha256', secret).update(`${ts}\n${secret}`, 'utf8').digest('base64');
  assert.equal(signed.searchParams.get('access_token'), 'tok123');
  assert.equal(signed.searchParams.get('timestamp'), String(ts));
  assert.equal(signed.searchParams.get('sign'), expected);
});

test('formatBotMessage covers needs_input, session_finished, and test', () => {
  const waiting = formatBotMessage({
    kind: 'needs_input',
    pendingKinds: ['approval'],
    sessionTitle: '修复登录',
    workspace: 'app',
    summary: '等待你批准操作',
    lastReply: '需要执行命令。',
  }, { fallbackTimeoutSeconds: 10 });
  assert.match(waiting.title, /审批/);
  assert.match(waiting.content, /10 秒内未检测到 App 在线/);
  assert.match(waiting.content, /修复登录/);

  const done = formatBotMessage({
    kind: 'session_finished',
    outcome: 'completed',
    sessionTitle: '整理文档',
    summary: '已完成',
  }, { fallbackTimeoutSeconds: 0 });
  assert.match(done.title, /已完成/);
  assert.match(done.content, /当前无 App 在线/);

  const probe = formatBotMessage(null, { fallbackTimeoutSeconds: 30, test: true });
  assert.match(probe.title, /测试/);
  assert.match(probe.content, /30 秒/);
});

test('BotNotifier persists 0600 config, preserves omitted secrets, and clears on empty string', () => {
  const { dir, file } = tempFile();
  try {
    const notifier = new BotNotifier({ file });
    const first = notifier.updateConfig({
      fallbackTimeoutSeconds: 15,
      wecom: { enabled: true, webhookUrl: 'https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=secret-wecom-1234' },
      dingtalk: { enabled: true, webhookUrl: 'https://oapi.dingtalk.com/robot/send?access_token=secret-ding-5678', secret: 'SEC9999' },
    });
    assert.equal(first.ok, true);
    assert.equal((fs.statSync(file).mode & 0o777), 0o600);
    assert.equal(JSON.stringify(first.config).includes('secret-wecom'), false);
    assert.equal(JSON.stringify(first.config).includes('SEC9999'), false);

    // Partial update preserves existing webhookUrl & secret
    const second = notifier.updateConfig({ fallbackTimeoutSeconds: 45, wecom: { enabled: true }, dingtalk: { enabled: true } });
    assert.equal(second.ok, true);
    assert.equal(second.config.fallbackTimeoutSeconds, 45);
    assert.equal(second.config.wecom.configured, true);
    assert.equal(second.config.dingtalk.hasSecret, true);

    // Enabling without URL fails
    const bad = notifier.updateConfig({ wecom: { enabled: true, webhookUrl: '' } });
    assert.equal(bad.ok, false);

    // Clearing disables channel
    const cleared = notifier.updateConfig({ wecom: { webhookUrl: '' } });
    assert.equal(cleared.ok, true);
    assert.equal(cleared.config.wecom.configured, false);
    assert.equal(cleared.config.wecom.enabled, false);
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
});

test('BotNotifier skips when APK is connected, cancels when APK reconnects before timeout, and dispatches after timeout', async () => {
  const { dir, file } = tempFile();
  const calls = [];
  let connected = false;
  const fakeFetch = async (url, init) => {
    calls.push({ url, body: JSON.parse(init.body) });
    return { ok: true, status: 200, text: async () => JSON.stringify({ errcode: 0, errmsg: 'ok' }) };
  };
  const notifier = new BotNotifier({ file, hasConnectedClient: () => connected, fetchImpl: fakeFetch });
  try {
    notifier.updateConfig({
      fallbackTimeoutSeconds: 0,
      wecom: { enabled: true, webhookUrl: 'https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=k1' },
      dingtalk: { enabled: true, webhookUrl: 'https://oapi.dingtalk.com/robot/send?access_token=t1', secret: 'SECabc' },
    });

    // Connected: skip
    connected = true;
    assert.equal(notifier.scheduleEvents([{ eventId: 'e1', kind: 'needs_input', sessionId: 's1', summary: 'hi' }]), 0);
    assert.equal(calls.length, 0);

    // Disconnected + timeout=0: send immediately to both channels
    connected = false;
    assert.equal(notifier.scheduleEvents([{ eventId: 'e2', kind: 'needs_input', sessionId: 's1', summary: 'need approval' }]), 1);
    await new Promise((r) => setTimeout(r, 40));
    assert.equal(calls.length, 2);
    assert.equal(calls.some((c) => c.url.includes('qyapi.weixin.qq.com') && c.body.msgtype === 'markdown'), true);
    assert.equal(calls.some((c) => c.url.includes('oapi.dingtalk.com') && c.url.includes('sign=')), true);

    // Duplicate eventId ignored
    assert.equal(notifier.scheduleEvents([{ eventId: 'e2', kind: 'needs_input', sessionId: 's1', summary: 'dup' }]), 0);

    // Timeout=1s canceled when APK reconnects
    calls.length = 0;
    notifier.updateConfig({ fallbackTimeoutSeconds: 1 });
    assert.equal(notifier.scheduleEvents([{ eventId: 'e3', kind: 'session_finished', outcome: 'completed', sessionId: 's1', summary: 'done' }]), 1);
    assert.equal(notifier.pendingCount(), 1);
    connected = true;
    assert.equal(notifier.onClientConnected(), 1);
    assert.equal(notifier.pendingCount(), 0);
    await new Promise((r) => setTimeout(r, 60));
    assert.equal(calls.length, 0);

    // Filter out session_finished
    connected = false;
    notifier.updateConfig({ fallbackTimeoutSeconds: 0, notifyOnFinished: false });
    assert.equal(notifier.scheduleEvents([{ eventId: 'e4', kind: 'session_finished', outcome: 'completed', sessionId: 's1', summary: 'skip' }]), 0);
    assert.equal(calls.length, 0);
  } finally {
    notifier.dispose();
    fs.rmSync(dir, { recursive: true, force: true });
  }
});

test('BotNotifier reports non-zero errcode from WeCom/DingTalk as failure', async () => {
  const { dir, file } = tempFile();
  const notifier = new BotNotifier({
    file,
    fetchImpl: async () => ({ ok: true, status: 200, text: async () => JSON.stringify({ errcode: 93000, errmsg: 'invalid webhook' }) }),
  });
  try {
    notifier.updateConfig({
      wecom: { enabled: true, webhookUrl: 'https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=bad' },
    });
    const res = await notifier.testSend('wecom');
    assert.equal(res.ok, false);
    assert.match(res.results[0].error, /93000/);
  } finally {
    notifier.dispose();
    fs.rmSync(dir, { recursive: true, force: true });
  }
});
