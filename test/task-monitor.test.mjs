import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { createTaskMonitor } from '../lib/task-monitor.js';

const wait = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

async function waitFor(predicate, message, timeoutMs = 1500) {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    if (predicate()) return;
    await wait(10);
  }
  throw new Error(`timed out waiting for ${message}`);
}

test('monitor folds live DSH sessions, filters subagents, and publishes events', async (t) => {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'gw-task-monitor-'));
  t.after(() => fs.rmSync(directory, { recursive: true, force: true }));

  const states = new Map();
  const titles = new Map([['s1', 'Build feature'], ['child', 'subagent']]);
  const cwds = new Map([['s1', '/Users/demo/project'], ['child', '/Users/demo/project']]);
  const agents = new Map();
  const listeners = new Map();
  const stateCalls = [];
  const published = [];
  const logs = [];
  let nextId = 0;

  function addAgent(sessionId, origin) {
    const agent = {
      status: 'idle',
      session: { id: sessionId, header: { ...(origin ? { origin } : {}), cwd: cwds.get(sessionId) } },
    };
    agents.set(sessionId, agent);
    return agent;
  }

  const session = addAgent('s1');
  addAgent('child', 'subagent');
  states.set('s1', { active: true, running: false, pendingInput: [] });
  states.set('child', { active: true, running: true, pendingInput: [] });

  const ctx = {
    agents: { list: () => [...agents.values()] },
    sessionController: {
      state: async ({ sessionId }) => {
        stateCalls.push(sessionId);
        return states.get(sessionId);
      },
    },
    sessionTitle: { get: (value) => ({ title: titles.get(value.id) ?? '' }) },
    workingDirectory: { get: (value) => cwds.get(value.id) ?? '' },
    on(name, callback) {
      listeners.set(name, callback);
      return () => listeners.delete(name);
    },
  };

  const monitor = createTaskMonitor(ctx, {
    directory,
    now: () => Date.now(),
    log: (line) => logs.push(line),
    publish: async (payload) => {
      published.push(JSON.parse(JSON.stringify(payload)));
      return { ok: true, status: 200 };
    },
  });
  t.after(() => monitor.stop());
  await monitor.start();
  await waitFor(() => stateCalls.includes('s1'), 'initial session sample');
  await wait(30);

  assert.equal(stateCalls.includes('child'), false, 'subagent state must never be read');
  assert.deepEqual(monitor.snapshot().tasks, []);

  states.set('s1', { active: true, running: true, pendingInput: [] });
  session.status = 'running';
  listeners.get('agent/status')({ agent: session, status: 'running' });
  await waitFor(() => monitor.snapshot().tasks.some((task) => task.sessionId === 's1' && task.state === 'running'), 'running task');

  listeners.get('session/event')(session.session, { type: 'turn/start', data: { turn: 2 } });
  listeners.get('session/event')(session.session, { type: 'step/start', data: { turn: 2, step: 1 } });
  listeners.get('session/event')(session.session, { type: 'tool/call', data: { turn: 2, step: 1, name: 'bash' } });
  let task = monitor.snapshot().tasks.find((item) => item.sessionId === 's1');
  assert.equal(task.turn, 2);
  assert.equal(task.step, 1);
  assert.equal(task.tool, 'bash');
  assert.equal(task.title, 'Build feature');
  assert.equal(task.workspace, 'project');

  states.set('s1', { active: true, running: true, pendingInput: ['question'] });
  listeners.get('agent/status')({ agent: session, status: 'running' });
  await waitFor(() => monitor.snapshot().tasks.some((item) => item.state === 'needs_input'), 'waiting task');
  await waitFor(() => published.some((payload) => payload.events.some((item) => item.kind === 'needs_input')), 'needs_input publish');
  const input = published.flatMap((payload) => payload.events).find((item) => item.kind === 'needs_input');
  assert.equal(input.summary, '等待你回答问题');
  assert.deepEqual(input.pendingKinds, ['question']);
  assert.equal(input.sessionTitle, 'Build feature');

  states.set('s1', { active: true, running: true, pendingInput: [] });
  listeners.get('agent/status')({ agent: session, status: 'running' });
  await waitFor(() => monitor.snapshot().tasks.some((item) => item.state === 'running'), 'running after input');

  listeners.get('session/event')(session.session, { type: 'turn/end', data: { turn: 2, reason: { kind: 'completed' } } });
  states.set('s1', { active: true, running: false, pendingInput: [] });
  session.status = 'idle';
  listeners.get('agent/status')({ agent: session, status: 'idle' });
  await waitFor(() => monitor.snapshot().tasks.some((item) => item.state === 'completed'), 'completed task');
  await waitFor(() => published.some((payload) => payload.events.some((item) => item.kind === 'session_finished' && item.outcome === 'completed')), 'completion publish');
  assert.equal(monitor.snapshot().tasks.some((item) => item.sessionId === 'child'), false);

  const outboxPath = path.join(directory, 'notify-outbox.json');
  await waitFor(() => fs.existsSync(outboxPath), 'outbox file');
  assert.equal(fs.statSync(outboxPath).mode & 0o777, 0o600);
  monitor.stop();
});

