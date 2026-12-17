import { launch, sleep } from './cdp.mjs';
const PORT = process.argv[2] || '9212';
const b = await launch(9219);
try {
  const A = await b.newPage(); const B = await b.newPage();
  await A.goto(`http://127.0.0.1:${PORT}/live`, 1500); await B.goto(`http://127.0.0.1:${PORT}/live`, 1500);
  const v = async (p) => (await p.text('#value')).trim();
  console.log('start A', await v(A), 'B', await v(B));
  await A.type('#who', 'A'); await B.type('#who', 'B');
  await A.click('#bump'); await sleep(1500);
  console.log('after 1 click in A: A', await v(A), 'B', await v(B), 'Blog', await B.text('#log'));
  // rapid: 50 clicks in each page, interleaved, no waiting
  const t0 = Date.now();
  await Promise.all([A.eval(`(()=>{const b=document.querySelector('#bump'); for(let i=0;i<50;i++) b.click();})()`), B.eval(`(()=>{const b=document.querySelector('#bump'); for(let i=0;i<50;i++) b.click();})()`)]);
  for (let i = 0; i < 40; i++) { await sleep(250); if ((await v(A)) === (await v(B)) && Number(await v(A)) >= 101) break; }
  console.log('after 2x50 rapid clicks (%d ms): A', Date.now() - t0, await v(A), 'B', await v(B), 'clicksA', await A.text('#clicks'), 'clicksB', await B.text('#clicks'));
  const srv = await (await fetch(`http://127.0.0.1:${PORT}/_lyn/rpc`, { method: 'POST', headers: { 'X-Lyn-Rpc': '1', 'Content-Type': 'application/json' }, body: JSON.stringify({ fn: 'counterState', args: [] }) })).json();
  console.log('server value', srv.result.value);
  await A.click('#chain'); await sleep(1500);
  console.log('chain:', await A.text('#chain-out'), '| err:', await A.text('#err'), '| B sees', await v(B));
  await A.click('#bad'); await sleep(600); console.log('bad:', await A.text('#err'));
  console.log('LOGS A', A.logs.filter(l => !l.includes('favicon')).join('\n'));
  console.log('LOGS B', B.logs.filter(l => !l.includes('favicon')).join('\n'));
} finally { b.close(); }
