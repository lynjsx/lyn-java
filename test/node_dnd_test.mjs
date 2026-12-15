// Real browser-runtime hydration + HTML5 Drag-and-Drop E2E test against a live Lyn Java DevServer.
// Usage: node test/node_dnd_test.mjs http://127.0.0.1:<port>
import assert from 'node:assert/strict';
import vm from 'node:vm';

const baseUrl = process.argv[2];
if (!baseUrl) {
  console.error('Usage: node test/node_dnd_test.mjs <baseUrl>');
  process.exit(2);
}

// Minimal standards-faithful DOM sufficient for runtime/lyn.js + blocks.js + server.js + live.js + call.js + nav.js
class Node {
  constructor(nodeType, nodeName) {
    this.nodeType = nodeType;
    this.nodeName = nodeName;
    this.parentNode = null;
    this.childNodes = [];
  }
  get nextSibling() {
    if (!this.parentNode) return null;
    const i = this.parentNode.childNodes.indexOf(this);
    return i >= 0 && i + 1 < this.parentNode.childNodes.length ? this.parentNode.childNodes[i + 1] : null;
  }
  get previousSibling() {
    if (!this.parentNode) return null;
    const i = this.parentNode.childNodes.indexOf(this);
    return i > 0 ? this.parentNode.childNodes[i - 1] : null;
  }
  get firstChild() { return this.childNodes[0] || null; }
  get lastChild() { return this.childNodes[this.childNodes.length - 1] || null; }
  appendChild(child) { return this.insertBefore(child, null); }
  insertBefore(child, ref) {
    if (child.nodeType === 11) {
      for (const c of [...child.childNodes]) this.insertBefore(c, ref);
      return child;
    }
    if (child.parentNode) child.parentNode.removeChild(child);
    child.parentNode = this;
    const idx = ref ? this.childNodes.indexOf(ref) : -1;
    if (idx >= 0) this.childNodes.splice(idx, 0, child);
    else this.childNodes.push(child);
    return child;
  }
  removeChild(child) {
    const idx = this.childNodes.indexOf(child);
    if (idx >= 0) {
      this.childNodes.splice(idx, 1);
      child.parentNode = null;
    }
    return child;
  }
  remove() { if (this.parentNode) this.parentNode.removeChild(this); }
}

class Text extends Node {
  constructor(data) { super(3, '#text'); this._data = String(data); }
  get nodeValue() { return this._data; }
  set nodeValue(v) { this._data = String(v); }
  get data() { return this._data; }
  set data(v) { this._data = String(v); }
  get textContent() { return this._data; }
  set textContent(v) { this._data = String(v); }
}

class Comment extends Node {
  constructor(data) { super(8, '#comment'); this.data = String(data); }
  get nodeValue() { return this.data; }
}

class DocumentFragment extends Node {
  constructor() { super(11, '#document-fragment'); }
}

