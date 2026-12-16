// Browser-runtime security checks (feedback #2): navigate() refuses script URLs; computed on*/srcdoc attributes
// are never applied. Usage: node test/node_security_test.mjs [runtime/lyn.js]
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import vm from 'node:vm';
import { fileURLToPath } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const file = process.argv[2] || path.join(here, '..', 'runtime', 'lyn.js');
const src = fs.readFileSync(file, 'utf8');

const visited = [];
const errors = [];
const location = {
  href: 'https://app.example/home',
  origin: 'https://app.example',
  assign(u) { visited.push(u); },
  replace(u) { visited.push(u); },
};
const document = {
  readyState: 'loading',
  addEventListener() {},
  querySelectorAll() { return []; },
  documentElement: { getAttribute() { return null; }, setAttribute() {}, removeAttribute() {} },
  head: { children: [] },
  dispatchEvent() {},
};
const ctx = {
  console: { error: (...a) => errors.push(a.join(' ')), warn() {}, log() {} },
  document, location, history: null, URL, setTimeout, clearTimeout,
};
ctx.window = ctx;
vm.createContext(ctx);
vm.runInContext(src, ctx);

// navigate(): only http(s)
for (const href of ['javascript:alert(document.domain)', ' JaVaScRiPt:alert(1)', 'java\tscript:alert(1)',
  'data:text/html,<script>alert(1)</script>', 'vbscript:msgbox(1)']) {
  ctx.__lyn.navigate(href);
}
assert.deepEqual(visited, [], 'script URLs must not be navigated to: ' + visited.join(' | '));
ctx.__lyn.navigate('/next?a=1');
ctx.__lyn.navigate('https://other.example/x');
assert.deepEqual(visited, ['https://app.example/next?a=1', 'https://other.example/x'], 'web URLs still navigate');

// applyAttr(): computed on*/srcdoc refused, literal template values kept, null removes
let applyAttr = null;
ctx.__lyn.extend('securityProbe', (internals) => { applyAttr = internals.applyAttr; return {}; });
assert.equal(typeof applyAttr, 'function', 'applyAttr is available to modules');
function el() {
  const attrs = new Map();
  return {
    attrs,
    setAttribute(n, v) { attrs.set(n, String(v)); },
    removeAttribute(n) { attrs.delete(n); },
    getAttribute(n) { return attrs.has(n) ? attrs.get(n) : null; },
    hasAttribute(n) { return attrs.has(n); },
  };
}
const a = el();
applyAttr(a, 'onclick', 'alert(1)');
applyAttr(a, 'OnMouseOver', 'alert(2)');
applyAttr(a, 'srcdoc', '<script>alert(3)</script>');
applyAttr(a, 'title', 'fine');
assert.equal(a.getAttribute('onclick'), null, 'computed onclick refused');
assert.equal(a.getAttribute('OnMouseOver'), null, 'computed mixed-case on* refused');
assert.equal(a.getAttribute('srcdoc'), null, 'computed srcdoc refused');
assert.equal(a.getAttribute('title'), 'fine', 'ordinary attributes still applied');
const b = el();
applyAttr(b, 'srcdoc', '<p>static</p>', true);
assert.equal(b.getAttribute('srcdoc'), '<p>static</p>', 'literal template srcdoc kept');
applyAttr(b, 'srcdoc', null);
assert.equal(b.getAttribute('srcdoc'), null, 'null removes the attribute');
assert.ok(errors.some((e) => e.includes('refused')), 'refusals are reported');

console.log('NODE RUNTIME SECURITY CHECKS PASSED');
