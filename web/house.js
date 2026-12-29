// House area: lights, plugs and scenes. Loads after home.js and before app.js.
// The screen only talks to houseSource, so a live source can replace the sample one
// without touching the interface:
// Keys for Govee, Wiz or Tuya belong in the hub behind it, never in this file.
//   list()            -> array of devices, in the shape of SAMPLE_HOUSE below
//   set(id, change)   -> sends {on, b, c, k} for one device; may return a promise that rejects
// Device fields: src = maker's service, kind = light | plug, b = brightness 1-100,
// c = color as #rrggbb, k = white warmth in kelvin (used when c is empty), can = what it supports.
Object.assign(ICON,{
'hs-lamp':'M8 4h8l3 8H5zM12 12v8M8.500 20h7','hs-bulb':'M9 17h6M10 20h4M9 17c0-2.500-3-3.500-3-7.500a6 6 0 0 1 12 0c0 4-3 5-3 7.500','hs-pendant':'M12 3v6M5 16a7 7 0 0 1 14 0zM10 19h4','hs-strip':'M4 8h12a3 3 0 0 1 0 6H8a2.500 2.500 0 0 0 0 5h12M7 8v.01M11 8v.01M15 8v.01','hs-bars':'M6 4v16M18 4v16M10 8h4v8h-4z',
'hs-plug':'M9 3.500V8M15 3.500V8M6.500 8h11v3.500a5.500 5.500 0 0 1-11 0zM12 17v4','hs-coffee':'M5 9h11v6a4 4 0 0 1-4 4H9a4 4 0 0 1-4-4zM16 10.500h1.500a2.500 2.500 0 0 1 0 5H16M8.500 3.500v2.500M12.500 3.500v2.500','hs-fan':'M12 12c-1-4 0-8 3-8s3 5-3 8zM12 12c4-1 8 0 8 3s-5 3-8-3zM12 12c1 4 0 8-3 8s-3-5 3-8zM12 12c-4 1-8 0-8-3s5-3 8 3z','hs-mist':'M12 4c3.500 4.500 5 6.700 5 9.500a5 5 0 0 1-10 0C7 10.700 8.500 8.500 12 4zM9 21h6','hs-link':'M10 14a4 4 0 0 0 5.700 0l3-3A4 4 0 0 0 13 5.300l-1 1M14 10a4 4 0 0 0-5.700 0l-3 3a4 4 0 0 0 5.700 5.700l1-1'});
EXTRA.find(e=>e[0]==='house')[3]=window.HUB?'Your lights and plugs.':'Lights, plugs and scenes. Works now with sample devices.';
BLOCKS.house=['House',2,2,1,1];

const SAMPLE_HOUSE=()=>[
{id:'l1',room:'Living room',name:'Floor lamp',icon:'hs-lamp',src:'Govee',kind:'light',can:['b','k','c'],on:1,b:70,k:2700,c:'',fav:1},
{id:'l2',room:'Living room',name:'TV light bars',icon:'hs-bars',src:'Govee',kind:'light',can:['b','k','c'],on:1,b:45,k:4000,c:'#0000ff',fav:1},
{id:'l3',room:'Living room',name:'Ceiling light',icon:'hs-bulb',src:'Wiz',kind:'light',can:['b','k'],on:0,b:80,k:4000,c:''},
{id:'l4',room:'Living room',name:'Fan',icon:'hs-fan',src:'Smart Life',kind:'plug',can:[],on:0},
{id:'k1',room:'Kitchen',name:'Counter strip',icon:'hs-strip',src:'Govee',kind:'light',can:['b','k','c'],on:1,b:100,k:5000,c:''},
{id:'k2',room:'Kitchen',name:'Table pendant',icon:'hs-pendant',src:'Wiz',kind:'light',can:['b'],on:1,b:55,k:2700,c:'',fav:1},
{id:'k3',room:'Kitchen',name:'Coffee maker',icon:'hs-coffee',src:'Smart Life',kind:'plug',can:[],on:0,fav:1},
{id:'b1',room:'Bedroom',name:'Bedside lamp',icon:'hs-lamp',src:'Govee',kind:'light',can:['b','k','c'],on:0,b:25,k:2200,c:'#ff8a5c'},
{id:'b2',room:'Bedroom',name:'Humidifier',icon:'hs-mist',src:'Govee',kind:'plug',can:[],on:1},
{id:'o1',room:'Outside',name:'Porch lights',icon:'hs-strip',src:'Govee',kind:'light',can:['b','k','c'],on:0,b:60,k:3000,c:'#ffb23e'},
{id:'o2',room:'Outside',name:'Garden lights',icon:'hs-plug',src:'Smart Life',kind:'plug',can:[],on:0,off:1}];
const houseSource={sample:true,
list(){if(!S.house)S.house=SAMPLE_HOUSE();return S.house},
set(id,change){Object.assign(this.list().find(d=>d.id===id),change);save()}};

