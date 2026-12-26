// Brightness and sound: what each screen in the house can set for itself.
const scSet=()=>S.screen={level:100,night:false,low:45,from:1260,to:390,...S.screen};
const sdSet=()=>S.sound={on:true,level:S.vol?Math.round(S.vol*50):50,touch:false,ahead:'off',tone:'bell',quiet:true,from:1260,to:420,...S.sound};
const between=(a,b,m=minNow())=>a>b?m>=a||m<b:m>=a&&m<b;

/* brightness */
// The installed app can offer window.TabletScreen.setBrightness(0 to 1) to turn the backlight down. Anywhere else a dark layer over the page does the job.
const dimEl=document.createElement('div');dimEl.id='dim';dimEl.setAttribute('aria-hidden','true');document.body.append(dimEl);
const scNight=()=>{const o=scSet();return o.night&&between(o.from,o.to)};
// The screensaver has its own night dimming, so the two do not add up. trial shows a level while its slider moves.
function scLevel(trial){const o=scSet();return trial??(scNight()&&!SVR.el?.matches('.night:not([hidden])')?Math.min(o.low,o.level):o.level)}
function scPaint(trial){const v=Math.max(10,Math.min(100,scLevel(trial)))/100;if(scPaint.v===v)return;scPaint.v=v;if(window.TabletScreen?.setBrightness){dimEl.style.opacity=0;try{TabletScreen.setBrightness(v)}catch{}}else dimEl.style.opacity=((1-v)*.88).toFixed(3)}
setInterval(()=>{if(!scPaint.hold)scPaint()},2000);

/* sound */
const sdGain=()=>{const o=sdSet();return o.on?(o.level/50):0};
const sdQuiet=()=>{const o=sdSet();return o.quiet&&between(o.from,o.to)};
// Browsers allow sound only after a touch, so the first one opens it.
addEventListener('pointerdown',()=>tAudio(),{capture:true,passive:true});
document.addEventListener('click',e=>{if(!sdSet().touch||sdQuiet()||!tCtx||!e.target.closest('button,[role=button],.ev'))return;const g=tCtx.createGain();g.gain.value=sdGain();g.connect(tCtx.destination);strike(tCtx,g,1150,tCtx.currentTime,.07,.05,[[1,1,1],[2.1,.3,.5]],.003)},true);

/* a chime before calendar events */
const told=new Map();
function sdEvents(){const o=sdSet();if(o.ahead==='off'||timers().some(t=>t.over))return;const m=minNow(),k=key(new Date()),e=S.events.find(e=>e.day===k&&!e.all&&!told.has(e.id+k+e.s)&&m>=e.s-o.ahead&&m<=e.s-o.ahead+2);if(!e)return;
told.set(e.id+k+e.s,1);if(!sdQuiet()){if(svOn())svStop();chime(o.tone)}const n=e.s-m;toast(`${e.t} ${n>0?`in ${n} minute${n>1?'s':''}`:'is starting'}`,'OK',()=>{});clearTimeout(tT);tT=setTimeout(()=>$('#toast').hidden=true,60000)}
setInterval(sdEvents,5000);

/* settings rows */
const sRng=(k,v,n,d,lo,icon)=>`<div class="sr srg"><div><b>${n}</b>${d?`<small>${d}</small>`:''}</div><label class="rng">${ic(icon)}<input type="range" data-rng="${k}" min="${lo}" max="100" step="5" value="${v}" aria-label="${n}" style="--v:${(v-lo)/(100-lo)}"><output>${v}%</output></label></div>`;
const sTones=(act,v,n,d)=>`<div class="sr wide"><div><b>${n}</b><small>${d}</small></div><div class="tags snds" role="radiogroup" aria-label="${n}">${Object.entries(SOUNDS).map(([k,s])=>`<button class="tag plain" role="radio" aria-checked="${k===v}" data-act="${act}" data-id="${k}">${s[0]}</button>`).join('')}</div></div>`;
const span15=(a,b)=>Array.from({length:(b-a)*2+1},(_,i)=>{const m=(a*60+i*30)%1440;return[m,clock(m)]});
const scRows=()=>{const o=scSet();return sRng('screen.level',o.level,'Brightness','',10,'sun')+sTog('screen.night','Dimmer at night','',o.night)+(o.night?sRng('screen.low',o.low,'Night brightness','',10,'moon')+sSel('screen.from',o.from,span15(18,25),'From')+sSel('screen.to',o.to,span15(4,10),'Until'):'')};
function sdPage(){const o=sdSet();return sTog('sound.on','Sounds','Turn off to silence everything, timers included',o.on)+(o.on?sRng('sound.level',o.level,'Volume','',5,'sound'):'')
+(o.on?sTones('ssnd',S.snd0||'chime','Timer sound','For the preset lengths. Custom timers can pick their own.'):'')
+`<h2>Calendar events</h2>`+sSel('sound.ahead',o.ahead,[['off','Off'],[0,'When it starts'],[5,'5 minutes before'],[10,'10 minutes before'],[15,'15 minutes before'],[30,'30 minutes before'],[60,'1 hour before']],'Remind this room','Shows the event on screen and plays a sound')+(o.on&&o.ahead!=='off'?sTones('atone',o.tone,'Event sound','Tap to hear it.'):'')
+(o.on?`<h2>Other</h2>`+sTog('sound.chores','Chore sounds','A soft note when a chore is checked off',o.chores!==false)+sTog('sound.touch','Touch sounds','A soft tick when you tap a button',o.touch)+sTog('sound.quiet','Quiet hours','Only timers make a sound',o.quiet)+(o.quiet?sSel('sound.from',o.from,span15(18,25),'From')+sSel('sound.to',o.to,span15(4,10),'Until'):''):'')}
ACT.atone=k=>{S.sound={...sdSet(),tone:k};save();tAudio();chime(k);sAgain()};
// Sliders change things as they move and are saved when let go.
document.addEventListener('input',e=>{const k=e.target.dataset?.rng;if(!k)return;const v=+e.target.value,[a,b]=k.split('.'),lo=+e.target.min;e.target.style.setProperty('--v',(v-lo)/(100-lo));e.target.nextElementSibling.textContent=v+'%';if(a==='screen'){scSet()[b]=v;scPaint.hold=1;scPaint(v)}else sdSet()[b]=v});
document.addEventListener('change',e=>{const k=e.target.dataset?.rng;if(!k)return;save();if(k==='sound.level'){tAudio();chime(S.snd0)}else{clearTimeout(scPaint.t);scPaint.t=setTimeout(()=>{scPaint.hold=0;scPaint()},1500)}});
scPaint();
