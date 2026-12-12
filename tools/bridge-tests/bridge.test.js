'use strict';
// Behaviour of app/src/main/assets/orca-bridge.js, driven through a fake page (see harness.js).
// Run: node --test tools/bridge-tests/
const test = require('node:test');
const assert = require('node:assert/strict');
const { T0, createPage, orcaHost, agent, worktree, ok, refuse } = require('./harness.js');

const BOOT_MS = 500; // the bridge checks for a paired runtime every 500 ms
const POLL_MS = 8000;

function lastSnapshot(page) {
  return page.messages('snapshot').at(-1);
}

function agentsOf(snapshot) {
  return snapshot.worktrees.flatMap((w) => w.agents);
}

/** worktree.ps answers in order: each entry is a function of (params, page) or `true` (the host). */
function scripted(host, replies) {
  let n = 0;
  host.handlers['worktree.ps'] = (params, page) => {
    const reply = replies[n++];
    return typeof reply === 'function' ? reply(params, page) : host.list(params);
  };
}

test('installs in the main frame only', () => {
  const page = createPage(orcaHost([]).handlers, { subframe: true });
  assert.equal(page.api(), undefined);
});

test('says hello once Orca Web is paired, then sends the first snapshot', async () => {
  const host = orcaHost([worktree(1, [agent(1, 'working')])]);
  const page = createPage(host.handlers, { unpaired: true });
  await page.advance(5_000);
  assert.deepEqual(page.kinds(), [], 'nothing while the page has no runtime');
  page.window.api = { runtime: page.runtime };
  await page.advance(BOOT_MS);
  assert.deepEqual(page.kinds(), ['hello', 'snapshot']);
  const snapshot = lastSnapshot(page);
  assert.equal(snapshot.v, 1);
  assert.equal(snapshot.publishedAt, page.now);
  assert.equal(snapshot.totalCount, 1);
  assert.equal(snapshot.returnedCount, 1);
  assert.equal(snapshot.truncated, false);
  assert.deepEqual(snapshot.worktrees.map((w) => w.worktreeId), ['wt-1']);
});

test('B1: after an error, the next good read tells the headset the link is back', async () => {
  const host = orcaHost([worktree(1, [agent(1, 'working')])]);
  const failure = () => refuse('runtime_unavailable', 'Timed out waiting for the remote Orca runtime at ~/work/repo');
  scripted(host, [true, failure, failure]);
  const page = createPage(host.handlers);
  await page.advance(BOOT_MS);
  await page.advance(POLL_MS); // read 2 fails
  await page.advance(POLL_MS); // read 3 fails the same way: not reported twice
  assert.deepEqual(page.kinds(), ['hello', 'snapshot', 'error']);
  assert.deepEqual(page.messages('error')[0], { type: 'orca-spatial/error', code: 'runtime_unavailable', v: 1 });
  await page.advance(POLL_MS); // read 4 succeeds; nothing changed on the host
  assert.deepEqual(page.kinds().slice(3), ['heartbeat']);
  await page.advance(10 * 60_000);
  const after = page.kinds().slice(3);
  assert.ok(after.length >= 75, `every good read speaks up (${after.length} messages in 10 min)`);
  assert.ok(after.every((kind) => kind === 'heartbeat'));
});

test('errors carry a short code and never the page text', async () => {
  const host = orcaHost([worktree(1, [agent(1, 'working')])]);
  scripted(host, [
    true,
    () => Promise.reject(new Error('socket to 192.168.1.20 closed')), true,
    () => { throw new TypeError('runtime.call threw at once'); }, true,
    () => refuse('Request failed: ~/work/secret-repo', 'details'), true,
    () => Promise.resolve(undefined), true,
    () => refuse('unauthorized', 'Device token rejected'), true,
  ]);
  const page = createPage(host.handlers);
  await page.advance(BOOT_MS + 10 * POLL_MS);
  assert.deepEqual(page.messages('error').map((e) => e.code), ['request_failed', 'request_failed', 'host_error', 'host_error', 'unauthorized']);
  assert.equal(page.reads().length, 11, 'no read got stuck');
  for (const text of page.texts('error')) {
    assert.deepEqual(Object.keys(JSON.parse(text)).sort(), ['code', 'type', 'v']);
  }
  delete page.window.api; // the page lost its runtime
  await page.advance(POLL_MS);
  assert.equal(page.messages('error').at(-1).code, 'runtime_unavailable');
});

test('B2: a read that never settles is given up after 20 s, and polling goes on', async () => {
  const host = orcaHost([worktree(1, [agent(1, 'working')])]);
  scripted(host, [true, () => new Promise(() => {})]);
  const page = createPage(host.handlers);
  await page.advance(BOOT_MS);
  await page.advance(POLL_MS); // read 2 starts and never answers
  await page.advance(19_000);
  assert.deepEqual(page.kinds(), ['hello', 'snapshot'], 'still inside the timeout');
  await page.advance(1_000);
  assert.deepEqual(page.kinds(), ['hello', 'snapshot', 'error']);
  assert.equal(page.messages('error')[0].code, 'stalled');

  host.set([worktree(1, [agent(1, 'waiting')])]); // meanwhile the agent started waiting
  const readsBefore = page.reads().length;
  await page.advance(POLL_MS);
  assert.equal(agentsOf(lastSnapshot(page))[0].state, 'waiting', 'the headset hears about it');
  await page.advance(10 * 60_000);
  for (let i = 0; i < 5; i++) {
    await page.emit();
    await page.advance(1_000);
  }
  assert.ok(page.reads().length - readsBefore >= 75, `${page.reads().length - readsBefore} reads after the hang`);
});