const HS={room:'',open:null,ready:!window.HUB,down:false,makers:{},busy:''};

/* on the hub, the same two calls reach real devices */
const hsLive=!!window.HUB,HS_ICONS=['hs-bulb','hs-lamp','hs-pendant','hs-strip','hs-bars','hs-plug','hs-coffee','hs-fan','hs-mist'];
async function hsApi(path,method='GET',body){const c=new AbortController,t=setTimeout(()=>c.abort(),path.startsWith('/find')||path==='/key/smartlife'?180000:30000);try{const r=await fetch('/api/house'+path,{method,signal:c.signal,headers:method==='GET'?{}:{'X-Hub':'1','Content-Type':'application/json'},body:body&&JSON.stringify(body)}),j=await r.json().catch(()=>({}));if(!r.ok)throw Object.assign(Error(j.error||'The hub did not answer'),{told:!!j.error,code:j.code});return j}
catch(e){throw e.told?e:Object.assign(Error('The hub did not answer'),{told:true})}finally{clearTimeout(t)}}
if(hsLive){const mine=[],waiting=new Map;Object.assign(houseSource,{sample:false,list:()=>mine,
// Changes to one device go out in order, and only the newest waiting one is sent.
set(id,change){const d=mine.find(x=>x.id===id),was={...d};Object.assign(d,change);const q=waiting.get(id);if(q){Object.assign(q.next||={},change);return q.done}
const w={next:change};w.done=(async()=>{try{while(w.next){const c=w.next;w.next=null;Object.assign(d,await hsApi('/device/'+id,'POST',c),w.next||{})}d.off=0}catch(e){Object.assign(d,was);throw e}finally{waiting.delete(id)}})();waiting.set(id,w);return w.done},
async load(){let j;try{j=await hsApi('')}catch{HS.down=true;return hsSeen(false)}
const shape=()=>JSON.stringify([HS.ready,HS.down,HS.away,mine.map(d=>[d.id,d.name,d.room,d.fav,d.icon])]),before=shape();HS.makers=j.makers;HS.away=j.away;HS.down=false;HS.ready=true;
const old=new Map(mine.map(d=>[d.id,d]));mine.splice(0,mine.length,...j.devices.map(n=>{const d=old.get(n.id);n.icon=hsIcon(n);n.lost??=0;return!d?n:waiting.has(n.id)||hsDrag?.d===d?Object.assign(d,{name:n.name,room:n.room,fav:n.fav,lost:n.lost}):Object.assign(d,n)}));hsSeen(shape()!==before)}})}
const hsIcon=d=>/coffee|kettle/i.test(d.name)?'hs-coffee':/\bfan\b/i.test(d.name)?'hs-fan':/humidif|diffus/i.test(d.name)?'hs-mist':d.kind==='plug'?'hs-plug':/strip|under|cabinet|porch|garland/i.test(d.name)?'hs-strip':/pendant|ceiling|table/i.test(d.name)?'hs-pendant':/\bbars?\b/i.test(d.name)?'hs-bars':/lamp/i.test(d.name)?'hs-lamp':'hs-bulb';
// Redraw only when devices came, went or were renamed, and never under someone's finger.
function hsSeen(moved){if(hsDrag?.on)return;const y=[view.scrollTop,$('.hs-d')?.scrollTop];if(moved&&cur==='house'){render();view.scrollTop=y[0];if($('.hs-d'))$('.hs-d').scrollTop=y[1]||0}
else if(moved&&cur==='home'&&!H.edit&&$('.k-house .bi'))BODY.house($('.k-house .bi'));else hsPaint();if(!$('#sheet').hidden&&HS.open&&!$('#sheet').contains(document.activeElement))hsMark()}
const hsNow=()=>hsLive&&!document.hidden&&houseSource.load();
if(hsLive){let last=0;const showing=()=>cur==='house'||cur==='home'&&!!$('.k-house');setInterval(()=>{if(!document.hidden&&showing()&&Date.now()-last>(cur==='house'?4000:12000)){last=Date.now();hsNow()}},1000);addEventListener('load',hsNow);document.addEventListener('visibilitychange',()=>{last=0})}
const HS_SCENES={
Dinner:d=>d.room==='Kitchen'&&d.kind==='light'?{on:1,b:50,k:2700,c:''}:d.room==='Living room'&&d.kind==='light'?{on:1,b:30,k:2700,c:''}:null,
Movie:d=>d.kind!=='light'||d.room==='Bedroom'||d.room==='Outside'?null:d.id==='l2'?{on:1,b:25,c:'#7d00ff'}:{on:0},
Goodnight:d=>d.id==='b1'?{on:1,b:10,k:2200,c:''}:d.kind==='light'?{on:0}:null};
// Pure colors. Anything paler looks washed out on a real light.
const HS_COLORS=[['#ff0000','Red'],['#ff5a00','Orange'],['#ffb400','Yellow'],['#00ff00','Green'],['#00ffc8','Teal'],['#0000ff','Blue'],['#7d00ff','Violet'],['#ff0078','Pink']];
const HS_WHITES=[[2200,'Candle'],[2700,'Warm white'],[4000,'Neutral'],[6500,'Cool white']];

