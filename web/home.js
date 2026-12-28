// Home screen: a grid of blocks the person can add, remove, move and resize.
// BLOCKS: name, usual width and height, smallest width and height.
const BLOCKS={calendar:['Calendar',4,6,2,3],weather:['Weather',2,2,1,1],reminders:['Reminders',2,2,1,2],photos:['Photos',1,2,1,1],board:['Board',1,2,1,1],notes:['Notes',2,2,1,1],meals:['Tonight’s dinner',2,1,1,1],timer:['Timer',1,1,1,1],apps:['Apps',1,2,1,1]};
const HOME0=['calendar','weather','reminders','photos','apps'];
const homeReset=()=>HOME0.map(k=>({k,w:BLOCKS[k][1],h:BLOCKS[k][2]}));
const H={edit:false,view:'3',top:null,sel:null,held:0};
// The home calendar keeps the present a little below its top edge. Scrolling it by hand holds it still until nobody has touched the screen for three minutes.
const hNowTop=()=>Math.max(0,minNow()-75);
function hFollow(){if(cur!=='home'||H.edit||D||document.hidden||!$('#sheet').hidden)return;const wk=$('.k-calendar .wk',view);if(!wk||$('.ev.drag',wk))return;
if(H.held){if(Date.now()-Math.max(H.held,SVR.at)<18e4)return;H.held=0;H.top=null}
const to=Math.min(hNowTop(),wk.scrollHeight-wk.clientHeight);if(Math.abs(wk.scrollTop-to)>=1)wk.scrollTo({top:to,behavior:still.matches||svOn()?'auto':'smooth'})}

const BODY={
calendar(el,b){const t=new Date(),mo=moonInfo(t),N=H.view==='7'?7:+H.view||1,vis=mine;
el.innerHTML=`<header class="hcal"><h1>${fmt(t,{weekday:'long',month:'long',day:'numeric'})}</h1><button class="mnow" data-act="moon" aria-label="Moon tonight: ${mo.n}">${moonSvg(mo.p,30)}<span>${mo.n}</span></button><button class="ib" data-act="arrange" aria-label="Arrange home">${ic('more')}</button>
<form class="cap" id="cap"><input id="capi" aria-label="Add something" placeholder="Try “Haircut tomorrow at 3pm”" autocomplete="off"><button class="ib" aria-label="Add">${ic('plus')}</button></form>
<div class="seg">${[['1','Day'],['3','3 days'],['7','Week'],['m','Month']].map(([k,l])=>`<button class="btn ${H.view===k?'on':''}" data-act="hview" data-id="${k}">${l}</button>`).join('')}</div></header>`;
if(H.view==='m'){el.insertAdjacentHTML('beforeend',briefRow()+monthGrid(new Date(t.getFullYear(),t.getMonth(),1),vis));moWatch.observe($('.mo',el));return}
el.insertAdjacentHTML('beforeend',briefRow()+weekGrid(H.view==='7'?day(-(t.getDay()-WS+7)%7):day(),N,vis));
const wk=$('.wk',el);if(H.top==null)H.held=0;wk.scrollTop=H.top??hNowTop();for(const n of['pointerdown','wheel','keydown'])wk.addEventListener(n,()=>{H.held=Date.now()},{passive:true});wk.onscroll=()=>{if(wk.isConnected&&H.held)H.top=wk.scrollTop};evFit(wk);dragEvents(wk)},
weather(el){wxHome?.destroy();wxHome=WeatherHome.mount(el,{...wlBlock(),onOpen:()=>H.edit||go('weather')})},
reminders(el){const k=key(new Date()),v=S.todos.filter(r=>mine(r)&&(r.done?r.at>Date.now()-6e4:r.due&&r.due<=k));el.innerHTML=`<button class="link" data-go="reminders"><h2>To do today</h2>${ic('right')}</button><div class="hl">${v.map(todo).join('')||'<p class="dim">Nothing left for today.</p>'}</div>`},
photos(el){const v=photos(),p=v[Math.floor(Date.now()/36e5)%v.length];el.innerHTML=`<button class="h-photo" data-act="photo" data-id="${esc(p.id)}" aria-label="Open photo">${pic(p)}<span class="capt">${esc(p.t)}</span></button>`},
board(el){el.innerHTML=`<button class="h-board" data-go="board" aria-label="Open the whiteboard"><canvas></canvas><span class="link"><h2>${esc(board().t)}</h2></span></button>`;thumb($('canvas',el),board())},
notes(el){const n=[...S.notes].sort((a,b)=>b.at-a.at)[0];el.innerHTML=n?`<button class="h-note" data-act="note" data-id="${esc(n.id)}"><h2>${esc(n.t||'Untitled')}</h2><p>${esc(plain(n.b))}</p></button>`:`<button class="h-note" data-act="newnote"><h2>Write a note</h2></button>`},
meals(el){el.innerHTML=`<button class="h-note" style="background:#b9e3a5" data-act="open" data-id="meals"><span>Dinner tonight</span><h2>${esc(dinner()||'Nothing planned')}</h2></button>`},
// Shortcuts to the apps that are not on the rail, as many as fit. Sleep, which starts the screensaver, and the way to all apps always stay. A block with one place only has the way to all apps.
apps(el){const w=el.clientWidth-10,h=el.clientHeight-10,n=Math.max(1,Math.floor(w/82)),m=Math.max(1,Math.floor(h/62)),z=n*m>1?1:0,v=blockIds().slice(0,H.fit=n*m-1-z).map(appOf),q=v.length+z,k=Math.min(n,q+1);
el.innerHTML=`<div class="h-apps" style="--n:${k}">${v.map(([k,n,c])=>`<button class="${c==='#fff'?'pl':''}" data-go="${k}" style="--c:${c}">${ic(k)}${n}</button>`).join('')}${z?`<button class="slp" data-act="svtry" aria-label="Sleep. Starts the screensaver.">${ic('sleep')}Sleep</button>`:''}<button class="all" style="grid-column:span ${k-q%k}" data-go="apps">${ic('apps')}All apps</button></div>`},
timer(el){el.innerHTML=`<button class="h-note" style="background:var(--hot)" data-act="open" data-id="timer"><span>Timer</span><b class="tmm"></b></button>`;tShow()}};

