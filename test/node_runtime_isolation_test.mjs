// Browser runtime (runtime/dist) in Node, without a server: pages are served from a map. Checks two things Lyn Java
// shares with Lyn PHP:
//  - nav.js runScript(): after an SPA navigation or a hot reload, one component script that throws is reported once
//    and the scripts after it still run, so the islands after it hydrate and respond (through lyn.evalScript, and as
//    a browser runs an added <script>, whose error goes to the window's "error" event);
//  - blocks.js __pe.h / __pe.t: a <script> or <base> (any case, in SVG too) or a name that isn't a tag, from data,
//    renders nothing and is reported once per component and name; a template gets an inert <template> in its place.
// Usage: node test/node_runtime_isolation_test.mjs [section ...] (LYN_DIST: another runtime/dist to check)
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import vm from 'node:vm';
import { fileURLToPath } from 'node:url';
import { parseHtml, Node, Element, Text, Comment, DocumentFragment } from './dom_shim.mjs';

const here = path.dirname(fileURLToPath(import.meta.url));
const distDir = process.env.LYN_DIST || path.join(here, '..', 'runtime', 'dist');
const dist = (name) => fs.readFileSync(path.join(distDir, name + '.js'), 'utf8');
const SVG_NS = 'http://www.w3.org/2000/svg';
const ORIGIN = 'http://127.0.0.1:9210';
const settle = (ms = 20) => new Promise((r) => setTimeout(r, ms));

/** parseHtml, with <svg> and what is inside it as SVG elements (as a browser parses them). */
function parse(html) {
  const root = parseHtml(html);
  const mark = (n, svg) => {
    for (const c of n.childNodes) {
      if (c.nodeType !== 1) continue;
      const inSvg = svg || c.tagName === 'SVG';
      if (inSvg) c.namespaceURI = SVG_NS;
      mark(c, inSvg && c.tagName !== 'FOREIGNOBJECT');
    }
  };
  mark(root, false);
  return root;
}

function asDocument(root) {
  const title = root.querySelector('title');
  return {
    title: title ? title.textContent : '',
    head: root.querySelector('head'),
    body: root.querySelector('body'),
    querySelector: (sel) => root.querySelector(sel),
    querySelectorAll: (sel) => root.querySelectorAll(sel),
  };
}

/**
 * A page of pages (path => html) in a fresh window with the runtime modules given; its component scripts run one by
 * one as a browser runs them. { window, document, root, errors (lyn:error details), uncaught, fullLoads, pages }.
 */
