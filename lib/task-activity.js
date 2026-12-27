import crypto from 'node:crypto';

/**
 * Pure, clock-injectable state machine behind the task list and notifications.
 *
 * DSH already owns session execution. This module only folds the public
 * SessionState and the durable lifecycle events into two read models:
 * a compact task snapshot for the gateway panel, and notification events for
 * the Android notification service. Keeping it free of Cordis and filesystem
 * dependencies lets the transition rules be tested without a running Host.
 */

const PENDING_KINDS = new Set(['approval', 'question', 'other']);
const RECENT_EVENT_LIMIT = 50;

/** Map a durable turn/end reason to the notification vocabulary. */
export function notificationOutcome(reasonKind) {
  if (reasonKind === 'completed') return 'completed';
  if (reasonKind === 'error') return 'error';
  if (reasonKind === 'max-tokens') return 'max_tokens';
  if (reasonKind === 'blocked') return 'blocked';
  if (reasonKind === 'interrupted') return 'interrupted';
  if (reasonKind === 'aborted') return 'aborted';
  return null;
}

export function normalizePendingInput(value) {
  if (!Array.isArray(value)) return [];
  return [...new Set(value.filter((kind) => PENDING_KINDS.has(kind)))].sort();
}

function pendingSignature(kinds) {
  return kinds.join(',');
}

function isoOrNull(value) {
  return value === null || value === undefined ? null : new Date(value).toISOString();
}

function cleanText(value, maxLength) {
  const text = String(value ?? '').replace(/\s+/gu, ' ').trim();
  if (text.length <= maxLength) return text;
  return `${text.slice(0, Math.max(0, maxLength - 1))}…`;
}

/** Only the visible assistant text, never reasoning or tool-call arguments. */
function assistantReplyText(data) {
  const blocks = data?.message?.content;
  if (!Array.isArray(blocks)) return '';
  return blocks
    .filter((block) => block && block.type === 'text' && typeof block.text === 'string')
    .map((block) => block.text.trim())
    .filter(Boolean)
    .join('\n');
}

function needsInputSummary(kinds) {
  const labels = {
    approval: '等待你批准操作',
    question: '等待你回答问题',
    other: '需要你处理',
  };
  return kinds.map((kind) => labels[kind]).join('；');
}

function finishedSummary(outcome) {
  switch (outcome) {
    case 'completed': return '会话已完成';
    case 'error': return '会话执行失败';
    case 'max_tokens': return '输出达到上限，会话已停止';
    case 'blocked': return '会话被阻止继续';
    case 'interrupted': return '会话已中断';
    case 'aborted': return '会话已停止';
    default: return '会话已停止';
  }
}

function markFinish(outcome, record, at) {
  record.outcome = outcome;
  record.finishedAt = at;
  record.tool = null;
}

/** One session's folded state plus its private transition bookkeeping. */
class TaskRecord {
  constructor(sessionId, at) {
    this.sessionId = sessionId;
    this.title = '';
    this.workspace = '';
    this.initialized = false;
    this.running = false;
    this.pendingKinds = [];
    this.pendingNotifiedSignature = null;
    this.include = false;
    this.turn = null;
    this.step = null;
    this.tool = null;
    this.startedAt = null;
    this.updatedAt = at;
    this.outcome = null;
    this.finishedAt = null;
    this.lastTurnEnd = null;
    this.pendingFinish = false;
    this.lastReply = null;
  }

  displayTitle() {
    return cleanText(this.title || this.sessionId, 120);
  }

  liveState() {
    if (this.pendingKinds.length > 0) return 'needs_input';
    if (this.running) return 'running';
    if (this.outcome === 'completed') return 'completed';
    if (this.outcome === 'error' || this.outcome === 'max_tokens') return 'failed';
    return 'stopped';
  }

  view() {
    const workspace = cleanText(this.workspace, 120);
    return {
      sessionId: this.sessionId,
      title: this.displayTitle(),
      workspace,
      state: this.liveState(),
      pendingKinds: [...this.pendingKinds],
      turn: this.turn,
      step: this.step,
      tool: this.tool === null ? null : cleanText(this.tool, 80),
      startedAt: isoOrNull(this.startedAt),
      updatedAt: isoOrNull(this.updatedAt),
      outcome: this.outcome,
      finishedAt: isoOrNull(this.finishedAt),
      lastReply: this.lastReply === null ? null : cleanText(this.lastReply, 320),
    };
  }
}

