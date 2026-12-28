// Sample data and small helpers. Everything here is made up.
const pad=n=>String(n).padStart(2,'0');
const key=d=>`${d.getFullYear()}-${pad(d.getMonth()+1)}-${pad(d.getDate())}`;
const day=(o=0,from=new Date())=>new Date(from.getFullYear(),from.getMonth(),from.getDate()+o);
const unkey=k=>{const[y,m,d]=k.split('-').map(Number);return new Date(y,m-1,d)};
const daysApart=(a,b)=>Math.round((unkey(b)-unkey(a))/864e5);
const esc=s=>String(s??'').replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
// Colors and note text can come from another screen, so only a real color and plain formatting get through.
const hex=(c,or='#5a5f66')=>/^#[0-9a-f]{6}$/i.test(c)?c:or;
function noteHtml(h){const d=new DOMParser().parseFromString(String(h??''),'text/html'),ok=/^(P|DIV|BR|H1|H2|H3|UL|OL|LI|B|STRONG|I|EM|U|S|SPAN)$/;d.querySelectorAll('script,style,iframe,object,embed,template,svg,math,noscript,textarea,title,select').forEach(x=>x.remove());
[...d.body.querySelectorAll('*')].reverse().forEach(x=>{if(!ok.test(x.tagName))return x.replaceWith(...x.childNodes);[...x.attributes].forEach(a=>x.removeAttribute(a.name))});return d.body.innerHTML}
// Something is on its way. It shows only after a moment, so quick answers do not flicker.
const wt=t=>`<span class="wt" role="status"><i></i><i></i><i></i><span>${esc(t)}</span></span>`,skel=(n,c='')=>`<div class="sk ${c}" aria-hidden="true"></div>`.repeat(n);
const uid=()=>Math.random().toString(36).slice(2,9);
// Making a formatter is slow and a calendar page needs dozens, so each one is made once.
const FMT=new Map,fmtr=o=>{const k=JSON.stringify(o);let f=FMT.get(k);if(!f)FMT.set(k,f=new Intl.DateTimeFormat(undefined,o));return f},fmt=(d,o)=>fmtr(o).format(d);
const clock=m=>{const d=new Date(2024,0,1,0,m),o={hour:h24?'2-digit':'numeric',hourCycle:h24?'h23':'h12'};return fmt(d,m%60||h24?{...o,minute:'2-digit'}:o)};
let h24=new Intl.DateTimeFormat(undefined,{hour:'numeric'}).resolvedOptions().hour12===false;
let WS=1;try{WS=new Intl.Locale(navigator.language).region==='US'?0:1}catch{}
const hm=m=>`${pad(m/60|0)}:${pad(m%60)}`,mh=s=>{const[a,b]=s.split(':').map(Number);return a*60+b};

const COLORS=[['#1f4fd8','Blue'],['#8ccdfb','Sky'],['#17705a','Green'],['#a8d672','Lime'],['#ffcf33','Yellow'],['#ff8465','Coral'],['#c2263e','Red'],['#ffb3cf','Pink'],['#6b3fc4','Purple'],['#5a5f66','Gray']];
const TAGS=()=>[{id:'you',name:'Alex',c:'#1f4fd8'},{id:'sam',name:'Sam',c:'#ff8465'},{id:'mia',name:'Mia',c:'#ffcf33'},{id:'all',name:'Shared',c:'#17705a'}];

