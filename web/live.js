// Live weather for the whole app. One forecast is fetched, saved on this tablet and shared by the home block, the summary, event weather, the screensaver and the weather page.
// Order of trust: a live reply, then the last saved reply, then nothing. Made-up sample weather appears only where no live reply has ever arrived, such as the hosted preview. The tablet copy never shows it.
const WL={k:'',c:null,busy:0,tried:0,off:false,sample:false,cut:'',f:null};
const wlStore=(k,v)=>{try{if(v===undefined)return JSON.parse(localStorage.getItem('wx-'+k));localStorage.setItem('wx-'+k,JSON.stringify(v))}catch{return null}};
const wlKey=p=>p.latitude+','+p.longitude;
async function wlGet(u){const c=new AbortController,t=setTimeout(()=>c.abort(),12000);try{const r=await fetch(u,{signal:c.signal});if(!r.ok)throw Error(r.status);return await r.json()}finally{clearTimeout(t)}}
// Ten days arrive and seven are shown, starting today at the place, so a saved copy lasts three days.
function wlWeek(f){if(!f?.daily)return null;const d=new Date(Date.now()+f.utc_offset_seconds*1e3).toISOString().slice(0,10),i=f.daily.time.indexOf(d),cut=(o,a,b)=>Object.fromEntries(Object.entries(o).map(([k,v])=>[k,v.slice(a,b)]));return i<0||f.daily.time.length<i+7||f.hourly.time.length<(i+7)*24?null:{...f,hourly:cut(f.hourly,i*24,(i+7)*24),daily:cut(f.daily,i,i+7)}}
const wlAlerts=a=>(a||[]).filter(x=>{const e=Date.parse(x.properties.ends||x.properties.expires);return!e||e>Date.now()});
const wlSlim=a=>(a||[]).filter(x=>x.properties?.status==='Actual').map(({properties:q})=>({properties:Object.fromEntries(['event','severity','certainty','onset','ends','expires','senderName','areaDesc','description','instruction'].map(k=>[k,q[k]]))}));
// Notice a new place, and start on its forecast.
function wlSync(){const p=wxPlace(),k=wlKey(p);if(k===WL.k)return p;WL.k=k;WL.c=wlStore('fc-'+k);WL.off=WL.sample=false;WL.cut='';WL.tried=0;setTimeout(()=>wlLoad(),0);return p}
// The forecast in use now, or null when there is none to trust.
function fc(){const p=wlSync(),h=WL.k+key(new Date())+new Date().getHours()+(WL.sample?'s':WL.c?.at||'');if(WL.cut!==h){WL.cut=h;WL.f=WL.sample?WX.sample(p):wlWeek(WL.c?.f)}return WL.f}
// What the home block needs.
function wlData(){const f=fc();return!f?null:WL.sample?{f,a:WX.sampleAir(wxPlace(),f),w:WX.sampleAlerts(wxPlace(),f),at:Date.now()}:{f,a:WL.c.q,w:wlAlerts(WL.c.a),at:WL.c.at,live:1}}
async function wlLoad(){const p=wlSync(),k=WL.k;if(WL.busy===k)return;WL.busy=k;WL.tried=Date.now();const here=()=>k===WL.k,air=async()=>{const q=await wlGet(WX.airURL(p));return q.hourly?q:null};
try{const f=await wlGet(WX.forecastURL(p));if(!wlWeek(f))throw Error('short reply');const o=wlStore('fc-'+k)||(here()?WL.c:null),c={f,q:o?.q,a:o?.a||[],ae:p.cc==='US',at:Date.now()};
const[q,a]=await Promise.all([air().catch(()=>null),p.cc==='US'?wlGet(`https://api.weather.gov/alerts/active?point=${p.latitude},${p.longitude}`).then(j=>wlSlim(j.features)).catch(()=>null):[]]);if(q)c.q=q;if(a){c.a=a;c.ae=false}
wlKeep(k,c);if(here()){WL.c=c;WL.off=WL.sample=false;WL.bad=0}}
catch{if(here()){WL.off=true;WL.bad=(WL.bad||0)+1;WL.sample=!wlWeek(WL.c?.f)&&!wlStore('ever')&&!WL.ever&&!$('#wxdoc')}}
if(WL.busy===k)WL.busy=0;if(here()){WL.cut='';wlPaint()}}
// Keep the six most recent places.
function wlKeep(k,c){WL.ever=1;try{const ks=Object.keys(localStorage).filter(x=>x.startsWith('wx-fc-')&&x!=='wx-fc-'+k);if(ks.length>5)ks.map(x=>[JSON.parse(localStorage.getItem(x)).at||0,x]).sort((a,b)=>a[0]-b[0]).slice(0,ks.length-5).forEach(x=>localStorage.removeItem(x[1]))}catch{}wlStore('fc-'+k,c);wlStore('ever',1)}
const wlBlock=()=>({mode:'given',data:wlData(),units:S.unit,theme:isDark()?'dark':'light',place:wxPlace(),note:S.place?'':'Example place'});
// Put a new forecast on screen without redrawing what someone may be using.
function wlPaint(){wxHome?.update(wlBlock());if(cur==='home'&&!H.edit){$('.brf')?.remove();$('.hcal')?.insertAdjacentHTML('afterend',briefRow())}
$$('.ev[data-id]',view).forEach(x=>{const e=S.events.find(v=>v.id===x.dataset.id);if(!e||x.classList.contains('drag'))return;$('.ew',x)?.remove();$('b',x).insertAdjacentHTML('afterend',evWx(e))});$$('.wk',view).forEach(evFit);
evLine();svText();if(cur==='settings'&&$('#wls'))$('#wls').textContent=wlSay()}
const wlAge=()=>{const m=Math.round((Date.now()-WL.c.at)/6e4);return m<2?'just now':m<60?`${m} min ago`:m<2880?`${Math.round(m/60)} hour${Math.round(m/60)===1?'':'s'} ago`:`${Math.round(m/1440)} days ago`};
const wlSay=()=>WL.sample?'Sample weather. This page cannot reach the live forecast.':WL.busy?'Checking…':!fc()?'No forecast right now. It will keep trying.':WL.off?`Offline. Saved ${wlAge()}.`:`Live. Updated ${wlAge()}.`;
// After a failure, wait 1, 2, 4, 8, then 15 minutes.
const wlDue=()=>{if(!document.hidden&&Date.now()-WL.tried>(WL.off&&!WL.sample||!fc()?Math.min(9e5,3e4*2**(WL.bad||1)):9e5))wlLoad()};
addEventListener('load',()=>wlSync());setInterval(()=>{wlSync();wlDue()},5000);document.addEventListener('visibilitychange',wlDue);addEventListener('online',()=>{WL.tried=0;wlDue()});
ACT.wlnow=()=>{const p=wlLoad();sAgain();p.then(()=>{sAgain();toast(WL.sample||WL.off?'The live forecast cannot be reached':'Forecast updated')})};

