// Moon phases for the calendar, the home screen and the night sky.
const QNAME=['New moon','First quarter','Full moon','Last quarter'];
// Principal phases by local date, found a stretch at a time and kept.
const MQ={map:{},from:Infinity,to:-Infinity};
function moonDay(k){const t=+unkey(k);if(t<MQ.from||t>MQ.to){MQ.map={};MQ.from=t-60*864e5;MQ.to=t+60*864e5;let q=Astronomy.SearchMoonQuarter(new Date(MQ.from-864e5));while(+q.time.date<MQ.to+2*864e5){MQ.map[key(q.time.date)]={q:q.quarter,d:q.time.date};q=Astronomy.NextMoonQuarter(q)}}return MQ.map[k]}
// A small moon, lit on the side it is lit in the sky. South of the equator it is mirrored.
function moonSvg(p,s=22){const w=(p%360+360)%360,wax=w<180,k=Math.cos((wax?w:360-w)*Math.PI/180),flip=wax===(place().la<0);return`<svg class="moon" width="${s}" height="${s}" viewBox="-11 -11 22 22" aria-hidden="true"><circle r="10" fill="#39425e"/><path d="M0-10A10 10 0 0 1 0 10A${Math.abs(k*10).toFixed(2)} 10 0 0 ${k>0?0:1} 0-10z" fill="#ffe9a8" ${flip?'transform="scale(-1 1)"':''}/><circle r="10" fill="none" stroke="#39425e" stroke-width="1.200"/></svg>`}
const moonMark=(k,tap)=>{const m=moonDay(k);if(!m)return'';const n=QNAME[m.q],b=moonSvg(m.q*90,tap?24:20);return tap?`<button class="mn" data-act="moon" data-id="${+m.d}" aria-label="${n}, see it in the sky">${b}<em>${n}</em></button>`:`<span class="mn" role="img" aria-label="${n}">${b}</span>`};
function moonPic(c,p){const[g,w,h,d]=sizeCanvas(c);if(!w)return;g.setTransform(d,0,0,d,0,0);g.clearRect(0,0,w,h);const R=Math.min(w,h)/2-2,q=(p<180)===(place().la>=0)?0:Math.PI;moonDisc(g,w/2,h/2,R,p,q)}
const nextFull=()=>Astronomy.SearchMoonPhase(180,new Date(),40).date;
// Open the night sky on the moon at its highest that night.
ACT.moon=ts=>{const t=ts?new Date(+ts):new Date(),n=ts?night(new Date(+unkey(key(t))+432e5)):night(),o=obs();let b=null;for(let x=+n.set;x<=+n.rise;x+=9e5){const h=hor('Moon',new Date(x),o);if(!b||h.altitude>b.h.altitude)b={x,h}}
K.nt=night();K.ref=n;K.free=true;if(b.h.altitude<4){K.t=+n.set+108e5;K.sel=null;toast(moonInfo(t).f<.05?'New moon. The night is at its darkest.':'The moon is up in the daytime.')}else{K.t=b.x;aim('Moon',new Date(b.x))}cur==='sky'?K.ask():go('sky')};
BLOCKS.moon=['Moon',1,2,1,1];
BODY.moon=el=>{const m=moonInfo(new Date());el.innerHTML=`<button class="h-moon" data-act="moon" aria-label="Moon: ${m.n}"><canvas></canvas><span><b>${m.n}</b>${Math.round(m.f*100)}% lit</span></button>`;moonPic($('canvas',el),m.p)};