test('B2: a late reply to an abandoned read is dropped', async () => {
  const host = orcaHost([worktree(1, [agent(1, 'working')])]);
  const asked = { snapshotId: 'stale-id', totalCount: 1, truncated: false, worktrees: [worktree(1, [agent(1, 'working')])] };
  // Read 2 answers only after 30 s, with the list as it was when it was asked.
  scripted(host, [true, (params, page) => page.later(30_000, { ok: true, result: asked })]);
  let marksCalls = 0;
  host.handlers['agentActivity.marks'] = (params, page) => {
    marksCalls++;
    if (marksCalls === 2) {
      return page.later(30_000, { ok: true, result: { epoch: 'e1', revision: 9, marks: { acknowledgedAgentsByPaneKey: { 'tab-1:pane-1': T0 } } } });
    }
    return ok({ epoch: 'e1', revision: 1, unchanged: true });
  };
  const page = createPage(host.handlers);
  await page.advance(BOOT_MS); // read 1 at 0.5 s
  await page.advance(POLL_MS); // read 2 at 8.5 s, answers at 38.5 s
  await page.advance(20_000); // given up at 28.5 s
  host.set([worktree(1, [agent(1, 'waiting')])]);
  await page.advance(4_000); // read 3 at 32.5 s
  assert.equal(agentsOf(lastSnapshot(page))[0].state, 'waiting');
  const posted = page.posts.length;
  await page.advance(6_000); // 38.5 s: read 2's reply comes in
  assert.equal(page.posts.length, posted, 'the late reply posts nothing');
  await page.advance(2_000); // read 4 at 40.5 s
  assert.equal(page.reads().at(-1).params.afterSnapshotId, 'rev-2-limit-200', 'the stale snapshot id is not taken up');
  assert.equal(page.callsTo('agentActivity.marks').at(-1).params.sinceRevision, 1, 'the late marks are not applied');
  assert.deepEqual(page.kinds().slice(-1), ['heartbeat']);
  assert.equal(agentsOf(lastSnapshot(page))[0].readAt, 0);
});

test('B3: a truncated first reply is not sent ahead of the full list', async () => {
  const rows = [];
  for (let i = 1; i <= 260; i++) {
    rows.push(worktree(i, i === 230 ? [agent(i, 'waiting')] : i <= 3 ? [agent(i, 'working')] : []));
  }
  const host = orcaHost(rows);
  const page = createPage(host.handlers);
  await page.advance(BOOT_MS + 2_000);
  assert.deepEqual(page.reads().map((r) => r.params.limit), [200, 260]);
  assert.deepEqual(page.kinds(), ['hello', 'snapshot'], 'nothing for the partial read, not even a heartbeat');
  const snapshot = lastSnapshot(page);
  assert.equal(snapshot.truncated, false);
  assert.equal(snapshot.totalCount, 260);
  assert.equal(snapshot.returnedCount, 260);
  assert.deepEqual(agentsOf(snapshot).map((a) => a.state).sort(), ['waiting', 'working', 'working', 'working']);
});

test('B3: after reply_too_large the halved list is final and the limit never climbs back', async () => {
  // Design doc section 7: 1000 worktrees on a host whose replies fit about 800 rows.
  const rows = [];
  for (let i = 1; i <= 1000; i++) rows.push(worktree(i, i % 50 === 0 ? [agent(i, 'working')] : []));
  const host = orcaHost(rows, { maxRows: 800 });
  const page = createPage(host.handlers);
  await page.advance(60_000);
  assert.deepEqual(page.reads().slice(0, 4).map((r) => r.params.limit), [200, 1000, 500, 500]);
  assert.equal(host.refused, 1);
  assert.ok(page.reads().length <= 11, `${page.reads().length} reads in the first minute`);
  const snapshots = page.messages('snapshot');
  assert.equal(snapshots.length, 1, 'only the final list is sent');
  assert.equal(snapshots[0].truncated, true, 'cut short by the ceiling, and final');
  assert.equal(snapshots[0].totalCount, 1000);
  assert.equal(snapshots[0].returnedCount, 500);
  assert.equal(snapshots[0].worktrees.length, 10);

  await page.advance(10 * 60_000);
  assert.equal(host.refused, 1, 'never asks again for a size the host refused');
  assert.ok(page.reads().slice(2).every((r) => r.params.limit === 500));
  assert.equal(page.messages('snapshot').length, 1);
  assert.equal(page.messages('error').length, 0);
});

test('B3: a host that grows past the limit is read again before anything is sent', async () => {
  const rows = [];
  for (let i = 1; i <= 200; i++) rows.push(worktree(i, i === 1 ? [agent(1, 'working')] : []));
  const host = orcaHost(rows);
  const page = createPage(host.handlers);
  await page.advance(BOOT_MS);
  host.set(rows.concat([worktree(201, [agent(201, 'waiting')])]));
  await page.advance(POLL_MS + 1_000);
  assert.deepEqual(page.reads().map((r) => r.params.limit), [200, 200, 201]);
  assert.deepEqual(page.kinds(), ['hello', 'snapshot', 'snapshot']);
  const snapshot = lastSnapshot(page);
  assert.equal(snapshot.truncated, false);
  assert.equal(snapshot.returnedCount, 201);
  assert.deepEqual(snapshot.worktrees.map((w) => w.worktreeId), ['wt-1', 'wt-201']);
});

test('B4: a read that finds nothing new sends a small heartbeat', async () => {
  const host = orcaHost([worktree(1, [agent(1, 'working')])]);
  const page = createPage(host.handlers);
  await page.advance(BOOT_MS + 3 * POLL_MS);
  assert.deepEqual(page.kinds(), ['hello', 'snapshot', 'heartbeat', 'heartbeat', 'heartbeat']);
  for (const text of page.texts('heartbeat')) {
    assert.deepEqual(JSON.parse(text), { type: 'orca-spatial/heartbeat', v: 1 });
    assert.ok(text.length < 64);
  }
  host.set([worktree(1, [agent(1, 'waiting')])]);
  await page.emit();
  await page.advance(300);
  assert.equal(page.kinds().at(-1), 'snapshot', 'a change is a snapshot again');
  await page.advance(POLL_MS);
  assert.equal(page.kinds().at(-1), 'heartbeat');
});

test('B4: worktrees without agents coming and going send no snapshot', async () => {
  const host = orcaHost([worktree(1, [agent(1, 'working')]), worktree(2)]);
  const page = createPage(host.handlers);
  await page.advance(BOOT_MS);
  host.set([worktree(1, [agent(1, 'working')]), worktree(2), worktree(3)]);
  await page.advance(POLL_MS);
  host.set([worktree(1, [agent(1, 'working')])]);
  await page.advance(POLL_MS);
  assert.deepEqual(page.kinds(), ['hello', 'snapshot', 'heartbeat', 'heartbeat']);
});

