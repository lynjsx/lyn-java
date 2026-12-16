// Browser E2E for the pre-built UI components (DataTable, VirtualList, CrudPanel, Pagination) against a live
// lyn-java DevServer serving test/fixtures/ui-components.
// Usage: node test/node_ui_components_test.mjs http://127.0.0.1:<port>
import assert from 'node:assert/strict';
import { loadPage, settle } from './dom_shim.mjs';

const baseUrl = process.argv[2];
if (!baseUrl) {
  console.error('Usage: node test/node_ui_components_test.mjs <baseUrl>');
  process.exit(2);
}

const text = (el) => el.textContent.replace(/\s+/g, ' ').trim();

async function run() {
  const { root } = await loadPage(baseUrl, '/');
  const box = (id) => root.querySelector(`div[id="${id}"]`);
  const bodyRows = (id) => box(id).querySelectorAll('tr').filter((tr) => tr.querySelectorAll('td').length > 0);
  const button = (id, label) => box(id).querySelectorAll('button').find((b) => text(b) === label);
  const cells = (tr) => tr.querySelectorAll('td').map(text);
  const type = async (el, value, event = 'input') => {
    el.value = value;
    await el.dispatchEvent({ type: event });
    await settle();
  };
  const click = async (el) => {
    assert.ok(el, 'element to click exists');
    await el.dispatchEvent({ type: 'click' });
    await settle();
  };

  // --- DataTable ---------------------------------------------------------------------------------------------
  assert.equal(bodyRows('dt').length, 15, 'DataTable: first page has perPage rows');
  assert.match(text(box('dt')), /Showing 1–15 of 40/);
  assert.equal(button('dt', 'Prev').disabled || button('dt', 'Prev').hasAttribute('disabled'), true, 'Prev disabled on page 1');

  await click(button('dt', 'Next'));
  assert.match(text(box('dt')), /Showing 16–30 of 40/, 'Next moves to page 2');
  assert.equal(cells(bodyRows('dt')[0])[1], '16', 'page 2 starts at id 16');

  const search = box('dt').querySelector('input[type="search"]');
  await type(search, 'kyoto');
  assert.match(text(box('dt')), /Showing 1–8 of 8/, 'search filters across columns and returns to page 1');
  assert.ok(bodyRows('dt').every((tr) => cells(tr)[3] === 'Kyoto'), 'only Kyoto rows remain');
  await type(search, 'zzz-nothing');
  assert.match(text(box('dt')), /No matching records\./, 'empty state');
  await type(search, '');

  const header = (label) => box('dt').querySelectorAll('th').find((th) => text(th).startsWith(label));
  await click(header('Age'));
  assert.match(text(header('Age')), /▲$/, 'sorted ascending');
  let ages = bodyRows('dt').map((tr) => Number(cells(tr)[4]));
  assert.deepEqual(ages, [...ages].sort((a, b) => a - b), 'ages ascending (numeric sort)');
  await click(header('Age'));
  assert.match(text(header('Age')), /▼$/, 'second click sorts descending');
  ages = bodyRows('dt').map((tr) => Number(cells(tr)[4]));
  assert.deepEqual(ages, [...ages].sort((a, b) => b - a), 'ages descending');
  await click(header('Name'));
  const names = bodyRows('dt').map((tr) => cells(tr)[2].toLowerCase());
  assert.deepEqual(names, [...names].sort(), 'names ascending (text sort)');

  const firstBox = bodyRows('dt')[0].querySelector('input[type="checkbox"]');
  await firstBox.dispatchEvent({ type: 'change' });
  await settle();
  assert.match(text(box('dt')), /1 selected/, 'selecting a row shows the badge');
  await bodyRows('dt')[1].querySelector('input[type="checkbox"]').dispatchEvent({ type: 'change' });
  await settle();
  assert.match(text(box('dt')), /2 selected/);
  await bodyRows('dt')[0].querySelector('input[type="checkbox"]').dispatchEvent({ type: 'change' });
  await settle();
  assert.match(text(box('dt')), /1 selected/, 'unselecting removes it');

  await type(box('dt').querySelector('select'), '25', 'change');
  assert.equal(bodyRows('dt').length, 25, 'per-page selector');
  assert.match(text(box('dt')), /Page 1 \/ 2/);

  // --- VirtualList -------------------------------------------------------------------------------------------
  const vlRows = () => box('vl').querySelectorAll('div').filter((d) => (d.getAttribute('style') || '').includes('cursor:pointer'));
  assert.equal(vlRows().length, 17, 'VirtualList renders only the viewport + overscan (400/40 + 6 + 1)');
  assert.match(text(box('vl')), /Window 1–17 of 10000/);
  const scroller = box('vl').querySelectorAll('div').find((d) => (d.getAttribute('style') || '').includes('overflow-y:auto'));
  await scroller.dispatchEvent({ type: 'scroll', target: { scrollTop: 5000 * 40 } });
  await settle();
  assert.match(text(box('vl')), /Window 4995–5017 of 10000/, 'scrolling moves the window (overscan on both sides)');
  assert.equal(text(vlRows()[0].children[0]), '4995', 'first rendered row is the window start');
  assert.equal(vlRows().length, 23, 'still only the window is in the DOM (6 + 10 + 6 + 1)');

  await type(box('vl').querySelector('input[type="search"]'), 'kyoto');
  assert.match(text(box('vl')), /Window 1–17 of 2000/, 'filter resets to the top and counts matches');
  await click(vlRows()[2]);
  assert.match(vlRows()[2].getAttribute('style'), /background:#ecfdf5/, 'clicked row is highlighted');
  assert.match(vlRows()[1].getAttribute('style'), /background:#fff/, 'other rows are not');

  // --- CrudPanel ---------------------------------------------------------------------------------------------
  assert.match(text(box('cp')), /3 total/);
  assert.equal(bodyRows('cp').length, 2, 'perPage=2');
  await click(button('cp', '+ New'));
  assert.match(text(box('cp')), /Create New/, 'form opens');
  await click(button('cp', 'Save'));
  assert.match(text(box('cp')), /Name is required\./, 'required field is checked');
  const field = (name) => box('cp').querySelector(`input[name="${name}"]`);
  await type(field('name'), 'Zed Shaw');
  await type(field('city'), 'Paris');
  await click(button('cp', 'Save'));
  assert.match(text(box('cp')), /4 total/, 'record created');
  assert.ok(!/Create New/.test(text(box('cp'))), 'form closes after save');
  await click(button('cp', 'Next'));
  assert.ok(bodyRows('cp').some((tr) => cells(tr)[0] === 'Zed Shaw' && cells(tr)[1] === 'Paris'), 'new record on page 2');

  await click(button('cp', 'Prev'));
  await click(bodyRows('cp')[0].querySelectorAll('button').find((b) => text(b) === 'Edit'));
  assert.match(text(box('cp')), /Edit #1/, 'edit form for record 1');
  assert.equal(field('name').value, 'Grace 1', 'form is filled with the record');
  await type(field('name'), 'Grace Hopper');
  await click(button('cp', 'Save'));
  assert.equal(cells(bodyRows('cp')[0])[0], 'Grace Hopper', 'record updated in place');
  assert.match(text(box('cp')), /4 total/, 'edit does not add a record');

  await type(box('cp').querySelector('input[type="search"]'), 'hopper');
  assert.match(text(box('cp')), /1 total/, 'search');
  await click(bodyRows('cp')[0].querySelectorAll('button').find((b) => text(b) === 'Delete'));
  assert.match(text(box('cp')), /0 total/, 'record deleted');
  assert.match(text(box('cp')), /No records yet\./);
  await type(box('cp').querySelector('input[type="search"]'), '');
  assert.match(text(box('cp')), /3 total/);

  // --- Pagination: server-rendered links only --------------------------------------------------------------
  assert.equal(box('pg').querySelector('nav').hasAttribute('data-pe-id'), false, 'Pagination ships no island');
  const pageLinks = box('pg').querySelectorAll('a').map((a) => [text(a), a.getAttribute('href')]);
  assert.deepEqual(pageLinks.map((l) => l[0]), ['Prev', '1', '3', '4', '5', '6', '7', '10', 'Next']);
  assert.equal(box('pg').querySelector('a[aria-current="page"]').getAttribute('href'), '/people?page=5');

  console.log('NODE UI COMPONENTS E2E PASSED!');
  process.exit(0);
}

run().catch((err) => {
  console.error(err);
  process.exit(1);
});
