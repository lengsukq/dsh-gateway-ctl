import { basename, join } from 'node:path';
import { mkdir, readFile, rename, writeFile } from 'node:fs/promises';
import { TaskActivityTracker } from './task-activity.js';

const POLL_INTERVAL_MS = 1_000;
const STATE_TIMEOUT_MS = 3_000;
const PUSH_RETRY_MS = 3_000;
const OUTBOX_MAX_EVENTS = 100;
const OUTBOX_TTL_MS = 60 * 60 * 1_000;
const TASK_HISTORY_LIMIT = 24;
const TASK_HISTORY_TTL_MS = 24 * 60 * 60 * 1_000;
const TASK_HISTORY_STATES = new Set(['completed', 'failed', 'stopped']);
const SAMPLE_ERROR_LOG_INTERVAL_MS = 60_000;
const TASK_HEARTBEAT_MS = 30_000;

function isTopLevelSession(session) {
  const origin = session?.header?.origin;
  return origin !== 'subagent' && origin !== 'side';
}

function readSessionMetadata(ctx, session) {
  let title = '';
  let cwd = '';
  try {
    title = ctx.sessionTitle?.get?.(session)?.title ?? '';
  } catch {
    /* title is optional display metadata */
  }
  try {
    cwd = ctx.workingDirectory?.get?.(session) ?? session?.header?.cwd ?? '';
  } catch {
    cwd = session?.header?.cwd ?? '';
  }
  return { title, workspace: cwd ? basename(cwd) : '' };
}

function eventStillFresh(event, now) {
  const created = Date.parse(event?.createdAt);
  return Number.isFinite(created) && now - created <= OUTBOX_TTL_MS;
}

/**
 * Observe the Host's live sessions and feed the task snapshot/notification
 * outbox. All DSH interaction is read-only; published data includes a short
 * visible reply preview and excludes prompts, reasoning, tool arguments and
 * tool output.
 */
