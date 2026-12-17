import { launch, sleep } from './cdp.mjs';
const b = await launch(9219);
try {
  const p = await b.newPage();
  await p.goto('http://127.0.0.1:9212/client', 1000);
  for (const n of [1000, 1048000, 1100000, 3000000, 12000000]) {
    const r = await p.eval(`fetch('/_lyn/rpc', {method:'POST', headers:{'X-Lyn-Rpc':'1','Content-Type':'application/json'}, body: JSON.stringify({fn:'textInfo', args:['a'.repeat(${n})]})}).then(async r => r.status + ' ' + (await r.text()).slice(0, 60)).catch(e => 'NETWORK ERROR: ' + e.message)`);
    console.log(n, '->', r);
  }
} finally { b.close(); }
