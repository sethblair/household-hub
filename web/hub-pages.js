// The hub's own pages (routines, calendar connection, screens and backup, app version, phone setup) open inside the app, in a frame beside the rail.
// Each one belongs to an area: that area stays marked on the rail, and the link at the top of the page leads back to it.
const HPS={'hub-routines':['Routines','/routines','house'],'hub-calendar':['Calendar connection','/calendar','settings'],'hub-devices':['Screens and backup','/devices','settings'],'hub-update':['App version','/update','settings'],'hub-share':['Set up a phone','/share','meals']};
const HP={came:false,at:'',t:0,part:''},hpFrame=()=>$('#hpf');
// pageOpen('/devices#b') from anywhere in the app.
function pageOpen(path){const[p,part='']=path.split('#'),k=Object.keys(HPS).find(k=>HPS[k][1]===p);if(!k)return location.href=path;HP.part=part;HP.came=true;go(k)}
function hpBack(){const p=HPS[cur];if(!p)return;if(HP.came)history.back();else go(p[2])}
function hpFit(){const f=hpFrame(),r=view.getBoundingClientRect();if(f)f.style.cssText=`left:${r.left}px;top:${r.top}px;width:${r.width}px;height:${r.height}px`}
function hpDrop(){clearTimeout(HP.t);hpFrame()?.remove();HP.at=''}
// A half-made routine must survive a look at another area, so that page is kept for a while. The others start fresh.
function hpPark(){const f=hpFrame();if(!f||f.hidden)return;if(HP.at!=='hub-routines')return hpDrop();f.hidden=true;clearTimeout(HP.t);HP.t=setTimeout(hpDrop,9e5)}
function hpReady(f,k){let d;try{d=f.contentDocument;if(!d?.body||f.contentWindow.location.origin!==location.origin)throw 0}catch{hpDrop();toast('That page did not open. Try again.');if(cur===k)go(HPS[k][2]);return}
const p=f.contentWindow.location.pathname;
// A page that leads out of its own corner, such as to pairing or to a fresh start, takes the whole screen with it.
if(p!==HPS[k][1])return location.replace(p==='/'?'/':p);
d.documentElement.style.colorScheme=isDark()?'dark':'light';
const s=d.createElement('style');s.textContent=k==='hub-routines'?'body{padding:0}':'body{min-height:100%}';d.head.append(s);
d.querySelectorAll('a[href="/"]').forEach(a=>a.textContent=`Back to ${appOf(HPS[k][2])[1]}`);
d.addEventListener('click',e=>{if(!e.defaultPrevented&&e.target.closest?.('a[href="/"]')){e.preventDefault();hpBack()}});
for(const v of['pointerdown','keydown','wheel','input'])d.addEventListener(v,()=>{SVR.at=Date.now()},{capture:true,passive:true});
if(KB.h)f.contentWindow.tabletKeyboard?.(KB.h);f.classList.add('ready');if(!f.hidden)f.focus({preventScroll:true})}
function hpArea(el){const k=cur,old=hpFrame();el.innerHTML='<div class="hphold"></div>';clearTimeout(HP.t);
if(old&&HP.at===k){old.hidden=false;hpFit();return hpFit}
hpDrop();HP.at=k;const f=document.createElement('iframe');f.id='hpf';f.title=HPS[k][0];f.src=HPS[k][1]+(HP.part?'#'+HP.part:'');HP.part='';f.onload=()=>hpReady(f,k);$('#shade').before(f);hpFit();return hpFit}
{const r=render,s=soonV,a=known;known=function(){return[...a(),...(window.HUB?Object.entries(HPS).map(([k,v])=>[k,v[0],'#fff']):[])]};
soonV=function(el){return HPS[cur]?hpArea(el):s(el)};
render=function(){if(!HPS[cur]||HP.at!==cur)hpPark();r()};
const k=window.tabletKeyboard;window.tabletKeyboard=h=>{k(h);const f=hpFrame();if(f&&!f.hidden)f.contentWindow?.tabletKeyboard?.(h)}}
ACT.mlphone=()=>pageOpen('/share');ACT.page=pageOpen;

// Android's Back. It closes whatever lies on top first. With nothing on top it answers false, and the app goes back one page.
window.tabletBack=()=>{if(svOn())svStop();else if(!$('#viewer').hidden)closePhoto();else if(!$('#sheet').hidden)closeSheet();else if(cooking())cookClose();else if(D)dClose();else if(cur==='home'&&H.edit)ACT.arrange();else if(cur==='apps'&&AP.block)ACT.apblock();else if(cur==='apps'&&AP.edit)ACT.apedit();else return false;return true};
