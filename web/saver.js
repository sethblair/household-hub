// Screensaver: the live sky, or photos from a chosen folder, with the time, temperature and next event on top.
// Tap to wake. Swipe sideways to switch between the sky and photos.
const SVR={at:Date.now(),el:null,sky:null,kind:'',t:0,ph:0,turn:0,list:[],i:0,lock:null};
const svSet=()=>S.saver={kind:'sky',after:5,temp:true,next:true,every:30,dim:true,from:1320,to:360,awake:true,...S.saver};

/* The chosen folder. Pictures are copied, made smaller, into this browser's storage so they are there after a restart. */
const PH={db:null,max:300,urls:[]};
const phDb=()=>PH.db||(PH.db=new Promise((ok,no)=>{const r=indexedDB.open('tablet-photos',1);r.onupgradeneeded=()=>r.result.createObjectStore('p',{keyPath:'n'});r.onsuccess=()=>ok(r.result);r.onerror=()=>{PH.db=null;no(r.error)}}));
const phDo=async(mode,fn)=>{const db=await phDb();return new Promise((ok,no)=>{const t=db.transaction('p',mode),q=fn(t.objectStore('p'));t.oncomplete=()=>ok(q?.result);t.onerror=t.onabort=()=>no(t.error)})};
async function phLoad(){try{const v=await phDo('readonly',s=>s.getAll());PH.urls.forEach(p=>URL.revokeObjectURL(p.url));PH.urls=v.map(x=>({url:URL.createObjectURL(x.b),w:x.w,h:x.h,t:x.n}))}catch{PH.urls=[]}}
async function phShrink(f){const m=await createImageBitmap(f),k=Math.min(1,2000/Math.max(m.width,m.height)),c=document.createElement('canvas');c.width=Math.round(m.width*k);c.height=Math.round(m.height*k);c.getContext('2d').drawImage(m,0,0,c.width,c.height);m.close();const b=await new Promise(r=>c.toBlob(r,'image/jpeg',.86));if(!b)throw 0;return{b,w:c.width,h:c.height}}
async function phTake(files,say){const a=[...files].filter(f=>f.type.startsWith('image/')||/\.(jpe?g|png|webp|gif|avif|heic)$/i.test(f.name)),v=a.slice(0,PH.max),out=[];let bad=0,n=0;
for(const f of v){try{out.push({n:f.webkitRelativePath||f.name,...await phShrink(f)})}catch{bad++}say?.(`Copying ${++n} of ${v.length}`)}
if(!out.length)return{n:0,bad,left:0};await phDo('readwrite',s=>{s.clear();out.forEach(x=>s.put(x))});const dir=(v[0].webkitRelativePath||'').split('/')[0];S.saver={...svSet(),folder:dir||'Chosen photos',count:out.length};save();await phLoad();return{n:out.length,bad,left:a.length-v.length}}
async function phClear(){await phDo('readwrite',s=>s.clear());S.saver={...svSet(),folder:'',count:0};save();await phLoad()}
const svPhotos=()=>PH.urls.length?PH.urls:photos();

