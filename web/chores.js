// Chores: repeating and one-off jobs, tagged with the same people as the calendar. Loads after settings.js.
// Two synced lists. A chore says what, who and when. A log entry says one of its days is done.
//   S.chores  {id, t, w, rep, from}            w = tag id, 'all' for shared; from = first day
//             due                              one-off chores: the day it is for
//             turn, te, tf                     taking turns: tag ids in order, 'time' or 'week', the day the order counts from
//             rep.k = once | day | week (d: weekdays, 0 is Sunday) | every (n, u: d, w or m)
//   S.chlog   {id: 'chore@2026-12-28', by, at}
const CH={view:'today',off:0,d:null,o:null,t:0};
EXTRA.find(e=>e[0]==='chores')[3]='Repeating and one-off jobs, each with a name on it.';
BLOCKS.chores=['Chores',2,2,1,1];
MV.kept+=',.ch';MV.scrolls+=',.ch-v,.ch-l';

/* days, as whole numbers so that long schedules stay quick */
const dN=k=>{const[y,m,d]=k.split('-').map(Number);return Date.UTC(y,m-1,d)/864e5},nK=n=>new Date(n*864e5).toISOString().slice(0,10),wdN=n=>(n+4)%7,nowN=()=>dN(key(new Date()));
const wkN=n=>n-(wdN(n)-WS+7)%7,onN=(n,o)=>fmt(unkey(nK(n)),o);

/* data */
const chores=()=>{if(!S.chores){S.chlog=[];S.chores=window.HUB?[]:choreSample()}if(!CH.pruned){CH.pruned=1;chPrune()}return S.chores};
const chLog=()=>S.chlog=S.chlog||[];
const chGet=id=>chores().find(c=>c.id===id),chId=(c,n)=>c.id+'@'+nK(n);
const chDone=()=>new Map((chores(),chLog()).map(l=>[l.id,l]));
// Half a year of history is kept. A finished one-off goes after a month.
function chPrune(){const old=Date.now()-180*864e5,m=chDone(),v=S.chores.filter(c=>c.rep.k!=='once'||!(m.get(c.id+'@'+c.due)?.at<Date.now()-30*864e5)),l=chLog().filter(x=>x.at>old);if(v.length<S.chores.length||l.length<S.chlog.length){S.chores=v;S.chlog=l;save()}}
function chDue(c,n){const r=c.rep;if(r.k==='once')return n===dN(c.due);const f=dN(c.from);if(n<f)return false;if(r.k==='day')return true;if(r.k==='week')return r.d.includes(wdN(n));
if(r.u!=='m')return(n-f)%(r.n*(r.u==='w'?7:1))===0;const a=new Date(f*864e5),b=new Date(n*864e5),len=new Date(Date.UTC(b.getUTCFullYear(),b.getUTCMonth()+1,0)).getUTCDate();return((b.getUTCFullYear()-a.getUTCFullYear())*12+b.getUTCMonth()-a.getUTCMonth())%r.n===0&&b.getUTCDate()===Math.min(a.getUTCDate(),len)}
const chLast=(c,n)=>{if(c.rep.k==='once')return dN(c.due)<=n?dN(c.due):null;for(let i=n,f=dN(c.from);i>=f;i--)if(chDue(c,i))return i;return null};
const chNext=(c,n)=>{if(c.rep.k==='once')return dN(c.due)>=n?dN(c.due):null;for(let i=Math.max(n,dN(c.from)),e=i+800;i<e;i++)if(chDue(c,i))return i;return null};
// Turns follow the schedule, not who ticked it off, so every screen agrees and a missed turn does not move everyone along.
function chWho(c,n){const l=(c.turn||[]).filter(k=>PEOPLE[k]);if(!l.length)return PEOPLE[c.w]?c.w:'all';const t=dN(c.tf);let i=0;if(c.te==='week')i=(wkN(n)-wkN(t))/7;else if(c.rep.k==='day')i=n-t;else for(let j=t;j<n;j++)i+=chDue(c,j);return l[(i%l.length+l.length)%l.length]}
const chBy=(c,n,l)=>l&&PEOPLE[l.by]?l.by:chWho(c,n);
// What is on today's list. A missed weekly or one-off chore stays until it is done or comes round again. A missed daily one does not pile up.
function chToday(){const n=nowN(),m=chDone();return chores().map(c=>{const d=c.rep.k==='day'?(chDue(c,n)?n:null):chLast(c,n);if(d===null)return null;const l=m.get(chId(c,d));if(l&&d!==n&&key(new Date(l.at))!==nK(n))return null;return{c,n:d,id:chId(c,d),l,late:d<n,w:chBy(c,d,l)}}).filter(Boolean).sort((a,b)=>!!a.l-!!b.l||(a.l?a.l.at-b.l.at:b.late-a.late))}
function choreSample(){const t=nowN(),w=wdN(t),wd=(...o)=>o.map(i=>(w+i+7)%7).sort(),from=nK(t-20),mk=(t0,w,rep,x={})=>({id:uid(),t:t0,w,rep,from,sample:1,...x}),
v=[mk('Dishes','all',{k:'day'},{turn:['sam','you','mia'],te:'time',tf:from}),mk('Feed the cat','mia',{k:'day'}),mk('Set the table','mia',{k:'day'}),mk('Wipe the counters','all',{k:'day'}),mk('Recycling to the curb','sam',{k:'week',d:wd(0)}),mk('Vacuum downstairs','you',{k:'week',d:wd(-1)},{turn:['you','sam'],te:'time',tf:nK(t-15)}),mk('Laundry','you',{k:'week',d:wd(0,3)}),mk('Water the plants','you',{k:'every',n:3,u:'d'},{from:nK(t-18)}),mk('Change the sheets','sam',{k:'every',n:2,u:'w'},{from:nK(t-12)}),mk('Fix the gate latch','sam',{k:'once'},{due:nK(t)}),mk('Clear out the fridge','all',{k:'once'},{due:nK(t+1)})];
S.chores=v;v.forEach((c,i)=>{for(let n=t-20;n<t;n++)if(chDue(c,n)&&(n*7+i*5)%9&&c.t!=='Vacuum downstairs'||c.t==='Change the sheets'&&chDue(c,n))S.chlog.push({id:chId(c,n),by:chWho(c,n),at:n*864e5+7e7})});S.chlog.push({id:chId(v[1],t),by:'mia',at:Date.now()-1e6});return v}

