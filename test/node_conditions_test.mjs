// Browser E2E for if/else in components (docs/components.md, "Conditions: if"), against a live DevServer serving
// test/fixtures/conditions. Each component is rendered for a guest and an admin; #box shows a text, then another after
// each click on [data-go]. Usage: node test/node_conditions_test.mjs http://127.0.0.1:<port> [component]
import assert from 'node:assert/strict';
import { loadPage, settle } from './dom_shim.mjs';

const [, , baseUrl, only] = process.argv;
if (!baseUrl) {
  console.error('Usage: node test/node_conditions_test.mjs <baseUrl>');
  process.exit(2);
}

const same = (texts, titles) => [{ texts, titles }, { texts, titles }];
const each = (guest, admin, guestTitles, adminTitles) => [{ texts: guest, titles: guestTitles }, { texts: admin, titles: adminTitles }];

const CASES = {
  ValElseIf: same(['zero', 'one', 'many', 'many']),
  ValDefault: same(['none!', 'somex1!', 'somex2x2?']),
  ValTwice: same(['a0 b0 b0|a0 11', 'a1 b1+ b1+|a1 12', 'a2 b2+ b2+|a2 13']),
  ValMarkup: same(['go', 'goone', 'go2 times', 'go3 times']),
  ValHandler: same(['-', 'even', 'odd', 'even']),
  ValServer: same(['-', 'more3102', 'more3102']),
  ValTernary: same(['big0', 'big1!', 'big2']),
  ValLambda: same(['1kg2kg', '1lb2lb']),
  ValTitle: same(['0', '1', '2'], ['none', 'one', 'many']),
  ValAssigned: same(['few', 'few! xy', 'few!! xy']),
  ValCast: same(['c2', 'n3', 'n4']),
  ValContext: same(['plain/light', 'day1/light', 'day2/light', 'night/dark', 'night/dark', 'night/dark']),
  ValParens: each(['yes-b', 'no-a', 'yes-a'], ['no-b', 'no-b', 'no-b']),
  RetEarly: same(['closed', 'open', 'closed', 'open']),
  RetBoth: same(['zero', 'onemore', 'two', 'zero', 'onemore']),
  RetNull: same(['n is 0', 'n is 1', '']),
  RetTernary: same(['closed', 'open', 'closed']),
  RetProp: each(['guest 0', 'guest 1', 'guest 2'], ['admin 0', 'admin 10', 'admin 20']),
  RetPropTernary: each(['guest 0', 'guest 1', 'guest 2'], ['admin 0', 'admin 10', 'admin 20']),
  RetSwitch: same(['at 2: 0', 'at 2: 2', 'at 2: 4']),
  RetStatic: each(['hello guest'], ['hello admin']),
  SdGuard: each(['Ann may not enter', 'Ann may not look', 'Ann may not enter'], ['open', 'TOPSECRET', 'open']),
  SdValue: each(['guest 0', 'guest 1', 'many 2'], ['TOPSECRET 0', 'TOPSECRET 1', 'many 2']),
  SdChoice: each(['guest0', 'guest1'], ['TOPSECRET0', 'TOPSECRET1']),
  SdStateFirst: each(['open', 'nothing here', 'open'], ['open', 'TOPSECRET', 'open']),
  SdAdminFirst: each(['open', 'nothing here', 'open'], ['open', 'TOPSECRET', 'open']),
  SdOperand: each(['locked', 'locked'], ['locked', 'unlocked']),
  SdOr: each(['closed 0', 'closed 0'], ['TOPSECRET', 'closed 1', 'TOPSECRET']),
  SdInner: each(['open', 'for guests', 'open'], ['open', 'TOPSECRET', 'open']),
  SdMarkup: each(['Ann 0', 'Ann 1'], ['TOPSECRET 0', 'TOPSECRET 1']),
  // (a handler's n++ comes first, so word is the one for the new n)
  SdHandler: each(['-', 'guest1', 'guest2'], ['-', 'TOPSECRET1', 'TOPSECRET2']),
  SdPage: each(['denied 0', 'denied 1', 'denied 2'], ['TOPSECRET 0', 'TOPSECRET 1', 'TOPSECRET 2'],
    Array(3).fill('Lyn Java App'), ['TOPSECRET 0', 'TOPSECRET 1', 'TOPSECRET 2']),
  SdTitle: same(['low', 'low', 'high', 'low'], ['none', 'one', 'none', 'none']), // (no Page.title while high: the page's own),
  SdState: each(['guest 0', 'guest 1'], ['TOPSECRET', 'TOPSECRET1']),
  SeLocal: each(['hidden 0', 'hidden 1', 'hidden 2'], ['hidden 0', 'TOPSECRET 1', 'TOPSECRET 2']),
  SeHide: each(['hidden 0', 'hidden 1', 'hidden 2'], ['hidden 0', 'TOPSECRET 1', 'TOPSECRET 2']),
  SeNot: each(['hidden 0', 'hidden 1', 'hidden 2'], ['hidden 0', 'TOPSECRET 1', 'TOPSECRET 2']),
  SeNested: each(['hidden 0', 'hidden 1', 'hidden 2'], ['hidden 0', 'TOPSECRET 1', 'TOPSECRET 2']),
  SeIf: each(['hidden 0', 'hidden 1', 'hidden 2'], ['hidden 0', 'TOPSECRET 1', 'TOPSECRET 2']),
  SeTernary: each(['hidden 0', 'hidden 1', 'hidden 2'], ['hidden 0', 'TOPSECRET 1', 'TOPSECRET 2']),
  SeInner: each(['hidden 0', 'hidden 1', 'hidden 2'], ['hidden 0', 'TOPSECRET 1', 'TOPSECRET 2']),
  SeShown: each(['no 0', 'no 1'], ['right 0', 'right 1']),
  SeBehind: each(['hidden 0', 'no', 'hidden 0'], ['hidden 0', 'TOPSECRET 1']),
  SfEquals: each(['0 - - - - - -', '1 - - - - - -', '2 - - - - - -'], ['0 - - - - - -', '1 TOPSECRET TOPSECRET TOPSECRET TOPSECRET TOPSECRET -', '2 TOPSECRET TOPSECRET TOPSECRET TOPSECRET TOPSECRET TOPSECRET']),
  SfAssign: each(['0 - - - - false', '1 - - - - false', '2 - - - - false'], ['0 - - - - false', '1 TOPSECRET TOPSECRET TOPSECRET - true', '2 TOPSECRET TOPSECRET TOPSECRET TOPSECRET true']),
  SfEager: each(['0 - - - - false', '1 - - - - false', '2 - - - - false'], ['0 - - - - false', '1 TOPSECRET TOPSECRET TOPSECRET TOPSECRET true', '2 TOPSECRET TOPSECRET TOPSECRET TOPSECRET true']),
  SfNull: each(['0 - - - - -', '1 - - - - -', '2 - - - - -'], ['0 TOPSECRET TOPSECRET - TOPSECRET -', '1 TOPSECRET TOPSECRET TOPSECRET TOPSECRET TOPSECRET', '2 TOPSECRET TOPSECRET TOPSECRET TOPSECRET TOPSECRET']),
  SfChosen: each(['0 - -', 'no', '0 - -'], ['0 TOPSECRET -', '1 TOPSECRET TOPSECRET', '2 - TOPSECRET']),
  SfParam: each(['0 - -', '1 - -', '2 - -'], ['0 TOPSECRET TOPSECRET', '1 TOPSECRET TOPSECRET', '2 - -']),
  SgTwice: each(['zero', 'denied 1', 'denied 2'], ['zero', 'TOPSECRET 1', 'TOPSECRET 2']),
  SgElse: each(['zero', 'denied 1', 'denied 2'], ['zero', 'TOPSECRET 1', 'TOPSECRET 2']),
  SgValue: each(['0 - no no', '1 denied no no', '2 denied no no'], ['0 - no TOPSECRET', '1 TOPSECRET yes -', '2 TOPSECRET no TOPSECRET']),
  SgNested: each(['- 0', 'denied 1', 'denied 2'], ['- 0', 'TOPSECRET 1', 'TOPSECRET 2']),
  SgLocal: each(['zero', 'denied 1', 'denied 2'], ['zero', 'TOPSECRET 1', 'TOPSECRET 2']),
  SgOpposite: each(['0 ok -', 'denied 1', 'denied 2'], ['0 ok -', '1 TOPSECRET TOPSECRET', '2 TOPSECRET TOPSECRET']),
  SgOther: each(['- one -', 'guest one two', 'guest two two', 'end two', '- one two'], ['- one -', '- one two', '- two two', 'end two', '- one two']),
  SfUnknown: each(['0 set set other true', '1 null null other other'], ['0 set set other true', '1 set null other other']),
  SfVar: same(['2 few false', '1 few true', '1 many false']),
  CsIfElse: same(['low 0', 'low 1', 'high 2', 'high 3']),
  CsChain: same(['starta2b2', 'over 4a4b4', 'over 6a6b6']),
  CsNone: each(['guest 0', 'guest 1'], ['boss 0', 'boss 1']),
  ShState: each(['guest 0', 'guest 1', 'many 2'], ['TOPSECRET 0', 'TOPSECRET 1', 'many 2']),
  SdCall: each(['guest 0', 'guest 1'], [/^\S+ 0$/, /^success 1$/]),
};

