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
 *   add-host   The user submitted another host's pairing link inside Orca Web's UI; Orca Web
 *              only stores one active server and would overwrite the current one, so the bridge
 *              hands it off for Orca Spatial to open alongside existing hosts after confirmation.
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
  // Change signals (agentListChanged, activityMarksChanged, worktreeRowsChanged, ...) and "needs
  // you" notifications all mean "re-read"; the snapshot id keeps unchanged reads cheap.
  var SUBSCRIBE_METHODS = ['runtime.clientEvents.subscribe', 'notifications.subscribe'];
  // The subscriptions are replaced when they may have gone quiet (see watchSubscriptions), at most
  // this often: a false alarm costs at most one new pair of subscriptions a minute, and an attempt
  // against a host that is out of reach (Orca Web waits up to 30 s for the subscription's own
  // connection) has settled before the next one starts.
  var RESUBSCRIBE_MIN_MS = 60000;
  // worktree.ps pages at 200 rows and has no cursor; a host with more is asked for all of them,
  // up to this cap (a reply must also stay under the remote connection's size limit).
  var MIN_LIMIT = 200;
  var MAX_LIMIT = 2000;
  var MAX_COMMAND_KEYS = 50;
  var MAX_PAIRING_INPUT = 128 * 1024 + 1024;
  var MAX_HOST_NAME = 80;
  // Orca Web also accepts the standard Base64 alphabet. Missing either '+' or '/' here
  // lets a valid offer fall through to its single-server save.
  var BASE64_PATTERN = /^[A-Za-z0-9+/_-]+={0,2}$/;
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
  // Something asked for a read while one was in flight: it runs as soon as that one ends.
  var readAgain = false;
  // Number of the latest read; a reply that carries an older number belongs to an abandoned read.
  var readSeq = 0;
  var debounce = null;
  // Number of the current set of subscriptions, and the handles it has got so far. What an older
  // set still delivers is ignored; a handle that comes after its set was replaced is closed.
  var subscriptionSet = 0;
  var handles = [];
  var lastSubscribeAt = 0;
  // An error was reported and has cleared since: the subscriptions are replaced once they may be.
  var resubscribeOwed = false;
  // A subscription has delivered an event on this page. Until one does, quiet subscriptions can't
  // be told from a host that has none, and are never replaced.
  var eventsArrive = false;
  // An event arrived since the latest read started.
  var heard = false;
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
    if (!h) return false;
    message.v = V;
    try {
      h.postMessage(JSON.stringify(message));
      return true;
    } catch (e) { return false; } // page is unloading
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

  /** Reads the host's status. [byPoll]: started by the poll timer, not by an event or a command. */
  function refresh(byPoll) {
    if (inFlight) {
      // What asked for this read may have changed something the read in flight has already
      // missed: read again as soon as it ends. A poll adds nothing to a read in flight.
      if (!byPoll) readAgain = true;
      return;
    }
    if (!runtimeApi()) {
      fail('runtime_unavailable');
      return;
    }
    inFlight = true;
    // Whether an event came since the previous read started: it may announce what this read finds.
    var announced = heard;
    heard = false;
    var seq = ++readSeq;
    var current = function () { return seq === readSeq; };
    var watchdog = setTimeout(function () {
      if (!current()) return;
      readSeq++; // whatever this read still returns is dropped
      fail('stalled');
      readEnded();
    }, READ_TIMEOUT_MS);
    // Snapshot-poller mode: the host answers `unchanged` cheaply and skips one-shot PR backfills.
    var ps = call('worktree.ps', { limit: limit, afterSnapshotId: lastSnapshotId });
    Promise.all([ps, readMarks(), readMutes()])
      .then(function (replies) {
        if (current()) onReplies(replies[0], replies[1], replies[2], byPoll === true && !announced && !heard);
      }, function () {
        if (current()) fail('request_failed');
      })
      .catch(function () {
        if (current()) fail('bridge_error');
      })
      .then(function () {
        if (!current()) return;
        clearTimeout(watchdog);
        readEnded();
      });
  }

  function readEnded() {
    inFlight = false;
    if (!readAgain) return;
    readAgain = false;
    clearTimeout(debounce); // this read covers whatever was still waiting for one
    refresh(false);
  }

  /** [unannounced]: a poll read, with no event since the read before it started. */
  function onReplies(envelope, marksReply, uiReply, unannounced) {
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
    // The first good read after an error tells the headset the link is back.
    var recovered = reportedError !== null;
    reportedError = null;
    var worktrees = project(rows);
    var content = contentKey(worktrees, total, rows.length, truncated);
    var changed = content !== lastContent;
    // Neither the first list nor the read that ends an error is a change that polling found.
    var suspect = unannounced && changed && lastContent !== null && !recovered;
    if (changed) {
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
    } else {
      post({ type: 'orca-spatial/heartbeat' });
    }
    watchSubscriptions(recovered, suspect);
  }

  function scheduleRefresh() {
    clearTimeout(debounce);
    debounce = setTimeout(function () { refresh(false); }, 300);
  }

  /**
   * Orca Web drops a subscription without telling the page once the connection under it breaks (a
   * network drop, or a host that slept or hung for about 45 s), and never sets it up again: from
   * then on only polling would see changes. So the subscriptions are replaced, at most once per
   * RESUBSCRIBE_MIN_MS:
   * - after an error clears: at the first good read the interval allows;
   * - when a poll finds a change that no event announced, if the interval allows it then. Some
   *   changes come with no event (workspace mutes) and a poll may beat the event, so a find that
   *   comes too soon is dropped: quiet subscriptions soon cause another one.
   * Only on a page where events have arrived: a host without them is left to polling.
   */
  function watchSubscriptions(recovered, suspect) {
    if (!eventsArrive) return;
    if (recovered) resubscribeOwed = true;
    if ((resubscribeOwed || suspect) && Date.now() - lastSubscribeAt >= RESUBSCRIBE_MIN_MS) subscribeAll();
  }

  /** Unsubscribes the current set, if any, then subscribes anew: never both sets at once. */
  function subscribeAll() {
    var set = ++subscriptionSet;
    var old = handles;
    handles = [];
    old.forEach(unsubscribe);
    lastSubscribeAt = Date.now();
    resubscribeOwed = false;
    SUBSCRIBE_METHODS.forEach(function (method) { subscribe(method, set); });
  }

  function unsubscribe(handle) {
    try {
      if (handle && typeof handle.unsubscribe === 'function') handle.unsubscribe();
    } catch (e) { /* already closed */ }
  }

  /** A response that ends a subscription (the host refused or closed it) rather than an event. */
  function ends(response) {
    return !!response && typeof response === 'object' &&
      (response.ok === false || !!(response.result && response.result.type === 'end'));
  }

  function subscribe(method, set) {
    var runtime = runtimeApi();
    if (!runtime || typeof runtime.subscribe !== 'function') return;
    var onResponse = function (response) {
      if (set !== subscriptionSet) return;
      if (!ends(response)) {
        heard = true;
        eventsArrive = true;
      }
      scheduleRefresh();
    };
    var pending;
    try {
      pending = Promise.resolve(runtime.subscribe({ method: method, params: {} }, onResponse));
    } catch (e) {
      return; // older host: polling still covers status
    }
    pending.then(function (handle) {
      if (set !== subscriptionSet) unsubscribe(handle); // replaced while it was being set up
      else if (handle) handles.push(handle);
    }, function () { /* older host, or out of reach: polling still covers status */ });
  }

  function normalizeOrigin(urlStr) {
    if (typeof urlStr !== 'string' || !urlStr) return null;
    try {
      var u = new URL(urlStr);
      var proto = u.protocol.toLowerCase();
      if (proto === 'ws:') proto = 'http:';
      else if (proto === 'wss:') proto = 'https:';
      if (proto !== 'http:' && proto !== 'https:') return null;
      var host = u.hostname.toLowerCase();
      if (!host) return null;
      var port = u.port;
      if ((proto === 'http:' && port === '80') || (proto === 'https:' && port === '443')) port = '';
      return proto + '//' + host + (port ? ':' + port : '');
    } catch (e) {
      return null;
    }
  }

  function decodeOfferJson(code) {
    if (typeof code !== 'string') return null;
    var trimmed = code.trim();
    if (!BASE64_PATTERN.test(trimmed)) return null;
    try {
      var b64 = trimmed.replace(/-/g, '+').replace(/_/g, '/');
      var pad = (4 - (b64.length % 4)) % 4;
      for (var i = 0; i < pad; i++) b64 += '=';
      var bin = atob(b64);
      var text = bin;
      if (typeof TextDecoder === 'function') {
        var bytes = new Uint8Array(bin.length);
        for (var j = 0; j < bin.length; j++) bytes[j] = bin.charCodeAt(j);
        text = new TextDecoder().decode(bytes);
      }
      var obj = JSON.parse(text);
      return obj && typeof obj === 'object' ? obj : null;
    } catch (e) {
      return null;
    }
  }

  function extractPairingCodeFromUrl(urlStr) {
    try {
      var u = new URL(urlStr);
      var keys = ['pairing', 'pair', 'code', 'token'];
      for (var i = 0; i < keys.length; i++) {
        var q = u.searchParams.get(keys[i]);
        if (q && q.trim()) return q.trim();
      }
      var hash = (u.hash || '').replace(/^#/, '').trim();
      if (!hash) return null;
      if (/^orca:\/\//i.test(hash)) return hash;
      var hp = new URLSearchParams(hash);
      for (var j = 0; j < keys.length; j++) {
        var hv = hp.get(keys[j]);
        if (hv && hv.trim()) return hv.trim();
      }
      return null;
    } catch (e) {
      return null;
    }
  }

  /**
   * Check and forward the same offer, including when it was nested in a browser link.
   * Normalize to base64url so query decoding cannot turn '+' into a space on the next page.
   */
  function pairingOffer(raw, depth) {
    if (typeof raw !== 'string') return null;
    if ((depth || 0) > 2) return null;
    var trimmed = raw.trim();
    if (!trimmed || trimmed.length > MAX_PAIRING_INPUT) return null;
    var lower = trimmed.toLowerCase();
    var code = null;
    if (lower.indexOf('http://') === 0 || lower.indexOf('https://') === 0) {
      var nested = extractPairingCodeFromUrl(trimmed);
      return nested ? pairingOffer(nested, (depth || 0) + 1) : null;
    }
    var accessLink = lower.indexOf('orca://') === 0;
    if (accessLink) {
      try {
        var link = new URL(trimmed);
        if (link.hostname !== 'pair' || (link.pathname && link.pathname !== '/')) return null;
        code = new URLSearchParams(link.search.replace(/\+/g, '%2B')).get('code') || link.hash.slice(1);
      } catch (e) {
        return null;
      }
    } else {
      code = trimmed;
    }
    var offer = decodeOfferJson(code);
    if (!offer || offer.scope === 'mobile') return null;
    if (typeof offer.endpoint !== 'string' || !offer.endpoint.trim()) return null;
    var origin = normalizeOrigin(offer.endpoint.trim());
    if (!origin) return null;
    var canonical = code.trim().replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
    return { origin: origin, pairingCode: accessLink ? 'orca://pair?code=' + canonical : canonical };
  }

  function handoffMessage() {
    var lang = '';
    try {
      lang = ((document.documentElement && document.documentElement.lang) || (navigator && navigator.language) || '').toLowerCase();
    } catch (e) { /* ignore */ }
    if (lang.indexOf('zh') === 0) {
      return '已转交 Orca Spatial 作为独立远程主机添加，当前主机不会被覆盖。请在弹窗中确认。';
    }
    return 'Handed off to Orca Spatial to add as a separate remote host without replacing this one. Confirm in the dialog.';
  }

  function addHostMessage(args) {
    if (!args || typeof args.pairingCode !== 'string') return null;
    var loc = window.location;
    var currentOrigin = loc && normalizeOrigin(loc.origin);
    if (!currentOrigin) return null;
    var offer = pairingOffer(args.pairingCode, 0);
    if (!offer || offer.origin === currentOrigin) return null;
    var name = typeof args.name === 'string' ? args.name.trim().slice(0, MAX_HOST_NAME) : '';
    return {
      type: 'orca-spatial/add-host',
      pairingCode: offer.pairingCode,
      name: name || null
    };
  }

  function tryHandoffDifferentHost(args) {
    var message = addHostMessage(args);
    if (!message) return false;
    post(message);
    return true;
  }

  // In Settings, intercept the validated Add Server form before React starts saving. Calling
  // the API and pretending the save failed leaves an error and the offer in the old tab.
  // The API hooks below still cover other Orca versions and non-form callers.
  function onAddServerSubmit(event) {
    var form = event.target;
    if (event.defaultPrevented || !form || !form.querySelector) return;
    var access = form.querySelector('#runtime-server-access-link');
    if (!access || access.disabled) return;
    var submit = form.querySelector('button[type="submit"]');
    var name = form.querySelector('#runtime-server-name');
    if (!submit || submit.disabled || !name || !runtimeApi()) return;
    var message = addHostMessage({ pairingCode: access.value, name: name.value });
    if (!message) return;
    event.preventDefault();
    event.stopImmediatePropagation();
    if (!post(message)) return;
    var dialog = form.closest('[role="dialog"]');
    var close = dialog && dialog.querySelector('button[data-slot="dialog-close"]');
    if (close) close.click();
  }

  if (document.addEventListener) document.addEventListener('submit', onAddServerSubmit, true);

  // Track functions we already wrapped without reading/writing custom properties on Orca Web's
  // `window.api` Proxy: Orca Web's Proxy (`Wo`) returns a truthy stub Proxy (`Go`) for every
  // unknown property read, so checking e.g. `re.__orcaSpatialMultiHost` would always be truthy.
  var wrappedFns = typeof WeakSet === 'function' ? new WeakSet() : null;
  var lastWrappedVerify = null;
  var lastWrappedAdd = null;

  function isAlreadyWrapped(fn, last) {
    return fn === last || (wrappedFns !== null && wrappedFns.has(fn));
  }

  function markWrapped(fn) {
    if (wrappedFns !== null) wrappedFns.add(fn);
    return fn;
  }

  /**
   * Orca Web's browser preload keeps only a single activeEnvironment in localStorage, so using
   * its "Add remote host" dialog for a second host overwrites the first. Intercept cross-origin
   * pairing offers and hand them to Orca Spatial so each host opens in its own isolated WebView.
   *
   * Uses `in` checks rather than probing unknown properties so Orca Web's Proxy never synthesizes
   * stub functions, and re-applies whenever Orca Web re-assigns `window.api` on re-render.
   */
  function installMultiHostHook(api) {
    var targetApi = api || window.api;
    if (!targetApi || typeof targetApi !== 'object') return;
    if (!('runtimeEnvironments' in targetApi)) return;
    var re = targetApi.runtimeEnvironments;
    if (!re || typeof re !== 'object') return;
    try {
      if ('verifyAndAddFromPairingCode' in re) {
        var origVerify = re.verifyAndAddFromPairingCode;
        if (typeof origVerify === 'function' && !isAlreadyWrapped(origVerify, lastWrappedVerify)) {
          var wrappedVerify = markWrapped(function (args) {
            if (tryHandoffDifferentHost(args)) {
              return Promise.resolve({
                ok: false,
                kind: 'environment-save-failed',
                message: handoffMessage()
              });
            }
            return origVerify.apply(this, arguments);
          });
          lastWrappedVerify = wrappedVerify;
          re.verifyAndAddFromPairingCode = wrappedVerify;
        }
      }
      if ('addFromPairingCode' in re) {
        var origAdd = re.addFromPairingCode;
        if (typeof origAdd === 'function' && !isAlreadyWrapped(origAdd, lastWrappedAdd)) {
          var wrappedAdd = markWrapped(function (args) {
            if (tryHandoffDifferentHost(args)) {
              return Promise.reject(new Error(handoffMessage()));
            }
            return origAdd.apply(this, arguments);
          });
          lastWrappedAdd = wrappedAdd;
          re.addFromPairingCode = wrappedAdd;
        }
      }
    } catch (e) { /* read-only runtimeEnvironments: keep polling normally */ }
  }

  /**
   * Orca Web's root component re-assigns `window.api = Wo(eu(), [])` on re-render. Intercept
   * assignments from document-start so every fresh `window.api` gets the multi-host hook before
   * the page can call it.
   */
  function watchWindowApi() {
    try {
      var desc = Object.getOwnPropertyDescriptor(window, 'api');
      if (desc && desc.configurable === false) {
        installMultiHostHook(window.api);
        return;
      }
      var currentApi = window.api;
      if (currentApi) installMultiHostHook(currentApi);
      Object.defineProperty(window, 'api', {
        configurable: true,
        enumerable: true,
        get: function () { return currentApi; },
        set: function (next) {
          currentApi = next;
          installMultiHostHook(next);
        }
      });
    } catch (e) {
      installMultiHostHook(window.api);
    }
  }

  watchWindowApi();

  function start() {
    installMultiHostHook(window.api);
    post({ type: 'orca-spatial/hello' });
    subscribeAll();
    refresh(false);
    setInterval(function () {
      installMultiHostHook(window.api);
      refresh(true);
    }, POLL_MS);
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
  function activityCommand(method, params, receipt) {
    // Local transport metadata. Only pane keys go to agentActivity.clear. A late result cannot
    // reject a different clear, even if the same pane was cleared a second time after a timeout.
    function report(ok, code) {
      var result = { type: 'orca-spatial/command', method: method, ok: ok, code: code };
      if (Number.isSafeInteger(receipt) && receipt > 0) result.receipt = receipt;
      post(result);
    }
    return call(method, params).then(function (envelope) {
      var ok = !!(envelope && envelope.ok === true);
      report(ok, ok ? null : errorCode(envelope && envelope.error && envelope.error.code, null));
      scheduleRefresh();
      return ok;
    }).catch(function () {
      report(false, null);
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
    clearAgents: function (keys, receipt) {
      var k = paneKeys(keys);
      return k ? activityCommand('agentActivity.clear', { paneKeys: k }, receipt) : false;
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
