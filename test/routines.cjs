// The routines page and its row in House, with stand-in lights. Usage: node test/routines.cjs
const { chromium } = require('playwright'), { spawn } = require('child_process'), fs = require('fs'), os = require('os'), path = require('path'), assert = require('assert/strict');
const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'hub-')), root = path.join(__dirname, '..'), U = 'http://localhost:8427', args = [dir, path.join(root, 'web'), '8427'];
const until = async (f, what, ms = 12000) => { const t = Date.now(); for (;;) { try { const v = await f(); if (v) return v } catch {} if (Date.now() - t > ms) throw Error('timed out: ' + what); await new Promise(r => setTimeout(r, 80)) } };
// CP is the test classpath, to skip starting Gradle.
const hub = process.env.CP ? spawn('java', ['-cp', process.env.CP, 'hub.FakeHomeKt', ...args]) : spawn('gradle', ['-q', ':hub:fakeHome', `--args=${args.join(' ')}`], { cwd: root });
let out = ''; hub.stdout.on('data', d => out += d); hub.stderr.on('data', d => /Exception/.test(d) && console.error(String(d)));
(async () => {
  const code = (await until(() => out.match(/code: (\d{8})/), 'start', 60000))[1], b = await chromium.launch(), c = await b.newContext({ viewport: { width: 1280, height: 800 } }), p = await c.newPage(), errs = [];
  const shot = n => p.screenshot({ path: `/tmp/routines-${n}.png` }), api = u => p.evaluate(async u => (await fetch('/api/' + u)).json(), u), light = async n => (await api('house')).devices.find(d => d.name === n), said = t => until(async () => (await p.textContent('#say')).includes(t), 'said: ' + t);
  const post = (u, m, v) => p.evaluate(async ([u, m, v]) => (await fetch('/api/' + u, { method: m, headers: { 'X-Hub': '1', 'Content-Type': 'application/json' }, body: JSON.stringify(v) })).json(), [u, m, v]);
  p.on('pageerror', e => errs.push(e.message)); p.on('dialog', d => d.accept()); await p.route(/^https?:\/\/(?!localhost)/, r => r.abort());
  await until(() => fetch(U), 'listening'); await p.goto(U + '/routines'); await p.waitForURL(U + '/pair'); await p.fill('#code', code); await p.fill('#name', 'Computer'); await p.click('button'); await p.waitForURL(U + '/'); await until(() => p.evaluate(() => Object.keys(HUB.base).length > 5), 'first sync');
  await post('house/find/wiz', 'POST', {}); const ds = (await api('house')).devices; await post('house/device/' + ds[0].id, 'PUT', { name: 'Floor <b>lamp', room: 'Living room' }); await post('house/device/' + ds[1].id, 'PUT', { name: 'Table lamp', room: 'Living room' });
  await p.evaluate(async () => { await houseSource.load(); go('house') }); await shot('house'); await p.setViewportSize({ width: 390, height: 800 }); await shot('house-phone'); await p.setViewportSize({ width: 1280, height: 800 }); await p.click('.hs-r >> text=Routines'); await p.frameLocator('#hpf').locator('#new').waitFor(); assert.ok(await p.isVisible('#rail')); await p.evaluate(() => { if (!tabletBack()) history.back() }); await until(() => p.evaluate(() => cur === 'house' && document.querySelector('#hpf')?.hidden !== false), 'back to House'); await p.goto(U + '/routines'); console.log('ok row in House');

  await p.waitForSelector('text=Let the house do it'); await shot('empty'); await p.click('#new'); await p.click('[data-do=save]'); await said('Give the routine a name'); await p.fill('#name', 'Movie <i>night'); await p.click('[data-do=save]'); await said('Choose at least one device');
  const row = n => p.locator('.d', { hasText: n }); await row('Floor').locator('[data-set=on]').click(); await row('Floor').locator('input[type=range]').fill('30'); await row('Floor').locator('[title=Violet]').click(); await row('Table lamp').locator('[data-set=off]').click();
  await p.click('#new'); await said('Not saved yet'); await shot('editor'); await p.click('[data-do=save]'); await said('Saved.');
  await post('house/device/' + ds[1].id, 'POST', { on: 1 }); await p.click('[data-run]'); await until(async () => { const a = await light('Floor <b>lamp'), t = await light('Table lamp'); return a.on && a.b === 30 && a.c === '#7d00ff' && !t.on }, 'ran'); console.log('ok make and run');

  await p.click('#new'); await p.click('[data-at=sunset]'); await until(async () => (await p.textContent('#sum')).includes('town'), 'needs a town'); await post('docs/place', 'PUT', { rev: (await api('docs')).place?.rev || 0, value: { n: 'New York', la: 40.71, lo: -74, tz: 'America/New_York' } });
  await until(async () => (await p.textContent('#sum')).includes('Today, sunset is at'), 'sun time', 20000); await p.click('[data-shift="-15"]'); await p.click('[data-shift="-15"]'); await p.click('[data-day="7"]'); await p.fill('#name', 'Evening'); await p.click('[data-room="Living room"][data-to=on]'); await p.click('[data-do=save]'); await said('Saved.'); assert.match(await p.textContent('#sum'), /^30 minutes before sunset every day except Sunday\..*Runs next/); await shot('sunset');
  const ev = (await api('routines')).routines[1]; assert.deepEqual([ev.at, ev.shift, ev.days, ev.steps.length], ['sunset', -30, [1, 2, 3, 4, 5, 6], 2]);
  await p.click('[data-do=pause]'); await said('Paused'); assert.equal((await api('routines')).routines[1].enabled, false); await p.click('[data-do=pause]'); await said('On again'); console.log('ok sunset and pause');

  // The hub runs it by itself, to the minute.
  const zone = (await api('routines')).zone, soon = new Date(Date.now() + (new Date().getSeconds() > 45 ? 120e3 : 60e3)).toLocaleTimeString('en-GB', { hour: '2-digit', minute: '2-digit', timeZone: zone });
  await post('house/device/' + ds[0].id, 'POST', { on: 0 }); await p.click('#new'); await p.fill('#name', 'Soon'); await p.click('[data-at=time]'); await p.fill('#time', soon); await p.click('[data-do=copy]'); await row('Floor').locator('[data-set=on]').click(); await p.click('[data-do=save]'); await said('Saved.'); assert.match(await p.textContent('#sum'), /Runs next today/);
  await until(async () => (await light('Floor <b>lamp')).on, 'ran on time', 130000); assert.equal(new Date().toLocaleTimeString('en-GB', { hour: '2-digit', minute: '2-digit', timeZone: zone }), soon); console.log('ok on time');

  hub.stdin.write('silent 2\n'); await until(async () => (await light('Table lamp')).off, 'gone', 30000); await p.locator('.r', { hasText: 'Evening' }).locator('.go').click(); await until(async () => (await p.textContent('#list')).includes('Table lamp did not respond'), 'says what failed', 30000); await shot('failed'); console.log('ok failure shown');
  await p.locator('.r', { hasText: 'Soon' }).locator('.o').click(); await p.click('[data-do=delete]'); await p.click('text=Tap again to delete'); await until(async () => (await api('routines')).routines.length === 2, 'deleted'); await p.waitForSelector('text=Choose a routine');

  for (const [w, h, n] of [[800, 1280, 'tall'], [390, 800, 'phone']]) { await p.setViewportSize({ width: w, height: h }); await shot(n + '-list'); await p.click('.o >> nth=1'); await shot(n); assert.ok(await p.evaluate(() => document.documentElement.scrollWidth <= innerWidth), n + ' fits'); await p.click('.back') }
  // On the tablet itself, which may have no time picker of its own.
  await p.setViewportSize({ width: 1280, height: 800 }); await p.addInitScript(() => { window.TabletScreen = {} }); await p.reload(); await p.click('#new'); await p.click('[data-at=time]'); await p.click('[data-t="21:00"]'); await p.click('text=+1 min'); assert.equal(await p.inputValue('#time'), '21:01'); await p.click('#pick >> text=/^AM$/'); assert.equal(await p.inputValue('#time'), '09:01'); await shot('tablet');
  await p.reload(); await p.emulateMedia({ colorScheme: 'dark' }); await p.click('.o >> nth=1'); await shot('dark'); console.log('ok on the tablet');
  assert.deepEqual(errs, []); await b.close(); console.log('ALL OK');
})().catch(e => { console.error(e, out.slice(-300)); process.exitCode = 1 }).finally(() => { hub.stdin.end(); hub.kill(); setTimeout(() => process.exit(), 300) });
