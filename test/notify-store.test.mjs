import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { NotificationStore, normalizeNotificationEvent } from '../gateway/notify-store.mjs';

const DAY = 24 * 60 * 60 * 1_000;
const quietLogger = { warn() {} };

function tempStore(t, options = {}) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'gw-notify-store-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  return new NotificationStore({
    file: path.join(dir, 'notifications.json'),
    logger: quietLogger,
    ...options,
  });
}

function notification(id, extra = {}) {
  return {
    eventId: id,
    kind: 'needs_input',
    sessionId: 's1',
    sessionTitle: 'Demo',
    workspace: 'project',
    summary: '等待你批准操作',
    createdAt: '2026-12-27T10:00:00.000Z',
    pendingKinds: ['approval'],
    ...extra,
  };
}

test('assigns monotonic sequences, persists them and is idempotent by eventId', (t) => {
  let now = Date.parse('2026-12-27T10:00:00.000Z');
  const store = tempStore(t, { now: () => now });
  const first = store.publish([notification('a'), notification('b')]);
  assert.deepEqual({ added: first.added, duplicates: first.duplicates, latestSeq: first.latestSeq }, { added: 2, duplicates: 0, latestSeq: 2 });
  assert.deepEqual(first.events.map((event) => event.seq), [1, 2]);
  assert.deepEqual(store.recent().map((event) => event.eventId), ['b', 'a']);

  const reloaded = new NotificationStore({ file: store.file, now: () => now, logger: quietLogger });
  assert.equal(reloaded.latestSeq(), 2);
  assert.deepEqual(reloaded.recent().map((event) => event.eventId), ['b', 'a']);

  const duplicate = reloaded.publish([notification('a'), notification('c')]);
  assert.equal(duplicate.added, 1);
  assert.equal(duplicate.duplicates, 1);
  assert.equal(duplicate.latestSeq, 3);
  assert.equal(reloaded.recent()[0].eventId, 'c');
  assert.equal(fs.statSync(store.file).mode & 0o777, 0o600);
});

test('the retention window reports a gap instead of pretending old events still exist', (t) => {
  const now = Date.parse('2026-12-27T10:00:00.000Z');
  const store = tempStore(t, { now: () => now, maxEvents: 2 });
  store.publish([notification('a'), notification('b'), notification('c')]);
  assert.deepEqual(store.recent().map((event) => event.seq), [3, 2]);
  assert.deepEqual(store.after(0).events.map((event) => event.seq), [2, 3]);
  assert.equal(store.after(0).gap, true);
  assert.equal(store.after(1).gap, false);
  assert.deepEqual(store.after(2).events.map((event) => event.seq), [3]);
  assert.equal(store.after(3).events.length, 0);
  assert.equal(store.after(3).gap, false);
  assert.equal(store.after(99).gap, true, 'a reset or replaced store must trigger resync');
});

test('age pruning keeps the sequence monotonic and marks old cursors stale', (t) => {
  let now = Date.parse('2026-12-27T10:00:00.000Z');
  const store = tempStore(t, { now: () => now, maxAgeMs: DAY });
  store.publish([notification('a')]);
  now += DAY + 1;
  store.publish([notification('b', { createdAt: new Date(now).toISOString() })]);
  assert.deepEqual(store.recent().map((event) => event.eventId), ['b']);
  assert.equal(store.latestSeq(), 2);
  assert.equal(store.after(1).gap, false);
  assert.equal(store.after(2).gap, false);
});

test('normalization strips unknown fields and invalid values', () => {
  const valid = normalizeNotificationEvent(notification('a', {
    extra: 'secret',
    summary: 'x'.repeat(1_000),
    pendingKinds: ['approval', 'bogus', 'approval'],
  }), Date.now());
  assert.equal(valid.extra, undefined);
  assert.equal(valid.lastReply, undefined, 'empty lastReply must not be persisted');
  assert.equal(valid.summary.length, 500);
  assert.deepEqual(valid.pendingKinds, ['approval']);

  assert.equal(normalizeNotificationEvent({ ...notification('x'), kind: 'exec' }, Date.now()), null);
  assert.equal(normalizeNotificationEvent({ ...notification(''), kind: 'needs_input' }, Date.now()), null);

  const finished = normalizeNotificationEvent(notification('f', {
    kind: 'session_finished', outcome: 'completed', pendingKinds: undefined, summary: '会话已完成',
    lastReply: '完成：已修复标题。',
  }), Date.now());
  assert.equal(finished.outcome, 'completed');
  assert.equal(finished.lastReply, '完成：已修复标题。');
  assert.equal(finished.pendingKinds, undefined);

  const longReply = normalizeNotificationEvent(notification('r', {
    kind: 'session_finished', outcome: 'completed', lastReply: 'x'.repeat(500),
  }), Date.now());
  assert.equal(longReply.lastReply.length, 320);

  const invalidOutcome = normalizeNotificationEvent(notification('i', {
    kind: 'session_finished', outcome: 'nonsense',
  }), Date.now());
  assert.equal(invalidOutcome.outcome, undefined);
});

test('a corrupt store is quarantined and starts empty', (t) => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'gw-notify-corrupt-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  const file = path.join(dir, 'notifications.json');
  fs.writeFileSync(file, '{not-json');
  const warnings = [];
  const store = new NotificationStore({ file, logger: { warn: (...args) => warnings.push(args) } });
  assert.equal(store.latestSeq(), 0);
  assert.equal(warnings.length, 1);
  assert.equal(fs.readdirSync(dir).some((name) => name.startsWith('notifications.json.corrupt-')), true);
});
