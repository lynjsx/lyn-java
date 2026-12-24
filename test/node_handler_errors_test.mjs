// Browser E2E for validation errors in handlers (err.getMessage(), fieldErrors(err)) and for Java collections
// created in handlers (new ArrayList / new HashMap), against a live DevServer serving test/fixtures/handler-errors.
// Usage: node test/node_handler_errors_test.mjs http://127.0.0.1:<port>
import assert from 'node:assert/strict';
import { loadPage, settle } from './dom_shim.mjs';

const baseUrl = process.argv[2];
if (!baseUrl) {
  console.error('Usage: node test/node_handler_errors_test.mjs <baseUrl>');
  process.exit(2);
}

const text = (el) => el.textContent.replace(/\s+/g, ' ').trim();

async function run() {
  const { root } = await loadPage(baseUrl, '/');
  const p = (id) => text(root.querySelector(`p[id="${id}"]`));
  const field = (name) => root.querySelector(`input[name="${name}"]`);
  const button = (label) => root.querySelectorAll('button').find((b) => text(b) === label);
  const type = async (el, value) => { el.value = value; await el.dispatchEvent({ type: 'input' }); await settle(); };
  const click = async (el) => { assert.ok(el, 'element to click exists'); await el.dispatchEvent({ type: 'click' }); await settle(200); };

  // One invalid field: the message is that field's problem, and fieldErrors names the field
  await type(field('name'), 'Ada');
  await type(field('email'), 'not-an-email');
  await click(button('Save'));
  assert.equal(p('error'), 'email must be a valid email', 'err.getMessage() is the field problem');
  assert.equal(p('email-problem'), 'email must be a valid email', 'fieldErrors(err) has the email problem');
  assert.equal(p('name-problem'), '', 'no name problem');

  // Two invalid fields: the message counts the rest
  await type(field('name'), '');
  await click(button('Save'));
  assert.equal(p('error'), 'name is required (and 1 more error)', 'message counts the other errors');
  assert.equal(p('name-problem'), 'name is required');
  assert.equal(p('email-problem'), 'email must be a valid email');

  // Valid: problems cleared with new HashMap<>(), saved list copied with new ArrayList<>(saved)
  await type(field('name'), 'Ada');
  await type(field('email'), 'ada@example.com');
  await click(button('Save'));
  assert.equal(p('error'), '');
  assert.equal(p('email-problem'), '', 'new HashMap<>() cleared the problems');
  assert.equal(p('saved'), 'Ada');
  await type(field('name'), 'Grace');
  await click(button('Save'));
  assert.equal(p('saved'), 'Ada,Grace', 'new ArrayList<>(saved) copied the list');
  await click(button('Clear'));
  assert.equal(p('saved'), '', 'new ArrayList<>() emptied the list');

  // throw new IllegalStateException(...) in browser code is a JS Error with that message
  await click(button('Throw'));
  assert.equal(p('error'), 'thrown in the browser');

  // A method that a map or a list doesn't have is an error, not a click that does nothing
  await click(button('Add to a map'));
  assert.equal(p('error'), 'add() is not a method of {a=1, b=2}');
  await click(button('Put into a list'));
  assert.equal(p('error'), 'a,b: putAll() is not a method of [a, b]');

  console.log('NODE HANDLER ERRORS E2E PASSED!');
  process.exit(0);
}

run().catch((err) => {
  console.error(err);
  process.exit(1);
});