test('B5: updatedAt and sortAt moving alone cause no snapshot', async () => {
  let n = 0;
  let state = 'working';
  const handlers = {
    // Orca stamps updatedAt on every status report, so it moves with each tool call.
    'worktree.ps': () => {
      n++;
      const row = agent(1, state, { updatedAt: T0 + n, activity: { listed: true, status: state, sortAt: T0 + n, title: 'Fix rounding' } });
      return ok({ snapshotId: 's' + n, totalCount: 1, truncated: false, worktrees: [worktree(1, [row])] });
    },
    'agentActivity.marks': () => ok({ epoch: 'e1', revision: 1, unchanged: true }),
    'ui.get': () => ok({ ui: {} }),
  };
  const page = createPage(handlers);
  await page.advance(BOOT_MS);
  for (let i = 0; i < 20; i++) {
    await page.emit();
    await page.advance(350);
  }
  assert.equal(page.messages('snapshot').length, 1);
  assert.equal(page.messages('heartbeat').length, 20);
  state = 'waiting';
  await page.emit();
  await page.advance(350);
  assert.equal(page.messages('snapshot').length, 2, 'a real change is sent');
  const sent = agentsOf(lastSnapshot(page))[0];
  assert.equal(sent.state, 'waiting');
  assert.equal(sent.updatedAt, T0 + n, 'the snapshot carries the latest updatedAt');
  assert.equal(sent.activity.sortAt, T0 + n, 'and the latest sortAt');
});

test('B6: only worktrees with agents the headset can show travel, with only the fields it reads', async () => {
  const rows = [];
  for (let i = 1; i <= 1000; i++) rows.push(worktree(i, i % 50 === 0 ? [agent(i, 'working')] : []));
  // Never shown on the headset: an unlisted agent, a row without a pane key, an archived worktree.
  rows[0] = worktree(1, [agent(1, 'waiting', { activity: { listed: false, title: 'Hidden' } }), { state: 'working' }]);
  rows[1] = worktree(2, [agent(2, 'waiting')], { isArchived: true });
  rows[49].agents[0].activity = { listed: true, status: 'working', unread: false, sortAt: T0, title: 'Listed', childOf: null, clearable: false };
  const host = orcaHost(rows);
  host.handlers['ui.get'] = () => ok({ ui: { notificationsMutedByWorktree: { 'wt-100': true, 'wt-1': true, 'wt-150': false } } });
  const page = createPage(host.handlers);
  await page.advance(BOOT_MS + 2_000);
  const snapshot = lastSnapshot(page);
  assert.equal(snapshot.totalCount, 1000);
  assert.equal(snapshot.returnedCount, 1000, 'the host returned every row; only 20 have agents');
  assert.equal(snapshot.worktrees.length, 20);
  for (const wt of snapshot.worktrees) {
    assert.deepEqual(Object.keys(wt).sort(), ['agents', 'branch', 'displayName', 'muted', 'worktreeId']);
  }
  assert.deepEqual(snapshot.worktrees.filter((w) => w.muted).map((w) => w.worktreeId), ['wt-100']);
  const [verdictRow, plainRow] = [snapshot.worktrees[0].agents[0], snapshot.worktrees[1].agents[0]];
  assert.deepEqual(verdictRow.activity, { listed: true, status: 'working', unread: false, sortAt: T0, title: 'Listed', childOf: null, clearable: false });
  assert.equal(plainRow.activity, undefined);
  const size = page.texts('snapshot').at(-1).length;
  assert.ok(size < 10_000, `${size} chars for 1000 worktrees and 20 agents`);
});

test('read and clear marks reach the agents and are read incrementally', async () => {
  const host = orcaHost([worktree(1, [agent(1, 'done'), agent(2, 'done')])]);
  let marksCalls = 0;
  host.handlers['agentActivity.marks'] = () => {
    marksCalls++;
    if (marksCalls === 1) {
      return ok({ epoch: 'e1', revision: 3, marks: {
        acknowledgedAgentsByPaneKey: { 'tab-1:pane-1': T0 - 10 },
        activityClearedAtByPaneKey: { 'tab-2:pane-2': T0 - 5 },
      } });
    }
    if (marksCalls === 2) return ok({ epoch: 'e1', revision: 4, marks: { acknowledgedAgentsByPaneKey: { 'tab-1:pane-1': null } } });
    return ok({ epoch: 'e1', revision: 4, unchanged: true });
  };
  const page = createPage(host.handlers);
  await page.advance(BOOT_MS);
  let [first, second] = agentsOf(lastSnapshot(page));
  assert.equal(first.readAt, T0 - 10);
  assert.equal(second.clearedAt, T0 - 5);
  assert.deepEqual(page.callsTo('agentActivity.marks')[0].params, {});
  await page.advance(POLL_MS);
  assert.deepEqual(page.callsTo('agentActivity.marks')[1].params, { epoch: 'e1', sinceRevision: 3 });
  [first] = agentsOf(lastSnapshot(page));
  assert.equal(first.readAt, 0, 'a removed mark is gone');
});

test('workspace mutes are read at most every 30 s', async () => {
  const host = orcaHost([worktree(1, [agent(1, 'working')])]);
  const page = createPage(host.handlers);
  await page.advance(BOOT_MS + 60_000);
  assert.deepEqual(page.callsTo('ui.get').map((c) => c.at - T0), [500, 32_500]);
});