export class TaskActivityTracker {
  constructor({ now = () => Date.now() } = {}) {
    this.now = now;
    this.records = new Map();
    this.pendingNotifications = [];
    this.recentEvents = [];
    this.eventSequence = 0;
  }

  /** Create or refresh a session record without treating it as an observed state. */
  touchSession(sessionId, info = {}) {
    if (typeof sessionId !== 'string' || sessionId.length === 0) return undefined;
    const at = this.now();
    let record = this.records.get(sessionId);
    if (record === undefined) {
      record = new TaskRecord(sessionId, at);
      this.records.set(sessionId, record);
    }
    if (typeof info.title === 'string' && info.title.trim() !== '') record.title = info.title;
    if (typeof info.workspace === 'string') record.workspace = info.workspace;
    return record;
  }

  /**
   * Fold the public SessionState sample. The first sample of a session is a
   * baseline: existing pending work is shown in the task list but not replayed
   * as a new notification.
   */
  observeState(sessionId, sample, at = this.now()) {
    const record = this.touchSession(sessionId);
    if (record === undefined) return;
    const nextRunning = sample.running === true;
    const nextPending = normalizePendingInput(sample.pendingInput);
    const wasInitialized = record.initialized;
    const wasRunning = record.running;

    if (!wasInitialized) {
      record.initialized = true;
      record.running = nextRunning;
      record.pendingKinds = nextPending;
      record.pendingNotifiedSignature = nextPending.length > 0 ? pendingSignature(nextPending) : null;
      record.include = nextRunning || nextPending.length > 0;
      if (nextRunning) record.startedAt = at;
      record.updatedAt = at;
      return;
    }

    record.pendingKinds = nextPending;
    if (nextPending.length > 0) {
      const signature = pendingSignature(nextPending);
      if (record.pendingNotifiedSignature !== signature) {
        record.pendingNotifiedSignature = signature;
        record.include = true;
        this.publishNeedsInput(record, nextPending, at);
      }
      record.include = true;
    } else {
      record.pendingNotifiedSignature = null;
    }

    if (nextRunning && !wasRunning) {
      record.running = true;
      record.startedAt = at;
      record.finishedAt = null;
      record.outcome = null;
      record.lastTurnEnd = null;
      record.pendingFinish = false;
      record.include = true;
    } else if (!nextRunning && wasRunning) {
      record.running = false;
      record.pendingFinish = nextPending.length === 0;
      this.tryFinish(record, at);
    } else {
      record.running = nextRunning;
    }

    if (!record.running && record.pendingFinish) this.tryFinish(record, at);
    record.updatedAt = at;
  }

  /**
   * Agent status is emitted synchronously for every running/idle transition.
   * Folding it before the sampled SessionState avoids missing a very short
   * turn that starts and ends between two polls.
   */
  applyAgentStatus(sessionId, running, at = this.now()) {
    const record = this.touchSession(sessionId);
    if (record === undefined) return;
    this.observeState(sessionId, {
      running,
      pendingInput: record.pendingKinds,
    }, at);
  }

  /** Fold only the durable lifecycle events that affect progress. */
  applySessionEvent(sessionId, event, at = this.now()) {
    const record = this.touchSession(sessionId);
    if (record === undefined || event === null || typeof event !== 'object') return;
    const type = event.type;
    const data = event.data && typeof event.data === 'object' ? event.data : {};

    if (type === 'turn/start') {
      record.turn = Number.isFinite(data.turn) ? data.turn : record.turn;
      record.step = null;
      record.tool = null;
      record.lastTurnEnd = null;
      record.lastReply = null;
      record.include = true;
    } else if (type === 'step/start') {
      record.step = Number.isFinite(data.step) ? data.step : record.step;
      record.tool = null;
    } else if (type === 'tool/call') {
      record.step = Number.isFinite(data.step) ? data.step : record.step;
      record.tool = typeof data.name === 'string' ? data.name : record.tool;
    } else if (type === 'tool/result') {
      record.tool = null;
    } else if (type === 'assistant/message') {
      const reply = assistantReplyText(data);
      if (reply !== '') record.lastReply = cleanText(reply, 600);
    } else if (type === 'turn/end') {
      const outcome = notificationOutcome(data.reason && data.reason.kind);
      record.lastTurnEnd = { turn: data.turn ?? record.turn, outcome, at };
      record.tool = null;
      if (outcome === 'aborted') {
        record.pendingFinish = false;
        record.finishedAt = at;
        record.include = record.include || record.running || record.pendingKinds.length > 0;
      } else if (record.pendingFinish) {
        this.tryFinish(record, at);
      }
    } else {
      return;
    }
    record.updatedAt = at;
  }

