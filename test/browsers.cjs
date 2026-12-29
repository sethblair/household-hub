// Two separate browsers on one hub. Usage: node test/browsers.cjs
const{chromium}=require('playwright'),{spawn}=require('child_process'),fs=require('fs'),os=require('os'),path=require('path'),assert=require('assert/strict');
const dir=fs.mkdtempSync(path.join(os.tmpdir(),'hub-'));const root=path.join(__dirname,'..');let out='';
const start=()=>{out='';const h=spawn(path.join(root,'hub/build/install/hub/bin/hub'),[dir,path.join(root,'web'),'8421']);h.stdout.on('data',d=>out+=d);return h};
const until=async(f,what,ms=12000)=>{const t=Date.now();for(;;){try{const v=await f();if(v)return v}catch{}if(Date.now()-t>ms)throw Error('timed out: '+what);await new Promise(r=>setTimeout(r,80))}};
let h;(async()=>{h=start();await until(()=>/code: (\d{8})/.test(out),'start');const code=out.match(/code: (\d{8})/)[1];
const b=await chromium.launch(),errs=[];const U='http://localhost:8421/';
const open=async(name,w,he)=>{const c=await b.newContext({viewport:{width:w,height:he},locale:'en-US'});const p=await c.newPage();p.on('pageerror',e=>errs.push(name+': '+e.message));await p.route(/^https?:\/\/(?!localhost)/,r=>r.abort());return p};
const pair=async(p,code,name)=>{await until(async()=>(await fetch(U+'pair')).ok,'listening');await p.goto(U);assert.match(p.url(),/\/pair$/);await p.fill('#code',code);await p.fill('#name',name);await p.click('button');await p.waitForURL(U);await until(()=>p.evaluate(()=>Object.keys(HUB.base).length>5),'first sync')};
const A=await open('A',1280,800),B=await open('B',1100,760);
await pair(A,code,'Tablet');
await A.evaluate(()=>{STG.sec='hub';go('settings')});await A.click('text=Manage');const D=A.frameLocator('#hpf');await D.locator('#add').click();const c2=(await until(()=>D.locator('#c').textContent(),'code')).replace(' ','');
await A.screenshot({path:'/tmp/devices.png'});await pair(B,c2,'Laptop');await A.goto(U);
const n=(p,t)=>p.evaluate(t=>S.events.filter(e=>e.t===t).length,t);
const add=(p,t)=>p.evaluate(t=>{S.events.push({id:uid(),day:key(new Date()),s:600,e:660,t,w:'all',p:''});save()},t);
await add(A,'From tablet');await until(async()=>await n(B,'From tablet')===1,'A to B');console.log('ok A to B');
await add(B,'From laptop');await until(async()=>await n(A,'From laptop')===1,'B to A');console.log('ok B to A');
await Promise.all([add(A,'Same time A'),add(B,'Same time B')]);
await until(async()=>(await Promise.all([n(A,'Same time A'),n(A,'Same time B'),n(B,'Same time A'),n(B,'Same time B')])).every(x=>x===1),'both adds');console.log('ok simultaneous adds');
await A.evaluate(()=>{const x=S.events.find(e=>e.t==='From laptop');S.events=S.events.filter(e=>e!==x);save()});await until(async()=>await n(B,'From laptop')===0,'delete');console.log('ok delete');
await A.evaluate(()=>{S.theme='dark';railPut(['home','calendar']);scSet().level=40;sdSet().level=20;S.unit='C';save()});await until(()=>B.evaluate(()=>S.unit==='C'),'unit');assert.notEqual(await B.evaluate(()=>S.theme),'dark');assert.deepEqual(await B.evaluate(()=>[railIds().length>2,scSet().level,sdSet().level,'rail' in HUB.base]),[true,100,50,false]);console.log('ok shared and own settings');
// An open form is left alone, then catches up.
await B.evaluate(()=>eventSheet(S.events[0]));await add(A,'While editing');await new Promise(r=>setTimeout(r,1500));assert.equal(await n(B,'While editing'),0);assert(await B.isVisible('#sheet'));
await B.evaluate(()=>{closeSheet();document.activeElement.blur()});await until(async()=>await n(B,'While editing')===1,'catch up');console.log('ok editing not disturbed');
// Both screens mark a timer finished, one stops it.
await A.evaluate(()=>{timers().push({id:'tt',end:Date.now()+1e6,ms:1e6,n:'T'});save()});await until(()=>B.evaluate(()=>S.timers?.some(t=>t.id==='tt')),'timer');
await Promise.all([A.evaluate(()=>{S.timers=S.timers.filter(t=>t.id!=='tt');save()}),B.evaluate(()=>{S.timers.find(t=>t.id==='tt').note=1;save()})]);
await until(async()=>(await Promise.all([A,B].map(p=>p.evaluate(()=>!S.timers.some(t=>t.id==='tt'))))).every(Boolean),'timer stop');await new Promise(r=>setTimeout(r,800));assert(await A.evaluate(()=>!S.timers.some(t=>t.id==='tt')));console.log('ok stopped timer stays stopped');
// Dinners are shared by date, and the old undated list never reaches the hub.
await A.evaluate(()=>setDinner(key(day(1)),'Tacos'));await B.evaluate(()=>setDinner(key(day(2)),'Soup'));
await until(async()=>(await Promise.all([A,B].map(p=>p.evaluate(()=>dinner(1)==='Tacos'&&dinner(2)==='Soup'&&!('meals' in HUB.base))))).every(Boolean),'dinners');console.log('ok dinners by date');
// Hostile note from another screen.
await A.evaluate(()=>{S.notes.push({id:'evil',t:'Evil',b:'<p onclick="x()">hi<img src=x onerror="window.hacked=1"><script>window.hacked=1<\/script></p>',at:Date.now()});save()});
const nb=await until(()=>B.evaluate(()=>S.notes.find(x=>x.id==='evil')?.b),'note');assert.equal(nb,'<p>hi</p>');console.log('ok notes cleaned');
// Hub goes away and comes back.
h.kill();await new Promise(r=>h.on('exit',r));await add(B,'While offline');await until(()=>B.isVisible('#hub-off'),'offline notice');h=start();
await until(async()=>await n(A,'While offline')===1,'recover',25000);await until(async()=>!(await B.isVisible('#hub-off')),'notice gone');console.log('ok offline edits kept, pairing survives restart');
await A.goto(U);assert.equal(await n(A,'While offline'),1);await A.waitForTimeout(500);await A.screenshot({path:'/tmp/home.png'});
// A screen that starts the day after moves sample dates once.
const want=await A.evaluate(()=>S.events.filter(e=>e.sample).map(e=>e.day).sort().join());
await A.evaluate(()=>{const y=key(day(-1));S.events.forEach(x=>{if(x.sample)x.day=key(day(-1,unkey(x.day)))});S.todos.forEach(x=>{if(x.sample&&x.due)x.due=key(day(-1,unkey(x.due)))});S.seed=y;save()});
await until(()=>B.evaluate(()=>S.seed===key(day(-1))),'old seed');await Promise.all([A.reload(),B.reload()]);
await until(async()=>(await Promise.all([A,B].map(p=>p.evaluate(()=>S.seed===key(new Date())&&HUB.base.seed===S.seed&&S.events.filter(e=>e.sample).map(e=>e.day).sort().join())))).every(x=>x===want),'sample dates');console.log('ok sample dates move once');
// The wall tablet shows whether Tailscale is on, and connects it.
{const T=await A.context().newPage();T.on('pageerror',e=>errs.push(e.message));await T.addInitScript(()=>{let s='off';window.TabletScreen={tailscale:()=>s,connectTailscale(){s='on'},openTailscale(){window.opened=1},openVpn(){}}});await T.goto(U);
await T.evaluate(()=>{STG.sec='hub';go('settings')});await until(()=>T.isVisible('#hub-tail >> text=Off, so'),'tailscale off');await T.screenshot({path:'/tmp/tail.png'});await T.click('#hub-tail >> text="Connect"');await until(()=>T.isVisible('#hub-tail >> text=Connected, so'),'tailscale on');
assert.equal(await T.locator('#hub-tail >> text="Connect"').count(),0);await T.click('text="Open Tailscale"');assert.equal(await T.evaluate(()=>window.opened),1);await T.close()}
await A.evaluate(()=>{STG.sec='hub';go('settings')});assert.equal(await A.locator('#hub-tail .sr').count(),0);console.log('ok tailscale row on the tablet only');
// The calendar page works, and says this hub has no calendar.
await A.goto(U+'calendar');await until(async()=>/no calendar/.test(await A.textContent('#now')),'calendar page');console.log('ok calendar page');
// Remove the laptop.
await A.goto(U+'devices');await A.click('[aria-label="Remove Laptop"]');await A.click('text=Tap again to remove');await until(()=>/\/pair$/.test(B.url()),'kicked out',25000);console.log('ok removed screen is locked out');await B.screenshot({path:'/tmp/pair.png'});
assert.deepEqual(errs,[]);await b.close();h.kill();fs.rmSync(dir,{recursive:true});console.log('ALL OK')})().catch(e=>{h?.kill();console.error('FAIL',e);process.exit(1)});