/* words */
const andList=a=>a.length<2?a.join(''):a.slice(0,-1).join(', ')+' and '+a[a.length-1];
const wdName=(i,w='short')=>onN(3+i,{weekday:w}); // day 3 was a Sunday
const wdOrder=()=>[0,1,2,3,4,5,6].map(i=>(i+WS)%7);
function repSay(c){const r=c.rep,d=(r.d||[]).slice().sort().join('');if(r.k==='once')return'Once, '+(dueWord(c.due)||'').replace(/^Due /,'').replace(/^(Today|Tomorrow|Yesterday)$/,x=>x.toLowerCase());if(r.k==='day'||r.k==='week'&&d==='0123456')return'Every day';if(r.k==='week')return d==='12345'?'Weekdays':d==='06'?'Weekends':'Every '+andList(wdOrder().filter(i=>r.d.includes(i)).map(i=>wdName(i,r.d.length>1?'short':'long')));const u={d:'day',w:'week',m:'month'}[r.u];return r.n===1?`Every ${u}`:`Every ${+r.n||2} ${u}s`}
const turnSay=c=>{const l=(c.turn||[]).filter(k=>PEOPLE[k]).map(k=>PEOPLE[k].name);return l.length>1?`${andList(l)} take turns`:l[0]||PEOPLE[c.w]?.name||PEOPLE.all.name};

