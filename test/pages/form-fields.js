// Runs one case of FormFieldsTest in jsdom: a served page with selects and textareas inside and outside of blocks.
//
//   node test/pages/form-fields.js <page.html> <case>
'use strict';
const assert = require('node:assert');
const { JSDOM, VirtualConsole } = require('jsdom');
const [file, name] = process.argv.slice(2);
const html = require('node:fs').readFileSync(file, 'utf8');

const SELECTS = ['alone', 'pick', 'in'];
const AREAS = ['note', 'filled', 'row-1', 'row-2'];

/** Opens the page; before($) is the visitor, who comes before the scripts. */
async function open(before = () => {}, scripts = true) {
  const errors = [];
  const say = new VirtualConsole();
  for (const type of ['jsdomError', 'error', 'warn']) say.on(type, (...all) => errors.push(all.map(String).join(' ')));
  const code = [];
  const page = html.replace(/<script(?![^>]*\bsrc=)([^>]*)>([\s\S]*?)<\/script>/g, (all, attrs, js) => {
    if (/type="(?!text\/javascript|module)/.test(attrs)) return all; // data
    code.push(js);
    return '';
  });
  const win = new JSDOM(page, { url: 'http://localhost/', runScripts: 'outside-only', virtualConsole: say }).window;
  Object.assign(win, { matchMedia: () => ({ matches: false, addEventListener() {} }), scrollTo() {} });
  const $ = (id) => {
    const el = win.document.getElementById(id);
    assert.ok(el, 'on the page: ' + id);
    return el;
  };
  before($);
  if (scripts) for (const js of code) win.eval(js);
  if (win.document.readyState === 'loading') await new Promise((done) => win.document.addEventListener('DOMContentLoaded', done));
  const settle = () => new Promise((done) => setTimeout(done, 5));
  return { $, errors, settle, click: async (id) => { $(id).click(); await settle(); } };
}

const values = ($, ids) => ids.map((id) => $(id).value);
const all = (value, ids) => ids.map(() => value);

const cases = {
  // Without any script, or before they have loaded
  async served() {
    const p = await open(undefined, false);
    assert.deepStrictEqual(values(p.$, SELECTS), all('b', SELECTS));
    assert.deepStrictEqual(values(p.$, AREAS), all('\nfirst', AREAS), 'its first line break too');
    return p;
  },

  async untouched() {
    const p = await open();
    for (let i = 0; i < 2; i++) {
      assert.deepStrictEqual(values(p.$, SELECTS), all('b', SELECTS));
      assert.deepStrictEqual(values(p.$, AREAS), all('\nfirst', AREAS), 'the scripts don\'t empty it');
      await p.click('more');
    }
    assert.strictEqual(p.$('filled').defaultValue, '\nfirst', 'what a form\'s reset brings back');
    return p;
  },

  async typed() {
    const p = await open(($) => { for (const id of AREAS) $(id).value = 'typed'; });
    assert.deepStrictEqual(values(p.$, AREAS), all('typed', AREAS), 'before the scripts ran');
    return p;
  },

  async changed() {
    const p = await open();
    await p.click('a');
    assert.deepStrictEqual(values(p.$, SELECTS), ['b', 'a', 'a'], 'the ones of the state change');
    assert.deepStrictEqual(values(p.$, AREAS), all('new', AREAS));
    return p;
  },
};

cases[name]().then((p) => {
  assert.deepStrictEqual(p.errors, []);
  console.log(name + ': ok');
  process.exit(0);
}).catch((e) => {
  console.log(e && e.stack || String(e));
  process.exit(1);
});
