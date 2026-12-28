// Apps: every area in one place. The rail holds the ones this screen wants close by, in its own order.
const AP={edit:false,drag:null,skip:0};
const allApps=()=>[...AREAS,...EXTRA,['settings','Settings','#fff']];
// Home is always first, then Settings and Apps last. Between them come the ones this screen chose, which are all that railIds holds.
const FIXED=['home','settings','apps'];
const railIds=()=>{const ok=new Set(allApps().map(a=>a[0]).filter(k=>!FIXED.includes(k)));return[...new Set(S.rail||[...AREAS.map(a=>a[0]),...S.pins||[]])].filter(k=>ok.has(k))};
const appOf=k=>allApps().find(a=>a[0]===k);
// Rail order first, then the rest. The routes and the direction screens slide in both use this.
function known(){const r=railIds();return[appOf('home'),...r.map(appOf),...allApps().filter(a=>!r.includes(a[0])&&!FIXED.includes(a[0])),appOf('settings'),['apps','Apps','#fff']]}
function rail(){const r=railIds(),at=HPS[cur]?.[2]||cur,b=(k,n,c,on,x='')=>`<button data-go="${k}" ${x} style="--c:${c}" ${on?'aria-current="page"':''}>${ic(k)}${n}</button>`;
$('#rail').innerHTML=b('home','Home','#fff',at==='home','class="hmb"')+r.map(appOf).map(([k,n,c])=>b(k,n,c,at===k)).join('')+b('settings','Settings','#fff',at==='settings','class="stb"')+b('apps','Apps','#fff',!r.includes(at)&&!['home','settings'].includes(at),'class="apb"')}

const soon=a=>/Placeholder/.test(a[3]||'');
function appTile([k,n,c,d],on){const plain=c==='#fff',e=AP.edit;return`<button class="apt ${plain?'pl':''}" data-id="${k}" ${on?'data-on':''} style="--c:${c}" ${e?`data-act="railt" aria-label="${on?`Remove ${n} from`:`Add ${n} to`} the rail"`:`data-go="${k}"`}>${ic(k)}<span>${n}${soon([k,n,c,d])?'<small>Not built yet</small>':''}</span>${e?`<i class="apm">${ic(on?'minus':'plus')}</i>`:''}</button>`}
function appsV(el){const r=railIds(),on=r.map(appOf),off=allApps().filter(a=>!r.includes(a[0])&&!FIXED.includes(a[0])),e=AP.edit;
el.innerHTML=`<div class="aps ${e?'edit':''}"><header><div><h1>${e?'Edit the rail':'Apps'}</h1>${e?'<p class="dim">Tap to add or remove. Drag to change the order. Home, Settings and Apps always stay.</p>':''}</div><button class="btn ${e?'':'q'}" data-act="apedit">${e?'Done':'Edit the rail'}</button></header>
${e?`<h2>On the rail</h2><div class="apg" id="apon">${on.map(a=>appTile(a,1)).join('')||'<p class="dim">Nothing yet.</p>'}</div>${off.length?`<h2>Not on the rail</h2><div class="apg">${off.map(a=>appTile(a)).join('')}</div>`:''}`:`<div class="apg">${[appOf('home'),...on,...off,appOf('settings')].map(a=>appTile(a)).join('')}</div>`}</div>`}
function railPut(ids){S.rail=ids;save()}
Object.assign(ACT,{apedit(){AP.edit=!AP.edit;render()},raledit(){AP.edit=true;go('apps')},
railt(k){if(FIXED.includes(k))return;const r=railIds(),was=r.includes(k);railPut(was?r.filter(x=>x!==k):[...r,k]);render();if(!was){const b=$(`#rail [data-go="${CSS.escape(k)}"]`);b?.scrollIntoView({block:'nearest',inline:'nearest'});play(b,[{opacity:0,scale:.8},{opacity:1,scale:1}])}
if(was&&!AP.edit)toast(`${appOf(k)[1]} is still in Apps`,'Undo',()=>{railPut(r);render()})}});

/* drag to reorder */
view.addEventListener('pointerdown',e=>{const t=e.target.closest('#apon .apt');if(!t||!e.isPrimary||e.button)return;AP.drag={t,x:e.clientX,y:e.clientY,l:t.offsetLeft,p:t.offsetTop,on:false,id:e.pointerId}});
addEventListener('pointermove',e=>{const d=AP.drag;if(!d||e.pointerId!==d.id)return;const x=e.clientX-d.x,y=e.clientY-d.y,t=d.t;if(!d.on){if(Math.hypot(x,y)<9)return;d.on=true;t.setPointerCapture?.(d.id);t.classList.add('up')}
const g=t.parentNode,cx=d.l+x+t.offsetWidth/2,cy=d.p+y+t.offsetHeight/2,o=[...g.children].find(o=>o!==t&&cx>o.offsetLeft&&cx<o.offsetLeft+o.offsetWidth&&cy>o.offsetTop&&cy<o.offsetTop+o.offsetHeight);
if(o){const k=[...g.children],after=k.indexOf(o)>k.indexOf(t);glide(k.filter(c=>c!==t),()=>after?o.after(t):o.before(t));railPut([...g.children].map(c=>c.dataset.id));rail()}
t.style.translate=`${d.l+x-t.offsetLeft}px ${d.p+y-t.offsetTop}px`});
const apDrop=e=>{const d=AP.drag;if(!d||e.pointerId!==d.id)return;AP.drag=null;if(!d.on)return;AP.skip=Date.now();const v=d.t.style.translate;d.t.style.translate='';d.t.classList.remove('up');play(d.t,[{translate:v},{translate:'0 0'}],{duration:260})};
addEventListener('pointerup',apDrop);addEventListener('pointercancel',apDrop);
view.addEventListener('keydown',e=>{const t=e.target.closest?.('#apon .apt'),n={ArrowLeft:-1,ArrowUp:-1,ArrowRight:1,ArrowDown:1}[e.key];if(!t||!n)return;e.preventDefault();const r=railIds(),i=r.indexOf(t.dataset.id),j=i+n;if(j<0||j>=r.length)return;[r[i],r[j]]=[r[j],r[i]];railPut(r);render();$(`#apon [data-id="${CSS.escape(t.dataset.id)}"]`)?.focus()});

/* hold anything on the rail to edit it */
{let h=0,x=0,y=0;const r=$('#rail'),off=()=>clearTimeout(h);r.addEventListener('pointerdown',e=>{if(!e.target.closest('button'))return;x=e.clientX;y=e.clientY;off();h=setTimeout(()=>{AP.skip=Date.now()+1500;navigator.vibrate?.(15);AP.edit=true;if(cur==='apps')render();else go('apps')},600)});
addEventListener('pointermove',e=>{if(Math.hypot(e.clientX-x,e.clientY-y)>10)off()});for(const v of['pointerup','pointercancel'])addEventListener(v,()=>{off();if(AP.skip>Date.now())AP.skip=Date.now()});r.addEventListener('contextmenu',e=>e.preventDefault())}
// The tap that ends a drag or a hold is not a press.
addEventListener('click',e=>{if(Date.now()-AP.skip<350){e.stopPropagation();e.preventDefault()}},true);
addEventListener('hashchange',()=>{if(location.hash!=='#apps')AP.edit=false});
