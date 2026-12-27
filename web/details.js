// Event details. Tapping an event opens them beside the calendar, so the calendar and the weather stay in view.
// On a narrow or upright screen, where there is no room beside the calendar, the same details open in the side panel.
// D: the event shown, the area it was opened in, and whether its time is being moved.
let D=null,dT;
Object.assign(ICON,{clock:'M12 3.500a8.500 8.500 0 1 0 0 17 8.500 8.500 0 0 0 0-17zM12 7.500V12l3 2',pin:'M12 21s6.500-6 6.500-11a6.500 6.500 0 0 0-13 0c0 5 6.500 11 6.500 11zM12 12.300a2.300 2.300 0 1 0 0-4.600 2.300 2.300 0 0 0 0 4.600z'});
const dDay=k=>{const n=daysApart(key(day()),k),d=unkey(k);return n===0?'Today':n===1?'Tomorrow':n===-1?'Yesterday':fmt(d,{weekday:'long',month:'long',day:'numeric'})};
// "10:15 to 11:30 AM", or both halves when it runs past noon.
const dSpan=e=>{const a=clock(e.s),b=clock(e.e%1440),x=a.match(/ [AP]M$/)?.[0];return`${x&&b.endsWith(x)?a.slice(0,-3):a} to ${b}`};
// Where the details go on the home screen: the widest side of the calendar, under the weather if that leaves enough room.
function dPlace(){if(homeMode()!=='l')return null;const v=hNow(),c=v.find(b=>b.k==='calendar');if(!c)return null;const r=6-c.x-c.w,x=r>=c.x?c.x+c.w:0,w=Math.max(r,c.x);if(w<2)return null;
let y=c.y,h=c.h;const wx=v.find(b=>b.k==='weather'&&b.x>=x&&b.x+b.w<=x+w&&b.y===y);if(wx&&h-wx.h>=4){y+=wx.h;h-=wx.h}return h<4?null:{x,y,w,h}}
const dBeside=()=>cur==='home'?!!dPlace():cur==='calendar'&&innerWidth>innerHeight&&view.clientWidth>=1000;

function dHtml(e){const all=e.all,f=!all&&!past(e)&&S.evwx!=='off'&&evFc(e),p=tagOf(e),ro=e.ro,st=(a,l,t)=>`<div class="dt-s"><button class="ib" data-act="dstep" data-id="${a}-" aria-label="Earlier ${l}">${ic('left')}</button><b>${t}</b><button class="ib" data-act="dstep" data-id="${a}+" aria-label="Later ${l}">${ic('right')}</button></div>`;
return`<div class="dt-h"><h2>${esc(e.t)}</h2><button class="ib" data-act="dclose" aria-label="Close details">${ic('x')}</button></div>
<div class="dt-b"><p class="dt-r">${ic('clock')}<span>${all?'All day':dSpan(e)}<small>${dDay(e.day)}</small></span></p>
<p class="dt-r"><i style="background:${colOf(e)}"></i><span>${esc(p.name)}</span></p>
${f?`<p class="dt-r">${ic(f.kind)}<span>${T(f.t)}, ${KWORD[f.kind]}${f.p>=20?`<small>${f.p}% chance of ${f.kind==='snow'?'snow':'rain'}</small>`:''}</span></p>`:''}
${e.p?`<p class="dt-r">${ic('pin')}<span>${esc(e.p)}</span></p>`:''}
${e.n?`<p class="dt-n">${esc(e.n)}</p>`:''}${e.rep?'<p class="dim small dt-ro">This event repeats.</p>':''}${ro?`<p class="dim small dt-ro">${RO[ro]||RO.locked}</p>`:''}</div>
<div class="dt-f">${D.move?`${st('d','day',fmt(unkey(e.day),{weekday:'short',month:'short',day:'numeric'}))}${all?'':st('t','time',clock(e.s))}<button class="btn" data-act="dmoved">Done</button>`:`<button class="btn" data-act="dedit">${ro?'Change tag or color':'Edit'}</button>${ro||e.rep?'':'<button class="btn q" data-act="dmove">Move</button>'}`}</div>`}