function openBrowser(pages, modules, start = '/') {
  let root = parse(pages[start]);
  const errors = [];
  const uncaught = [];
  const fullLoads = [];
  const docListeners = new Map();
  const winListeners = new Map();
  const on = (map, type, fn) => { if (!map.has(type)) map.set(type, []); map.get(type).push(fn); };
  const off = (map, type, fn) => { const a = map.get(type) || []; const i = a.indexOf(fn); if (i >= 0) a.splice(i, 1); };
  class CustomEvent {
    constructor(type, init = {}) {
      this.type = type;
      this.detail = init.detail;
      this.cancelable = !!init.cancelable;
      this.defaultPrevented = false;
    }
    preventDefault() { if (this.cancelable) this.defaultPrevented = true; }
  }
  const document = {
    get documentElement() { return root.querySelector('html'); },
    get head() { return root.querySelector('head'); },
    get body() { return root.querySelector('body'); },
    title: '',
    hidden: false,
    readyState: 'complete',
    querySelector: (sel) => root.querySelector(sel),
    querySelectorAll: (sel) => root.querySelectorAll(sel),
    getElementById: (id) => root.querySelector('[id="' + id + '"]'),
    createElement: (tag) => new Element(tag),
    createElementNS: (ns, tag) => { const el = new Element(tag); el.namespaceURI = ns; return el; },
    createTextNode: (text) => new Text(text),
    createComment: (data) => new Comment(data),
    createDocumentFragment: () => new DocumentFragment(),
    createTreeWalker(node, whatToShow) {
      const list = [];
      const walk = (n) => {
        for (const c of n.childNodes) {
          if ((whatToShow === 128 && c.nodeType === 8) || whatToShow === 0xFFFFFFFF) list.push(c);
          walk(c);
        }
      };
      walk(node);
      let i = -1;
      return { currentNode: node, nextNode() { i++; return i < list.length ? (this.currentNode = list[i]) : null; } };
    },
    addEventListener: (type, fn) => on(docListeners, type, fn),
    removeEventListener: (type, fn) => off(docListeners, type, fn),
    dispatchEvent(ev) { for (const fn of [...(docListeners.get(ev.type) || [])]) fn(ev); return !ev.defaultPrevented; },
  };
  const location = {
    href: ORIGIN + start,
    origin: ORIGIN,
    get pathname() { return new URL(this.href).pathname; },
    get search() { return new URL(this.href).search; },
    get hash() { return new URL(this.href).hash; },
    assign(url) { fullLoads.push(String(url)); },
    replace(url) { fullLoads.push(String(url)); },
    reload() { fullLoads.push('reload'); },
  };
  const history = {
    state: null,
    pushState(state, _t, url) { this.state = state; if (url != null) location.href = new URL(String(url), location.href).href; },
    replaceState(state, _t, url) { this.state = state; if (url != null) location.href = new URL(String(url), location.href).href; },
  };
  const window = {
    console: { ...console, error: () => {} }, // (reports are checked through lyn:error)
    setTimeout, clearTimeout, setInterval, clearInterval, Promise, URL, URLSearchParams, AbortController, queueMicrotask,
    Node, Element, Text, Comment, DocumentFragment, CustomEvent, document, location, history,
    NodeFilter: { SHOW_COMMENT: 128, SHOW_ALL: 0xFFFFFFFF },
    performance: { now: () => performance.now() },
    scrollX: 0,
    scrollY: 0,
    scrollTo() {},
    addEventListener: (type, fn) => on(winListeners, type, fn),
    removeEventListener: (type, fn) => off(winListeners, type, fn),
    dispatchEvent(ev) {
      if (ev.type === 'lyn:error') errors.push(ev.detail);
      for (const fn of [...(winListeners.get(ev.type) || [])]) fn(ev);
      return true;
    },
    async fetch(url) {
      const u = new URL(String(url), location.href);
      const page = pages[u.pathname];
      const isJson = u.pathname === '/_lyn/hmr';
      const body = page === undefined ? 'not found' : page;
      return {
        url: u.href,
        status: page === undefined ? 404 : 200,
        ok: page !== undefined,
        headers: { get: (name) => (name.toLowerCase() === 'content-type' ? (isJson ? 'application/json' : 'text/html; charset=utf-8') : null) },
        text: async () => body,
        json: async () => JSON.parse(body),
      };
    },
  };
  window.window = window;
  window.self = window;
  window.globalThis = window;
  const ctx = vm.createContext(window);
  const run = (code, file) => vm.runInContext(code, ctx, { filename: file });

  run(dist('lyn'), 'lyn.js');
  window.__lyn.parseHtml = (html) => asDocument(parse(html));
  window.__lyn.hmrInterval = 1e9; // (hot reloads in these tests are run by hmrCheck())
  for (const m of modules) run(dist(m), m + '.js');
  // The page's own component scripts, each on its own as a browser runs them (an uncaught error goes to uncaught)
  for (const s of root.querySelectorAll('script[data-lyn-components]')) {
    try {
      run(s.textContent, 'page.js');
    } catch (err) {
      uncaught.push(err);
    }
  }
  window.__lyn.hydrateAll();
  return { window, document, errors, uncaught, fullLoads, pages, run, get root() { return root; } };
}

