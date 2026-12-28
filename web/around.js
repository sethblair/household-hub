// Around town: what is on nearby, and school closings. Loads after settings.js.
// The household lists the pages to read. Nothing here says where anyone lives. The hub reads the pages, see Around.kt.
//   S.around  {id, n, u, w}     name, address, and for a closings list the words to look for, such as a school's name
//   S.arhide  {id, k, s, v}     k 't' hides a title, 'c' a category, both in source s
const AR={got:{},asked:{},f:'all',days:14,at:0,open:null,say:''};
EXTRA.push(['around','Around town','#9fe0d6','Library, town and school events near you.']);
ICON.around='M12 21c-4.500-4.800-6.500-8-6.500-11a6.500 6.500 0 0 1 13 0c0 3-2 6.200-6.500 11zM12 7.500a2.500 2.500 0 1 0 0 5 2.500 2.500 0 0 0 0-5';
BLOCKS.around=['Around town',2,2,1,1];
MV.scrolls+=',.ar-l,.ar-k .hl';

/* data */
const arList=k=>(Array.isArray(S[k])?S[k]:[]).filter(x=>x&&typeof x.id==='string');
const arSrc=()=>{if(!S.around&&!window.HUB)S.around=[{id:'lib',n:'Library',u:'https://library.example/'},{id:'town',n:'Town',u:'https://town.example/'},{id:'cl',n:'School closings',u:'https://news.example/',w:'Lakeside'}];return arList('around').filter(x=>typeof x.u==='string')};
const arCol=id=>COLORS[[0,2,5,8,4,7,1,3,6,9][Math.max(0,arSrc().findIndex(x=>x.id===id))%10]][0];
// Without a hub there is nothing to read, so the prototype shows made-up events.
function arSample(s){const at=(o,h,m=0)=>{const d=day(o);d.setHours(h,m);return+d},e=(o,h,l,t,p,c,n='')=>({t,p,c,n,s:at(o,h),e:at(o,h)+l*6e4});
if(s.id==='cl')return{kind:'closings',at:Date.now(),items:[{t:'Lakeside Public Schools',n:'2 Hour Delay'},{t:'Hilltop Academy',n:'Closed'}]};
return{kind:'events',at:Date.now(),items:s.id==='lib'?[e(0,23,45,'Late night stargazing','Library lawn','Family','Bring a blanket. Telescopes are provided.'),e(1,10,45,'Toddler story time','Story room','Children','Stories, songs and free play for ages 1 to 3.'),e(1,18,90,'Chess club','Community room','Teen'),e(2,10,120,'Knitting group','Reading room','Adult'),e(4,14,60,'Meet the author','Main hall','Adult'),{t:'Library closed',p:'',c:'Holiday',n:'',day:key(day(5)),last:key(day(5))},e(8,10,45,'Toddler story time','Story room','Children')]:[e(1,19,90,'Town council meeting','Town hall','Meetings'),e(2,19,60,'Zoning board meeting - CANCELLED','Town hall','Meetings'),e(5,9,240,'Winter market','Town square','Community'),{t:'Town offices closed',p:'',c:'Holidays',n:'',day:key(day(4)),last:key(day(4))}]}}
// The hub keeps answers for a while itself, so asking often costs the pages nothing.
async function arLoad(now){const l=arSrc().filter(s=>now||!(Date.now()-AR.asked[s.id]<6e5));if(!l.length)return;l.forEach(s=>AR.asked[s.id]=Date.now());
await Promise.all(l.map(async s=>{let g;if(!window.HUB)g=arSample(s);else try{const r=await fetch('/api/around?url='+encodeURIComponent(s.u));if(!r.ok)throw 0;g=await r.json();if(!Array.isArray(g.items))throw 0}catch{g=AR.got[s.id]?.kind?{...AR.got[s.id],old:true}:{bad:1,items:[]}}
AR.got[s.id]=g;arPaint()}))}
const arHid=(s,x)=>arList('arhide').some(h=>h.s===s&&h.v===(h.k==='c'?x.c:x.t));
// One bad item must never stop the rest, so days and times are checked before anything is worked out from them.
const arDayOk=k=>/^\d{4}-\d{2}-\d{2}$/.test(k)&&key(unkey(k))===k,arMsOk=t=>Number.isFinite(t)&&Math.abs(t)<4e15;
function arItems(){const t=key(new Date()),now=Date.now(),seen=new Set,out=[];
for(const s of arSrc()){const g=AR.got[s.id];if(g?.kind!=='events')continue;
g.items.forEach((x,i)=>{if(!x||typeof x.t!=='string'||arHid(s.id,x))return;const o={...x,src:s,id:s.id+':'+i};
if(x.day){if(!arDayOk(x.day)||!arDayOk(x.last)||x.last<t)return;o.all=1}
else{if(!arMsOk(x.s)||!arMsOk(x.e)||Math.max(x.e,x.s+18e5)<now)return;const a=new Date(x.s);o.day=o.last=key(a);
// Some libraries enter a whole day as 12:15 AM to 11:55 PM.
if(x.e-x.s>=72e6){o.all=1;o.last=key(new Date(x.e-6e4))}else o.m=a.getHours()*60+a.getMinutes()}
o.k=o.day<t?t:o.day;o.off=/\b(cancell?ed|postponed)\b/i.test(x.t);const id=o.t.toLowerCase()+o.day+(o.m??'');if(seen.has(id))return;seen.add(id);out.push(o)})}
return out.sort((a,b)=>a.k<b.k?-1:a.k>b.k?1:(a.m??-1)-(b.m??-1))}
// A closings list, and which of its lines are about this household's schools.
const arWords=s=>String(s.w||'').split(',').map(w=>w.trim().toLowerCase()).filter(Boolean);
const arHas=(t,w)=>` ${t.toLowerCase().replace(/[^\p{L}\p{N}]+/gu,' ')} `.includes(` ${w.replace(/[^\p{L}\p{N}]+/gu,' ').trim()} `);
const arClosed=()=>arSrc().map(s=>({s,g:AR.got[s.id],w:arWords(s)})).filter(x=>x.g?.kind==='closings').map(x=>({...x,hit:x.g.items.filter(i=>typeof i?.t==='string'&&x.w.some(w=>arHas(i.t,w)))}));

