// Runs before the app. Puts the household's shared data where the app looks for its saved state.
(()=>{const KEY='tablet-home-v1',x=new XMLHttpRequest();
// What each screen keeps to itself.
window.HUB={base:{},rev:{},KEY,offline:false,own:new Set(['saver','theme','motion','vol','hview','home','briefGone','snd','screen','sound','rail','aps','bcur']),
look:{rev:0,sent:'',pages:['wx-early','wx-lines','wx-gone','wx-pollen']}};
try{x.open('GET','/api/docs',false);x.send();
if(x.status===401){location.replace('/pair');return}
if(x.status!==200)throw 0;
const docs=JSON.parse(x.responseText);
if(docs.v){const s={};let old={};try{old=JSON.parse(localStorage.getItem(KEY))||{}}catch{}
// The hub keeps a copy of what is this screen's own. It is used when this browser lost its copy, or has an older one.
const L=HUB.look;L.rev=+localStorage.getItem('hub-look')||0;let o,mine=old;
try{x.open('GET','/api/look',false);x.send();if(x.status===200)o=JSON.parse(x.responseText)}catch{}
if(o&&o.rev>L.rev){mine=o.values;for(const k of L.pages)if(k in o.pages)localStorage.setItem(k,o.pages[k]);else localStorage.removeItem(k);L.rev=o.rev;L.take=1}
for(const k of HUB.own)if(k in mine)s[k]=mine[k];
for(const k in docs){if(HUB.own.has(k))continue;s[k]=docs[k].value;HUB.base[k]=docs[k].value;HUB.rev[k]=docs[k].rev}
// Shared changes that never reached the hub, because it went away first. The first sync merges and sends them.
let u={};try{u=JSON.parse(localStorage.getItem('hub-unsent'))||{}}catch{}
for(const k in u)if(k in old&&!HUB.own.has(k)){s[k]=old[k];HUB.base[k]=u[k].base;HUB.rev[k]=u[k].rev}
localStorage.setItem(KEY,JSON.stringify(s));if(L.take)localStorage.setItem('hub-look',L.rev)}
else HUB.fresh=true}catch{HUB.offline=true}})();
