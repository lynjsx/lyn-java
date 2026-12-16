// Browser-runtime security checks (feedback #2, common hardening): navigate() refuses script URLs and, for
// Page.redirect (sameOrigin), other origins; computed on*/srcdoc attributes are never applied; srcset URLs are
// checked; "__proto__" keys from data never reach Object.prototype. Usage: node test/node_security_test.mjs [runtime/lyn.js]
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
// H-09: Page.redirect compiles to navigate(x, { sameOrigin: true }): another origin is refused, this one works
visited.length = 0;
ctx.__lyn.navigate('https://evil.example/phish', { replace: true, sameOrigin: true });
ctx.__lyn.navigate('//evil.example/phish', { replace: true, sameOrigin: true });
assert.deepEqual(visited, [], 'sameOrigin navigation to another origin refused: ' + visited.join(' | '));
ctx.__lyn.navigate('/dashboard', { replace: true, sameOrigin: true });
assert.deepEqual(visited, ['https://app.example/dashboard'], 'sameOrigin navigation within the app works');

let applyAttr = null;
let reactive = null;
ctx.__lyn.extend('securityProbe', (internals) => { applyAttr = internals.applyAttr; reactive = internals.reactive; return {}; });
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

// H-25: srcset candidates are checked like src
const img = el();
applyAttr(img, 'srcset', 'a.png 1x, javascript:alert(1) 2x');
assert.equal(img.getAttribute('srcset'), '', 'srcset with a script URL is emptied');
applyAttr(img, 'srcset', '/a.png 1x, /b.png 2x');
assert.equal(img.getAttribute('srcset'), '/a.png 1x, /b.png 2x', 'ordinary srcset kept');

// H-26: prototype pollution through data keys (values made inside the runtime's realm, like real page data)
const php = ctx.__pe.php;
const mk = (js) => vm.runInContext('(' + js + ')', ctx);
const polluted = () => vm.runInContext('({}).polluted', ctx) ?? ({}).polluted;
php.put(mk('{}'), ['__proto__', 'polluted'], 'yes');
assert.equal(polluted(), undefined, 'php.put through __proto__ must not pollute Object.prototype');
const m = php.put(mk('{}'), ['__proto__'], 'v');
assert.equal(Object.getPrototypeOf(m), vm.runInContext('Object.prototype', ctx), 'a __proto__ key never replaces the prototype');
assert.equal(Object.prototype.hasOwnProperty.call(m, '__proto__'), true, '__proto__ stays a plain own key');
php.put(mk('[]'), ['constructor', 'prototype', 'polluted'], 'yes');
assert.equal(polluted(), undefined, 'constructor.prototype path must not pollute');
php.add(mk('{}'), mk('JSON.parse(\'{"__proto__": {"polluted": "yes"}}\')'));
assert.equal(polluted(), undefined, 'php.add with a __proto__ key must not pollute');
const state = reactive(mk('{ x: {} }'), () => {});
try { state.x.__proto__.polluted = 'yes'; } catch (e) { /* undefined.__proto__: refused is fine too */ }
assert.equal(polluted(), undefined, 'reactive state: x.__proto__ is not Object.prototype');
state.x['__proto__'] = mk('{ polluted: "yes" }');
assert.equal(polluted(), undefined, 'reactive state: writing __proto__ stays an own key');
assert.equal(vm.runInContext('Object.prototype', ctx).polluted, undefined, 'context prototype untouched');

console.log('NODE RUNTIME SECURITY CHECKS PASSED');
