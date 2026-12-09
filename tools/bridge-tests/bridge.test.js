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