// As Lyn Java lays out a page: the layout's <lyn-slot>, then at the end of <body> the runtime, one script per
// component and the islands' state (outside the slot; ids i1, i2, ... on every page)
const page = (head, islands, scripts, state) => '<!DOCTYPE html><html lang="en"><head><title>T</title>'
  + '<meta name="lyn-version" content="1"><meta name="lyn-navigation" content="spa">' + head
  + '<meta name="lyn-layouts" content="Layout"></head><body><nav><a href="/">Home</a></nav>'
  + '<main><lyn-slot data-pe-slot="Layout">' + islands + '</lyn-slot></main>'
  + '<script src="/_lyn/assets/lyn.js?v=1" data-lyn-runtime></script>' + scripts + state + '</body></html>';

/** Islands First, Broken and Third (names ending in suffix), each a counter button; Broken's script is broken. */
function three(suffix, broken) {
  let islands = '';
  let scripts = '';
  let state = '';
  ['First', 'Broken', 'Third'].forEach((name, i) => {
    const id = 'i' + (i + 1);
    islands += '<div data-pe-id="' + id + '" data-pe-comp="' + name + suffix + '"><!--pe:b:1--><button>0</button><!--/pe:b:1--></div>';
    scripts += '<script data-lyn-components>' + (name === 'Broken' ? broken
      : '__lyn.register("' + name + suffix + '", { blocks: { "1": (s) => __pe.h("button", { onClick: (st) => { st.n = st.n + 1; } }, String(s.n)) } });')
      + '</script>';
    state += '<script type="application/json" data-pe-state="' + id + '">{"state":{"n":0},"props":{}}</script>';
  });
  return [islands, scripts, state];
}

/** Whether the island of comp hydrated and its button counts a click. */
async function works(b, comp) {
  const el = b.document.querySelector('[data-pe-comp="' + comp + '"]');
  if (!el || !el.__peState) return false;
  await el.querySelector('button').dispatchEvent({ type: 'click' });
  await settle();
  return el.__peState.n === 1 && el.querySelector('button').textContent === '1';
}

const failures = (b) => b.errors.map((e) => e.component + ': ' + e.where + ': ' + e.error.name);

async function brokenScriptsNavigating() {
  // A component's code that doesn't parse
  const syntaxError = (suffix) => '__lyn.register("Broken' + suffix + '", { ) });';
  const pages = {
    '/': page('', '<p>home</p>', '', ''),
    '/eval': page('', ...three('E', syntaxError('E'))),
    '/browser': page('', ...three('B', syntaxError('B'))),
  };
  const b = openBrowser(pages, ['nav', 'blocks']);
  const { window } = b;

  // Through lyn.evalScript
  window.__lyn.evalScript = (code) => b.run(code, 'nav.js');
  await window.__lyn.navigate('/eval');
  await settle();
  assert.deepEqual(b.fullLoads, [], 'swapped in place');
  assert.equal(window.location.pathname, '/eval');
  assert.deepEqual(failures(b), ['BrokenE: navigating: SyntaxError'], 'the broken script is reported once, with its component');
  assert.ok(await works(b, 'FirstE'), 'the island before it works');
  assert.ok(await works(b, 'ThirdE'), 'the island after it works');
  assert.equal(b.document.querySelector('[data-pe-comp="BrokenE"]').__peState, undefined, 'the broken one stays static');

  // As a browser runs an added <script>: its error isn't thrown to the code that added it, but fired on the window
  window.__lyn.evalScript = null;
  const body = b.document.body;
  const appendChild = body.appendChild;
  const prevented = [];
  let errorListeners = 0;
  body.appendChild = function (node) {
    const out = appendChild.call(this, node);
    if (node.tagName === 'SCRIPT' && !node.hasAttribute('type')) {
      try {
        b.run(node.textContent, 'added.js');
      } catch (error) {
        const event = { type: 'error', error, message: String(error), defaultPrevented: false, preventDefault() { this.defaultPrevented = true; } };
        window.dispatchEvent(event);
        prevented.push(event.defaultPrevented);
      }
    }
    return out;
  };
  const addEventListener = window.addEventListener;
  const removeEventListener = window.removeEventListener;
  window.addEventListener = (type, fn) => { if (type === 'error') errorListeners++; addEventListener(type, fn); };
  window.removeEventListener = (type, fn) => { if (type === 'error') errorListeners--; removeEventListener(type, fn); };
  b.errors.length = 0;
  await window.__lyn.navigate('/browser');
  await settle();
  assert.equal(window.location.pathname, '/browser');
  assert.deepEqual(failures(b), ['BrokenB: navigating: SyntaxError'], 'reported once, from the error event');
  assert.deepEqual(prevented, [true], 'and not also left to the browser as uncaught');
  assert.equal(errorListeners, 0, 'the listener is gone once the script ran');
  assert.ok(await works(b, 'FirstB'), 'the island before it works');
  assert.ok(await works(b, 'ThirdB'), 'the island after it works');

  // An error event without an error (a script from elsewhere, its details hidden) is reported too
  body.appendChild = function (node) {
    const out = appendChild.call(this, node);
    if (node.tagName === 'SCRIPT' && !node.hasAttribute('type')) window.dispatchEvent({ type: 'error', message: 'Script error.' });
    return out;
  };
  b.errors.length = 0;
  await window.__lyn.navigate('/eval');
  await settle();
  assert.deepEqual(b.errors.map((e) => e.component + ': ' + e.error.message), ['FirstE: Script error.', 'BrokenE: Script error.', 'ThirdE: Script error.']);
}