test('clearAgents and markRead check their keys and report the outcome without them', async () => {
  const host = orcaHost([worktree(1, [agent(1, 'done')])]);
  const sent = [];
  const replies = [
    () => ok({}),
    () => refuse('agent_activity_not_clearable', 'Agent tab-1:pane-1 is still running'),
    () => refuse('not a code: tab-1:pane-1'),
    () => Promise.reject(new Error('socket closed')),
  ];
  for (const method of ['agentActivity.clear', 'agentActivity.setRead']) {
    host.handlers[method] = (params) => {
      sent.push({ method, params });
      return replies[sent.length - 1]();
    };
  }
  const page = createPage(host.handlers);
  await page.advance(BOOT_MS);
  const api = page.api();

  // Refused before anything reaches Orca: not a list, nothing usable in it, or too many keys.
  assert.equal(api.clearAgents('tab-1:pane-1'), false);
  assert.equal(api.clearAgents([]), false);
  assert.equal(api.clearAgents([42, '', 'k'.repeat(513)]), false);
  assert.equal(api.clearAgents(Array.from({ length: 51 }, (_, i) => `tab-${i}:pane-${i}`)), false);
  assert.equal(api.markRead(undefined, T0), false);
  assert.equal(sent.length, 0);

  const readsBefore = page.reads().length;
  assert.equal(await api.clearAgents(['tab-1:pane-1', 7, 'tab-2:pane-2']), true);
  assert.equal(await api.clearAgents(['tab-1:pane-1']), false);
  assert.equal(await api.markRead(['tab-1:pane-1'], T0 - 1), false);
  assert.equal(await api.markRead(['tab-1:pane-1'], 0), false);
  assert.deepEqual(sent.map((s) => s.params), [
    { paneKeys: ['tab-1:pane-1', 'tab-2:pane-2'] },
    { paneKeys: ['tab-1:pane-1'] },
    { paneKeys: ['tab-1:pane-1'], read: true, upToTimestamp: T0 - 1 },
    { paneKeys: ['tab-1:pane-1'], read: true },
  ]);
  assert.deepEqual(page.messages('command').map(({ method, ok: done, code }) => [method, done, code]), [
    ['agentActivity.clear', true, null],
    ['agentActivity.clear', false, 'agent_activity_not_clearable'],
    ['agentActivity.setRead', false, null],
    ['agentActivity.setRead', false, null],
  ]);
  for (const text of page.texts('command')) {
    assert.ok(!text.includes('tab-'), `no pane key in ${text}`);
    assert.deepEqual(Object.keys(JSON.parse(text)).sort(), ['code', 'method', 'ok', 'type', 'v']);
  }
  await page.advance(300);
  assert.ok(page.reads().length > readsBefore, 'a command is followed by a re-read');
});

test('concurrent clears carry only local receipts back, even when replies arrive out of order', async () => {
  const host = orcaHost([]);
  const responses = [];
  host.handlers['agentActivity.clear'] = () => new Promise((resolve) => responses.push(resolve));
  const page = createPage(host.handlers);
  await page.advance(BOOT_MS);
  const first = page.api().clearAgents(['test-one'], 7);
  const second = page.api().clearAgents(['test-two'], 8);
  responses[1]({ ok: true, result: {} });
  await second;
  responses[0]({ ok: false, error: { code: 'denied' } });
  await first;
  assert.deepEqual(page.callsTo('agentActivity.clear').map(c => c.params),
    [{ paneKeys: ['test-one'] }, { paneKeys: ['test-two'] }]);
  assert.deepEqual(page.messages('command').map(m => [m.receipt, m.ok]), [[8, true], [7, false]]);
  assert.ok(page.texts('command').every(t => !t.includes('test-')));
});

test('focusWorktree keeps its contract: true once the row is pressed, false otherwise', async () => {
  const events = [];
  const card = {
    getBoundingClientRect: () => ({ left: 10, top: 20, width: 100, height: 40 }),
    matches: (selector) => selector === '[data-worktree-card-surface]',
    querySelector: () => null,
    scrollIntoView: () => events.push('scroll'),
    dispatchEvent: (event) => events.push(event.type),
    click: () => events.push('click'),
  };
  const queries = [];
  const document = {
    querySelector(selector) {
      queries.push(selector);
      return selector.includes('"wt-1"') ? card : null;
    },
  };
  function MouseEvent(type) {
    this.type = type;
  }
  const page = createPage(orcaHost([]).handlers, { document, MouseEvent });
  const api = page.api();
  assert.equal(api.focusWorktree(''), false);
  assert.equal(api.focusWorktree(42), false);
  assert.equal(api.focusWorktree('wt-9'), false, 'its row is not rendered');
  assert.deepEqual(events, []);
  assert.equal(api.focusWorktree('wt-1'), true);
  assert.deepEqual(events, ['scroll', 'pointerdown', 'mousedown', 'pointerup', 'mouseup', 'click']);
  assert.equal(queries[0], '[data-worktree-sidebar] [data-worktree-id="wt-9"]');
});

// Change subscriptions. Orca Web drops one without telling the page once the connection under it
// breaks, so the bridge replaces them when they may have gone quiet (see watchSubscriptions).

const RESUBSCRIBE_MS = 60_000; // at most one new pair of subscriptions a minute
const METHODS = ['runtime.clientEvents.subscribe', 'notifications.subscribe'];

/** worktree.ps hangs or fails while `link.mode` says so ('hang' | 'fail'), and answers otherwise. */
function flaky(host) {
  const link = { mode: 'ok' };
  const list = host.handlers['worktree.ps'];
  host.handlers['worktree.ps'] = (params, page) => {
    if (link.mode === 'hang') return new Promise(() => {});
    if (link.mode === 'fail') return Promise.reject(new Error('Remote Orca runtime connection interrupted.'));
    return list(params, page);
  };
  return link;
}

function readTimes(page) {
  return page.reads().map((r) => r.at - T0);
}