  /** An agent leaving the registry can never produce another status event. */
  disposeSession(sessionId, at = this.now()) {
    const record = this.records.get(sessionId);
    if (record === undefined) return;
    if (record.running) {
      record.running = false;
      record.pendingFinish = true;
      this.tryFinish(record, at);
      record.updatedAt = at;
    }
  }

  /**
   * Full screen/notification list, newest first with action-required first.
   * Sessions observed only while idle stay hidden so a fresh plugin start does
   * not fill the panel with the whole session catalog.
   */
  tasks() {
    const priority = { needs_input: 0, running: 1, failed: 2, stopped: 3, completed: 4 };
    return [...this.records.values()]
      .filter((record) => record.initialized && record.include)
      .sort((left, right) => {
        const order = priority[left.liveState()] - priority[right.liveState()];
        if (order !== 0) return order;
        return (right.updatedAt ?? 0) - (left.updatedAt ?? 0);
      })
      .slice(0, RECENT_EVENT_LIMIT)
      .map((record) => record.view());
  }

  recent() {
    return [...this.recentEvents];
  }

  /** Hand over newly generated events to the monitor's persistent outbox. */
  takeNotifications() {
    const events = this.pendingNotifications;
    this.pendingNotifications = [];
    return events;
  }

  publishNeedsInput(record, pendingKinds, at) {
    const event = this.makeEvent('needs_input', record, at, {
      pendingKinds: [...pendingKinds],
      summary: needsInputSummary(pendingKinds),
      lastReply: record.lastReply === null ? undefined : cleanText(record.lastReply, 320),
    });
    this.appendNotification(event);
  }

  emitFinish(record, outcome, at) {
    const event = this.makeEvent('session_finished', record, at, {
      outcome,
      summary: finishedSummary(outcome),
      lastReply: record.lastReply === null ? undefined : cleanText(record.lastReply, 320),
    });
    this.appendNotification(event);
  }

  appendNotification(event) {
    this.pendingNotifications.push(event);
    this.recentEvents.unshift(event);
    if (this.recentEvents.length > RECENT_EVENT_LIMIT) this.recentEvents.length = RECENT_EVENT_LIMIT;
  }

  makeEvent(kind, record, at, fields) {
    this.eventSequence += 1;
    const eventId = `ntf_${crypto.createHash('sha256')
      .update(`${record.sessionId}\0${kind}\0${at}\0${this.eventSequence}`)
      .digest('hex')
      .slice(0, 24)}`;
    return {
      eventId,
      kind,
      sessionId: record.sessionId,
      sessionTitle: record.displayTitle(),
      workspace: cleanText(record.workspace, 120),
      summary: fields.summary,
      createdAt: new Date(at).toISOString(),
      ...(fields.pendingKinds === undefined ? {} : { pendingKinds: fields.pendingKinds }),
      ...(fields.outcome === undefined ? {} : { outcome: fields.outcome }),
      ...(fields.lastReply === undefined ? {} : { lastReply: fields.lastReply }),
    };
  }

  tryFinish(record, at) {
    if (!record.pendingFinish) return;
    if (record.pendingKinds.length > 0) return;
    const end = record.lastTurnEnd;
    if (end === null) return;
    record.pendingFinish = false;
    if (end.outcome === null || end.outcome === 'aborted') {
      markFinish(end.outcome ?? null, record, at);
      record.updatedAt = at;
      return;
    }
    markFinish(end.outcome, record, at);
    record.updatedAt = at;
    this.emitFinish(record, end.outcome, at);
  }
}