test('outbox persists an event while the gateway is unavailable and retries it later', async (t) => {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'gw-task-outbox-'));
  t.after(() => fs.rmSync(directory, { recursive: true, force: true }));
  let clock = 1_000;
  const state = { active: true, running: true, pendingInput: [] };
  const events = [];
  let fail = true;
  const agent = { status: 'running', session: { id: 's1', header: { cwd: '/tmp/p' } } };
  const ctx = {
    agents: { list: () => [agent] },
    sessionController: { state: async () => state },
    sessionTitle: { get: () => ({ title: 'Outbox task' }) },
    workingDirectory: { get: () => '/tmp/p' },
    on() { return () => {}; },
  };
  const monitor = createTaskMonitor(ctx, {
    directory,
    now: () => clock,
    log() {},
    publish: async (payload) => {
      if (fail) return { ok: false, status: 503 };
      events.push(payload);
      return { ok: true, status: 200 };
    },
  });
  t.after(() => monitor.stop());
  await monitor.start();
  await waitFor(() => monitor.snapshot().tasks.some((task) => task.sessionId === 's1' && task.state === 'running'), 'running task baseline');
  state.pendingInput = ['approval'];
  await monitor.pollNow();
  await waitFor(() => {
    try {
      const parsed = JSON.parse(fs.readFileSync(path.join(directory, 'notify-outbox.json'), 'utf8'));
      return parsed.events.some((event) => event.kind === 'needs_input');
    } catch { return false; }
  }, 'outboxed needs_input');
  fail = false;
  clock += 3_001;
  await monitor.flushNow();
  await waitFor(() => events.some((payload) => payload.events.some((event) => event.kind === 'needs_input')), 'retried publish');
  assert.equal(events.some((payload) => payload.events.some((event) => event.kind === 'needs_input')), true);
});

test('finished task and its visible reply survive a monitor restart', async (t) => {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'gw-task-history-'));
  t.after(() => fs.rmSync(directory, { recursive: true, force: true }));

  const listeners = new Map();
  const state = { active: true, running: false, pendingInput: [] };
  const agent = { status: 'idle', session: { id: 'saved', header: { cwd: '/tmp/project' } } };
  const ctx = {
    agents: { list: () => [agent] },
    sessionController: { state: async () => state },
    sessionTitle: { get: () => ({ title: 'Saved feature' }) },
    workingDirectory: { get: () => '/tmp/project' },
    on(name, callback) {
      listeners.set(name, callback);
      return () => listeners.delete(name);
    },
  };
  const options = { directory, log() {}, publish: async () => ({ ok: true, status: 200 }) };

  const first = createTaskMonitor(ctx, options);
  await first.start();
  await waitFor(() => first.snapshot().tasks.length === 0, 'idle baseline');
  state.running = true;
  agent.status = 'running';
  listeners.get('agent/status')({ agent, status: 'running' });
  listeners.get('session/event')(agent.session, { type: 'turn/start', data: { turn: 1 } });
  listeners.get('session/event')(agent.session, {
    type: 'assistant/message',
    data: { message: { content: [{ type: 'text', text: '已完成概览页，并补充回归测试。' }] } },
  });
  listeners.get('session/event')(agent.session, { type: 'turn/end', data: { turn: 1, reason: { kind: 'completed' } } });
  state.running = false;
  agent.status = 'idle';
  listeners.get('agent/status')({ agent, status: 'idle' });
  await waitFor(() => first.snapshot().tasks.some((task) => task.state === 'completed'), 'first completion');
  await waitFor(() => fs.existsSync(path.join(directory, 'notify-tasks.json')), 'task history file');
  first.stop();

  const second = createTaskMonitor(ctx, options);
  t.after(() => second.stop());
  await second.start();
  await waitFor(() => second.snapshot().tasks.some((task) => task.sessionId === 'saved'), 'history reload');
  const restored = second.snapshot().tasks.find((task) => task.sessionId === 'saved');
  assert.equal(restored.state, 'completed');
  assert.equal(restored.title, 'Saved feature');
  assert.equal(restored.lastReply, '已完成概览页，并补充回归测试。');
  second.stop();
});

test('monitor sends a heartbeat even when tasks have not changed', async (t) => {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'gw-task-heartbeat-'));
  t.after(() => fs.rmSync(directory, { recursive: true, force: true }));
  const published = [];
  const ctx = {
    agents: { list: () => [] },
    sessionController: { state: async () => ({ running: false, active: false }) },
    sessionTitle: { get: () => ({ title: '' }) },
    workingDirectory: { get: () => '' },
    on: () => () => {},
  };
  const monitor = createTaskMonitor(ctx, {
    directory,
    heartbeatMs: 5,
    publish: async (payload) => { published.push(payload); return { ok: true, status: 200 }; },
  });
  t.after(() => monitor.stop());
  await monitor.start();
  await waitFor(() => published.length >= 1, 'initial heartbeat');
  await wait(8);
  await monitor.pollNow();
  await waitFor(() => published.length >= 2, 'repeat heartbeat without task changes');
  assert.deepEqual(published.at(-1).tasks, []);
});
