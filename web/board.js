// Whiteboard: strokes and sticky notes in world units, with pan, zoom and undo.
const INK=['ink','#1f4fd8','#ff5a36','#17995c','#ffcf33'];
const boardSample=()=>{const s=[],add=(c,w,pts,k='pen')=>s.push({c,w,k,p:pts.map(([x,y])=>[x,y,.5])});
const wob=(x1,y1,x2,y2)=>{const n=14;return Array.from({length:n+1},(_,i)=>[x1+(x2-x1)*i/n+Math.sin(i*1.7+x1)*1.6,y1+(y2-y1)*i/n+Math.cos(i*1.3+y1)*1.6])};
const ring=(x,y,a,b,t=1.04)=>Array.from({length:37},(_,i)=>{const q=i/36*Math.PI*2*t-1.4;return[x+Math.cos(q)*(a+Math.sin(i)*1.5),y+Math.sin(q)*(b+Math.cos(i*.7)*1.5)]});
const box=(x,y,w,h)=>[...wob(x,y,x+w,y),...wob(x+w,y,x+w,y+h),...wob(x+w,y+h,x,y+h),...wob(x,y+h,x,y-3)];
add('ink',5,box(40,60,820,500));add('ink',5,box(60,80,210,150));add('ink',4,wob(62,84,166,150));add('ink',4,wob(268,82,166,150));add('ink',4,wob(166,150,166,228));
for(let i=0;i<4;i++)add('#ffcf33',30,wob(352+i*8,140+i*22,532-i*6,146+i*22),'marker');
add('ink',4,ring(446,176,112,62));
add('#1f4fd8',5,ring(720,170,88,58));for(let i=0;i<3;i++)add('#1f4fd8',4,Array.from({length:22},(_,j)=>[660+j*5.600,150+i*20+Math.sin(j*.9)*5]));
for(let i=0;i<3;i++){add('#17995c',5,box(90+i*120,390,92,130));for(let j=0;j<3;j++)for(let q=0;q<2;q++)add('#17995c',4,[[112+i*120+q*42,440+j*32],[108+i*120+q*42,424+j*32],[118+i*120+q*42,416+j*32],[126+i*120+q*42,424+j*32],[118+i*120+q*42,436+j*32]])}
[[530,494,42],[650,506,32],[790,494,46]].forEach(([x,y,r])=>{add('#17995c',5,ring(x,y,r,r*.92));add('#17995c',4,ring(x-4,y+3,r*.5,r*.45,.8))});
add('ink',4,Array.from({length:30},(_,i)=>[170+i*17,250+Math.sin(i/5)*26+i*1.500]));add('ink',4,Array.from({length:30},(_,i)=>[166+i*17,286+Math.sin(i/5)*26+i*1.500]));
add('#ff5a36',6,Array.from({length:12},(_,i)=>[700+Math.sin(i/4)*8,312-i*6]));add('#ff5a36',6,[[688,262],[702,244],[720,258]]);
return{s,n:[{id:uid(),x:372,y:248,c:'#ffcf33',t:'Bench here? Sun until six'},{id:uid(),x:604,y:316,c:'#ffb199',t:'Sam: no trees near the pond'}]}};
// Boards the household shares. The one on show is this screen's own choice.
const boardsNew=o=>[{id:'b1',t:!o||o.n?.some(n=>/^Bench here/.test(n.t))?'Garden plan':'Board',...(o||boardSample())}];
const board=()=>S.boards.find(b=>b.id===S.bcur)||S.boards[0];
const TZ=[22,34,54],tzOf=w=>TZ[w<4?0:w<8?1:2];
const inkOf=(c,el)=>{const k=getComputedStyle(el).color;return c==='ink'?k:c==='#1f4fd8'&&/^rgb\(24/.test(k)?'#7ea2ff':c};
function stroke(g,s,col){const p=s.p;g.strokeStyle=g.fillStyle=col;g.lineCap=g.lineJoin='round';g.globalAlpha=s.k==='marker'?.42:1;
if(p.length<2){g.beginPath();g.arc(p[0][0],p[0][1],s.w/2,0,7);g.fill();g.globalAlpha=1;return}
if(s.k==='marker'||!s.v){g.lineWidth=s.w;g.beginPath();g.moveTo(p[0][0],p[0][1]);for(let i=1;i<p.length-1;i++)g.quadraticCurveTo(p[i][0],p[i][1],(p[i][0]+p[i+1][0])/2,(p[i][1]+p[i+1][1])/2);const l=p[p.length-1];g.lineTo(l[0],l[1]);g.stroke()}
else{let a=p[0];for(let i=1;i<p.length;i++){const m=i<p.length-1?[(p[i][0]+p[i+1][0])/2,(p[i][1]+p[i+1][1])/2]:p[i];g.lineWidth=s.w*(.35+1.3*p[i][2]);g.beginPath();g.moveTo(a[0],a[1]);g.quadraticCurveTo(p[i][0],p[i][1],m[0],m[1]);g.stroke();a=m}}
g.globalAlpha=1}
function bounds(b){let x=1e9,y=1e9,X=-1e9,Y=-1e9;b.s.forEach(s=>s.p.forEach(p=>{x=Math.min(x,p[0]);y=Math.min(y,p[1]);X=Math.max(X,p[0]);Y=Math.max(Y,p[1])}));b.n.forEach(n=>{x=Math.min(x,n.x);y=Math.min(y,n.y);X=Math.max(X,n.x+(n.w||190));Y=Math.max(Y,n.y+(n.h||146))});return X<x?null:[x,y,X,Y]}
function fitView(b,w,h,t=20,bot=20,side=20){const q=bounds(b);if(!q)return{x:0,y:0,z:1};const z=Math.min(1.600,(w-side*2)/(q[2]-q[0]),(h-t-bot)/(q[3]-q[1]));return{z,x:(w-(q[0]+q[2])*z)/2,y:t+(h-t-bot-(q[1]+q[3])*z)/2}}
function sizeCanvas(c){const d=Math.min(2,devicePixelRatio||1),w=c.clientWidth,h=c.clientHeight;if(c.width!==Math.round(w*d)||c.height!==Math.round(h*d)){c.width=Math.round(w*d);c.height=Math.round(h*d)}return[c.getContext('2d'),w,h,d]}
function thumb(c,b,pad){const[g,w,h,d]=sizeCanvas(c),v=fitView(b,w,h,pad||56,pad||18,pad||20);g.setTransform(d,0,0,d,0,0);g.clearRect(0,0,w,h);g.setTransform(d*v.z,0,0,d*v.z,d*v.x,d*v.y);b.s.forEach(s=>stroke(g,s,inkOf(s.c,c)));
b.n.forEach(n=>{if(n.z){g.fillStyle=inkOf(n.c,c);g.font=`600 ${n.z}px "Schibsted Grotesk",sans-serif`;let y=n.y+n.z;n.t.split('\n').forEach(p=>{let l='';p.split(' ').forEach(q=>{if(l&&g.measureText(l+q).width>600){g.fillText(l,n.x+6,y);y+=n.z*1.25;l=''}l+=q+' '});g.fillText(l,n.x+6,y);y+=n.z*1.25});return}g.fillStyle=n.c;g.fillRect(n.x,n.y,190,146);g.fillStyle='#111316';g.font='600 21px "Schibsted Grotesk",sans-serif';let l='',y=n.y+44;n.t.split(/\s+/).forEach(q=>{if(g.measureText(l+q).width>164&&l){g.fillText(l,n.x+14,y);y+=25;l=''}l+=q+' '});g.fillText(l,n.x+14,y)})}

const B={tool:'pen',c:'ink',w:5,un:[],re:[],v:null,pen:false};
function boardView(el){
el.innerHTML=`<div class="bd"><canvas id="cv" aria-label="Drawing surface"></canvas><div id="sts"></div><button class="bt" data-act="boards" aria-label="${esc(board().t)}. Rename or change board"><h1>${esc(board().t)}</h1>${ic('down')}</button>
<div class="br"><button class="btn" data-b="fit">${ic('fit')}Fit</button><button class="btn" data-b="clear">${ic('trash')}Clear</button></div>
<div class="tools" role="toolbar" aria-label="Drawing tools">${[['pen','Pen'],['marker','Highlighter'],['eraser','Eraser'],['text','Text'],['sticky','Sticky note']].map(([k,n])=>`<button class="ib" data-tool="${k}" aria-label="${n}">${ic(k)}</button>`).join('')}<hr>
${INK.map((c,i)=>`<button class="sw" data-ink="${c}" style="--s:${c==='ink'?'light-dark(#111316,#f4f4f1)':c}" aria-label="${['Ink','Blue','Red','Green','Yellow'][i]}"></button>`).join('')}<hr>
${[3,5,11].map((w,i)=>`<button class="wd3" data-w="${w}" style="--w:${[7,12,20][i]}px" aria-label="${['Thin','Medium','Thick'][i]} line"></button>`).join('')}<hr>
<button class="ib" data-b="undo" aria-label="Undo">${ic('undo')}</button><button class="ib" data-b="redo" aria-label="Redo">${ic('redo')}</button></div></div>`;
const bd=el.firstElementChild,cv=bd.querySelector('#cv'),sts=bd.querySelector('#sts');let b=board(),cur=null,ptr=new Map(),pinch=null,quit=false,erased=false,raf=0;
const snap=()=>({s:[...b.s],n:b.n.map(n=>({...n}))}),push=()=>{B.un.push(snap());if(B.un.length>80)B.un.shift();B.re=[]};
const draw=()=>{raf=0;const[g,w,h,d]=sizeCanvas(cv);if(!w)return;if(!B.v)B.v=fitView(b,w,h,84,96,24);const v=B.v;g.setTransform(1,0,0,1,0,0);g.clearRect(0,0,cv.width,cv.height);g.setTransform(d*v.z,0,0,d*v.z,d*v.x,d*v.y);
b.s.forEach(s=>stroke(g,s,inkOf(s.c,cv)));if(cur)stroke(g,cur,inkOf(cur.c,cv));
bd.style.backgroundPosition=`${v.x}px ${v.y}px`;bd.style.backgroundSize=`${28*v.z}px ${28*v.z}px`;
for(const e of sts.children){const n=b.n.find(n=>n.id===e.dataset.id);if(n)e.style.transform=`translate(${v.x+n.x*v.z}px,${v.y+n.y*v.z}px) scale(${v.z})`}},ask=()=>{raf=raf||requestAnimationFrame(draw)};
const stick=()=>{sts.innerHTML=b.n.map(n=>n.z?`<div class="st tx" data-id="${esc(n.id)}" style="color:${n.c==='ink'?'var(--ink)':hex(n.c)};font-size:${+n.z||34}px"><div class="g"><i aria-hidden="true">${ic('move')}</i><button aria-label="Delete text">${ic('x')}</button></div><div class="tt" role="textbox" aria-label="Text" aria-multiline="true" contenteditable="plaintext-only" spellcheck="false">${esc(n.t)}</div></div>`:`<div class="st" data-id="${esc(n.id)}" style="--c:${hex(n.c,'#ffcf33')}"><div class="g"><button aria-label="Delete note">${ic('x')}</button></div><textarea id="st-${esc(n.id)}" aria-label="Sticky note" placeholder="Write here">${esc(n.t)}</textarea></div>`).join('')};
const typing=()=>document.activeElement?.closest?.('.st');
const ui=()=>{bd.querySelectorAll('[data-tool]').forEach(x=>x.classList.toggle('on',x.dataset.tool===B.tool));bd.querySelectorAll('[data-ink]').forEach(x=>x.classList.toggle('on',x.dataset.ink===B.c));bd.querySelectorAll('[data-w]').forEach(x=>x.classList.toggle('on',+x.dataset.w===B.w));bd.querySelector('[data-b=undo]').disabled=!B.un.length;bd.querySelector('[data-b=redo]').disabled=!B.re.length};
const all=()=>{stick();draw();ui();save()};
const at=e=>{const r=cv.getBoundingClientRect();return[(e.clientX-r.left-B.v.x)/B.v.z,(e.clientY-r.top-B.v.y)/B.v.z,e.pointerType==='pen'?e.pressure:.5]};
const rub=e=>{const[x,y]=at(e),r=16/B.v.z,k=b.s.filter(s=>!s.p.some((p,i)=>{const q=s.p[i+1]||p,L=(q[0]-p[0])**2+(q[1]-p[1])**2,t=L?Math.max(0,Math.min(1,((x-p[0])*(q[0]-p[0])+(y-p[1])*(q[1]-p[1]))/L)):0;return Math.hypot(p[0]+t*(q[0]-p[0])-x,p[1]+t*(q[1]-p[1])-y)<r+s.w/2}));if(k.length<b.s.length){if(!erased){push();erased=true}b.s=k;ask()}};
const two=()=>{const[a,c]=[...ptr.values()];return{d:Math.hypot(a.x-c.x,a.y-c.y)||1,x:(a.x+c.x)/2,y:(a.y+c.y)/2}};
cv.onpointerdown=e=>{const was=typing();quit=!!was;if(was)document.activeElement.blur();B.sel=null;try{cv.setPointerCapture(e.pointerId)}catch{}
if(e.pointerType==='pen')B.pen=true;ptr.set(e.pointerId,{x:e.clientX,y:e.clientY});
if(ptr.size===2){cur=null;pinch=two();ask();return}if(ptr.size>2)return;
if((B.pen&&e.pointerType==='touch')||e.button===1){pinch='pan';return}
if(B.tool==='text'){if(was)return;const[x,y]=at(e),z=tzOf(B.w);push();const n={id:uid(),x:x-6,y:y-z*.7,c:B.c,t:'',z};b.n.push(n);B.tool='pen';ptr.clear();all();setTimeout(()=>sts.querySelector(`[data-id="${CSS.escape(n.id)}"] .tt`)?.focus(),60);return}
if(B.tool==='sticky'){const[x,y]=at(e);push();const n={id:uid(),x:x-95,y:y-30,c:B.c==='ink'?'#ffcf33':({'#1f4fd8':'#a9c4ff','#ff5a36':'#ffb199','#17995c':'#a5e0bd'}[B.c]||B.c),t:''};b.n.push(n);B.tool='pen';ptr.clear();all();setTimeout(()=>sts.querySelector(`[data-id="${CSS.escape(n.id)}"] textarea`)?.focus(),60);return}
if(B.tool==='eraser'){erased=false;rub(e);return}
cur={k:B.tool,c:B.c,w:B.tool==='marker'?B.w*6:B.w,v:e.pointerType==='pen'?1:0,p:[at(e)]};ask()};
cv.onpointermove=e=>{const o=ptr.get(e.pointerId);if(!o)return;const dx=e.clientX-o.x,dy=e.clientY-o.y;ptr.set(e.pointerId,{x:e.clientX,y:e.clientY});
if(pinch==='pan'){B.v.x+=dx;B.v.y+=dy;ask();return}
if(pinch&&ptr.size===2){const q=two(),r=cv.getBoundingClientRect(),z=Math.max(.25,Math.min(5,B.v.z*q.d/pinch.d)),k=z/B.v.z;B.v.x=q.x-r.left-(pinch.x-r.left-B.v.x)*k;B.v.y=q.y-r.top-(pinch.y-r.top-B.v.y)*k;B.v.z=z;pinch=q;ask();return}
if(cur){(e.getCoalescedEvents?.().length?e.getCoalescedEvents():[e]).forEach(q=>{const a=at(q),l=cur.p[cur.p.length-1];if(Math.hypot(a[0]-l[0],a[1]-l[1])*B.v.z>1.500)cur.p.push(a.map(n=>Math.round(n*100)/100))});ask()}else if(B.tool==='eraser'&&!pinch)rub(e)};
cv.onpointerup=cv.onpointercancel=e=>{if(!ptr.delete(e.pointerId))return;if(cur&&e.type==='pointerup'&&!(quit&&cur.p.length<3)){push();b.s.push(cur)}cur=null;if(!ptr.size)pinch=null;else if(pinch)pinch='pan';ui();save();ask()};
cv.onwheel=e=>{e.preventDefault();const r=cv.getBoundingClientRect(),z=Math.max(.25,Math.min(5,B.v.z*Math.exp(-e.deltaY/500))),k=z/B.v.z,x=e.clientX-r.left,y=e.clientY-r.top;B.v={z,x:x-(x-B.v.x)*k,y:y-(y-B.v.y)*k};ask()};
sts.addEventListener('pointerdown',e=>{const el=e.target.closest('.st');if(!el||e.target.closest('button')||(typing()===el&&!e.target.closest('.g')))return;const n=b.n.find(n=>n.id===el.dataset.id);let x=e.clientX,y=e.clientY,on=false;
const mv=q=>{if(q.pointerId!==e.pointerId)return;if(!on){if(Math.hypot(q.clientX-x,q.clientY-y)<8)return;on=true;push();el.setPointerCapture(e.pointerId);el.classList.add('mv')}n.x+=(q.clientX-x)/B.v.z;n.y+=(q.clientY-y)/B.v.z;x=q.clientX;y=q.clientY;ask()};
const up=q=>{if(q.pointerId!==e.pointerId)return;removeEventListener('pointermove',mv);removeEventListener('pointerup',up);removeEventListener('pointercancel',up);if(on){el.classList.remove('mv');ui();save();const stop=c=>{c.preventDefault();c.stopPropagation()};el.addEventListener('click',stop,{capture:true,once:true});setTimeout(()=>el.removeEventListener('click',stop,true),300)}};
addEventListener('pointermove',mv);addEventListener('pointerup',up);addEventListener('pointercancel',up)});
sts.addEventListener('click',e=>{const d=e.target.closest('.g button');if(d){push();b.n=b.n.filter(n=>n.id!==d.closest('.st').dataset.id);all()}});
sts.addEventListener('focusin',e=>{B.sel=e.target.closest('.st').dataset.id;push();ui()});
sts.addEventListener('input',e=>{const el=e.target.closest('.st'),n=b.n.find(n=>n.id===el.dataset.id);if(n.z){n.t=e.target.innerText.replace(/\n$/,'');n.w=el.offsetWidth;n.h=el.offsetHeight}else n.t=e.target.value;save()});
// Text left empty goes away.
sts.addEventListener('focusout',e=>{const id=e.target.closest('.st')?.dataset.id,n=b.n.find(n=>n.id===id);if(n?.z&&!n.t.trim()){b.n=b.n.filter(x=>x!==n);B.sel=null;setTimeout(all)}});
// A color or thickness picked right after typing goes to that text.
const restyle=f=>{const n=b.n.find(n=>n.id===B.sel&&n.z);if(!n)return;push();f(n);all();const e=sts.querySelector(`[data-id="${CSS.escape(n.id)}"]`);n.w=e.offsetWidth;n.h=e.offsetHeight;save()};
const step=(f,t)=>{if(!f.length)return;t.push(snap());const q=f.pop();b.s=q.s;b.n=q.n;all()};
// Chrome drops the click of a tap that follows a fast stroke, so touch and pen act on pointerup.
let down=null,acted=0;bd.addEventListener('pointerdown',e=>{down=e.target.closest('.tools button,.br button')});
bd.addEventListener('pointerup',e=>{const t=e.target.closest('.tools button,.br button');if(e.pointerType!=='mouse'&&t&&t===down&&!t.disabled){acted=Date.now();press(t)}});
bd.addEventListener('click',e=>{const t=e.target.closest('.tools button,.br button');if(t&&Date.now()-acted>500)press(t)});
const press=t=>{const d=t.dataset;if(d.tool)B.tool=d.tool;else if(d.ink){B.c=d.ink;restyle(n=>n.c=B.c)}else if(d.w){B.w=+d.w;restyle(n=>n.z=tzOf(B.w))}else if(d.b==='undo')return step(B.un,B.re);else if(d.b==='redo')return step(B.re,B.un);else if(d.b==='fit'){B.v=null;return ask()}else if(d.b==='clear'){if(!b.s.length&&!b.n.length)return;push();b.s=[];b.n=[];B.v={x:0,y:0,z:1};return all()}else return;ui()};
stick();draw();ui();B.ask=ask;return ()=>{if(!document.activeElement?.closest('.st'))B.v=B.v&&b.s.length?null:B.v;draw()}}

/* boards */
function boardSheet(){const b=board();sheet(`${hd('Boards')}<label for="bd-t">Name</label><div class="row" style="flex-wrap:nowrap"><input id="bd-t" value="${esc(b.t)}" maxlength="40" autocomplete="off" enterkeyhint="done">${S.boards.length>1?`<button class="ib" data-act="bddel" aria-label="Delete ${esc(b.t)}">${ic('trash')}</button>`:''}</div><h2 style="margin-top:24px!important">All boards</h2><div class="bdg">${S.boards.map(x=>`<button data-act="bdopen" data-id="${esc(x.id)}" ${x===b?'aria-current="true"':''}><canvas data-bd="${esc(x.id)}"></canvas><b>${esc(x.t)}</b></button>`).join('')}</div><div class="row act"><button class="btn" data-act="bdnew">${ic('plus')}New board</button></div>`);
requestAnimationFrame(()=>$$('#sheet canvas[data-bd]').forEach(c=>thumb(c,S.boards.find(x=>x.id===c.dataset.bd),12)))}
const boardGo=id=>{S.bcur=id;Object.assign(B,{v:null,un:[],re:[],sel:null});save();closeSheet();cur==='board'?render():go('board')};
addEventListener('load',()=>Object.assign(ACT,{boards:boardSheet,bdopen:boardGo,bdnew(){let i=S.boards.length+1;while(S.boards.some(b=>b.t==='Board '+i))i++;const b={id:uid(),t:'Board '+i,s:[],n:[]};S.boards.push(b);boardGo(b.id)},
bddel(){const b=board(),i=S.boards.indexOf(b);S.boards=S.boards.filter(x=>x!==b);boardGo(S.boards[Math.max(0,i-1)].id);toast(`${b.t} deleted`,'Undo',()=>{S.boards.splice(i,0,b);boardGo(b.id)})}}));
document.addEventListener('input',e=>{if(e.target.id!=='bd-t')return;const b=board();b.t=e.target.value.trim()||'Board';save();const h=$('.bt h1');if(h)h.textContent=b.t;const c=$('.bdg [aria-current] b');if(c)c.textContent=b.t});
document.addEventListener('keydown',e=>{if(e.target.id==='bd-t'&&e.key==='Enter')closeSheet()});