/* parts */
// A person's color fills their bar as the work gets done, like the lights in House and the timers.
const chInk=w=>{const p=PEOPLE[w];return`--c:${p.c};--i:${p.i};--r:${hsMix(p.c,p.i==='#fff'?'#000000':'#ffffff',p.i==='#fff'?.42:.62)}`};
const chBar=(w,d,n)=>`<div class="ch-h" data-w="${esc(w)}" style="${chInk(w)}"><i class="ch-hf" style="scale:${n?d/n:0} 1"></i><i class="ch-hr"></i><i class="ch-hr"></i><h2>${esc(PEOPLE[w].name)}</h2><span>${chCount(d,n)}</span></div>`;
const chCount=(d,n)=>n&&d===n?'All done':`${d} of ${n}`;
const chTick='<svg class="ch-c" viewBox="0 0 24 24" aria-hidden="true"><circle cx="12" cy="12" r="10"/><path pathLength="1" d="M7 12.500l3.500 3.500L17 9"/></svg>';
function chRow(x,home){const c=x.c,nx=c.turn&&!home?chNext(c,x.n+1):null,nw=nx!==null&&chWho(c,nx),s=[home?esc(PEOPLE[x.w].name):'',x.late&&!x.l?`<em class="late">From ${x.n===nowN()-1?'yesterday':nowN()-x.n<7?onN(x.n,{weekday:'long'}):onN(x.n,{day:'numeric',month:'short'})}</em>`:'',nw&&nw!==x.w?`${esc(PEOPLE[nw].name)} is next`:''].filter(Boolean).join(', ');
return`<div class="ch ${x.l?'done':''}" data-id="${esc(x.id)}" data-w="${esc(x.w)}" style="${chInk(x.w)}"><button class="ch-m" role="checkbox" aria-checked="${!!x.l}" data-act="chdo" data-id="${esc(x.id)}"><i class="ch-f"></i>${chTick}<span><b>${esc(c.t)}</b>${s?`<small>${s}</small>`:''}</span></button>${home?'':`<button class="ib ch-o" data-act="chedit" data-id="${esc(c.id)}" aria-label="Edit ${esc(c.t)}">${ic('right')}</button>`}</div>`}
const chSum=v=>{const d=v.filter(x=>x.l).length;return!v.length?'Nothing to do today':d===v.length?'Everything is done for today':`${d} of ${v.length} done today`};