const ICON={sleep:'M20 14.5A8 8 0 1 1 10.5 5a6.3 6.3 0 0 0 9.5 9.5zM15 3h5l-5 6h5',refresh:'M20 5v5h-5M20 10a8 8 0 1 0 .3 4.500',
sound:'M4 9.500h3.500L12 5.500v13l-4.500-4H4zM15.500 9a4.200 4.200 0 0 1 0 6M18 6.500a8 8 0 0 1 0 11',
text:'M5 6.500V5h14v1.500M12 5v14M9.500 19h5',move:'M12 4v16M4 12h16M9.500 6.500 12 4l2.500 2.500M9.500 17.500 12 20l2.500-2.500M6.500 9.500 4 12l2.500 2.500M17.500 9.500 20 12l-2.500 2.500',down:'M6 9l6 6 6-6',check:'M5 12.500l4.500 4.500L19 7.500',apps:'M4.500 4.500h6v6h-6zM13.500 4.500h6v6h-6zM4.500 13.500h6v6h-6zM13.500 13.500h6v6h-6z',minus:'M6 12h12',
settings:'M4 7h9M17 7h3M15 4.500v5M4 17h3M11 17h9M9 14.500v5',
home:'M4 11 12 4l8 7v9h-5.5v-6h-5v6H4z',calendar:'M4 6h16v14H4zM4 10.5h16M8.5 3.5V7M15.5 3.5V7',reminders:'M4 6.5 5.6 8 8.4 5M4 13.500l1.600 1.500 2.800-3M4 20h4M12 7h8M12 14h8M12 20h8',
weather:'M8 5.500V4M3.700 9.800H2.500M5 6.800l-1-1M11 6.800l1-1M5.200 11.600a3.200 3.200 0 1 1 5.600-3M8.500 19.500a3.800 3.800 0 0 1-.3-7.600 5 5 0 0 1 9.500 1 3.400 3.400 0 0 1-.4 6.600z',
board:'M4 18c3-9 5-12 6.500-11S8 15 10 15s3-5 5-5-1 5 1 5 2-1 4-2M4 21h16',notes:'M5 4h14v11l-5 5H5zM14 20v-5h5M8.500 8.500h7M8.500 12h4',photos:'M3.500 5h17v14h-17zM4 17l5-5.500 4 4 2.500-2.500 5 4.500M15.500 9.200h.01',
more:'M5 5h5v5H5zM14 5h5v5h-5zM5 14h5v5H5zM16.500 14v5M14 16.500h5',plus:'M12 5v14M5 12h14',x:'M6 6l12 12M18 6 6 18',left:'M14.500 5.500 8 12l6.500 6.500',right:'M9.500 5.500 16 12l-6.500 6.500',
pen:'M5 19l1-4L16.500 4.500l3 3L9 18zM14 7l3 3',marker:'M8 13 15.500 4l4.500 4-7.500 9zM8 13l4.500 4-2 2H5.500zM4 21.500h16',eraser:'M9 19 4 14 14 4l6.500 6.500L12 19zM8.500 9.500l6.500 6.500M9 19h11',sticky:'M5 5h14v9l-5 5H5zM14 19v-5h5',undo:'M8 5 4 9l4 4M4 9h10a5.500 5.500 0 0 1 0 11H9',redo:'M16 5l4 4-4 4M20 9H10a5.500 5.500 0 0 0 0 11h5',fit:'M4 9V4h5M15 4h5v5M20 15v5h-5M9 20H4v-5',
trash:'M5 7h14M9.500 7V4.500h5V7M7 7l1 13h8l1-13',heart:'M12 20C4 14 3.500 10.500 4 8.500 5 5 10 4.500 12 8.500 14 4.500 19 5 20 8.500c.5 2 0 5.500-8 11.500z',play:'M8 5l11 7-11 7z',pause:'M8 5v14M16 5v14',list:'M9 7h11M9 12h11M9 17h11M4.500 7h.01M4.500 12h.01M4.500 17h.01',
sky:'M12 3.500l1.900 5.100 5.100 1.900-5.100 1.900L12 17.500l-1.900-5.100L5 10.500l5.100-1.900zM19 16v4M17 18h4M5 17v3M3.500 18.500h3',sun:'M12 8a4 4 0 1 0 0 8 4 4 0 0 0 0-8zM12 2.500v2M12 19.500v2M2.500 12h2M19.500 12h2M5.300 5.300l1.400 1.400M17.300 17.300l1.400 1.400M5.300 18.700l1.400-1.400M17.300 6.700l1.400-1.400',moon:'M19.500 14.500A8 8 0 1 1 10 4.200a6.500 6.500 0 0 0 9.500 10.300z',cloud:'M7.500 18.500a4.200 4.200 0 0 1-.3-8.400 5.500 5.500 0 0 1 10.500 1 3.700 3.700 0 0 1-.4 7.400z',rain:'M7.500 14.500a4 4 0 0 1-.3-8 5.400 5.400 0 0 1 10.300 1 3.500 3.500 0 0 1-.4 7zM8.500 17.500l-1 3M12.500 17.500l-1 3M16.500 17.500l-1 3',snow:'M7.500 14.500a4 4 0 0 1-.3-8 5.400 5.400 0 0 1 10.300 1 3.500 3.500 0 0 1-.4 7zM8 18.500h.01M12 18.500h.01M16 18.500h.01M10 21h.01M14 21h.01',
timer:'M12 6.500a7 7 0 1 0 0 14 7 7 0 0 0 0-14zM12 10v3.500l2 1.500M9.500 3.500h5',meals:'M7 4v16M4.500 4v4.500a2.500 2.500 0 0 0 5 0V4M17 20v-7M17 13c-3-1-3-8 0-9z',chores:'M14 4l-3 8M7 12h8l2 8H5zM9 20l.5-4M13 20l-.5-4',house:'M4 11 12 4l8 7v9H4zM12 11v4M10 13.500a2.800 2.800 0 1 0 4 0',music:'M9 18V6l10-2v12M9 18a2.500 2.500 0 1 1-5 0 2.500 2.500 0 0 1 5 0zM19 16a2.500 2.500 0 1 1-5 0 2.500 2.500 0 0 1 5 0z'};
const ic=n=>`<svg class="i" viewBox="0 0 24 24" aria-hidden="true"><path d="${ICON[n]}"/></svg>`;