class Element extends Node {
  constructor(tag) {
    super(1, tag.toUpperCase());
    this.tagName = tag.toUpperCase();
    this._attrs = new Map();
    this._listeners = new Map();
    this.style = {};
    this.value = '';
    this.checked = false;
    this.disabled = false;
  }
  setAttribute(k, v) {
    const kl = k.toLowerCase();
    this._attrs.set(kl, String(v));
    if (kl === 'value') this.value = String(v);
  }
  getAttribute(k) { const kl = k.toLowerCase(); return this._attrs.has(kl) ? this._attrs.get(kl) : null; }
  hasAttribute(k) { return this._attrs.has(k.toLowerCase()); }
  removeAttribute(k) { this._attrs.delete(k.toLowerCase()); }
  get className() { return this.getAttribute('class') || ''; }
  set className(v) { this.setAttribute('class', v); }
  get dataset() {
    const self = this;
    return new Proxy({}, {
      get(_, prop) {
        const attr = 'data-' + String(prop).replace(/[A-Z]/g, m => '-' + m.toLowerCase());
        return self.getAttribute(attr) ?? undefined;
      }
    });
  }
  get textContent() {
    return this.childNodes.map(c => c.nodeType === 8 ? '' : c.textContent).join('');
  }
  set textContent(v) {
    this.childNodes = [];
    if (v !== '' && v != null) this.appendChild(new Text(v));
  }
  addEventListener(type, fn) {
    const k = type.toLowerCase();
    if (!this._listeners.has(k)) this._listeners.set(k, []);
    this._listeners.get(k).push(fn);
  }
  removeEventListener(type, fn) {
    const arr = this._listeners.get(type.toLowerCase());
    if (!arr) return;
    const i = arr.indexOf(fn);
    if (i >= 0) arr.splice(i, 1);
  }
  async dispatchEvent(ev) {
    ev.target = ev.target || this;
    ev.currentTarget = this;
    ev.preventDefault = ev.preventDefault || (() => { ev.defaultPrevented = true; });
    ev.stopPropagation = ev.stopPropagation || (() => {});
    const arr = this._listeners.get(ev.type.toLowerCase()) || [];
    for (const fn of [...arr]) {
      await fn.call(this, ev);
    }
  }
  matches(sel) {
    for (const part of sel.split(',')) {
      let s = part.trim();
      if (!s) continue;
      let ok = true;
      const tagM = s.match(/^([a-z0-9_-]+)/i);
      if (tagM) {
        if (this.tagName !== tagM[1].toUpperCase()) ok = false;
        s = s.slice(tagM[0].length);
      }
      const attrRe = /\[([a-z0-9_-]+)(?:="([^"]*)")?\]/gi;
      let matchedLen = 0, m;
      while (ok && (m = attrRe.exec(s))) {
        matchedLen += m[0].length;
        if (m[2] !== undefined) {
          if (this.getAttribute(m[1]) !== m[2]) ok = false;
        } else {
          if (!this.hasAttribute(m[1])) ok = false;
        }
      }
      if (ok && matchedLen === s.length) return true;
    }
    return false;
  }
  closest(sel) {
    let cur = this;
    while (cur && cur.nodeType === 1) {
      if (cur.matches(sel)) return cur;
      cur = cur.parentNode;
    }
    return null;
  }
  contains(node) {
    let cur = node;
    while (cur) {
      if (cur === this) return true;
      cur = cur.parentNode;
    }
    return false;
  }
  get attributes() {
    return Array.from(this._attrs.entries(), ([name, value]) => ({ name, value }));
  }
  get children() { return this.childNodes.filter(c => c.nodeType === 1); }
  querySelectorAll(sel) {
    const out = [];
    const walk = n => {
      for (const c of n.childNodes) {
        if (c.nodeType === 1) {
          if (c.matches(sel)) out.push(c);
          walk(c);
        }
      }
    };
    walk(this);
    return out;
  }
  querySelector(sel) { return this.querySelectorAll(sel)[0] || null; }
}

