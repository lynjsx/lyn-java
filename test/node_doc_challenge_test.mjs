// Browser E2E for the doc-challenge fixes (feedback/doc-challenge-2026-12-17-fixes.md), against a live DevServer
// serving test/fixtures/doc-challenge. Usage: node test/node_doc_challenge_test.mjs http://127.0.0.1:<port>
import assert from 'node:assert/strict';
import { loadPage, settle, Element, Node } from './dom_shim.mjs';

const baseUrl = process.argv[2];
if (!baseUrl) {
  console.error('Usage: node test/node_doc_challenge_test.mjs <baseUrl>');
  process.exit(2);
}

const text = (el) => el.textContent.replace(/\s+/g, ' ').trim();

// What a browser does that the shim doesn't: the focused element, and losing focus when an element is moved
function focusModel(root, sandbox) {
  const doc = sandbox.document;
  doc.activeElement = doc.body;
  if (!Object.getOwnPropertyDescriptor(Node.prototype, 'isConnected')) {
    Object.defineProperty(Node.prototype, 'isConnected', {
      get() { let n = this; while (n.parentNode) n = n.parentNode; return n === root; },
    });
  }
  Element.prototype.focus = function () { doc.activeElement = this; };
  const insertBefore = Node.prototype.insertBefore;
  Node.prototype.insertBefore = function (child, ref) {
    const a = doc.activeElement;
    if (child.parentNode && a && a !== doc.body && (child === a || (child.contains && child.contains(a)))) doc.activeElement = doc.body;
    return insertBefore.call(this, child, ref);
  };
}

async function probePage() {
  const errors = [];
  const { root, sandbox } = await loadPage(baseUrl, '/', (r, sandbox) => {
    focusModel(r, sandbox);
    sandbox.console = { ...console, error: (...a) => { errors.push(a.map(String).join(' ')); } };
  });
  // (the shim's selectors are tag and [attr="value"] only)
  const $ = (id) => root.querySelector('[id="' + id + '"]');
  const click = async (id) => { await $(id).dispatchEvent({ type: 'click' }); await settle(150); };

  // DC-13: the textarea shows its text; DC-05: the rows sit in a <tbody>
  assert.equal(text($('body')), 'Initial body text', 'textarea content from value={...}');
  assert.ok($('tbl').querySelector('tbody'), 'rows placed directly in <table> get a <tbody>');

  // DC-01, DC-16, DC-04: loops, switch, typed and final locals, a local named s, a cast; ids is a plain local
  await click('loops');
  assert.equal(text($('out')), 'abc123:zero:1:3', 'handler statements run in the browser');
  assert.equal(text($('count')), '1');
  assert.equal(text($('ids')), 'a1b1c1', 'a plain local reaches the browser');
  await click('loops');
  assert.equal(text($('out')), 'abc123:more:1:3');

  // DC-15: a server function another .lynj file defines
  await click('remote');
  assert.equal(text($('out')), '5', 'server function from another file is called over RPC');

  // DC-17: Java library calls in handlers
  await click('parse');
  assert.equal(text($('out')), '43,y,3,2147483647', 'Integer.parseInt, String.trim/length, Integer.MAX_VALUE');
  await click('bad');
  assert.equal(text($('out')), 'nfe', 'NumberFormatException is caught by its own clause, not another');

  // DC-02: a list inside a record, with its cast
  assert.equal(text($('tags')), 't1|t2');

  // DC-05: updating rows inside the table works
  await click('more');
  assert.equal(text($('tbl')), '1234', 'rows in <table> update');
  assert.equal($('tbl').querySelectorAll('tr').length, 4);

  // DC-13: typing updates the state the textarea shows
  const ta = $('body');
  ta.value = 'typed';
  await ta.dispatchEvent({ type: 'input' });
  await settle(100);
  assert.equal(text($('echo')), 'typed');

  // DC-31: the focused row keeps the focus when keyed rows move
  const x = $('in-x');
  x.focus();
  await click('rotate');
  const ids = $('keyed').querySelectorAll('input').map((el) => el.getAttribute('id'));
  assert.deepEqual(ids, ['in-y', 'in-z', 'in-x'], 'keyed rows moved');
  assert.equal($('in-x'), x, 'the moved row is the same element');
  assert.equal(sandbox.document.activeElement, x, 'the moved row still has the focus');
  return errors;
}

async function islandsPage() {
  // One island that fails to start (here: a component whose code throws) leaves the others working
  const errors = [];
  const { root } = await loadPage(baseUrl, '/islands', (r, sandbox) => {
    sandbox.console = { ...console, error: (...a) => { errors.push(a.map(String).join(' ')); } };
    const first = r.querySelector('[data-pe-comp="First"]');
    const boom = new Element('div');
    boom.setAttribute('data-pe-id', 'boom-1');
    boom.setAttribute('data-pe-comp', 'Boom');
    first.parentNode.insertBefore(boom, first);
    const runtime = r.querySelectorAll('script').find((s) => (s.getAttribute('src') || '').includes('/lyn.js'));
    const bad = new Element('script');
    bad.textContent = "__lyn.register('Boom', new Proxy({}, { get() { throw new Error('boom'); } }));";
    runtime.parentNode.insertBefore(bad, runtime.nextSibling);
  });
  assert.equal(text(root.querySelector('[id="child"]')), 'child', 'children between a component\'s tags');
  assert.equal(text(root.querySelector('div[class="wrap"]')), 'childsecond child');
  await root.querySelector('[id="first"]').dispatchEvent({ type: 'click' });
  await root.querySelector('[id="second"]').dispatchEvent({ type: 'click' });
  await settle(100);
  assert.equal(text(root.querySelector('[id="first-n"]')), '1', 'the island after the broken one works');
  assert.equal(text(root.querySelector('[id="second-n"]')), '2');
  assert.ok(errors.some((e) => e.includes('<Boom>') && e.includes('hydrating')), 'the broken island is reported by name: ' + errors.join('\n'));
}

async function run() {
  const errors = await probePage();
  assert.deepEqual(errors, [], 'no errors on the probe page');
  await islandsPage();
  console.log('NODE DOC CHALLENGE E2E PASSED!');
  process.exit(0);
}

run().catch((err) => {
  console.error(err);
  process.exit(1);
});