/* area */
const STARTERS=[['Dishes',{k:'day'}],['Take out the trash',{k:'week',d:[2]}],['Laundry',{k:'week',d:[6]}],['Vacuum',{k:'week',d:[0]}],['Water the plants',{k:'every',n:3,u:'d'}],['Change the sheets',{k:'every',n:2,u:'w'}]];
function choreV(el){const wk=CH.view==='week',v=chToday(),any=chores().length;
el.innerHTML=`<div class="chs"><header><div><h1>Chores</h1><p class="ch-sum">${wk?chWeekName():any?chSum(v):''}</p></div><div class="row">${any?`<div class="seg">${[['today','Today'],['week','Week']].map(([k,l])=>`<button class="btn ${CH.view===k?'on':''}" aria-pressed="${CH.view===k}" data-act="chview" data-id="${k}">${l}</button>`).join('')}</div>${wk?`<button class="ib" data-act="choff" data-id="-1" aria-label="Earlier week">${ic('left')}</button><button class="ib" data-act="choff" data-id="1" aria-label="Later week">${ic('right')}</button>`:''}`:''}<button class="btn" data-act="chnew">${ic('plus')}New chore</button></div></header>
${!any?`<div class="ch-v ch-e"><h2>No chores yet</h2><p>Start with one of these, or add your own.</p><div class="row">${STARTERS.map(([t],i)=>`<button class="btn q" data-act="chnew" data-id="${i}">${t}</button>`).join('')}</div></div>`:wk?chWeek():chCols(v)}</div>`}
function chCols(v){const on=S.tags.filter(t=>v.some(x=>x.w===t.id));return on.length?`<div class="ch-v ch-g" style="--n:${on.length}">${on.map(({id})=>{const m=v.filter(x=>x.w===id);return`<section aria-label="${esc(PEOPLE[id].name)}">${chBar(id,m.filter(x=>x.l).length,m.length)}${m.map(x=>chRow(x)).join('')}</section>`}).join('')}</div>`:`<div class="ch-v ch-e"><h2>Nothing to do today</h2><p>The week shows what is coming up.</p></div>`}
const chWk0=()=>wkN(nowN())+CH.off*7;
const chWeekName=()=>{const a=chWk0(),o={day:'numeric',month:'short'};return`${{'-1':'Last week, ','0':'This week, ','1':'Next week, '}[CH.off]||''}${onN(a,o)} to ${onN(a+6,o)}`};
function chCell(c,n,l){const t=nowN(),due=chDue(c,n);if(!l&&!due)return'<span></span>';const w=chBy(c,n,l),st=l?'done':n>t?'soon':n<t?'miss':'open';
return`<button class="ch-x ${st}" ${n>t&&!l?'disabled':''} role="checkbox" aria-checked="${!!l}" data-act="chdo" data-id="${esc(chId(c,n))}" aria-label="${esc(c.t)}, ${onN(n,{weekday:'long'})}, ${esc(PEOPLE[w].name)}${st==='miss'?', not done':''}" style="${chInk(w)}">${chTick}</button>`}
function chTally(){const a=chWk0(),m=chDone(),r={};chores().forEach(c=>{for(let n=a;n<a+7;n++){const l=m.get(chId(c,n));if(!l&&!chDue(c,n))continue;const w=chBy(c,n,l),x=r[w]=r[w]||[0,0];x[1]++;if(l)x[0]++}});return r}
function chWeek(){const a=chWk0(),t=nowN(),m=chDone(),days=[0,1,2,3,4,5,6].map(i=>a+i),r=chTally(),rank=c=>S.tags.findIndex(x=>x.id===(c.turn?'all':PEOPLE[c.w]?c.w:'all'))+(c.turn?.5:0),all=[...chores()].sort((x,y)=>rank(x)-rank(y)),has=c=>days.some(n=>m.has(chId(c,n))||chDue(c,n)),on=all.filter(has),off=CH.off<0?[]:all.filter(c=>!has(c)&&chNext(c,a+7)!==null).sort((x,y)=>chNext(x,a+7)-chNext(y,a+7));
return`<div class="ch-l"><div class="ch-b">${S.tags.filter(x=>r[x.id]).map(x=>chBar(x.id,...r[x.id])).join('')}</div>
${on.length?`<div class="ch-w"><div class="ch-wr ch-wh"><span></span>${days.map(n=>`<span class="${n===t?'now':''}"><b>${onN(n,{day:'numeric'})}</b>${onN(n,{weekday:'short'})}</span>`).join('')}</div>${on.map(c=>`<div class="ch-wr"><button class="ch-n" data-act="chedit" data-id="${esc(c.id)}"><b>${esc(c.t)}</b><small>${repSay(c)}. ${esc(turnSay(c))}</small></button>${days.map(n=>chCell(c,n,m.get(chId(c,n)))).join('')}</div>`).join('')}</div>`:'<p class="dim ch-no">No chores in this week.</p>'}
${off.length?`<h2>Later</h2>${off.map(c=>{const n=chNext(c,a+7);return`<button class="ch-n ch-off" data-act="chedit" data-id="${esc(c.id)}"><span><b>${esc(c.t)}</b><small>${repSay(c)}. ${esc(turnSay(c))}</small></span><span>${onN(n,{weekday:'short',day:'numeric',month:'short'})}</span></button>`}).join('')}`:''}</div>`}

/* home screen block */
BODY.chores=el=>{const v=chToday(),left=v.filter(x=>!x.l).length,small=el.clientWidth<260||el.clientHeight<190,show=v.filter(x=>!x.l||x.l.at>Date.now()-6e4);
el.innerHTML=small?`<button class="h-note" style="background:#d6c3ff" data-go="chores"><span>Chores</span><h2 class="ch-left">${left?`${left} to go`:v.length?'All done':'None today'}</h2></button>`:`<div class="ch-k"><button class="link" data-go="chores"><h2>Chores</h2><span class="ch-sum">${chSum(v)}</span></button><div class="hl">${show.map(x=>chRow(x,1)).join('')}</div></div>`};