// Lightweight HTML parser building Element/Text/Comment tree from SSR HTML
function parseHtml(html) {
  const root = new Element('document');
  const stack = [root];
  const voidTags = new Set(['meta','link','input','br','hr','img','area','base','col','embed','param','source','track','wbr']);
  let i = 0;
  while (i < html.length) {
    if (html.startsWith('<!DOCTYPE', i) || html.startsWith('<!doctype', i)) {
      const gt = html.indexOf('>', i);
      i = gt >= 0 ? gt + 1 : html.length;
      continue;
    }
    if (html.startsWith('<!--', i)) {
      const end = html.indexOf('-->', i + 4);
      const data = end >= 0 ? html.slice(i + 4, end) : '';
      stack[stack.length - 1].appendChild(new Comment(data));
      i = end >= 0 ? end + 3 : html.length;
      continue;
    }
    if (html[i] === '<') {
      if (html[i + 1] === '/') {
        const gt = html.indexOf('>', i);
        const closeTag = html.slice(i + 2, gt).trim().toUpperCase();
        while (stack.length > 1 && stack[stack.length - 1].tagName !== closeTag) stack.pop();
        if (stack.length > 1) stack.pop();
        i = gt + 1;
        continue;
      }
      const m = html.slice(i).match(/^<([a-zA-Z][a-zA-Z0-9-]*)/);
      if (m) {
        const tag = m[1];
        const el = new Element(tag);
        let j = i + m[0].length;
        let selfClose = false;
        while (j < html.length) {
          while (j < html.length && /\s/.test(html[j])) j++;
          if (html.startsWith('/>', j)) { selfClose = true; j += 2; break; }
          if (html[j] === '>') { j++; break; }
          const am = html.slice(j).match(/^([a-zA-Z0-9_:-]+)(?:\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+)))?/);
          if (!am) { j++; continue; }
          const val = am[2] ?? am[3] ?? am[4] ?? '';
          el.setAttribute(am[1], val.replace(/&quot;/g, '"').replace(/&amp;/g, '&').replace(/&lt;/g, '<').replace(/&gt;/g, '>'));
          j += am[0].length;
        }
        stack[stack.length - 1].appendChild(el);
        const tl = tag.toLowerCase();
        if (tl === 'script' || tl === 'style') {
          const closeRe = new RegExp('</' + tl + '\\s*>', 'i');
          const rest = html.slice(j);
          const cm = closeRe.exec(rest);
          const body = cm ? rest.slice(0, cm.index) : rest;
          if (body) el.appendChild(new Text(body));
          i = cm ? j + cm.index + cm[0].length : html.length;
          continue;
        }
        if (!selfClose && !voidTags.has(tl)) stack.push(el);
        i = j;
        continue;
      }
    }
    const nextLt = html.indexOf('<', i);
    const txt = nextLt >= 0 ? html.slice(i, nextLt) : html.slice(i);
    if (txt) stack[stack.length - 1].appendChild(new Text(txt));
    i = nextLt >= 0 ? nextLt : html.length;
  }
  return root;
}