/* color */
const hsRgb=h=>[1,3,5].map(i=>parseInt(h.slice(i,i+2),16)),hsHex=a=>'#'+a.map(v=>Math.round(v).toString(16).padStart(2,'0')).join('');
const hsMix=(a,b,t)=>hsHex(hsRgb(a).map((v,i)=>v+(hsRgb(b)[i]-v)*t));
const hsWhite=k=>{const p=[[2200,'#ffb347'],[2700,'#ffc968'],[4000,'#ffe6b3'],[6500,'#d9e8ff']];if(k<=p[0][0])return p[0][1];for(let i=1;i<p.length;i++)if(k<=p[i][0])return hsMix(p[i-1][1],p[i][1],(k-p[i-1][0])/(p[i][0]-p[i-1][0]));return p[3][1]};
const hsLum=h=>{const[r,g,b]=hsRgb(h).map(v=>(v/=255)<=.04045?v/12.92:((v+.055)/1.055)**2.4);return .2126*r+.7152*g+.0722*b};
const hsColor=d=>d.c||hsWhite(d.k||2700);

/* tiles */
const hsGet=id=>houseSource.list().find(d=>d.id===id);
const hsState=d=>d.lost?'Not found yet':d.off?'Not responding':!d.on?'Off':d.can.includes('b')?d.b+'%':'On';
const hsTile=d=>`<div class="hs-t" data-dev="${esc(d.id)}"><button class="hs-m" role="switch" data-hs="toggle" data-id="${esc(d.id)}"><i class="hs-f"></i>${ic(ICON[d.icon]?d.icon:'hs-plug')}<span class="hs-n"><b>${esc(d.name)}</b><span class="hs-s"></span></span></button><button class="ib hs-o" data-hs="open" data-id="${esc(d.id)}" aria-label="${esc(d.name)} settings">${ic('right')}</button></div>`;
function hsPaint(){const all=houseSource.list();
$$('.hs-t').forEach(t=>{const d=hsGet(t.dataset.dev);if(!d)return;const m=$('.hs-m',t),lit=d.on&&!d.off&&d.kind==='light';t.classList.toggle('on',!!d.on&&!d.off);t.classList.toggle('lit',!!lit);t.classList.toggle('gone',!!d.off);
if(lit){const c=hsColor(d),dark=hsLum(c)>.2;t.style.setProperty('--c',c);t.style.setProperty('--r',hsMix(c,dark?'#ffffff':'#000000',dark?.62:.42));t.style.setProperty('--i',dark?'#111316':'#ffffff');$('.hs-f',t).style.width=(d.can.includes('b')?d.b:100)+'%'}
m.setAttribute('aria-checked',!!d.on&&!d.off);m.setAttribute('aria-label',`${d.name}, ${hsState(d)}`);m.disabled=!!d.off;$('.hs-s',t).textContent=hsState(d)});
$$('[data-hs-count]').forEach(e=>e.textContent=all.filter(d=>d.on&&!d.off&&hsIn(d,e.dataset.hsCount)).length||'');
$$('.hs-sum').forEach(e=>e.textContent=hsSum())}
const hsSum=()=>{const v=houseSource.list().filter(d=>d.on&&!d.off),l=v.filter(d=>d.kind==='light').length,p=v.length-l;return!houseSource.list().length?HS.down?'The hub is not answering':HS.ready?'Nothing connected yet':'':!v.length?'Everything is off':[l&&`${l} light${l>1?'s':''}`,p&&`${p} other${p>1?'s':''}`].filter(Boolean).join(' and ')+' on'};
const hsTold=(id,e)=>{hsPaint();if(HS.open===id)hsMark();e?.code==='key'?toast(e.message,'Connections',hsLinks):toast(e?.told?e.message:`${hsGet(id)?.name||'That device'} did not respond`)};
function hsSend(id,change){try{Promise.resolve(houseSource.set(id,change)).then(()=>hsPaint()).catch(e=>hsTold(id,e))}catch(e){hsTold(id,e)}hsPaint()}
const hsKeep=()=>houseSource.list().map(d=>[d.id,!hsLive?{on:d.on,b:d.b,c:d.c,k:d.k}:!d.on?{on:0}:{on:1,...(d.can.includes('b')?{b:d.b}:{}),...(d.c?{c:d.c}:d.can.includes('k')?{k:d.k}:{})}]);
function hsMany(pick,msg){let old=hsKeep();const hit=[];let n=0;houseSource.list().forEach(d=>{const c=!d.off&&pick(d);if(c){n++;hit.push(d.id);const v={...c};for(const f of['b','k','c'])if(f in v&&(!d.can.includes(f)||hsLive&&v[f]===''))delete v[f];hsSend(d.id,v)}});old=old.filter(x=>hit.includes(x[0]));if(n)toast(msg,'Undo',()=>old.forEach(([id,v])=>hsSend(id,v)))}

