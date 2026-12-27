import test from 'node:test';
import assert from 'node:assert/strict';
import { TaskActivityTracker, normalizePendingInput, notificationOutcome } from '../lib/task-activity.js';

function makeTracker() {
  let clock = 0;
  const tracker = new TaskActivityTracker({ now: () => clock });
  const at = (value) => { clock = value; return value; };
  return { tracker, at };
}

function event(type, data) {
  return { type, data };
}

test('baseline hides idle sessions and does not replay baseline pending input', () => {
  const { tracker, at } = makeTracker();
  tracker.touchSession('idle', { title: 'Idle chat' });
  tracker.observeState('idle', { running: false, pendingInput: [] }, at(100));
  assert.deepEqual(tracker.tasks(), []);

  tracker.touchSession('waiting', { title: 'Waiting chat' });
  tracker.observeState('waiting', { running: false, pendingInput: ['question'] }, at(200));
  assert.equal(tracker.tasks().length, 1);
  assert.equal(tracker.tasks()[0].state, 'needs_input');
  assert.equal(tracker.takeNotifications().length, 0);

  tracker.observeState('waiting', { running: false, pendingInput: [] }, at(300));
  tracker.observeState('waiting', { running: false, pendingInput: ['question'] }, at(400));
  const notifications = tracker.takeNotifications();
  assert.equal(notifications.length, 1);
  assert.equal(notifications[0].kind, 'needs_input');
  assert.deepEqual(notifications[0].pendingKinds, ['question']);
});

test('running progress becomes a completed notification only after the Agent goes idle', () => {
  const { tracker, at } = makeTracker();
  tracker.touchSession('s1', { title: 'Build feature', workspace: 'project' });
  tracker.observeState('s1', { running: false, pendingInput: [] }, at(100));
  tracker.observeState('s1', { running: true, pendingInput: [] }, at(1000));
  assert.equal(tracker.tasks()[0].state, 'running');
  assert.equal(tracker.tasks()[0].startedAt, new Date(1000).toISOString());

  tracker.applySessionEvent('s1', event('turn/start', { turn: 1 }), at(1100));
  tracker.applySessionEvent('s1', event('step/start', { turn: 1, step: 2 }), at(1120));
  tracker.applySessionEvent('s1', event('tool/call', { turn: 1, step: 2, name: 'bash' }), at(1130));
  let task = tracker.tasks()[0];
  assert.equal(task.turn, 1);
  assert.equal(task.step, 2);
  assert.equal(task.tool, 'bash');

  tracker.applySessionEvent('s1', event('turn/end', { turn: 1, reason: { kind: 'completed' } }), at(1400));
  assert.equal(tracker.takeNotifications().length, 0);
  assert.equal(tracker.tasks()[0].state, 'running', 'turn end alone is not quiescence');

  tracker.observeState('s1', { running: false, pendingInput: [] }, at(1500));
  const notifications = tracker.takeNotifications();
  assert.equal(notifications.length, 1);
  assert.equal(notifications[0].kind, 'session_finished');
  assert.equal(notifications[0].outcome, 'completed');
  assert.equal(notifications[0].sessionTitle, 'Build feature');
  assert.equal(notifications[0].summary, '会话已完成');
  task = tracker.tasks()[0];
  assert.equal(task.state, 'completed');
  assert.equal(task.outcome, 'completed');
  assert.equal(task.tool, null);
  assert.equal(task.finishedAt, new Date(1500).toISOString());

  tracker.observeState('s1', { running: false, pendingInput: [] }, at(1600));
  assert.equal(tracker.takeNotifications().length, 0, 'idle samples must not repeat completion');
});

test('pending input is notified once per episode and re-arms after it clears', () => {
  const { tracker, at } = makeTracker();
  tracker.observeState('s2', { running: true, pendingInput: [] }, at(100));
  tracker.observeState('s2', { running: true, pendingInput: ['approval'] }, at(200));
  assert.equal(tracker.takeNotifications().length, 1);
  assert.equal(tracker.tasks()[0].state, 'needs_input');

  tracker.observeState('s2', { running: true, pendingInput: ['approval'] }, at(300));
  assert.equal(tracker.takeNotifications().length, 0);

  tracker.observeState('s2', { running: true, pendingInput: ['approval', 'question'] }, at(400));
  const changed = tracker.takeNotifications();
  assert.equal(changed.length, 1);
  assert.deepEqual(changed.at(-1).pendingKinds, ['approval', 'question']);

  tracker.observeState('s2', { running: true, pendingInput: [] }, at(500));
  assert.equal(tracker.takeNotifications().length, 0);
  assert.equal(tracker.tasks()[0].state, 'running');

  tracker.observeState('s2', { running: true, pendingInput: ['approval'] }, at(600));
  const secondEpisode = tracker.takeNotifications();
  assert.equal(secondEpisode.length, 1);
  assert.notEqual(secondEpisode[0].eventId, changed[0].eventId);
});