/* what is on top */
const svWord=c=>c===0?'Clear':c===1?'Mostly clear':c===2?'Partly cloudy':c===3?'Cloudy':c<50?'Fog':{storm:'Thunderstorm',snow:'Snow',rain:'Rain'}[wxKind(c,1)];
function svText(){const e=SVR.el;if(!e||e.hidden)return;const o=svSet(),n=new Date(),m=minNow(),f=fc(),k=f&&WX.nowI(f),c=clock(m).split(/\s/);$('.svc',e).innerHTML=`${(c[0].includes(':')?c[0]:c[0]+':00').replace(':','<i>:</i>')}${c[1]?`<small>${c[1]}</small>`:''}`;$('.svd',e).textContent=fmt(n,{weekday:'long',month:'long',day:'numeric'});
const w=$('.svw',e);const ok=o.temp&&f?.hourly.temperature_2m[k]!=null;w.hidden=!ok;if(ok)w.innerHTML=`${ic(wxKind(f.hourly.weather_code[k],f.hourly.is_day[k]))}<b>${T(f.hourly.temperature_2m[k])}</b><span>${svWord(f.hourly.weather_code[k])}</span>`;
const today=key(n),nx=S.events.filter(v=>!v.all&&(v.day===today&&v.s>m||v.day===key(day(1))&&m>=1020)).sort((a,b)=>a.day<b.day?-1:a.day>b.day?1:a.s-b.s),x=nx[0],more=nx.filter(v=>v.day===today).length-1,q=$('.svn',e);q.hidden=!o.next||!x;if(!q.hidden){const wx=outdoors(x)?evWords(x):'';q.innerHTML=`<i style="background:color-mix(in srgb,${colOf(x)} 60%,#fff)"></i><span><b>${esc(x.t)}</b>${x.day===today?'':'Tomorrow, '}${clock(x.s)}${wx?', '+wx:''}${more>0?`<span class="svx">+${more} more today</span>`:''}</span>`}
// Shift the words a little each minute so nothing burns into the screen.
$('.svt',e).style.translate=`${Math.round(Math.sin(m*.7)*14)}px ${Math.round(Math.cos(m*.45)*10)}px`;
const night=o.dim&&(o.from>o.to?m>=o.from||m<o.to:m>=o.from&&m<o.to);e.classList.toggle('night',night);
if(SVR.kind==='sky')svSky(night)}
// Dimmed at night, the sky holds still: hardly any movement shows then, and it would keep the tablet warm until morning.
function svSky(night=SVR.el.classList.contains('night')){const f=fc(),p=wxPlace();SVR.sky??=new WeatherSky($('.svk',SVR.el),{clearTop:false,slow:true});SVR.sky.resume();SVR.sky.set({...(f?WX.skyState(f,WX.nowI(f),true):{time:Date.now(),cloud:15}),lat:p.latitude,lon:p.longitude});if(!SVR.sky.o.still!==!night){SVR.sky.o.still=night&&'all';SVR.sky.wake()}}
function svPhoto(first){const v=svPhotos(),box=$('.svp',SVR.el);if(!v.length)return svKind('sky');if(first)SVR.i=Math.floor(Math.random()*v.length);else SVR.i=(SVR.i+1)%v.length;const p=v[SVR.i],d=document.createElement('div'),fit=p.w/p.h,scr=innerWidth/innerHeight,crop=Math.max(fit/scr,scr/fit)<1.45;
d.className='svf'+(crop?'':' whole');d.innerHTML=(crop||!p.url?'':`<img class="bk0" src="${esc(p.url)}" alt="">`)+(crop||p.url?pic(p):pic(p).replace('slice"','meet"'));box.append(d);const old=[...box.children].slice(0,-1),show=()=>{play(d,[{opacity:0},{opacity:1}],{duration:first?600:1800,easing:'ease-in-out'});setTimeout(()=>old.forEach(x=>x.remove()),2000)};const im=$('img:not(.bk0)',d);if(im&&!im.complete){d.style.visibility='hidden';im.onload=im.onerror=()=>{d.style.visibility='';show()}}else show()}
function svKind(k){SVR.kind=k;const e=SVR.el;e.dataset.kind=k;clearInterval(SVR.ph);if(k==='photos'){$('.svp',e).replaceChildren();svPhoto(true);SVR.ph=setInterval(()=>svPhoto(),svSet().every*1000)}else{svSky()}
clearTimeout(SVR.off);SVR.off=setTimeout(()=>{if(SVR.kind==='photos')SVR.sky?.pause();else $('.svp',e).replaceChildren()},900)}
function svStart(preview){const o=svSet();if(o.kind==='off'&&!preview||SVR.el&&!SVR.el.hidden)return;if(!SVR.el){SVR.el=document.createElement('div');SVR.el.id='saver';SVR.el.tabIndex=-1;SVR.el.setAttribute('role','dialog');SVR.el.setAttribute('aria-label','Screensaver. Tap to wake.');SVR.el.innerHTML='<div class="svk"></div><div class="svp"></div><div class="svg"></div><div class="svt"><div class="svc"></div><div class="svd"></div><div class="svw"></div><div class="svn"></div></div><div class="svm"></div>';document.body.append(SVR.el);svTouch()}
SVR.back=document.activeElement;SVR.el.hidden=false;SVR.on=Date.now();svKind(o.kind==='photos'?'photos':'sky');svText();SVR.el.focus();clearInterval(SVR.t);let n=0;SVR.t=setInterval(()=>{svText();if(svSet().kind==='both'&&++n%40===0)svKind(SVR.kind==='sky'?'photos':'sky')},15000);play(SVR.el,[{opacity:0},{opacity:1}],{duration:preview?500:1600,easing:'ease-in-out'});setTimeout(()=>{if(svOn()&&!SVR.going)wxHome?.hold()},1700)}
function svStop(){SVR.at=Date.now();const e=SVR.el;if(!e||e.hidden||SVR.going)return;clearInterval(SVR.t);clearInterval(SVR.ph);clearTimeout(SVR.off);const done=()=>{SVR.going=0;e.hidden=true;SVR.sky?.pause();$('.svp',e).replaceChildren();SVR.back?.focus?.({preventScroll:true})},a=play(e,[{opacity:1},{opacity:0}],{duration:380,easing:'ease-out',fill:'forwards'});if(a){SVR.going=1;a.onfinish=()=>{a.cancel();done()}}else done();if(cur==='home')render()}
function svTouch(){let p=null;const e=SVR.el;e.addEventListener('pointerdown',v=>{p={x:v.clientX,y:v.clientY};e.setPointerCapture(v.pointerId)});e.addEventListener('pointerup',v=>{if(!p)return;const x=v.clientX-p.x,y=v.clientY-p.y;p=null;if(Math.abs(x)>60&&Math.abs(x)>Math.abs(y)){const k=SVR.kind==='sky'?'photos':'sky';svKind(k);if(['sky','photos'].includes(svSet().kind)){S.saver.kind=k;save()}}else svStop()});e.addEventListener('pointercancel',()=>p=null)}
const svOn=()=>SVR.el&&!SVR.el.hidden;

