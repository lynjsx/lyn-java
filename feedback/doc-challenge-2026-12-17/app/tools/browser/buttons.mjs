import { launch } from './cdp.mjs';
const [url, outSel, ...btns] = process.argv.slice(2);
const b = await launch(9218);
try {
  const p = await b.newPage();
  await p.goto(url, 1200);
  console.log('initial LOGS:', p.logs.filter(l => !l.includes('favicon')).join(' | ') || '(none)');
  for (const sel of btns) {
    p.logs.length = 0;
    const r = await p.click(sel);
    await new Promise(r => setTimeout(r, 400));
    console.log(sel.padEnd(6), r === 'ok' ? '' : r, JSON.stringify(await p.text(outSel)), p.logs.filter(l => !l.includes('favicon')).map(l => l.split('\n')[0]).join(' | '));
  }
} finally { b.close(); }