for (const [reason, outcome, state] of [
  ['error', 'error', 'failed'],
  ['max-tokens', 'max_tokens', 'failed'],
  ['blocked', 'blocked', 'stopped'],
  ['interrupted', 'interrupted', 'stopped'],
]) {
  test(`turn/end ${reason} maps to ${outcome}`, () => {
    const { tracker, at } = makeTracker();
    tracker.observeState('s3', { running: true, pendingInput: [] }, at(100));
    tracker.applySessionEvent('s3', event('turn/start', { turn: 1 }), at(110));
    tracker.applySessionEvent('s3', event('turn/end', { turn: 1, reason: { kind: reason } }), at(120));
    tracker.observeState('s3', { running: false, pendingInput: [] }, at(130));
    const notifications = tracker.takeNotifications();
    assert.equal(notifications.length, 1);
    assert.equal(notifications[0].outcome, outcome);
    assert.equal(tracker.tasks()[0].state, state);
    assert.equal(notificationOutcome(reason), outcome);
  });
}

test('an aborted or outcome-less turn finishes silently', () => {
  const { tracker, at } = makeTracker();
  tracker.observeState('aborted', { running: true, pendingInput: [] }, at(100));
  tracker.applySessionEvent('aborted', event('turn/start', { turn: 1 }), at(110));
  tracker.applySessionEvent('aborted', event('turn/end', { turn: 1, reason: { kind: 'aborted' } }), at(120));
  tracker.observeState('aborted', { running: false, pendingInput: [] }, at(130));
  assert.equal(tracker.takeNotifications().length, 0);
  assert.equal(tracker.tasks()[0].outcome, 'aborted');
  assert.equal(tracker.tasks()[0].state, 'stopped');

  tracker.observeState('unknown', { running: true, pendingInput: [] }, at(200));
  tracker.observeState('unknown', { running: false, pendingInput: [] }, at(210));
  assert.equal(tracker.takeNotifications().length, 0);
  assert.equal(tracker.tasks().find((task) => task.sessionId === 'unknown').state, 'stopped');
});

test('a late turn/end after the idle sample still produces the completion', () => {
  const { tracker, at } = makeTracker();
  tracker.observeState('s4', { running: true, pendingInput: [] }, at(100));
  tracker.applySessionEvent('s4', event('turn/start', { turn: 2 }), at(110));
  tracker.observeState('s4', { running: false, pendingInput: [] }, at(120));
  assert.equal(tracker.takeNotifications().length, 0);
  assert.equal(tracker.tasks()[0].state, 'stopped');
  tracker.applySessionEvent('s4', event('turn/end', { turn: 2, reason: { kind: 'completed' } }), at(130));
  const notifications = tracker.takeNotifications();
  assert.equal(notifications.length, 1);
  assert.equal(notifications[0].outcome, 'completed');
  assert.equal(tracker.tasks()[0].state, 'completed');
});

test('a new run resets the previous outcome and emits a fresh completion id', () => {
  const { tracker, at } = makeTracker();
  tracker.observeState('s5', { running: true, pendingInput: [] }, at(100));
  tracker.applySessionEvent('s5', event('turn/end', { turn: 1, reason: { kind: 'completed' } }), at(110));
  tracker.observeState('s5', { running: false, pendingInput: [] }, at(120));
  const first = tracker.takeNotifications();
  tracker.observeState('s5', { running: true, pendingInput: [] }, at(200));
  assert.equal(tracker.tasks()[0].state, 'running');
  assert.equal(tracker.tasks()[0].outcome, null);
  tracker.applySessionEvent('s5', event('turn/start', { turn: 2 }), at(210));
  tracker.applySessionEvent('s5', event('turn/end', { turn: 2, reason: { kind: 'completed' } }), at(220));
  tracker.observeState('s5', { running: false, pendingInput: [] }, at(230));
  const second = tracker.takeNotifications();
  assert.equal(second.length, 1);
  assert.notEqual(first[0].eventId, second[0].eventId);
});