/* when to start */
const poke=()=>{SVR.at=Date.now()};for(const v of['pointerdown','pointermove','keydown','wheel','input'])addEventListener(v,poke,{capture:true,passive:true});
addEventListener('keydown',e=>{if(svOn()&&!e.metaKey&&!e.ctrlKey&&!e.altKey){e.stopPropagation();e.preventDefault();if(e.key==='ArrowRight'||e.key==='ArrowLeft')svKind(SVR.kind==='sky'?'photos':'sky');else svStop()}},true);
// The weather page runs in a frame, so its bridge reports touches.
addEventListener('message',e=>{if(e.data?.wxTouch&&e.source===$('#wxf')?.contentWindow)poke()});
setInterval(()=>{const o=svSet();if(timers().some(t=>t.over)){if(svOn())svStop();poke();return}if(document.hidden||svOn()||H.edit||$('#viewer.play:not([hidden])'))return;if(o.kind!=='off'&&Date.now()-SVR.at>=o.after*6e4)svStart()},1000);
async function svWake(){const want=svSet().awake&&!document.hidden;if(want&&!SVR.lock){try{SVR.lock=await navigator.wakeLock?.request('screen');SVR.lock?.addEventListener('release',()=>SVR.lock=null)}catch{}}else if(!want&&SVR.lock){SVR.lock.release().catch(()=>{});SVR.lock=null}}
document.addEventListener('visibilitychange',()=>{poke();svWake()});addEventListener('pointerup',svWake,{passive:true});
svSet();phLoad();svWake();