test('H1: once an error clears, the subscriptions are replaced, and only the new ones drive reads', async () => {
  const host = orcaHost([worktree(1, [agent(1, 'working')])]);
  const link = flaky(host);
  const page = createPage(host.handlers);
  const openAtSubscribe = [];
  const subscribe = page.runtime.subscribe;
  page.runtime.subscribe = (request, callback) => {
    openAtSubscribe.push(page.subscriptions.filter((s) => !s.unsubscribed).length);
    return subscribe(request, callback);
  };
  await page.advance(BOOT_MS);
  await page.emit(); // events arrive (Orca's first one on every subscription is `ready`)
  await page.advance(RESUBSCRIBE_MS); // 60.5 s

  // The host hangs for 45 s: the read at 64.5 s is given up at 84.5 s, then Orca Web drops the
  // connections under the bridge's reads and subscriptions.
  link.mode = 'hang';
  await page.advance(24_500); // 85 s
  link.mode = 'fail';
  page.dropSubscriptions();
  await page.advance(POLL_MS); // the read at 88.5 s fails
  assert.deepEqual(page.messages('error').map((e) => e.code), ['stalled', 'request_failed']);
  assert.equal(page.subscriptions.length, 2);

  link.mode = 'ok';
  await page.advance(POLL_MS); // the read at 96.5 s succeeds
  assert.equal(page.kinds().at(-1), 'heartbeat', 'the link is back');
  assert.deepEqual(page.subscriptions.map((s) => [s.method, s.unsubscribed]), [
    [METHODS[0], 1], [METHODS[1], 1], [METHODS[0], 0], [METHODS[1], 0],
  ]);
  assert.deepEqual(openAtSubscribe, [0, 1, 0, 1], 'the old pair is gone before the new pair is asked for');

  host.set([worktree(1, [agent(1, 'waiting')])]);
  const at = page.now;
  await page.emit();
  await page.advance(300);
  assert.equal(agentsOf(lastSnapshot(page))[0].state, 'waiting');
  assert.equal(lastSnapshot(page).publishedAt, at + 300, 'event-driven again');

  // An old subscription that still delivers (say its unsubscribe never reached the host) is ignored.
  const reads = page.reads().length;
  page.subscriptions[0].callback({});
  page.subscriptions[1].callback({});
  await page.advance(1_000);
  assert.equal(page.reads().length, reads);
});

test('H1: an error that clears within a minute of subscribing replaces them once the minute is up', async () => {
  const host = orcaHost([worktree(1, [agent(1, 'working')])]);
  const link = flaky(host);
  const page = createPage(host.handlers);
  await page.advance(BOOT_MS);
  await page.emit();
  link.mode = 'fail';
  await page.advance(POLL_MS); // the read at 8.5 s fails
  link.mode = 'ok';
  const counts = [];
  for (let i = 0; i < 7; i++) {
    await page.advance(POLL_MS); // reads at 16.5 s (the link is back), 24.5 s, ..., 64.5 s
    counts.push(page.subscriptions.length);
  }
  assert.deepEqual(counts, [2, 2, 2, 2, 2, 2, 4]);
  await page.advance(10 * 60_000);
  assert.equal(page.subscriptions.length, 4, 'replaced once');
});

test('H1: a handle whose unsubscribe throws, or that has none, does not stand in the way', async () => {
  const host = orcaHost([worktree(1, [agent(1, 'working')])]);
  const link = flaky(host);
  const page = createPage(host.handlers);
  const odd = [{ unsubscribe() { throw new Error('Remote Orca runtime connection closed.'); } }, {}];
  const subscribe = page.runtime.subscribe;
  page.runtime.subscribe = (request, callback) => {
    const handle = subscribe(request, callback);
    return odd.length > 0 ? Promise.resolve(odd.shift()) : handle;
  };
  await page.advance(BOOT_MS);
  await page.emit();
  await page.advance(RESUBSCRIBE_MS);
  link.mode = 'fail';
  await page.advance(POLL_MS); // the read at 64.5 s fails
  link.mode = 'ok';
  await page.advance(POLL_MS); // the read at 72.5 s succeeds
  assert.equal(page.kinds().at(-1), 'heartbeat');
  assert.equal(page.subscriptions.length, 4);
  assert.equal(page.messages('error').length, 1);

  const reads = page.reads().length;
  page.subscriptions[0].callback({}); // still delivering: nothing could unsubscribe it
  page.subscriptions[1].callback({});
  await page.advance(1_000);
  assert.equal(page.reads().length, reads, 'the old pair is not heard');
  await page.emit();
  await page.advance(300);
  assert.equal(page.reads().length, reads + 1, 'the new pair is');
});

test('a subscription set up only after it was replaced is unsubscribed at once and never heard', async () => {
  const host = orcaHost([worktree(1, [agent(1, 'working')])]);
  const link = flaky(host);
  const page = createPage(host.handlers);
  let slow = false;
  const subscribe = page.runtime.subscribe;
  page.runtime.subscribe = (request, callback) => {
    const handle = subscribe(request, callback);
    // Orca Web answers once the subscription's own connection is up: here, 100 s later.
    return slow ? page.later(100_000, handle) : handle;
  };
  await page.advance(BOOT_MS);
  await page.emit();
  await page.advance(RESUBSCRIBE_MS);
  link.mode = 'fail';
  await page.advance(POLL_MS); // the read at 64.5 s fails
  link.mode = 'ok';
  slow = true;
  await page.advance(POLL_MS); // the read at 72.5 s succeeds: a second pair, set up slowly
  slow = false;
  assert.equal(page.subscriptions.length, 4);
  await page.advance(56_000);
  host.set([worktree(1, [agent(1, 'waiting')])]);
  await page.advance(POLL_MS); // the poll at 136.5 s finds a change no event announced: a third pair
  assert.deepEqual(page.subscriptions.map((s) => s.unsubscribed), [1, 1, 0, 0, 0, 0]);
  await page.advance(40_000); // the second pair's handles come at 172.5 s
  assert.deepEqual(page.subscriptions.map((s) => s.unsubscribed), [1, 1, 1, 1, 0, 0]);

  const reads = page.reads().length;
  page.subscriptions[2].callback({});
  page.subscriptions[3].callback({});
  await page.advance(1_000);
  assert.equal(page.reads().length, reads, 'nothing the second pair delivers counts');
  await page.emit();
  await page.advance(300);
  assert.equal(page.reads().length, reads + 1, 'the third pair drives reads');
});

