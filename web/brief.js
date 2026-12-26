// Plain-language weather for the app: the morning and evening summary, and the weather on calendar events.
// Every forecast here comes from fc() in live.js.
const fcAt=(k,h)=>fc().hourly.time.indexOf(`${k}T${pad(h)}:00`);
const wxKind=(c,d)=>c>=95?'storm':c>=71&&c<=77||c===85||c===86?'snow':c>=51?'rain':c<=1?(d?'sun':'moon'):'cloud';
const KWORD={storm:'thunderstorms',snow:'snow',rain:'rain',sun:'sunny',moon:'clear',cloud:'cloudy'};
ICON.storm='M7.500 14a4 4 0 0 1-.3-8 5.400 5.400 0 0 1 10.300 1 3.500 3.500 0 0 1-.4 7M13 11l-3 4.500h4L11 20.500';
// Hours from a to b (in hours) on one day: the range, the wettest hour and what falls.
function span24(k,a,b){const H=fc()?.hourly,v=[];if(!H)return null;for(let h=Math.max(0,a);h<=Math.min(23,b);h++){const i=fcAt(k,h);if(i>=0&&H.temperature_2m[i]!=null)v.push({h,t:H.temperature_2m[i],f:H.apparent_temperature[i],p:H.precipitation_probability[i],mm:H.precipitation[i],w:H.wind_gusts_10m[i],k:wxKind(H.weather_code[i],H.is_day[i])})}
if(!v.length)return null;const wet=v.filter(x=>x.mm>=.2&&x.p>=40),lo=Math.min(...v.map(x=>x.f)),w=wet.length?wet.reduce((m,x)=>x.mm>m.mm?x:m):null;
return{v,wet,lo,hi:Math.max(...v.map(x=>x.t)),low:Math.min(...v.map(x=>x.t)),gust:Math.max(...v.map(x=>x.w)),kind:w?w.k==='storm'||wet.some(x=>x.k==='storm')?'storm':w.k==='snow'?'snow':'rain':null}}

/* events */
const OUT=/\b(soccer|football|baseball|softball|lacrosse|rugby|cricket|golf|tennis|pickleball|swim meet|track|hik(e|ing)|walk|run|running|jog|rac(e|ing)|marathon|bikes?|cycl(e|ing)|ride|ski(ing)?|sled|skat(e|ing)|surf|sail|boat|kayak|fish(ing)?|camp(ing)?|picnic|barbecue|bbq|cookout|beach|lake|park|zoo|farm|market|fair|festival|parade|garden(ing)?|yard|lawn|playground|reservoir|trail|outdoors?|outside|dog)\b/i,INSIDE=/\blunch run\b|\brun[- ]through\b/i;
const outside=e=>e.out!=null?!!e.out:OUT.test(e.t+' '+(e.p||''))&&!INSIDE.test(e.t);
const outdoors=e=>e.out!=null?!!e.out:S.evwx==='all'?true:S.evwx==='off'?false:outside(e);
// The weather an event will meet: its temperature at the start and the worst of what falls while it lasts.
function evFc(e){const s=span24(e.day,Math.floor(e.s/60),Math.floor(Math.max(e.s,e.e-1)/60));return s&&{t:s.v[0].t,kind:s.kind||s.v[0].k,p:Math.max(...s.v.map(x=>x.p))}}
const past=e=>e.day<key(new Date())||e.day===key(new Date())&&e.e<minNow();
function evWx(e){if(past(e)||!outdoors(e))return'';const f=evFc(e);return f?`<span class="ew" role="img" aria-label="${T(f.t)}, ${KWORD[f.kind]}">${ic(f.kind)}${T(f.t)}</span>`:''}
const evWords=e=>{const f=evFc(e);return f?`${T(f.t)} and ${KWORD[f.kind]}`:''};
// A line inside the event panel that follows the date and time being typed.
function evLine(){const f=$('#evf');if(!f||U.ev?.all)return;let p=$('#ev-wx');if(!p){p=document.createElement('p');p.id='ev-wx';$('#ev-p').before(p);p.after(...[f.querySelector('label[for=ev-p]')]);f.addEventListener('input',evLine)}
const d=$('#ev-d').value,s=$('#ev-s').value;if(!d||!s){p.hidden=true;return}const a=mh(s),b=$('#ev-e').value?mh($('#ev-e').value):a+60,q=evFc({day:d,s:a,e:Math.max(b,a+30)});p.hidden=!q;if(q)p.innerHTML=`${ic(q.kind)}<span><b>${T(q.t)}, ${KWORD[q.kind]}</b> ${q.p}% chance of ${q.kind==='snow'?'snow':'rain'}</span>`}

