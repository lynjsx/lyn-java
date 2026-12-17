// SPA navigation between pages Lyn Java renders (test/fixtures/spa-state), against a live DevServer. Java writes the
// islands' state scripts at the end of <body>, outside the layout's <lyn-slot>, and counts island ids per page (i1,
// i2, ...), so / and /beta both have an i1 and an i2. Checks that nav.js:
//  - gives the new slot's islands the new page's state (swapState), never the page before's for the same id;
//  - leaves the layout's island (kept, with its state) alone, also when a new island has the id it had;
//  - loads a runtime module the new page needs and this one didn't (blocks.js), once, before its components run;
//  - never swaps in a page a fetch was redirected to on another site (a full page load instead).
// Usage: node test/node_spa_state_test.mjs <baseUrl>
import assert from 'node:assert/strict';
import vm from 'node:vm';
import { loadPage, parseHtml, settle } from './dom_shim.mjs';

const baseUrl = process.argv[2];
if (!baseUrl) {
  console.error('Usage: node test/node_spa_state_test.mjs <baseUrl>');
  process.exit(2);
}

const text = (el) => el.textContent.replace(/\s+/g, ' ').trim();

async function run() {
  const errors = [];
  const fullLoads = [];
  const loaded = [];
  const { root, sandbox } = await loadPage(baseUrl, '/', (r, sb) => {
    sb.console = { ...console, error: (...a) => { errors.push(a.map(String).join(' ')); } };
    sb.AbortController = AbortController;
    sb.scrollTo = () => {};
    sb.location.assign = (url) => { fullLoads.push(String(url)); };
  });
  const $ = (id) => root.querySelector('[id="' + id + '"]');
  const click = async (id) => { await $(id).dispatchEvent({ type: 'click' }); await settle(); };
  const lyn = sandbox.__lyn;
  lyn.evalScript = (code) => vm.runInContext(code, sandbox);
  lyn.loadScript = async (src) => {
    loaded.push(new URL(src).pathname);
    const res = await fetch(src);
    vm.runInContext(await res.text(), sandbox, { filename: src });
  };
  lyn.parseHtml = (html) => {
    const next = parseHtml(html);
    return {
      title: next.querySelector('title') ? next.querySelector('title').textContent : '',
      head: next.querySelector('head'), body: next.querySelector('body'),
      querySelector: (sel) => next.querySelector(sel), querySelectorAll: (sel) => next.querySelectorAll(sel),
    };
  };
  const stateScripts = () => root.querySelectorAll('script[data-pe-state]').map((s) => s.getAttribute('data-pe-state') + '=' + s.textContent);

  // / : Alpha is i1, the layout's counter i2; no blocks.js on this page
  const srcs = () => root.querySelectorAll('script[src]').map((s) => new URL(s.getAttribute('src'), baseUrl).pathname);
  assert.ok(!srcs().some((s) => s.endsWith('/blocks.js')), '/ loads no blocks.js: ' + srcs().join(', '));
  assert.equal(root.querySelector('[data-pe-comp="Alpha"]').getAttribute('data-pe-id'), 'i1');
  assert.equal(root.querySelector('[data-pe-comp="LayoutCounter"]').getAttribute('data-pe-id'), 'i2');
  assert.equal(text($('a-name')), 'alpha');
  await click('a-inc');
  assert.equal(text($('a-inc')), '2', 'Alpha works');
  await click('layout-inc');
  assert.equal(text($('layout-inc')), '1', "the layout's island works");

  // / -> /beta: Beta is i1, Gamma i2 (the id the layout's counter has here)
  await lyn.navigate('/beta');
  await settle();
  assert.deepEqual(fullLoads, [], 'swapped in place');
  assert.equal(sandbox.location.pathname, '/beta');
  assert.equal(root.querySelector('[data-pe-comp="Beta"]').getAttribute('data-pe-id'), 'i1');
  assert.equal(root.querySelector('[data-pe-comp="Gamma"]').getAttribute('data-pe-id'), 'i2');
  assert.equal(text($('b-name')), 'beta', "Beta shows /beta's state, not Alpha's (the same id i1)");
  assert.equal(text($('b-inc')), '20');
  assert.equal(text($('g-word')), 'gamma', "Gamma shows /beta's state, not the layout counter's (the same id i2)");
  // ... and uses it
  await click('b-inc');
  assert.equal(text($('b-inc')), '21', 'Beta counts from its own state');
  assert.equal(text($('b-more')), 'more 21', 'its block renders: blocks.js was loaded');
  await click('g-set');
  assert.equal(text($('g-word')), 'gamma!', 'Gamma works');
  assert.deepEqual(loaded, ['/_lyn/assets/blocks.js'], 'the module /beta needs was loaded, once');
  // The layout's island is the same one, with its state
  await click('layout-inc');
  assert.equal(text($('layout-inc')), '2', "the layout's island keeps its state and works");
  assert.ok(!stateScripts().some((s) => s.includes('"alpha"')), "Alpha's state is gone: " + stateScripts().join('\n'));

  // Back to /: Alpha starts from /'s state again (the server's), not Beta's i1
  await lyn.navigate('/');
  await settle();
  assert.deepEqual(fullLoads, []);
  assert.equal(sandbox.location.pathname, '/');
  assert.equal(text($('a-name')), 'alpha', "Alpha shows /'s state, not Beta's");
  assert.equal(text($('a-inc')), '1');
  await click('a-inc');
  assert.equal(text($('a-inc')), '2', 'Alpha works again');
  await click('layout-inc');
  assert.equal(text($('layout-inc')), '3');

  // And again to /beta: nothing more to load, and Beta starts from the server's state
  await lyn.navigate('/beta');
  await settle();
  assert.equal(text($('b-name')), 'beta');
  assert.equal(text($('b-inc')), '20');
  assert.equal(text($('g-word')), 'gamma');
  assert.deepEqual(loaded, ['/_lyn/assets/blocks.js'], 'blocks.js is loaded once');

  // Redirects: the page a fetch ends up at on another site is never swapped in (a full page load instead); one on
  // this site is. (/away and /moved answer with a redirect to a Lyn page with this app's version: /'s)
  const realFetch = sandbox.fetch;
  sandbox.fetch = async (u, opts) => {
    const path = new URL(u, baseUrl).pathname;
    if (path !== '/away' && path !== '/moved') return realFetch(u, opts);
    const res = await fetch(baseUrl + '/');
    const body = await res.text();
    const to = path === '/away' ? 'http://other.example/' : baseUrl + '/';
    return { url: to, redirected: true, status: 200, headers: { get: (k) => res.headers.get(k) }, text: async () => body };
  };
  await lyn.navigate('/away');
  await settle();
  assert.deepEqual(fullLoads, ['http://other.example/'], 'a redirect to another site is a full page load');
  assert.equal(sandbox.location.pathname, '/beta', 'the URL is not changed in place');
  assert.equal(text($('b-name')), 'beta', 'and the page is not swapped');
  assert.equal($('a-name'), null);
  fullLoads.length = 0;
  await lyn.navigate('/moved');
  await settle();
  assert.deepEqual(fullLoads, [], 'a redirect on this site is swapped in');
  assert.equal(sandbox.location.pathname, '/', 'at the URL it ended up at');
  assert.equal(text($('a-name')), 'alpha');
  sandbox.fetch = realFetch;
  assert.deepEqual(errors, [], 'nothing reported');
  console.log('NODE SPA STATE PASSED!');
  process.exit(0);
}

run().catch((err) => {
  console.error(err);
  process.exit(1);
});