async function brokenScriptsHotReload() {
  const hmr = '<meta name="lyn-hmr" content="/_lyn/hmr">';
  const throws = 'window.__brokenRuns = (window.__brokenRuns || 0) + 1; throw new Error("broken");';
  const pages = {
    '/': page(hmr, ...three('H', '/* fine for now */')),
    '/_lyn/hmr': '{"code":"a","css":"a"}',
  };
  const b = openBrowser(pages, ['nav', 'hmr', 'blocks']);
  const { window } = b;
  window.__lyn.evalScript = (code) => b.run(code, 'hmr.js');
  await settle();
  assert.equal(window.__lyn.hmrMode(), 'poll');
  assert.deepEqual(b.errors, []);
  assert.ok(await works(b, 'FirstH'));
  pages['/'] = page(hmr, ...three('Hot', throws));
  pages['/_lyn/hmr'] = '{"code":"b","css":"a"}';
  assert.equal(await window.__lyn.hmrCheck(), 'code');
  assert.equal(window.__brokenRuns, 1);
  assert.deepEqual(b.errors.map((e) => e.component + ': ' + e.where + ': ' + e.error.message), ['null: hot reload: broken'], 'reported once');
  assert.ok(await works(b, 'FirstHot'), 'FirstHot works');
  assert.ok(await works(b, 'ThirdHot'), 'ThirdHot works');
  assert.equal(b.document.querySelector('[data-pe-comp="BrokenHot"]').__peState, undefined);
}

