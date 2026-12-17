import { launch, sleep } from './cdp.mjs';
const b = await launch(9219);
try {
  const p = await b.newPage();
  await p.goto('http://127.0.0.1:9212/upload', 1500);
  await p.send('DOM.enable');
  for (const f of ['ok.png', 'evil.png', 'medium.txt', 'big.bin']) {
    const doc = await p.send('DOM.getDocument');
    const { nodeId } = await p.send('DOM.querySelector', { nodeId: doc.root.nodeId, selector: '#file' });
    const seen = new Set();
    await p.send('DOM.setFileInputFiles', { nodeId, files: [process.cwd() + '/' + f] });
    const t0 = Date.now();
    while (Date.now() - t0 < 5000) { seen.add(await p.text('#loading')); if ((await p.text('#status')) && !(await p.text('#loading')).startsWith('uploading') && Date.now() - t0 > 300) break; await sleep(20); }
    console.log(f.padEnd(11), 'loading states:', JSON.stringify([...seen]), '| status:', JSON.stringify(await p.text('#status')), '| data:', (await p.text('#data')).slice(0, 160), '| error:', JSON.stringify(await p.text('#error')));
  }
  console.log('LOGS', p.logs.filter(l => !l.includes('favicon')).join('\n'));
} finally { b.close(); }
