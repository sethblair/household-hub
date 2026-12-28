// The hub as a home server, with a stand-in for Tailscale Serve in front. Usage: node test/served.cjs
const{chromium}=require('playwright'),{spawn,execFileSync}=require('child_process'),http=require('http'),https=require('https'),fs=require('fs'),os=require('os'),path=require('path'),assert=require('assert/strict');
const dir=fs.mkdtempSync(path.join(os.tmpdir(),'hub-')),root=path.join(__dirname,'..'),bin=path.join(root,'hub/build/install/hub/bin/hub'),NAME='hub.tail1234.ts.net',U='https://localhost:8429/';
const until=async(f,what,ms=12000)=>{const t=Date.now();for(;;){try{const v=await f();if(v)return v}catch{}if(Date.now()-t>ms)throw Error('timed out: '+what);await new Promise(r=>setTimeout(r,80))}};
execFileSync('openssl',['req','-x509','-newkey','rsa:2048','-nodes','-days','2','-subj','/CN='+NAME,'-keyout',dir+'/k','-out',dir+'/c'],{stdio:'ignore'});
// 'up' passes requests on, 'silent' never answers, like a server whose power is off.
let mode='up';const front=https.createServer({key:fs.readFileSync(dir+'/k'),cert:fs.readFileSync(dir+'/c')},(q,s)=>{if(mode==='silent')return;
const h={...q.headers,host:NAME,'tailscale-user-login':'someone@example.com'};const p=http.request({port:8428,host:'127.0.0.1',path:q.url,method:q.method,headers:h},r=>{s.writeHead(r.statusCode,r.headers);r.pipe(s)});p.on('error',()=>{s.writeHead(502);s.end()});s.on('close',()=>p.destroy());q.pipe(p)}).listen(8429);
let h,b;const end=code=>{h?.kill();front.closeAllConnections();front.close();fs.rmSync(dir,{recursive:true,force:true});process.exit(code)};
(async()=>{const data=dir+'/data';h=spawn(bin,['server',data,root+'/web','8428',dir+'/key'],{stdio:'inherit'});
await until(async()=>(await fetch('http://127.0.0.1:8428/pair')).status===403,'start',20000);console.log('ok refuses callers that did not come through Serve');
const code=execFileSync(bin,['code',data]).toString().match(/code: (\d{8})/)[1];
b=await chromium.launch({args:['--ignore-certificate-errors']});const c=await b.newContext({viewport:{width:390,height:844},locale:'en-US',isMobile:true,hasTouch:true}),p=await c.newPage(),errs=[];
p.on('pageerror',e=>errs.push(e.message));await c.route(/^https?:\/\/(?!localhost)/,r=>r.abort());
await p.goto(U);assert.match(p.url(),/\/pair$/);await p.fill('#code',code);await p.fill('#name','Phone');await p.click('button');await p.waitForURL(U);
await until(()=>p.evaluate(()=>Object.keys(HUB.base).length>5),'first sync');console.log('ok paired with a code from the command');
await p.evaluate(()=>navigator.serviceWorker.ready.then(()=>1));
const kept=await until(()=>p.evaluate(async()=>{const k=(await(await caches.open('pages-1')).keys()).map(r=>new URL(r.url).pathname);return k.length>30&&k}),'page files kept');
assert(kept.every(k=>!k.startsWith('/api/')&&k!=='/pair'),kept.join());console.log('ok keeps page files only');
const manifest=await p.evaluate(async()=>(await(await fetch('/app.webmanifest')).json()).name);assert.equal(manifest,'Household');
await p.evaluate(()=>{S.events.push({id:uid(),day:key(new Date()),s:600,e:660,t:'Kept',w:'all',p:''});save()});
await until(()=>p.evaluate(()=>HUB.base.events.some(e=>e.t==='Kept')),'saved');
mode='silent';front.closeAllConnections();const t=Date.now();await p.reload({waitUntil:'load',timeout:30000});
assert(await p.evaluate(()=>HUB.offline&&S.events.some(e=>e.t==='Kept')));const ms=Date.now()-t;assert(ms<15000,ms+' ms');await until(()=>p.isVisible('#hub-off'),'notice');
console.log(`ok opens in ${(ms/1000).toFixed(1)} s with the server silent, and shows what it last saw`);await p.screenshot({path:'/tmp/served-offline.png'});
await p.evaluate(()=>{S.events.push({id:uid(),day:key(new Date()),s:700,e:760,t:'Added offline',w:'all',p:''});save()});await p.waitForTimeout(500);await p.reload();
// Meanwhile another screen deletes one event and renames another. The phone's old copy must not undo that.
const key=(await c.cookies()).find(x=>x.name==='hub_device');assert(key.secure&&key.httpOnly);
const api=(m,u,b)=>new Promise((ok,no)=>{const q=http.request({port:8428,host:'127.0.0.1',path:u,method:m,headers:{host:NAME,'tailscale-user-login':'x@example.com','x-hub':'1',cookie:'hub_device='+key.value,...(b?{'content-type':'application/json','content-length':Buffer.byteLength(b)}:{})}},r=>{let t='';r.on('data',d=>t+=d).on('end',()=>ok(JSON.parse(t)))});q.on('error',no);q.end(b)});
const ev=(await api('GET','/api/docs')).events,[x,y]=ev.value.filter(e=>e.t!=='Kept');
await api('PUT','/api/docs/events',JSON.stringify({rev:ev.rev,value:ev.value.filter(e=>e.id!==x.id).map(e=>e.id===y.id?{...e,t:'Renamed elsewhere'}:e)}));
mode='up';await until(()=>p.evaluate(()=>HUB.base.events?.some(e=>e.t==='Added offline')),'sent later',40000);console.log('ok a change made offline survives a reload and is sent later');
const docs=JSON.parse(fs.readFileSync(data+'/docs/events.json')).value;assert(docs.some(e=>e.t==='Added offline')&&docs.some(e=>e.t==='Kept'));
assert(!docs.some(e=>e.id===x.id));assert.equal(docs.find(e=>e.id===y.id).t,'Renamed elsewhere');console.log('ok an old copy does not undo what others did');
// A phone that lost its copy while the server is off shows samples, which must never be sent.
const before=fs.readFileSync(data+'/docs/events.json','utf8');mode='silent';front.closeAllConnections();await p.goto('about:blank');await p.goto(U);
await p.evaluate(()=>{Storage.prototype.removeItem.call(localStorage,HUB.KEY);addEventListener('pagehide',e=>e.stopImmediatePropagation(),true)});
await c.addInitScript(()=>{if(location.protocol==='https:'&&!sessionStorage.once){sessionStorage.once=1;localStorage.clear()}});await p.reload();assert(await p.evaluate(()=>HUB.blank));
mode='up';await until(()=>p.evaluate(()=>!HUB.blank&&S.events.some(e=>e.t==='Added offline')),'real data back',40000);await p.waitForTimeout(1500);assert.equal(fs.readFileSync(data+'/docs/events.json','utf8'),before);console.log('ok samples never reach the household');
// The hub's own pages, whose scripts nothing else runs.
const page=async(u,sel,first)=>{await p.goto(U+u);await until(async()=>{const t=(await p.textContent(sel)).trim();return t&&t!==first},u+' page')};
await page('calendar','#now','Checking the calendar…');assert.match(await p.textContent('#now'),/hub icloud command/);await page('devices','main','');console.log('ok calendar page');
// Opening the pair page by hand loses nothing on a paired phone.
const left=()=>p.evaluate(async()=>[Object.keys(localStorage),await caches.keys()]);
await p.goto(U+'pair');await p.waitForTimeout(800);assert((await left())[0].includes('tablet-home-v1')&&(await left())[1].length===1);
const remove=async()=>api('DELETE','/api/devices/'+(await api('GET','/api/devices')).find(d=>d.me).id),empty=()=>until(async()=>{const l=await left();return/\/pair$/.test(p.url())&&!l[0].length&&!l[1].length},'copy dropped',30000);
// Removed while the app is closed.
await p.evaluate(()=>localStorage.setItem('wx-place','{"name":"Home"}'));await p.goto('about:blank');await remove();await p.goto(U);await empty();console.log('ok a phone removed while closed drops its copy');
// Removed while it is open.
await p.fill('#code',execFileSync(bin,['code',data]).toString().match(/code: (\d{8})/)[1]);await p.fill('#name','Phone');await p.click('button');await p.waitForURL(U);await until(()=>p.evaluate(()=>Object.keys(HUB.base).length>5),'paired again');
key.value=(await c.cookies()).find(x=>x.name==='hub_device').value;await p.evaluate(()=>{localStorage.setItem('wx-place','{"name":"Home"}')});await remove();await empty();console.log('ok a phone removed while open drops its copy');
assert.deepEqual(errs,[]);await b.close();console.log('ALL OK');end(0)})().catch(async e=>{console.error('FAIL',e);await b?.close();end(1)});