async function tagNamesFromData() {
  // An island whose blocks take their tag names from state, as code passing one from data could
  const tpl = JSON.stringify({ tree: ['div', {}, ['SCRIPT', {}, 'window.ran = true'], ['b', {}, 0]], parts: [[[1, 0], 2, null]] });
  const code = '__lyn.register("Port", { blocks: {'
    + ' "0": (s) => __pe.h(s.tag, null, s.text),'
    + ' "1": (s) => __pe.frag(__pe.h("b", null, "before"), __pe.h(s.tag, null, s.text), __pe.h("i", null, "after")),'
    + ' "2": (s) => (s.on ? __pe.t(' + JSON.stringify(tpl) + ', null, [s.text]) : null),'
    + ' "3": (s) => __pe.h(s.svgTag, { r: "1" }, s.text) } });';
  const island = '<div data-pe-id="pe-port" data-pe-comp="Port">'
    + '<!--pe:b:0--><p>hi</p><!--/pe:b:0--><!--pe:b:1--><b>before</b><p>hi</p><i>after</i><!--/pe:b:1-->'
    + '<!--pe:b:2--><!--/pe:b:2--><svg><!--pe:b:3--><circle>hi</circle><!--/pe:b:3--></svg></div>';
  const state = '<script type="application/json" data-pe-state="pe-port">{"state":{"tag":"p","text":"hi","on":false,"svgTag":"circle"},"props":{}}</script>';
  const b = openBrowser({ '/': page('', island, '<script data-lyn-components>' + code + '</script>', state) }, ['blocks']);
  const { window, document } = b;
  // Every element the runtime makes, by tag name
  const made = [];
  const createElement = document.createElement;
  const createElementNS = document.createElementNS;
  document.createElement = (t) => { made.push(String(t).toLowerCase()); return createElement(t); };
  document.createElementNS = (ns, t) => { made.push(String(t).toLowerCase()); return createElementNS(ns, t); };

  const el = document.querySelector('[data-pe-comp="Port"]');
  const P = el.__peState;
  const reports = () => b.errors.map((e) => e.component + ': ' + e.where);
  const tags = (node = el) => node.childNodes.filter((n) => n.nodeType === 1).flatMap((c) => [c.tagName.toLowerCase(), ...tags(c)]);
  assert.ok(P, 'the island hydrated');
  assert.deepEqual(b.errors, []);
  assert.deepEqual(tags(), ['p', 'b', 'p', 'i', 'svg', 'circle']);

  P.tag = 'script';
  P.text = 'window.ran = true';
  await settle();
  assert.deepEqual(tags(), ['b', 'i', 'svg', 'circle'], 'a <script> from data renders nothing; what is around it stays');
  assert.deepEqual(reports(), ['Port: rendering <script>'], 'reported once');
  for (const tag of ['SCRIPT', 'ScRiPt']) {
    P.tag = tag;
    P.text = 'window.ran = "' + tag + '"';
    await settle();
    assert.deepEqual(tags(), ['b', 'i', 'svg', 'circle'], 'in any case');
  }
  assert.equal(b.errors.length, 1, 'still reported once');

  P.tag = 'base';
  P.text = '';
  await settle();
  assert.deepEqual(tags(), ['b', 'i', 'svg', 'circle'], 'nor a <base>');
  P.tag = '#node';
  await settle();
  P.tag = 42;
  await settle();
  P.tag = '';
  await settle();
  assert.deepEqual(tags(), ['b', 'i', 'svg', 'circle'], 'nor what is not a tag name');

  // In an <svg>, where a script is an SVG element that runs as well
  P.svgTag = 'script';
  await settle();
  P.svgTag = 'svg:script';
  await settle();
  assert.deepEqual(tags(), ['b', 'i', 'svg']);

  // A template that holds one: it keeps its shape, with an inert <template> where the script was
  P.on = true;
  P.text = 'hole';
  await settle();
  const div = el.querySelector('div');
  assert.deepEqual(div.childNodes.map((n) => n.tagName.toLowerCase()), ['template', 'b']);
  assert.equal(div.querySelector('b').textContent, 'hole', "the template's values still go where they belong");

  // The island goes on working
  P.tag = 'p';
  P.text = 'back';
  P.svgTag = 'circle';
  await settle();
  assert.deepEqual(tags(), ['p', 'b', 'p', 'i', 'div', 'template', 'b', 'svg', 'circle']);
  assert.equal(el.querySelector('p').textContent, 'back');
  assert.ok(!made.includes('script') && !made.includes('base') && !made.includes('svg:script'), 'no such element was ever made: ' + made.join(','));
  assert.equal(window.ran, undefined);
  assert.deepEqual(reports(), [
    'Port: rendering <script>', 'Port: rendering <base>', 'Port: rendering <#node>', 'Port: rendering <42>', 'Port: rendering <svg:script>',
  ], 'each refused name once (any case; 42 and "" are both no name)');
  assert.ok(/could run data as code/.test(b.errors[0].error.message));
  assert.ok(/not a tag name/.test(b.errors[2].error.message));
}

async function run() {
  const sections = { brokenScriptsNavigating, brokenScriptsHotReload, tagNamesFromData };
  const only = process.argv.slice(2);
  for (const [name, section] of Object.entries(sections)) if (!only.length || only.includes(name)) await section();
  console.log('NODE RUNTIME ISOLATION PASSED!');
  process.exit(0);
}

run().catch((err) => {
  console.error(err);
  process.exit(1);
});