/* your place: search for a town, or ask the tablet where it is */
{const list=ACT.skplace;ACT.skplace=()=>{list();$('#sheet .hd h2').textContent='Your place';$('#skf').insertAdjacentHTML('beforebegin',`<form id="plf"><label for="pl-q">Town or ZIP code</label><div class="plr"><input id="pl-q" autocomplete="off" enterkeyhint="search"><button class="ib on" aria-label="Search">${ic('right')}</button></div></form><div id="pls" role="status"></div><button class="btn q" data-act="plhere" style="margin:14px 0 6px">Use this tablet’s location</button><h2 style="margin-top:22px!important">Or pick a city</h2>`);$('#pl-q').focus()}}
let plV=[];const plSay=t=>{const e=$('#pls');if(e)e.innerHTML=`<p class="dim" style="padding-top:12px">${esc(t)}</p>`};
const plWait=t=>{const e=$('#pls');if(e)e.innerHTML=`<p style="padding-top:12px">${wt(t)}</p>`};
function plSet(p){S.place=p;K.t=null;K.free=false;K.sel=null;save();closeSheet();wlSync();render();toast(`Place set to ${p.n}`)}
document.addEventListener('submit',async e=>{if(e.target.id!=='plf')return;const q=$('#pl-q').value.trim();if(q.length<2)return;plWait('Searching');try{const j=await wlGet('https://geocoding-api.open-meteo.com/v1/search?count=6&language=en&name='+encodeURIComponent(q));plV=(j.results||[]).map(r=>({n:[r.name,r.country_code==='US'?r.admin1:r.country].filter(Boolean).join(', '),la:+r.latitude.toFixed(3),lo:+r.longitude.toFixed(3),tz:r.timezone,cc:r.country_code}));if(!plV.length)return plSay('No place found with that name.');if($('#pls'))$('#pls').innerHTML=plV.map((p,i)=>`<button class="plb" data-act="plpick" data-id="${i}">${esc(p.n)}${ic('right')}</button>`).join('')}catch{plSay('Search cannot be reached from here. Pick a city below.')}});
Object.assign(ACT,{plpick:i=>plSet(plV[i]),plhere(){if(!navigator.geolocation)return plSay('This tablet does not share its location. Search for your town instead.');plWait('Finding you');navigator.geolocation.getCurrentPosition(async g=>{
// Two decimals is about a kilometre, which is all a forecast needs.
const la=+g.coords.latitude.toFixed(2),lo=+g.coords.longitude.toFixed(2),tz=Intl.DateTimeFormat().resolvedOptions().timeZone;let n='Home',cc='',z=tz;try{const j=(await wlGet(`https://api.weather.gov/points/${la},${lo}`)).properties,c=j.relativeLocation.properties;n=`${c.city}, ${c.state}`;z=j.timeZone||tz;cc='US'}catch{}if($('#plf'))plSet({n,la,lo,tz:z,cc})},()=>plSay('The location was not shared. Search for your town instead.'),{timeout:15000,maximumAge:6e5})}});