test('H2: subscriptions that go quiet without an error are replaced once a poll finds a change no event announced', async () => {
  const host = orcaHost([worktree(1, [agent(1, 'working')])]);
  const page = createPage(host.handlers);
  await page.advance(BOOT_MS);
  await page.emit();
  await page.advance(RESUBSCRIBE_MS); // 60.5 s
  page.dropSubscriptions(); // a network drop while no read was in flight: the bridge sees no error
  host.set([worktree(1, [agent(1, 'waiting')])]);
  await page.emit(); // the event goes nowhere
  await page.advance(POLL_MS);
  assert.equal(agentsOf(lastSnapshot(page))[0].state, 'waiting');
  assert.equal(lastSnapshot(page).publishedAt, T0 + 64_500, 'found by the poll');
  assert.deepEqual(page.subscriptions.map((s) => s.unsubscribed), [1, 1, 0, 0]);
  assert.equal(page.messages('error').length, 0);

  host.set([worktree(1, [agent(1, 'done')])]);
  const at = page.now;
  await page.emit();
  await page.advance(300);
  assert.equal(agentsOf(lastSnapshot(page))[0].state, 'done');
  assert.equal(lastSnapshot(page).publishedAt, at + 300, 'event-driven again');
});

test('H2: changes no event announces replace the subscriptions at most once a minute', async () => {
  const host = orcaHost([worktree(1, [agent(1, 'working')])]);
  const page = createPage(host.handlers);
  await page.advance(BOOT_MS);
  await page.emit();
  await page.advance(RESUBSCRIBE_MS); // 60.5 s
  // The subscriptions work, but these changes come with no event (as a workspace mute does), or
  // the poll beats the event: the bridge can't tell them from quiet subscriptions.
  const counts = [];
  for (let i = 1; i <= 9; i++) {
    host.set([worktree(1, [agent(1, 'working', { taskTitle: `Task ${i}` })])]);
    await page.advance(POLL_MS); // polls at 64.5 s, 72.5 s, ..., 128.5 s
    counts.push(page.subscriptions.length);
  }
  assert.deepEqual(counts, [4, 4, 4, 4, 4, 4, 4, 4, 6]);
  assert.equal(page.messages('snapshot').length, 1 + 9, 'every change reached the headset');
});

test('H2: the first list the bridge gets is not a change polling found', async () => {
  // Until a minute in, the host answers "unchanged" since a list this bridge never got.
  const host = orcaHost([worktree(1, [agent(1, 'working')])]);
  const list = host.handlers['worktree.ps'];
  host.handlers['worktree.ps'] = (params, page) =>
    page.now < T0 + 64_000 ? ok({ snapshotId: 'never-sent', unchanged: true }) : list(params, page);
  const page = createPage(host.handlers);
  await page.advance(BOOT_MS);
  await page.emit();
  await page.advance(RESUBSCRIBE_MS + POLL_MS); // the poll at 64.5 s brings the first list
  assert.equal(page.messages('snapshot').length, 1);
  assert.equal(page.subscriptions.length, 2, 'no new subscriptions for it');
});

for (const [kind, subscribe] of [
  ['has no runtime.subscribe', null],
  ['throws from runtime.subscribe', () => { throw new Error('runtime.subscribe is not supported'); }],
  ['rejects every subscription', () => Promise.reject(new Error('Unknown method'))],
  ['refuses every subscription', (request, callback) => {
    callback({ ok: false, error: { code: 'method_not_found', message: 'Unknown method' } });
    return Promise.resolve({ unsubscribe() {} });
  }],
]) {
  test(`a host that ${kind} is polled, with no errors and no retries`, async () => {
    const host = orcaHost([worktree(1, [agent(1, 'working')])]);
    const link = flaky(host);
    const page = createPage(host.handlers);
    let tries = 0;
    if (subscribe) {
      page.runtime.subscribe = (request, callback) => {
        tries++;
        return subscribe(request, callback);
      };
    } else {
      delete page.runtime.subscribe;
    }
    await page.advance(BOOT_MS);
    assert.equal(tries, subscribe ? 2 : 0);
    for (let i = 1; i <= 40; i++) { // over five minutes, with a change before every poll
      link.mode = i === 10 ? 'fail' : 'ok'; // and one failed read
      host.set([worktree(1, [agent(1, 'working', { taskTitle: `Task ${i}` })])]);
      await page.advance(POLL_MS);
    }
    assert.equal(tries, subscribe ? 2 : 0, 'never tried again');
    assert.deepEqual(page.messages('error').map((e) => e.code), ['request_failed']);
    const snapshots = page.messages('snapshot');
    assert.equal(snapshots.length, 1 + 39, 'every read but the failed one brought its change');
    assert.equal(agentsOf(snapshots.at(-1))[0].taskTitle, 'Task 40');
  });
}

test('H3: an event during a slow read brings one more read as soon as it ends, and only then', async () => {
  const host = orcaHost([worktree(1, [agent(1, 'working')])]);
  let open = 0;
  let most = 0;
  host.handlers['worktree.ps'] = (params, page) => {
    open++;
    most = Math.max(most, open);
    // The host takes 3 s to answer, with the list as it was when it was asked.
    return page.later(3_000, host.list(params)).then((reply) => {
      open--;
      return reply;
    });
  };
  const page = createPage(host.handlers);
  await page.advance(BOOT_MS + 3_000); // the first read: 0.5-3.5 s
  await page.advance(5_500); // 9 s; the poll read at 8.5 s is in flight until 11.5 s
  host.set([worktree(1, [agent(1, 'waiting')])]); // the read in flight was asked too early for it
  await page.emit();
  await page.advance(2_300);
  await page.emit(); // 11.3 s: the read it asks for would start at 11.6 s
  await page.advance(100);
  assert.deepEqual(readTimes(page), [500, 8_500], 'the reads these events asked for wait');
  await page.advance(100); // 11.5 s: the read in flight ends, and one more starts at once
  assert.deepEqual(readTimes(page), [500, 8_500, 11_500]);
  await page.advance(3_000);
  assert.equal(agentsOf(lastSnapshot(page))[0].state, 'waiting');
  assert.equal(lastSnapshot(page).publishedAt, T0 + 14_500, 'not at the poll read that would answer at 19.5 s');

  await page.advance(2 * POLL_MS); // that read covered both events; after it, only the polls read
  assert.deepEqual(readTimes(page), [500, 8_500, 11_500, 16_500, 24_500]);
  assert.equal(most, 1, 'one read at a time');
});