test('agent status events capture a short turn without a sampled running state', () => {
  const { tracker, at } = makeTracker();
  tracker.observeState('fast', { running: false, pendingInput: [] }, at(100));
  tracker.applyAgentStatus('fast', true, at(110));
  tracker.applySessionEvent('fast', event('turn/start', { turn: 1 }), at(115));
  tracker.applySessionEvent('fast', event('turn/end', { turn: 1, reason: { kind: 'completed' } }), at(120));
  tracker.applyAgentStatus('fast', false, at(125));
  const notifications = tracker.takeNotifications();
  assert.equal(notifications.length, 1);
  assert.equal(notifications[0].outcome, 'completed');
  assert.equal(tracker.tasks()[0].state, 'completed');
});

test('idle with pending input is not completion; clearing it later must not resurrect the finish', () => {
  const { tracker, at } = makeTracker();
  tracker.observeState('waiting', { running: true, pendingInput: [] }, at(100));
  tracker.applySessionEvent('waiting', event('turn/start', { turn: 1 }), at(110));
  tracker.applySessionEvent('waiting', event('turn/end', { turn: 1, reason: { kind: 'completed' } }), at(120));
  tracker.observeState('waiting', { running: true, pendingInput: ['approval'] }, at(130));
  assert.equal(tracker.takeNotifications().length, 1);
  tracker.applyAgentStatus('waiting', false, at(140));
  assert.equal(tracker.takeNotifications().length, 0, 'idle with pending input is not finished');
  assert.equal(tracker.tasks()[0].state, 'needs_input');
  tracker.observeState('waiting', { running: false, pendingInput: [] }, at(150));
  assert.equal(tracker.takeNotifications().length, 0, 'an old completed turn must not fire after the wait');
  assert.equal(tracker.tasks()[0].state, 'stopped');
});

test('visible assistant reply is folded into the task and the completion notification', () => {
  const { tracker, at } = makeTracker();
  tracker.touchSession('reply', { title: 'Reply task', workspace: 'project' });
  tracker.observeState('reply', { running: true, pendingInput: [] }, at(100));
  tracker.applySessionEvent('reply', event('turn/start', { turn: 1 }), at(110));
  tracker.applySessionEvent('reply', event('assistant/message', {
    message: {
      content: [
        { type: 'reasoning', text: 'private reasoning must stay out' },
        { type: 'text', text: '修复了登录流程，并补充回归测试。' },
        { type: 'tool-call', id: 'call-1', name: 'bash', arguments: 'private arguments' },
      ],
    },
  }), at(120));
  assert.equal(tracker.tasks()[0].lastReply, '修复了登录流程，并补充回归测试。');

  tracker.applySessionEvent('reply', event('turn/end', { turn: 1, reason: { kind: 'completed' } }), at(130));
  tracker.observeState('reply', { running: false, pendingInput: [] }, at(140));
  const finished = tracker.takeNotifications()[0];
  assert.equal(finished.lastReply, '修复了登录流程，并补充回归测试。');
  assert.equal(finished.lastReply.includes('private'), false);

  tracker.observeState('reply', { running: true, pendingInput: [] }, at(200));
  tracker.applySessionEvent('reply', event('turn/start', { turn: 2 }), at(210));
  assert.equal(tracker.tasks()[0].lastReply, null, 'a new turn starts without the previous reply');
});

test('a needs_input notification keeps the current visible reply as context', () => {
  const { tracker, at } = makeTracker();
  tracker.observeState('wait', { running: true, pendingInput: [] }, at(100));
  tracker.applySessionEvent('wait', event('turn/start', { turn: 1 }), at(110));
  tracker.applySessionEvent('wait', event('assistant/message', {
    message: { content: [{ type: 'text', text: '我会先读取配置，再请你确认是否执行。' }] },
  }), at(120));
  tracker.observeState('wait', { running: true, pendingInput: ['approval'] }, at(130));
  const notification = tracker.takeNotifications()[0];
  assert.equal(notification.kind, 'needs_input');
  assert.equal(notification.lastReply, '我会先读取配置，再请你确认是否执行。');
});

test('pending kinds are normalized and unknown kinds are ignored', () => {
  assert.deepEqual(normalizePendingInput(['question', 'approval', 'approval', 'bogus']), ['approval', 'question']);
  assert.deepEqual(normalizePendingInput('approval'), []);
  assert.equal(notificationOutcome('forked'), null);
});