/* checking off */
const CHN=[523.25,587.33,659.25,783.99,880,1046.5];
function chSound(i,all){if(sdSet().chores===false||sdQuiet()||!tCtx)return;const g=tCtx.createGain(),t=tCtx.currentTime+.02,p=[[1,1,1],[3.93,.2,.3]];g.gain.value=sdGain();g.connect(tCtx.destination);strike(tCtx,g,CHN[Math.max(0,Math.min(i,5))],t,.6,.17,p,.004);if(all)[783.99,1046.5,1318.51].forEach((f,j)=>strike(tCtx,g,f,t+.2+j*.12,1.300,.12,[[1,1,1],[2,.3,.6]],.008))}
// Bars and counts follow at once. The list itself settles a moment later, when the color has finished spreading.
function chPaint(won){const v=chToday(),t=CH.view==='week'&&cur==='chores'?chTally():null;$$('.ch-h',view).forEach(h=>{const w=h.dataset.w,m=v.filter(x=>x.w===w),[d,n]=t?t[w]||[0,0]:[m.filter(x=>x.l).length,m.length];$('.ch-hf',h).style.scale=`${n?d/n:0} 1`;$('span',h).textContent=chCount(d,n);
if(won===w&&n&&d===n)$$('.ch-hr',h).forEach((r,i)=>play(r,[{scale:0,opacity:.5},{scale:1,opacity:0}],{duration:1500,delay:260+i*240,easing:'cubic-bezier(.2,.6,.3,1)'}))});
if(!t)$$('.ch-sum',view).forEach(e=>e.textContent=chSum(v))}
function chSettle(){if(!$('#sheet').hidden||H.edit||!['chores','home'].includes(cur))return;const f=document.activeElement?.closest?.('[data-act=chdo]')?.dataset.id;
if(cur==='chores')render();else{const b=$('.k-chores .bi',view);if(!b)return;const r=still.matches?null:mvRects(),y=$('.hl',b)?.scrollTop;BODY.chores(b);if($('.hl',b))$('.hl',b).scrollTop=y||0;if(r)rearrange(r)}
if(f)$(`[data-act=chdo][data-id="${CSS.escape(f)}"]`,view)?.focus({preventScroll:true})}
Object.assign(ACT,{
chdo(id){const[cid,k]=id.split('@'),c=chGet(cid);if(!c)return;const l=chLog(),i=l.findIndex(x=>x.id===id),on=i<0,n=dN(k),w=on?chWho(c,n):chBy(c,n,l[i]);on?l.push({id,by:w,at:Date.now()}):l.splice(i,1);save();
$$(`.ch[data-id="${CSS.escape(id)}"]`,view).forEach(e=>{e.classList.toggle('done',on);$('.ch-m',e).setAttribute('aria-checked',on)});
$$(`.ch-x[data-id="${CSS.escape(id)}"]`,view).forEach(e=>{e.className='ch-x '+(on?'done':n<nowN()?'miss':'open');e.setAttribute('aria-checked',on)});
const m=chToday().filter(x=>x.w===w),d=m.filter(x=>x.l).length;if(on)chSound(d-1,d===m.length&&m.some(x=>x.id===id));chPaint(on?w:null);
clearTimeout(CH.t);if(cur==='home'||CH.view==='today')CH.t=setTimeout(chSettle,on?900:350)},
chview(k){CH.view=k;CH.off=0;render()},choff(n){CH.off+=+n;render()},
chedit(id){const c=chGet(id);if(c)chSheet(c)},
chnew(i){const s=STARTERS[i];chSheet(null,{t:s?s[0]:'',w:'all',rep:s?s[1]:{k:'week',d:[new Date().getDay()]},from:key(new Date())})},
chset(v,b){const[k,x]=v.split('|'),d=chRead();if(k==='rep')d.k=x;else if(k==='mode')d.turns=x==='1';else if(k==='day'){const i=+x;d.d=d.d.includes(i)?(d.d.length>1?d.d.filter(y=>y!==i):d.d):[...d.d,i]}else if(k==='n')d.n=Math.max(1,Math.min(30,d.n+ +x));else if(k==='turn')d.turn=d.turn.includes(x)?d.turn.filter(y=>y!==x):[...d.turn,x];else d[k]=x;chBody();$(`#chb [data-id="${CSS.escape(v)}"]`)?.focus({preventScroll:true})},
chdel(){const c=chGet(CH.o);if(!c)return closeSheet();const i=S.chores.indexOf(c);S.chores=S.chores.filter(x=>x!==c);save();closeSheet();render();toast('Chore deleted','Undo',()=>{S.chores.splice(i,0,c);save();render()})}});

