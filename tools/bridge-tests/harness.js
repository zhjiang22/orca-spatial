'use strict';
/*
 * Runs app/src/main/assets/orca-bridge.js in a fake Orca Web page: a fake window, native host
 * object and Orca runtime, and a manual clock that drives every timer the bridge sets.
 * Zero dependencies; the tests use Node's own test runner.
 */
const fs = require('node:fs');
const path = require('node:path');

const BRIDGE_PATH = path.resolve(__dirname, '../../app/src/main/assets/orca-bridge.js');
const SOURCE = fs.readFileSync(BRIDGE_PATH, 'utf8');

/** Page clock when the bridge loads (ms since epoch). */
const T0 = 1_800_000_000_000;

/** Lets every queued promise callback run. Page timers only move with page.advance(). */
function settle() {
  return new Promise((resolve) => setImmediate(resolve));
}

/**
 * Loads the bridge into a new fake page. [handlers] maps runtime methods to
 * `(params, page) => Promise<envelope>`; other methods answer with an error envelope.
 *
 * Options: `unpaired` (no window.api until the test adds page.runtime), `subframe`,
 * `document` and `MouseEvent` (for focusWorktree).
 *
 * Every runtime.subscribe call is kept in page.subscriptions, in order, as
 * `{ method, callback, unsubscribed, dropped }`: `unsubscribed` counts the calls to its handle's
 * unsubscribe(). A test may replace page.runtime.subscribe before the bridge starts.
 */
function createPage(handlers, options = {}) {
  const page = { now: T0, posts: [], calls: [], subscriptions: [] };
  const timers = new Map();
  let lastTimerId = 0;

  function addTimer(fn, ms, repeat) {
    const delay = Math.max(0, Number(ms) || 0);
    const id = ++lastTimerId;
    timers.set(id, { at: page.now + delay, fn, every: repeat ? Math.max(1, delay) : 0 });
    return id;
  }
  function removeTimer(id) {
    timers.delete(id);
  }

  page.runtime = {
    call(request) {
      const params = request.params || {};
      page.calls.push({ at: page.now, method: request.method, params: structuredClone(params) });
      const handler = handlers[request.method];
      return handler ? handler(params, page) : Promise.resolve({ ok: false, error: { code: 'method_not_found' } });
    },
    subscribe(request, callback) {
      const subscription = { method: request.method, callback, unsubscribed: 0, dropped: false };
      page.subscriptions.push(subscription);
      return Promise.resolve({ unsubscribe() { subscription.unsubscribed++; } });
    },
  };
  const win = options.unpaired ? {} : { api: options.api || { runtime: page.runtime } };
  if (options.location) win.location = options.location;
  win.top = options.subframe ? {} : win;
  win.OrcaSpatialHost = {
    postMessage(text) {
      page.posts.push({ at: page.now, text, msg: JSON.parse(text) });
    },
  };
  const run = new Function(
    'window', 'document', 'setTimeout', 'clearTimeout', 'setInterval', 'clearInterval', 'Date', 'MouseEvent',
    SOURCE,
  );
  run(
    win,
    options.document || { querySelector: () => null },
    (fn, ms) => addTimer(fn, ms, false),
    removeTimer,
    (fn, ms) => addTimer(fn, ms, true),
    removeTimer,
    { now: () => page.now },
    options.MouseEvent || function MouseEvent() {},
  );

  page.window = win;
  /** The bridge's page API (window.__orcaSpatial). */
  page.api = () => win.__orcaSpatial;

  /** Moves the page clock forward by [ms], running each timer as it comes due. */
  page.advance = async (ms) => {
    const end = page.now + ms;
    await settle();
    for (;;) {
      let next = null;
      for (const [id, timer] of timers) {
        if (timer.at <= end && (next === null || timer.at < next.timer.at)) next = { id, timer };
      }
      if (next === null) break;
      page.now = next.timer.at;
      if (next.timer.every) next.timer.at += next.timer.every;
      else timers.delete(next.id);
      next.timer.fn();
      await settle();
    }
    page.now = end;
    await settle();
  };

  /**
   * Delivers [response] once on every subscription the host still serves (not unsubscribed, not
   * dropped), as Orca's change events do.
   */
  page.emit = async (response = {}) => {
    page.subscriptions.filter((s) => !s.unsubscribed && !s.dropped).forEach((s) => s.callback(response));
    await settle();
  };

  /**
   * The connection under the subscriptions breaks. Like Orca Web 1.4.299, the page is not told:
   * they stay open as far as it knows, and never deliver again.
   */
  page.dropSubscriptions = () => {
    page.subscriptions.forEach((s) => { s.dropped = true; });
  };

  /** A reply that arrives [ms] later on the page clock. */
  page.later = (ms, value) => new Promise((resolve) => addTimer(() => resolve(value), ms, false));

  page.reads = () => page.calls.filter((c) => c.method === 'worktree.ps');
  page.callsTo = (method) => page.calls.filter((c) => c.method === method);
  /** Posted messages of one type ('snapshot', 'heartbeat', ...), parsed. */
  page.messages = (type) => page.posts.filter((p) => p.msg.type === 'orca-spatial/' + type).map((p) => p.msg);
  /** Raw text of posted messages of one type. */
  page.texts = (type) => page.posts.filter((p) => p.msg.type === 'orca-spatial/' + type).map((p) => p.text);
  /** Types of every posted message, in order. */
  page.kinds = () => page.posts.map((p) => p.msg.type.replace('orca-spatial/', ''));
  return page;
}