let failed = 0;
for (const [name, runs] of Object.entries(CASES)) {
  if (only && only !== name) continue;
  for (const admin of [0, 1]) {
    const path = `/?c=${name}&admin=${admin}`;
    const errors = [], requests = [];
    const seen = [], titles = [];
    const { texts: want, titles: wantTitles } = runs[admin];
    try {
      const { root, doc } = await loadPage(baseUrl, path, (r, sandbox) => {
        sandbox.console = { ...console, error: (...a) => { errors.push(a.map(String).join(' ')); } };
        sandbox.document.title = (r.querySelector('title') || { textContent: '' }).textContent;
        sandbox.AbortController = AbortController;
        const real = sandbox.fetch;
        sandbox.fetch = (u, o) => { requests.push(String(u)); return real(u, o); };
      });
      const text = () => root.querySelector('[id="box"]').textContent.replace(/\s+/g, ' ').trim();
      for (let k = 0; k < want.length; k++) {
        if (k > 0) await root.querySelector('[data-go]').dispatchEvent({ type: 'click' });
        await settle(name === 'SdCall' ? 120 : 30);
        seen.push(text());
        titles.push(doc.title);
      }
      want.forEach((w, k) => (w instanceof RegExp ? assert.match(seen[k], w) : assert.deepEqual(seen, want)));
      if (wantTitles) assert.deepEqual(titles, wantTitles);
      if (name === 'SdCall') assert.equal(requests.length, admin, 'the call runs for an admin only: ' + requests);
      assert.deepEqual(errors, []);
    } catch (e) {
      failed++;
      console.log(`FAILED ${name} (${admin ? 'admin' : 'guest'}): saw ${JSON.stringify(seen)} titles ${JSON.stringify(titles)} errors ${JSON.stringify(errors)}\n  ${String(e && e.message || e).split('\n')[0]}`);
    }
  }
}
if (failed) process.exit(1);
console.log('NODE CONDITIONS E2E PASSED!');