/* layout: every block has a place on a 6-wide grid, kept apart for landscape (l), portrait (p) and phones (m, 2 wide) */
const homeMode=()=>view.clientWidth<620?'m':innerWidth>innerHeight?'l':'p';
const cols=()=>homeMode()==='m'?2:6;
const hMin=(k,m)=>{const[, , ,w,h]=BLOCKS[k];return[m==='m'?1:m==='p'?Math.max(k==='calendar'?4:2,w):w,h]};
const hits=(a,b)=>a.x<b.x+b.w&&b.x<a.x+a.w&&a.y<b.y+b.h&&b.y<a.y+a.h;
// Blocks rise until something is in the way, so the grid never has empty rows.
function hPack(v){const out=[];v.sort((a,b)=>a.y-b.y||a.x-b.x).forEach(b=>{while(out.some(o=>hits(o,b)))b.y++;while(b.y>0&&!out.some(o=>hits(o,{...b,y:b.y-1})))b.y--;out.push(b)});return out}
// A saved layout can come from another screen, so nothing in it is trusted: only known blocks, once each, with whole numbers that fit the grid. A place that does not fit is dropped and found again.
const whole=(v,lo,hi)=>Number.isInteger(v)&&v>=lo&&v<=hi;
function hFix(v){if(!Array.isArray(v))return homeReset();const seen=new Set;return v.flatMap(b=>{if(typeof b?.k!=='string'||!Object.hasOwn(BLOCKS,b.k)||seen.has(b.k))return[];seen.add(b.k);
const[,w,h]=BLOCKS[b.k],o={k:b.k,w:whole(b.w,1,6)?b.w:w,h:whole(b.h,1,12)?b.h:h};for(const m of['l','p','m']){const q=b[m],n=m==='m'?2:6;if(q&&whole(q.w,1,n)&&whole(q.h,1,12)&&whole(q.x,0,n-q.w)&&whole(q.y,0,200))o[m]={x:q.x,y:q.y,w:q.w,h:q.h}}return[o]})}
function hPlace(){S.home=hFix(S.home);const m=homeMode(),n=cols(),done=S.home.filter(b=>b[m]).map(b=>b[m]);
S.home.forEach(b=>{if(b[m])return;const s={x:0,y:0,w:m==='m'?2:m==='p'?(b.w>=3?6:3):b.w,h:b.h};find:for(;;s.y++)for(s.x=0;s.x<=n-s.w;s.x++)if(!done.some(o=>hits(o,s)))break find;b[m]=s;done.push(s)});return m}
// Puts one block somewhere or gives it a new size. Others make room: beside it they get narrower if they can, otherwise they move.
function hTry(base,k,to,sizing){const m=homeMode(),v=base.map(b=>({...b})),me=v.find(b=>b.k===k),rest=v.filter(b=>b!==me);Object.assign(me,to);
rest.filter(o=>hits(me,o)).forEach(o=>{if(sizing){const w=hMin(o.k,m)[0],l=me.x-o.x,r=o.x+o.w-me.x-me.w;if(l>=w&&l>=r){o.w=l;return}if(r>=w){o.x=me.x+me.w;o.w=r;return}}
else{const up={...o,y:Math.max(0,me.y-o.h)};if(!hits(me,up)&&!rest.some(q=>q!==o&&hits(q,up))){o.y=up.y;return}}
o.y=me.y+me.h});return hPack(v)}
const hNow=()=>{const m=hPlace();return S.home.map(b=>({k:b.k,...b[m]}))};
const hKeep=v=>{const m=homeMode();v.forEach(({k,...g})=>S.home.find(b=>b.k===k)[m]=g);S.home.sort((a,b)=>a[m].y-b[m].y||a[m].x-b[m].x)};
const area=b=>`${b.y+1}/${b.x+1}/span ${b.h}/span ${b.w}`;

