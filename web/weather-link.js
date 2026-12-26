// Joins the weather thread's pieces to the app: the home block and the full weather screen, which runs in a frame.
let wxHome=null,wxFailed=false,wxWait=0,wxSent=null;
const isDark=()=>{const t=document.documentElement.dataset.theme;return t?t==='dark':matchMedia('(prefers-color-scheme:dark)').matches};
// One place for the block, the full screen and the night sky. Preset places keep their own sample climate.
function wxPlace(){const p=place(),n=p.n.replace(/ \(example\)$/,''),q=WX.PRESETS.find(q=>(n===q.name||n.startsWith(q.name+','))&&Math.abs(q.latitude-p.la)<.1&&Math.abs(q.longitude-p.lo)<.1);if(q)return q;
const a=Math.abs(p.la);return{name:n,cc:p.cc??(/^America|^Pacific\/Honolulu/.test(p.tz)&&!/Ontario/.test(n)?'US':''),latitude:p.la,longitude:p.lo,timezone:p.tz,mean:28-a*.36,amp:2+a*.2,hot:p.la<0?.7:6.8,swing:4.5,dew:-5,air:52}}
function wxPush(){try{localStorage.setItem('wx-place',JSON.stringify(wxPlace()));localStorage.setItem('wx-us',S.unit==='F');if(S.place)localStorage.setItem('wx-picked','1');wxSent=S.places?JSON.stringify(S.places):null;if(wxSent)localStorage.setItem('wx-places',wxSent)}catch{}}
// Bring back a place or unit that was changed on the full screen.
function wxPull(){try{const u=JSON.parse(localStorage.getItem('wx-us')),p=JSON.parse(localStorage.getItem('wx-place'));if(u!==null)S.unit=u?'F':'C';if(p&&(Math.abs(p.latitude-place().la)>.02||Math.abs(p.longitude-place().lo)>.02)&&isFinite(p.latitude)&&isFinite(p.longitude)){S.place={n:p.region&&!p.name.includes(',')&&p.region.split(',')[0]!==p.name?p.name+', '+p.region.split(',')[0]:p.name,la:p.latitude,lo:p.longitude,tz:p.timezone||place().tz,cc:p.cc};K.t=null;K.free=false;K.sel=null}
const l=localStorage.getItem('wx-places');if(l&&l!==wxSent){S.places=JSON.parse(l);wxSent=l}save()}catch{}}
// A place was added, removed or made home on the weather screen.
addEventListener('message',e=>{if(e.data?.wxPlaces&&e.source===$('#wxf')?.contentWindow)setTimeout(wxPull,150)});
const wxTheme=()=>$('#wxf')?.contentWindow?.postMessage({wxTheme:document.documentElement.dataset.theme||''},'*');
addEventListener('message',e=>{const f=$('#wxf');if(f&&e.source===f.contentWindow&&e.data?.wxReady){clearTimeout(wxWait);wxTheme();f.classList.add('ready')}});
// In the one-file copy the weather page travels inside this file and has no storage of its own, so it borrows the app's: it starts with the saved weather keys and reports each change back.
let wxBlob='';const WXS="{const m=new Map(SEED),t=(k,v)=>parent.postMessage({wxSet:[k,v]},'*');Object.defineProperty(window,'localStorage',{value:{getItem:k=>m.has(k)?m.get(k):null,setItem(k,v){v=String(v);m.set(k,v);t(k,v)},removeItem(k){m.delete(k);t(k,null)},key:i=>[...m.keys()][i]??null,get length(){return m.size}}})}";
function wxSrc(){const d=$('#wxdoc');if(!d)return'weather/index.html';let v=[];try{v=[['wx-ever','1'],...Object.keys(localStorage).filter(k=>k.startsWith('wx-')).map(k=>[k,localStorage.getItem(k)])]}catch{v=[['wx-ever','1'],['wx-place',JSON.stringify(wxPlace())],['wx-us',String(S.unit==='F')]]}
URL.revokeObjectURL(wxBlob);const end='<'+'/script>',seed=JSON.stringify(v).replace(/</g,'\\u003c');return wxBlob=URL.createObjectURL(new Blob([d.textContent.replace(/<\\\/script/g,'<'+'/script').replace('<head>',()=>'<head><script>'+WXS.replace('SEED',()=>seed)+end)],{type:'text/html'}))}
addEventListener('message',e=>{const q=e.data?.wxSet;if(!Array.isArray(q)||e.source!==$('#wxf')?.contentWindow||!String(q[0]).startsWith('wx-'))return;try{q[1]===null?localStorage.removeItem(q[0]):localStorage.setItem(q[0],String(q[1]))}catch{}});
function wxArea(el){if(wxFailed)return wxV(el);wxPush();el.innerHTML='<iframe id="wxf" title="Weather"></iframe>';$('#wxf').src=wxSrc();clearTimeout(wxWait);
// If the frame cannot open here, show the simpler built-in screen.
wxWait=setTimeout(()=>{if($('#wxf')){wxFailed=true;render()}},8000)}