function dMark(){$$('.ev.sel,.ad.sel',view).forEach(x=>x.classList.remove('sel'));if(D)$$(`.ev[data-id="${CSS.escape(D.id)}"],.ad[data-id="${CSS.escape(D.id)}"]`,view).forEach(x=>x.classList.add('sel'))}
// Puts the details on the screen as it is now. Runs after every render, so they follow any change to the event.
function dPaint(fresh){const e=D&&find(S.events,D.id);if(D&&(!e||D.at!==cur||H.edit))D=null;
const old=$('.dt',view);$$('.dt-hid',view).forEach(x=>{x.classList.remove('dt-hid');x.inert=false});
if(!D||D.sheet||!dBeside()){old?.remove();dMark();if(D&&!D.sheet)D=null;if(!D)dMark();return}
const s=old||document.createElement('section');s.className='dt';s.setAttribute('aria-label','Event details');s.innerHTML=`<div class="bi">${dHtml(e)}</div>`;
if(cur==='home'){const a=dPlace(),g=$('.grid',view);s.style.gridArea=area(a);if(!old)g.append(s);hNow().filter(b=>b.k!=='calendar'&&hits(a,b)).forEach(b=>{const x=$(`.bk[data-k="${CSS.escape(b.k)}"]`,g);x.classList.add('dt-hid');x.inert=true})}
else if(!old)view.append(s);
dMark();if(fresh)play(s.firstChild,[{opacity:0,translate:'20px 0'},{opacity:1,translate:'0 0'}],{duration:360})}

function details(e,keys){if(!e)return;const was=D;if(D&&D.id===e.id&&!D.sheet)return dClose();
if(!$('#sheet').hidden)closeSheet();D={id:e.id,at:cur};
if(!H.edit&&dBeside()){dPaint(!was);dIdle();if(keys)$('.dt .ib',view)?.focus();return}
D.sheet=true;$('#sheet').dataset.k='dt';sheet(`<div class="dts">${dHtml(e)}</div>`);dMark()}
function dClose(){if(!D)return;if(D.sheet)return closeSheet();const e=D.id;D=null;const back=$$('.dt-hid',view);dPaint();back.forEach(b=>play(b,[{opacity:0},{opacity:1}],{duration:260}));$(`.ev[data-id="${CSS.escape(e)}"]`,view)?.focus({preventScroll:true})}
// Nobody closes a panel on a wall. After two quiet minutes the home screen comes back by itself.
const dIdle=()=>{clearTimeout(dT);if(D&&!D.sheet)dT=setTimeout(()=>$('#sheet').hidden?dClose():dIdle(),120000)};
addEventListener('pointerdown',dIdle,true);

function dRedraw(){const y=view.scrollTop;if(D.sheet){render();if(D)$('#sheet .dts').innerHTML=dHtml(find(S.events,D.id))}else render();view.scrollTop=y}
Object.assign(ACT,{details:id=>details(find(S.events,id)),dclose:dClose,
dedit(){const e=find(S.events,D?.id);if(!e)return;if(D.sheet)D=null;eventSheet(e)},
dmove(){const e=find(S.events,D.id);D.move=[e.day,e.s,e.e];dRedraw()},
dstep(a){const e=find(S.events,D.id),n=a[1]==='+'?1:-1,L=e.e-e.s;if(a[0]==='d')e.day=key(day(n,unkey(e.day)));else{e.s=Math.max(0,Math.min(1440-L,e.s+n*15));e.e=e.s+L}save();dRedraw();$(`.dt [data-id="${CSS.escape(a)}"],.dts [data-id="${CSS.escape(a)}"]`)?.focus({preventScroll:true})},
dmoved(){const e=find(S.events,D.id),o=D.move;D.move=null;dRedraw();if(o[0]!==e.day||o[1]!==e.s)toast(`Moved to ${fmt(unkey(e.day),{weekday:'long'})}${e.all?'':', '+clock(e.s)}`,'Undo',()=>{[e.day,e.s,e.e]=o;save();render()})}});
addEventListener('keydown',e=>{if(e.key==='Escape'&&D&&!D.sheet&&$('#sheet').hidden&&$('#viewer').hidden)dClose()});
// The details follow every redraw, and end when the side panel they are in closes.
{const r=render,c=closeSheet;render=function(){r();dPaint()};closeSheet=function(){c();if(D?.sheet){D=null;dMark()}}}