function ok(result) {
  return Promise.resolve({ ok: true, result });
}

function refuse(code, message) {
  return Promise.resolve({ ok: false, error: { code, message } });
}

/** An agent row as Orca's worktree.ps returns it. */
function agent(n, state, extra) {
  return Object.assign({
    paneKey: `tab-${n}:pane-${n}`,
    state,
    agentType: 'claude',
    displayName: `Agent ${n}`,
    updatedAt: T0 - 60_000,
    stateStartedAt: T0 - 60_000,
  }, extra);
}

/** A worktree row as Orca's worktree.ps returns it, including fields the headset does not read. */
function worktree(n, agents, extra) {
  return Object.assign({
    worktreeId: `wt-${n}`,
    repoId: 'repo-1',
    displayName: `feature-${n}`,
    branch: `feature/${n}`,
    status: 'active',
    unread: false,
    isArchived: false,
    agents: agents || [],
  }, extra);
}

/**
 * A fake Orca host. worktree.ps honours `limit` and `afterSnapshotId` like Orca's, and refuses a
 * reply of more than [maxRows] rows as `reply_too_large`; host.set(rows) changes the list. No
 * activity marks and no muted workspaces. Tests may replace any of host.handlers.
 */
function orcaHost(rows, { maxRows = Infinity } = {}) {
  const host = { rows, revision: 1, refused: 0 };
  host.set = (next) => {
    host.rows = next;
    host.revision++;
  };
  host.list = (params) => {
    const reply = host.rows.slice(0, params.limit);
    if (reply.length > maxRows) {
      host.refused++;
      return refuse('reply_too_large', 'reply exceeds the connection limit');
    }
    const snapshotId = `rev-${host.revision}-limit-${params.limit}`;
    if (params.afterSnapshotId === snapshotId) return ok({ snapshotId, unchanged: true });
    return ok({ snapshotId, totalCount: host.rows.length, truncated: reply.length < host.rows.length, worktrees: reply });
  };
  host.handlers = {
    'worktree.ps': (params) => host.list(params),
    'agentActivity.marks': () => ok({ epoch: 'e1', revision: 1, unchanged: true }),
    'ui.get': () => ok({ ui: { notificationsMutedByWorktree: {} } }),
  };
  return host;
}

module.exports = { T0, createPage, orcaHost, agent, worktree, ok, refuse, settle };
