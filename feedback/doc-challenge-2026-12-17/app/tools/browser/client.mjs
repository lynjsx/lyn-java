import { launch, sleep } from './cdp.mjs';
const b = await launch(9219);
const show = async (p, label) => console.log(label.padEnd(18), JSON.stringify(await p.eval(`({
  items: [...document.querySelectorAll('#items > li[data-id]')].map(li => li.dataset.id + ':' + li.querySelector('.name').value + ':' + li.querySelector('.qty').textContent + ':' + li.className + ':[' + [...li.querySelectorAll('.tag')].map(t=>t.textContent).join(',') + ']'),
  none: !!document.querySelector('#none'),
  totals: document.querySelector('#totals').textContent, names: document.querySelector('#names').textContent,
  errs: [...document.querySelectorAll('.err')].map(e => e.textContent).filter(Boolean),
  log: document.querySelector('#log').textContent, csv: document.querySelector('#csv-status').textContent })`)));
try {
  const p = await b.newPage();
  await p.goto('http://127.0.0.1:9210/client', 1500);
  await show(p, 'ssr');
  await p.click('#check'); await sleep(500); await show(p, 'compare#1');
  console.log('server:', await p.text('#server')); console.log('client:', await p.text('#client-sum'));
  await p.type('#f-name', 'a'); await p.type('#f-qty', '1.5'); await p.type('#f-price', 'abc'); await p.type('#f-tags', 'a,b,c,d,e,f');
  await p.click('#f-submit'); await sleep(300); await show(p, 'invalid submit');
  await p.type('#f-name', 'widget <B>'); await p.type('#f-qty', '-1'); await p.type('#f-price', '-2'); await p.type('#f-tags', 'x');
  await p.click('#f-submit'); await sleep(300); await show(p, 'dup/neg submit');
  await p.type('#f-name', '  Zed <script>alert(1)</script>  '); await p.type('#f-qty', '4'); await p.type('#f-price', '2.675'); await p.type('#f-tags', 'x, Y ,x,,z');
  await p.click('#f-submit'); await sleep(300); await show(p, 'valid submit');
  await p.type('#filter', 'b'); await sleep(200); await show(p, 'filter b');
  await p.type('#filter', 'zzz-nothing'); await sleep(200); await show(p, 'filter none');
  await p.type('#filter', ''); await sleep(200);
  await p.eval(`document.querySelector('#sort').value='name'; document.querySelector('#sort').dispatchEvent(new Event('change',{bubbles:true}))`); await sleep(200);
  await p.click('#dir'); await sleep(200); await show(p, 'sort name desc');
  await p.eval(`document.querySelector('#sort').value='id'; document.querySelector('#sort').dispatchEvent(new Event('change',{bubbles:true}))`); await p.click('#dir'); await sleep(200); await show(p, 'sort id asc');
  // keyed identity: mark node of id 3, move it up
  await p.eval(`document.querySelector('#items > li[data-id="3"]').__mark = 'm3'; document.querySelector('#items > li[data-id="1"]').__mark = 'm1'`);
  await p.click('#items > li[data-id="3"] .up'); await sleep(300); await show(p, 'move 3 up');
  console.log('identity kept:', await p.eval(`({ id3: document.querySelector('#items > li[data-id="3"]').__mark || null, id1: document.querySelector('#items > li[data-id="1"]').__mark || null })`));
  await p.eval(`document.querySelectorAll('#items > li[data-id]').forEach(li => li.__mark = 'k' + li.dataset.id)`);
  await p.eval(`document.querySelector('#sort').value='name'; document.querySelector('#sort').dispatchEvent(new Event('change',{bubbles:true}))`); await p.click('#dir'); await sleep(300);
  console.log('keyed after sort name desc:', await p.eval(`[...document.querySelectorAll('#items > li[data-id]')].map(li => li.dataset.id + '=' + (li.__mark||'NEW')).join(' ')`));
  await p.eval(`document.querySelector('#items > li[data-id="1"] .name').focus()`);
  await p.click('#dir'); await sleep(300);
  console.log('keyed after sort name asc:', await p.eval(`[...document.querySelectorAll('#items > li[data-id]')].map(li => li.dataset.id + '=' + (li.__mark||'NEW')).join(' ')`), 'focus kept:', await p.eval(`document.activeElement && document.activeElement.closest('li') ? document.activeElement.closest('li').dataset.id : String(document.activeElement && document.activeElement.tagName)`));
  await p.eval(`document.querySelector('#sort').value='id'; document.querySelector('#sort').dispatchEvent(new Event('change',{bubbles:true}))`); await p.click('#dir'); await sleep(200);
  await p.click('#items > li[data-id="3"] .inc'); await sleep(200);
  await p.type('#items > li[data-id="1"] .name', 'Renamed 1'); await sleep(200);
  await p.click('#items > li[data-id="1"] .tag'); await sleep(200); await show(p, 'inc/rename/untag');
  await p.click('#items > li[data-id="2"] .del'); await sleep(200); await show(p, 'delete 2');
  const csv = 'name,qty,price,tags\n"Comma, Inc",2,1.10,a;b\n"Multi\nline",1,0.3,\n"He said ""hi""",3,0.7,q\nbad-row\n';
  await p.type('#csv', csv); await p.click('#csv-go'); await sleep(300); await show(p, 'csv import');
  await p.type('#csv', 'a,"unterminated\n'); await p.click('#csv-go'); await sleep(300); console.log('csv bad:', await p.text('#csv-status'));
  await p.click('#check'); await sleep(500); await show(p, 'compare#2');
  console.log('server:', await p.text('#server')); console.log('client:', await p.text('#client-sum'));
  // rapid clicks
  const t0 = Date.now();
  await p.eval(`(()=>{const b=document.querySelector('#items > li[data-id="3"] .inc'); for(let i=0;i<200;i++) b.click();})()`); await sleep(500);
  console.log('200 rapid inc clicks ms', Date.now() - t0); await show(p, 'after rapid');
  console.log('LOGS', p.logs.filter(l => !l.includes('favicon')).join('\n'));
} finally { b.close(); }
