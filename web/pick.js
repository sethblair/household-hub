// Our own date and time pickers. A browser leaves these to the device, and a wall tablet may have none that opens.
// Tapping a date or time field opens a panel right under it. Typing in the field with a real keyboard still works.
const PK={el:null,m:null},pkQ='input[type=time],input[type=date]',pkOk=e=>e.matches?.(pkQ)&&!e.disabled;
const pkMin=e=>{const v=/^(\d+):(\d+)/.exec(e.value);return v?+v[1]*60+ +v[2]:null};
function pkClose(){$('.pk')?.remove();if(PK.el){PK.el.classList.remove('pk-on');PK.el.removeAttribute('aria-expanded')}PK.el=null}
function pkOpen(e){pkClose();PK.el=e;PK.m=e.type==='date'?unkey(e.value||key(new Date())):null;e.classList.add('pk-on');e.setAttribute('aria-expanded','true');
const p=document.createElement('div');p.className='pk';p.setAttribute('role','group');p.setAttribute('aria-label',$(`label[for="${CSS.escape(e.id)}"]`)?.textContent||'Choose');(e.closest('.two')||e).after(p);pkDraw();p.scrollIntoView({block:'nearest',behavior:still.matches?'auto':'smooth'})}
function pkSet(v){const e=PK.el;e.value=v;for(const n of['input','change'])e.dispatchEvent(new Event(n,{bubbles:true}));if(PK.el)pkDraw()}
const pkB=(v,l,on,x='')=>`<button type="button" data-pk="${v}" aria-pressed="${!!on}" ${x}>${l}</button>`;
function pkDraw(){const e=PK.el,p=$('.pk');if(!e||!p)return;
if(e.type==='time'){const v=pkMin(e)??540,h=v/60|0,m=v%60,pm=h>=12;
p.innerHTML=`<div class="pk-h ${h24?'h24':''}">${Array.from({length:h24?24:12},(_,i)=>h24?pkB('h'+i,pad(i),i===h):pkB('h'+(i+(pm?12:0)),i||12,i===h%12,`aria-label="${i||12} ${pm?'PM':'AM'}"`)).join('')}</div>
${h24?'':`<div class="seg pk-ap">${['AM','PM'].map((n,i)=>`<button type="button" class="btn ${pm==!!i?'on':''}" data-pk="a${i}" aria-pressed="${pm==!!i}">${n}</button>`).join('')}</div>`}
<div class="pk-m">${Array.from({length:12},(_,i)=>pkB('m'+i*5,':'+pad(i*5),i*5===m,`aria-label="${i*5} minutes past"`)).join('')}</div>
<div class="pk-f">${pkB('-1','1 min earlier')}${pkB('+1','1 min later')}<button type="button" class="btn" data-pk="x">Done</button></div>`;return}
const M=PK.m,first=new Date(M.getFullYear(),M.getMonth(),1),lead=(first.getDay()-WS+7)%7,n=new Date(M.getFullYear(),M.getMonth()+1,0).getDate(),st=day(-lead,first),now=key(new Date());
p.innerHTML=`<div class="pk-t"><button type="button" class="ib" data-pk="p" aria-label="Earlier month">${ic('left')}</button><b>${fmt(M,{month:'long',year:'numeric'})}</b><button type="button" class="ib" data-pk="n" aria-label="Later month">${ic('right')}</button></div>
<div class="pk-d">${Array.from({length:7},(_,i)=>`<span>${fmt(day(i,st),{weekday:'narrow'})}</span>`).join('')}${Array.from({length:Math.ceil((lead+n)/7)*7},(_,i)=>{const d=day(i,st),k=key(d);return pkB('d'+k,d.getDate(),k===e.value,`class="${d.getMonth()!==M.getMonth()?'out ':''}${k===now?'now':''}" aria-label="${fmt(d,{weekday:'long',month:'long',day:'numeric'})}"`)}).join('')}</div>
<div class="pk-f">${pkB('d'+now,'Today')}${e.required?'':pkB('d','No date')}</div>`}
function pkTap(a){const e=PK.el;if(!e?.isConnected)return pkClose();
if(e.type==='time'){if(a==='x')return pkClose();let v=pkMin(e)??540;const n=+a.slice(1),c=a[0];
if(c==='h')v=n*60+v%60;else if(c==='m')v=(v-v%60)+n;else if(c==='a')v=v%720+n*720;else v=(v+ +a+1440)%1440;return pkSet(pad(v/60|0)+':'+pad(v%60))}
if(a==='p'||a==='n'){PK.m=new Date(PK.m.getFullYear(),PK.m.getMonth()+(a==='n'?1:-1),1);return pkDraw()}
pkSet(a.slice(1));pkClose()}
// Marking the field read only before the tap lands keeps the device's own picker and keyboard away.
document.addEventListener('pointerdown',v=>{const e=v.target;if(pkOk(e))e.readOnly=true},true);
document.addEventListener('click',v=>{const b=v.target.closest?.('[data-pk]');if(b){v.preventDefault();v.stopPropagation();return pkTap(b.dataset.pk)}
const e=v.target;if(pkOk(e)){v.preventDefault();e.readOnly=true;PK.el===e?pkClose():pkOpen(e);if(KB.touch)e.blur()}},true);
// A real keyboard may still type in the field.
document.addEventListener('keydown',v=>{const e=v.target;if(!pkOk(e))return;if(v.key==='Enter'||v.key===' '){v.preventDefault();PK.el===e?pkClose():pkOpen(e)}else e.readOnly=false},true);
// Moving the start of an event takes the end along, so it stays as long as it was.
let pkS=null;document.addEventListener('focusin',v=>{if(v.target.id==='ev-s')pkS=pkMin(v.target)});
document.addEventListener('change',v=>{if(v.target.id!=='ev-s')return;const n=pkMin(v.target),e=$('#ev-e'),x=e&&pkMin(e);if(n==null||x==null)return;if(pkS!=null&&x>pkS){const z=Math.min(1439,x+n-pkS);e.value=pad(z/60|0)+':'+pad(z%60)}pkS=n});
