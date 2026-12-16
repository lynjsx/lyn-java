// Real browser-runtime HMR (hmr.js) E2E test against a live Lyn Java DevServer.
// Verifies: <meta name="lyn-hmr">, data-lyn-runtime, data-lyn-components, state-preserving hotSwap,
// CSS-only hot-swap, compile error overlay on 500, and automatic recovery on fix.
// Usage: node test/node_hmr_test.mjs <baseUrl> <pageFile> <cssFile>
import assert from 'node:assert/strict';
import fs from 'node:fs';
import vm from 'node:vm';
import { parseHtml, Node, Element, Text, Comment, DocumentFragment, settle } from './dom_shim.mjs';

const [baseUrl, pageFile, cssFile] = process.argv.slice(2);
if (!baseUrl || !pageFile || !cssFile) {
  console.error('Usage: node test/node_hmr_test.mjs <baseUrl> <pageFile> <cssFile>');
  process.exit(2);
}

// Add minimal outerHTML / cloneNode helpers required by nav.js mergeHead()
if (!Object.getOwnPropertyDescriptor(Element.prototype, 'outerHTML')) {
  Object.defineProperty(Element.prototype, 'outerHTML', {
    get() {
      const attrs = Array.from(this._attrs.entries()).map(([k, v]) => ` ${k}="${v}"`).join('');
      const tag = this.tagName.toLowerCase();
      return `<${tag}${attrs}>${this.textContent}</${tag}>`;
    }
  });
}
if (!Element.prototype.cloneNode) {
  Element.prototype.cloneNode = function cloneNode(deep) {
    const copy = new Element(this.tagName);
    for (const [k, v] of this._attrs.entries()) copy.setAttribute(k, v);
    if (deep) {
      for (const c of this.childNodes) {
        if (c.nodeType === 1) copy.appendChild(c.cloneNode(true));
        else if (c.nodeType === 3) copy.appendChild(new Text(c.data));
        else if (c.nodeType === 8) copy.appendChild(new Comment(c.data));
      }
    }
    return copy;
  };
}

function wrapParsedDoc(html) {
  const r = parseHtml(html);
  const titleEl = r.querySelector('title');
  return {
    title: titleEl ? titleEl.textContent : '',
    head: r.querySelector('head') || r,
    body: r.querySelector('body') || r,
    querySelector: sel => r.querySelector(sel),
    querySelectorAll: sel => r.querySelectorAll(sel),
  };
}