export function createTaskMonitor(ctx, options = {}) {
  const {
    directory,
    publish,
    log = () => {},
    now = () => Date.now(),
    heartbeatMs = TASK_HEARTBEAT_MS,
  } = options;
  if (typeof directory !== 'string' || directory.length === 0) throw new TypeError('createTaskMonitor: directory is required');
  if (typeof publish !== 'function') throw new TypeError('createTaskMonitor: publish is required');

  const tracker = new TaskActivityTracker({ now });
  const outboxFile = join(directory, 'notify-outbox.json');
  const taskHistoryFile = join(directory, 'notify-tasks.json');
  let historicTasks = new Map();
  let taskHistoryWriteSequence = 0;
  let taskHistoryChain = Promise.resolve();
  let pendingEvents = [];
  let pendingEventsChanged = false;
  let lastTasksJson = null;
  let tasksDirty = true;
  let stopped = false;
  let started = false;
  let pollTimer = null;
  let polling = false;
  let flushInFlight = false;
  let retryAfter = 0;
  let previousLive = new Set();
  let persistChain = Promise.resolve();
  let writeSequence = 0;
  let sampleErrorAt = 0;
  let flushErrorAt = 0;
  let lastPublishedAt = 0;
  let offSessionEvent = null;
  let offAgentStatus = null;
  let offAgentCreated = null;

  function pruneTaskHistory() {
    const cutoff = now() - TASK_HISTORY_TTL_MS;
    for (const [sessionId, task] of historicTasks) {
      if (!(Date.parse(task.updatedAt) >= cutoff)) historicTasks.delete(sessionId);
    }
    if (historicTasks.size <= TASK_HISTORY_LIMIT) return;
    const newest = [...historicTasks.values()]
      .sort((left, right) => Date.parse(right.updatedAt) - Date.parse(left.updatedAt))
      .slice(0, TASK_HISTORY_LIMIT);
    historicTasks = new Map(newest.map((task) => [task.sessionId, task]));
  }

  function persistTaskHistory() {
    const payload = JSON.stringify({ version: 1, tasks: [...historicTasks.values()] });
    taskHistoryChain = taskHistoryChain.then(async () => {
      await mkdir(directory, { recursive: true });
      const temp = `${taskHistoryFile}.tmp-${process.pid}-${taskHistoryWriteSequence++}`;
      await writeFile(temp, payload, { mode: 0o600 });
      await rename(temp, taskHistoryFile);
    }).catch((error) => {
      log(`task monitor: could not write task history: ${String((error && error.message) || error)}`);
    });
    return taskHistoryChain;
  }

  async function loadTaskHistory() {
    try {
      const parsed = JSON.parse(await readFile(taskHistoryFile, 'utf8'));
      const tasks = Array.isArray(parsed) ? parsed : parsed?.tasks;
      if (!Array.isArray(tasks)) return;
      for (const task of tasks) {
        if (!task || typeof task.sessionId !== 'string' || !TASK_HISTORY_STATES.has(task.state)) continue;
        if (!Number.isFinite(Date.parse(task.updatedAt))) continue;
        historicTasks.set(task.sessionId, task);
      }
      pruneTaskHistory();
    } catch (error) {
      if (error && error.code !== 'ENOENT') {
        log(`task monitor: could not read task history: ${String((error && error.message) || error)}`);
      }
    }
  }

  function allTasks() {
    const priority = { needs_input: 0, running: 1, failed: 2, stopped: 3, completed: 4 };
    const current = tracker.tasks();
    const currentIds = new Set(current.map((task) => task.sessionId));
    const historical = [...historicTasks.values()].filter((task) => !currentIds.has(task.sessionId));
    return [...current, ...historical]
      .sort((left, right) => {
        const order = priority[left.state] - priority[right.state];
        if (order !== 0) return order;
        return (Date.parse(right.updatedAt) || 0) - (Date.parse(left.updatedAt) || 0);
      })
      .slice(0, 50);
  }

  function rememberFinishedTasks() {
    const before = JSON.stringify([...historicTasks.values()]);
    for (const task of tracker.tasks()) {
      if (!TASK_HISTORY_STATES.has(task.state)) continue;
      historicTasks.set(task.sessionId, task);
    }
    pruneTaskHistory();
    if (JSON.stringify([...historicTasks.values()]) !== before) void persistTaskHistory();
  }

  function logSampleFailure(error) {
    const at = now();
    if (at - sampleErrorAt < SAMPLE_ERROR_LOG_INTERVAL_MS) return;
    sampleErrorAt = at;
    log(`task monitor: could not read Session state: ${String((error && error.message) || error)}`);
  }

  function logFlushFailure(error) {
    const at = now();
    if (at - flushErrorAt < SAMPLE_ERROR_LOG_INTERVAL_MS) return;
    flushErrorAt = at;
    log(`task monitor: notification push failed: ${String((error && error.message) || error)}`);
  }

  function persistOutbox() {
    const payload = JSON.stringify({ version: 1, events: pendingEvents });
    persistChain = persistChain.then(async () => {
      await mkdir(directory, { recursive: true });
      const temp = `${outboxFile}.tmp-${process.pid}-${writeSequence++}`;
      await writeFile(temp, payload, { mode: 0o600 });
      await rename(temp, outboxFile);
    }).catch((error) => {
      log(`task monitor: could not write notification outbox: ${String((error && error.message) || error)}`);
    });
    return persistChain;
  }

  async function loadOutbox() {
    try {
      const parsed = JSON.parse(await readFile(outboxFile, 'utf8'));
      const events = Array.isArray(parsed) ? parsed : parsed?.events;
      if (!Array.isArray(events)) return;
      const nowMs = now();
      const fresh = events.filter((event) => event && typeof event.eventId === 'string' && eventStillFresh(event, nowMs));
      pendingEvents = fresh.slice(-OUTBOX_MAX_EVENTS);
      pendingEventsChanged = pendingEvents.length !== events.length;
    } catch (error) {
      if (error && error.code !== 'ENOENT') {
        log(`task monitor: could not read notification outbox: ${String(error.message || error)}`);
      }
    }
  }

  function prunePendingEvents() {
    const nowMs = now();
    const fresh = pendingEvents.filter((event) => eventStillFresh(event, nowMs));
    if (fresh.length !== pendingEvents.length) {
      pendingEvents = fresh;
      pendingEventsChanged = true;
    }
    if (pendingEvents.length > OUTBOX_MAX_EVENTS) {
      pendingEvents = pendingEvents.slice(-OUTBOX_MAX_EVENTS);
      pendingEventsChanged = true;
    }
  }

  function afterChange() {
    const incoming = tracker.takeNotifications();
    if (incoming.length > 0) {
      const seen = new Set(pendingEvents.map((event) => event.eventId));
      for (const event of incoming) {
        if (seen.has(event.eventId)) continue;
        seen.add(event.eventId);
        pendingEvents.push(event);
      }
      pendingEventsChanged = true;
    }
    prunePendingEvents();
    if (pendingEventsChanged) {
      pendingEventsChanged = false;
      void persistOutbox();
    }
    rememberFinishedTasks();
    const tasksJson = JSON.stringify(allTasks());
    if (tasksJson !== lastTasksJson) {
      lastTasksJson = tasksJson;
      tasksDirty = true;
    }
  }

  async function flush() {
    if (stopped || flushInFlight) return;
    if (!tasksDirty && pendingEvents.length === 0) return;
    if (now() < retryAfter) return;
    flushInFlight = true;
    const sent = pendingEvents.slice();
    const sentIds = new Set(sent.map((event) => event.eventId));
    const tasks = allTasks();
    const tasksJson = JSON.stringify(tasks);
    try {
      const result = await publish({ tasks, events: sent });
      if (stopped) return;
      if (!result || !result.ok) {
        throw new Error(`gateway respond ${result?.status ?? 'unknown'}`);
      }
      pendingEvents = pendingEvents.filter((event) => !sentIds.has(event.eventId));
      if (sent.length > 0) pendingEventsChanged = true;
      if (pendingEventsChanged) {
        pendingEventsChanged = false;
        void persistOutbox();
      }
      if (tasksJson === JSON.stringify(allTasks())) tasksDirty = false;
      lastPublishedAt = now();
      retryAfter = 0;
    } catch (error) {
      tasksDirty = true;
      retryAfter = now() + PUSH_RETRY_MS;
      logFlushFailure(error);
    } finally {
      flushInFlight = false;
    }
    if (!stopped && (tasksDirty || pendingEvents.length > 0) && now() >= retryAfter) {
      queueMicrotask(() => { void flush(); });
    }
  }

  async function sampleAgent(agent) {
    const session = agent?.session;
    if (stopped || !isTopLevelSession(session)) return;
    const sessionId = session.id;
    try {
      const state = await ctx.sessionController.state({ sessionId }, AbortSignal.timeout(STATE_TIMEOUT_MS));
      if (stopped) return;
      tracker.touchSession(sessionId, readSessionMetadata(ctx, session));
      tracker.observeState(sessionId, state, now());
      afterChange();
      void flush();
    } catch (error) {
      logSampleFailure(error);
    }
  }

  async function poll() {
    if (stopped || polling) return;
    polling = true;
    try {
      const agents = [...ctx.agents.list()].filter((agent) => isTopLevelSession(agent?.session));
      const live = new Set(agents.map((agent) => agent.session.id));
      for (const sessionId of previousLive) {
        if (!live.has(sessionId)) tracker.disposeSession(sessionId, now());
      }
      previousLive = live;
      for (const agent of agents) {
        tracker.touchSession(agent.session.id, readSessionMetadata(ctx, agent.session));
      }
      await Promise.all(agents.map((agent) => sampleAgent(agent)));
      afterChange();
      if (lastPublishedAt === 0 || now() - lastPublishedAt >= heartbeatMs) tasksDirty = true;
      void flush();
    } catch (error) {
      logSampleFailure(error);
    } finally {
      polling = false;
    }
  }

  function onSessionEvent(session, event) {
    if (stopped || !isTopLevelSession(session)) return;
    const sessionId = session?.id;
    if (typeof sessionId !== 'string' || sessionId.length === 0) return;
    tracker.touchSession(sessionId, readSessionMetadata(ctx, session));
    tracker.applySessionEvent(sessionId, event, now());
    afterChange();
    void flush();
  }

  function onAgentStatus(payload) {
    if (stopped) return;
    const agent = payload?.agent;
    const session = agent?.session;
    if (!isTopLevelSession(session)) return;
    tracker.touchSession(session.id, readSessionMetadata(ctx, session));
    tracker.applyAgentStatus(session.id, payload.status === 'running', now());
    afterChange();
    void flush();
    void sampleAgent(agent);
  }

  async function start() {
    if (started || stopped) return;
    started = true;
    await loadOutbox();
    await loadTaskHistory();
    if (stopped) return;
    offSessionEvent = ctx.on('session/event', onSessionEvent, { global: true });
    offAgentStatus = ctx.on('agent/status', onAgentStatus, { global: true });
    offAgentCreated = ctx.on('agent/created', (payload) => {
      if (!stopped && isTopLevelSession(payload?.agent?.session)) void sampleAgent(payload.agent);
    }, { global: true });
    afterChange();
    void poll();
    pollTimer = setInterval(() => { void poll(); }, POLL_INTERVAL_MS);
    pollTimer.unref?.();
  }

  function stop() {
    if (stopped) return;
    stopped = true;
    if (pollTimer !== null) clearInterval(pollTimer);
    pollTimer = null;
    offSessionEvent?.();
    offAgentStatus?.();
    offAgentCreated?.();
    offSessionEvent = offAgentStatus = offAgentCreated = null;
    if (pendingEventsChanged) void persistOutbox();
  }

  function snapshot() {
    return {
      ok: true,
      tasks: allTasks(),
      events: tracker.recent(),
      updatedAt: new Date(now()).toISOString(),
    };
  }

  function status() {
    return {
      started: pollTimer !== null,
      stopped,
      pendingEvents: pendingEvents.length,
      tasks: tracker.records.size,
      lastSampleErrorAt: sampleErrorAt || null,
    };
  }

  return { start, stop, snapshot, status, pollNow: poll, flushNow: flush };
}
