import { launch } from './cdp.mjs';
const [url, ids, clickSel] = [process.argv[2], process.argv[3].split(','), process.argv[4]];
const b = await launch(9218);
try {
  const p = await b.newPage();
  await p.goto(url, 1200);
  const before = {}; for (const id of ids) before[id] = await p.text('#' + id);
  if (clickSel) { await p.click(clickSel); await new Promise(r => setTimeout(r, 600)); }
  for (const id of ids) { const after = await p.text('#' + id); console.log(`${id}: ssr=${JSON.stringify(before[id])} browser=${JSON.stringify(after)}${before[id] === after ? '' : '   <-- DIFF'}`); }
  console.log('LOGS', p.logs.filter(l => !l.includes('favicon')).join('\n'));
} finally { b.close(); }