/* area */
const HS_ALL='Whole house',HS_FAV='*',hsTitle=r=>r===HS_FAV?'Favorites':r,hsIn=(d,r)=>r===HS_ALL||(r===HS_FAV?!!d.fav:d.room===r);
function houseV(el){if(hsLive&&!houseSource.list().length)return hsEmpty(el);const all=houseSource.list(),rooms=[...new Set(all.map(d=>d.room))];const none=!all.some(d=>d.fav);if(!HS.room)HS.room=none?HS_ALL:HS_FAV;if(HS.room!==HS_FAV&&!rooms.includes(HS.room))HS.room=HS_ALL;const favs=HS.room===HS_FAV;
const show=HS.room===HS_ALL?rooms:[HS.room];
el.innerHTML=`<div class="split hs"><div class="hs-r"><h1>House</h1><p class="hs-sum"></p>${[HS_FAV,HS_ALL,...rooms].map(r=>`<button class="l" data-hs="room" data-id="${esc(r)}" ${r===HS.room?'aria-current="true"':''}><span>${esc(hsTitle(r))}</span><span data-hs-count="${esc(r)}"></span></button>`).join('')}<span class="sp"></span>${hsLive?'<button class="l" data-hs="routines"><span>Routines</span>'+ic('right')+'</button>':''}<button class="l hs-c" data-hs="links"><span>${houseSource.sample?'Sample devices':'Connections'}<small class="hs-from">${houseSource.sample?'Nothing in your home is connected yet':hsFrom()}</small></span>${ic('hs-link')}</button></div>
<div class="hs-d"><header><h1>${esc(hsTitle(HS.room))}</h1><div class="row">${(favs&&none?[]:hsLive?HS.room===HS_ALL?[]:Object.keys(HS_MOODS):HS.room===HS_ALL?Object.keys(HS_SCENES):[]).map(s=>`<button class="btn q" data-hs="scene" data-id="${s}">${s}</button>`).join('')}${favs?'<button class="btn q" data-hs="pick">Choose devices</button>':''}${favs&&none?'':'<button class="btn" data-hs="alloff">Turn all lights off</button>'}</div></header>${HS.away?`<div class="hs-a"><p>${HS_AWAY}</p>${hsWifi()}</div>`:''}
${show.map(r=>`${HS.room===HS_ALL?`<h2>${esc(r)}</h2>`:''}<div class="hs-g">${all.filter(d=>hsIn(d,r)).map(hsTile).join('')}</div>`).join('')}
<p class="dim hs-h">${favs&&none?'Nothing here yet. Choose the devices you use most.':'Tap to turn on or off. Slide across a light to dim it.'}${hsLive&&all.some(d=>d.room==='New devices'||/^Wiz (light|plug) \d+$/.test(d.name))?' Tap the arrow to name a device and choose its room.':''}</p></div></div>`;hsPaint()}
const HS_AWAY='The tablet is on a different Wi-Fi from your lights and plugs, so they can’t respond. Put it back on the Wi-Fi they use.';
const hsAt='<button class="btn q" data-hs="at">Enter an address</button>';
const hsWifi=()=>window.TabletScreen?.openWifi?'<button class="btn q" data-hs="wifi">Change Wi-Fi</button>':'';
const hsFrom=()=>HS.down?'The hub is not answering':Object.entries(HS.makers).filter(([,m])=>m.devices).map(([n,m])=>`${m.devices} ${n}`).join(', ')||'Where your devices come from';
function hsEmpty(el){el.innerHTML=`<div class="hs-e"><h1>House</h1>${HS.down?'<p>The hub is not answering. This keeps trying.</p>':!HS.ready?`<p>${wt('Looking for your devices')}</p><div class="hs-g hs-k">${skel(6)}</div>`:`<p>${HS.busy?wt('Looking on your Wi-Fi. This can take 20 seconds'):HS.miss?esc(HS.miss):'Connect your lights and plugs to control them here.'}</p><div class="row"><button class="btn" data-hs="find" data-id="wiz" ${HS.busy?'disabled':''}>Find Wiz devices</button><button class="btn q" data-hs="links">Other connections</button>${hsAt}${hsWifi()}</div>`}</div>`}

