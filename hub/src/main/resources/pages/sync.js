// Keeps this screen and the hub in step. Loaded after the app, whose shared state is the global `S`.
const HubMerge=(()=>{
const same=(a,b)=>JSON.stringify(a)===JSON.stringify(b);
const byId=v=>Array.isArray(v)&&v.every(x=>x&&typeof x==='object'&&typeof x.id==='string');
const flat=v=>Array.isArray(v)&&v.every(x=>typeof x!=='object');
const obj=v=>v&&typeof v==='object'&&!Array.isArray(v);
// Order matters in some lists: the first weather place is home. Keep the order of the side that moved things, this
// screen's if both did, and put what only the other side has right after the item it followed there.
function order(b,m,t){const both=new Set(b.filter(x=>m.includes(x)&&t.includes(x))),seq=l=>l.filter(x=>both.has(x)).join('\n');
const[lead,rest]=seq(m)!==seq(b)?[m,t]:[t,m],out=[...lead];
rest.forEach((x,i)=>{if(!out.includes(x))out.splice(i?out.indexOf(rest[i-1])+1:0,0,x)});return out}
// Three-way merge. `base` is what both sides last agreed on. A real clash keeps this screen's version.
// With `gone`, a deletion wins even if the other side changed the item.
function merge(base,mine,theirs,gone){
if(same(mine,theirs)||same(mine,base))return theirs;
if(same(theirs,base))return mine;
if(byId(mine)&&byId(theirs)&&(base===undefined||byId(base))){
const B=new Map((base||[]).map(x=>[x.id,x])),M=new Map(mine.map(x=>[x.id,x])),T=new Map(theirs.map(x=>[x.id,x])),out=[];
for(const id of order([...B.keys()],[...M.keys()],[...T.keys()])){const b=B.get(id),m=M.get(id),t=T.get(id);
if(m&&t)out.push(merge(b,m,t));
// Deleted on one side: stays deleted unless the other side edited it meanwhile.
else if(!b||(!gone&&!same(b,m||t)))out.push(m||t)}
return out}
if(flat(mine)&&flat(theirs)&&flat(base)){
// Same length: a list by position, where each place has its own meaning. Otherwise a list of choices, such as favorites.
if(mine.length===base.length&&theirs.length===base.length)return mine.map((m,i)=>m===base[i]?theirs[i]:m);
return[...theirs.filter(x=>mine.includes(x)||!base.includes(x)),...mine.filter(x=>!theirs.includes(x)&&!base.includes(x))]}
// Things without ids, such as strokes on a board: keep what either side added, drop what either side removed.
if(Array.isArray(mine)&&Array.isArray(theirs)){const J=l=>new Set((l||[]).map(x=>JSON.stringify(x))),b=J(base),m=J(mine),t=J(theirs);
return[...theirs.filter(x=>{const j=JSON.stringify(x);return m.has(j)||!b.has(j)}),...mine.filter(x=>{const j=JSON.stringify(x);return!t.has(j)&&!b.has(j)})]}
if(obj(mine)&&obj(theirs)){const b=obj(base)?base:{},out={};
for(const k of new Set([...Object.keys(theirs),...Object.keys(mine)])){const im=k in mine,it=k in theirs;
if(im&&it)out[k]=merge(b[k],mine[k],theirs[k]);
// The hub takes `sc` off once it has acted on it. A newer change here still needs its own.
else if(!(k in b)||!same(b[k],im?mine[k]:theirs[k])||k==='sc'&&im)out[k]=im?mine[k]:theirs[k]}
return out}
return mine}
return{merge,same}})();
if(typeof module!=='undefined')module.exports=HubMerge;
else(()=>{
const{merge,same}=HubMerge,copy=v=>JSON.parse(JSON.stringify(v)),head={'X-Hub':'1','Content-Type':'application/json'};
// Notes are HTML. Anything that arrives from another screen is cut down to plain formatting first.
const OK=new Set(['P','DIV','BR','B','STRONG','I','EM','U','S','H1','H2','H3','UL','OL','LI','SPAN','BLOCKQUOTE']);
const clean=h=>{const d=new DOMParser().parseFromString(String(h??''),'text/html');
[...d.body.querySelectorAll('*')].reverse().forEach(e=>{if(/^(SCRIPT|STYLE|IFRAME|OBJECT|TEMPLATE|SVG|MATH)$/i.test(e.tagName))return e.remove();
if(!OK.has(e.tagName))return e.replaceWith(...e.childNodes);[...e.attributes].forEach(a=>e.removeAttribute(a.name))});return d.body.innerHTML};
const safe=(k,v)=>k==='notes'&&Array.isArray(v)?v.map(n=>({...n,b:clean(n.b)})):v;
// Never swap data under someone's fingers.
let down=false,again=false,busy=false,timer;
const idle=()=>!down&&document.querySelector('#sheet').hidden&&document.querySelector('#viewer').hidden&&!H.edit&&!/^(INPUT|TEXTAREA|SELECT)$/.test(document.activeElement?.tagName)&&!document.activeElement?.isContentEditable&&!(cur==='board'&&Date.now()-lastTouch<3000);
let lastTouch=0;
for(const t of['pointerdown','pointerup','pointercancel'])addEventListener(t,()=>{down=t==='pointerdown';lastTouch=Date.now()},true);
const badge=document.createElement('div');badge.id='hub-off';badge.setAttribute('role','status');badge.hidden=true;
badge.style.cssText='position:fixed;left:50%;bottom:'+(innerWidth<700?96:10)+'px;transform:translateX(-50%);background:#111316;color:#fff;padding:8px 14px;font:600 14px/1.3 inherit;z-index:50;pointer-events:none';
badge.textContent='Not connected to the hub. Changes are kept here for now.';document.body.append(badge);
// Pictures from the household's album. The list is shared; the files stay on the hub.
const album=()=>{const v=(S.photos||[]).map(p=>({id:p.id,url:'/api/photos/'+encodeURIComponent(p.id),w:p.w,h:p.h,at:p.t,al:'',t:new Date(p.t).toLocaleDateString(undefined,{day:'numeric',month:'long',year:'numeric'})}));
U.mine=[...U.mine.filter(p=>!p.at),...v]};album();
const online=on=>{HUB.offline=!on;badge.hidden=on};
const soon=(ms=300)=>{clearTimeout(timer);timer=setTimeout(sync,ms)};
async function sync(){
if(busy){again=true;return}busy=true;
try{const r=await fetch('/api/docs');if(r.status===401)return HUB.out();if(!r.ok)throw 0;
const docs=await r.json();if(HUB.offline)listen();online(true);
// It opened without the hub and without a copy, so it only has made-up samples. Those must not reach the household.
if(HUB.blank)return location.reload();
let changed=false,waiting=false;
// Dinners are shared by date. The old undated list never leaves this screen.
if(typeof dinners==='function'){dinners();delete S.meals}
// The seed goes first: a screen that sees today's seed will not move the sample dates again.
// A screen that opened before anything was shared has only made-up values, so the hub's count.
// `v` goes last: until it is there, a new screen starts from its own samples and not from half of the shared data.
for(const k of[...new Set(['seed',...Object.keys(docs),...Object.keys(S)])].sort((a,b)=>(a==='v')-(b==='v'))){if(HUB.own.has(k))continue;
const d=docs[k],mine=S[k];
if(d&&d.rev!==HUB.rev[k]){
if(!idle()&&!same(d.value,mine)){waiting=true;continue}
const theirs=safe(k,d.value),m=mine===undefined||(HUB.fresh&&HUB.base[k]===undefined&&!Array.isArray(theirs))?theirs:merge(HUB.base[k],mine,theirs,k==='timers');
HUB.base[k]=copy(theirs);HUB.rev[k]=d.rev;
if(!same(m,mine)){S[k]=copy(m);changed=true}}
if(S[k]!==undefined&&!same(S[k],HUB.base[k])){const v=copy(S[k]);
const p=await fetch('/api/docs/'+k,{method:'PUT',headers:head,body:JSON.stringify({rev:HUB.rev[k]||0,value:v})});
if(p.ok){HUB.base[k]=v;HUB.rev[k]=(await p.json()).rev}
else if(p.status===409)again=true;
else if(p.status===401)return HUB.out();
else throw 0}}
if(changed){syncTags();album();localSet.call(localStorage,HUB.KEY,JSON.stringify(S));if(cur==='board')B.v=null;render()}
if(waiting)soon(1500);
unsent();await keepLook();
}catch{online(false);soon(5000)}
finally{busy=false;if(again){again=false;soon(50)}}}
// Remembers what the hub does not have yet, and what it was before, in case this screen restarts first.
function unsent(){if(HUB.blank)return;const u={};for(const k of Object.keys(S))if(!HUB.own.has(k)&&S[k]!==undefined&&!same(S[k],HUB.base[k]))u[k]={base:HUB.base[k],rev:HUB.rev[k]||0};
try{if(Object.keys(u).length)localSet.call(localStorage,'hub-unsent',JSON.stringify(u));else localStorage.removeItem('hub-unsent')}catch{}}
// What is this screen's own goes to the hub too, for this screen only.
async function keepLook(){const L=HUB.look,values={},pages={};for(const k of HUB.own)if(S[k]!==undefined)values[k]=S[k];
for(const k of L.pages){const v=localStorage.getItem(k);if(v!==null)pages[k]=v}
const now=JSON.stringify({values,pages});if(now===L.sent)return;
const r=await fetch('/api/look',{method:'PUT',headers:head,body:now});if(!r.ok)return;
L.sent=now;L.rev=(await r.json()).rev;localSet.call(localStorage,'hub-look',L.rev)}
// The app saves to localStorage after every change. That is the cue to share it.
const localSet=Storage.prototype.setItem;
Storage.prototype.setItem=function(k,v){if(HUB.gone&&this===localStorage)return;localSet.call(this,k,v);if(this===localStorage&&(k===HUB.KEY||HUB.look.pages.includes(k))){if(k===HUB.KEY)unsent();soon()}};
// A page for the hub in the app's own Settings.
if(typeof SECS!=='undefined'){SECS.splice(-1,0,['hub','Screens and backup','house']);
// Phones and computers reach the tablet through Tailscale, which is an app of its own there.
const tail=()=>window.TabletScreen?.tailscale?.()||'none',tailRow=(s=tail())=>s==='none'?'':sRow('Tailscale',s==='on'?'Connected, so your phones and computers can reach this tablet':'Off, so your phones and computers can’t reach this tablet',`<div class="row">${s==='on'?'':'<button class="btn" onclick="TabletScreen.connectTailscale()">Connect</button>'}<button class="btn q" onclick="TabletScreen.openTailscale()">Open Tailscale</button></div>`)+sRow('Always-on Tailscale','In Android’s list, tap the gear next to Tailscale, then turn on Always-on VPN','<button class="btn q" onclick="TabletScreen.openVpn()">Open the list</button>');
if(tail()!=='none'){let was;setInterval(()=>{const e=$('#hub-tail');if(!e)return was=null;const s=tail();if(was!==s){was=s;e.innerHTML=tailRow(s)}},1500)}
PAGE.hub=()=>sRow('Calendar','Choose the one household calendar to show','<button class="btn" onclick="pageOpen(\'/calendar\')">Open</button>')+sRow('Connected screens','Add a phone or computer, or remove one','<button class="btn" onclick="pageOpen(\'/devices\')">Manage</button>')+sRow('Send from a phone','Add a share button to an iPhone, for recipes and calendars','<button class="btn q" onclick="pageOpen(\'/share\')">Set up</button>')+`<div id="hub-tail">${tailRow()}</div>`+sRow('Backup','One file, locked with a password','<button class="btn q" onclick="pageOpen(\'/devices#b\')">Open</button>')+sRow('App version','See what this tablet runs, and update it','<button class="btn q" onclick="pageOpen(\'/update\')">Open</button>')+'<p class="dim">Events, reminders, notes and tags are shared by every connected screen. Theme, screensaver, sound, rail and home layout belong to this screen only. To use the same ones as another screen, open Manage.</p>'}
// The wall tablet says once when a new version is ready.
if(window.TabletScreen){let told;const look=async()=>{try{const u=await(await fetch('/api/update')).json();if(u.ready&&u.ready!==told&&!u.installing&&!u.overnight){told=u.ready;toast(`Version ${u.ready} is ready`,'See it',()=>pageOpen('/update'))}}catch{}};setTimeout(look,20000);setInterval(look,36e5)}
// For the calendar screen: when the household calendar last answered, and a way to ask it now.
// Both give {connected, synced, problem}: `synced` is a time in ms, or 0 before the first answer.
HUB.calendar={state:()=>ask('state'),refresh:async()=>{const r=await ask('refresh',{method:'POST',headers:head,body:'{}'});soon(0);return r}};
async function ask(what,o){const r=await fetch('/api/calendar/'+what,o);if(r.status===401)HUB.out();if(!r.ok)throw Error('The hub did not answer. Try again.');return r.json()}
let es;const listen=()=>{es?.close();es=new EventSource('/api/changes');es.onmessage=()=>soon(50);es.onerror=()=>soon(2000)};
listen();if(HUB.offline){online(false);soon(1000)}addEventListener('online',listen);document.addEventListener('visibilitychange',()=>{if(!document.hidden)soon(50)});
// Only over https, which is the home server. The tablet's own hub is always there when its screen is.
if(location.protocol==='https:')navigator.serviceWorker?.register('/sw.js').catch(()=>{});
})();