/* one chore */
// The form works on CH.d, a flat copy, and only turns it into a chore on Save.
function chSheet(c,s=c){const r=s.rep,t=nowN();CH.o=c?.id||null;let turn=(s.turn||[]).filter(k=>PEOPLE[k]);
// Whoever is up now goes first in the list, so what is shown is what happens next.
if(c&&turn.length){const w=chWho(c,chNext(c,t)??t),i=turn.indexOf(w);turn=[...turn.slice(i),...turn.slice(0,i)]}
CH.d={t:s.t,w:PEOPLE[s.w]?s.w:'all',turns:turn.length>1,turn,te:s.te||'time',k:r.k,d:r.d||[new Date().getDay()],n:r.n||2,u:r.u||'w',from:r.k==='once'?s.due:s.from};CH.was=JSON.stringify(CH.d);chOpen()}
function chOpen(){$('#sheet').dataset.k='ch';sheet(`${hd(CH.o?'Chore':'New chore')}<form id="chf"><label for="ch-t">Chore</label><input id="ch-t" value="${esc(CH.d.t)}" required maxlength="60" autocomplete="off" enterkeyhint="done"><div id="chb"></div><div class="row act"><button class="btn">${CH.o?'Save':'Add chore'}</button>${CH.o?'<button type="button" class="btn q" data-act="chdel">Delete</button>':''}</div></form>`);chBody();if(!CH.o&&!CH.d.t)$('#ch-t').focus()}
function chRead(){const d=CH.d;if($('#ch-t'))d.t=$('#ch-t').value.trim();if($('#ch-w'))d.w=$('#ch-w').value;if($('#ch-from')?.value)d.from=$('#ch-from').value;return d}
const chSeg=(k,v,o,n)=>`<div class="seg ch-s" role="group" aria-label="${n}">${o.map(([x,l])=>`<button type="button" class="btn ${x===v?'on':''}" aria-pressed="${x===v}" data-act="chset" data-id="${k}|${x}">${l}</button>`).join('')}</div>`;
function chBody(){const d=CH.d;$('#chb').innerHTML=`${chSeg('mode',d.turns?'1':'0',[['0','One person'],['1','Take turns']],'Who does it')}
${d.turns?`<label id="ch-tl">Tap people in the order they go</label><div class="tags" role="group" aria-labelledby="ch-tl">${S.tags.filter(t=>t.id!=='all').map(t=>{const i=d.turn.indexOf(t.id);return`<button type="button" class="tag" role="checkbox" aria-checked="${i>=0}" data-act="chset" data-id="turn|${esc(t.id)}" style="--p:${hex(t.c)};--pi:${inkFor(hex(t.c))}">${i>=0?`<b>${i+1}</b>`:''}${esc(t.name)}</button>`}).join('')}<button type="button" class="tag plain" data-act="tags">Edit tags</button></div><label>Switch</label>${chSeg('te',d.te,[['time','Every time'],['week','Every week']],'Switch')}`:whoSel('ch-w',d.w)}
<label>Repeats</label>${chSeg('k',d.k,[['once','Once'],['day','Daily'],['week','Weekly'],['every','Custom']],'Repeats')}
${d.k==='week'?`<div class="ch-ds" role="group" aria-label="Days">${wdOrder().map(i=>`<button type="button" aria-pressed="${d.d.includes(i)}" aria-label="${wdName(i,'long')}" data-act="chset" data-id="day|${i}">${wdName(i)}</button>`).join('')}</div>`:''}
${d.k==='every'?`<div class="ch-ev"><span>Every</span><button type="button" class="ib" data-act="chset" data-id="n|-1" aria-label="Fewer">${ic('minus')}</button><b aria-live="polite">${esc(d.n)}</b><button type="button" class="ib" data-act="chset" data-id="n|1" aria-label="More">${ic('plus')}</button></div>${chSeg('u',d.u,[['d','Days'],['w','Weeks'],['m','Months']],'Unit')}`:''}
<label for="ch-from">${d.k==='once'?'Day':'Starts'}</label><input id="ch-from" type="date" value="${esc(d.from)}" required><p id="ch-say"></p>`;chSay()}
// The form as a chore. Fewer than two people is not a turn.
function chMake(d){const c={t:d.t,w:d.w,rep:d.k==='week'?{k:'week',d:[...d.d].sort()}:d.k==='every'?{k:'every',n:d.n,u:d.u}:{k:d.k},from:d.from},l=d.turns?d.turn.filter(k=>PEOPLE[k]):[];if(d.k==='once')c.due=d.from;if(l.length===1)c.w=l[0];if(l.length>1)Object.assign(c,{w:'all',turn:l,te:d.te,tf:d.from});return c}
function chSay(){const p=$('#ch-say');if(!p)return;const d=chRead(),c=chMake(d),t=nowN();if(c.turn&&c.tf<nK(t))c.tf=nK(t);const n=chNext(c,t),w=n!==null&&chWho(c,n);p.textContent=d.turns&&d.turn.length<2?'Pick at least two people to take turns.':`${repSay(c)}. ${n===null?'That day has passed, so it shows as late.':`${c.rep.k==='once'?'':`Next is ${n===t?'today':n===t+1?'tomorrow':onN(n,{weekday:'long',day:'numeric',month:'short'})}. `}${c.turn?`${PEOPLE[w].name} goes first.`:w==='all'?'Anyone can do it.':`${PEOPLE[w].name} does it.`}`}`}
document.addEventListener('input',e=>{if(e.target.closest?.('#chf'))chSay()});
// The people picker is shared with the calendar, and changes without an input event.
document.addEventListener('click',e=>{if(e.target.closest?.('#chf [data-act=tagpick]'))chSay()});
// Editing tags from here keeps what was typed, the same as in an event.
function chTags(){const d=chRead();U.back=()=>{if(!PEOPLE[d.w])d.w='all';d.turn=d.turn.filter(k=>PEOPLE[k]);chOpen()};U.draft=d;tagSheet()}
document.addEventListener('submit',e=>{if(e.target.id!=='chf')return;const d=chRead();if(!d.t)return;if(d.turns&&d.turn.length<2)return toast('Pick at least two people to take turns');
const c=chMake(d),o=chGet(CH.o),t=key(new Date()),b=JSON.parse(CH.was),ch=f=>JSON.stringify(f(d))!==JSON.stringify(f(b)),rep=ch(x=>[x.k,x.d,x.n,x.u]);
if(o){
// A new schedule starts now, so past weeks do not fill up with days nobody was asked to do.
if(rep&&!ch(x=>x.from)&&c.from<t&&d.k!=='once')c.from=t;
if(c.turn)c.tf=!rep&&!ch(x=>[x.turns,x.turn,x.te,x.from])?null:c.from>t?c.from:t;
if(c.turn&&c.tf===null){c.turn=o.turn;c.tf=o.tf}
for(const k of['due','turn','te','tf','sample'])delete o[k];Object.assign(o,c)}
else{if(c.turn&&c.tf<t)c.tf=t;chores().push({id:uid(),...c})}
save();closeSheet();render();const n=chNext(c,nowN());if(!o&&cur==='chores'&&CH.view==='today'&&n>nowN())toast(`Added. First up ${n===nowN()+1?'tomorrow':onN(n,{weekday:'long',day:'numeric',month:'short'})}`)});
