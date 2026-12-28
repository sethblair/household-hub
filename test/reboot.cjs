// The hub is stopped without warning and a screen loses its own storage. Usage: node test/reboot.cjs
const{chromium}=require('playwright'),{spawn}=require('child_process'),fs=require('fs'),os=require('os'),path=require('path'),assert=require('assert/strict');
const dir=fs.mkdtempSync(path.join(os.tmpdir(),'hub-')),root=path.join(__dirname,'..'),U='http://localhost:8427/';let out='',h;
const start=()=>{out='';h=spawn(path.join(root,'hub/build/install/hub/bin/hub'),[dir,path.join(root,'web'),'8427']);h.stdout.on('data',d=>out+=d)};
const until=async(f,what,ms=15000)=>{const t=Date.now();for(;;){try{const v=await f();if(v)return v}catch{}if(Date.now()-t>ms)throw Error('timed out: '+what);await new Promise(r=>setTimeout(r,80))}};
(async()=>{start();await until(()=>/code: (\d{8})/.test(out),'start');const b=await chromium.launch(),errs=[];
const open=async()=>{const c=await b.newContext({viewport:{width:1280,height:800},locale:'en-US'}),p=await c.newPage();p.on('pageerror',e=>errs.push(e.message));await p.route(/^https?:\/\/(?!localhost)/,r=>r.abort());return p};
const pair=async(p,code,name)=>{await until(async()=>(await fetch(U+'pair')).ok,'listening');await p.goto(U);await p.fill('#code',code);await p.fill('#name',name);await p.click('button');await p.waitForURL(U)};
const A=await open(),B=await open();await pair(A,out.match(/code: (\d{8})/)[1],'Wall');
const code=await A.evaluate(async()=>(await(await fetch('/api/pair/code',{method:'POST',headers:{'X-Hub':'1'},body:'{}'})).json()).code);await pair(B,code,'Phone');
const own=p=>p.evaluate(()=>JSON.stringify([S.theme,railIds(),S.home,svSet(),scSet(),sdSet(),S.motion,S.hview,localStorage.getItem('wx-early'),WS,S.unit]));
await A.evaluate(()=>{sPut('theme','dark');sPut('saver.after',20);sPut('sound.level',35);sPut('screen.night',true);sPut('motion',false);sPut('hview','7');sPut('early',true);sPut('ws','1');sPut('unit','C');railPut(['calendar','home','notes']);S.home.pop();save()});
const want=await own(A),plain=await own(B);await until(async()=>(await A.evaluate(async()=>(await(await fetch('/api/look')).json()).values?.theme))==='dark','saved on the hub');
// Pulled plug.
h.kill('SIGKILL');await new Promise(r=>h.on('exit',r));start();await until(async()=>(await fetch(U+'pair')).ok,'back');
await A.goto(U);assert.equal(await own(A),want);console.log('ok settings after a power cut');
await until(()=>A.evaluate(()=>HUB.look.sent&&!localStorage.getItem('hub-unsent')),'all sent');
await A.evaluate(()=>{Object.defineProperty(window,'flush',{value(){}});removeEventListener('pagehide',flush);localStorage.clear()});
const c=A.context(),keep=await c.cookies();const A2=await b.newContext({viewport:{width:1280,height:800},locale:'en-US'});await A2.addCookies(keep);await c.close();
const N=await A2.newPage();N.on('pageerror',e=>errs.push(e.message));await N.route(/^https?:\/\/(?!localhost)/,r=>r.abort());await N.goto(U);
assert.equal(await own(N),want);console.log('ok settings after the browser lost its storage');
// Shared changes made while the hub is away reach it later, also when the page was opened again in between.
const name=t=>({id:'t'+t,day:'2027-01-05',s:600,e:660,t,w:'all',p:''});h.kill('SIGKILL');await new Promise(r=>h.on('exit',r));
await N.evaluate(e=>{S.events.push(e);S.hol='off';save()},name('Typed while away'));await N.waitForTimeout(700);start();await until(async()=>(await fetch(U+'pair')).ok,'back again');
await B.evaluate(e=>{S.events.push(e);save()},name('From the phone'));await until(()=>B.evaluate(async()=>(await(await fetch('/api/docs')).json()).events.value.some(e=>e.t==='From the phone')),'phone saved');await N.goto(U);
for(const p of[N,B])await until(()=>p.evaluate(()=>S.hol==='off'&&['Typed while away','From the phone'].every(t=>S.events.filter(e=>e.t===t).length===1)),'both changes');
await until(()=>N.evaluate(()=>!localStorage.getItem('hub-unsent')),'nothing left to send');console.log('ok shared changes made while the hub was away');
// A newer change here is not undone by the copy.
await N.evaluate(()=>{sPut('theme','light')});await N.waitForTimeout(900);await N.goto(U);assert.equal(await N.evaluate(()=>S.theme),'light');await N.waitForTimeout(700);assert.equal(await N.evaluate(()=>S.theme),'light');console.log('ok later changes win');
assert.notEqual(await B.evaluate(()=>S.theme),'light');
await B.goto(U+'devices');await B.click('text=Copy its settings');await B.screenshot({path:'/tmp/look-copy.png'});await B.click('text=Replace mine?');await B.waitForURL(U);await B.waitForTimeout(700);
assert.equal(await own(B),await own(N));await B.goto(U);assert.equal(await own(B),await own(N));console.log('ok copied to another screen');
// A shared document cannot stand in for a screen's own settings.
await B.evaluate(()=>fetch('/api/docs/theme',{method:'PUT',headers:{'X-Hub':'1'},body:'{"rev":0,"value":"dark"}'}));await N.goto(U);assert.equal(await N.evaluate(()=>S.theme),'light');console.log('ok own settings stay own');
assert.deepEqual(errs,[]);console.log('ALL OK');await b.close();h.kill();process.exit(0)})().catch(e=>{console.log('FAILED',e.message);h.kill();process.exit(1)});