test('H3: after a read is given up, only the read an event asked for follows it', async () => {
  const host = orcaHost([worktree(1, [agent(1, 'working')])]);
  scripted(host, [true, () => new Promise(() => {})]); // the poll read at 8.5 s never answers
  const page = createPage(host.handlers);
  await page.advance(BOOT_MS + POLL_MS);
  host.set([worktree(1, [agent(1, 'waiting')])]);
  await page.emit();
  await page.advance(19_999);
  assert.deepEqual(readTimes(page), [500, 8_500], 'the read the event asked for waits');
  await page.advance(1); // 28.5 s: given up, and the waiting read starts
  assert.deepEqual(readTimes(page), [500, 8_500, 28_500]);
  assert.deepEqual(page.kinds(), ['hello', 'snapshot', 'error', 'snapshot']);
  assert.equal(agentsOf(lastSnapshot(page))[0].state, 'waiting');
  await page.advance(POLL_MS);
  assert.deepEqual(readTimes(page), [500, 8_500, 28_500, 32_500]);
});

test('H2: an event that came while the read before the poll was in flight still announces what the poll finds', async () => {
  const host = orcaHost([worktree(1, [agent(1, 'working')])]);
  const list = host.handlers['worktree.ps'];
  // The host takes 1 s to answer, with the list as it was when it was asked.
  host.handlers['worktree.ps'] = (params, page) => page.later(1_000, list(params, page));
  const page = createPage(host.handlers);
  await page.advance(BOOT_MS);
  await page.emit();
  await page.advance(70_500); // 71 s
  await page.emit(); // a read starts at 71.3 s and answers at 72.3 s
  await page.advance(1_250);
  host.set([worktree(1, [agent(1, 'waiting')])]);
  await page.emit(); // 72.25 s: too late for that read; the one it asks for would start at 72.55 s
  await page.advance(1_250); // the poll read at 72.5 s finds the change first
  assert.equal(agentsOf(lastSnapshot(page))[0].state, 'waiting');
  assert.equal(lastSnapshot(page).publishedAt, T0 + 73_500);
  assert.equal(page.subscriptions.length, 2, 'the subscriptions are not suspected');
});

function encodeOffer(offer) {
  return Buffer.from(JSON.stringify(offer), 'utf8').toString('base64url');
}

/**
 * Mirrors Orca Web's exact recursive Proxy wrapper (`Wo` + `Go` in web-*.js): unknown property
 * reads synthesize a truthy stub Proxy function rather than returning `undefined`.
 */
function orcaWebStub(path) {
  return new Proxy(() => undefined, {
    get(_, prop) {
      if (prop !== 'then') return orcaWebStub(path.concat(String(prop)));
      return undefined;
    },
    apply() {
      return Promise.resolve(undefined);
    },
  });
}

function orcaWebApiProxy(target, path = []) {
  return new Proxy(target, {
    get(obj, prop, receiver) {
      if (prop in obj) {
        const val = Reflect.get(obj, prop, receiver);
        return val && typeof val === 'object' && !Array.isArray(val) ? orcaWebApiProxy(val, path.concat(String(prop))) : val;
      }
      return orcaWebStub(path.concat(String(prop)));
    },
  });
}

test('M1: adding a different remote host inside Orca Web hands off to Orca Spatial without overwriting', async () => {
  const host = orcaHost([worktree(1, [agent(1, 'working')])]);
  const origCalls = [];
  const makeApi = () => orcaWebApiProxy({
    runtime: page.runtime,
    runtimeEnvironments: {
      verifyAndAddFromPairingCode: async (args) => {
        origCalls.push({ fn: 'verify', args });
        return { ok: true, environment: { id: 'env-1' } };
      },
      addFromPairingCode: async (args) => {
        origCalls.push({ fn: 'add', args });
        return { environment: { id: 'env-1' } };
      },
    },
  });
  const page = createPage(host.handlers, {
    unpaired: true,
    location: { origin: 'http://192.168.1.20:6768' },
  });
  // Install Orca Web's exact Wo/Go Proxy, BEFORE the 500 ms boot timer even runs.
  page.window.api = makeApi();
  // Verify unknown properties are indeed truthy Proxy stubs just like real Orca Web.
  assert.equal(Boolean(page.window.api.runtimeEnvironments.__nonExistentProbe), true);

  // Different host via orca://pair?code=... immediately after window.api assignment (before boot!)
  const host2Code = encodeOffer({ v: 2, endpoint: 'ws://192.168.1.35:6768', deviceToken: 'tok-2', publicKeyB64: 'pk', scope: 'runtime' });
  const verifyRes = await page.window.api.runtimeEnvironments.verifyAndAddFromPairingCode({
    name: '  Linux Dev  ',
    pairingCode: `orca://pair?code=${host2Code}`,
    allowLoopback: false,
  });
  assert.equal(verifyRes.ok, false);
  assert.equal(verifyRes.kind, 'environment-save-failed');
  assert.equal(origCalls.length, 0, 'Orca Web single-host overwrite was NOT called');
  assert.deepEqual(page.messages('add-host'), [
    { type: 'orca-spatial/add-host', v: 1, pairingCode: `orca://pair?code=${host2Code}`, name: 'Linux Dev' },
  ]);

  await page.advance(BOOT_MS);

  // Simulate Orca Web root re-render (`$l()`), which assigns a brand-new `window.api = Wo(eu(), [])`.
  page.window.api = makeApi();

  // Different host on same IP but different port via bare base64url code (addFromPairingCode)
  const host3Code = encodeOffer({ v: 2, endpoint: 'ws://192.168.1.20:6791', deviceToken: 'tok-3', publicKeyB64: 'pk', scope: 'runtime' });
  await assert.rejects(
    () => page.window.api.runtimeEnvironments.addFromPairingCode({ name: 'Port 6791', pairingCode: host3Code }),
  );
  assert.equal(origCalls.length, 0, 'addFromPairingCode did not overwrite after window.api re-assignment');
  assert.equal(page.messages('add-host').length, 2);
  assert.equal(page.messages('add-host')[1].pairingCode, host3Code);
  assert.equal(page.messages('add-host')[1].name, 'Port 6791');

  // Different host via browser link (#pairing=...)
  const browserLink = `http://192.168.1.35:6768/web-index.html#pairing=${encodeURIComponent(`orca://pair?code=${host2Code}`)}`;
  const browserRes = await page.window.api.runtimeEnvironments.verifyAndAddFromPairingCode({
    name: '',
    pairingCode: browserLink,
  });
  assert.equal(browserRes.ok, false);
  assert.equal(origCalls.length, 0);
  assert.equal(page.messages('add-host').length, 3);
  assert.equal(page.messages('add-host')[2].name, null);
});