const AREAS=[
['home','Home','#fff'],['calendar','Calendar','#9db7ff'],['reminders','Reminders','#ff8465'],['weather','Weather','#8ccdfb'],['board','Board','#fff'],['notes','Notes','#ffcf33'],['photos','Photos','#d9d9d4'],['sky','Night sky','#b9c6ff']];
const EXTRA=[
['meals','Meals','#b9e3a5','Dinner for each day of the week.'],['timer','Timer','#ff5a36','Several countdowns at once, readable across the room.'],
['chores','Chores','#d6c3ff','Rotating jobs with a name on each. Placeholder.'],['house','House','#ffe08a','Lights, heating and locks. Placeholder.'],['music','Music','#ffc0d6','What is playing, and where. Placeholder.']];

const SAMPLE=()=>{
const e=(o,s,d,t,w,p='',n)=>({id:uid(),day:key(day(o)),s:mh(s),e:mh(s)+d,t,w,p,...(n&&{n}),sample:1});
const r=(t,l,o,w='you',done=0)=>({id:uid(),t,l,due:o===null?null:key(day(o)),w,done,sample:1});
return{v:1,seed:key(new Date()),mode:'shared',pins:[],unit:(navigator.language||'').startsWith('en-US')?'F':'C',
events:[
e(0,'08:30',60,'Swim class','mia','Community pool','Goggles are in the blue bag.'),e(0,'10:15',75,'Call with the builder','you','Phone','Can the socket move left by 8 inches?'),e(0,'13:00',90,'Lunch with Priya','you','Corner Café'),e(0,'15:45',45,'Collect the bikes','sam','Repair shop'),e(0,'18:30',150,'Dinner at Nana’s','all','14 Alder Road','Bring the apple pie.'),
e(-3,'09:00',60,'Dentist','sam'),e(-3,'16:00',90,'Soccer','mia'),e(-2,'11:00',60,'Quarterly review','you'),e(-2,'19:00',120,'Choir','sam'),e(-1,'12:30',60,'Lunch run','you'),e(-1,'17:30',60,'Piano lesson','mia'),
e(1,'10:00',120,'Farmers’ market','all','Town square','Cash for the egg stall.'),e(1,'16:00',60,'Piano practice','mia'),e(2,'09:30',60,'Team planning','you'),e(2,'10:00',90,'Car service','sam'),e(2,'17:00',60,'Soccer','mia'),e(3,'08:00',45,'Run with Theo','you'),e(3,'14:00',60,'School meeting','sam'),e(4,'11:00',90,'Design review','you'),e(4,'18:00',90,'Book club','sam'),e(5,'09:00',60,'Dentist','mia'),e(5,'19:30',150,'Film night','all'),e(6,'13:00',180,'Hike at the reservoir','all'),e(8,'10:00',60,'Vet, annual check','sam'),e(9,'15:00',60,'Eye test','you'),e(12,'18:00',180,'Mia’s birthday party','all'),e(-6,'10:00',90,'Community garden','sam'),e(-9,'18:30',120,'Dinner club','you'),e(15,'09:00',480,'Workshop in the city','you')],
lists:['Household','Shopping','School','Work'],
todos:[r('Pay the water bill','Household',-1),r('Take out the trash','Household',0,'sam'),r('Book the chimney sweep','Household',0),r('Sign the trip form','School',0),r('Return library books','School',2,'mia'),r('Change the hallway bulb','Household',4,'sam'),r('Oat milk','Shopping',null),r('Lemons','Shopping',null),r('Birthday candles','Shopping',10),r('Dish soap','Shopping',null,'sam',1),r('Send the invoice','Work',1),r('Book train to the city','Work',5)],
notes:[
{id:uid(),t:'Kitchen measurements',b:'<p>The counter runs 11 ft 3 in from the window to the fridge. The alcove is 24½ in deep, so a 24 in oven fits with half an inch to spare.</p><h2>Ask the builder</h2><ul><li>Can the socket move left by 8 inches?</li><li>Lead time on the oak shelf</li><li>Who collects the old stove?</li></ul>',at:Date.now()-36e5,sample:1},
{id:uid(),t:'Mia’s birthday party',b:'<p>Ten children, two hours, one dog who must be kept out of the kitchen.</p><ul><li>Lemon cake, not chocolate</li><li>Treasure hunt in the garden</li><li>Ask Theo to bring the speaker</li></ul>',at:Date.now()-864e5,sample:1},
{id:uid(),t:'Books to borrow',b:'<ul><li>Something about bridges</li><li>The next one in the lighthouse series</li><li>A bird guide with good drawings</li></ul>',at:Date.now()-3*864e5,sample:1},
{id:uid(),t:'Sourdough timings',b:'<p>Feed at 8 in the morning. Mix at 2. Fold every half hour until 5. Overnight in the fridge, then 45 minutes at 450 °F with the lid on for the first 30.</p>',at:Date.now()-6*864e5,sample:1}],
meals:['Leek and potato soup','Roast chicken','Pasta with greens','Fish tacos','','Pizza night','Leftovers'],
fav:['lake','cake'],board:null}};

