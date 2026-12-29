// Lets the app open while the server is off or out of reach. It keeps page files only. The household's data is never put here:
// the page has its own copy of what it last saw, and it keeps changes until the hub is back.
const NAME='pages-1',SLOW=4000,AGAIN=15000;let down=0;
const ask=(r,ms=SLOW)=>{const c=new AbortController(),t=setTimeout(()=>c.abort(),ms);return fetch(r,{signal:c.signal}).finally(()=>clearTimeout(t))};
const keep=async(r,a)=>{if(a.ok&&!a.redirected&&a.type==='basic')await(await caches.open(NAME)).put(r,a);};
// The first visit loads everything before this worker is in charge, so it fetches the page's files once more.
addEventListener('install',e=>e.waitUntil((async()=>{skipWaiting();const a=await fetch('/',{cache:'no-store'});if(!a.ok||a.redirected)throw Error('not paired');
const h=await a.clone().text();await keep('/',a);
await Promise.all([...h.matchAll(/(?:src|href)="([^":]+)"/g)].map(async m=>{const u=new URL(m[1],location.origin);await keep(u.pathname,await fetch(u))}))})()));
addEventListener('activate',e=>e.waitUntil((async()=>{for(const n of await caches.keys())if(n!==NAME)await caches.delete(n);await clients.claim()})()));
addEventListener('fetch',e=>{const r=e.request,u=new URL(r.url);if(r.method!=='GET'||u.origin!==location.origin)return;
// A server without power gives no error, only silence. The page syncs one request at a time, so end that wait.
if(u.pathname==='/api/docs')return e.respondWith(ask(r,2*SLOW).catch(()=>Response.error()));
// Pages about the hub itself are of no use without it.
if(u.pathname.startsWith('/api/')||/^\/(pair|devices|calendar|update|routines|share|pick\/.*|sw\.js|send\/.*)$/.test(u.pathname))return;
e.respondWith((async()=>{const old=async()=>{const a=await caches.match(u.pathname,{cacheName:NAME});if(!a||u.pathname!=='/')return a;
// The start page asks the hub in a way that no worker can cut short, so tell it not to ask.
return new Response((await a.text()).replace('<script src="/_hub/start.js">','<script>var HUB_DOWN=1</script>$&'),{headers:a.headers})};
if(Date.now()-down<AGAIN){const o=await old();if(o)return o}
try{const a=await ask(r);down=0;if(a.ok)e.waitUntil(keep(u.pathname,a.clone()));return a}
catch(x){down=Date.now();const o=await old();if(o)return o;throw x}})())});
