import { launch, sleep } from './cdp.mjs';
const b = await launch(9219);
try {
  const p = await b.newPage();
  await p.goto('http://127.0.0.1:9212/bigclient', 1500);
  const timed = async (label, action, until) => {
    const t0 = Date.now(); await action();
    const ok = await p.waitFor(until, 60000);
    console.log(label.padEnd(26), (Date.now() - t0) + 'ms', ok ? '' : 'TIMEOUT', '|', await p.text('#count'), '| rows in DOM:', await p.eval(`document.querySelectorAll('#tb tr').length`));
  };
  await timed('load 10k via RPC', () => p.click('#load'), `document.querySelectorAll('#tb tr').length === 10000`);
  console.log('row 3 big:', await p.eval(`document.querySelectorAll('#tb tr')[2].textContent`));
  await timed('filter "bob"', () => p.type('#q', 'bob'), `document.querySelector('#count').textContent.startsWith('1687')`);
  await timed('filter "zzz" (0 rows)', () => p.type('#q', 'zzz'), `document.querySelectorAll('#tb tr').length === 0`);
  await timed('clear filter', () => p.type('#q', ''), `document.querySelectorAll('#tb tr').length === 10000`);
  await timed('sort amount desc', () => p.click('#sort'), `document.querySelector('#tb tr td').textContent !== '1'`);
  await timed('sort id asc', () => p.click('#sort'), `document.querySelector('#tb tr td').textContent === '1'`);
  // ten keystrokes
  const t0 = Date.now(); for (const s of ['b','bo','bob','bob ','bob 1','bob 12','bob 1','bob ','bob','bo']) { await p.type('#q', s); }
  await p.waitFor(`document.querySelector('#q').value === 'bo'`, 30000); await sleep(50);
  console.log('10 keystrokes', Date.now() - t0, 'ms |', await p.text('#count'));
  console.log('LOGS', p.logs.filter(l => !l.includes('favicon')).join('\n'));
} finally { b.close(); }
