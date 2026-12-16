// Feedback #2 probe: does lyn.navigate() / Page.redirect follow script URLs? Run: node feedback/probes/navigate.cjs
const fs = require('fs');
const path = require('path');
const vm = require('vm');
const src = fs.readFileSync(path.join(__dirname, '../../runtime/lyn.js'), 'utf8');
const visited = [];
const location = {
  href: 'https://app.example/home', origin: 'https://app.example',
  assign(u) { visited.push(u); }, replace(u) { visited.push(u); },
};
const document = {
  readyState: 'loading', addEventListener() {}, querySelectorAll() { return []; },
  documentElement: { getAttribute() { return null; }, setAttribute() {}, removeAttribute() {} },
  head: { children: [] }, dispatchEvent() {},
};
const ctx = { console: { error() {}, warn() {}, log() {} }, document, location, history: null, URL, setTimeout, clearTimeout };
ctx.window = ctx;
vm.createContext(ctx);
vm.runInContext(src, ctx);
for (const href of ['javascript:alert(document.domain)', ' JaVaScRiPt:alert(1)', 'data:text/html,<script>alert(1)</script>']) {
  try { ctx.__lyn.navigate(href); } catch (e) { /* refused by throwing is fine */ }
}
const bad = visited.filter((u) => /^\s*(javascript|data|vbscript):/i.test(u));
console.log(bad.length ? `[VULNERABLE] navigate-script-url — followed ${bad.join(' | ')}` : '[ok] navigate-script-url');