// Sample forecast: low, high, sky, wettest hour, chance of rain, wind km/h, UV. Degrees C.
const WXD=[[3,11,'cloud',15,65,18,2],[1,8,'sun',0,5,9,2],[4,10,'rain',10,85,31,1],[2,7,'rain',18,55,24,1],[-2,4,'snow',8,70,14,1],[-3,5,'sun',0,5,7,2],[1,9,'cloud',20,25,16,2]];
const RISE=7.5,SET=16.75,WORD={sun:'Clear',cloud:'Cloudy with some sun',rain:'Rain',snow:'Snow showers'};
function wx(o,h){const[lo,hi,c,ph,pm,w,uv]=WXD[o],n=WXD[Math.min(o+1,6)],f=h<6?.12-.02*h:h<15?Math.sin((h-6)/9*Math.PI/2):Math.cos((h-15)/9*Math.PI/2);
const base=h>18?lo+(n[0]-lo)*(h-18)/12:lo,t=base+(hi-base)*Math.max(0,f)+.12*Math.sin(h*1.9+o);
const p=Math.round(pm*Math.exp(-((h-ph)**2)/14)),wind=Math.round(w*(.7+.4*Math.sin((h-4)/20*Math.PI))),dark=h<RISE||h>=SET;
const sky=p>38?(t<2?'snow':'rain'):c==='sun'?(dark?'moon':'sun'):(h%5===1&&!dark)?'sun':'cloud';
return{t,p,wind,sky,feels:t-wind/9,hum:Math.round(62+p*.33-(t-lo)*1.4),uv:dark?0:Math.max(0,Math.round(uv*Math.sin((h-RISE)/(SET-RISE)*Math.PI)))}}