/* words */
const arAt=ms=>{const d=new Date(ms);return clock(d.getHours()*60+d.getMinutes())};
const arTime=x=>x.all?(x.last>x.k?`Until ${fmt(unkey(x.last),{month:'short',day:'numeric'})}`:'All day'):clock(x.m);
const arDay=k=>{const n=daysApart(key(new Date()),k);return n===0?'Today':n===1?'Tomorrow':fmt(unkey(k),{weekday:'long'})};
const arMine=x=>!x.all&&S.events.find(e=>e.day===x.day&&e.s===x.m&&e.t===x.t);

/* area */
function arShut(home){return arClosed().map(({s,g,w,hit})=>!w.length?(home?'':`<button class="ar-c ask" data-act="arsrc"><b>${esc(s.n)}</b><span>Choose which schools or towns to watch for</span></button>`):hit.length?`<div class="ar-c on" role="status">${hit.map(i=>`<div><b>${esc(i.t)}</b><span>${esc(i.n||'On the closings list')}</span></div>`).join('')}<small>${esc(s.n)}, ${g.old?'could not be checked since':'checked'} ${arAt(g.at)}</small></div>`:home&&!g.old?'':`<div class="ar-c"><b>${g.old?'The closings list could not be read':`${esc(s.w)} is not on the closings list`}</b><span>${g.old?'Last read':'Checked'} ${arAt(g.at)}</span></div>`).join('')}
const arRow=(x,home)=>`<button class="ar ${x.off?'off':''}" data-act="aropen" data-id="${esc(x.id)}" style="--c:${arCol(x.src.id)}"><time>${home&&x.k!==key(new Date())?`${fmt(unkey(x.k),{weekday:'short'})}${x.all?'':' '+clock(x.m)}`:arTime(x)}</time><span><b>${esc(x.t)}</b><small>${[home?'':esc(x.p),esc(x.src.n)].filter(Boolean).join(', ')}</small></span>${arMine(x)?ic('check'):''}</button>`;
function arV(el){arLoad();const src=arSrc(),ev=src.filter(s=>AR.got[s.id]?.kind==='events'),wait=src.some(s=>!AR.got[s.id]),bad=src.filter(s=>AR.got[s.id]?.bad||AR.got[s.id]?.kind==='events'&&AR.got[s.id].old);
if(AR.f!=='all'&&!ev.some(s=>s.id===AR.f))AR.f='all';
const v=arItems().filter(x=>AR.f==='all'||x.src.id===AR.f),end=key(day(AR.days)),show=v.filter(x=>x.k<end),by=Map.groupBy?Map.groupBy(show,x=>x.k):show.reduce((m,x)=>m.set(x.k,[...m.get(x.k)||[],x]),new Map);
el.innerHTML=`<div class="chs ars"><header><h1>Around town</h1>${ev.length>1?`<div class="ar-f" role="group" aria-label="Show">${[{id:'all',n:'Everything'},...ev].map(s=>`<button class="btn ${AR.f===s.id?'on':''}" aria-pressed="${AR.f===s.id}" data-act="arf" data-id="${esc(s.id)}">${esc(s.n)}</button>`).join('')}</div>`:'<div class="sp"></div>'}<button class="btn" data-act="arsrc">Sources</button></header>
${!src.length?`<div class="ar-l ar-e"><h2>No sources yet</h2><p>Add the calendars of your library, town or school, and a list of school closings.</p><button class="btn" data-act="arsrc">${ic('plus')}Add sources</button></div>`:`<div class="ar-l">${arShut()}${bad.length?`<p class="ar-b">Could not be read just now: ${esc(bad.map(s=>s.n).join(', '))}</p>`:''}
${[...by].map(([k,l])=>`<section class="ar-d"><h2><b>${unkey(k).getDate()}</b><span>${arDay(k)}<small>${fmt(unkey(k),{month:'long'})}</small></span></h2><div class="ar-g">${l.map(x=>arRow(x)).join('')}</div></section>`).join('')||(wait?wt('Reading the calendars'):ev.length?`<p class="ar-b">Nothing in the next ${AR.days} days.</p>`:'')}
${v.length>show.length?`<button class="btn q ar-m" data-act="armore">Show later events</button>`:''}</div>`}</div>`}
BODY.around=el=>{arLoad();const v=arItems().filter(x=>!x.off&&!(x.all&&x.day<x.k)).slice(0,12),src=arSrc();
el.innerHTML=`<div class="ch-k ar-k"><button class="link" data-go="around"><h2>Around town</h2>${ic('right')}</button><div class="hl">${arShut(1)}${v.map(x=>arRow(x,1)).join('')||`<p class="dim">${!src.length?'Add your library, town or school.':src.some(s=>!AR.got[s.id])?'Reading the calendars':'Nothing coming up.'}</p>`}</div></div>`};
// New answers go in where the old ones were, and never under an open panel.
let arT;function arPaint(){clearTimeout(arT);arT=setTimeout(()=>{if($('#ars-l'))arRows();if(!$('#sheet').hidden)return AR.late=1;AR.late=0;const q=cur==='around'?'.ar-l':cur==='home'&&!H.edit?'.k-around .bi':'';if(!q)return;const y=$(cur==='around'?q:'.ar-k .hl',view)?.scrollTop||0;
if(cur==='around'){arV(view);const l=$('.ar-l',view);if(l)l.scrollTop=y}else{const b=$(q,view);if(b){BODY.around(b);$('.hl',b).scrollTop=y}}},60)}
new MutationObserver(()=>{if(AR.late&&$('#sheet').hidden)arPaint()}).observe($('#sheet'),{attributes:true,attributeFilter:['hidden']});
setInterval(()=>{if(document.hidden)return;if(cur==='around'||cur==='home'&&$('.k-around',view)){arLoad();if(Date.now()-AR.at>3e5){AR.at=Date.now();arPaint()}}},30000);
{const s=soonV;soonV=function(el){return cur==='around'?arV(el):s(el)}}

