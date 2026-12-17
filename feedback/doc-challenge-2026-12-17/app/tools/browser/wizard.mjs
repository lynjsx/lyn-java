import { launch, sleep } from './cdp.mjs';
const b = await launch(9219);
const fill = (p, pairs) => p.eval(`(()=>{ const f = document.querySelector('form[action^="/api/wizard"]'); for (const [k,v] of ${JSON.stringify(pairs)}) { const els = f.querySelectorAll('[name="'+k+'"]'); if (els.length && els[0].type === 'radio') { els.forEach(e => e.checked = e.value === v); } else { els[0].value = v; } } return 'ok'; })()`);
const submit = async (p) => { await p.eval(`document.querySelector('form[action^="/api/wizard"] button[type=submit]').click()`); await sleep(1200); };
const where = (p) => p.eval(`location.pathname + ' | ' + (document.querySelector('#wizard h1')||{}).textContent + ' | flash=' + ((document.querySelector('#flash')||{}).textContent||'') + ' | errs=' + [...document.querySelectorAll('.err')].map(e=>e.textContent).join(';')`);
try {
  const A = await b.newIsolatedPage(); const B = await b.newIsolatedPage();
  await A.goto('http://127.0.0.1:9212/wizard', 1000); await B.goto('http://127.0.0.1:9212/wizard', 1000);
  console.log('A', await where(A)); console.log('B', await where(B));
  await fill(A, [['name', 'Alice'], ['email', 'alice@example.com']]); await fill(B, [['name', 'B'], ['email', 'bad']]);
  await Promise.all([submit(A), submit(B)]);
  console.log('A', await where(A)); console.log('B', await where(B));
  await fill(B, [['name', 'Bob <i>x</i>'], ['email', 'bob@example.com']]); await submit(B); console.log('B', await where(B));
  await fill(A, [['plan', 'team'], ['seats', '3']]); await fill(B, [['plan', 'pro'], ['seats', '2']]);
  await Promise.all([submit(A), submit(B)]);
  console.log('A', await where(A)); console.log('B', await where(B));
  console.log('A price', await A.text('#price'));
  await fill(B, [['plan', 'pro'], ['seats', '1']]); await submit(B); console.log('B', await where(B), 'price', await B.text('#price'));
  // back button from step3 on A
  await A.eval('history.back()'); await sleep(1200); console.log('A after back', await where(A));
  await A.eval('history.forward()'); await sleep(1200); console.log('A after forward', await where(A));
  await fill(A, [['notes', 'done by A']]); await submit(A); console.log('A', await where(A), await A.text('#done'));
  // SPA link navigation within app
  await B.goto('http://127.0.0.1:9212/wizard/done', 800); console.log('B direct /wizard/done ->', await where(B));
  console.log('LOGS A', A.logs.filter(l => !l.includes('favicon')).join('\n')); console.log('LOGS B', B.logs.filter(l => !l.includes('favicon')).join('\n'));
} finally { b.close(); }
