// Timers: several at once, saved with the app, and they ring from any area.
const TPRE=[[60,'1 min'],[300,'5 min'],[600,'10 min'],[1200,'20 min'],[2700,'45 min'],[3600,'1 hour']];
const timers=()=>S.timers=S.timers||[];
const tLeft=t=>t.end?Math.max(0,Math.ceil((t.end-Date.now())/1000)):t.left;
const tWord=s=>s>=3600?`${s/3600|0}:${pad((s%3600)/60|0)}:${pad(s%60)}`:`${pad(s/60|0)}:${pad(s%60)}`;
const tLen=s=>{const h=s/3600|0,m=(s%3600)/60|0,x=s%60;return[h&&`${h} hour${h>1?'s':''}`,m&&`${m} min`,x&&`${x} sec`].filter(Boolean).join(' ')};
function addTimer(d,n='',snd=S.snd0||'chime'){tAudio();timers().push({id:uid(),n,d,snd,left:d,end:Date.now()+d*1000});save();if(cur==='timer'||cur==='home')render()}

function timeV(el){const v=timers(),n=v.length,tall=view.clientHeight>view.clientWidth;
el.innerHTML=`<div class="tms"><header><h1>Timers</h1><div class="row">${TPRE.map(([s,l])=>`<button class="btn" data-act="tadd" data-id="${s}">${l}</button>`).join('')}<button class="btn" data-act="tcustom">${ic('plus')}Custom</button></div></header>${n?`<div class="tmg" style="--tc:${tall?(n>3?2:1):n===4?2:Math.min(3,n)}">${v.map(t=>{const nm=esc(t.n||tLen(t.d));return`<section class="tmr ${t.over?'over':''}" data-id="${esc(t.id)}" aria-label="${nm} timer"><i class="tmf"></i><div class="tmh"><span>${nm}</span><button class="ib" data-act="tdel" data-id="${esc(t.id)}" aria-label="Remove ${nm} timer">${ic('x')}</button></div><b class="tmx"></b><div class="row">${t.over?`<button class="btn" data-act="tstop" data-id="${esc(t.id)}">Stop</button><button class="btn" data-act="tagain" data-id="${esc(t.id)}">Again</button>`:`<button class="btn" data-act="tgo" data-id="${esc(t.id)}">${ic(t.end?'pause':'play')}${t.end?'Pause':'Resume'}</button><button class="btn" data-act="tplus" data-id="${esc(t.id)}" aria-label="Add one minute">+1 min</button>`}</div></section>`}).join('')}</div>`:'<div class="tme"><h2>No timers running</h2><p>Tap a length to start one. You can run several at once.</p></div>'}</div>`;tShow()}

function tShow(){const v=timers();let rang=null;v.forEach(t=>{if(t.end&&t.end<=Date.now()){t.end=0;t.left=0;t.over=1;rang=t}});
if(rang){save();ring(rang);if(cur==='timer'||cur==='home')render();return}
$$('.tmr').forEach(e=>{const t=v.find(t=>t.id===e.dataset.id);if(!t)return;const s=tLeft(t),x=$('.tmx',e),w=t.over?'Done':tWord(s);if(x.textContent!==w){x.innerHTML=w.replace(/:/g,'<i>:</i>');x.classList.toggle('long',w.length>5)}$('.tmf',e).style.scale=`1 ${t.over?1:t.end?Math.min(1,(t.end-Date.now())/1000/t.d):Math.min(1,s/t.d)}`});
$$('.tmm').forEach(e=>{const o=v.some(t=>t.over),r=v.filter(t=>t.end).sort((a,b)=>a.end-b.end)[0]||v[0];e.textContent=o?'Done':r?tWord(tLeft(r)):'Set one';e.previousElementSibling.textContent=v.length>1?`${v.length} timers`:r?.n||'Timer'})}
setInterval(tShow,250);