/* one event */
function arSheet(x){AR.open=x;const d=fmt(unkey(x.day),{weekday:'long',month:'long',day:'numeric'}),to=x.all?(x.last>x.day?` to ${fmt(unkey(x.last),{weekday:'long',month:'long',day:'numeric'})}`:''):`, ${clock(x.m)}${x.e-x.s>=6e4?' to '+arAt(x.e):''}`;
sheet(`${hd(x.t)}<div class="ar-s"><p><b>${d}${to}</b></p>${x.p?`<p>${esc(x.p)}</p>`:''}<p class="dim">${esc(x.src.n)}${x.c?', '+esc(x.c):''}</p>${x.n?`<p class="ar-n">${esc(x.n)}</p>`:''}
<div class="row act">${x.all||x.off?'':arMine(x)?`<span class="ar-in">${ic('check')}In our calendar</span>`:`<button class="btn" data-act="aradd">${ic('plus')}Add to our calendar</button>`}${/^https:\/\//.test(x.u||'')?`<a class="btn q" href="${esc(x.u)}" target="_blank" rel="noopener noreferrer">Open its page</a>`:''}</div>
<h3>Not interested?</h3><div class="row"><button class="btn q" data-act="arhide" data-id="t">Hide this event</button>${x.c?`<button class="btn q" data-act="arhide" data-id="c"><span>Hide all “${esc(x.c)}”</span></button>`:''}</div></div>`)}

