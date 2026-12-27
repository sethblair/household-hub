const{test}=require('node:test'),a=require('node:assert/strict'),{merge}=require('../hub/src/main/resources/pages/sync.js');
const e=(id,t)=>({id,t});
test('both add',()=>a.deepEqual(merge([e('a',1)],[e('a',1),e('m',2)],[e('a',1),e('t',3)]).map(x=>x.id).sort(),['a','m','t']));
test('delete on one side stays deleted',()=>{a.deepEqual(merge([e('a',1),e('b',1)],[e('a',1)],[e('a',2),e('b',1)]),[e('a',2)]);a.deepEqual(merge([e('a',1),e('b',1)],[e('a',2),e('b',1)],[e('a',1)]),[e('a',2)])});
test('edit beats delete',()=>a.deepEqual(merge([e('a',1),e('b',1)],[e('b',1)],[e('a',5),e('b',2)]).length,2));
test('different fields of one item both survive',()=>a.deepEqual(merge([{id:'a',t:1,d:1}],[{id:'a',t:2,d:1}],[{id:'a',t:1,d:2}]),[{id:'a',t:2,d:2}]));
test('same field clash keeps this screen',()=>a.equal(merge('x','mine','theirs'),'mine'));
test('unchanged side gives way',()=>{a.equal(merge(1,1,2),2);a.equal(merge(1,2,1),2)});
test('first contact with no base joins lists',()=>a.equal(merge(undefined,[e('m',1)],[e('t',1)]).length,2));
test('emptying a list is kept',()=>a.deepEqual(merge([e('a',1)],[],[e('a',1)]),[]));
test('settings objects merge by field',()=>a.deepEqual(merge({p:1,q:1},{p:2,q:1},{p:1,q:2,r:1}),{p:2,q:2,r:1}));
test('same-length lists merge by position',()=>a.deepEqual(merge(['x','','z'],['x','soup','z'],['tacos','','z']),['tacos','soup','z']));
test('favorites keep both additions and removals',()=>a.deepEqual(merge(['a','b'],['a','b','m'],['b']),['b','m']));
test('a stopped timer stays stopped',()=>{const t=[{id:'t',end:5}],o=[{id:'t',end:5,over:1}];a.deepEqual(merge(t,[],o,true),[]);a.deepEqual(merge(t,o,[],true),[])});
test('dinners merge by date',()=>{const d=(id,t)=>({id,t});
a.deepEqual(merge([d('2026-12-27','x'),d('2026-12-28','')],[d('2026-12-27','x'),d('2026-12-28','soup')],[d('2026-12-27','tacos'),d('2026-12-28',''),d('2027-01-04','pie')]),[d('2026-12-27','tacos'),d('2026-12-28','soup'),d('2027-01-04','pie')])});
const ids=l=>l.map(id=>({id})),names=l=>l.map(x=>x.id).join('');
test('the first item stays first when both screens change a list',()=>{
a.equal(names(merge(ids(['h','a','b']),ids(['b','h','a']),ids(['h','a','b','c']))),'bcha'); // new home here, a place added there
a.equal(names(merge(ids(['h','a','b']),ids(['h','a','b','c']),ids(['b','h','a']))),'bcha'); // the other way round
a.equal(names(merge(ids(['h','a']),ids(['n','h','a']),ids(['h','a','c']))),'nhac'); // a new place made home
a.equal(names(merge(ids(['h','a']),ids(['h','a','c']),ids(['n','h','a']))),'nhac');
a.equal(names(merge(ids(['h','a','b']),ids(['a','b']),ids(['h','a','b','c']))),'abc'); // home removed
a.equal(names(merge(ids(['h','a','b']),ids(['a','h','b']),ids(['b','h','a']))),'ahb')}); // both moved: this screen's
test('a new tag stays before Shared',()=>a.equal(names(merge(ids(['x','all']),ids(['x','m','all']),ids(['x','t','all']))),'xmtall'));

test('strokes drawn on two screens at once are both kept, and an erased one stays erased', () => {
  const bd = s => [{ id: 'b1', t: 'Board', s, n: [] }], k = ['#111', [1, 2]], b = ['#111', [3, 4]], c = ['#f00', [5, 6]], d = ['#0f0', [7, 8]];
  a.deepEqual(merge(bd([k, b]), bd([k, b, c]), bd([b, d])), bd([b, d, c]));
  a.deepEqual(merge(bd([]), bd([c]), bd([d])), bd([d, c]));
});

test('a second change to a repeating event still says which ones it is for', () => {
  const e = (s, sc) => ({ id: 'e1', s, ...(sc && { sc }) });
  a.deepEqual(merge([e(660, 'all')], [e(720, 'all')], [e(660)]), [e(720, 'all')]);
  a.deepEqual(merge([e(660, 'all')], [e(660, 'all')], [e(660)]), [e(660)]);
});
