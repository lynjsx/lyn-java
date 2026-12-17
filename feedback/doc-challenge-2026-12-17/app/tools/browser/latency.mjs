import { launch, sleep } from './cdp.mjs';
const PORT = process.argv[2] || '9212';
const b = await launch(9219);
try {
  const A = await b.newPage(); const B = await b.newPage();
  const reqs = [];
  await A.goto(`http://127.0.0.1:${PORT}/live`, 1500); await B.goto(`http://127.0.0.1:${PORT}/live`, 1500);
  const v = async (p) => (await p.text('#value')).trim();
  console.log('live requests by A so far:', JSON.stringify(await A.eval(`performance.getEntriesByType('resource').filter(e => e.name.includes('/_lyn/live')).map(e => e.name.replace(location.origin,'') + ' ' + Math.round(e.duration) + 'ms')`)));
  for (let k = 0; k < 4; k++) {
    const before = await v(B); const t0 = Date.now();
    await A.click('#bump');
    let tA = null, tB = null;
    while (Date.now() - t0 < 10000) { if (tA === null && (await v(A)) !== before) tA = Date.now() - t0; if (tB === null && (await v(B)) !== before) tB = Date.now() - t0; if (tA !== null && tB !== null) break; await sleep(25); }
    console.log(`click ${k}: before=${before} A updated after ${tA}ms, B after ${tB}ms -> A=${await v(A)} B=${await v(B)}`);
    await sleep(500);
  }
  console.log('live requests by B:', JSON.stringify(await B.eval(`performance.getEntriesByType('resource').filter(e => e.name.includes('/_lyn/live')).slice(-6).map(e => e.name.replace(location.origin,'') + ' ' + Math.round(e.duration) + 'ms')`)));
} finally { b.close(); }