/* Seven sounds, all made here from plain tones. Each repeats for a minute or until stopped. */
// Left open, even silence keeps the processor busy, so sound closes again when nothing has played for a while.
let tCtx=null,tRing=0,tOut=null,tNap=0;const tAudio=()=>{try{tCtx=tCtx||new AudioContext;tCtx.resume();clearTimeout(tNap);tNap=setTimeout(()=>tCtx.suspend(),8000)}catch{}};
// One struck note: a quick rise, then a long fade. parts are [times the pitch, loudness, share of the length].
function strike(c,out,f,t,len,vol,parts=[[1,1,1]],rise=.03){parts.forEach(([m,v,d])=>{const o=c.createOscillator(),g=c.createGain(),end=t+len*d;o.frequency.value=f*m;g.gain.setValueAtTime(0,t);g.gain.linearRampToValueAtTime(vol*v,t+rise);g.gain.exponentialRampToValueAtTime(.0005,end);o.connect(g).connect(out);o.start(t);o.stop(end+.05)})}
function chirp(c,out,t,a,b,len,vol){const o=c.createOscillator(),g=c.createGain();o.frequency.setValueAtTime(a,t);o.frequency.exponentialRampToValueAtTime(b,t+len);g.gain.setValueAtTime(0,t);g.gain.linearRampToValueAtTime(vol,t+len*.3);g.gain.linearRampToValueAtTime(0,t+len);o.connect(g).connect(out);o.start(t);o.stop(t+len+.02)}
const SOUNDS={
chime:['Chime',(c,o,t)=>[523.25,659.25,783.99].forEach((f,i)=>strike(c,o,f,t+i*.22,1.4,.16))],
bell:['Bell',(c,o,t)=>strike(c,o,440,t,3.2,.17,[[1,1,1],[2,.55,.7],[2.76,.4,.45],[5.4,.18,.2]],.006)],
marimba:['Marimba',(c,o,t)=>[392,523.25,659.25,523.25,783.99].forEach((f,i)=>strike(c,o,f,t+i*.17,.55,.24,[[1,1,1],[3.93,.22,.3]],.004))],
harp:['Harp',(c,o,t)=>[261.63,329.63,392,493.88,587.33,783.99].forEach((f,i)=>strike(c,o,f,t+i*.11,1.9,.13,[[1,1,1],[2,.35,.6],[3,.14,.4]],.008))],
birds:['Birdsong',(c,o,t)=>[[0,2600,3500,.11],[.16,2700,3700,.11],[.32,3600,2500,.18],[.85,3000,4000,.08],[.96,3000,4000,.08],[1.07,3000,4000,.08],[1.2,3900,2700,.22]].forEach(([d,a,b,l])=>chirp(c,o,t+d,a,b,l,.11))],
bowl:['Singing bowl',(c,o,t)=>strike(c,o,293.66,t,3.8,.13,[[1,1,1],[1.006,.8,1],[2.71,.5,.75],[2.722,.4,.75],[5.15,.12,.35]],.12)],
musicbox:['Music box',(c,o,t)=>[1567.98,1318.51,1046.5,1174.66,1318.51,1046.5].forEach((f,i)=>strike(c,o,f,t+i*.24,1.1,.13,[[1,1,1],[2.02,.2,.4],[5.2,.08,.12]],.003))]};
// A new sound fades out the one before it, so quick taps do not pile up.
function chime(id){tAudio();if(!tCtx)return;const n=tCtx.currentTime;tOut?.gain.setTargetAtTime(0,n,.04);tOut=tCtx.createGain();tOut.gain.value=sdGain();tOut.connect(tCtx.destination);(SOUNDS[id]||SOUNDS.chime)[1](tCtx,tOut,n+.02)}
function ring(t){let n=0;clearInterval(tRing);chime(t.snd);navigator.vibrate?.([200,100,200]);tRing=setInterval(()=>{if(++n>14||!timers().some(t=>t.over))return clearInterval(tRing);chime((t.over&&timers().includes(t)?t:timers().find(t=>t.over)).snd)},4000);
if(cur==='timer')return;toast(`${t.n||tLen(t.d)} timer is done`,'Stop',()=>tStop());clearTimeout(tT)}
function tStop(id){S.timers=timers().filter(t=>!(t.over&&(!id||t.id===id)));if(!S.timers.some(t=>t.over)){clearInterval(tRing);$('#toast').hidden=true}save();if(cur==='timer'||cur==='home')render()}

