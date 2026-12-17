import { launch, sleep } from './cdp.mjs';
const b = await launch(9219);
try {
  const A = await b.newPage();
  const urls = [];
  A.listeners.push((m) => { if (m.method === 'Network.requestWillBeSent' && m.params.request.url.includes('/_lyn/live')) urls.push(m.params.type + ' ' + m.params.request.url.replace('http://127.0.0.1:9212', '') + ' accept=' + (m.params.request.headers.Accept || '')); });
  await A.goto('http://127.0.0.1:9212/live', 1000);
  await sleep(8000);
  console.log(urls.length, 'live requests in ~9 s'); console.log(urls.slice(0, 12).join('\n'));
} finally { b.close(); }