/* home screen block */
BODY.house=el=>{const w=el.clientWidth,h=el.clientHeight,small=w<300||h<190,fit=small?0:Math.max(1,Math.floor(w/185))*Math.max(1,Math.floor((h-50)/96)),all=houseSource.list(),v=[...all.filter(d=>d.fav),...all.filter(d=>!d.fav&&!d.off)].slice(0,fit);
el.innerHTML=small?`<button class="h-note hs-b" data-go="house"><h2>House</h2><span class="hs-sum"></span></button>`:`<div class="hs-k"><button class="link" data-hs="area"><h2>House</h2><span class="hs-sum"></span></button><div class="hs-g" style="--n:${Math.max(1,Math.floor(w/185))}">${v.map(hsTile).join('')}</div></div>`;
if(small)$('button',el).dataset.hs='area',delete $('button',el).dataset.go;hsPaint()};

/* one device */
function hsSheet(id){const d=hsGet(id);if(!d)return;HS.open=id;const f=k=>d.can.includes(k);
sheet(`${hd(d.name)}<p class="dim">${esc(d.room)}. ${esc(d.src)}${houseSource.sample?', sample device':''}.</p>${hsLive?`<button class="btn q" style="margin-top:14px" data-hs="edit">Name and room</button>`:''}
${d.lost?`<p style="margin-top:18px">This device hasn’t been found on your Wi-Fi yet. Check that it has power.</p><button class="btn" style="margin-top:14px" data-hs="at" data-id="${esc(id)}">Enter its address</button>`:d.off?`<p style="margin-top:18px">This device isn’t responding. It may be unplugged or off the Wi-Fi.</p>`:`<div class="seg hs-w">${[[1,'On'],[0,'Off']].map(([v,l])=>`<button class="btn" data-hs="power" data-id="${v}">${l}</button>`).join('')}</div>`}
${f('b')?`<label for="hs-b">Brightness <b id="hs-bv"></b></label><input id="hs-b" class="hs-range" type="range" min="1" max="100">`:''}
${f('k')?`<h3>White</h3><div class="hs-sw">${HS_WHITES.filter(([k])=>k>=2700||!(d.warmest>2400)).map(([k,n])=>`<button data-hs="white" data-id="${k}" style="--c:${hsWhite(k)}"><i></i>${n}</button>`).join('')}</div>`:''}
${f('c')?`<h3>Color</h3><div class="hs-sw">${HS_COLORS.map(([c,n])=>`<button data-hs="color" data-id="${c}" style="--c:${c}"><i></i>${n}</button>`).join('')}</div>`:''}
<button class="btn q" style="margin-top:28px" data-hs="fav"></button>`);
const r=$('#hs-b');if(r){r.oninput=()=>{r.style.setProperty('--v',r.value+'%');$('#hs-bv').textContent=r.value+'%'};r.onchange=()=>{hsSend(id,{on:1,b:+r.value});hsMark()}}hsMark()}
function hsMark(){const d=hsGet(HS.open);if(!d)return;$$('[data-hs=power]').forEach(b=>{const on=!!+b.dataset.id===!!d.on;b.classList.toggle('on',on);b.setAttribute('aria-pressed',on)});
$$('[data-hs=white]').forEach(b=>b.setAttribute('aria-pressed',!d.c&&Math.min(Math.max(+b.dataset.id,d.warmest||0),d.coolest||1e4)===d.k));$$('[data-hs=color]').forEach(b=>b.setAttribute('aria-pressed',b.dataset.id===d.c));
const r=$('#hs-b');if(r){r.value=d.b;r.style.setProperty('--v',d.b+'%');r.style.setProperty('--c',hsColor(d));$('#hs-bv').textContent=d.b+'%'}
const v=$('[data-hs=fav]');if(v)v.textContent=d.fav?'Remove from Favorites':'Add to Favorites'}
function hsPick(){const all=houseSource.list();sheet(`${hd('Favorites')}<p class="dim">These also come first on the home screen.</p>${[...new Set(all.map(d=>d.room))].map(r=>`<h3>${esc(r)}</h3>${all.filter(d=>d.room===r).map(d=>`<button class="hs-v" data-hs="fav" data-id="${esc(d.id)}" aria-pressed="${!!d.fav}">${ic(d.icon)}<span>${esc(d.name)}</span>${ic('heart')}</button>`).join('')}`).join('')}`)}
function hsEdit(){const d=hsGet(HS.open);if(!d)return;const rooms=[...new Set(houseSource.list().map(x=>x.room))].filter(r=>r!=='New devices');
sheet(`${hd('Name and room')}<p class="dim">Not sure which one this is? Make it blink.</p><button class="btn q" style="margin-top:12px" data-hs="flash" ${d.off?'disabled':''}>Blink it</button><form id="hsf"><label for="hs-nm">Name</label><input id="hs-nm" value="${esc(d.name)}" maxlength="40" required autocomplete="off"><label for="hs-rm">Room</label><input id="hs-rm" value="${esc(d.room==='New devices'?'':d.room)}" maxlength="40" required autocomplete="off" placeholder="Living room">${rooms.length?`<div class="row" style="margin-top:10px">${rooms.map(r=>`<button type="button" class="btn q" data-hs="useroom" data-id="${esc(r)}">${esc(r)}</button>`).join('')}</div>`:''}<div class="row" style="margin-top:24px"><button class="btn">Save</button><button type="button" class="btn q" data-hs="forget">Remove</button></div></form>`)}
document.addEventListener('submit',async e=>{const f=e.target.id;if(f!=='hsf'&&f!=='hskf'&&f!=='hsaf'&&f!=='hstf')return;e.preventDefault();const b=e.target.querySelector('button:not([type])'),say=t=>{const p=$('#hs-say');if(p)p.textContent=t};b.disabled=true;
try{if(f==='hsf'){await hsApi('/device/'+HS.open,'PUT',{name:$('#hs-nm').value,room:$('#hs-rm').value});closeSheet();await houseSource.load()}
else if(f==='hstf'){$('#hs-say').innerHTML=wt('Asking Tuya, then looking for your devices. This can take two minutes');const r=await hsApi('/key/smartlife','PUT',{id:$('#hs-id').value,secret:$('#hs-sec').value});HS.left=[r.behindHub&&`${r.behindHub} behind a Smart Life hub can’t be added yet.`,r.leftOut&&`${r.leftOut} left out, such as locks, heaters and sensors.`].filter(Boolean).join(' ');await houseSource.load();hsLinks();toast(`${r.devices||'No'} Smart Life device${r.devices===1?'':'s'} added`)}
else if(f==='hsaf'&&e.target.dataset.id){const id=e.target.dataset.id;$('#hs-say').innerHTML=wt('Asking that device');await hsApi(`/device/${id}/at`,'POST',{at:$('#hs-at').value});await houseSource.load();hsSheet(id);toast('Found it')}
else if(f==='hsaf'){$('#hs-say').innerHTML=wt('Asking that device');const{new:n}=await hsApi('/find/wiz','POST',{at:$('#hs-at').value});await houseSource.load();if(n)$('#hs-at').value='';b.disabled=false;say(n?'Added. You can enter another one.':'That device is already here.')}
else{const i=$('#hs-key'),m=i.dataset.maker;$('#hs-say').innerHTML=wt('Checking the key');await hsApi('/key/'+m,'PUT',{key:i.value});i.value='';await houseSource.load();hsLinks();toast(m==='govee'?`${HS.makers.Govee?.devices||'No'} Govee device${HS.makers.Govee?.devices===1?'':'s'} connected`:'Wiz key saved')}}
catch(x){b.disabled=false;f!=='hsf'?say(x.message):toast(x.message)}});
function hsTuya(){sheet(`${hd('Connect Smart Life')}<p>In your project on Tuya’s developer site, open Overview and copy these two values. They are used once to fetch your devices, and not kept.</p><form id="hstf"><label for="hs-id">Access ID</label><input id="hs-id" required autocomplete="off" autocapitalize="off" spellcheck="false"><label for="hs-sec">Access Secret</label><input id="hs-sec" required autocomplete="off" autocapitalize="off" spellcheck="false"><p class="dim" style="margin-top:10px">It’s easier to paste them on a computer that you’ve connected to this app.</p><p id="hs-say" role="status" style="margin-top:10px"></p><button class="btn" style="margin-top:14px">Connect</button></form>`);$('#hs-id').focus()}
function hsAddr(id){const d=id&&hsGet(id);sheet(`${hd(d?d.name:'Add a Wiz device')}<p>Your router’s app lists each device with its IP address.</p><form id="hsaf" data-id="${d?esc(id):''}"><label for="hs-at">IP address</label><input id="hs-at" required inputmode="decimal" autocomplete="off" placeholder="192.168.1.20"><p id="hs-say" role="status" style="margin-top:10px"></p><button class="btn" style="margin-top:14px">Add</button></form>`);$('#hs-at').focus()}
function hsKey(m){sheet(`${hd(m==='govee'?'Govee key':'Wiz key')}<p>${m==='govee'?'In the Govee app, open Settings and choose Apply for API Key. Govee sends it to you by email.':'Only needed when lights show here but can’t be changed, and you would rather keep “Allow all controls” off. It is in the file that the Wiz app exports for local integration, named udp_signing_key.'}</p><form id="hskf"><label for="hs-key">Key</label><input id="hs-key" data-maker="${m}" required autocomplete="off" autocapitalize="off" spellcheck="false"><p class="dim" style="margin-top:10px">It is locked on the tablet and ${m==='govee'?'sent only to Govee':'never leaves your home'}.</p><p id="hs-say" role="status" style="margin-top:10px"></p><button class="btn" style="margin-top:14px">Connect</button></form>`);$('#hs-key').focus()}
function hsLinksLive(){const m=HS.makers,W=m.Wiz||{},G=m.Govee||{},L=m['Smart Life']||{},row=(n,s,p,b)=>`<div class="hs-l"><div><b>${n}</b><span>${s}</span></div><p>${p}</p>${b?`<div class="row" style="margin-top:12px">${b}</div>`:''}</div>`,n=x=>x.devices?`${x.devices} device${x.devices>1?'s':''}`:'Not connected',b=(a,id,t,q=1)=>`<button class="btn ${q?'q':''}" data-hs="${a}" data-id="${id}" ${HS.busy?'disabled':''}>${t}</button>`;
sheet(`${hd('Connections')}${HS.away?`<p>${HS_AWAY}</p>`:''}${row('Wiz',n(W),(HS.busy==='wiz'&&!W.problem?wt('Looking on your Wi-Fi. This can take 20 seconds'):esc(W.problem||(!W.devices&&HS.miss?HS.miss:'Found over your home Wi-Fi, without an account. In the Wiz app, “Allow local” has to be on under Security, and “Allow all controls” for newer lights.'))),b('find','wiz',W.devices?'Look for more':'Find devices',W.devices)+(W.key?b('dropkey','wiz','Remove key'):b('key','wiz','Add a key'))+hsAt+hsWifi())}
${row('Govee',n(G),esc(G.problem||(G.key?'Works through Govee’s own service, so it needs the internet.':'Needs an API key from the Govee app.')),G.key?b('find','govee','Look for more')+b('key','govee','Change key')+b('dropkey','govee','Disconnect'):b('key','govee','Add the key',0))}
${row('Smart Life',n(L),HS.busy==='smartlife'?wt('Looking on your Wi-Fi. This can take two minutes'):esc(L.problem||(!L.key?'Works over your home Wi-Fi. A free Tuya developer project is needed once, to get a key for each device.':(L.lost?`${L.lost} not found on your Wi-Fi yet. Open one in House to enter its address. `:'Works over your home Wi-Fi. ')+(HS.left||''))),L.key?b('find','smartlife','Look again')+b('key','smartlife','Update from Tuya')+b('dropkey','smartlife','Disconnect'):b('key','smartlife','Connect',0))}
${row('Alexa','','This app can’t reach the devices in your Alexa account. Alexa’s own controls cover anything that isn’t connected here.','<a class="btn q" style="text-decoration:none" href="https://www.alexa.com/" target="_blank" rel="noopener">Open Alexa</a>')}`)}
function hsLinks(){if(hsLive)return hsLinksLive();sheet(`${hd('Connections')}<p>These are sample devices. Tapping them changes nothing in your home.</p>
${[['Govee','Connects directly from this tablet. The best one to start with.','Needs an API key, which you request in the Govee app under Settings.'],
['Wiz','Connects over your home Wi-Fi, without a key or an account.','Local control has to be allowed in the Wiz app, under Security. It is on by default.'],
['Smart Life','Connects over your home Wi-Fi, using a key for each device.','Needs a free Tuya developer project to collect the keys, and again when you add or reset a device.'],
['Home Assistant','Once you have a home server, this can take over all three and add other brands.','Needs an access token that you create in it and can delete at any time.'],
['Alexa','I found no supported way for this app to see or control the devices in your Alexa account.','Use Alexa’s own controls for anything that isn’t connected here.','https://www.alexa.com/']].map(([n,a,b,u])=>`<div class="hs-l"><div><b>${n}</b><span>Not connected</span></div><p>${a}</p><p class="dim">${b}</p>${u?`<a class="btn q" style="margin-top:12px;text-decoration:none" href="${u}" target="_blank" rel="noopener">Open Alexa</a>`:''}</div>`).join('')}`)}

