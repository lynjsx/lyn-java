// Minimal Chrome DevTools Protocol driver (Node 22+ global WebSocket).
import { spawn } from 'node:child_process';
import { mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

const CHROME = '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome';
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

export async function launch(port = 9219) {
  const dir = mkdtempSync(join(process.env.TMPDIR || tmpdir(), 'jchrome-'));
  const proc = spawn(CHROME, ['--headless=new', `--remote-debugging-port=${port}`, `--user-data-dir=${dir}`, '--no-first-run', '--no-default-browser-check', '--disable-gpu', 'about:blank'], { stdio: 'ignore' });
  let ver;
  for (let i = 0; i < 50; i++) { try { ver = await (await fetch(`http://127.0.0.1:${port}/json/version`)).json(); break; } catch { await sleep(200); } }
  const browser = { proc, port, close: () => proc.kill('SIGKILL') };
  browser.newIsolatedPage = async () => {
    const bws = new WebSocket(ver.webSocketDebuggerUrl); await new Promise((r) => bws.addEventListener('open', r, { once: true }));
    let bid = 0; const bsend = (method, params = {}) => new Promise((res) => { const i = ++bid; const h = (ev) => { const m = JSON.parse(ev.data); if (m.id === i) { bws.removeEventListener('message', h); res(m.result); } }; bws.addEventListener('message', h); bws.send(JSON.stringify({ id: i, method, params })); });
    const { browserContextId } = await bsend('Target.createBrowserContext');
    const { targetId } = await bsend('Target.createTarget', { url: 'about:blank', browserContextId });
    const list = await (await fetch(`http://127.0.0.1:${port}/json/list`)).json();
    return page(list.find((x) => x.id === targetId).webSocketDebuggerUrl);
  };
  browser.newPage = async () => {
    const t = await (await fetch(`http://127.0.0.1:${port}/json/new?about:blank`, { method: 'PUT' })).json();
    return page(t.webSocketDebuggerUrl);
  };
  return browser;
}

async function page(wsUrl) {
  const ws = new WebSocket(wsUrl);
  await new Promise((r) => ws.addEventListener('open', r, { once: true }));
  let id = 0; const pending = new Map(); const logs = []; const listeners = [];
  ws.addEventListener('message', (ev) => {
    const m = JSON.parse(ev.data);
    if (m.id && pending.has(m.id)) { const p = pending.get(m.id); pending.delete(m.id); m.error ? p.rej(new Error(JSON.stringify(m.error))) : p.res(m.result); return; }
    if (m.method === 'Runtime.consoleAPICalled') logs.push(m.params.type + ': ' + m.params.args.map((a) => a.value ?? a.description ?? '').join(' '));
    if (m.method === 'Runtime.exceptionThrown') logs.push('exception: ' + (m.params.exceptionDetails.exception?.description || m.params.exceptionDetails.text));
    if (m.method === 'Log.entryAdded') logs.push('log ' + m.params.entry.level + ': ' + m.params.entry.text + ' ' + (m.params.entry.url || ''));
    listeners.forEach((l) => l(m));
  });
  const send = (method, params = {}) => new Promise((res, rej) => { const i = ++id; pending.set(i, { res, rej }); ws.send(JSON.stringify({ id: i, method, params })); });
  await send('Runtime.enable'); await send('Page.enable'); await send('Log.enable'); await send('Network.enable');
  const p = {
    send, logs, listeners,
    async goto(url, wait = 800) {
      const loaded = new Promise((r) => { const l = (m) => { if (m.method === 'Page.loadEventFired') { listeners.splice(listeners.indexOf(l), 1); r(); } }; listeners.push(l); });
      await send('Page.navigate', { url }); await loaded; await sleep(wait);
    },
    async eval(expr) {
      const r = await send('Runtime.evaluate', { expression: expr, awaitPromise: true, returnByValue: true });
      if (r.exceptionDetails) throw new Error('eval failed: ' + (r.exceptionDetails.exception?.description || r.exceptionDetails.text));
      return r.result.value;
    },
    async click(sel) { return p.eval(`(()=>{const e=document.querySelector(${JSON.stringify(sel)}); if(!e) return 'NOT FOUND ' + ${JSON.stringify(sel)}; e.click(); return 'ok';})()`); },
    async type(sel, text) {
      return p.eval(`(()=>{const e=document.querySelector(${JSON.stringify(sel)}); if(!e) return 'NOT FOUND'; e.focus(); e.value=${JSON.stringify(text)}; e.dispatchEvent(new Event('input',{bubbles:true})); e.dispatchEvent(new Event('change',{bubbles:true})); return 'ok';})()`);
    },
    async waitFor(expr, ms = 5000) { const t = Date.now(); while (Date.now() - t < ms) { try { if (await p.eval(expr)) return true; } catch {} await sleep(50); } return false; },
    text: (sel) => p.eval(`(document.querySelector(${JSON.stringify(sel)})||{}).textContent`),
    close: () => ws.close(),
  };
  return p;
}
export { sleep };
