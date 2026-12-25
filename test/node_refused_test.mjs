// Clicks through each component of test/fixtures/refused as a guest and as an admin: after every click the page shows
// what the server renders for that state. Usage: node test/node_refused_test.mjs http://127.0.0.1:<port> And,Or,...
import assert from 'node:assert/strict';
import { loadPage, settle } from './dom_shim.mjs';

const [, , baseUrl, forms] = process.argv;

async function open(form, role, n, errors) {
  const { root } = await loadPage(baseUrl, `/?c=${form}&role=${role}&n=${n}`, (r, sandbox) => {
    sandbox.console = { ...console, error: (...a) => { errors.push(a.map(String).join(' ')); } };
  });
  return root;
}
const box = root => root.querySelector('[id="box"]');
/** Texts and titles */
const shown = node => node.childNodes.map(c => c.nodeType === 3 ? c.data : c.nodeType === 1 ? (c.getAttribute('title') ? `[${c.getAttribute('title')}]` : '') + shown(c) : '').join('');
const click = async (root, what) => { const b = box(root).querySelector(what); if (b) { await b.dispatchEvent({ type: 'click' }); await settle(5); } return !!b; };

let failed = 0;
for (const form of forms.split(',')) for (const role of ['guest', 'admin']) {
  const errors = [], seen = [], want = [];
  let secret = false;
  try {
    const root = await open(form, role, 0, errors);
    for (const n of [0, 1, 2, 3]) {
      if (n) await click(root, '[data-go]');
      const fresh = await open(form, role, n, errors);
      if (await click(root, '[data-h]')) await click(fresh, '[data-h]');
      seen.push(shown(box(root)));
      want.push(shown(box(fresh)));
      secret ||= seen[n].includes('TOPSECRET');
    }
    if (form !== 'HandlerFor') assert.deepEqual(seen, want); // (it adds to what it showed before)
    assert.equal(secret, role === 'admin', 'an admin sees it, a guest never does');
    assert.deepEqual(errors, []);
  } catch (e) {
    failed++;
    console.log(`FAILED ${form} (${role}): saw ${JSON.stringify(seen)}, the server shows ${JSON.stringify(want)}, errors ${JSON.stringify(errors)}\n  ${String(e && e.message || e).split('\n')[0]}`);
  }
}
if (failed) process.exit(1);
console.log('NODE REFUSED VALUES PASSED!');
