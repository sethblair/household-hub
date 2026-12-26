// The on-screen keyboard. While it is up, everything is laid out in the space above it and the field being typed in stays in view.
const KB={h:0,seen:false,touch:false,keys:false,t:0};
const kbField=()=>{const e=document.activeElement;return e&&(e.isContentEditable||e.tagName==='TEXTAREA'||e.tagName==='INPUT'&&!/^(range|date|time|checkbox|radio|file|hidden|button|submit)$/.test(e.type))?e:null};
function kbSet(h){h=Math.max(0,Math.round(h));if(h<80)h=0;if(h===KB.h)return;KB.h=h;document.documentElement.style.setProperty('--kb',h+'px');document.body.classList.toggle('typing',h>0);toastAt();kbShow()}
function kbShow(){requestAnimationFrame(()=>{const e=kbField();if(!e||!KB.h)return;const top=innerHeight-KB.h;
// A sticky note moves with the board, not with a scroll.
if(e.closest('.st')){const r=e.closest('.st').getBoundingClientRect(),d=Math.max(r.bottom+16-top,0);if(d&&B.v){B.v.y-=Math.min(d,Math.max(0,r.top-16));B.ask()}return}
if(e.isContentEditable){const s=getSelection(),r=s.rangeCount&&s.getRangeAt(0).getClientRects()[0],c=e.closest('.ed')||e;if(r&&r.bottom>top-70)c.scrollTop+=r.bottom-top+90;return}
e.scrollIntoView({block:'center',behavior:still.matches?'auto':'smooth'})})}

// Four ways to learn its height, best first. The installed app says so itself, in CSS pixels.
window.tabletKeyboard=h=>{KB.app=true;kbSet(h)};
if(self===top&&navigator.virtualKeyboard){navigator.virtualKeyboard.overlaysContent=true;navigator.virtualKeyboard.addEventListener('geometrychange',e=>{if(KB.app)return;KB.seen=true;kbSet(e.target.boundingRect.height)})}
if(window.visualViewport){const f=()=>{if(KB.app||self!==top||visualViewport.scale>1.05)return;const h=innerHeight-visualViewport.height;if(h>80||KB.vv){KB.vv=h>80;KB.seen=true;kbSet(h)}};visualViewport.addEventListener('resize',f)}
// Inside another page the browser keeps the height to itself, so allow for a usual one.
const kbGuess=()=>{clearTimeout(KB.t);KB.t=setTimeout(()=>{if(KB.app||KB.seen||self===top)return;const w=innerWidth>innerHeight;kbSet(kbField()&&KB.touch&&!KB.keys&&matchMedia('(pointer:coarse)').matches?Math.min(innerHeight*.55,screen.height*(w?.46:.36)):0)},260)};
addEventListener('pointerdown',e=>KB.touch=e.pointerType==='touch',{capture:true,passive:true});
// A real keyboard names its keys. The one on the screen does not.
addEventListener('keydown',e=>{if(e.isTrusted&&e.code&&e.key!=='Unidentified'&&e.keyCode!==229&&!KB.keys){KB.keys=true;kbGuess()}},true);
document.addEventListener('focusin',()=>{kbGuess();if(KB.h)kbShow()});document.addEventListener('focusout',kbGuess);
document.addEventListener('input',()=>{if(KB.h&&kbField()?.isContentEditable)kbShow()});
