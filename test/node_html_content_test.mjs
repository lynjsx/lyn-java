// What HTML shown with html={...} or {rawHtml(...)} can reach in the browser, and which fetched pages navigation swaps
// in (feedback/hardening-round2.md), against a live DevServer with the pages of HardeningRound2Test.
// Usage: node test/node_html_content_test.mjs <markers|raw|clobber|browser|rows|nav> http://127.0.0.1:<port>
import assert from 'node:assert/strict';
import vm from 'node:vm';
import { Element, Node, loadPage, parseHtml, settle } from './dom_shim.mjs';

const [scenario, baseUrl] = process.argv.slice(2);
const click = async (el) => { assert.ok(el, 'element to click exists'); await el.dispatchEvent({ type: 'click' }); await settle(); };
const hydrated = (root) => root.querySelectorAll('b[class="isle"]').filter((el) => el.__peHydrated).length;

// The browser's own closest and parentElement, which the name of a form control doesn't get in the way of: real says
// where a form sits whose parentNode answers with a control
const real = new Map();
const up = (el) => { const p = real.get(el) || el.parentNode; return p && p.nodeType === 1 ? p : null; };
Object.defineProperty(Node.prototype, 'parentElement', { configurable: true, get() { return up(this); } });
Element.prototype.closest = function closest(sel) { let el = this; while (el && !el.matches(sel)) el = up(el); return el; };

/** Markers in the content (a sanitizer keeps data-* attributes) are not the island's. */
async function markers(path) {
  const { root } = await loadPage(baseUrl, path);
  const $ = (sel) => root.querySelector(sel);
  assert.equal($('i[class="note"]').textContent, 'note', 'the content is shown');
  await click($('a[class="bait"]'));
  assert.equal($('button[class="inc"]').textContent, '0', "a click in the content runs none of the island's handlers");
  await click($('button[class="inc"]'));
  assert.equal($('button[class="inc"]').textContent, '1', 'the real button works and shows its own value');
  assert.equal($('u[class="text"]').textContent, 'mine', 'the content keeps its text');
  assert.equal(hydrated(root), 0, 'no island starts inside the content');
}

/** <form><input name="closest"> answers with its input where the runtime asks for a method. */
async function clobber() {
  const { root } = await loadPage(baseUrl, '/clobber', (doc) => {
    for (const form of doc.querySelectorAll('form')) {
      real.set(form, form.parentNode);
      for (const input of form.querySelectorAll('input')) {
        const same = form.querySelectorAll('input[name="' + input.getAttribute('name') + '"]'); // two of a name: a list
        Object.defineProperty(form, input.getAttribute('name'), { configurable: true, value: same.length > 1 ? same : input });
      }
    }
  });
  const button = root.querySelector('button[class="inc"]');
  await click(button);
  assert.equal(button.textContent, '1', 'the island around such forms hydrated');
}

/** html={...} the browser puts in, or adopts from the server in a block, is marked as the server marks it. */
async function browser() {
  const { root } = await loadPage(baseUrl, '/browser');
  const $ = (sel) => root.querySelector(sel);
  const marked = (cls) => $(`div[class="${cls}"]`).getAttribute('data-pe-html');
  assert.equal(marked('plain'), '', 'marked by the server');
  assert.equal(marked('block'), '', 'still marked once the block has its handlers');
  const back = $('div[class="back"]');
  assert.equal(marked('back'), '');
  await click($('button[class="show"]'));
  assert.equal($('div[class="back"]'), back, 'the same element, now without html={...}');
  assert.equal(back.textContent, 'ours');
  assert.equal(marked('back'), null, "its content is the component's again");
  assert.equal(marked('late'), '', 'marked by the browser');
  for (const cls of ['plain', 'block', 'late']) {
    assert.equal($(`div[class="${cls}"]`).querySelectorAll('b[class="isle"]').length, 1, cls + ' shows the new content');
  }
  assert.equal(hydrated(root), 0, 'no island starts inside the content');
}