test('M2: same-origin re-pairing, mobile offers, relay-only offers and invalid codes pass through to Orca Web', async () => {
  const host = orcaHost([worktree(1, [agent(1, 'working')])]);
  const origCalls = [];
  const rawEnvs = {
    verifyAndAddFromPairingCode: async (args) => {
      origCalls.push(args.pairingCode);
      return { ok: true, environment: { id: 'same' } };
    },
  };
  const page = createPage(host.handlers, {
    unpaired: true,
    location: { origin: 'http://192.168.1.20:6768' },
  });
  page.window.api = orcaWebApiProxy({ runtime: page.runtime, runtimeEnvironments: rawEnvs });
  await page.advance(BOOT_MS);

  const sameHost = `orca://pair?code=${encodeOffer({ v: 2, endpoint: 'ws://192.168.1.20:6768', deviceToken: 'tok', publicKeyB64: 'pk', scope: 'runtime' })}`;
  const mobile = `orca://pair?code=${encodeOffer({ v: 2, endpoint: 'ws://192.168.1.35:6768', deviceToken: 'tok', publicKeyB64: 'pk', scope: 'mobile' })}`;
  const relayOnly = `orca://pair?code=${encodeOffer({ v: 2, relay: { url: 'wss://relay.test' }, deviceToken: 'tok', scope: 'runtime' })}`;
  const invalid = 'not-a-pairing-link';

  for (const input of [sameHost, mobile, relayOnly, invalid]) {
    const res = await page.window.api.runtimeEnvironments.verifyAndAddFromPairingCode({ name: 'Test', pairingCode: input });
    assert.equal(res.ok, true);
  }
  assert.deepEqual(origCalls, [sameHost, mobile, relayOnly, invalid]);
  assert.deepEqual(page.messages('add-host'), [], 'none of these are handed off as separate hosts');
});

test('M3: every Base64 alphabet accepted by Orca Web routes to the new host', async () => {
  const page = createPage(orcaHost([]).handlers, { location: { origin: 'http://test-a:6790' } });
  const overwrite = () => assert.fail('the page would replace the active runtime');
  page.window.api = orcaWebApiProxy({
    runtime: page.runtime,
    runtimeEnvironments: { verifyAndAddFromPairingCode: overwrite, addFromPairingCode: overwrite },
  });
  const envs = page.window.api.runtimeEnvironments;
  const offer = { fixture: '???>>>', v: 2, endpoint: 'ws://test-b:6791', scope: 'runtime' };
  const code = Buffer.from(JSON.stringify(offer)).toString('base64');
  assert.ok(code.includes('+') && code.includes('/') && code.endsWith('='));
  const link = 'orca://pair?code=' + encodeURIComponent(code);
  for (const pairingCode of [code, link, 'orca://pair?code=' + code, 'orca://pair#' + code]) {
    assert.equal((await envs.verifyAndAddFromPairingCode({ pairingCode })).ok, false);
  }
  await assert.rejects(envs.addFromPairingCode({ pairingCode: code }), /Orca Spatial/);
  assert.equal(page.messages('add-host').length, 5);
  for (const { pairingCode } of page.messages('add-host')) {
    assert.equal(pairingCode.replace('orca://pair?code=', ''), encodeOffer(offer));
  }
  await page.advance(BOOT_MS + POLL_MS);
  assert.equal(page.messages('heartbeat').length, 1);
});

test('M4: Settings submit hands off once before the web save, even with a read-only API', () => {
  const listeners = {};
  const document = {
    addEventListener(type, fn, capture) {
      if (capture) listeners[type] = fn;
    },
  };
  const page = createPage(orcaHost([]).handlers, {
    document, location: { origin: 'http://test-a:6790' },
  });
  const save = () => assert.fail('the single-host save must not run');
  page.window.api.runtimeEnvironments = Object.freeze({ verifyAndAddFromPairingCode: save });
  let closed = 0;
  const close = { click() { closed++; } };
  const dialog = { querySelector: selector => selector.includes('dialog-close') ? close : null };
  const access = { value: encodeOffer({ endpoint: 'ws://test-b:6791' }) };
  const submit = { disabled: false };
  const fields = {
    '#runtime-server-access-link': access,
    '#runtime-server-name': { value: '  Lab  ' },
    'button[type="submit"]': submit,
  };
  const form = {
    querySelector: selector => fields[selector],
    closest: selector => selector === '[role="dialog"]' ? dialog : null,
  };
  function submitForm(target) {
    const calls = [];
    listeners.submit({
      target,
      preventDefault: () => calls.push('prevent'),
      stopImmediatePropagation: () => calls.push('stop'),
    });
    return calls;
  }
  assert.deepEqual(submitForm({ querySelector: () => null }), [], 'unrelated form');
  submit.disabled = true;
  assert.deepEqual(submitForm(form), [], 'respect Orca Web validation');
  submit.disabled = false;
  assert.deepEqual(submitForm(form), ['prevent', 'stop']);
  access.value = encodeOffer({ endpoint: 'ws://test-a:6790' });
  assert.deepEqual(submitForm(form), [], 'same server re-pairing stays in Orca Web');
  assert.equal(closed, 1);
  assert.equal(page.messages('add-host').length, 1);
  assert.equal(page.messages('add-host')[0].name, 'Lab');
});