async function run() {
  const res = await fetch(baseUrl + '/');
  assert.equal(res.status, 200);
  const html = await res.text();
  const root = parseHtml(html);

  const historyCalls = [];
  const doc = {
    title: '',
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
    dispatchEvent() {},
    CustomEvent: class CustomEvent { constructor(type, init = {}) { this.type = type; this.detail = init.detail; } },
  };

  const sandbox = {
    console, setTimeout, clearTimeout, setInterval, clearInterval, Promise, URL, URLSearchParams,
    queueMicrotask, Node, Element, Text, Comment, DocumentFragment,
    document: doc,
    NodeFilter: { SHOW_COMMENT: 128, SHOW_ALL: 0xFFFFFFFF },
    location: { pathname: '/', search: '', hash: '', href: baseUrl + '/', origin: baseUrl },
    history: {
      state: null,
      pushState(st, t, url) {
        this.state = st;
        if (url != null) {
          const u = new URL(String(url), baseUrl);
          historyCalls.push({ kind: 'push', url: u.pathname + u.search });
          sandbox.location.href = u.href;
          sandbox.location.pathname = u.pathname;
          sandbox.location.search = u.search;
        }
      },
      replaceState(st, t, url) {
        this.state = st;
        if (url != null) {
          const u = new URL(String(url), baseUrl);
          historyCalls.push({ kind: 'replace', url: u.pathname + u.search });
          sandbox.location.href = u.href;
          sandbox.location.pathname = u.pathname;
          sandbox.location.search = u.search;
        }
      }
    },
    addEventListener() {},
    dispatchEvent() {},
    CustomEvent: class CustomEvent { constructor(type, init = {}) { this.type = type; this.detail = init.detail; } },
    fetch: (u, opts) => fetch(u.startsWith('http') ? u : (baseUrl + u), opts),
    EventSource: class FakeEventSource { constructor() {} addEventListener() {} close() {} },
    requestAnimationFrame: fn => setTimeout(fn, 0),
  };
  sandbox.window = sandbox;
  sandbox.self = sandbox;
  sandbox.globalThis = sandbox;
  const ctx = vm.createContext(sandbox);

  // Execute external runtime scripts (except hmr.js which polls forever) then inline component scripts
  const scripts = root.querySelectorAll('script');
  for (const sc of scripts) {
    if (sc.getAttribute('type') === 'application/json') continue;
    const src = sc.getAttribute('src');
    if (src) {
      if (src.includes('/hmr.js')) continue;
      const jsRes = await fetch(baseUrl + src);
      assert.equal(jsRes.status, 200, 'Expected 200 for ' + src);
      vm.runInContext(await jsRes.text(), ctx, { filename: src });
    } else if (sc.textContent.trim()) {
      vm.runInContext(sc.textContent, ctx, { filename: 'inline.js' });
    }
  }

  // Trigger hydration
  assert.ok(sandbox.__lyn, '__lyn runtime must exist');
  if (typeof sandbox.__lyn.hydrate === 'function') sandbox.__lyn.hydrate();
  await new Promise(r => setTimeout(r, 40));

  // Verify initial DOM has task t4 inside todo column and NOT in done column
  const findCol = col => root.querySelectorAll('div').find(d => d.getAttribute('data-col') === col);
  const todoCol = findCol('todo');
  const doneCol = findCol('done');
  assert.ok(todoCol && doneCol, 'todo and done columns must exist');
  const cardT4 = todoCol.querySelectorAll('article').find(a => a.getAttribute('data-task-id') === 't4');
  assert.ok(cardT4, 't4 must start in todo column');

  // Execute real HTML5 Drag-and-Drop: dragstart on t4 -> dragover on done -> drop on done!
  await cardT4.dispatchEvent({ type: 'dragstart' });
  await doneCol.dispatchEvent({ type: 'dragover' });
  assert.ok(doneCol.className.includes('drag-over'), 'done column should highlight with drag-over');
  await doneCol.dispatchEvent({ type: 'drop' });
  await new Promise(r => setTimeout(r, 80));

  // Re-query columns after reactive re-render
  const todoAfter = findCol('todo');
  const doneAfter = findCol('done');
  assert.equal(
    todoAfter.querySelectorAll('article').find(a => a.getAttribute('data-task-id') === 't4'),
    undefined,
    't4 must no longer be in todo column after drop'
  );
  assert.ok(
    doneAfter.querySelectorAll('article').find(a => a.getAttribute('data-task-id') === 't4'),
    't4 must appear in done column after drop'
  );

  // Confirm live Java server persisted the move!
  const statsRes = await fetch(baseUrl + '/api/stats');
  const stats = await statsRes.json();
  assert.equal(stats.done, 2, 'Live Java server /api/stats must show done=2');
  assert.equal(stats.todo, 0, 'Live Java server /api/stats must show todo=0');

  // Test shallow URL filter click ("HIGH")
  const highBtn = root.querySelectorAll('button').find(b => b.textContent.trim() === 'HIGH');
  assert.ok(highBtn, 'HIGH filter button must exist');
  await highBtn.dispatchEvent({ type: 'click' });
  await new Promise(r => setTimeout(r, 40));
  assert.ok(historyCalls.some(h => h.url === '/?priority=high'), 'Shallow filter must push /?priority=high');
  assert.ok(doc.title.includes('(2)'), 'Reactive Page.title must update to filtered count (2), got: ' + doc.title);

  console.log('NODE HYDRATION + HTML5 DRAG-AND-DROP + FILTER E2E PASSED!');
  process.exit(0);
}

run().catch(err => {
  console.error(err);
  process.exit(1);
});
