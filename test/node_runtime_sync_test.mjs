// Browser E2E for the runtime files shared with Lyn PHP (call.js, components.js), against a live DevServer serving
// test/fixtures/runtime-sync. Usage: node test/node_runtime_sync_test.mjs http://127.0.0.1:<port>
import assert from 'node:assert/strict';
import { loadPage, settle, Element, Comment, Node } from './dom_shim.mjs';

const baseUrl = process.argv[2];
if (!baseUrl) {
  console.error('Usage: node test/node_runtime_sync_test.mjs <baseUrl>');
  process.exit(2);
}

const text = (el) => el.textContent.replace(/\s+/g, ' ').trim();

let pageRoot = null;

async function open(path, before = null) {
  const errors = [];
  const page = await loadPage(baseUrl, path, (r, sandbox) => {
    // What a browser has that the shim doesn't: whether a node is in the page (a component updates only then)
    pageRoot = r;
    if (!Object.getOwnPropertyDescriptor(Node.prototype, 'isConnected')) {
      Object.defineProperty(Node.prototype, 'isConnected', {
        get() { let n = this; while (n.parentNode) n = n.parentNode; return n === pageRoot; },
      });
    }
    if (before) before(r, sandbox);
    sandbox.console = { ...console, error: (...a) => { errors.push(a.map(String).join(' ')); } };
    sandbox.AbortController = AbortController;
  });
  // (the shim's selectors are tag and [attr="value"] only)
  const $ = (id) => page.root.querySelector('[id="' + id + '"]');
  const click = async (id) => { await $(id).dispatchEvent({ type: 'click' }); await settle(150); };
  return { ...page, errors, $, click };
}

async function callPage() {
  const { $, click, errors } = await open('/');
  await settle(150);

  // A callback call runs on hydration: saveEmail("bad") is refused by validate(...), a 422 with per-field errors
  assert.equal(text($('save-code')), '422', 'a server function\'s failed response gives its status');
  assert.equal(text($('save-email')), 'email must be a valid email', 'errorData has the server function\'s field errors');
  assert.equal(text($('save-data')), '', 'no data from a failed call');
  // A callback whose body is a block: what it returns is the call's data
  assert.equal(text($('sum-data')), '5', 'a block callback\'s return value is data');

  // Lazy URL calls: nothing has answered yet
  assert.equal(text($('signup-code')), '0', 'code is 0 before the first response');
  assert.equal(text($('signup-none')), 'none', 'errorData is null before the first response');

  // A 422 from an endpoint: errorData is {"errors": {...}} per field, code is 422
  await click('send');
  assert.equal(text($('signup-status')), 'error');
  assert.equal(text($('signup-code')), '422', 'the endpoint\'s 422');
  assert.equal(text($('signup-email')), 'email must be a valid email', 'the email field\'s error');
  assert.equal(text($('signup-name')), 'name is required', 'the name field\'s error');

  // A success: errorData goes back to null, code is 200
  await click('fix');
  await click('send-ok');
  assert.equal(text($('signup-status')), 'success');
  assert.equal(text($('signup-code')), '200', 'a success gives 200');
  assert.equal(text($('signup-none')), 'none', 'errorData is reset when a call starts');
  assert.equal(text($('signup-email')), '');

  // A route that does not exist: its status, and no field errors
  await click('missing');
  assert.equal(text($('missing-code')), '404', 'a 404 gives 404');

  // The callback call again, now with a valid email: 200, no field errors
  await click('save');
  assert.equal(text($('save-code')), '200', 'a callback that resolves counts as 200');
  assert.equal(text($('save-email')), '');
  assert.equal(text($('save-data')), 'saved ada@example.com', 'call(() -> fn(x)): the callback\'s value is data');
  return errors;
}

