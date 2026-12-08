/*
 * Orca Spatial bridge — injected at document start into the paired Orca Web origin only
 * (WebViewCompat.addDocumentStartJavaScript with an exact-origin allowlist).
 *
 * It reads agent status through Orca Web's own preload contract (`window.api.runtime`), i.e. the
 * page's already-authenticated, end-to-end encrypted runtime connection. It never touches pairing
 * credentials, and it forwards only a compact status projection — no prompts, replies or terminal
 * output cross into the native shell.
 */
(function () {
  'use strict';
  if (window.top !== window || window.__orcaSpatial) return;

  var V = 1;
  var POLL_MS = 8000;
  var lastSnapshotId = null;
  var lastPayload = '';
  var inFlight = false;
  var debounce = null;
  var subscriptions = [];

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

  function str(value) {
    return typeof value === 'string' ? value : null;
  }

  function projectAgent(row) {
    var a = row.activity;
    var out = {
      paneKey: str(row.paneKey),
      parentPaneKey: str(row.parentPaneKey),
      state: str(row.state),
      workingMode: str(row.workingMode),
      interrupted: row.interrupted === true,
      agentType: str(row.agentType),
      displayName: str(row.displayName),
      taskTitle: str(row.taskTitle),
      conversationName: str(row.conversationName),
      updatedAt: typeof row.updatedAt === 'number' ? row.updatedAt : 0,
      // When the agent entered its current state: lets the headset say "waiting for 3 min".
      stateStartedAt: typeof row.stateStartedAt === 'number' ? row.stateStartedAt : 0
    };
    if (a && typeof a === 'object') {
      out.activity = a.listed === true
        ? {
            listed: true,
            status: str(a.status),
            unread: a.unread === true,
            sortAt: typeof a.sortAt === 'number' ? a.sortAt : 0,
            title: str(a.title),
            childOf: str(a.childOf)
          }
        : { listed: false };
    }
    return out;
  }

  function project(result) {
    var rows = Array.isArray(result && result.worktrees) ? result.worktrees : [];
    return rows.map(function (wt) {
      return {
        worktreeId: str(wt.worktreeId),
        repoId: str(wt.repoId),
        displayName: str(wt.displayName),
        branch: str(wt.branch),
        status: str(wt.status),
        unread: wt.unread === true,
        isArchived: wt.isArchived === true,
        agents: Array.isArray(wt.agents) ? wt.agents.map(projectAgent) : []
      };
    });
  }

  function refresh() {
    var runtime = runtimeApi();
    if (!runtime || inFlight) return;
    inFlight = true;
    // Snapshot-poller mode: the host answers `unchanged` cheaply and skips one-shot PR backfills.
    Promise.resolve(runtime.call({ method: 'worktree.ps', params: { limit: 200, afterSnapshotId: lastSnapshotId } }))
      .then(function (envelope) {
        if (!envelope || envelope.ok !== true) {
          var message = envelope && envelope.error && envelope.error.message;
          post({ type: 'orca-spatial/error', message: String(message || 'worktree.ps failed') });
          return;
        }
        var result = envelope.result || {};
        if (typeof result.snapshotId === 'string') lastSnapshotId = result.snapshotId;
        if (result.unchanged === true) return;
        var worktrees = project(result);
        var payload = JSON.stringify(worktrees);
        if (payload === lastPayload) return;
        lastPayload = payload;
        post({ type: 'orca-spatial/snapshot', publishedAt: Date.now(), worktrees: worktrees });
      })
      .catch(function (error) {
        post({ type: 'orca-spatial/error', message: String((error && error.message) || error) });
      })
      .then(function () { inFlight = false; });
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
    // Change signals (agentListChanged, worktreeRowsChanged, ...) and "needs you" notifications
    // both mean "re-read the catalog"; the snapshot id keeps unchanged reads cheap.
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
    }
  };
})();