async function run() {
  const res = await fetch(baseUrl + '/');
  assert.equal(res.status, 200);
  const html = await res.text();
  const root = parseHtml(html);

  // Verify meta + script attributes emitted by LynProject & BrowserRuntime
  const hmrMeta = root.querySelector('meta[name="lyn-hmr"]');
  assert.ok(hmrMeta && hmrMeta.getAttribute('content') === '/_lyn/hmr', 'Page must include <meta name="lyn-hmr" content="/_lyn/hmr">');
  const allScripts = root.querySelectorAll('script');
  const extScripts = allScripts.filter(s => s.getAttribute('src'));
  assert.ok(extScripts.length >= 3, 'Dev page must load runtime scripts');
  for (const s of extScripts) {
    assert.ok(s.hasAttribute('data-lyn-runtime'), 'External runtime script missing data-lyn-runtime: ' + s.getAttribute('src'));
  }
  const compScripts = allScripts.filter(s => s.hasAttribute('data-lyn-components'));
  assert.ok(compScripts.length >= 1, 'Inline component script must carry data-lyn-components');

  let reloaded = false;
  let scrollPos = { x: 12, y: 140 };
  const hotEvents = [];

  const doc = {
    title: root.querySelector('title')?.textContent || '',
    hidden: false,
    documentElement: root.querySelector('html') || root,
    head: root.querySelector('head') || root,
    body: root.querySelector('body') || root,
    readyState: 'complete',
    querySelector: sel => root.querySelector(sel),
    querySelectorAll: sel => root.querySelectorAll(sel),
    createElement: tag => new Element(tag),
    createTextNode: txt => new Text(txt),
    createComment: data => new Comment(data),
    createDocumentFragment: () => new DocumentFragment(),
    createTreeWalker(node, whatToShow) {
      const list = [];
      const walk = n => {
        for (const c of n.childNodes) {
          if ((whatToShow === 128 && c.nodeType === 8) || (whatToShow === 0xFFFFFFFF)) list.push(c);
          walk(c);
        }
      };
      walk(node);
      let idx = -1;
      return {
        currentNode: node,
        nextNode() {
          idx++;
          if (idx >= list.length) return null;
          this.currentNode = list[idx];
          return this.currentNode;
        }
      };
    },
    addEventListener() {},
    dispatchEvent(ev) {
      if (ev && ev.type === 'lyn:hot') hotEvents.push(ev.detail);
      return true;
    },
  };

  class CustomEvent {
    constructor(type, init = {}) {
      this.type = type;
      this.detail = init.detail;
      this.cancelable = !!init.cancelable;
      this.defaultPrevented = false;
    }
  }

  const sandbox = {
    console, setTimeout, clearTimeout, setInterval, clearInterval, Promise, URL, URLSearchParams,
    queueMicrotask, Node, Element, Text, Comment, DocumentFragment, CustomEvent,
    performance: { now: () => performance.now() },
    document: doc,
    NodeFilter: { SHOW_COMMENT: 128, SHOW_ALL: 0xFFFFFFFF },
    location: {
      pathname: '/', search: '', hash: '',
      href: baseUrl + '/', origin: baseUrl,
      reload() { reloaded = true; },
      assign() {}, replace() {}
    },
    history: { state: null, pushState() {}, replaceState() {} },
    get scrollX() { return scrollPos.x; },
    get scrollY() { return scrollPos.y; },
    scrollTo(x, y) { scrollPos = { x, y }; },
    addEventListener() {},
    dispatchEvent() {},
    fetch: (u, opts) => fetch(u.startsWith('http') ? u : (baseUrl + u), opts),
    requestAnimationFrame: fn => setTimeout(fn, 0),
  };
  sandbox.window = sandbox;
  sandbox.self = sandbox;
  sandbox.globalThis = sandbox;
  const ctx = vm.createContext(sandbox);

  // Run ALL runtime scripts including hmr.js (in poll mode for deterministic hmrCheck() stepping)
  for (const sc of allScripts) {
    if (sc.getAttribute('type') === 'application/json') continue;
    const src = sc.getAttribute('src');
    if (src) {
      const jsRes = await fetch(baseUrl + src);
      assert.equal(jsRes.status, 200, 'Expected 200 for ' + src);
      if (src.includes('/hmr.js')) {
        sandbox.__lyn.hmrPoll = true;
        sandbox.__lyn.hmrInterval = 60000;
        sandbox.__lyn.parseHtml = wrapParsedDoc;
        sandbox.__lyn.evalScript = code => vm.runInContext(code, ctx, { filename: 'hmr-comp.js' });
      }
      vm.runInContext(await jsRes.text(), ctx, { filename: src });
    } else if (sc.textContent.trim()) {
      vm.runInContext(sc.textContent, ctx, { filename: 'inline.js' });
    }
  }

  await settle(60);
  // Ensure baseline fingerprint is loaded
  await sandbox.__lyn.hmrCheck();

  // 1. Click Increment twice -> count becomes 2
  const getCount = () => root.querySelector('strong').textContent.trim();
  const getHeading = () => root.querySelector('h1').textContent.trim();
  assert.equal(getHeading(), 'Counter v1');
  assert.equal(getCount(), '0');

  const btn1 = root.querySelector('button');
  await btn1.dispatchEvent({ type: 'click' });
  await btn1.dispatchEvent({ type: 'click' });
  await settle(30);
  assert.equal(getCount(), '2', 'Count should be 2 after 2 clicks');

  // 2. Edit .lynj template (v1 -> v2) -> hotSwap preserves count=2 and scroll position!
  const v1Src = fs.readFileSync(pageFile, 'utf8');
  const v2Src = v1Src.replace('Counter v1', 'Counter v2').replace('c = c + 1;', 'c = c + 10;');
  fs.writeFileSync(pageFile, v2Src, 'utf8');

  const kindCode = await sandbox.__lyn.hmrCheck();
  await settle(40);
  assert.equal(kindCode, 'code', 'hmrCheck must report code change');
  assert.equal(reloaded, false, 'HMR must hot-swap in place without location.reload()');
  assert.equal(getHeading(), 'Counter v2', 'Heading must update via HMR');
  assert.equal(getCount(), '2', 'Island state count=2 MUST be preserved across HMR!');
  assert.deepEqual(scrollPos, { x: 12, y: 140 }, 'Scroll position must be preserved');
  assert.ok(hotEvents.length >= 1, 'lyn:hot event must be dispatched');

  // Runtime scripts must still be intact in document.body
  const runtimeLeft = doc.body.querySelectorAll('script[data-lyn-runtime]');
  assert.equal(runtimeLeft.length, extScripts.length, 'All data-lyn-runtime scripts must stay in body');

  // Click button after HMR -> verifies NEW compiled handler (+10, not +1) ran via data-lyn-components!
  const btn2 = root.querySelector('button');
  await btn2.dispatchEvent({ type: 'click' });
  await settle(30);
  assert.equal(getCount(), '12', 'Updated handler (+10) must apply to preserved state (2 -> 12)');

  // 3. Edit CSS only -> reloads stylesheet href without replacing DOM or resetting state
  fs.writeFileSync(cssFile, 'body { color: #222; background: #fff; }\n', 'utf8');
  const kindCss = await sandbox.__lyn.hmrCheck();
  await settle(20);
  assert.equal(kindCss, 'css', 'hmrCheck must report css-only change');
  const linkHref = root.querySelector('link[rel="stylesheet"]').getAttribute('href');
  assert.ok(linkHref.includes('lyn-hmr='), 'Stylesheet href must be cache-busted with lyn-hmr=, got: ' + linkHref);
  assert.equal(getCount(), '12', 'CSS hot-swap must keep island state intact');

  // 4. Introduce syntax error -> hmr.js shows compile error overlay (does not crash)
  fs.writeFileSync(pageFile, 'public LynNode Counter() { return (<div><span>broken</div>); }\n', 'utf8');
  await sandbox.__lyn.hmrCheck();
  await settle(30);
  const overlay = root.querySelector('[data-lyn-hmr-overlay]');
  assert.ok(overlay, 'Compile error must display [data-lyn-hmr-overlay]');
  assert.ok(overlay.textContent.includes('Mismatched closing tag'), 'Overlay must show compile error, got: ' + overlay.textContent);

  // 5. Save fix (v3) -> overlay hides, heading updates to v3, state count=12 STILL preserved!
  const v3Src = v1Src.replace('Counter v1', 'Counter v3');
  fs.writeFileSync(pageFile, v3Src, 'utf8');
  const kindFix = await sandbox.__lyn.hmrCheck();
  await settle(40);
  assert.equal(kindFix, 'code', 'Fixing compile error must trigger code HMR');
  assert.equal(root.querySelector('[data-lyn-hmr-overlay]'), null, 'Overlay must be removed after fix');
  assert.equal(getHeading(), 'Counter v3', 'Heading must update to Counter v3 after fix');
  assert.equal(getCount(), '12', 'State count=12 must survive error overlay + recovery!');
  assert.equal(reloaded, false, 'Full page reload must never have been needed');

  console.log('NODE HMR STATE-PRESERVING + CSS + ERROR OVERLAY E2E PASSED!');
  process.exit(0);
}

run().catch(err => {
  console.error(err);
  process.exit(1);
});
