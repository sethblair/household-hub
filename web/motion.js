// Motion: one easing, short distances. Things that stay on screen glide to their new place, new things settle in, and a new area moves a few pixels into place.
const EASE='cubic-bezier(.22,.8,.24,1)',still={q:matchMedia('(prefers-reduced-motion:reduce)'),get matches(){return this.q.matches||S.motion===false}};
const play=(el,frames,o={})=>still.matches||!el?null:el.animate(frames,{duration:420,easing:EASE,fill:'backwards',...o});
const MV={cur:null,sig:'',kept:'.bk[data-k],.ev[data-id],.todo,.rem h2,.nl .n,.tmr,.ph,.apt',pills:['#rail [aria-current]','.lists .l[aria-current]','.nl .n[aria-current]','.hs-r .l[aria-current]'],scrolls:'.wk,.rem,.nl,.hl,.lists,.skp,.ed,.tmg,.aps'};
const mvId=e=>e.dataset.k||e.dataset.id||$('[data-id]',e)?.dataset.id||(e.tagName==='H2'?e.textContent:'');
// What the area is showing. When this changes the content is a new page, so it slides instead of rearranging.
const mvSig=()=>({calendar:U.cal,home:H.view,reminders:U.list,notes:U.note,house:typeof HS==='undefined'?'':HS.room,chores:typeof CH==='undefined'?'':CH.view+CH.off}[cur]||'');
const mvRects=()=>{const m=new Map;$$(MV.kept,view).forEach(e=>{const id=mvId(e),b=e.closest('.bk'),o=(b&&b!==e?b:view).getBoundingClientRect(),r=e.getBoundingClientRect();if(id)m.set(e.classList[0]+id,{x:r.left-o.left,y:r.top-o.top,w:r.width,h:r.height,r,e,done:e.classList.contains('done')})});return m};
const mvPills=()=>{const l=MV.pills.map(q=>[q,$(q)]);$$('.seg',view).forEach((s,i)=>l.push(['seg'+i,$('.on',s)]));return new Map(l.filter(x=>x[1]).map(([q,e])=>{const s=getComputedStyle(e,'::before');return[q,{e,r:e.getBoundingClientRect(),c:s.backgroundColor}]}))};

function motionBefore(){if(still.matches||MV.cur===null)return null;
const m={cur:MV.cur,sig:MV.sig,off:MV.off,pills:mvPills(),rects:MV.cur===cur?mvRects():null,scroll:MV.cur!==cur?[]:$$(MV.scrolls,view).map(e=>e.scrollTop)};
return m}

function motionAfter(m){MV.cur=cur;MV.sig=mvSig();MV.off=U.off;
if(still.matches)return;
if(!m){settle();return}
slidePills(m);
if(m.cur!==cur){// One short move of the whole page. Nothing fades and nothing of the old page is kept, so the tablet has one picture to draw, not three.
const ks=known().map(a=>a[0]),d=ks.indexOf(cur)<ks.indexOf(m.cur)?-1:1,to=innerHeight>innerWidth?`${14*d}px 0`:`0 ${14*d}px`;
if(cur!=='weather')play(view.firstElementChild,[{translate:to},{translate:'0 0'}],{duration:220});return}
if(m.sig===MV.sig)$$(MV.scrolls,view).forEach((e,i)=>{if(m.scroll[i]&&!e.matches('.wk'))e.scrollTop=m.scroll[i]});
if((cur==='calendar'&&m.off!==U.off)||m.sig!==MV.sig){const d=cur==='calendar'&&m.off!==U.off&&m.sig===MV.sig?(U.off>m.off?1:-1)*36:0,q={calendar:'.wk,.mo',home:'.k-calendar .wk,.k-calendar .mo',reminders:'.rem',notes:'.ed',house:'.hs-d',chores:'.ch-v,.ch-l'}[cur];
play($(q,view),[{opacity:0,translate:d?`${d}px 0`:'0 10px'},{opacity:1,translate:'0 0'}]);if(cur!=='notes')return}
rearrange(m.rects)}

