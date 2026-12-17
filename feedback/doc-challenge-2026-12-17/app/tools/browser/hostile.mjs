import { launch, sleep } from './cdp.mjs';
const b = await launch(9219);
try {
  const p = await b.newPage();
  await p.send('Page.addScriptToEvaluateOnNewDocument', { source: 'window.__alerts = []; window.alert = (m) => window.__alerts.push(String(m));' });
  await p.goto('http://127.0.0.1:9212/hostile', 1500);
  const snap = () => p.eval(`({ t: document.querySelector('#t').innerHTML.replace(/<!--[^>]*-->/g,''), href: document.querySelector('#a-href').getAttribute('href'), cls: document.querySelector('#a-href').getAttribute('class'), q: document.querySelector('#a-q').getAttribute('href'),
     stMap: document.querySelector('#st-map').getAttribute('style'), stMapPos: getComputedStyle(document.querySelector('#st-map')).position, stStr: document.querySelector('#st-str').getAttribute('style'), stStrPos: getComputedStyle(document.querySelector('#st-str')).position,
     input: document.querySelector('#in').value, ta: document.querySelector('#ta').value, img: document.querySelector('#img').getAttribute('src'), echoed: document.querySelector('#echoed').textContent, alerts: window.__alerts.length, scripts: document.querySelectorAll('section script, section svg, section img:not(#img)').length })`);
  console.log('initial', JSON.stringify(await snap()));
  const n = await p.eval(`document.querySelectorAll('#pick option').length`);
  for (let i = 0; i < n; i++) {
    await p.eval(`(()=>{const s=document.querySelector('#pick'); s.selectedIndex=${i}; s.dispatchEvent(new Event('change',{bubbles:true}));})()`);
    await sleep(150);
    await p.click('#echo'); await sleep(250);
    console.log(i, JSON.stringify(await snap()));
  }
  console.log('payload list hrefs', JSON.stringify(await p.eval(`[...document.querySelectorAll('#payloads a')].map(a => a.getAttribute('href'))`)));
  await p.goto('http://127.0.0.1:9212/hostile/plain-text-value', 800);
  console.log('static textarea value:', JSON.stringify(await p.eval(`document.querySelector('#ta').value`)), 'input:', JSON.stringify(await p.eval(`document.querySelector('#in').value`)));
  console.log('LOGS', p.logs.filter(l => !l.includes('favicon')).join('\n'));
} finally { b.close(); }