// For real homes, moods apply to the room on show.
const HS_MOODS={Bright:{on:1,b:100,k:4000},Relaxed:{on:1,b:30,k:2700}};
let hsSure=0;
const HS_ACT={
wifi(){TabletScreen.openWifi()},routines:()=>pageOpen('/routines'),
edit:hsEdit,at:hsAddr,key:m=>m==='smartlife'?hsTuya():hsKey(m),useroom(r){$('#hs-rm').value=r},
async find(m){if(HS.busy)return;HS.busy=m;const inSheet=!$('#sheet').hidden;inSheet?hsLinks():cur==='house'&&!houseSource.list().length&&render();let t;try{const{new:n,covered:v,lost:l}=await hsApi('/find/'+m,'POST',{});await houseSource.load();HS.miss='';t=l!==undefined?l?`${l} still not found`:'All Smart Life devices found':n?`Found ${n} new device${n>1?'s':''}`:houseSource.list().some(d=>d.src.toLowerCase()===m)?'No new devices found':m==='wiz'?(HS.miss=`No Wiz devices answered${v?` on this Wi-Fi (${v})`:''}. Check that “Allow local” is on in the Wiz app, and that the tablet is on the same Wi-Fi as the lights, not a guest network.`,'No Wiz devices found'):'No devices found'}catch(e){t=e.message}
HS.busy='';if(!$('#sheet').hidden&&inSheet)hsLinks();else if(cur==='house')render();toast(t)},
async flash(x,b){b.disabled=true;try{await hsApi(`/device/${HS.open}/flash`,'POST',{})}catch(e){toast(e.message)}b.disabled=false},
async forget(x,b){if(Date.now()-hsSure>4000){hsSure=Date.now();b.textContent='Tap again to remove';return}hsSure=0;try{await hsApi('/device/'+HS.open,'DELETE');closeSheet();await houseSource.load()}catch(e){toast(e.message)}},
async dropkey(m,b){if(Date.now()-hsSure>4000){hsSure=Date.now();b.textContent='Tap again to remove';return}hsSure=0;try{await hsApi('/key/'+m,'DELETE');await houseSource.load();hsLinks()}catch(e){toast(e.message)}},
room(id){HS.room=id;render();view.scrollTop=0},area(){ACT.open('house')},open:hsSheet,links:hsLinks,
toggle(id){const d=hsGet(id);if(!d.off)hsSend(id,{on:d.on?0:1})},
power(v){hsSend(HS.open,{on:+v});hsMark()},white(k){hsSend(HS.open,hsLive?{on:1,k:+k}:{on:1,k:+k,c:''});hsMark()},color(c){hsSend(HS.open,{on:1,c});hsMark()},
fav(id,b){const pick=b.classList.contains('hs-v'),d=hsGet(pick?id:HS.open);if(!d)return;d.fav=d.fav?0:1;hsLive?hsApi('/device/'+d.id,'PUT',{fav:d.fav}).catch(e=>toast(e.message)):save();pick?b.setAttribute('aria-pressed',!!d.fav):hsMark();if(cur==='home'||cur==='house')render()},pick:hsPick,
scene(n){hsLive?hsMany(d=>d.kind==='light'&&hsIn(d,HS.room)?HS_MOODS[n]:null,HS.room===HS_FAV?`Favorites are ${n.toLowerCase()}`:`${HS.room} is ${n.toLowerCase()}`):hsMany(HS_SCENES[n],`${n} is on`)},
alloff(){const r=HS.room;hsMany(d=>d.on&&d.kind==='light'&&hsIn(d,r)?{on:0}:null,r===HS_ALL?'All lights are off':r===HS_FAV?'Favorite lights are off':`${r} lights are off`)}};
let hsDrag=null,hsSkip=0;
document.addEventListener('click',e=>{const b=e.target.closest?.('[data-hs]');if(!b||b.disabled||Date.now()-hsSkip<350&&b.dataset.hs==='toggle')return;HS_ACT[b.dataset.hs]?.(b.dataset.id,b)});
// Sliding across a light dims it. The change is sent once, on release, to stay inside makers' rate limits.
document.addEventListener('pointerdown',e=>{const m=e.target.closest?.('.hs-m');if(!m||e.button||m.disabled)return;const d=hsGet(m.dataset.id);if(d?.can.includes('b'))hsDrag={m,d,p:e.pointerId,x:e.clientX,y:e.clientY,b0:d.on?d.b:0,old:[d.on,d.b]}});
document.addEventListener('pointermove',e=>{const g=hsDrag;if(!g||e.pointerId!==g.p)return;const dx=e.clientX-g.x;if(!g.on){if(Math.abs(dx)<9||Math.abs(dx)<Math.abs(e.clientY-g.y))return;g.on=true;g.m.setPointerCapture?.(g.p)}
g.b=Math.max(1,Math.min(100,Math.round(g.b0+dx/g.m.clientWidth*100)));g.d.on=1;g.d.b=g.b;hsPaint()});
const hsEnd=e=>{const g=hsDrag;if(!g||e.pointerId!==g.p)return;hsDrag=null;if(!g.on)return;hsSkip=Date.now();[g.d.on,g.d.b]=g.old;e.type==='pointerup'?hsSend(g.d.id,{on:1,b:g.b}):hsPaint()};
document.addEventListener('pointerup',hsEnd);document.addEventListener('pointercancel',hsEnd);
document.addEventListener('keydown',e=>{const m=e.target.closest?.('.hs-m'),s={ArrowRight:10,ArrowLeft:-10}[e.key];if(!m||!s)return;const d=hsGet(m.dataset.id);if(!d.can.includes('b'))return;e.preventDefault();hsSend(d.id,{on:1,b:Math.max(1,Math.min(100,(d.on?d.b:0)+s))})});
