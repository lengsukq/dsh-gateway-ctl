import fs from 'node:fs';
import path from 'node:path';

const VERSION = 1;
const DEFAULT_MAX_EVENTS = 500;
const DEFAULT_MAX_AGE_MS = 7 * 24 * 60 * 60 * 1_000;
const ALLOWED_KINDS = new Set(['needs_input', 'session_finished']);
const ALLOWED_OUTCOMES = new Set(['completed', 'error', 'max_tokens', 'blocked', 'interrupted']);
const ALLOWED_PENDING = new Set(['approval', 'question', 'other']);

function trimmed(value, max) {
  return String(value ?? '').slice(0, max);
}

/** Keep the client-facing event small and independent of the Host's internal objects. */
export function normalizeNotificationEvent(input, nowMs) {
  if (input === null || typeof input !== 'object') return null;
  if (!ALLOWED_KINDS.has(input.kind)) return null;
  const eventId = trimmed(input.eventId, 128);
  const sessionId = trimmed(input.sessionId, 256);
  if (eventId.length === 0 || sessionId.length === 0) return null;
  const createdAtMs = Date.parse(input.createdAt);
  const createdAt = new Date(Number.isFinite(createdAtMs) ? createdAtMs : nowMs).toISOString();
  const event = {
    eventId,
    kind: input.kind,
    sessionId,
    sessionTitle: trimmed(input.sessionTitle, 200),
    workspace: trimmed(input.workspace, 200),
    summary: trimmed(input.summary, 500),
    createdAt,
  };
  const lastReply = trimmed(input.lastReply, 320);
  if (lastReply.length > 0) event.lastReply = lastReply;
  if (input.kind === 'needs_input') {
    const pending = Array.isArray(input.pendingKinds)
      ? [...new Set(input.pendingKinds.filter((kind) => ALLOWED_PENDING.has(kind)))].sort()
      : [];
    if (pending.length > 0) event.pendingKinds = pending;
  } else if (ALLOWED_OUTCOMES.has(input.outcome)) {
    event.outcome = input.outcome;
  }
  return event;
}

/**
 * Durable, bounded notification ring shared by the gateway's HTTP/SSE surface.
 * The sequence is assigned here (single writer) and survives gateway restarts
 * so a phone that was offline can resume with `after=<seq>`.
 */
export class NotificationStore {
  constructor({
    file,
    now = () => Date.now(),
    maxEvents = DEFAULT_MAX_EVENTS,
    maxAgeMs = DEFAULT_MAX_AGE_MS,
    logger = console,
  }) {
    this.file = file;
    this.now = now;
    this.maxEvents = maxEvents;
    this.maxAgeMs = maxAgeMs;
    this.logger = logger;
    this.seq = 0;
    this.events = [];
    this.load();
  }

  load() {
    let parsed;
    try {
      parsed = JSON.parse(fs.readFileSync(this.file, 'utf8'));
    } catch (error) {
      if (error && error.code !== 'ENOENT') {
        this.logger.warn('[gw-notify] could not read notifications.json; starting empty:', error.message);
        try {
          fs.renameSync(this.file, `${this.file}.corrupt-${Date.now()}`);
        } catch {
          /* best-effort quarantine */
        }
      }
      return;
    }
    if (!parsed || typeof parsed !== 'object' || !Array.isArray(parsed.events)) return;
    const loaded = [];
    for (const raw of parsed.events) {
      if (!raw || typeof raw !== 'object' || !Number.isSafeInteger(raw.seq) || raw.seq <= 0) continue;
      const normalized = normalizeNotificationEvent(raw, this.now());
      if (normalized === null) continue;
      loaded.push({ ...normalized, seq: raw.seq });
    }
    loaded.sort((left, right) => left.seq - right.seq);
    this.events = loaded;
    this.seq = Math.max(Number.isSafeInteger(parsed.seq) ? parsed.seq : 0, loaded.at(-1)?.seq ?? 0);
    this.prune();
  }

  prune() {
    const cutoff = this.now() - this.maxAgeMs;
    const next = this.events.filter((event) => Date.parse(event.createdAt) >= cutoff);
    if (next.length > this.maxEvents) next.splice(0, next.length - this.maxEvents);
    const changed = next.length !== this.events.length;
    if (changed) this.events = next;
    return changed;
  }

  persist() {
    fs.mkdirSync(path.dirname(this.file), { recursive: true });
    const temp = `${this.file}.tmp-${process.pid}-${Date.now()}`;
    fs.writeFileSync(temp, JSON.stringify({ version: VERSION, seq: this.seq, events: this.events }, null, 2) + '\n', { mode: 0o600 });
    fs.renameSync(temp, this.file);
    try { fs.chmodSync(this.file, 0o600); } catch { /* best effort */ }
  }

  /**
   * Append events from the Host plugin. The caller has already authenticated
   * as the loopback admin; duplicate eventIds are ignored so retries are safe.
   */
  publish(inputEvents) {
    const incoming = Array.isArray(inputEvents) ? inputEvents : [];
    const seen = new Set(this.events.map((event) => event.eventId));
    const added = [];
    let duplicateCount = 0;
    for (const raw of incoming) {
      const normalized = normalizeNotificationEvent(raw, this.now());
      if (normalized === null) continue;
      if (seen.has(normalized.eventId)) {
        duplicateCount += 1;
        continue;
      }
      seen.add(normalized.eventId);
      added.push({ ...normalized, seq: ++this.seq });
    }
    this.events.push(...added);
    this.prune();
    if (added.length > 0 || duplicateCount > 0) this.persist();
    return { added: added.length, duplicates: duplicateCount, latestSeq: this.seq, events: added };
  }

  latestSeq() {
    return this.seq;
  }

  recent(limit = 20) {
    return [...this.events].slice(-Math.max(0, limit)).reverse();
  }

  after(seq) {
    const after = Number.isSafeInteger(seq) && seq >= 0 ? seq : 0;
    const oldest = this.events[0]?.seq ?? null;
    const gap = after > this.seq || (oldest !== null
      ? after < oldest - 1
      : this.seq > 0 && after < this.seq);
    return {
      events: this.events.filter((event) => event.seq > after),
      latestSeq: this.seq,
      oldestSeq: oldest,
      gap,
    };
  }
}