/* summary */
const hourly=v=>{const g=[];v.forEach(x=>{const l=g[g.length-1];if(l&&x.h===l[1]+1)l[1]=x.h;else g.push([x.h,x.h])});return g};
const FALL={rain:'Rain',snow:'Snow',storm:'Thunderstorms'};
const wear=c=>c<-5?'Heavy coat, hat and gloves':c<3?'Warm coat and gloves':c<10?'Coat':c<16?'Jacket':c<21?'Light layer':c<28?'Short sleeves':'Light clothes and water';
const evs=(k,from=0)=>S.events.filter(e=>e.day===k&&(e.all||e.s>=from)).sort((a,b)=>a.s-b.s);
// "Rain 3 PM to 6 PM", or null on a dry day.
function fallLine(s){if(!s?.wet.length)return null;const g=hourly(s.wet).sort((a,b)=>b[1]-b[0]-(a[1]-a[0]))[0];return{s:g[0]*60,e:(g[1]+1)*60,t:`${FALL[s.kind]} ${clock(g[0]*60)} to ${clock((g[1]+1)*60%1440)}`}}
// Which summary is due now: 'am', 'pm' or none.
function briefWhen(){const n=minNow(),b=S.brief||{};if(b.am!==false&&n>=240&&n<(b.till??720))return'am';if(b.pm!==false&&n>=(b.from??1020))return'pm';return''}
function brief(w=briefWhen()||(minNow()<840?'am':'pm')){const am=w==='am',k=key(day(am?0:1)),h=new Date().getHours(),s=span24(k,am?Math.min(h,20):7,21),out=span24(k,am?Math.min(h,20):7,am?Math.min(h,20)+4:11);if(!s)return null;
const f=fallLine(s),l=evs(k,am?minNow():0),hit=f&&l.find(e=>!e.all&&e.s<f.e&&e.e>f.s&&outside(e)),first=l.find(e=>!e.all);
const parts=[`${wear(out.lo)} ${am?'this morning':'tomorrow morning'}, ${T(out.low)}${Math.round(s.hi-out.low)>3?` warming to ${T(s.hi)}`:''}.`];
parts.push(f?`${f.t}${hit?`, during ${hit.t}`:''}.`:s.gust>50?`Dry, with gusts to ${W(Math.round(s.gust))}.`:'Staying dry.');
if(first&&first!==hit)parts.push(`${am?'Next':'First'} is ${first.t} at ${clock(first.s)}.`);
return{w,k,s,f,l,icon:s.kind||s.v[Math.min(4,s.v.length-1)].k,text:parts.join(' ')}}
function briefRow(){const w=briefWhen();if(!w||S.briefGone===key(new Date())+w)return'';const b=brief(w);return b?`<div class="brf"><button data-act="brief" data-id="${w}">${ic(b.icon)}<span>${esc(b.text)}</span></button><button class="ib" data-act="briefx" data-id="${w}" aria-label="Hide this summary">${ic('x')}</button></div>`:''}
function briefSheet(w){const b=brief(w||undefined);if(!b)return toast('No forecast right now. Try again in a moment.');const am=b.w==='am',td=S.todos.filter(r=>!r.done&&r.due&&(am?r.due<=b.k:r.due===b.k)),m=dinner(am?0:1),full=fmt(unkey(b.k),{weekday:'long',month:'long',day:'numeric'});
const hs=b.s.v.filter((x,i)=>i%3===0).slice(0,5);
sheet(`${hd(am?'Today':'Tomorrow')}<p class="dim">${full}</p><p class="brl">${esc(b.text)}</p><div class="brh">${hs.map(x=>`<div><span>${clock(x.h*60)}</span>${ic(x.k)}<b>${T(x.t)}</b></div>`).join('')}</div>
<h2>Calendar</h2>${b.l.map(e=>`<button class="bre" data-act="details" data-id="${esc(e.id)}" style="--p:${colOf(e)}"><span>${e.all?'All day':clock(e.s)}</span><b>${esc(e.t)}${!e.all&&!past(e)&&outdoors(e)&&evWords(e)?`<small>${evWords(e)}</small>`:''}</b></button>`).join('')||'<p class="dim">Nothing planned.</p>'}
${td.length?`<h2>To do</h2>${td.map(r=>`<p class="brt">${esc(r.t)}</p>`).join('')}`:''}${m?`<h2>Dinner</h2><p class="brt">${esc(m)}</p>`:''}`)}
Object.assign(ACT,{brief:briefSheet,briefx(w){S.briefGone=key(new Date())+w;save();render();toast('Summary hidden until the next one','Undo',()=>{S.briefGone='';save();render()})}});
// Bring the summary in or out as the day moves, without disturbing anyone who is typing.
let brWas=null;setInterval(()=>{const n=briefWhen()+new Date().getHours();if(brWas!==null&&n!==brWas&&cur==='home'&&!H.edit&&$('#sheet').hidden&&!$('#saver:not([hidden])')&&!/INPUT|TEXTAREA/.test(document.activeElement?.tagName))render();brWas=n},30000);