function homeV(el){const m=hPlace(),n=cols(),e=H.edit,s=e&&S.home.find(b=>b.k===H.sel),nm=k=>BLOCKS[k][0];
const step=(a,l,v)=>`<div class="hst" role="group" aria-label="${l}"><span>${l}</span><button class="ib" data-act="hsize" data-id="${a}-" aria-label="Less ${l.toLowerCase()}">${ic('minus')}</button><b>${v}</b><button class="ib" data-act="hsize" data-id="${a}+" aria-label="More ${l.toLowerCase()}">${ic('plus')}</button></div>`;
el.innerHTML=`${e?`<div class="hbar"><div class="hbs">${s?`<h2>${nm(s.k)}</h2>${m==='m'?'':step('w','Width',s[m].w)}${step('h','Height',s[m].h)}${s.k==='apps'?'<button class="btn q" data-act="apblock">Order of apps</button>':''}<button class="ib" data-act="hdel" data-id="${s.k}" aria-label="Remove ${nm(s.k)}">${ic('trash')}</button>`:'<h2>Arrange home</h2><span>Drag a block to move it. Pull an edge to resize it.</span>'}</div><button class="btn q" data-act="haddsheet">${ic('plus')}Add</button><button class="btn q" data-act="hreset">Reset</button><button class="btn hot" data-act="arrange">Done</button></div>`:''}
<div class="grid ${e?'edit':''} ${H.was?'again':''}" style="--cols:${n}">${S.home.map(b=>`<section class="bk k-${b.k}" data-k="${b.k}" style="grid-area:${area(b[m])}"><div class="bi"></div>${e?`<div class="cover ${b===s?'sel':''}" tabindex="0" role="group" aria-label="${nm(b.k)}, ${b[m].w} wide, ${b[m].h} high. Arrow keys move it, Shift and arrow keys resize it."><b>${nm(b.k)}<small>${b[m].w} × ${b[m].h}</small></b>${m==='m'?'':'<i class="hg" data-e="l"></i><i class="hg" data-e="r"></i>'}<i class="hg" data-e="b"></i>${m==='m'?'':'<i class="hg" data-e="bl"></i><i class="hg" data-e="br"></i>'}</div>`:''}</section>`).join('')}
${S.home.length?'':`<div class="pad" style="grid-column:1/-1;grid-row:span 3"><h1>Your home is empty</h1><p style="margin:8px 0 16px">Add the blocks you want to see here.</p><button class="btn" data-act="${e?'haddsheet':'arrange'}">Add blocks</button></div>`}</div>`;
fill(el);H.was=e;if(e)arrange($('.grid',el));
return()=>{if(homeMode()!==m)render();else if($('.k-board canvas'))thumb($('.k-board canvas'),board())}}
const fill=el=>$$('.bk',el).forEach(s=>{const b=S.home.find(b=>b.k===s.dataset.k);BODY[s.dataset.k]($('.bi',s),{...b,...b[homeMode()]})});

const hCommit=()=>{save();const y=view.scrollTop;render();view.scrollTop=y};
function hSize(k,dw,dh){const m=homeMode(),n=cols(),base=hNow(),b=base.find(b=>b.k===k),[mw,mh]=hMin(k,m),w=Math.max(mw,Math.min(n,b.w+dw)),h=Math.max(mh,Math.min(12,b.h+dh));hKeep(hTry(base,k,{w,h,x:Math.min(b.x,n-w)},1));hCommit()}
function hAddSheet(){const v=Object.keys(BLOCKS).filter(k=>!S.home.some(b=>b.k===k));sheet(`${hd('Add to home')}${v.length?`<div class="apg hadd">${v.map(k=>{const c=appOf(k)?.[2]||'#fff';return`<button class="apt ${c==='#fff'?'pl':''}" data-act="hadd" data-id="${k}" style="--c:${c}">${ic(k)}<span>${BLOCKS[k][0]}</span></button>`}).join('')}</div>`:'<p class="dim">Everything is already on your home screen.</p>'}`)}

