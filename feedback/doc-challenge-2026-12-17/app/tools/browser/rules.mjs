import { launch, sleep } from './cdp.mjs';
const b = await launch(9219);
try {
  const p = await b.newPage();
  await p.goto('http://127.0.0.1:9212/rulesform', 1200);
  await p.click('#send'); await sleep(600);
  for (const id of ['msg', 'p-email', 'p-role', 'p-age', 'p-all']) console.log(id, JSON.stringify(await p.text('#' + id)));
  await p.type('#email', 'ok@example.com'); await p.type('#role', 'admin'); await p.type('#age', '');
  await p.click('#send'); await sleep(600);
  for (const id of ['msg', 'p-all']) console.log(id, JSON.stringify(await p.text('#' + id)));
  console.log('LOGS', p.logs.filter(l => !l.includes('favicon')).join('\n'));
} finally { b.close(); }
