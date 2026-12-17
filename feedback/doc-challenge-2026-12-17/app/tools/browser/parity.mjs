import { launch, sleep } from './cdp.mjs';
const b = await launch(9219);
try {
  const p = await b.newPage();
  await p.goto('http://127.0.0.1:9210/parity', 1500);
  console.log('status before:', await p.text('#status'));
  console.log('click:', await p.click('#run'));
  await p.waitFor(`document.querySelector('#status').textContent.includes('done')`, 8000);
  console.log('status after:', await p.text('#status'));
  const rows = await p.eval(`[...document.querySelectorAll('#parity tr')].map(tr => [tr.id.slice(4), tr.className, ...[...tr.querySelectorAll('td')].slice(1).map(td => td.textContent)])`);
  let diff = 0;
  for (const [id, cls, ssr, br, srv] of rows) {
    const mark = (ssr === br && br === srv) ? 'same' : 'DIFF';
    if (mark === 'DIFF') diff++;
    console.log(`${mark.padEnd(4)} ${id.padEnd(15)} ssr=${JSON.stringify(ssr)} browser=${JSON.stringify(br)} rpc=${JSON.stringify(srv)}`);
  }
  console.log('rows', rows.length, 'diff', diff);
  console.log('LOGS', p.logs.join('\n'));
} finally { b.close(); }
