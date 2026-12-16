// Real browser-runtime hydration + HTML5 Drag-and-Drop E2E test against a live Lyn Java DevServer.
// Usage: node test/node_dnd_test.mjs http://127.0.0.1:<port>
import assert from 'node:assert/strict';
import { loadPage } from './dom_shim.mjs';

const baseUrl = process.argv[2];
if (!baseUrl) {
  console.error('Usage: node test/node_dnd_test.mjs <baseUrl>');
  process.exit(2);
}

async function run() {
  const { root, doc, historyCalls } = await loadPage(baseUrl, '/');

  // Verify initial DOM has task t4 inside todo column and NOT in done column
  const findCol = col => root.querySelectorAll('div').find(d => d.getAttribute('data-col') === col);
  const todoCol = findCol('todo');
  const doneCol = findCol('done');
  assert.ok(todoCol && doneCol, 'todo and done columns must exist');
  const cardT4 = todoCol.querySelectorAll('article').find(a => a.getAttribute('data-task-id') === 't4');
  assert.ok(cardT4, 't4 must start in todo column');

  // Execute real HTML5 Drag-and-Drop: dragstart on t4 -> dragover on done -> drop on done!
  await cardT4.dispatchEvent({ type: 'dragstart' });
  await doneCol.dispatchEvent({ type: 'dragover' });
  assert.ok(doneCol.className.includes('drag-over'), 'done column should highlight with drag-over');
  await doneCol.dispatchEvent({ type: 'drop' });
  await new Promise(r => setTimeout(r, 80));

  // Re-query columns after reactive re-render
  const todoAfter = findCol('todo');
  const doneAfter = findCol('done');
  assert.equal(
    todoAfter.querySelectorAll('article').find(a => a.getAttribute('data-task-id') === 't4'),
    undefined,
    't4 must no longer be in todo column after drop'
  );
  assert.ok(
    doneAfter.querySelectorAll('article').find(a => a.getAttribute('data-task-id') === 't4'),
    't4 must appear in done column after drop'
  );

  // Confirm live Java server persisted the move!
  const statsRes = await fetch(baseUrl + '/api/stats');
  const stats = await statsRes.json();
  assert.equal(stats.done, 2, 'Live Java server /api/stats must show done=2');
  assert.equal(stats.todo, 0, 'Live Java server /api/stats must show todo=0');

  // Test shallow URL filter click ("HIGH")
  const highBtn = root.querySelectorAll('button').find(b => b.textContent.trim() === 'HIGH');
  assert.ok(highBtn, 'HIGH filter button must exist');
  await highBtn.dispatchEvent({ type: 'click' });
  await new Promise(r => setTimeout(r, 40));
  assert.ok(historyCalls.some(h => h.url === '/?priority=high'), 'Shallow filter must push /?priority=high');
  assert.ok(doc.title.includes('(2)'), 'Reactive Page.title must update to filtered count (2), got: ' + doc.title);

  console.log('NODE HYDRATION + HTML5 DRAG-AND-DROP + FILTER E2E PASSED!');
  process.exit(0);
}

run().catch(err => {
  console.error(err);
  process.exit(1);
});
