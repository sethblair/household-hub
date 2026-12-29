/* WeatherSky: an animated sky for a real place and time.
   const sky = new WeatherSky(element, {clearTop:true, face:90});
   sky.set({time:ms, lat, lon, cloud:0-100, rain:mm per hour, snow:bool, storm:bool, fog:bool, wind:km/h, windDir:deg, lines:bool});
   sky.destroy();
   Load stars.js first for real stars. It pauses off screen and holds still when the device asks for less motion. */
(()=>{
const R=Math.PI/180,cl=(v,a,b)=>v<a?a:v>b?b:v,mix=(a,b,t)=>a+(b-a)*t,sm=(a,b,v)=>{v=cl((v-a)/(b-a),0,1);return v*v*(3-2*v)};
const hex=h=>[1,3,5].map(i=>parseInt(h.slice(i,i+2),16)),mc=(a,b,t)=>a.map((v,i)=>mix(v,b[i],t)),css=(c,a=1)=>`rgba(${c.map(v=>Math.round(v))},${a})`;
const rng=s=>()=>{s|=0;s=s+0x6D2B79F5|0;let t=Math.imul(s^s>>>15,1|s);t=t+Math.imul(t^t>>>7,61|t)^t;return((t^t>>>14)>>>0)/4294967296};
const h2=(x,y)=>{let n=Math.imul(x,374761393)+Math.imul(y,668265263)|0;n=Math.imul(n^n>>>13,1274126177);return((n^n>>>16)>>>0)/4294967296};
const vn=(x,y)=>{const i=Math.floor(x),j=Math.floor(y),u=x-i,v=y-j,a=u*u*(3-2*u),b=v*v*(3-2*v);return mix(mix(h2(i,j),h2(i+1,j),a),mix(h2(i,j+1),h2(i+1,j+1),a),b)};
const fb=(x,y,n=5)=>{let s=0,a=.5;for(let i=0;i<n;i++){s+=a*vn(x,y);x=x*2.03+7;y=y*2.03+3;a*=.5}return s};
/* ---- astronomy, good to a fraction of a degree ---- */
const days=t=>t/864e5-10957.5,lst=(t,lon)=>(280.46062+360.98564737*days(t)+lon)*R;
const eq=(l,b)=>{const e=23.4397*R;return[Math.atan2(Math.sin(l)*Math.cos(e)-Math.tan(b)*Math.sin(e),Math.cos(l)),Math.asin(Math.sin(b)*Math.cos(e)+Math.cos(b)*Math.sin(e)*Math.sin(l))]};
const sunL=d=>{const m=(357.5291+.98560028*d)*R;return m+(1.9148*Math.sin(m)+.02*Math.sin(2*m)+282.9372+4.709e-5*d)*R};
const moonL=d=>{const L=218.316+13.176396*d,M=(134.963+13.064993*d)*R,F=(93.272+13.22935*d)*R,D=(297.85+12.190749*d)*R;const m=(357.5291+.98560028*d)*R,s=Math.sin;return[(L+6.289*s(M)+1.274*s(2*D-M)+.658*s(2*D)+.214*s(2*M)-.185*s(m)-.114*s(2*F)+.059*s(2*D-2*M)+.057*s(2*D-m-M)+.053*s(2*D+M)+.046*s(2*D-m)-.041*s(m-M)-.035*s(D)-.03*s(m+M))*R,5.128*Math.sin(F)*R]};
const hor=([ra,dec],t,la,lo)=>{const H=lst(t,lo)-ra,p=la*R;return{alt:Math.asin(Math.sin(p)*Math.sin(dec)+Math.cos(p)*Math.cos(dec)*Math.cos(H))/R,az:(Math.atan2(Math.sin(H),Math.cos(H)*Math.sin(p)-Math.tan(dec)*Math.cos(p))/R+180+360)%360,q:Math.atan2(Math.sin(H),Math.tan(p)*Math.cos(dec)-Math.sin(dec)*Math.cos(H)),ra,dec}};
const sun=(t,la,lo)=>hor(eq(sunL(days(t)),0),t,la,lo),moon=(t,la,lo)=>hor(eq(...moonL(days(t))),t,la,lo);
function phase(t){const d=days(t),[l,b]=moonL(d),s=sunL(d),e=Math.acos(cl(Math.cos(b)*Math.cos(l-s),-1,1)),wax=Math.sin(l-s)>0,lit=(1-Math.cos(e))/2;const age=((l-s)/R%360+360)%360;
 return{lit,wax,elong:e,name:['New moon','Waxing crescent','First quarter','Waxing gibbous','Full moon','Waning gibbous','Last quarter','Waning crescent'][age<8||age>352?0:age<82?1:age<98?2:age<172?3:age<188?4:age<262?5:age<278?6:7]}}
/* ---- star field as unit vectors, made once ---- */
let SF;
const vec=(ra,de)=>[Math.cos(de)*Math.cos(ra),Math.cos(de)*Math.sin(ra),Math.sin(de)];
const gal=(l,b)=>{const g=27.13*R,n=(122.93-l)*R;b*=R;const de=Math.asin(Math.sin(b)*Math.sin(g)+Math.cos(b)*Math.cos(g)*Math.cos(n));return vec(192.86*R+Math.atan2(Math.cos(b)*Math.sin(n),Math.sin(b)*Math.cos(g)-Math.cos(b)*Math.sin(g)*Math.cos(n)),de)};
const tint=bv=>bv<0?[170,195,255]:bv<3?[205,220,255]:bv<6?[250,248,255]:bv<10?[255,238,205]:bv<14?[255,215,165]:[255,185,135];
function field(){if(SF)return SF;const D=window.SKY_STARS,r=rng(7),g=()=>(r()+r()+r()-1.5)/1.5,st=[],dust=[],glow=[],lines=[];
 if(D){for(let i=0;i<D.s.length;i+=4)st.push([vec(D.s[i]*R,D.s[i+1]*R),D.s[i+2]/10,tint(D.s[i+3])]);for(const[n,c,k,ls]of D.l)lines.push([n,vec(c[0]*R,c[1]*R),k,ls.map(a=>{const o=[];for(let i=0;i<a.length;i+=2)o.push(vec(a[i]*R,a[i+1]*R));return o})])}
 for(let i=0;i<2600;i++)dust.push([vec(r()*6.283,Math.asin(2*r()-1)),.16+.3*r()]);
 for(let i=0;i<5200;i++){const l=r()*360,c=Math.exp(-((((l+180)%360-180)/70)**2)),b=g()*(9+7*c);if(Math.abs(b-2*Math.sin(l*R*3))<2.2&&c>.15&&vn(l*.12,b*.5)>.35)continue;if(r()<.35+.65*c)dust.push([gal(l,b),.12+.38*r()])}
 for(let i=0;i<900;i++){const l=r()*360,c=Math.exp(-((((l+180)%360-180)/65)**2)),b=g()*(7+7*c);if(Math.abs(b-1.5)<2&&c>.2)continue;const n=vn(l*.09,b*.2+9);if(n<.3)continue;glow.push([gal(l,b),(.35+.9*c)*n,c])}
 return SF={st,dust,glow,lines}}
const spr=(()=>{let c;return()=>{if(c)return c;c=document.createElement('canvas');c.width=c.height=64;const g=c.getContext('2d'),r=g.createRadialGradient(32,32,0,32,32,32);r.addColorStop(0,'rgba(200,208,255,1)');r.addColorStop(.5,'rgba(170,180,240,.32)');r.addColorStop(1,'rgba(150,160,230,0)');g.fillStyle=r;g.fillRect(0,0,64,64);return c}})();
/* ---- the moon: real dark plains and bright craters, lit from the true sun angle ---- */
const MARIA=[[-16,33,20],[17,28,12],[30,8,15],[59,17,8],[51,-8,11],[35,-15,6],[-55,20,20],[-50,2,17],[-40,38,10],[-17,-21,12],[-39,-24,8],[0,57,7],[-25,57,7],[25,56,6],[-23,-9,8],[3,13,5]],CRAT=[[-11,-43,2.6,1],[-20,10,2.6,.8],[-38,8,1.6,.6],[-47,24,1.6,.8],[60,-9,1.4,.4],[27,-70,2,.3],[45,45,2,.3]];
const sv=(lo,la)=>[Math.cos(la*R)*Math.sin(lo*R),Math.sin(la*R),Math.cos(la*R)*Math.cos(lo*R)];let MT,moonCache={};
/* The weather page runs in a frame of the app. It borrows the moon's surface from the app instead of working it out again. */
const SHARE=(()=>{try{return parent.skyShare??={}}catch{return{}}})();
function moonTex(n){if(MT??=SHARE.moon)return MT;const g=moonRows(n);while(!g.next().done);return MT}
let MG;function moonWarm(){if(MT??=SHARE.moon)return true;MG??=moonRows(260);for(let i=0;i<4;i++)if(MG.next().done)return true;return false}
function*moonRows(n){const o=new Float32Array(n*n),ma=MARIA.map(m=>[sv(m[0],m[1]),m[2]*R]),cr=CRAT.map(m=>[sv(m[0],m[1]),m[2]*R,m[3]]);
 for(let j=0;j<n;j++){yield;for(let i=0;i<n;i++){const x=(i+.5)/n*2-1,y=1-(j+.5)/n*2,q=x*x+y*y;if(q>1)continue;const z=Math.sqrt(1-q),w=(fb(x*3.2+20,y*3.2+30)-.5)*.62;let v=.9+(fb(x*11+3,y*11+8)-.5)*.2,dk=0;
  for(const[c,r]of ma){const a=Math.acos(cl(x*c[0]+y*c[1]+z*c[2],-1,1));dk=1-(1-dk)*(1-.92*(1-sm(r*.45,r*1.4,a+w*.3)))}v-=dk*(.27+.16*fb(x*8,y*8+50));
  for(const[c,r,b]of cr){const a=Math.acos(cl(x*c[0]+y*c[1]+z*c[2],-1,1)),an=Math.atan2(y-c[1],x-c[0]);v+=b*(.34*(1-sm(r*.4,r*1.4,a))+.2*Math.exp(-a/(r*7))*(.35+.65*Math.pow(vn(an*7+40,2),2)*2))}
  o[j*n+i]=cl(v,.2,1.12)}}SHARE.moon=MT=o}
function moonDisc(p,n=260){const k=n+'|'+Math.round(p.elong*40)+(p.wax?'w':'n');if(moonCache[k])return moonCache[k];const T=moonTex(260),sc=260/n,c=document.createElement('canvas');c.width=c.height=n;const g=c.getContext('2d'),im=g.createImageData(n,n),lx=Math.sin(p.elong)*(p.wax?1:-1),lz=-Math.cos(p.elong);
 for(let j=0;j<n;j++)for(let i=0;i<n;i++){const x=(i+.5)/n*2-1,y=1-(j+.5)/n*2,q=Math.sqrt(x*x+y*y);if(q>1)continue;const z=Math.sqrt(1-q*q),d=x*lx+z*lz,li=sm(-.03,.16,d)*(.62+.38*Math.pow(cl(d,0,1),.5)),v=T[Math.floor((j+.5)*sc)*260+Math.floor((i+.5)*sc)],a=4*(j*n+i),e=.05;im.data[a]=255*v*(li+e*.8);im.data[a+1]=250*v*(li+e);im.data[a+2]=236*v*(li+e*1.5);im.data[a+3]=255*sm(1,.985,q)*Math.max(li*1.2,.34)}
 g.putImageData(im,0,0);if(n===260)moonCache={[k]:c};return c}
/* A moon picture for icons and calendars: the phase at time t, on its own dark disc. South of the equator it is upside down, as seen there. */
function disc(t,px=88,lat=1){const c=document.createElement('canvas'),g=c.getContext('2d');c.width=c.height=px;g.fillStyle='#1b2337';g.beginPath();g.arc(px/2,px/2,px/2-.5,0,7);g.fill();if(lat<0){g.translate(px,px);g.rotate(Math.PI)}g.drawImage(moonDisc(phase(t),px),0,0);return c}
/* The next n new, first quarter, full and last quarter moons after t, as {t, q:0-3}. */
function phases(t,n=4){const el=x=>{const d=days(x);return((moonL(d)[0]-sunL(d))/R%360+360)%360},o=[];let q=Math.floor(el(t)/90)+1,x=t+(q*90-el(t))/12.19*864e5;for(let i=0;i<n;i++,q++){for(let j=0;j<8;j++)x-=(((el(x)-q*90)%360+540)%360-180)/12.19*864e5;o.push({t:x,q:q%4});x+=7.38*864e5}return o}
/* Moonrise and moonset between two times. */
function riseSet(a,b,la,lo){const f=x=>moon(x,la,lo).alt-.125,o={};let p=f(a);for(let x=a;x<b;x+=6e5){const y=f(x+6e5);if(p<0!==y<0)o[y>p?'rise':'set']??=x+6e5*p/(p-y);p=y}return o}
/* ---- colours by sun height ---- */
const PAL=[[-18,'#02040c','#060c20','#111c3c'],[-12,'#040919','#0b1636','#22305e'],[-6,'#0c1940','#2b3a7a','#8a6390'],[-2,'#1b3570','#666aa8','#f09a70'],[1,'#27569a','#8a9fc6','#ffb676'],[6,'#2767b6','#78abdd','#f8dcae'],[15,'#1c62bd','#569bdf','#c0dff3'],[40,'#1254b2','#3a87da','#a8d3f3']].map(([a,...c])=>[a,...c.map(hex)]);
const pal=a=>{if(a<=PAL[0][0])return PAL[0].slice(1);for(let i=1;i<PAL.length;i++)if(a<PAL[i][0]){const p=PAL[i-1],q=PAL[i],t=(a-p[0])/(q[0]-p[0]);return[1,2,3].map(j=>mc(p[j],q[j],t))}return PAL[PAL.length-1].slice(1)};
const FS=`precision highp float;uniform vec2 r;uniform float t,cov,hor,top,dark,storm,flash,fx,rot;uniform vec2 sun;uniform vec3 lit,shd,hz;
float h(vec2 p){p=fract(p*vec2(.1031,.1030));p+=dot(p,p.yx+33.33);return fract((p.x+p.y)*p.x*1.7);}
float n(vec2 p){vec2 i=floor(p),f=fract(p);f=f*f*(3.-2.*f);return mix(mix(h(i),h(i+vec2(1,0)),f.x),mix(h(i+vec2(0,1)),h(i+vec2(1,1)),f.x),f.y);}
float f4(vec2 p){float s=0.,a=.5;for(int i=0;i<6;i++){s+=a*n(p);p=mat2(1.6,1.2,-1.2,1.6)*p+3.1;a*=.5;}return s;}
float f3(vec2 p){float s=0.,a=.5;for(int i=0;i<4;i++){s+=a*n(p);p=mat2(1.6,1.2,-1.2,1.6)*p+3.1;a*=.5;}return s;}
void main(){vec2 u=vec2(gl_FragCoord.x,r.y-gl_FragCoord.y)/r.y;if(u.y>hor+.01){gl_FragColor=vec4(0);return;}
float e=clamp((hor-u.y)/hor,0.,1.);float cx=.5*r.x/r.y;float z=1./(e*.95+.16);
vec2 p=vec2((u.x-cx)*z*1.25,z*1.55)+vec2(t*.02,t*.004)+40.;
vec2 w=vec2(f3(p*.9+t*.006),f3(p*.9+9.2-t*.004));float d=f4(p*1.4+w*.8);
vec2 L=normalize(vec2(sun.x-u.x,(sun.y-u.y)*-1.+.02));vec2 lp=vec2(L.x*.2,-abs(L.y)*.16-.05);float d2=f3((p+lp)*1.4+w*.8);
float c0=mix(.70,.20,pow(cov,.8));float a=smoothstep(c0,c0+mix(.13,.34,cov),d);
float li=clamp(.56+(d-d2*1.04)*2.6,0.,1.);float thick=smoothstep(c0,c0+.42,d);
vec3 c=mix(shd,lit,li*(1.-thick*mix(.30,.62,dark)));
float sd=distance(vec2(u.x,u.y),sun);c+=lit*(1.-thick)*a*exp(-sd*5.)*.5*(1.-dark);
c=mix(c,shd*.55,storm*thick*.55*smoothstep(.0,.6,e));
float ci=smoothstep(.46,.86,f3(vec2(p.x*.55+t*.004,p.y*2.6)+w*.6+70.))*.34*smoothstep(.05,.3,cov)*(1.-cov);
c=mix(lit,c,step(.001,a));float A=max(a*mix(.93,1.,cov),ci);
c=mix(c,hz,smoothstep(.28,.0,e)*.72);A*=smoothstep(-.02,.09,e);
float fl=flash*(.25+1.6*exp(-pow((u.x*r.y/r.x-fx)*2.6,2.)))*(.4+li);c+=vec3(.72,.76,1.)*fl;
A*=1.-top*smoothstep(.42,.12,u.y)*(1.-cov*.55)*.75;gl_FragColor=vec4(clamp(c,0.,1.)*A,A);}`;
/* Still pictures are painted by the processor. The tablet's graphics chip left small stray squares in them. */
const soft=c=>{c.getContext('2d',{willReadFrequently:true});return c};
class WeatherSky{
 constructor(el,o={}){this.el=el;this.o={clearTop:false,face:90,...o};this.b=soft(this.mk());this.g=this.mk();this.f=this.mk();this.w=soft(this.mk());this.p=this.mk('div');this.p.style.cssText+=';overflow:hidden;opacity:0;transition:opacity .5s';this.L=soft(document.createElement('canvas'));this.N=soft(document.createElement('canvas'));this.calm=matchMedia('(prefers-reduced-motion: reduce)');this.gs=.6;this.fl=0;this.nextBolt=2500;this.lf=0;this.lr=0;this.seen=true;
  this.initGL();this.onLost=e=>{e.preventDefault();this.gl=null;this.g.style.display='none';this.need=1;this.wake()};this.g.addEventListener('webglcontextlost',this.onLost);
  this.ro=new ResizeObserver(()=>this.size());this.ro.observe(el);this.io=new IntersectionObserver(e=>{this.seen=e.at(-1).isIntersecting;this.wake()});this.io.observe(el);this.onShow=()=>{if(!document.hidden)this.wake()};document.addEventListener('visibilitychange',this.onShow);this.T0=performance.now();this.last=0;this.lg=-1e9;
  this.loop=n=>{this.raf=0;if(this.dead||document.hidden||!this.S||!this.W||!this.seen&&!this.shown())return;const w=this.painted?Math.max(this.live?0:(window.skyHold||0)-n,this.last+this.gap()-4-n):(this.due||0)-n;if(w>0)return this.wake(w);this.painted=1;this.frame(n);if(!this.rests())this.wake(this.falls()?0:this.gap()-4)};this.wake()}
 /* Asks for the next picture, now or in some milliseconds. Between pictures nothing runs, not even an empty animation frame. */
 wake(ms=0){if(this.dead||this.raf)return;clearTimeout(this.tm);const go=()=>{this.raf=this.raf||requestAnimationFrame(this.loop)};if(ms>24)this.tm=setTimeout(go,ms-10);else go()}
 /* Whether it is on the screen. The browser's own report can be old when Home is drawn again, and rain would then stand still, so the loop looks for itself before it stops. */
 shown(){const r=this.el.getBoundingClientRect();return this.seen=r.width>0&&r.bottom>0&&r.right>0&&r.top<innerHeight&&r.left<innerWidth}
 /* With o.still, a sky with nothing falling from it is painted once and then left alone until the weather, the time or its size changes. With o.still='all', rain, snow and storms hold still too. */
 rests(){return!!this.o.still&&this.settled()&&!(this.fl>.02)&&(this.o.still==='all'||!this.falls())}
 falls(){const S=this.S;return S.rr>.03||S.sn>.05&&S.rr>.02||S.stm>.5}
 settled(){const S=this.S,X=this.X;return !this.live&&!this.need&&!this.pend&&S.cc===X.cloud&&S.rr===X.rain&&S.sn===(X.snow?1:0)&&S.stm===(X.storm?1:0)&&S.fg===(X.fog?1:0)&&S.tt===X.time}
 /* Milliseconds between pictures. Light on water and slow clouds need far fewer than rain or lightning, and every one costs the whole screen a redraw.
    With o.slow, clouds and light move at half speed, and a settled sky with nothing falling is drawn 5 times a second.
    Rain and snow move 30 times a second, but as ready-made layers that only slide: see fall(). The scene behind them stands still, as one picture: see lay().
    Falling drops are timed by the screen itself, every second refresh. A timer is now and then late, and one late step shows. */
 gap(){return this.live&&!this.falls()?this.pace:!this.settled()||this.falls()?32:this.o.slow?200:this.W*this.H>4e5?50:66}
 mk(k='canvas'){const c=document.createElement(k);c.style.cssText='position:absolute;inset:0;width:100%;height:100%;pointer-events:none';c.setAttribute('aria-hidden','true');this.el.append(c);return c}
 initGL(){const gl=this.g.getContext('webgl',{premultipliedAlpha:true,antialias:false,powerPreference:'low-power'});if(!gl)return;const sh=(t,s)=>{const o=gl.createShader(t);gl.shaderSource(o,s);gl.compileShader(o);if(!gl.getShaderParameter(o,gl.COMPILE_STATUS))throw Error(gl.getShaderInfoLog(o));return o};
  try{const p=gl.createProgram();gl.attachShader(p,sh(gl.VERTEX_SHADER,'attribute vec2 a;void main(){gl_Position=vec4(a,0,1);}'));gl.attachShader(p,sh(gl.FRAGMENT_SHADER,FS));gl.linkProgram(p);gl.useProgram(p);gl.bindBuffer(gl.ARRAY_BUFFER,gl.createBuffer());gl.bufferData(gl.ARRAY_BUFFER,new Float32Array([-1,-1,3,-1,-1,3]),gl.STATIC_DRAW);const a=gl.getAttribLocation(p,'a');gl.enableVertexAttribArray(a);gl.vertexAttribPointer(a,2,gl.FLOAT,false,0,0);this.u=n=>gl.getUniformLocation(p,n);this.U={};for(const n of['r','t','cov','hor','top','dark','storm','flash','fx','sun','lit','shd','hz'])this.U[n]=this.u(n);this.gl=gl}catch(e){console.warn('Sky clouds fell back to plain ones:',e.message)}}
 size(force){const w=this.el.clientWidth,h=this.el.clientHeight;if(!w||!h||!force&&w===this.W&&h===this.H&&this.q===Math.min(devicePixelRatio||1,2))return;this.painted=0;this.W=w;this.H=h;this.q=Math.min(devicePixelRatio||1,2);this.bq=this.q;for(const c of[this.b,this.f,this.L,this.N]){c.width=Math.round(w*this.q);c.height=Math.round(h*this.q)}this.gsize();this.fc={};this.pk='';this.hy=h*(this.o.clearTop?.83:.82);this.seed();this.need=1;this.wake()}
 gsize(){this.g.width=Math.max(60,Math.round(this.W*this.gs));this.g.height=Math.max(60,Math.round(this.H*this.gs));this.lg=-1e9}
 set(s){const t={cloud:0,rain:0,snow:false,storm:false,fog:false,wind:8,windDir:270,lines:false,...s};t.rain=cl(+t.rain||0,0,200);t.cloud=cl(+t.cloud||0,0,100);if(!this.S)this.S={...t,cc:t.cloud,rr:t.rain,sn:t.snow?1:0,stm:t.storm?1:0,fg:t.fog?1:0,tt:t.time};const was=this.X;this.X=t;const same=JSON.stringify({...t,time:Math.round(t.time/3e5)});if(same===this.same&&Math.abs(t.time-this.S.tt)<108e5){if(!this.rests())this.wake();return}this.same=same;
  /* A step of a few hours moves the sun, moon and weather along in quick, lighter pictures, then one sharp picture fades in. A bigger jump, or other weather, is only that one picture. */
  const S=this.S,far=Math.abs(t.time-S.tt)>6e5;if(this.A&&(far||this.live)&&!this.calm.matches&&Math.abs(t.time-was.time)<216e5&&t.lat===was.lat&&t.lon===was.lon&&t.lines===was.lines){if(!this.live){this.live=1;this.pace??=50;this.lq??=.8;this.at=performance.now()-this.pace}this.moved=performance.now();this.jump=0;this.due=0;S.snow=t.snow;return this.wake()}
  this.live=0;if(this.A&&(far||Math.abs(t.cloud-S.cc)>3||Math.abs(t.rain-S.rr)>.2||['snow','storm','fog'].some((k,i)=>+!!t[k]!==Math.round([S.sn,S.stm,S.fg][i])))){this.jump=1;if(far)this.due=performance.now()+140}
  this.painted=0;Object.assign(this.S,{lat:t.lat,lon:t.lon,snow:t.snow,lines:t.lines});if(Math.abs(t.time-this.S.tt)>108e5||this.calm.matches)this.S.tt=t.time;this.need=1;this.wake()}
 /* Lays the picture as it is now over the next one and fades it out. */
 leave(){this.old?.remove();const c=this.old=this.mk();c.width=this.f.width;c.height=this.f.height;const g=c.getContext('2d');g.drawImage(this.b,0,0,c.width,c.height);if(!this.flat){if(this.gl){this.clouds(this.ct||0);g.drawImage(this.g,0,0,c.width,c.height)}g.drawImage(this.f,0,0)}c.animate([{opacity:1},{opacity:0}],{duration:380,easing:'ease-out',fill:'forwards'}).onfinish=()=>{c.remove();if(this.old===c)this.old=null}}
 /* In rain and snow the sky, clouds and hills are laid together into one still picture, and only the drops move over it. The tablet spends about as long on every layer it has to put together as on drawing one, and with all of them it could not keep the drops in even steps. Lightning needs the layers apart. */
 lay(on){if(on===!!this.flat)return false;this.flat=on;this.g.style.visibility=this.f.style.visibility=on?'hidden':'';return true}
 opt(o){Object.assign(this.o,o);this.size(true)}
 seed(){this.rings=[]}
 frame(n){const S=this.S,X=this.X,dt=Math.min(80,n-this.last||16);this.last=n;const calm=this.calm.matches;
  if(this.live&&n-this.moved>350&&Math.abs(S.tt-X.time)<24e4&&Math.abs(S.cc-X.cloud)<3){this.live=0;this.jump=1}
  if(this.live){if(n-this.at>=this.pace-6)this.glide(n);return this.fall(n,calm)}
  if(this.jump){this.jump=0;if(this.b.width&&!calm)this.leave();this.need=1}
  /* A change too small to fade in is one new picture as well: a whole repaint is slow on the tablet. */
  const o=[S.cc,S.rr,S.sn,S.stm,S.fg,S.tt].join();Object.assign(S,{cc:X.cloud,rr:X.rain,sn:X.snow?1:0,stm:X.storm?1:0,fg:X.fog?1:0,tt:X.time});
  if(this.lay(this.falls()&&S.stm<=.5&&!calm))this.need=1;
  if(this.need||o!==[S.cc,S.rr,S.sn,S.stm,S.fg,S.tt].join()){if(this.need||n-(this.bt||0)>45){this.need=0;this.bt=n;this.back();this.fd=1;this.lg=-1e9}else this.need=0,this.pend=1}else if(this.pend){this.pend=0;this.need=1}
  this.bolt(n,dt,calm);if(this.gl&&(n-this.lg>(calm?1e12:this.fl>.02?30:this.flat||this.falls()&&this.o.still?1e8:this.o.slow||this.falls()?190:75))){const a=performance.now();this.clouds(this.ct=calm?40:(n-this.T0)/(this.o.slow?2e3:1e3));this.lg=n;const c=performance.now()-a;this.gc=mix(this.gc??c,Math.max(c,(dt>this.gap()+30?30:0)),.1);if(!this.flat&&this.gc>24&&this.gs>.22){this.gs*=.75;this.gc=8;this.gsize()}}
  const lit=this.fl>.02,fresh=this.fd;if(fresh||lit||this.wasLit||!this.flat&&this.stirs()&&n-this.lf>(this.falls()?185:0)){this.fd=0;this.wasLit=lit;this.lf=n;this.front(n,dt,calm)}
  if(this.flat&&fresh){const g=this.b.getContext('2d'),w=this.b.width,h=this.b.height;g.save();g.setTransform(1,0,0,1,0,0);g.globalAlpha=1;g.globalCompositeOperation='source-over';if(this.gl)g.drawImage(this.g,0,0,w,h);g.drawImage(this.f,0,0,w,h);g.restore()}
  this.fall(n,calm)}
 /* One light picture on the way to the hour asked for. They come only as fast as they can be drawn with time to spare, so a finger is never kept waiting. */
 glide(n){const S=this.S,X=this.X,k=1-Math.exp(-cl(n-this.at,16,250)/200),to=(a,b)=>a+(b-a)*k,a=performance.now();this.at=this.bt=n;S.cc=to(S.cc,X.cloud);S.rr=to(S.rr,X.rain);S.sn=to(S.sn,X.snow?1:0);S.stm=to(S.stm,X.storm?1:0);S.fg=to(S.fg,X.fog?1:0);S.tt=to(S.tt,X.time);
  this.lay(false);this.fl=0;this.back();if(this.gl){this.clouds(this.ct=(n-this.T0)/(this.o.slow?2e3:1e3));this.lg=n}this.lf=n;this.front(n,16,false);requestAnimationFrame(()=>setTimeout(()=>{this.pace=mix(this.pace,cl((performance.now()-a)*2,45,160),.4);if(this.pace>110)this.lq=.6}))}
 /* Whether anything in the scene itself moves: stars, light on the water, fog. */
 stirs(){const A=this.A,S=this.S;return!!A&&(S.fg>.02||!!this.tw?.length&&A.cov<.5||A.ov<.9&&!!(A.night>.5?this.mp:A.sn.alt>-1))}
 /* Rain and snow. Two depths of drops are painted once, on pictures that repeat downwards, and then only slide along the way they fall. */
 fall(n,calm){const{W,H,q,S,X,A}=this,on=!!A&&(S.rr>.03||S.sn>.05&&S.rr>.02);if(on!==this.pOn){this.pOn=on;this.p.style.opacity=on?1:0;this.w.style.display=on?'':'none';if(!on)this.rings=[]}if(!on)return;
  const snow=S.sn>=.5,rr=X.rain>.02?X.rain:S.rr,wind=cl(X.wind/60,0,1)*(Math.sin((X.windDir-this.o.face)*R)>=0?-1:1),I=snow?cl(Math.sqrt(rr/3),.12,1):cl(Math.sqrt(rr/10),0,1),key=[snow,W,H,q,Math.round(I*20),Math.round(wind*20),Math.round(A.dl*8)].join();
  if(key!==this.pk&&!(this.live&&this.pk&&this.ps[0].snow===snow)){this.pk=key;const sl=snow?wind*90/(74*(1+I*.4)):.05+wind*.42,k=Math.hypot(1,sl),a=-Math.atan(sl),co=Math.cos(a),si=Math.abs(Math.sin(a)),w=Math.ceil(W*co+H*si)+48,h=Math.ceil(W*si+H*co)+8,T=Math.round(h*.6),r=rng(9),box=document.createElement('div');
   box.style.cssText=`position:absolute;left:${(W-w)/2}px;top:${(H-h)/2}px;width:${w}px;height:${h}px;transform:rotate(${a}rad)`;
   const N=(snow?mix(70,620,I):mix(50,1050,I))*Math.min(W*H/368e3,2)*(w*T)/(W*(H+60))/2;
   this.ps=[0,1].map(b=>{const z=(b+1)/2,c=soft(document.createElement('canvas')),m=b?q:Math.min(q,1),g=c.getContext('2d'),ch=h+T;c.width=Math.round(w*m);c.height=Math.round(ch*m);c.style.cssText=`position:absolute;left:0;top:${-T}px;width:${w}px;height:${ch}px;will-change:transform`;g.setTransform(m,0,0,m,0,0);
    const each=f=>{for(let i=0;i<N;i++){const x=r()*w,y=r()*T,d=r();for(let Y=y-T;Y<ch+60;Y+=T)f(x,Y,d)}};let v;
    if(snow){v=(26+74*(.25+.75*(b+.5)/2))*(1+I*.4)*k;g.fillStyle='#fff';each((x,y,d)=>{const e=.25+.75*(b+d)/2;g.globalAlpha=.35+.6*e;g.beginPath();g.arc(x,y,.7+2.7*e*e,0,7);g.fill()})}
    else{/* A drop may not jump further than its own length between two pictures, or it flickers instead of falling. In a low picture it falls slower as well. */
     const len=mix(12,34,I)*(.45+.75*z)*k;v=Math.min(mix(520,1180,I)*(.5+.6*z)*k*cl(H/560,.45,1),len*27);g.lineCap='round';g.beginPath();each((x,y)=>{g.moveTo(x,y);g.lineTo(x,y-len)});g.strokeStyle=css(mc([190,205,224],[232,241,250],A.dl),mix(.2,.5,z)*mix(.65,1,I));g.lineWidth=mix(.6,1.2,z)*mix(.8,1.2,I);g.stroke()}
    box.append(c);return{c,v,T,z,snow}});this.p.replaceChildren(box);
   const c=this.w,y=Math.floor(this.wl);c.style.top=y+'px';c.style.height=H-y+'px';c.width=Math.round(W*q);c.height=Math.max(1,Math.round((H-y)*q));this.lr=0}
  const t=calm?0:n/1e3;for(const l of this.ps)l.c.style.transform=`translate3d(${l.snow?(Math.sin(t*(.5+l.z*.5)+l.z*9)*16*l.z).toFixed(2):0}px,${(t*l.v%l.T).toFixed(2)}px,0)`;
  if(!snow&&!calm&&n-this.lr>90){const g=this.w.getContext('2d'),y=Math.floor(this.wl);g.setTransform(q,0,0,q,0,-y*q);g.clearRect(0,y,W,H-y);this.ringsNow(g,n,calm,W*H/368e3,Math.min(4,Math.round((n-(this.lr||n-90))/33)));this.lr=n;g.globalCompositeOperation='destination-out';g.drawImage(this.N,0,0,W,H);g.globalCompositeOperation='source-over'}}
 /* camera looks along the compass direction o.face, east unless told otherwise, tilted up a little */
 cam(){const S=this.S,a=this.o.face*R,t=35*R,th=lst(S.tt,S.lon),sp=Math.sin(S.lat*R),cp=Math.cos(S.lat*R),ct=Math.cos(th),st=Math.sin(th),K=this.hy*.98/1.418,W=this.W,hy=this.hy;const ca=Math.cos(a),sa=Math.sin(a);
  return v=>{const x=v[0]*ct+v[1]*st,e=v[1]*ct-v[0]*st,up=sp*v[2]+cp*x,no=cp*v[2]-sp*x,f=no*ca+e*sa,rt=e*ca-no*sa,d=f*Math.cos(t)+up*Math.sin(t);if(up<-.02||d<-.3)return null;return[W/2+2*rt/(1+d)*K,hy-(2*(up*Math.cos(t)-f*Math.sin(t))/(1+d)+.6306)*K,up]}}
 spot(o,P){const W=this.W,p=P(vec(o.ra,o.dec)),c=this.o.clearTop;const F=this.o.face,noon=this.S.lat>=0?180:0;let d=((o.az-F+540)%360)-180;
  /* Behind the camera it waits at the edge it left by, on the noon side. */
  if(Math.abs(d)>90&&Math.sin((noon-F)*R)*d<0)d=-d;if(!c&&p&&p[0]>W*.05&&p[0]<W*.95&&p[1]>this.H*.06)return p;const wide=c&&W>this.H*1.2;return[wide?W*(.8+.13*cl(d/105,-1,1)):W/2+cl(d/105,-1,1)*W*.4,this.hy-(o.alt<0?o.alt/70:Math.pow(Math.min(o.alt,70)/70,.5))*this.hy*(wide?.7:c?.45:.78)]}
 back(){const q=this.live?Math.min(this.q,this.lq):this.q;if(q!==this.bq){this.bq=q;for(const c of[this.b,this.L,this.N]){c.width=Math.round(this.W*q);c.height=Math.round(this.H*q)}}
  const{W,H,S,hy}=this,g=this.b.getContext('2d'),r=rng(5),sn=sun(S.tt,S.lat,S.lon),mo=moon(S.tt,S.lat,S.lon),ph=phase(S.tt),P=this.cam(),cov=S.cc/100,ov=sm(.55,1,cov),wet=cl(Math.sqrt(S.rr/8),0,1);
  let[z,m,h]=pal(sn.alt);const dl=sm(-8,12,sn.alt),G=[mc([13,17,28],[92,112,132],dl),mc([22,28,43],[136,152,166],dl),mc([36,45,62],[183,194,203],dl)],dk=1-wet*.34-S.stm*.22;[z,m,h]=[z,m,h].map((c,i)=>mc(c,G[i].map((v,j)=>v*dk*(S.stm?[.93,1,1.02][j]:1)),ov*.94));
  const night=sm(-5,-13,sn.alt),ml=night*sm(-2,25,mo.alt)*ph.lit;this.A={sn,mo,ph,z,m,h,night,ml,dl,cov,ov,wet};g.setTransform(q,0,0,q,0,0);const gr=g.createLinearGradient(0,0,0,hy);gr.addColorStop(0,css(z));gr.addColorStop(.55,css(m));gr.addColorStop(1,css(h));g.fillStyle=gr;g.fillRect(0,0,W,H);
  const vis=night*(1-ov*.96);if(vis>.02){const F=field(),s=spr(),u=Math.min(1.25,Math.max(.8,H/800));g.globalCompositeOperation='lighter';
   for(const[v,a,c]of F.glow){const p=P(v);if(!p||p[0]<-60||p[0]>W+60||p[1]<-60||p[1]>hy)continue;g.globalAlpha=a*.085*vis*(1-ml*.7);const d=(60+70*c)*u;g.drawImage(s,p[0]-d/2,p[1]-d/2,d,d)}
   g.fillStyle='#dfe6ff';if(!this.live)for(const[v,a]of F.dust){const p=P(v);if(!p||p[0]<0||p[0]>W||p[1]<0||p[1]>hy)continue;g.globalAlpha=a*vis*(1-ml*.6)*sm(0,.25,p[2]);g.fillRect(p[0],p[1],.9*u,.9*u)}
   this.tw=[];for(const[v,mg,c]of F.st){const p=P(v);if(!p||p[0]<-9||p[0]>W+9||p[1]<-9||p[1]>hy)continue;const e=sm(-.01,.22,p[2]),b=cl(1.12-mg*.135,.24,1)*vis*e,rad=(.45+Math.max(0,5.4-mg)*.25)*u;g.globalAlpha=b;g.fillStyle=css(c);g.beginPath();g.arc(p[0],p[1],rad,0,7);g.fill();
    if(mg<2.3){const R1=rad*(mg<.6?8:5.5),q1=g.createRadialGradient(p[0],p[1],0,p[0],p[1],R1);q1.addColorStop(0,css(c,.55));q1.addColorStop(.35,css(c,.12));q1.addColorStop(1,css(c,0));g.fillStyle=q1;g.beginPath();g.arc(p[0],p[1],R1,0,7);g.fill();this.tw.push([p[0],p[1],rad,c,b,r()*9])}}
   g.globalCompositeOperation='source-over';if(S.lines){g.lineWidth=1;g.strokeStyle='#9db4ff';g.globalAlpha=.42*vis;g.beginPath();for(const[,,,ls]of F.lines)for(const l of ls){let a=null;for(const v of l){const p=P(v);if(p&&a&&p[2]>0&&a[2]>0&&Math.hypot(p[0]-a[0],p[1]-a[1])<W*.6){g.moveTo(a[0],a[1]);g.lineTo(p[0],p[1])}a=p}}g.stroke();g.font='500 14px "Schibsted Grotesk",system-ui,sans-serif';g.textAlign='center';g.fillStyle='#c9d6ff';g.globalAlpha=.85*vis;for(const[n,c,k]of F.lines){if(k>2)continue;const p=P(c);if(p&&p[2]>.12&&p[0]>60&&p[0]<W-60&&p[1]>90)g.fillText(n,p[0],p[1])}}
   g.globalAlpha=1}else this.tw=[];g.globalCompositeOperation='source-over';g.globalAlpha=1;
  const u=Math.min(W,H)/(this.o.clearTop?460:640),sp=this.spot(sn,P);this.sp=sp;
  if(sn.alt>-10){const low=1-sm(0,22,sn.alt),R0=Math.max(W,H)*(.55+.35*low),c=mc([255,250,232],[255,150,84],low),a=(1-ov*.88)*(sn.alt<0?sm(-10,0,sn.alt):1),y=Math.min(sp[1],hy);g.globalCompositeOperation='screen';let q1=g.createRadialGradient(sp[0],y,0,sp[0],y,R0);q1.addColorStop(0,css(c,.62*a));q1.addColorStop(.16,css(c,.28*a));q1.addColorStop(.5,css(c,.08*a));q1.addColorStop(1,css(c,0));g.fillStyle=q1;g.fillRect(0,0,W,hy);
   if(sn.alt>-1.5){const r0=(26+9*low)*u;q1=g.createRadialGradient(sp[0],sp[1],r0*.6,sp[0],sp[1],r0*5);q1.addColorStop(0,`rgba(255,246,214,${.85*a})`);q1.addColorStop(.25,`rgba(255,230,170,${.28*a})`);q1.addColorStop(1,'rgba(255,220,150,0)');g.fillStyle=q1;g.fillRect(0,0,W,hy);g.globalCompositeOperation='source-over';g.globalAlpha=1-ov*.97;g.fillStyle=css(mc([255,253,242],[255,206,128],1-sm(-1,8,sn.alt)));g.beginPath();g.arc(sp[0],sp[1],r0,0,7);g.fill();g.globalAlpha=1}g.globalCompositeOperation='source-over'}
  this.mp=null;if(mo.alt>-1&&ph.lit>.01){const mp=this.spot(mo,P),day=1-night,r0=(this.o.clearTop?33:40)*u,a=(1-ov*.94);if(!(day>.5&&Math.hypot(mp[0]-sp[0],mp[1]-sp[1])<r0*4)){this.mp=mp;
   if(night>.2){g.globalCompositeOperation='screen';const q1=g.createRadialGradient(mp[0],mp[1],r0*.8,mp[0],mp[1],r0*7.5);q1.addColorStop(0,`rgba(205,215,255,${.42*ph.lit*a*night})`);q1.addColorStop(.3,`rgba(160,180,240,${.14*ph.lit*a*night})`);q1.addColorStop(1,'rgba(140,160,230,0)');g.fillStyle=q1;g.fillRect(0,0,W,hy);g.globalCompositeOperation='source-over';g.globalAlpha=a*night;g.fillStyle=css(mc(z,m,.5));g.beginPath();g.arc(mp[0],mp[1],r0*.985,0,7);g.fill()}
   g.save();g.translate(mp[0],mp[1]);g.rotate(mo.q);g.globalAlpha=a*mix(1,.45,day);if(day>.3)g.globalCompositeOperation='screen';g.drawImage(this.md=this.live&&this.md||moonDisc(ph),-r0,-r0,r0*2,r0*2);g.restore();g.globalAlpha=1}}
  if(!this.gl&&cov>.08){const N=Math.round(cov*46);for(let i=0;i<N;i++){const x=r()*W,y=hy*(.35+.5*r()),d=(50+90*r())*u,c=mc(G[2],[255,255,255],dl*.6*(1-wet));for(let j=0;j<5;j++){const X=x+(r()-.5)*d*1.8,Y=y+(r()-.5)*d*.5,q1=g.createRadialGradient(X,Y,0,X,Y,d*.8);q1.addColorStop(0,css(c,.3));q1.addColorStop(1,css(c,0));g.fillStyle=q1;g.fillRect(X-d,Y-d,2*d,2*d)}}}
  this.land()}
 /* How much light each spot of rock catches from the left and from the right, as two soft masks. Worked out once per size and cut to the sharp ridge line when drawn. Small pictures use every screen pixel, the full screen a little less, and detail too fine for the size is left out so it cannot turn into speckle. */
 faces(fn,k){this.fc??={};const id=k+'|'+this.W+'x'+this.H;if(this.fc[id])return this.fc[id];const n=cl(Math.sqrt(this.W*this.hy/4.2e5),1/this.q,2),w=Math.ceil(this.W/n)+1,h=Math.ceil(this.hy/n)+8,u=this.H/800,fine=v=>sm(2.5,6,u/(v*n)),o3=2.6*fine(.12),o4=1.1*fine(.3),o2=6.5*fine(.052),r=rng(k+21),T=new Float32Array(w+2);let top=1e9;for(let i=0;i<w+2;i++){T[i]=fn((i-1)*n);top=Math.min(top,T[i])}
  const y0=Math.max(0,Math.floor(top/n)-3),R1=h-y0,z=new Float32Array((w+2)*(R1+1)),out=[0,1].map(()=>{const c=soft(document.createElement('canvas'));c.width=w;c.height=R1;return c}),im=out.map(c=>c.getContext('2d').createImageData(w,R1)),f=x=>1-Math.abs(x*2-1);
  /* height of the rock: spurs running down from the ridge, broken up by smaller ones */
  const pad=-3*n/u;for(let i=0;i<w+2;i++){const x=(i-1)*n/u;for(let j=0;j<=R1;j++){const d=Math.max(((j+y0)*n-T[i])/u,pad);const b=vn(x*.02+k*7,d*.014+k*3)*26-13,X=x+b+d*.28*Math.sin(x*.011+k*2);z[j*(w+2)+i]=f(vn(X*.021+k*9,d*.006+k*5))*15+f(vn(X*.052+k*3,d*.017+9))*o2+(o3&&f(vn(X*.12+5,d*.05+k))*o3)+(o4&&vn(X*.3,d*.16)*o4)}}
  /* smooth away anything finer than a pixel, which would show as steps */
  for(const st of[1,w+2])for(let o=z.length-1-st,a=z[o+st];o>=st;o--){const v=z[o];z[o]=(z[o-st]+2*v+a)/4;if(st===1)a=v;else a=z[o-1+st]}
  for(let i=0;i<w;i++){const ms=(T[i+2]-T[i])/(2*n);for(let j=0;j<R1;j++){const d=((j+y0)*n-T[i+1])/u;if(d<pad)continue;const o=j*(w+2)+i+1,hx=(z[o+1]-z[o-1])/(2*n/u),hy=(z[o+w+2]-z[o])/(n/u),a=Math.exp(-Math.max(0,d)/150),e=(r()+r()-1)*.02,up=hy*.35,b0=sm(6,75,(this.hy-(j+y0)*n)/u);
   [hx-ms*.55*Math.exp(-Math.max(0,d)/60),-hx+ms*.55*Math.exp(-Math.max(0,d)/60)].forEach((v,q)=>{const m=im[q],c=4*(j*w+i);m.data[c]=m.data[c+1]=m.data[c+2]=255;m.data[c+3]=255*cl(sm(-.25,.95,v+up)*a*b0+e*b0,0,1)})}}
  out.forEach((c,q)=>c.getContext('2d').putImageData(im[q],0,0));return this.fc[id]={ms:out,y:y0*n,w:w*n,h:R1*n}}
 land(){const{W,H,bq:q,S,hy,A}=this,g=this.L.getContext('2d'),r=rng(11);g.setTransform(q,0,0,q,0,0);g.clearRect(0,0,W,H);const li=Math.max(A.dl,A.ml*.22,.05),u=H/800,sno=S.sn,wl=hy+H*.035,ink=mc([5,9,18],[26,52,62],li*(1-A.ov*.25));
  const ridge=(y,amp,f,sd,o=5)=>x=>y-amp*(1.7*Math.pow(fb(x/u*f+sd,sd,o),1.5))*u;
  const R0=[[ridge(hy+4,165,.0052,3),.30],[ridge(hy+10,122,.0068,17),.52],[ridge(hy+18,84,.0095,41),.74]];
  const draw=(fn,d,base,sd)=>{const c=mc(A.h,ink,d),lo=mc(A.h,ink,d*.62);let t=1e9;g.beginPath();g.moveTo(0,H);for(let x=0;x<=W+3;x+=3){const y=fn(x);t=Math.min(t,y);g.lineTo(x,y)}g.lineTo(W,H);g.closePath();const k=g.createLinearGradient(0,t,0,base);k.addColorStop(0,css(sno?mc(c,mc(A.h,[235,242,250],li),.55*sno):c));k.addColorStop(1,css(lo));g.fillStyle=k;g.fill();
   const w=(1-A.ov*.8)*(A.night>.5?A.ml*.55:.62)*(1-d*.75);if(w>.02){const lx=(this.mp&&A.night>.5?this.mp[0]:this.sp[0])/W,F=this.faces(fn,sd),{y,w:fw,h:fh}=F,ms=this.live?F.lo??=F.ms.map(m=>{const c=soft(document.createElement('canvas'));c.width=Math.ceil(m.width/2.5);c.height=Math.ceil(m.height/2.5);const x=c.getContext('2d');x.imageSmoothingQuality='high';x.drawImage(m,0,0,c.width,c.height);return c}):F.ms,tc=this.tc??=soft(document.createElement('canvas')),k2=tc.getContext('2d');tc.width=ms[0].width;tc.height=ms[0].height;g.save();g.clip();g.imageSmoothingQuality=this.live?'low':'high';for(const[m,a]of[[ms[0],cl(1.15-lx*1.1,.1,1)],[ms[1],cl(.05+lx*1.1,.1,1)]]){k2.globalCompositeOperation='source-over';k2.clearRect(0,0,tc.width,tc.height);k2.drawImage(m,0,0);k2.globalCompositeOperation='source-in';k2.fillStyle=css(mc(mc(A.h,[255,255,255],.35),A.night>.5?[150,170,220]:[255,226,190],.45));k2.fillRect(0,0,tc.width,tc.height);g.globalAlpha=w*a;g.drawImage(tc,0,y,fw,fh)}g.restore()}};
  R0.forEach(([f,d],i)=>draw(f,d,hy+8,i));
  /* mist on the far shore */
  let k=g.createLinearGradient(0,hy-54*u,0,wl);k.addColorStop(0,css(A.h,0));k.addColorStop(.75,css(A.h,.34+.25*A.wet));k.addColorStop(1,css(A.h,.12));g.fillStyle=k;g.fillRect(0,hy-54*u,W,wl-hy+54*u);
  const tree=(g,x,y,h,c)=>{g.fillStyle=c;g.beginPath();g.moveTo(x,y-h);for(let i=1;i<=7;i++){const yy=y-h+h*i/7.3,w=h*.036*i+h*.02;g.lineTo(x+w,yy);g.lineTo(x+w*.45,yy-h*.012)}g.lineTo(x+h*.02,y);g.lineTo(x-h*.02,y);for(let i=7;i>=1;i--){const yy=y-h+h*i/7.3,w=h*.036*i+h*.02;g.lineTo(x-w*.45,yy-h*.012);g.lineTo(x-w,yy)}g.fill()};
  const far=css(mc(A.h,ink,.86));for(let x=-4;x<W;x+=(3.5+r()*5)*u)tree(g,x,wl+2,(12+15*fb(x*.012/u,5)*1.7+r()*7)*u,far);
  /* the lake mirrors the sky and hills in wavering strips */
  const src=this.sc??=soft(document.createElement('canvas'));src.width=Math.round(W*q);src.height=Math.round(wl*q);const s=src.getContext('2d');s.drawImage(this.b,0,0);s.drawImage(this.L,0,0);const lh=H-wl,st=this.live?2.5:1/q,sh=this.live?3*q:1;g.imageSmoothingEnabled=false;for(const[pass,al]of this.live?[[0,1]]:[[0,1],[1,.5]]){g.globalAlpha=al;for(let y=0;y<lh;y+=st){const f=y/lh,sy=wl-1-y*1.55-(y*y/lh)*.5+pass*(2+5*f),o=(vn(y*(.34-.2*f)+pass*50,4)-.5)*(2+15*f)*(1+S.rr*.05);if(sy<2)break;g.drawImage(src,0,Math.max(0,sy)*q,src.width,sh,o-14,wl+y,W+28,st*1.5)}}g.globalAlpha=1;g.imageSmoothingEnabled=true;
  k=g.createLinearGradient(0,wl,0,H);k.addColorStop(0,css(mc(A.z,ink,.3),.22));k.addColorStop(1,css(mc(A.z,ink,.75),.8));g.fillStyle=k;g.fillRect(0,wl,W,lh+1);g.fillStyle=css(A.h,.35);g.fillRect(0,wl-.5,W,1);
  /* near shore with pines on both sides, kept apart so light on the water stays behind it */
  const n=this.N.getContext('2d');n.setTransform(q,0,0,q,0,0);n.clearRect(0,0,W,H);
  const nc=css(mc(ink,[2,5,10],.55)),bank=(x)=>H-(34*u*Math.pow(Math.abs(x/W*2-1),2.2)+6*u+5*u*vn(x*.03,8));n.fillStyle=nc;n.beginPath();n.moveTo(0,H);for(let x=0;x<=W+4;x+=4)n.lineTo(x,bank(x));n.lineTo(W,H);n.fill();
  const N=Math.round(W/26);for(let i=0;i<N;i++){const e=Math.pow(r(),2.1)*.27,x=(i%2?1-e:e)*W;tree(n,x,bank(x)+4,(62+88*(1-e*3.6)*(.55+.45*r()))*u*(W<520?.82:1),nc)}
  if(sno>.05){n.fillStyle=css(mc(A.h,[245,249,255],.5*li+.2),.75*sno);n.beginPath();n.moveTo(0,H);for(let x=0;x<=W+4;x+=4)n.lineTo(x,bank(x)+2*u);n.lineTo(W,H);n.fill()}
  this.wl=wl}
 clouds(t){const gl=this.gl,U=this.U,A=this.A,S=this.S;if(!A)return;const w=this.g.width,h=this.g.height,low=1-sm(0,16,A.sn.alt),d=A.dl;gl.viewport(0,0,w,h);gl.clearColor(0,0,0,0);gl.clear(gl.COLOR_BUFFER_BIT);if(A.cov<.04)return;
  const dk=1-A.wet*.42-S.stm*.25;let lit=mc(mc([44,52,76],[86,98,136],A.ml),mc([255,254,250],[255,196,150],low*sm(-7,2,A.sn.alt)),d),shd=mc(mc([13,17,29],[30,37,60],A.ml),mc([140,158,182],[112,92,122],low),d);lit=mc(lit,mc([36,42,56],[196,206,214],d),A.ov*.75).map(v=>v*dk);shd=mc(shd,mc([14,18,27],[108,122,136],d),A.ov*.75).map(v=>v*dk);
  const c3=(n,c)=>gl.uniform3f(U[n],c[0]/255,c[1]/255,c[2]/255);gl.uniform2f(U.r,w,h);const dir=(this.X.windDir-this.o.face)*R;gl.uniform1f(U.t,t*cl(.5+this.X.wind/22,.5,3.2)*(Math.sin(dir)>=0?1:-1)*.55);gl.uniform1f(U.cov,A.cov);gl.uniform1f(U.hor,this.hy/this.H);gl.uniform1f(U.top,this.o.clearTop?1:0);gl.uniform1f(U.dark,cl(A.wet*.8+S.stm*.4,0,1));gl.uniform1f(U.storm,S.stm);gl.uniform1f(U.flash,this.fl);gl.uniform1f(U.fx,this.bx??.5);const sp=A.night>.5&&this.mp?this.mp:this.sp;gl.uniform2f(U.sun,sp[0]/this.H,sp[1]/this.H);c3('lit',lit);c3('shd',shd);c3('hz',A.h);gl.drawArrays(gl.TRIANGLES,0,3)}
 /* Lightning: at most one strike, with one soft echo, every three seconds or more. */
 bolt(n,dt,calm){if(this.S.stm<.5||calm){this.fl=0;this.B=null;return}this.nextBolt-=dt;if(this.nextBolt<0){const s=cl(this.S.rr/12,.1,1);this.nextBolt=3000+Math.random()*mix(9000,3000,s);this.bs=n;this.bx=.15+Math.random()*.7;const W=this.W,H=this.H;this.B=null;if(Math.random()<.72){const L=[],go=(x,y,x1,y1,w,d)=>{let p=[[x,y],[x1,y1]];for(let k=0,o=Math.abs(y1-y)*.16;k<6;k++,o*=.52){const a=[p[0]];for(let i=1;i<p.length;i++)a.push([(p[i-1][0]+p[i][0])/2+(Math.random()-.5)*2*o,(p[i-1][1]+p[i][1])/2+(Math.random()-.5)*o*.5],p[i]);p=a}L.push([p,w]);if(d)for(let i=0;i<d;i++){const b=p[Math.floor(p.length*(.18+.55*Math.random()))];go(b[0],b[1],b[0]+(Math.random()-.5)*W*.42,b[1]+(y1-b[1])*(.3+.45*Math.random()),w*.45,d>2?1:0)}};go(this.bx*W,H*(this.o.clearTop?.36:.2),this.bx*W+(Math.random()-.5)*W*.22,this.hy,2.6,3);this.B=L}}
  const a=n-(this.bs??-1e9);this.fl=a<600?Math.max(Math.exp(-a/110),a>170?.55*Math.exp(-(a-170)/130):0):0}
 front(n,dt,calm){const{W,H,q,S,A,hy}=this,g=this.f.getContext('2d');if(!A)return;g.setTransform(q,0,0,q,0,0);g.clearRect(0,0,W,H);
  if(this.tw?.length&&A.cov<.5&&!calm){g.globalCompositeOperation='lighter';for(const[x,y,r,c,b,s]of this.tw){const v=.5+.5*Math.sin(n*(this.o.slow?.00105:.0021)*(1+s*.12)+s*7);g.globalAlpha=b*v*.55*(1-A.cov*1.8);g.fillStyle=css(c);g.beginPath();g.arc(x,y,r*1.5,0,7);g.fill()}g.globalCompositeOperation='source-over';g.globalAlpha=1}
  if(this.B&&this.fl>.02){g.save();g.beginPath();g.rect(0,0,W,hy);g.clip();g.lineCap=g.lineJoin='round';for(const[p,w]of this.B)for(const[k,a,c]of[[9,.10,'#8fa0ff'],[3.6,.3,'#b9c4ff'],[1,1,'#fff']]){g.globalAlpha=a*Math.min(1,this.fl*1.5);g.strokeStyle=c;g.lineWidth=w*k;g.beginPath();p.forEach((v,i)=>i?g.lineTo(...v):g.moveTo(...v));g.stroke()}g.restore();g.globalAlpha=1}
  /* the moon glows through cloud instead of vanishing behind it */
  if(this.mp&&A.night>.2&&A.cov>.1){const[x,y]=this.mp,r0=(this.o.clearTop?33:40)*Math.min(W,H)/(this.o.clearTop?460:640),th=sm(.1,.5,A.cov)*A.night*(1-.75*A.wet)*(1-S.stm*.7),a=th*mix(.72,.34,A.ov),k=g.createRadialGradient(x,y,r0*.5,x,y,r0*6);g.save();g.globalCompositeOperation='screen';k.addColorStop(0,`rgba(214,222,250,${.5*a*A.ph.lit})`);k.addColorStop(.3,`rgba(176,190,236,${.2*a*A.ph.lit})`);k.addColorStop(1,'rgba(150,165,225,0)');g.fillStyle=k;g.fillRect(x-r0*6,y-r0*6,r0*12,r0*12);g.translate(x,y);g.rotate(A.mo.q);g.globalAlpha=a;g.drawImage(moonDisc(A.ph),-r0,-r0,r0*2,r0*2);g.restore()}
  g.drawImage(this.L,0,0,W,H);
  const t=calm?0:n/(this.o.slow?2e3:1e3),lp=A.night>.5?this.mp:(A.sn.alt>-1?this.sp:null),ls=A.night>.5?A.ml*sm(1,9,A.mo.alt):sm(-1,5,A.sn.alt);if(lp&&ls>.03&&A.ov<.9){g.globalCompositeOperation='screen';const lh=H-this.wl,c=A.night>.5?[205,215,255]:mc([255,248,225],[255,170,100],1-sm(0,20,A.sn.alt));for(let i=0;i<34;i++){const f=(i+.5)/34,y=this.wl+f*lh*.96,w=(7+44*f)*(.45+.55*Math.sin(t*1.4+i*2.1))*(H/800);if(w<1)continue;g.globalAlpha=.5*ls*(1-A.ov)*(1-f*.55);g.fillStyle=css(c);g.beginPath();g.ellipse(lp[0]+Math.sin(t*.9+i*1.7)*(3+16*f),y,w,.8+1.3*f,0,0,7);g.fill()}g.globalCompositeOperation='source-over';g.globalAlpha=1}
  g.drawImage(this.N,0,0,W,H);if(this.fl>.02){g.globalAlpha=this.fl*.16;g.fillStyle='#c4ccff';g.fillRect(0,0,W,H);g.globalAlpha=1}
  const I=cl(Math.sqrt(S.rr/10),0,1);if(S.rr>.03&&S.sn<.6){const k=g.createLinearGradient(0,H*.3,0,H);k.addColorStop(0,css(A.h,0));k.addColorStop(.62,css(A.h,.42*I));k.addColorStop(1,css(A.h,.16*I));g.fillStyle=k;g.fillRect(0,0,W,H)}
  if(S.fg>.02){for(let i=0;i<5;i++){const y=hy-H*(.36-.1*i)+Math.sin(t*.09+i*2)*9,h=H*.2,k=g.createLinearGradient(0,y-h,0,y+h);k.addColorStop(0,css(A.h,0));k.addColorStop(.5,css(A.h,.44*S.fg));k.addColorStop(1,css(A.h,0));g.fillStyle=k;g.fillRect(0,y-h,W,2*h)}}}
 /* where drops hit the water */
 ringsNow(g,n,calm,area,times=1){const{W,H,S,A}=this,I=cl(Math.sqrt(S.rr/10),0,1);if(calm||S.rr<=.03||S.sn>=.6)return;
  for(let j=0;j<times;j++)for(let i=0;i<Math.max(1,I*7*area)&&Math.random()<.35+I;i++)if(this.rings.length<150){const f=Math.random();this.rings.push([Math.random()*W,this.wl+6+f*(H-this.wl-10),f,n])}this.rings=this.rings.filter(p=>n-p[3]<520);g.strokeStyle=css(mc(A.h,[255,255,255],.45));g.lineWidth=1;for(const[x,y,f,b]of this.rings){const a=(n-b)/520;g.globalAlpha=(1-a)*.5;g.beginPath();g.ellipse(x,y,(2+13*a)*(.4+f),(.7+3.2*a)*(.4+f),0,0,7);g.stroke()}g.globalAlpha=1}
 /* pause() stops the loop entirely, resume() picks it up again */
 pause(){this.dead=1;cancelAnimationFrame(this.raf);clearTimeout(this.tm);this.raf=0}
 resume(){if(!this.dead)return;this.dead=0;this.last=0;if(!this.painted)this.need=1;this.wake()}
 destroy(){this.pause();document.removeEventListener('visibilitychange',this.onShow);this.ro.disconnect();this.io.disconnect();this.gl?.getExtension('WEBGL_lose_context')?.loseContext();for(const c of[this.b,this.g,this.f,this.w,this.p,this.old])c?.remove()}
}
Object.assign(WeatherSky,{disc,phases,riseSet,warm:moonWarm});WeatherSky.phase=phase;WeatherSky.moon=moon;WeatherSky.sun=sun;window.WeatherSky=WeatherSky})();
