// The script the Mac app runs in Apple Notes, against a stand-in for Notes. Usage: node --test test/notes-script.test.cjs
const test = require('node:test'), assert = require('assert/strict'), fs = require('fs'), path = require('path');
const code = fs.readFileSync(path.join(__dirname, '../mac/Sources/AppleNotes.swift'), 'utf8').match(/script = #"""\n([\s\S]*?)\n\s*"""#/)[1];
const text = b => b.replace(/<[^>]*>/g, '').replace(/&lt;/g, '<').replace(/&amp;/g, '&').replace(/&nbsp;/g, ' ');
let clock = 1000;
class Note {
  constructor({ body, id, name, locked = false, files = 0, says }) { Object.assign(this, { B: body, I: id ?? 'x' + ++clock, D: ++clock, locked, attachments: { length: files }, says });
    this.N = name ?? text((/^<div>(.*?)<\/div>/.exec(body) || [, body])[1]).trim() }
  id() { return this.I } name() { return this.N } modificationDate() { return new Date(this.D) } passwordProtected() { return this.locked } plaintext() { return this.says ?? text(this.B) }
  get body() { return () => this.B } set body(v) { this.B = v; this.D = ++clock }
}
function osa(list, what, input) {
  const all = k => () => list.map(n => n[k]()), notes = { push: n => list.push(n), byId: id => list.find(n => n.I === id) };
  for (const k of ['id', 'name', 'modificationDate', 'passwordProtected']) notes[k] = all(k);
  const app = { Note: p => new Note(p), folders: { byId: () => ({ notes }) } };
  const $ = { NSString: { alloc: { initWithDataEncoding: d => ({ js: d }) } }, NSFileHandle: { fileHandleWithStandardInput: { readDataToEndOfFile: JSON.stringify(input) } } };
  const out = new Function('Application', 'ObjC', '$', code + ';return run')(() => app, { import() {} }, $)([what, 'f']);
  return what === 'stamp' ? out : JSON.parse(out);
}
const read = n => osa([n], 'notes')[0];

test('only notes that lose nothing are plain', () => {
  const b = '<div><h1>Wifi</h1></div>\n<div>5 &lt; 6 <b>ok</b></div>\n<div><br></div>\n';
  assert.deepEqual({ ...read(new Note({ body: b, id: 'a' })), at: 0 }, { id: 'a', t: 'Wifi', b: '\n<div>5 &lt; 6 <b>ok</b></div>\n<div><br></div>\n', at: 0, cut: false, plain: true });
  assert.deepEqual((({ cut, plain }) => ({ cut, plain }))(read(new Note({ body: '<div>T</div><div>' + 'a'.repeat(100001) + '</div>' }))), { cut: true, plain: false });
  assert.equal(read(new Note({ body: '<div><b><span style="font-size: 24px">Wifi</span></b><br></div><div>a</div>' })).plain, true);
  for (const x of ['<ul><li>a</li></ul>', '<object><table></table></object>', '<div><img src="data:x"></div>', '<div><font color="#f00">a</font></div>', '<div><a href="x">a</a></div>', '<tt>a</tt>', '<div style="x">a</div>'])
    assert.equal(read(new Note({ body: '<div>T</div>' + x })).plain, false, x);
  assert.equal(read(new Note({ body: '<div>T</div>', files: 1 })).plain, false);
  assert.equal(read(new Note({ body: '<div>T</div><div>a</div>', says: 'T\na #tag' })).plain, false);
  assert.deepEqual(osa([new Note({ body: '<div>T</div>', locked: true })], 'notes'), []);
});

test('writes only the note the tablet saw', () => {
  const n = new Note({ body: '<div><b><span style="font-size: 24px">Wifi</span></b><br></div><div>old</div>', id: 'a' }), list = [n], at = n.D, job = { ext: 'a', t: 'Wifi', b: '<div>new</div>', at, trust: false };
  assert.equal(osa(list, 'write', { ...job, at: at - 1 }), null); assert.equal(osa(list, 'write', { ...job, ext: 'z' }), null);
  n.locked = true; assert.equal(osa(list, 'write', job), null); n.locked = false;
  const done = osa(list, 'write', job); assert.deepEqual(done, { id: 'a', at: n.D });
  assert.equal(n.B, '<div><b><span style="font-size: 24px">Wifi</span></b><br></div><div>new</div>');
  osa(list, 'write', { ...job, t: 'A < B', at: n.D }); assert.match(n.B, /^<div><h1>A &lt; B<\/h1><\/div><div>new/);
  n.B = '<div>T</div><ul><li>a</li></ul>'; assert.equal(osa(list, 'write', { ...job, at: n.D }), null);
  assert.ok(osa(list, 'write', { ...job, at: n.D, trust: true })); // nobody touched it since this Mac wrote it
});

test('makes a new note', () => {
  const list = [], made = osa(list, 'write', { ext: null, t: 'Plan', b: '<ul><li>a</li></ul>', at: 0, trust: false });
  assert.equal(list.length, 1); assert.equal(made.id, list[0].I); assert.equal(read(list[0]).t, 'Plan'); assert.equal(read(list[0]).b, '<ul><li>a</li></ul>');
});
