// The House screen with stand-in lights. Usage: node test/house.cjs
const { chromium } = require('playwright'), { spawn } = require('child_process'), fs = require('fs'), os = require('os'), path = require('path'), assert = require('assert/strict');
const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'hub-')), root = path.join(__dirname, '..'), U = 'http://localhost:8425', args = [dir, path.join(root, 'web'), '8425'];
const until = async (f, what, ms = 12000) => { const t = Date.now(); for (;;) { try { const v = await f(); if (v) return v } catch {} if (Date.now() - t > ms) throw Error('timed out: ' + what); await new Promise(r => setTimeout(r, 80)) } };
// CP is the test classpath, to skip starting Gradle.
const hub = process.env.CP ? spawn('java', ['-cp', process.env.CP, 'hub.FakeHomeKt', ...args]) : spawn('gradle', ['-q', ':hub:fakeHome', `--args=${args.join(' ')}`], { cwd: root });
let out = ''; hub.stdout.on('data', d => out += d); hub.stderr.on('data', d => /Exception/.test(d) && console.error(String(d)));
(async () => {
  const code = (await until(() => out.match(/code: (\d{8})/), 'start', 60000))[1], b = await chromium.launch(), c = await b.newContext({ viewport: { width: 1280, height: 720 }, deviceScaleFactor: 1.5 }), p = await c.newPage(), errs = [];
  const shot = n => p.screenshot({ path: `/tmp/house-${n}.png` }), devices = () => p.evaluate(() => houseSource.list()), hubSays = () => p.evaluate(async () => (await (await fetch('/api/house')).json()).devices), named = async n => (await hubSays()).find(d => d.name === n), said = t => until(async () => (await p.textContent('#toast')).includes(t), 'message: ' + t);
  p.on('pageerror', e => errs.push(e.message)); await p.route(/^https?:\/\/(?!localhost)/, r => r.abort());
  await until(() => fetch(U), 'listening'); await p.goto(U); await p.fill('#code', code); await p.fill('#name', 'Tablet'); await p.click('button'); await p.waitForURL(U + '/'); await until(() => p.evaluate(() => Object.keys(HUB.base).length > 5), 'first sync');
  await p.evaluate(() => go('house')); await p.waitForSelector('text=Find Wiz devices'); await shot('empty');
  assert.equal(await p.locator('.hs-t').count(), 0, 'no sample devices'); assert.equal(await p.locator('[data-hs="wifi"]').count(), 0, 'no Wi-Fi button off the tablet');
  await p.route('**/api/house/find/wiz', r => r.fulfill({ json: { new: 0, covered: '192.168.20.1 to 192.168.23.254' } })); await p.evaluate(() => { window.TabletScreen = { openWifi() { window.wifi = 1 } } });
  await p.click('text=Find Wiz devices'); await p.waitForSelector('.hs-e >> text=192.168.20.1 to 192.168.23.254'); await said('No Wiz devices found'); await new Promise(r => setTimeout(r, 1000)); await shot('miss');
  await p.click('text=Change Wi-Fi'); assert.equal(await p.evaluate(() => window.wifi), 1); await p.unroute('**/api/house/find/wiz');
  await p.click('text=Enter an address'); await p.fill('#hs-at', '8.8.8.8'); await p.click('#hsaf button'); await until(async () => (await p.textContent('#hs-say')).includes('No Wiz device answered'), 'refused address');
  await p.fill('#hs-at', '127.0.1.3'); await p.click('#hsaf button'); await until(async () => (await p.textContent('#hs-say')).includes('Added'), 'added by address'); await shot('address');
  await p.evaluate(async () => { await hsApi('/device/' + houseSource.list()[0].id, 'DELETE'); closeSheet(); await houseSource.load() }); await p.waitForSelector('.hs-e'); console.log('ok nothing found');

  await p.click('text=Find Wiz devices'); await until(async () => (await p.locator('.hs-t').count()) === 5, 'five tiles', 20000); await said('Found 5 new devices'); await shot('found'); console.log('ok find');
  await p.click('.hs-t >> nth=0'); await until(async () => (await named('Wiz light 1')).on === 1, 'on'); await p.click('.hs-t >> nth=0'); await until(async () => (await named('Wiz light 1')).on === 0, 'off');
  const box = await p.locator('.hs-t >> nth=0').boundingBox(); await p.mouse.move(box.x + 20, box.y + 40); await p.mouse.down(); for (let i = 1; i <= 8; i++) await p.mouse.move(box.x + 20 + i * (box.width * .7 - 20) / 8, box.y + 40); await p.mouse.up();
  await until(async () => { const d = await named('Wiz light 1'); return d.on === 1 && d.b > 55 && d.b < 85 }, 'dimmed by sliding'); console.log('ok tap and slide');

  await p.evaluate(() => HS_ACT.open(houseSource.list()[0].id)); await p.locator('#sheet').evaluate(e => e.scrollTop = 1e4); await shot('sheet'); assert.deepEqual(await p.locator('[data-hs="white"]').allTextContents(), ['Candle', 'Warm white', 'Neutral', 'Cool white']); await p.locator('#sheet [data-hs="color"]').nth(1).click(); await until(async () => (await named('Wiz light 1')).c, 'color');
  await p.locator('#sheet [data-hs="white"]').first().click(); await until(async () => !(await named('Wiz light 1')).c, 'white');
  await p.click('text=Name and room'); await p.fill('#hs-nm', 'Floor <b>lamp'); await p.fill('#hs-rm', 'Living room'); await p.click('text=Blink it'); await shot('name');
  await new Promise(r => setTimeout(r, 6000)); assert.equal(await p.inputValue('#hs-nm'), 'Floor <b>lamp', 'typing survives a refresh');
  await p.click('#sheet >> text=Save'); await until(async () => (await named('Floor <b>lamp'))?.room === 'Living room', 'renamed'); await p.waitForSelector('.hs-t >> text=Floor <b>lamp'); console.log('ok name and room');

  const locked = (await devices()).find(d => d.name === 'Wiz light 5'); await p.evaluate(id => HS_ACT.toggle(id), locked.id); await said('only takes changes from the Wiz app');
  assert.equal((await devices()).find(d => d.id === locked.id).on, 0, 'shown as it really is'); await p.click('#toast button'); await p.click('[data-hs="key"][data-id="wiz"]'); await p.fill('#hs-key', '00112233445566778899aabbccddeeff'); await p.click('#sheet >> text=Connect'); await said('Wiz key saved');
  await p.evaluate(() => closeSheet()); await p.evaluate(id => HS_ACT.toggle(id), locked.id); await until(async () => (await named('Wiz light 5')).on === 1, 'signed change'); console.log('ok signing key');

  await p.evaluate(() => hsLinks()); await p.click('[data-hs="key"][data-id="govee"]'); await p.fill('#hs-key', 'wrong-key-1234567890'); await p.click('#sheet >> text=Connect'); await until(async () => (await p.textContent('#hs-say')).includes('did not accept'), 'wrong key');
  await p.fill('#hs-key', 'test-key-1234567890'); await shot('key'); await p.click('#sheet >> text=Connect'); await said('2 Govee devices connected'); await shot('links'); await p.evaluate(() => closeSheet()); await p.waitForSelector('.hs-t >> text=Lyra lamp');
  assert.ok(!(await p.content()).includes('test-key')); assert.ok(!JSON.stringify(await p.evaluate(() => ({ ...localStorage, s: JSON.stringify(S) }))).includes('test-key')); console.log('ok govee key');

  await p.evaluate(() => hsLinks()); await p.click('[data-hs="key"][data-id="smartlife"]'); await p.fill('#hs-id', 'testaccessid12345678'); await p.fill('#hs-sec', '0123456789abcdef0123456789abcdef'); await p.click('#hstf button'); await until(async () => (await p.textContent('#toast')).includes('3 Smart Life devices added'), 'smart life', 40000);
  await until(async () => (await p.textContent('#sheet')).includes('2 not found') || (await p.textContent('#sheet')).includes('1 not found'), 'says what is missing'); await p.locator('#sheet').evaluate(e => e.scrollTop = 1e4); await shot('smart'); await p.evaluate(() => closeSheet());
  await p.evaluate(() => hsSheet(houseSource.list().find(d => d.name === 'Power strip 1').id)); await p.click('text=Enter its address'); await p.fill('#hs-at', '127.0.4.2'); await p.click('#hsaf button'); await said('Found it'); await p.evaluate(() => closeSheet());
  await until(async () => (await named('Power strip 1')).on === 1, 'strip read', 15000); await p.evaluate(() => HS_ACT.toggle(houseSource.list().find(d => d.name === 'Desk lamp').id)); await until(async () => (await named('Desk lamp')).on === 1, 'lamp on'); console.log('ok smart life');

  await p.click('.hs-r [data-id="*"]'); await p.waitForSelector('text=Nothing here yet'); await p.click('text=Choose devices'); await p.click('.hs-v >> text=Desk lamp'); await p.click('.hs-v >> text=Coffee plug'); await until(async () => (await named('Desk lamp')).fav === 1 && (await named('Coffee plug')).fav === 1, 'favorites kept'); await shot('pick'); await p.evaluate(() => closeSheet()); await p.waitForSelector('#sheet', { state: 'hidden' });
  assert(!(await p.textContent('.hs-t:has-text("Desk lamp")')).includes('Not found'), 'a found device stops saying it is lost');
  assert.deepEqual((await p.locator('.hs-d .hs-n b').allTextContents()).sort(), ['Coffee plug', 'Desk lamp']); await shot('favorites'); await p.click('.hs-r [data-id="Whole house"]'); console.log('ok favorites');

  await p.evaluate(() => { HS.away = 1; render() }); await p.waitForSelector('.hs-a'); await shot('away'); await p.waitForSelector('.hs-a', { state: 'detached', timeout: 15000 }); console.log('ok another Wi-Fi');

  hub.stdin.write('silent 2\n'); await until(async () => (await named('Wiz light 2')).off === 1, 'gone', 30000); await until(async () => (await devices()).find(d => d.name === 'Wiz light 2').off, 'shown gone'); await shot('gone');
  hub.stdin.write('talk 2\n'); await until(async () => (await named('Wiz light 2')).off === 0, 'back', 15000); console.log('ok lost and found');
  await p.click('[data-hs="alloff"]'); await until(async () => (await hubSays()).filter(d => d.kind === 'light').every(d => !d.on), 'all off'); assert.equal((await named('Coffee plug')).on, 1, 'plugs stay on'); await p.click('#toast button'); await until(async () => (await named('Wiz light 5')).on === 1, 'undo'); console.log('ok all off and undo');

  
  for (const [w, h, n] of [[720, 1280, 'tall'], [390, 800, 'phone']]) { await p.setViewportSize({ width: w, height: h }); await p.evaluate(() => go('house')); await new Promise(r => setTimeout(r, 700)); await shot(n); assert.ok(await p.evaluate(() => document.documentElement.scrollWidth <= innerWidth && view.scrollWidth <= view.clientWidth), n + ' fits') }
  await p.reload(); await until(() => p.evaluate(() => houseSource.list().length === 10), 'devices after a reload'); assert.deepEqual(errs, []); await b.close(); console.log('ALL OK');
})().catch(e => { console.error(e, out.slice(-300)); process.exitCode = 1 }).finally(() => { hub.stdin.end(); hub.kill(); setTimeout(() => process.exit(), 300) });
