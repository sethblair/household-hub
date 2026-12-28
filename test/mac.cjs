// What a screen shows of the things the Mac app sends. Usage: node test/mac.cjs
const { chromium } = require('playwright'), { spawn } = require('child_process'), fs = require('fs'), os = require('os'), path = require('path'), assert = require('assert/strict');
const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'hub-')), root = path.join(__dirname, '..'), U = 'http://localhost:8424';
const until = async (f, what, ms = 12000) => { const t = Date.now(); for (;;) { try { const v = await f(); if (v) return v } catch {} if (Date.now() - t > ms) throw Error('timed out: ' + what); await new Promise(r => setTimeout(r, 80)) } };
const hub = spawn(path.join(root, 'hub/build/install/hub/bin/hub'), [dir, path.join(root, 'web'), '8424']);
let out = '', key = ''; hub.stdout.on('data', d => out += d);
const send = async (path, body, method = 'POST') => { const r = await fetch(U + path, { method, headers: { 'X-Hub': '1', Cookie: 'hub_device=' + key }, body: Buffer.isBuffer(body) ? body : JSON.stringify(body) }); const j = await r.json(); if (!r.ok) throw Error(path + ' ' + r.status + ' ' + j.error); return j };
(async () => {
  const code = (await until(async () => (await fetch(U + '/pair')).ok && out.match(/code: (\d{8})/), 'start'))[1], b = await chromium.launch(), c = await b.newContext({ viewport: { width: 1280, height: 720 }, deviceScaleFactor: 1.5 }), p = await c.newPage(), errs = [];
  p.on('pageerror', e => errs.push(e.message)); await p.route(/^https?:\/\/(?!localhost)/, r => r.abort());
  await p.goto(U); await p.fill('#code', code); await p.fill('#name', 'Tablet'); await p.click('button'); await p.waitForURL(U + '/'); await until(() => p.evaluate(() => Object.keys(HUB.base).length > 5), 'first sync');
  const code2 = await p.evaluate(async () => (await (await fetch('/api/pair/code', { method: 'POST', headers: { 'X-Hub': '1' }, body: '{}' })).json()).code);
  key = (await send('/api/pair', { code: code2, name: 'Mac', kind: 'mac' })).token;

  const list = [{ ext: 'x1', t: 'Buy stamps', due: null, done: false }];
  await send('/api/mac/reminders', { list: 'Family', items: list });
  await until(() => p.evaluate(() => S.lists.includes('Family') && S.todos.some(r => r.t === 'Buy stamps') && !S.todos.some(r => r.sample)), 'reminder');
  await p.evaluate(() => ACT.check(S.todos.find(r => r.t === 'Buy stamps').id));
  await until(async () => (await send('/api/mac/reminders', { list: 'Family', items: list })).changes[0]?.set.done === 1, 'tick reaches the Mac'); console.log('ok reminders');

  await send('/api/mac/notes', { folder: 'f1', write: true, items: [{ id: 'n1', t: 'Wifi', b: '<div>Guest <b>network</b></div><<x>img src=x onerror="window.bad=1">', at: Date.now() + 1e6 }] });
  await until(() => p.evaluate(() => S.notes.some(n => n.t === 'Wifi')), 'note');
  await p.evaluate(() => ACT.note(S.notes.find(n => n.t === 'Wifi').id));
  await until(() => p.isVisible('text=From Apple Notes'), 'note page');
  assert.equal(await p.evaluate(() => window.bad), undefined); assert.equal(await p.evaluate(() => document.querySelector('#note-b').isContentEditable), false); assert.equal(await p.locator('#note-b img').count(), 0);
  // A plain note can be changed on the screen, and goes to the Mac once nobody has typed for a while. It has no delete button.
  const plain = { id: 'n2', t: 'Plan', b: '<div>one</div>', at: 5, plain: true }, notes = items => send('/api/mac/notes', { folder: 'f1', write: true, items });
  await notes([plain]); await until(() => p.evaluate(() => S.notes.some(n => n.t === 'Plan') && !S.notes.some(n => n.t === 'Wifi')), 'plain note');
  await p.evaluate(() => ACT.note(S.notes.find(n => n.t === 'Plan').id)); await until(() => p.isVisible('text=Also in Apple Notes'), 'plain note page'); assert.equal(await p.locator('[data-act=delnote]').count(), 0);
  await p.click('#note-b'); await p.keyboard.press('Control+End'); await p.keyboard.type(' two');
  await until(async () => (await send('/api/mac/status', undefined, 'GET')).notes, 'the change waits for the Mac', 25000);
  const w = (await notes([plain])).changes.find(x => x.op === 'update'); assert.deepEqual([w.ext, w.b, w.at], ['n2', '<div>one two</div>', 5]);
  assert.deepEqual((await notes([{ ...plain, b: w.b + '\n', at: 9 }])).changes, []); await p.evaluate(() => document.activeElement.blur());
  assert.ok(!(await p.evaluate(() => S.notes)).filter(n => n.mac).some(n => n.sample)); console.log('ok notes');

  const jpeg = await p.screenshot({ type: 'jpeg' }), album = { items: [{ id: 'P/L0/001@5', w: 1920, h: 1080, at: Date.now() - 864e5 }] };
  assert.deepEqual((await send('/api/mac/photos', album)).missing, ['P/L0/001@5']);
  await send('/api/mac/photo?id=' + encodeURIComponent('P/L0/001@5'), jpeg, 'PUT'); assert.deepEqual((await send('/api/mac/photos', album)).missing, []);
  await p.evaluate(() => go('photos'));
  await until(() => p.evaluate(() => [...document.querySelectorAll('#view img')].some(i => i.src.includes('/api/photos/') && i.naturalWidth > 0)), 'picture');
  assert.equal(await p.locator('text=Sample pictures').count(), 0); await p.screenshot({ path: '/tmp/mac-photos.png' });
  await p.reload(); await until(() => p.evaluate(() => U.mine.length === 1), 'picture after a reload'); console.log('ok photos');
  assert.deepEqual(errs, []); await b.close(); console.log('ALL OK');
})().catch(e => { console.error(e); process.exitCode = 1 }).finally(() => { hub.kill(); setTimeout(() => process.exit(), 300) });
