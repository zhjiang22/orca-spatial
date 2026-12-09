/*
 * Orca Spatial bridge — injected at document start into the paired Orca Web origin only
 * (WebViewCompat.addDocumentStartJavaScript with an exact-origin allowlist).
 *
 * It reads agent status through Orca Web's own preload contract (`window.api.runtime`), i.e. the
 * page's already-authenticated, end-to-end encrypted runtime connection. It never touches pairing
 * credentials, and it forwards only a compact status projection — no prompts, replies or terminal
 * output cross into the native shell. Commands from the headset carry pane keys only.
 *
 * Messages to the native shell (parsed by core/BridgeProtocol.kt):
 *   hello      Orca Web has a paired runtime.
 *   snapshot   A read found something new: the worktrees that have agents the headset can show,
 *              and how many rows the host holds (totalCount) and returned (returnedCount).
 *   heartbeat  A read found nothing new: the last snapshot is still current.
 *   error      A read failed or stalled: an error code, never the page's error text.
 *   command    How a clear / mark read from the headset went: never the pane keys.
 * Every successful read ends in a snapshot or a heartbeat, so the headset can tell current status
 * from a bridge that stopped reading.
 *
 * Behaviour tests: tools/bridge-tests (`node --test tools/bridge-tests/`).
 */