/* pick any length */
const WH=[['Hours',24,0],['Minutes',60,15],['Seconds',60,0]];
function timerSheet(){sheet(`${hd('Custom timer')}<form id="tmf"><div class="whs">${WH.map(([n,c])=>`<div><span class="un">${n}</span><div class="wh" tabindex="0" role="spinbutton" aria-label="${n}" aria-valuemin="0" aria-valuemax="${c-1}">${Array.from({length:c},(_,i)=>`<i>${i}</i>`).join('')}</div></div>`).join('')}</div><label for="tm-n">Name, if you like</label><input id="tm-n" maxlength="24" autocomplete="off" placeholder="Pasta"><label id="tm-sl">Sound</label><div class="tags snds" role="radiogroup" aria-labelledby="tm-sl">${Object.entries(SOUNDS).map(([k,[n]])=>`<button type="button" class="tag plain" role="radio" aria-checked="${k===(SOUNDS[S.snd]?S.snd:'chime')}" data-act="tsnd" data-id="${k}">${n}</button>`).join('')}</div><div class="row act"><button class="btn" id="tm-go"></button></div></form>`);
$$('.wh').forEach((w,i)=>{w.scrollTop=WH[i][2]*48;w.onscroll=whRead;w.onclick=e=>{if(e.target.tagName==='I')w.scrollTo({top:+e.target.textContent*48,behavior:still.matches?'auto':'smooth'})};w.onkeydown=e=>{const d={ArrowUp:-1,ArrowDown:1,PageUp:-10,PageDown:10}[e.key];if(d){e.preventDefault();w.scrollTop=(Math.round(w.scrollTop/48)+d)*48}}});whRead()}
const whVal=()=>$$('.wh').map(w=>Math.round(w.scrollTop/48)),whSec=()=>{const[h,m,s]=whVal();return h*3600+m*60+s};
function whRead(){if(!$('#tm-go'))return;const v=whVal(),s=whSec();$$('.wh').forEach((w,i)=>w.setAttribute('aria-valuenow',v[i]));$('#tm-go').disabled=!s;$('#tm-go').style.opacity=s?1:.4;$('#tm-go').textContent=s?`Start ${tLen(s)}`:'Pick a length'}
document.addEventListener('submit',e=>{if(e.target.id!=='tmf')return;const s=whSec();if(!s)return;const n=$('#tm-n').value.trim(),k=$('.snds [aria-checked=true]')?.dataset.id;tOut?.gain.setTargetAtTime(0,tCtx.currentTime,.04);S.snd=k;closeSheet();addTimer(s,n,k)});

Object.assign(ACT,{tsnd(k,b){$$('.tag',b.parentNode).forEach(x=>x.setAttribute('aria-checked',x===b));tAudio();chime(k)},tadd:s=>addTimer(+s),tcustom:timerSheet,tstop:tStop,
tgo(id){const t=find(timers(),id);if(!t||t.over)return;if(t.end){t.left=tLeft(t);t.end=0}else t.end=Date.now()+t.left*1000;save();render()},
tplus(id){const t=find(timers(),id);if(!t)return;t.left=tLeft(t)+60;t.d=Math.max(t.d,t.left);if(t.end)t.end+=60000;save();render()},
tagain(id){const t=find(timers(),id);t.over=0;t.left=t.d;t.end=Date.now()+t.d*1000;if(!timers().some(t=>t.over)){clearInterval(tRing);$('#toast').hidden=true}save();render()},
tdel(id){const i=timers().findIndex(t=>t.id===id),t=timers()[i];if(!t)return;if(t.over)return tStop(id);timers().splice(i,1);save();render();toast('Timer removed','Undo',()=>{timers().splice(i,0,t);save();render()})}});