/** Rows share one listener, which data-pe-re steers: in html={...} content it must not run the row's handlers. */
async function rows() {
  const { sandbox, doc } = await loadPage(baseUrl, '/browser');
  const holder = doc.createElement('div');
  holder.innerHTML = '<script type="application/json" data-pe-state="T1">{"state":{},"props":{}}</script>'
    + '<div data-pe-id="T1" data-pe-comp="T"><ul><!--pe:b:0--><!--/pe:b:0--></ul></div>';
  doc.body.appendChild(holder);
  sandbox.log = [];
  sandbox.items = [{ id: 3, body: '<b class="planted">note</b><form class="f"><input name="parentElement"></form>' }];
  vm.runInContext(`__lyn.register('T', { blocks: { 0: () => __pe.l(
    JSON.stringify({ tree: ['li', {}, ['div', {}], ['button', {}, 'Delete']], parts: [[[0], 0, 'html']], events: [[[1], 'click']] }),
    items, (r) => r.id, (r, v, o) => { v[o] = r.body; }, [(s, p, e, r) => { log.push('deleted ' + r.id); }]) } }); __lyn.hydrateAll();`, sandbox);
  const ul = holder.querySelector('ul');
  const fire = (target) => { for (const fn of ul._listeners.get('click')) fn({ type: 'click', target, currentTarget: ul }); };
  const button = ul.querySelector('button');
  assert.match(button.getAttribute('data-pe-re'), /^click:/);
  const planted = ul.querySelector('b');
  planted.setAttribute('data-pe-re', button.getAttribute('data-pe-re'));
  fire(planted);
  assert.deepEqual([...sandbox.log], [], 'a click in the note runs no handler of the row');
  fire(button);
  assert.deepEqual([...sandbox.log], ['deleted 3'], 'the real button works');
  // <form><input name="parentNode">: the form answers with its input, and a walk up by that property never ends
  const form = ul.querySelector('form');
  const input = form.querySelector('input');
  real.set(form, form.parentNode);
  let reads = 0;
  Object.defineProperty(form, 'parentNode', { get() { if (++reads > 1000) throw new Error('the walk up did not end'); return input; } });
  fire(input);
  assert.equal(sandbox.log.length, 1);
}

/** Navigation swaps in pages only: no download, no sandboxed document, and no script the new page's nonces would block. */
async function nav() {
  const fullLoads = [];
  const { root, doc, sandbox } = await loadPage(baseUrl, '/');
  const pwn = 'globalThis.pwned = (globalThis.pwned || 0) + 1;';
  const script = (attrs, code) => `<script ${attrs}>${code}</script>`;
  const evil = (html) => html.replace('</body>', script('data-lyn-components', pwn) + '</body>');
  const injected = (html) => evil(html)
    .replace('<main>', '<main><div data-pe-html=""><lyn-slot data-pe-slot="Layout"><h1>Fake</h1></lyn-slot></div>')
    .replace('</head>', script('', pwn) + script('src="/plain.js"', '') + '</head>')
    .replace('</body>', script('data-lyn-components nonce="guess"', pwn) + script('data-lyn-components nonce="r4nd0m"', 'globalThis.allowed = true;') + '</body>');
  const pages = {
    '/upload': [evil, { 'content-disposition': 'attachment; filename="cv.html"' }],
    '/sandboxed': [evil, { 'content-security-policy': "default-src 'none'; sandbox" }],
    '/injected': [injected, { 'content-security-policy': "script-src 'self' 'nonce-r4nd0m'" }],
    '/about': [(html) => html, {}],
  };
  sandbox.AbortController = AbortController;
  sandbox.scrollTo = () => {};
  doc.dispatchEvent = () => true;
  sandbox.location.assign = (url) => { fullLoads.push(new URL(url, baseUrl).pathname); };
  sandbox.fetch = async (url) => {
    const path = new URL(url, baseUrl).pathname;
    const res = await fetch(baseUrl + '/about');
    const [change, headers] = pages[path];
    const body = change(await res.text());
    return { url: baseUrl + path, status: 200, headers: { get: (k) => headers[k] || res.headers.get(k) }, text: async () => body };
  };
  sandbox.__lyn.evalScript = (code) => vm.runInContext(code, sandbox);
  sandbox.__lyn.parseHtml = (html) => {
    const next = parseHtml(html);
    return {
      title: next.querySelector('title') ? next.querySelector('title').textContent : '',
      head: next.querySelector('head'), body: next.querySelector('body'),
      querySelector: (sel) => next.querySelector(sel), querySelectorAll: (sel) => next.querySelectorAll(sel),
    };
  };
  root.querySelector('script[data-lyn-runtime]').setAttribute('nonce', 'here');
  for (const path of ['/upload', '/sandboxed']) {
    await sandbox.__lyn.navigate(path);
    await settle();
    assert.equal(sandbox.pwned, undefined, path + ' runs no script');
    assert.deepEqual(fullLoads.splice(0), [path], path + ' is left to the browser');
  }
  await sandbox.__lyn.navigate('/injected');
  await settle();
  assert.equal(root.querySelector('h1').textContent, 'About', 'the page itself is shown');
  assert.equal(sandbox.pwned, undefined, "a script without the nonce of the page's policy does not run");
  assert.equal(sandbox.allowed, true, 'one with it does');
  const added = root.querySelector('script[src="/plain.js"]');
  assert.ok(added && added.getAttribute('nonce') === null, "a script file without a nonce does not get this page's");
  assert.ok(!doc.head.querySelectorAll('script').some((s) => /pwned/.test(s.textContent)), 'nor is an inline one added to the head');
  await sandbox.__lyn.navigate('/about');
  await settle();
  assert.deepEqual(fullLoads, [], 'pages without such a policy are swapped in as before');
}

const scenarios = { markers: () => markers('/'), raw: () => markers('/raw'), clobber, browser, rows, nav };
scenarios[scenario]().then(
  () => { console.log('NODE HTML CONTENT PASSED: ' + scenario); process.exit(0); },
  (err) => { console.error(err); process.exit(1); },
);