(function () {
  'use strict';
  if (window.top !== window || window.__orcaSpatial) return;

  var V = 1;
  var POLL_MS = 8000;
  // Orca has no change signal for notification mutes, so they are re-read now and then.
  var UI_POLL_MS = 30000;
  // A read still unanswered after this long is given up: reported as `stalled`, and its reply, if
  // it ever comes, is dropped. Without it one lost request would stop the polling for good (Orca
  // Web's own calls carry 15-60 s timeouts; runtime.call as used here carries none).
  var READ_TIMEOUT_MS = 20000;
  // worktree.ps pages at 200 rows and has no cursor; a host with more is asked for all of them,
  // up to this cap (a reply must also stay under the remote connection's size limit).
  var MIN_LIMIT = 200;
  var MAX_LIMIT = 2000;
  var MAX_COMMAND_KEYS = 50;
  // What an error code may look like; anything else is replaced by a generic code.
  var CODE_PATTERN = /^[A-Za-z0-9_.:-]{1,64}$/;

  var limit = MIN_LIMIT;
  // Highest limit still worth asking for: lowered for good when a reply comes back too large, so
  // a truncated reply can never send the bridge back up to a size the host already refused.
  var ceiling = MAX_LIMIT;
  var lastSnapshotId = null;
  // Last full worktree.ps result, reused while the host answers "unchanged".
  var lastResult = null;
  // What the last snapshot said (see contentKey); an equal read sends a heartbeat instead.
  var lastContent = null;
  // Code of the error last reported: the same error is not sent again until a read succeeds.
  var reportedError = null;
  var inFlight = false;
  // Number of the latest read; a reply that carries an older number belongs to an abandoned read.
  var readSeq = 0;
  var debounce = null;
  var subscriptions = [];
  // Activity marks (host clock) per pane key: when it was last read, and its clear cutoff.
  var marks = { read: Object.create(null), cleared: Object.create(null) };
  var marksEpoch = null;
  var marksRevision = null;
  var mutedWorktrees = Object.create(null);
  var lastUiRead = 0;

  function host() {
    // WebMessageListener object; exists only in frames of the allowed Orca origin.
    var h = window.OrcaSpatialHost;
    return h && typeof h.postMessage === 'function' ? h : null;
  }

  function post(message) {
    var h = host();
    if (!h) return;
    message.v = V;
    try { h.postMessage(JSON.stringify(message)); } catch (e) { /* page is unloading */ }
  }

  function runtimeApi() {
    var api = window.api;
    return api && api.runtime && typeof api.runtime.call === 'function' ? api.runtime : null;
  }

  function call(method, params) {
    var runtime = runtimeApi();
    if (!runtime) return Promise.reject(new Error('runtime unavailable'));
    try {
      return Promise.resolve(runtime.call({ method: method, params: params }));
    } catch (e) {
      return Promise.reject(e);
    }
  }

  function str(value) {
    return typeof value === 'string' ? value : null;
  }

  function num(value) {
    return typeof value === 'number' && isFinite(value) && value > 0 ? value : 0;
  }

  /** The host's error code when it looks like one (a short token), else [fallback]. */
  function errorCode(value, fallback) {
    return typeof value === 'string' && CODE_PATTERN.test(value) ? value : fallback;
  }

  function projectAgent(row) {
    var a = row.activity;
    var paneKey = str(row.paneKey);
    var out = {
      paneKey: paneKey,
      parentPaneKey: str(row.parentPaneKey),
      state: str(row.state),
      workingMode: str(row.workingMode),
      interrupted: row.interrupted === true,
      // How the main turn ended (success, failure, cancellation, ...): tells failed from done
      // when the host sends no Agents-list verdict.
      outcome: str(row.mainAgent && row.mainAgent.outcome),
      agentType: str(row.agentType),
      displayName: str(row.displayName),
      taskTitle: str(row.taskTitle),
      conversationName: str(row.conversationName),
      updatedAt: num(row.updatedAt),
      // When the agent entered its current state: lets the headset say "waiting for 3 min".
      stateStartedAt: num(row.stateStartedAt),
      // Read time and clear cutoff of this pane, so read/unread and "cleared" match the desktop.
      readAt: paneKey ? num(marks.read[paneKey]) : 0,
      clearedAt: paneKey ? num(marks.cleared[paneKey]) : 0
    };
    // Rows the verdict leaves off the list never get here (see listedAgent).
    if (a && typeof a === 'object') {
      out.activity = {
        listed: true,
        status: str(a.status),
        unread: a.unread === true,
        sortAt: num(a.sortAt),
        title: str(a.title),
        childOf: str(a.childOf),
        clearable: a.clearable === true
      };
    }
    return out;
  }

  /** An agent row the headset can show: it has a pane key, and a host verdict (if any) lists it. */
  function listedAgent(row) {
    if (!row || typeof row !== 'object' || str(row.paneKey) === null) return false;
    var a = row.activity;
    return !(a && typeof a === 'object' && a.listed !== true);
  }

  /**
   * The worktrees with agents the headset can show, and only the fields it reads. Archived
   * worktrees, unlisted agents and worktrees without agents stay in the page.
   */
  function project(rows) {
    var out = [];
    rows.forEach(function (wt) {
      if (!wt || typeof wt !== 'object' || wt.isArchived === true) return;
      var agents = Array.isArray(wt.agents) ? wt.agents.filter(listedAgent).map(projectAgent) : [];
      if (agents.length === 0) return;
      var id = str(wt.worktreeId);
      out.push({
        worktreeId: id,
        displayName: str(wt.displayName),
        branch: str(wt.branch),
        // The user muted this workspace's notifications in Orca.
        muted: id !== null && mutedWorktrees[id] === true,
        agents: agents
      });
    });
    return out;
  }

  /**
   * What a snapshot says, to tell a real change from a repeat. Leaves out `updatedAt`, which Orca
   * stamps on every status report (so it moves with each tool call), and `sortAt`, which moves
   * with it: both still travel with every snapshot, but neither alone causes one. The row counts
   * only matter to the headset when the list is truncated.
   */
  function contentKey(worktrees, total, returned, truncated) {
    return JSON.stringify(worktrees, function (key, value) {
      return key === 'updatedAt' || key === 'sortAt' ? undefined : value;
    }) + (truncated ? '|truncated|' + total + '|' + returned : '');
  }

  function applyMarkChanges(target, changes) {
    if (!changes || typeof changes !== 'object') return;
    Object.keys(changes).forEach(function (key) {
      var value = changes[key];
      if (value === null) delete target[key];
      else if (num(value) > 0) target[key] = value;
    });
  }

  function readMarks() {
    var params = {};
    if (marksEpoch !== null && marksRevision !== null) {
      params.epoch = marksEpoch;
      params.sinceRevision = marksRevision;
    }
    // An older host has no marks: statuses still work without them.
    return call('agentActivity.marks', params).catch(function () { return null; });
  }

  function applyMarks(envelope) {
    if (!envelope || envelope.ok !== true || !envelope.result) return;
    var r = envelope.result;
    if (typeof r.epoch === 'string') marksEpoch = r.epoch;
    if (typeof r.revision === 'number') marksRevision = r.revision;
    if (r.unchanged === true) return;
    if (r.reset === true) marks = { read: Object.create(null), cleared: Object.create(null) };
    applyMarkChanges(marks.read, r.marks && r.marks.acknowledgedAgentsByPaneKey);
    applyMarkChanges(marks.cleared, r.marks && r.marks.activityClearedAtByPaneKey);
  }

  function readMutes() {
    var now = Date.now();
    if (now - lastUiRead < UI_POLL_MS) return Promise.resolve(null);
    lastUiRead = now;
    // An older host has no workspace mutes: nothing is muted.
    return call('ui.get', {}).catch(function () { return null; });
  }

  function applyMutes(envelope) {
    if (!envelope || envelope.ok !== true || !envelope.result) return;
    var map = envelope.result.ui && envelope.result.ui.notificationsMutedByWorktree;
    var next = Object.create(null);
    if (map && typeof map === 'object') {
      Object.keys(map).forEach(function (id) { if (map[id] === true) next[id] = true; });
    }
    mutedWorktrees = next;
  }

  function fail(code) {
    if (code === reportedError) return;
    reportedError = code;
    post({ type: 'orca-spatial/error', code: code });
  }

  function refresh() {
    if (inFlight) return;
    if (!runtimeApi()) {
      fail('runtime_unavailable');
      return;
    }
    inFlight = true;
    var seq = ++readSeq;
    var current = function () { return seq === readSeq; };
    var watchdog = setTimeout(function () {
      if (!current()) return;
      readSeq++; // whatever this read still returns is dropped
      inFlight = false;
      fail('stalled');
    }, READ_TIMEOUT_MS);
    // Snapshot-poller mode: the host answers `unchanged` cheaply and skips one-shot PR backfills.
    var ps = call('worktree.ps', { limit: limit, afterSnapshotId: lastSnapshotId });
    Promise.all([ps, readMarks(), readMutes()])
      .then(function (replies) {
        if (current()) onReplies(replies[0], replies[1], replies[2]);
      }, function () {
        if (current()) fail('request_failed');
      })
      .catch(function () {
        if (current()) fail('bridge_error');
      })
      .then(function () {
        if (!current()) return;
        clearTimeout(watchdog);
        inFlight = false;
      });
  }

  function onReplies(envelope, marksReply, uiReply) {
    applyMarks(marksReply);
    applyMutes(uiReply);
    if (!envelope || envelope.ok !== true) {
      var error = (envelope && envelope.error) || {};
      if (error.code === 'reply_too_large' && limit > MIN_LIMIT) {
        // Too large for the connection: ask for half, and never for more than that again.
        ceiling = Math.max(MIN_LIMIT, Math.floor(limit / 2));
        limit = ceiling;
        lastSnapshotId = null;
        scheduleRefresh();
        return;
      }
      fail(errorCode(error.code, 'host_error'));
      return;
    }
    var result = envelope.result || {};
    if (typeof result.snapshotId === 'string') lastSnapshotId = result.snapshotId;
    if (result.unchanged !== true) lastResult = result;
    if (!lastResult) {
      // "Unchanged" since a list this bridge never got: ask for the whole list next time.
      lastSnapshotId = null;
      return;
    }
    var rows = Array.isArray(lastResult.worktrees) ? lastResult.worktrees : [];
    var total = typeof lastResult.totalCount === 'number' ? lastResult.totalCount : 0;
    var truncated = lastResult.truncated === true;
    var wanted = Math.min(total, ceiling);
    if (truncated && wanted > limit) {
      // The host holds more rows than we asked for: ask again for all of them (up to the ceiling)
      // before telling the headset anything. A partial list would become its baseline, and an
      // agent already waiting further down would then sound as news. A list cut short by the
      // ceiling (after a reply was too large) is final, and is sent.
      limit = wanted;
      lastSnapshotId = null;
      scheduleRefresh();
      return;
    }
    reportedError = null;
    var worktrees = project(rows);
    var content = contentKey(worktrees, total, rows.length, truncated);
    if (content === lastContent) {
      post({ type: 'orca-spatial/heartbeat' });
      return;
    }
    lastContent = content;
    post({
      type: 'orca-spatial/snapshot',
      publishedAt: Date.now(),
      worktrees: worktrees,
      // Rows the host holds and rows it returned (most are not sent: they have no agents). When
      // the list was truncated, the difference shows as "N workspaces not loaded".
      totalCount: total,
      returnedCount: rows.length,
      truncated: truncated
    });
  }

  function scheduleRefresh() {
    clearTimeout(debounce);
    debounce = setTimeout(refresh, 300);
  }

  function subscribe(method) {
    var runtime = runtimeApi();
    if (!runtime || typeof runtime.subscribe !== 'function') return;
    Promise.resolve(runtime.subscribe({ method: method, params: {} }, scheduleRefresh))
      .then(function (handle) { if (handle) subscriptions.push(handle); })
      .catch(function () { /* older host: polling still covers status */ });
  }

  function start() {
    post({ type: 'orca-spatial/hello' });
    // Change signals (agentListChanged, activityMarksChanged, worktreeRowsChanged, ...) and
    // "needs you" notifications all mean "re-read"; the snapshot id keeps unchanged reads cheap.
    subscribe('runtime.clientEvents.subscribe');
    subscribe('notifications.subscribe');
    refresh();
    setInterval(refresh, POLL_MS);
  }

  // window.api appears only after the user has paired this browser with an Orca runtime.
  var boot = setInterval(function () {
    if (host() && runtimeApi()) {
      clearInterval(boot);
      start();
    }
  }, 500);

  function cssEscape(value) {
    if (window.CSS && typeof window.CSS.escape === 'function') return window.CSS.escape(value);
    return String(value).replace(/["\\]/g, '\\$&');
  }

  function press(element) {
    var rect = element.getBoundingClientRect();
    var init = {
      bubbles: true, cancelable: true, view: window, button: 0,
      clientX: rect.left + Math.min(24, rect.width / 2), clientY: rect.top + rect.height / 2
    };
    ['pointerdown', 'mousedown', 'pointerup', 'mouseup'].forEach(function (type) {
      var Ctor = type.indexOf('pointer') === 0 && window.PointerEvent ? window.PointerEvent : MouseEvent;
      element.dispatchEvent(new Ctor(type, init));
    });
    element.click();
  }

  function paneKeys(value) {
    if (!Array.isArray(value)) return null;
    var keys = value.filter(function (k) { return typeof k === 'string' && k.length > 0 && k.length <= 512; });
    return keys.length > 0 && keys.length <= MAX_COMMAND_KEYS ? keys : null;
  }

  /** Runs one Activity command and reports only whether it worked (never the keys). */
  function activityCommand(method, params) {
    return call(method, params).then(function (envelope) {
      var ok = !!(envelope && envelope.ok === true);
      post({ type: 'orca-spatial/command', method: method, ok: ok, code: ok ? null : errorCode(envelope && envelope.error && envelope.error.code, null) });
      scheduleRefresh();
      return ok;
    }).catch(function () {
      post({ type: 'orca-spatial/command', method: method, ok: false, code: null });
      return false;
    });
  }

  window.__orcaSpatial = {
    version: V,
    refresh: scheduleRefresh,
    /** Selects a worktree in the sidebar; returns false when its row is not rendered. */
    focusWorktree: function (worktreeId) {
      if (typeof worktreeId !== 'string' || !worktreeId) return false;
      var selector = '[data-worktree-id="' + cssEscape(worktreeId) + '"]';
      var row = document.querySelector('[data-worktree-sidebar] ' + selector) || document.querySelector(selector);
      if (!row) return false;
      var surface = row.matches('[data-worktree-card-surface]') ? row : row.querySelector('[data-worktree-card-surface]');
      var target = surface || row;
      if (typeof target.scrollIntoView === 'function') target.scrollIntoView({ block: 'center' });
      press(target);
      return true;
    },
    /** Clears finished agents from Orca's Agents list, like its "Clear" action. */
    clearAgents: function (keys) {
      var k = paneKeys(keys);
      return k ? activityCommand('agentActivity.clear', { paneKeys: k }) : false;
    },
    /** Marks agents read in Orca (up to the turn the headset showed, when known). */
    markRead: function (keys, upToTimestamp) {
      var k = paneKeys(keys);
      if (!k) return false;
      var params = { paneKeys: k, read: true };
      if (num(upToTimestamp) > 0) params.upToTimestamp = upToTimestamp;
      return activityCommand('agentActivity.setRead', params);
    }
  };
})();