// First look at the home screen: the blocks arrive one after another.
function settle(from='0 18px'){$$('.bk',view).forEach((b,i)=>play(b,[{opacity:0,translate:from},{opacity:1,translate:'0 0'}],{duration:520,delay:90+i*45}))}

function rearrange(old){const now=mvRects();let n=0;now.forEach((b,k)=>{const a=old.get(k),e=b.e,tm=e.matches('.tmr');if(!a){play(e,tm?[{opacity:0,translate:'45% 0'},{opacity:1,translate:'0 0'}]:[{opacity:0,translate:'0 12px',scale:.97},{opacity:1,translate:'0 0',scale:1}],{duration:tm?560:420,delay:Math.min(n++,6)*30});return}
const x=a.x-b.x,y=a.y-b.y;
if(tm&&(Math.abs(a.w-b.w)>1||Math.abs(a.h-b.h)>1))play(e,[{translate:`${x}px ${y}px`,width:a.w+'px',height:a.h+'px'},{translate:'0 0',width:b.w+'px',height:b.h+'px'}],{duration:560});
else if(Math.abs(x)>1||Math.abs(y)>1)play(e,[{translate:`${x}px ${y}px`},{translate:'0 0'}],{duration:460});
if(b.done!==a.done)play($('.chk',e),[{scale:.72},{scale:1.12,offset:.55},{scale:1}],{duration:380})});
// Something that was removed fades where it stood.
const gone=[...old].filter(([k,a])=>!now.has(k)&&a.w);if(gone.length>3)return;const v=view.getBoundingClientRect();
gone.forEach(([,a])=>{const r=a.r;if(r.top<v.top||r.bottom>v.bottom+1||r.height>v.height*.98&&!a.e.matches('.tmr'))return;const g=a.e;g.removeAttribute('data-id');g.classList.add('ghost');g.inert=true;g.style.cssText+=`;left:${r.left}px;top:${r.top}px;width:${r.width}px;height:${r.height}px;transform:none`;document.body.append(g);const an=play(g,[{opacity:1,scale:1},{opacity:0,scale:.96}],{duration:240,easing:'ease-out',fill:'forwards'});if(an)an.onfinish=an.oncancel=()=>g.remove();else g.remove()})}

// The highlight behind the chosen tab slides from the old choice to the new one.
function slidePills(m){mvPills().forEach((b,q)=>{const a=m.pills.get(q);if(!a||(q!=='#rail [aria-current]'&&m.cur!==cur))return;const x=a.r.left-b.r.left,y=a.r.top-b.r.top;if(Math.abs(x)+Math.abs(y)<2)return;
// On the rail every button is the same size, so only its place changes and the page behind is never laid out again.
if(q==='#rail [aria-current]'&&Math.abs(a.r.width-b.r.width)<2){play(b.e,[{translate:'0 0'},{translate:'0 0'}],{duration:240});return b.e.animate([{transform:`translate(${x}px,${y}px)`},{transform:'none'}],{duration:240,easing:EASE,pseudoElement:'::before'})}
play(b.e,[{translate:'0 0'},{translate:'0 0'}]);b.e.animate([{transform:`translate(${x}px,${y}px)`,width:a.r.width+'px',height:a.r.height+'px',backgroundColor:a.c},{transform:'none',width:b.r.width+'px',height:b.r.height+'px',backgroundColor:b.c}],{duration:420,easing:EASE,pseudoElement:'::before'});
const o=[...b.e.parentNode.children].find(e=>e!==b.e&&e.matches('button'));if(o)play(b.e,[{color:getComputedStyle(o).color},{}],{duration:300})})}

// Move things with a function, then let everything else glide to its new place.
function glide(els,fn){const a=els.map(e=>e.getBoundingClientRect());fn();els.forEach((e,i)=>{const r=e.getBoundingClientRect(),x=a[i].left-r.left,y=a[i].top-r.top;if(Math.abs(x)+Math.abs(y)>1)play(e,[{translate:`${x}px ${y}px`},{translate:'0 0'}],{duration:300})})}