function arrange(g){let d=null,raf=0;const sec=k=>$(`[data-k="${CSS.escape(k)}"]`,g),slot=document.createElement('div');slot.className='slot';slot.hidden=true;g.append(slot);
const cell=()=>[g.clientWidth/cols(),parseFloat(getComputedStyle(g).gridAutoRows)];
const show=v=>{const s=JSON.stringify(v);if(s===d.shown)return;d.shown=s;d.v=v;glide($$('.bk',g).filter(x=>x!==d.s),()=>v.forEach(b=>{sec(b.k).style.gridArea=area(b);$('.cover small',sec(b.k)).textContent=`${b.w} × ${b.h}`}));slot.style.gridArea=area(v.find(b=>b.k===d.k))};
const move=()=>{const[cw,rh]=cell(),r=g.getBoundingClientRect(),n=cols(),o=d.o,px=d.px-r.left,py=d.py-r.top;let x=o.x*cw,y=o.y*rh,w=o.w*cw,h=o.h*rh;
if(!d.e){x=px-d.dx;y=py-d.dy;const t={x:Math.max(0,Math.min(n-o.w,Math.round(x/cw))),y:Math.max(0,Math.round(y/rh))};show(hTry(d.base,d.k,t))}
else{const[mw,mh]=hMin(d.k,homeMode()),dx=px-d.dx,dy=py-d.dy;if(/r/.test(d.e))w=Math.max(mw*cw*.8,Math.min((n-o.x)*cw,w+dx));if(/l/.test(d.e)){const k=Math.max(-x,Math.min(w-mw*cw*.8,dx));x+=k;w-=k}if(/b/.test(d.e))h=Math.max(mh*rh*.8,Math.min(12*rh,h+dy));
const W=Math.max(mw,Math.min(n,Math.round(w/cw))),R=o.x+o.w;show(hTry(d.base,d.k,{w:W,h:Math.max(mh,Math.min(12,Math.round(h/rh))),x:/l/.test(d.e)?R-W:o.x},1));d.s.style.width=w+'px';d.s.style.height=h+'px'}
const at=d.v.find(b=>b.k===d.k);d.s.style.transform=`translate(${x-at.x*cw}px,${y-at.y*rh}px)`};
// Near the top or bottom the screen scrolls along.
const roll=()=>{if(!d?.on)return;const r=view.getBoundingClientRect(),q=d.py<r.top+110&&d.py<d.y0?d.py-r.top-110:d.py>r.bottom-70&&d.py>d.y0?d.py-r.bottom+70:0;if(q){const y=view.scrollTop;view.scrollTop+=Math.max(-14,Math.min(14,q/5));if(view.scrollTop!==y)move()}raf=requestAnimationFrame(roll)};
g.addEventListener('pointerdown',e=>{const c=e.target.closest('.cover');if(!c||d||e.button)return;const s=c.parentNode,k=s.dataset.k,r=g.getBoundingClientRect(),base=hNow(),o=base.find(b=>b.k===k),[cw,rh]=cell(),E=e.target.closest('.hg')?.dataset.e;g.setPointerCapture(e.pointerId);
d={s,k,base,o,e:E,id:e.pointerId,x0:e.clientX,y0:e.clientY,px:e.clientX,py:e.clientY,dx:e.clientX-r.left-(E?0:o.x*cw),dy:e.clientY-r.top-(E?0:o.y*rh)}});
g.addEventListener('pointermove',e=>{if(!d||e.pointerId!==d.id)return;d.px=e.clientX;d.py=e.clientY;if(!d.on){if(Math.hypot(d.px-d.x0,d.py-d.y0)<7)return;d.on=1;d.s.classList.add('held');slot.hidden=false;roll()}move()});
const up=e=>{if(!d||e.pointerId!==d.id)return;cancelAnimationFrame(raf);const q=d;d=null;slot.hidden=true;H.sel=q.on||H.sel!==q.k?q.k:null;if(q.on&&e.type==='pointerup')hKeep(q.v);hCommit()};g.addEventListener('pointerup',up);g.addEventListener('pointercancel',up);
g.addEventListener('keydown',e=>{const c=e.target.closest('.cover'),v={ArrowRight:[1,0],ArrowLeft:[-1,0],ArrowDown:[0,1],ArrowUp:[0,-1]}[e.key];if(!c||!v)return;e.preventDefault();const k=c.parentNode.dataset.k;H.sel=k;
if(e.shiftKey)hSize(k,v[0],v[1]);else{const base=hNow(),b=base.find(b=>b.k===k);hKeep(hTry(base,k,{x:Math.max(0,Math.min(cols()-b.w,b.x+v[0])),y:Math.max(0,b.y+(v[1]>0?b.h:v[1]))}));hCommit()}$(`[data-k="${CSS.escape(k)}"] .cover`)?.focus()})}