/* sources */
function arRows(){const e=$('#ars-l');if(!e)return;const f=document.activeElement;if(f?.matches?.('[data-arw]')&&e.contains(f))return;
e.innerHTML=arSrc().map(s=>{const g=AR.got[s.id];return`<div class="ar-r"><span><b>${esc(s.n)}</b><small>${!g?'Reading':g.bad?'<em class="late">Could not be read. Check the address.</em>':g.old?`Last read ${arAt(g.at)}`:g.kind==='closings'?'School closings':`${g.items.length} ${g.items.length===1?'event':'events'} in the next two months`}</small></span><button class="ib" data-act="ardel" data-id="${esc(s.id)}" aria-label="Remove ${esc(s.n)}">${ic('trash')}</button>${g?.kind==='closings'?`<label>Schools or towns to watch for<input data-arw="${esc(s.id)}" value="${esc(s.w||'')}" placeholder="Lakeside, Hilltop" maxlength="200" autocomplete="off"></label>`:''}</div>`}).join('')}
function arSources(){const h=arList('arhide');sheet(`${hd('Sources')}<div id="ars-l"></div><form id="arf"><label for="ar-u">Add calendars, one on each line</label><textarea id="ar-u" rows="4" maxlength="8000" placeholder="Library | https://…" autocomplete="off" spellcheck="false"></textarea><p class="dim">Use the address of a calendar feed, a LibCal library calendar, or a closings list.</p><div class="row act"><button class="btn">Add</button></div></form>${window.HUB&&ACT.mlphone?'<p class="dim">Have the list on your phone? Send it here from the phone’s share menu.</p><div class="row"><button class="btn q" data-act="mlphone">Set up a phone</button></div>':''}${h.length?`<h3>Hidden</h3>${h.map(x=>`<div class="ar-r"><span><b>${esc(x.v)}</b><small>${x.k==='c'?'Everything of this kind':'This event'}</small></span><button class="btn q" data-act="arshow" data-id="${esc(x.id)}">Show</button></div>`).join('')}`:''}`);arRows()}
// "Name | address | words to watch for". Only the address is needed.
function arRead(text){const out=[],bad=[];for(const line of text.split('\n').map(l=>l.trim()).filter(Boolean)){const p=line.split('|').map(x=>x.trim()),i=p.findIndex(x=>/^(https?|webcal):\/\/|^[\w-]+(\.[\w-]+)+(\/|$)/i.test(x));let u;try{u=new URL(p[i].replace(/^(http|webcal):\/\//i,'https://').replace(/^(?!https:)/i,'https://'))}catch{bad.push(line);continue}
out.push({id:uid(),n:(i>0&&p[0]||u.hostname.replace(/^www\./,'')).slice(0,40),u:u.href.slice(0,2000),...(p[i+1]&&{w:p.slice(i+1).join(', ').slice(0,200)})})}return{out,bad}}
Object.assign(ACT,{arf(id){AR.f=id;AR.days=14;arV(view);const f=$('.ar-f .on',view);f?.scrollIntoView({block:'nearest',inline:'center'});f?.focus({preventScroll:true})},armore(){const y=$('.ar-l',view).scrollTop;AR.days+=14;const v=arItems().filter(x=>AR.f==='all'||x.src.id===AR.f),n=v.find(x=>x.k>=key(day(AR.days-14)));if(n)AR.days=Math.max(AR.days,daysApart(key(new Date()),n.k)+1);arV(view);$('.ar-l',view).scrollTop=y},
aropen(id){const x=arItems().find(x=>x.id===id);if(x)arSheet(x)},arsrc:arSources,
aradd(){const x=AR.open;if(!x||x.all||arMine(x))return;const d=new Date(x.e),e={id:uid(),t:x.t,day:x.day,s:x.m,e:key(d)!==x.day?1440:Math.min(1440,Math.max(x.m+30,d.getHours()*60+d.getMinutes())),w:'all',p:x.p,n:x.n};S.events.push(e);save();closeSheet();render();toast('Added to our calendar','Undo',()=>{S.events=S.events.filter(y=>y.id!==e.id);save();render()})},
arhide(k){const x=AR.open;if(!x)return;const h={id:uid(),k,s:x.src.id,v:k==='c'?x.c:x.t};S.arhide=[...arList('arhide'),h];save();closeSheet();render();toast(k==='c'?`“${h.v}” is hidden`:'Hidden','Undo',()=>{S.arhide=arList('arhide').filter(y=>y.id!==h.id);save();render()})},
arshow(id){S.arhide=arList('arhide').filter(y=>y.id!==id);save();arSources();arPaint()},
ardel(id){const l=arSrc(),i=l.findIndex(s=>s.id===id),s=l[i];if(!s)return;S.around=l.filter(x=>x!==s);save();arRows();arPaint();toast(`${s.n} removed`,'Undo',()=>{const v=[...arSrc()];v.splice(i,0,s);S.around=v;save();arRows();arPaint()})}});
document.addEventListener('submit',e=>{if(e.target.id!=='arf')return;const{out,bad}=arRead($('#ar-u').value),have=new Set(arSrc().map(s=>s.u)),add=out.filter(s=>!have.has(s.u)&&have.add(s.u));
if(add.length){S.around=[...arSrc(),...add];save();arLoad();arRows()}$('#ar-u').value=bad.join('\n');toast(bad.length?'Those lines have no address':add.length?`Added ${add.length===1?add[0].n:add.length+' sources'}`:out.length?'Already on the list':'Type an address first')});
document.addEventListener('change',e=>{const id=e.target.dataset?.arw;if(!id)return;S.around=arSrc().map(s=>s.id===id?{...s,w:e.target.value.trim()}:s);save();arPaint()});
