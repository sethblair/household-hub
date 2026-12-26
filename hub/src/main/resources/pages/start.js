// Runs before the app. Puts the household's shared data where the app looks for its saved state.
(()=>{const KEY='tablet-home-v1',x=new XMLHttpRequest();
// What each screen keeps to itself.
window.HUB={base:{},rev:{},KEY,offline:false,own:new Set(['saver','theme','motion','vol','hview','home','briefGone','snd','screen','sound','rail','bcur'])};
try{x.open('GET','/api/docs',false);x.send();
if(x.status===401){location.replace('/pair');return}
if(x.status!==200)throw 0;
const docs=JSON.parse(x.responseText);
if(docs.v){const s={};let old={};try{old=JSON.parse(localStorage.getItem(KEY))||{}}catch{}
for(const k of HUB.own)if(k in old)s[k]=old[k];
for(const k in docs){s[k]=docs[k].value;HUB.base[k]=docs[k].value;HUB.rev[k]=docs[k].rev}
localStorage.setItem(KEY,JSON.stringify(s))}
}catch{HUB.offline=true}})();