async function numbersPage(keepServerText) {
  const { $, click, errors } = await open('/numbers', (r) => {
    if (!keepServerText) return;
    // Set after lyn.js, before the components' code
    const runtime = r.querySelectorAll('script').find((sc) => (sc.getAttribute('src') || '').includes('/lyn.js'));
    const set = new Element('script');
    set.textContent = '__lyn.keepServerText = true;';
    runtime.parentNode.insertBefore(set, runtime.nextSibling);
  });
  // What the server wrote stays after hydration (island text, a block, a list row), and after an update of other
  // state in the island; "w=" + whole is not a number: only lyn.keepServerText keeps it
  const expect = (wholeStr) => {
    for (const id of ['whole', 'b-whole']) assert.equal(text($(id)), '3.0', id + ': a whole double as Java writes it');
    for (const id of ['big', 'b-big', 'm-big']) assert.equal(text($(id)), '9007199254740993', id + ': a long beyond 2^53 as the server wrote it');
    assert.equal(text($('whole-str')), wholeStr);
  };
  // Values next to each other are one text node in the server's HTML ({n}{n} is "00"): each value shows once. Their
  // joined text isn't one number, so it is written as the browser writes it, with lyn.keepServerText too
  const pairs = (n) => {
    for (const id of ['i-pair', 'b-pair', 'm-pair']) assert.equal(text($(id)), n + n, id + ': {n}{n} shows each value once');
    assert.equal(text($('b-label')), 'n=' + n, 'static text next to a value');
    assert.equal(text($('b-slash')), '3/9007199254740992', '{whole}/{big} shows each value once');
  };
  expect('w=3.0');
  pairs('0');
  await settle(100);
  expect('w=3.0');
  pairs('0');
  await click('bump');
  assert.equal(text($('n')), '1');
  expect(keepServerText ? 'w=3.0' : 'w=3');
  pairs('1');
  // A value that changes is written as the browser writes it
  await click('half');
  assert.equal(text($('whole')), '3.5');
  assert.equal(text($('b-whole')), '3.5');
  assert.equal(text($('whole-str')), 'w=3.5');
  return errors;
}

async function componentUpdates() {
  // components.js with Java's lyn.js and blocks.js: an update that throws is reported for that component, which keeps
  // what it showed; the others go on. Lyn Java renders components on the server only (a component in markup the
  // browser renders is a compile error), so this island and its Counter component are written here, in the page's
  // own scripts (so their objects are the page's: state is made reactive only for plain objects).
  const { $, click, errors, root } = await open('/components', (r) => {
    const scripts = r.querySelectorAll('script');
    const blocks = scripts.find((sc) => (sc.getAttribute('src') || '').includes('/blocks.js'));
    const components = new Element('script');
    components.setAttribute('src', blocks.getAttribute('src').replace('/blocks.js', '/components.js'));
    const code = new Element('script');
    code.textContent = `
      const Counter = {
        name: 'Counter',
        init: () => ({ n: 0 }),
        render: (s, p) => __pe.h('div', null,
          __pe.h('button', { id: 'inc-' + p.id, onClick: (st) => { st.n = st.n + 1; } }, '+'),
          __pe.h('span', { id: p.id }, String(s.n))),
      };
      __lyn.register('Pair', { blocks: { '1': (s, p) => __pe.h('div', null, __pe.c(Counter, { id: 'a' }), __pe.c(Counter, { id: 'b' })) } });`;
    blocks.parentNode.insertBefore(code, blocks.nextSibling);
    blocks.parentNode.insertBefore(components, blocks.nextSibling);
    const island = new Element('div');
    island.setAttribute('data-pe-id', 'pair-1');
    island.setAttribute('data-pe-comp', 'Pair');
    island.appendChild(new Comment('pe:b:1'));
    island.appendChild(new Comment('/pe:b:1'));
    r.querySelector('main').appendChild(island);
    const state = new Element('script');
    state.setAttribute('type', 'application/json');
    state.setAttribute('data-pe-state', 'pair-1');
    state.textContent = '{"state":{},"props":{}}';
    r.querySelector('main').appendChild(state);
  });
  await click('inc-a');
  await click('inc-b');
  assert.equal(text($('a')), '1', 'a component the browser renders updates');
  assert.equal(text($('b')), '1');
  const counters = root.querySelectorAll('div').filter((el) => el.__lynC);
  assert.equal(counters.length, 2, 'two stateful components in the island');
  counters[0].__lynC.render = () => { throw new Error('update boom'); };
  await click('inc-a');
  await click('inc-b');
  assert.equal(text($('a')), '1', 'the failing component keeps what it showed');
  assert.equal(text($('b')), '2', 'the other component still updates');
  assert.ok(errors.some((e) => e.includes('<Counter>') && e.includes('updating failed') && e.includes('update boom')), 'the failing update is reported by name: ' + errors.join('\n'));
  assert.equal(errors.length, 1, errors.join('\n'));
  // The page's own island still works
  await click('toggle');
  assert.equal($('shown'), null);
}

async function run() {
  // Each failed call is also reported (console.error, lyn:error): the two 422s and the 404
  const callErrors = await callPage();
  assert.equal(callErrors.length, 3, 'one report per failed call: ' + callErrors.join('\n'));
  assert.ok(callErrors.every((e) => e.includes('<Signup> call() failed')), callErrors.join('\n'));
  assert.deepEqual(await numbersPage(false), [], 'no errors on the numbers page');
  assert.deepEqual(await numbersPage(true), [], 'no errors on the numbers page with lyn.keepServerText');
  await componentUpdates();
  console.log('NODE RUNTIME SYNC E2E PASSED!');
  process.exit(0);
}

run().catch((err) => {
  console.error(err);
  process.exit(1);
});
