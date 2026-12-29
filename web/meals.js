// Meals: the week's dinners, recipes from this tablet and from the web, one shopping list, prep ahead, and a cooking view.
// Loads after app.js, timer.js and settings.js. It replaces mealV, setDinner and the home block, and changes no other file.
// Shared state:  S.dinners [{id: date, t: name, r: recipe id, n: servings, done}]   S.recipes [recipes kept from the web or typed in]
//                S.mealin [{id, u: link, t: name, at: when}] links a phone shared, until a screen has read them. The recipe keeps `at`.
//                S.mfav [recipe ids]   S.shopck [{id: ingredient, d: [dates it was bought for]}]   S.mealck [{id: prep task}]   S.mealp {kitchen settings}
// Recipe sources are the entries of SRC. Links from any website are read by the hub at /api/recipe, because a web page may not read another site.
const ML={tab:'week',off:0,open:null,for:null,q:'',cat:'For you',days:7,y:{},cache:{},lists:{},net:'',was:'',n:null,seq:0};
const mlSet=()=>({n:4,at:1110,units:'us',no:[],home:['salt','black pepper','pepper','water','olive oil','vegetable oil','sugar'],...S.mealp});
const mlPut=o=>{S.mealp={...mlSet(),...o};save()};
Object.assign(ICON,{swap:'M7 4 3.500 7.500 7 11M4 7.500h13M17 13l3.500 3.500L17 20M20 16.500H7',cart:'M3 5h2.500l2 10.500h10.500l2-7.500H6.500M9.500 20h.01M16.500 20h.01',link:'M10 14a4 4 0 0 0 5.700 0l3-3A4 4 0 0 0 13 5.300l-1 1M14 10a4 4 0 0 0-5.700 0l-3 3a4 4 0 0 0 5.700 5.700l1-1',phone:'M8 3h8a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2zM11 18h2',search:'M10.500 4.500a6 6 0 1 0 0 12 6 6 0 0 0 0-12zM15 15l5 5',dice:'M5 5h14v14H5zM9 9h.01M15 9h.01M12 12h.01M9 15h.01M15 15h.01'});
{const m=EXTRA.find(e=>e[0]==='meals');if(m)m[3]='Plan the week, find recipes, shop and prep.'}

/* ---------- reading ingredients ---------- */
const FR={'½':'1/2','⅓':'1/3','⅔':'2/3','¼':'1/4','¾':'3/4','⅛':'1/8','⅜':'3/8','⅝':'5/8','⅞':'7/8','⅕':'1/5','⅙':'1/6'};
// kind: v = volume in teaspoons, w = weight in ounces, anything else is counted.
const UNITS={};[['v',1,'tsp|tsps|teaspoon|teaspoons'],['v',3,'tbsp|tbsps|tbs|tbls|tblsp|tblsps|tablespoon|tablespoons'],['v',48,'cup|cups'],['v',6,'fl oz|fluid ounce|fluid ounces'],['v',96,'pint|pints'],['v',192,'quart|quarts|qt'],['v',.20288,'ml|milliliter|milliliters|millilitre|millilitres'],['v',202.88,'l|liter|liters|litre|litres'],['w',1,'oz|ounce|ounces'],['w',16,'lb|lbs|pound|pounds'],['w',.035274,'g|gram|grams|gr'],['w',35.274,'kg|kilogram|kilograms'],
...['can','clove','head','bunch','sprig','loaf','slice','stalk','stick','package','jar','pinch','handful','dash'].map(u=>[u,1,u+'|'+({bunch:'bunches',loaf:'loaves',pinch:'pinches',dash:'dashes'}[u]||u+'s')]),['can',1,'tin|tins'],['package',1,'pack|packs|packet|packets|pkg']].forEach(([k,m,w])=>w.split('|').forEach(x=>UNITS[x]=[k,m]));
const unitRe=new RegExp('^('+Object.keys(UNITS).sort((a,b)=>b.length-a.length).join('|')+')\\b\\.?\\s*(?:of\\s+)?','i');
const num=s=>s.trim().split(/\s+/).reduce((a,p)=>{const[x,y]=p.split('/').map(Number);return a+(y?x/y:x)},0);
const NUM='\\d+\\s+\\d+\\/\\d+|\\d+\\/\\d+|\\d*\\.?\\d+',numRe=new RegExp(`^(${NUM})(?:\\s*(?:-|–|to)\\s*(${NUM}))?\\s*`);
const ADJ=/\b(fresh|freshly|large|small|medium|big|whole|boneless|skinless|ripe|raw|finely|roughly|thinly|coarsely|chopped|sliced|diced|minced|grated|shredded|crushed|peeled|ground(?= (?:black )?pepper| cumin| coriander)|cold|cooked|heaped|organic|extra[- ]virgin|unsalted|salted|low[- ]sodium|good|quality|plain(?= yogurt| flour)|baby(?= spinach)|baby(?= potato))\b/gi;
const single=w=>/(ss|us|is|lens|hummus)$/.test(w)?w:w.replace(/leaves$/,'leaf').replace(/chil(l)?ies$/,'chili').replace(/^chilli$/,'chili').replace(/ies$/,'y').replace(/(o|ch|sh)es$/,'$1').replace(/s$/,'');
const SAME={'garlic clove':'garlic','clove garlic':'garlic','cilantro leaf':'cilantro','basil leaf':'basil','spring onion':'scallion','green onion':'scallion','aubergine':'eggplant','courgette':'zucchini','caster sugar':'sugar','granulated sugar':'sugar','plain flour':'all-purpose flour','minced beef':'ground beef','beef mince':'ground beef','parmesan cheese':'parmesan','red onions':'red onion'};
const memo=new Map;
function parseIng(line){let s=String(line).replace(/[½⅓⅔¼¾⅛⅜⅝⅞⅕⅙]/g,c=>' '+FR[c]).replace(/\s+/g,' ').trim();if(memo.has(s))return memo.get(s);const raw=s,o={raw,q:0,q2:0,k:'',m:1,size:'',name:'',note:''};
let m=s.match(numRe);if(m){o.q=num(m[1]);o.q2=m[2]?num(m[2]):0;s=s.slice(m[0].length)}
const par=()=>{const p=s.match(/^\(([^)]*)\)\s*/);if(p){o.size=o.size||p[1];s=s.slice(p[0].length)}};par();
if((m=s.match(unitRe))&&(o.q||/^(pinch|handful|dash)/i.test(m[1]))){[o.k,o.m]=UNITS[m[1].toLowerCase()];s=s.slice(m[0].length);if(!o.q)o.q=1}par();
const c=s.search(/,|\s\(/);if(c>0){o.note=s.slice(c).replace(/^[,\s(]+|\)\s*$/g,'').trim();s=s.slice(0,c)}
o.name=s.trim()||raw;let k=o.name.toLowerCase().replace(/^(of|a|an)\s+/,'');k=k.replace(/^tinned /,'canned ').replace(/\bcoriander\b(?! seed)/,/ground|powder/.test(k)?'coriander':'cilantro');if(/^crushed tomato/.test(k))k='crushed tomato';else if(/^(minced|ground) (beef|pork|lamb|turkey|chicken)$|^(beef|pork|lamb|turkey|chicken) mince$/.test(k))k='ground '+k.match(/beef|pork|lamb|turkey|chicken/)[0];else if(/^ground coriander$|^coriander powder$/.test(k))k='ground coriander';else{const adj=k.match(ADJ);if(adj&&!o.note)o.note=adj.filter(a=>/ed$/.test(a)).join(' ');k=k.replace(ADJ,'').replace(/\s+/g,' ').trim()||k}
if(o.k==='can'&&/tomato|bean|chickpea/.test(k))k='canned '+k;
k=k.split(' ').map((w,i,a)=>i===a.length-1?single(w):w).join(' ');o.key=SAME[k]||k;if(!o.k&&o.size&&/\bcans?\b/.test(o.name))o.k='can';memo.set(raw,o);return o}

const frac=q=>{if(q>=20)return String(Math.round(q));const w=Math.floor(q+.04),f=q-w,b=[[0,''],[.125,'⅛'],[.25,'¼'],[.333,'⅓'],[.5,'½'],[.667,'⅔'],[.75,'¾'],[1,'']].reduce((a,x)=>Math.abs(x[0]-f)<Math.abs(a[0]-f)?x:a);return b[0]===1?String(w+1):(w||!b[1]?w:'')+b[1]||'⅛'};
const plur=(u,q)=>q>1?({bunch:'bunches',loaf:'loaves',pinch:'pinches',dash:'dashes'}[u]||u+'s'):u;
// An amount in the units the household uses. For the shop, counted things round up.
function amount(k,b,shop){const us=mlSet().units==='us';if(!b)return'';
if(k==='v'){if(us)return b>=11.500?`${frac(b/48)} cup${b>48&&frac(b/48)!=='1'?'s':''}`:b>=2.900?`${frac(b/3)} tbsp`:`${frac(b)} tsp`;const ml=b*4.929;return ml<20?(b>=2.900?`${frac(b/3)} tbsp`:`${frac(b)} tsp`):ml>=1000?`${+(ml/1000).toFixed(1)} l`:`${Math.round(ml/5)*5} ml`}
if(k==='w'){if(us)return b>=15.500?`${frac(Math.round(b/4)/4)} lb`:`${frac(b>4?Math.round(b):b)} oz`;const g=b*28.35;return g>=1000?`${+(g/1000).toFixed(1)} kg`:`${Math.round(g/5)*5} g`}
const q=shop?Math.ceil(b-.05):b;return frac(q)+(k?' '+plur(k,q):'')}
function ingLine(line,x=1){const o=parseIng(line);if(!o.q)return{a:'',n:o.name,note:o.note};const same=(o.k==='v'||o.k==='w')&&/\b(g|kg|gr|grams?|ml|l|lit(?:er|re)s?)\b/i.test(o.raw)!==(mlSet().units==='metric');
const lo=same||o.k==='v'||o.k==='w'?amount(o.k,o.q*o.m*x):amount(o.k,o.q*x),hi=o.q2?amount(o.k,o.q2*o.m*x):'';return{a:hi&&hi!==lo?`${lo.split(' ')[1]&&lo.split(' ')[1].slice(0,3)===hi.split(' ')[1]?.slice(0,3)?lo.split(' ')[0]:lo} to ${hi}`:lo,n:(o.size&&!(o.k==='w')?`(${o.size}) `:'')+o.name,note:o.note}}

/* ---------- shop aisles, diets ---------- */
const AISLES=[['Produce','#a8d672'],['Meat and fish','#ff8465'],['Dairy and eggs','#8ccdfb'],['Bread and grains','#ffcf33'],['Cans and jars','#ffb3cf'],['Spices and oils','#d6c3ff'],['Frozen','#9db7ff'],['Everything else','#d9d9d4']];
const AISLE=[[6,/frozen/],[4,/canned|stock|broth|sauce|coconut milk|paste|puree|crushed tomato|passata|olives?\b|capers?\b|honey|syrup|jam|peanut butter|mustard|ketchup|mayo/],[5,/powder|flakes?\b|dried|ground (?!beef|turkey|pork|chicken|lamb|meat)|cumin|paprika|oregano|cinnamon|masala|turmeric|nutmeg|coriander seed|sesame|bay lea|salt|^(black )?pepper$|vinegar|\boil\b|sugar|vanilla|baking|cornstarch|yeast/],[2,/milk|butter(?!nut| bean)|cream|cheese|parmesan|mozzarella|feta|cheddar|yogurt|\beggs?\b|ghee|ricotta/],[1,/chicken|beef|pork|lamb|turkey|sausage|bacon|ham\b|steak|mince|cod\b|salmon|tuna|fish|shrimp|prawn|crab|mussel|clam|squid|duck|chorizo|haddock/],[3,/bread|dough|tortilla|bun|pita|rice|pasta|spaghetti|noodle|penne|macaroni|flour|oats?\b|quinoa|couscous|lentil|breadcrumb|loaf|cracker|polenta/],[0,/onion|garlic|leek|potato|carrot|celery|kale|spinach|lettuce|cabbage|broccoli|cauliflower|bell pepper|pepper|chil[il]|tomato|cucumber|avocado|lemon|lime|orange|apple|banana|berry|berries|mushroom|zucchini|eggplant|squash|pumpkin|peas?\b|bean sprout|green bean|corn|ginger|basil|parsley|cilantro|coriander|thyme|rosemary|mint|dill|chive|scallion|shallot|herb|asparagus|radish|beet|fennel|bok choy/],[4,/beans?\b|chickpea/]];
const aisle=k=>AISLE.find(([,r])=>r.test(k))?.[0]??7;
const MEAT=/\b(chicken|beef|pork|lamb|turkey|sausages?|bacon|ham|steak|mince|duck|chorizo|veal|goat|pancetta|prosciutto|salami|gelatine?)\b/i,FISH=/\b(cod|salmon|tuna|fish|haddock|anchov\w+|trout|sardines?|mackerel|halibut|tilapia)\b/i,SHELL=/\b(shrimps?|prawns?|crab|lobster|mussels?|clams?|oysters?|scallops?|squid)\b/i;
const DIET={veg:['Vegetarian','meat or fish',s=>MEAT.test(s)||FISH.test(s)||SHELL.test(s)],pork:['No pork','pork',s=>/\b(pork|bacon|ham|chorizo|pancetta|prosciutto|salami|lard|italian sausages?)\b/i.test(s)],shell:['No shellfish','shellfish',s=>SHELL.test(s)],fish:['No fish','fish',s=>FISH.test(s)],nut:['No nuts','nuts',s=>/\b(nuts?|peanuts?|almonds?|walnuts?|pecans?|cashews?|pistachios?|hazelnuts?|macadamias?|satay)\b/i.test(s)],milk:['No dairy','dairy',s=>/\b(milk|butter|buttermilk|cream|cheese|parmesan|mozzarella|feta|cheddar|yogh?urt|ghee|ricotta|mascarpone|custard|cr[eè]me|fraiche|halloumi|paneer|pecorino|gruy[eè]re|gouda|brie|camembert|gorgonzola|whey)\b/i.test(s.replace(/\b(coconut|almond|oat|soy|rice|peanut|cashew|cocoa)[- ](milk|butter|cream|yogurt)\b|butter beans?|cream of tartar/gi,''))],egg:['No eggs','eggs',s=>/\b(eggs?|mayo(nnaise)?|meringue)\b/i.test(s)],gluten:['No gluten','gluten',s=>/\b(flour|bread(crumbs)?|pasta|spaghetti|penne|macaroni|noodles?|couscous|dough|soy sauce|barley|bulgur|buns?|pita|crackers?|puff pastry|pastry|flour tortillas?|beer|lasagne?|linguine|fettuccine)\b/i.test(s.replace(/\b(corn|rice|almond|chickpea|coconut|gluten[- ]free)[- ](flour|noodles?|pasta|bread)\b/gi,''))]};
const mlClash=r=>r.ing?mlSet().no.filter(d=>r.ing.some(i=>DIET[d]?.[2](i))):[];

/* ---------- recipes ---------- */
const kept=()=>S.recipes||[];
const rec=id=>id&&(kept().find(r=>r.id===id)||ML_BUILTIN.find(r=>r.id===id)||ML.cache[id])||null;
const dinAt=k=>dinners().find(d=>d.id===k&&d.t);
// Plans made before recipes existed are plain names. A name that matches a recipe picks it up.
const recOf=d=>d&&(rec(d.r)||(d.r===''?null:[...ML_BUILTIN,...kept()].find(r=>r.t.toLowerCase()===d.t.trim().toLowerCase())))||null;
const mlKeep=r=>{if(ML_BUILTIN.includes(r)||kept().some(x=>x.id===r.id))return;S.recipes=[...kept(),JSON.parse(JSON.stringify(r))]};
// Drop web recipes nobody saved once their dinner is a week gone.
const mlTidy=()=>{const use=new Set([...dinners().map(d=>d.r),...S.mfav||[]]),v=kept().filter(r=>r.own||use.has(r.id));if(v.length!==kept().length)S.recipes=v};
setDinner=(k,t,r='',n)=>{const v=dinners(),i=v.findIndex(d=>d.id===k),d={id:k,t,r};if(n)d.n=n;if(i<0)v.push(d);else v[i]=d;mlTidy();save()};
const isFav=id=>(S.mfav||[]).includes(id);
const secsIn=t=>{const out=[],re=/(\d+(?:\s+\d+\/\d+|\/\d+|\.\d+)?|half an|an|one|two)(?:\s*(?:-|–|to)\s*\d+(?:\.\d+)?)?\s*[- ]?(hours?|hrs?|minutes?|mins?)\b(?:\s*(?:and\s*)?(\d+)\s*(?:minutes?|mins?))?/gi;let m;while(m=re.exec(t)){const w={'half an':.5,an:1,one:1,two:2}[m[1].toLowerCase()]??num(m[1]),h=/^h/i.test(m[2]),s=Math.round(w*(h?3600:60)+(m[3]?+m[3]*60:0));if(s>=60&&s<=43200)out.push({s,i:m.index})}return out};
const guessMins=r=>{const m=(r.steps||[]).filter(s=>!/overnight/i.test(s)).flatMap(secsIn).reduce((a,x)=>a+x.s/60,0);return m?Math.max(15,Math.round((m+10)/5)*5):0};
const minsOf=r=>r.mins||(r.guess??=guessMins(r));
const minWord=m=>m<60?`${m} min`:`${m/60|0} hr${m%60?` ${m%60} min`:''}`;
const rTime=r=>{const m=minsOf(r);return m?(r.mins?'':'About ')+minWord(m):''};
const https=u=>/^https:\/\//i.test(u||'')?u:'';
const TINT=['#b9e3a5','#ffcf33','#8ccdfb','#ff8465','#d6c3ff','#ffb3cf'];
const tint=s=>TINT[[...s].reduce((a,c)=>a+c.charCodeAt(0),0)%TINT.length];
const rPic=r=>{const u=r.img&&(/^data:image\/(jpeg|png|webp);base64,[\w+/=]+$/.test(r.img)?r.img:https(r.img));return Array.isArray(r.art)?mlDish(r.art,r.id):u?`<img class="mlp" src="${esc(u)}" alt="" loading="lazy" referrerpolicy="no-referrer" style="background:${tint(r.id)}">`:`<i class="mln" style="background:${tint(r.id)}">${ic('meals')}</i>`};
document.addEventListener('error',e=>{if(e.target.matches?.('img.mlp')){const i=document.createElement('i');i.className='mln';i.style.background=e.target.style.background;i.innerHTML=ic('meals');e.target.replaceWith(i)}},true);
// Steps from the web arrive as one block, as numbered lines or as a list.
function toSteps(t){let v=(Array.isArray(t)?t:String(t||'').split(/\r?\n+/)).map(s=>String(s).replace(/\s+/g,' ').replace(/^\s*(?:step\s*)?\d+\s*[.):-]?\s+(?=[A-Z])/i,'').replace(/^(?:step\s*\d+|▢|•|-)\s*:?\s*/i,'').trim()).filter(s=>s.length>2);
if(v.length<3)v=v.flatMap(s=>{const p=s.match(/[^.!?]+[.!?]+(?:\s|$)|[^.!?]+$/g)||[s],o=[];p.forEach(x=>{const l=o.length-1;if(l>=0&&o[l].length<110)o[l]+=x;else o.push(x)});return o.map(x=>x.trim())});return v}
const inF=t=>mlSet().units!=='us'||/\d\s?°?\s?F\b/.test(t)?t:t.replace(/(\d{2,3})\s?(?:°|º|degrees\s)?\s?C\b(?!\w)(?!\s*[/(]\s*\d{3}\s?°?\s?F)(?:\/fan \d+C)?/g,(m,c)=>+c<40?m:`${Math.round((c*9/5+32)/25)*25}°F`);

/* ---------- recipes from the web ---------- */
const mlGet=async u=>{const c=new AbortController,t=setTimeout(()=>c.abort(),12000);try{const r=await fetch(u,{signal:c.signal});if(!r.ok)throw Error(r.status);return await r.json()}finally{clearTimeout(t)}};
const SRC={
// TheMealDB. The key "1" is its public key for personal and test use. An app offered to the public needs a supporter key.
mealdb:{name:'TheMealDB',url:'https://www.themealdb.com/api/json/v1/1/',
full(m){const ing=[];for(let i=1;i<21;i++){const n=(m['strIngredient'+i]||'').trim(),q=(m['strMeasure'+i]||'').trim();if(n)ing.push(/^[\d½¼¾⅓⅔⅛⅜⅝⅞]/.test(q)?`${q} ${n}`:q?`${n}, ${q.toLowerCase()}`:n)}
return{id:'m-'+m.idMeal,t:m.strMeal,src:'TheMealDB',url:https(m.strSource)||`https://www.themealdb.com/meal/${m.idMeal}`,img:m.strMealThumb?m.strMealThumb+'/large':'',tags:[m.strArea,m.strCategory].filter(x=>x&&x!=='Unknown'),ing,steps:toSteps(m.strInstructions)}},
lite:m=>({id:'m-'+m.idMeal,t:m.strMeal,src:'TheMealDB',img:m.strMealThumb+'/medium',lite:1}),
async search(q){return((await mlGet(this.url+'search.php?s='+encodeURIComponent(q))).meals||[]).map(this.full)},
async list(k){return((await mlGet(this.url+'filter.php?'+k)).meals||[]).map(this.lite)},
async random(){const m=(await mlGet(this.url+'random.php')).meals?.[0];return m&&this.full(m)},
async get(r){const m=(await mlGet(this.url+'lookup.php?i='+r.id.slice(2))).meals?.[0];return m&&this.full(m)}},
// Wikibooks Cookbook, CC BY-SA 4.0.
books:{name:'Wikibooks Cookbook',url:'https://en.wikibooks.org/w/api.php?origin=*&format=json&formatversion=2&',
async search(q){const j=await mlGet(this.url+'action=query&generator=search&gsrnamespace=102&gsrlimit=12&prop=pageimages|info&inprop=url&piprop=thumbnail&pithumbsize=640&gsrsearch='+encodeURIComponent(q+' incategory:Recipes'));
return(j.query?.pages||[]).sort((a,b)=>a.index-b.index).map(p=>({id:'w-'+p.pageid,t:p.title.replace(/^Cookbook:/,'').replace(/ \(.*\)$/,''),src:'Wikibooks Cookbook, CC BY-SA',url:p.fullurl,img:p.thumbnail?.source||'',lite:1}))},
async get(r){const j=await mlGet(this.url+'action=parse&prop=text&pageid='+r.id.slice(2)),d=new DOMParser().parseFromString(j.parse.text,'text/html');d.querySelectorAll('sup,style,.mw-editsection,.navbox').forEach(e=>e.remove());
const ing=[],steps=[];let at='';d.querySelectorAll('h2,h3,li,tr').forEach(e=>{const t=e.textContent.replace(/\s+/g,' ').trim();if(/^H/.test(e.tagName)){if(e.tagName==='H2'||/ingredient|procedure|method|direction|preparation/i.test(t))at=/ingredient/i.test(t)?'i':/procedure|method|direction|preparation|instruction/i.test(t)?'p':'';return}
if(e.tagName==='LI'){if(at==='i'&&!e.querySelector('li'))ing.push(t);if(at==='p'&&!e.parentNode.closest('li'))steps.push(t)}
else if(at==='i'){const c=[...e.querySelectorAll('td')].map(x=>x.textContent.trim());if(c.length>1&&c[0]&&!/^total/i.test(c[0]))ing.push(`${/^[\d½¼¾⅓⅔⅛]/.test(c[1])?c[1]:''} ${c[0]}`.trim())}});
const box=n=>[...d.querySelectorAll('.infobox tr,table tr')].find(x=>new RegExp('^\\s*'+n,'i').test(x.textContent))?.textContent||'',tm=secsIn(box('Time'));if(!ing.length||!steps.length)return null;
return{...r,lite:0,tags:[],ing,steps,serves:+(box('(Servings|Yield)').match(/\d+/)||[0])[0],mins:tm.length?Math.round(tm[0].s/60):0}}}};
// Schema.org recipe data, as the hub hands it over from any recipe site.
function fromSchema(j,url){const txt=h=>{const d=new DOMParser().parseFromString(String(h??''),'text/html');return d.body.textContent.replace(/\s+/g,' ').trim()},arr=x=>x==null?[]:Array.isArray(x)?x:[x];
const dur=s=>{const m=String(s||'').match(/P(?:(\d+)D)?T?(?:(\d+)H)?(?:(\d+)M)?/);return m?(+m[1]||0)*1440+(+m[2]||0)*60+(+m[3]||0):0},walk=x=>arr(x).flatMap(s=>typeof s==='string'?toSteps(txt(s.replace(/<\/(p|li)>|<br\s*\/?>/gi,'\n')).length<140?[txt(s)]:s.split(/<\/(?:p|li)>|<br\s*\/?>|\n/i).map(txt)):s.itemListElement?walk(s.itemListElement):[txt(s.text||s.name)]).filter(Boolean);
const im=arr(j.image)[0],host=new URL(url).hostname.replace(/^www\./,''),ing=arr(j.recipeIngredient||j.ingredients).map(txt).filter(Boolean),steps=toSteps(walk(j.recipeInstructions));if(!ing.length)return null;
return{id:'u-'+uid()+uid(),t:txt(j.name)||'Recipe',src:host,url:https(url),img:/^data:/.test(im)?im:https(typeof im==='string'?im:im?.url),mins:dur(j.totalTime)||dur(j.prepTime)+dur(j.cookTime),serves:+(String(arr(j.recipeYield)[0]??'').match(/\d+/)||[0])[0],tags:arr(j.recipeCuisine).slice(0,1).map(txt).filter(Boolean),ing,steps,own:1}}
// Pictures from other sites are kept as small copies, so a kept recipe still looks right when that site changes.
const shrink=src=>new Promise(ok=>{if(!/^data:image\//.test(src||''))return ok('');const i=new Image;i.onload=()=>{const k=Math.min(1,640/Math.max(i.width,i.height)),c=document.createElement('canvas');c.width=i.width*k;c.height=i.height*k;c.getContext('2d').drawImage(i,0,0,c.width,c.height);ok(c.toDataURL('image/jpeg',.72))};i.onerror=()=>ok('');i.src=src});

const CATS={'For you':0,Favorites:0,'Added by you':0,Quick:0,Chicken:'c=Chicken',Beef:'c=Beef',Seafood:'c=Seafood',Pasta:'c=Pasta',Vegetarian:'c=Vegetarian',Soup:0,Mexican:'a=Mexico',Italian:'a=Italy',Indian:'a=India',Chinese:'a=China',Japanese:'a=Japan',Thai:'a=Thailand',Greek:'a=Greece',American:'a=United%20States',Breakfast:'c=Breakfast',Dessert:'c=Dessert'};
const mine0=()=>[...kept().slice().reverse(),...ML_BUILTIN];
function hereList(){const q=ML.q.toLowerCase(),c=ML.cat,ok=r=>!mlClash(r).length;if(q){const w=q.split(/\s+/);return mine0().filter(r=>{const t=[r.t,...r.tags||[],...r.ing].join(' ').toLowerCase();return w.every(x=>t.includes(x))})}
if(c==='Favorites')return mine0().filter(r=>isFav(r.id));
if(c==='Added by you')return mine0().filter(r=>r.own);
if(c==='Quick')return mine0().filter(r=>ok(r)&&minsOf(r)&&minsOf(r)<=30);
if(c==='For you'){const soon=new Set(dinners().map(d=>recOf(d)?.id));return mine0().filter(ok).sort((a,b)=>soon.has(a.id)-soon.has(b.id))}
return mine0().filter(r=>ok(r)&&(r.tags||[]).includes(c))}
const webKey=()=>ML.q?'q:'+ML.q.toLowerCase():ML.cat==='For you'?['c=Pasta','c=Chicken','a=Mexico','c=Vegetarian','a=Italy','c=Seafood','a=United%20States'][new Date().getDay()]:CATS[ML.cat]||'';
async function webList(){const k=webKey(),my=++ML.seq;if(!k){ML.net='';return mlGrid()}if(ML.lists[k]){ML.net='ok';return mlGrid()}
ML.net='wait';mlGrid();const veg=mlSet().no.includes('veg');let v=[],bad=0;
if(k.startsWith('q:')){const r=await Promise.allSettled([SRC.mealdb.search(ML.q),SRC.books.search(ML.q)]);r.forEach(x=>x.status==='fulfilled'?v.push(...x.value):bad++);bad=bad===2}
else try{v=await SRC.mealdb.list(veg&&k!=='c=Dessert'&&k!=='c=Breakfast'?'c=Vegetarian':k)}catch{bad=1}
if(!bad){v.forEach(r=>{if(!ML.cache[r.id]||ML.cache[r.id].lite)ML.cache[r.id]=r});ML.lists[k]=v.map(r=>r.id)}
if(my!==ML.seq)return;ML.net=bad?'off':'ok';mlGrid()}

/* ---------- pieces of screen ---------- */
const dayWord=(k,long)=>{const n=daysApart(key(new Date()),k);return n===0?'Tonight':n===1?'Tomorrow':fmt(unkey(k),{weekday:long||n<7?'long':'short',...(n>=7||n<0?{month:'short',day:'numeric'}:{})})};
// An evening event that overlaps dinner is worth knowing when choosing what to cook.
const evening=k=>S.events.filter(e=>e.day===k&&!e.all&&e.s<1230&&e.e>1020).sort((a,b)=>a.s-b.s)[0];
const tiles=v=>v.map(r=>`<button class="mlt" data-act="mlopen" data-id="${esc(r.id)}">${rPic(r)}<span class="capt"><b>${esc(r.t)}</b>${[rTime(r),r.lite||r.src?esc((r.src||'').split(',')[0]):''].filter(Boolean).join(' · ')}</span>${isFav(r.id)?`<i class="mlh">${ic('heart')}</i>`:''}</button>`).join('');
const TABS=[['week','This week'],['find','Find'],['shop','Shopping'],['prep','Prep']];
const mlHead=(x='')=>`<header class="mlhd"><h1>Meals</h1><div class="seg">${TABS.map(([k,n])=>`<button class="btn ${ML.tab===k?'on':''}" data-act="mltab" data-id="${k}">${n}</button>`).join('')}</div><span class="sp"></span>${x}<button class="ib" data-act="mlkit" aria-label="Kitchen settings">${ic('settings')}</button></header>`;
const mlSig=()=>ML.open?'r:'+ML.open:ML.tab+(ML.tab==='week'?ML.off:'');
function mealV2(el){const sig=mlSig(),y=ML.y[sig]||0,moved=ML.was!==sig&&ML.was;ML.was=sig;el.innerHTML=`<div class="ml">${ML.open?recipeV():{week:weekV,find:findV,shop:shopV,prep:prepV}[ML.tab]()}</div>`;view.scrollTop=y;
if(moved&&MV.cur==='meals')play($('.mlb',el),[{opacity:0,translate:'0 12px'},{opacity:1,translate:'0 0'}]);
if(ML.open)recipeAfter();else if(ML.tab==='find')webList();else if(ML.tab==='week')weekDrag($('.mlw',el))}
mealV=mealV2;
view.addEventListener('scroll',()=>{if(cur==='meals'&&ML.was===mlSig())ML.y[ML.was]=view.scrollTop},{passive:true});
const mlGo=(o,top)=>{Object.assign(ML,o);if(top)ML.y[mlSig()]=0;if(cur==='meals')render();else go('meals')};

/* this week */
function weekV(){const d0=ML.off*7,ks=[0,1,2,3,4,5,6].map(i=>key(day(d0+i))),empty=ks.filter(k=>!dinAt(k)).length;
return mlHead(`${empty?`<button class="btn" data-act="mlfill">Fill ${empty===7?'the week':empty===1?'the empty day':empty+' empty days'}</button>`:''}<button class="ib" data-act="mloff" data-id="-1" aria-label="Earlier week" ${ML.off?'':'disabled'}>${ic('left')}</button><button class="ib" data-act="mloff" data-id="1" aria-label="Later week" ${ML.off>2?'disabled':''}>${ic('right')}</button>`)+
`<div class="mlb mlw">${ks.map((k,i)=>{const d=dinAt(k),r=recOf(d),e=evening(k),busy=e?`<small class="mle">${esc(e.t)}, ${clock(e.s)}</small>`:'',first=i===0&&!ML.off;
if(!d)return`<button class="mld none ${i?'':'big'}" data-act="mlday" data-id="${k}" data-day="${k}"><span class="dn">${dayWord(k)}</span><span class="mla">${ic('plus')}<b>Plan something</b></span>${busy}</button>`;
return`<section class="mld ${i?'':'big'}" data-day="${k}"><button class="mlf" data-act="mlday" data-id="${k}" aria-label="${dayWord(k)}: ${esc(d.t)}">${r?rPic(r):`<i class="mln" style="background:${tint(d.t)}"><b>${esc(d.t)}</b></i>`}</button><span class="dn">${dayWord(k)}</span>${busy}<div class="mlc">${r?`<b>${esc(d.t)}</b>`:''}<span>${d.done?'Cooked':r?rTime(r):'No recipe'}${first&&r&&!d.done&&minsOf(r)&&mlSet().at-minsOf(r)>minNow()?`. Start by ${clock(mlSet().at-minsOf(r))}`:''}</span>${first&&r&&!d.done?`<button class="btn hot" data-act="mlcook" data-id="${esc(r.id)}">${ic('play')}Start cooking</button>`:''}</div></section>`}).join('')}</div>`}
// Hold a dinner and drop it on another day to swap the two.
function weekDrag(g){if(!g)return;let d=null;const lift=()=>{d.on=true;d.s.classList.add('up');navigator.vibrate?.(12)};
g.addEventListener('pointerdown',e=>{const s=e.target.closest('section.mld');if(!s||e.button||!e.isPrimary)return;d={s,x:e.clientX,y:e.clientY,id:e.pointerId,m:e.pointerType==='mouse'};if(!d.m)d.t=setTimeout(lift,320)});
g.addEventListener('touchmove',e=>{if(d?.on)e.preventDefault()},{passive:false});g.addEventListener('contextmenu',e=>e.preventDefault());g.addEventListener('dragstart',e=>e.preventDefault());
g.addEventListener('pointermove',e=>{if(!d||e.pointerId!==d.id)return;const x=e.clientX-d.x,y=e.clientY-d.y;if(!d.on){if(Math.hypot(x,y)<9)return;if(!d.m){clearTimeout(d.t);d=null;return}lift()}
if(!d.cap){g.setPointerCapture(d.id);d.cap=1}d.s.style.translate=`${x}px ${y}px`;const o=document.elementsFromPoint(e.clientX,e.clientY).map(n=>n.closest?.('.mld')).find(n=>n&&n!==d.s);$$('.to',g).forEach(n=>n!==o&&n.classList.remove('to'));o?.classList.add('to');d.o=o});
const end=e=>{if(!d||e.pointerId!==d.id)return;clearTimeout(d.t);const q=d;d=null;if(!q.on)return;AP.skip=Date.now();q.s.classList.remove('up');if(!q.o||e.type!=='pointerup'){const v=q.s.style.translate;q.s.style.translate='';play(q.s,[{translate:v||'0 0'},{translate:'0 0'}],{duration:260});q.o?.classList.remove('to');return}
mlSwap(q.s.dataset.day,q.o.dataset.day)};g.addEventListener('pointerup',end);g.addEventListener('pointercancel',end)}
function mlSwap(a,b){const old=JSON.stringify(dinners()),x=dinAt(a),y=dinAt(b);S.dinners=dinners().filter(d=>d.id!==a&&d.id!==b);if(x)S.dinners.push({...x,id:b});if(y)S.dinners.push({...y,id:a});save();render();toast(y?`Swapped ${dayWord(a)} and ${dayWord(b)}`:`Moved to ${dayWord(b)}`,'Undo',()=>{S.dinners=JSON.parse(old);save();render()})}
function mlFill(){const old=JSON.stringify(dinners()),ks=[0,1,2,3,4,5,6].map(i=>key(day(ML.off*7+i))),used=new Set(dinners().map(d=>recOf(d)?.id)),pool=mine0().filter(r=>!r.tags?.includes('Breakfast')&&!r.tags?.includes('Dessert')&&!mlClash(r).length).sort((a,b)=>isFav(b.id)-isFav(a.id)||Math.random()-.5);let n=0,last='';
const kind=r=>(r.tags||[]).find(t=>/Chicken|Beef|Pork|Seafood|Pasta|Soup|Vegetarian/.test(t))||'';
for(const k of ks){const d=dinAt(k);if(d){last=kind(recOf(d)||{});continue}const e=evening(k),fit=pool.filter(r=>!used.has(r.id)),quick=fit.filter(r=>minsOf(r)<=30),v=e&&quick.length?quick:fit.length?fit:pool,r=v.find(r=>kind(r)!==last)||v[0];if(!r)break;setDinner(k,r.t,r.id);used.add(r.id);last=kind(r);n++}
render();toast(n?n>1?`${n} dinners added, with quick ones on busy evenings`:'1 dinner added':'No recipe fits your kitchen settings','Undo',n?()=>{S.dinners=JSON.parse(old);save();render()}:null)}
function daySheet(k){const d=dinAt(k);sheet(`${hd(dayWord(k,1))}<form id="mldf" data-day="${k}"><label for="mld-t">Dinner</label><input id="mld-t" value="${esc(d?.t||'')}" placeholder="Leftovers, eating out…" autocomplete="off" maxlength="80"><div class="row" style="margin-top:20px"><button class="btn">Save</button><button type="button" class="btn q" data-act="mlfor" data-id="${k}">${ic('search')}Find a recipe</button>${d?`<button type="button" class="btn q" data-act="mlclear" data-id="${k}">Clear</button>`:''}</div></form>
<h2 style="margin:28px 0 8px">Quick picks</h2>${mine0().filter(r=>!mlClash(r).length&&!r.tags?.includes('Breakfast')&&!dinners().some(d=>recOf(d)?.id===r.id)).sort((a,b)=>isFav(b.id)-isFav(a.id)||(evening(k)?minsOf(a)-minsOf(b):0)).slice(0,5).map(r=>`<button class="mlq" data-act="mlset" data-id="${k}|${esc(r.id)}"><span>${rPic(r)}</span><b>${esc(r.t)}<small>${rTime(r)}</small></b></button>`).join('')}`)}

/* find */
function findV(){return mlHead(`<button class="btn q" data-act="mllink">${ic('link')}Add a recipe</button>`)+`<div class="mlb"><form class="mls" id="mlsf">${ic('search')}<input id="mlq" type="search" enterkeyhint="search" autocomplete="off" aria-label="Search recipes" placeholder="${ML.for?`What’s for dinner ${/^T(onight|omorrow)$/.test(dayWord(ML.for))?dayWord(ML.for).toLowerCase():'on '+dayWord(ML.for)}?`:'Try “chicken”, “curry” or an ingredient'}" value="${esc(ML.q)}"><button type="button" class="btn q" data-act="mlrand">${ic('dice')}Surprise me</button></form>
<div class="mlk" role="group" aria-label="Kind of recipe">${Object.keys(CATS).map(c=>`<button class="btn ${!ML.q&&ML.cat===c?'on':'q'}" aria-pressed="${!ML.q&&ML.cat===c}" data-act="mlcat" data-id="${c}">${c}</button>`).join('')}</div>${ML.for?`<div class="mlfor"><b>Choosing for ${dayWord(ML.for)}</b><button class="btn q" data-act="mlnofor">Cancel</button></div>`:''}<div id="mlg"></div></div>`}
function mlGrid(){const g=$('#mlg');if(!g)return;const here=hereList(),ids=new Set(here.map(r=>r.id)),web=(ML.net==='ok'?ML.lists[webKey()]||[]:[]).map(rec).filter(r=>r&&!ids.has(r.id)&&!(r.ing&&mlClash(r).length)),k=webKey(),no=mlSet().no.length;
g.innerHTML=(here.length?`<div class="mlgr">${tiles(here)}</div>`:'')
+(web.length?`<h2>From the web</h2><div class="mlgr">${tiles(web)}</div>${no&&web.some(r=>r.lite)?'<p class="dim mlm">Web results are checked against your kitchen settings when you open them.</p>':''}`:'')
+(!k?'':ML.net==='wait'?`<h2>${wt('Looking online')}</h2><div class="mlgr">${skel(4,'mlt')}</div>`:ML.net==='off'?`<p class="dim mlm" role="status">Online recipes can’t be reached from here right now${here.length?', so these are the ones already in the app':''}.</p>`:'')
+(!here.length&&!web.length&&ML.net!=='wait'?`<div class="mlm"><h2>${ML.cat==='Favorites'&&!ML.q?'No favorites yet':ML.cat==='Added by you'&&!ML.q?'Nothing added yet':'Nothing found'}</h2><p class="dim">${ML.cat==='Favorites'&&!ML.q?'Tap Favorite on a recipe to keep it here.':ML.cat==='Added by you'&&!ML.q?'Recipes you type in or send from your phone show up here.':'Try a shorter word, or add a recipe of your own.'}</p></div>`:'')}
function linkSheet(own){sheet(`${hd('Add a recipe')}<form id="mllf"><label for="mll-u">Link to a recipe on any website</label><input id="mll-u" type="text" inputmode="url" autocapitalize="off" placeholder="https://" autocomplete="off"><div class="row" style="margin-top:16px"><button class="btn">Get recipe</button></div><p id="mll-s" class="dim" role="status" style="margin-top:12px"></p></form>${window.HUB?'<p class="dim" style="margin-top:20px">Found one on your phone? Send it here from the phone’s share menu.</p><button class="btn q" style="margin-top:12px" data-act="mlphone">Set up a phone</button>':''}
<h2 style="margin:24px 0 0">Or type it in</h2><form id="mlof"><label for="mlo-t">Name</label><input id="mlo-t" required maxlength="80" autocomplete="off"><div class="two"><div><label for="mlo-n">Serves</label><input id="mlo-n" type="number" min="1" max="24" value="${esc(mlSet().n)}"></div><div><label for="mlo-m">Minutes</label><input id="mlo-m" type="number" min="1" max="999" value="30"></div></div><label for="mlo-i">Ingredients, one on each line</label><textarea id="mlo-i" rows="6" required placeholder="1 lb ground beef&#10;2 onions, chopped"></textarea><label for="mlo-s">Steps, one on each line</label><textarea id="mlo-s" rows="6"></textarea><div class="row act" style="margin-top:20px"><button class="btn">Save recipe</button></div></form>`);$('#mll-u').focus()}

/* one recipe */
function recipeV(){const r=rec(ML.open);if(!r)return`<div class="mlb mlm"><h1>That recipe is gone</h1><button class="btn" data-act="mlback">Back</button></div>`;
const back=`<button class="ib mlx" data-act="mlback" aria-label="Back">${ic('left')}</button>`;if(!r.ing)return`<div class="mlr mlb"><div class="mli">${rPic(r)}${back}</div><div class="mlo"><h1>${esc(r.t)}</h1><div id="mlwait" style="margin-top:16px"><p>${wt('Getting the recipe')}</p>${skel(6,'ln')}</div></div></div>`;
const base=r.serves||4,n=ML.n||dinners().find(d=>d.r===r.id&&d.id>=key(new Date())&&d.n)?.n||mlSet().n,x=n/base,bad=mlClash(r),on=dinners().filter(d=>d.t&&recOf(d)?.id===r.id&&d.id>=key(new Date()));
return`<div class="mlr mlb"><div class="mli">${rPic(r)}${back}</div><div class="mlo"><h1>${esc(r.t)}</h1><p class="mlfa">${[rTime(r),...(r.tags||[]).slice(0,2).map(esc)].filter(Boolean).join(' · ')}</p>
${bad.length?`<p class="mlwarn"><b>Contains ${bad.map(d=>DIET[d][1]).join(' and ')}.</b> Your kitchen settings say to avoid that.</p>`:''}
<div class="row mlac">${r.steps.length?`<button class="btn hot" data-act="mlcook" data-id="${esc(r.id)}">${ic('play')}Start cooking</button>`:''}<button class="btn" data-act="mlplan">${ic('calendar')}${ML.for?`Cook it ${dayWord(ML.for)==='Tonight'?'tonight':dayWord(ML.for)==='Tomorrow'?'tomorrow':'on '+dayWord(ML.for)}`:on.length?'Planned for '+on.map(d=>dayWord(d.id).replace(/^T(?=on|om)/,'t')).slice(0,2).join(' and '):'Add to the week'}</button><button class="btn q mlv ${isFav(r.id)?'on':''}" data-act="mlfav" aria-pressed="${isFav(r.id)}">${ic('heart')}Favorite</button><button class="btn q" data-act="mlsend">${ic('phone')}Send to phone</button></div>
<div class="mlih"><h2>Ingredients</h2><div class="row"><button class="ib" data-act="mln" data-id="-1" aria-label="Fewer servings" ${n<2?'disabled':''}>${ic('minus')}</button><b>Serves ${esc(n)}</b><button class="ib" data-act="mln" data-id="1" aria-label="More servings" ${n>23?'disabled':''}>${ic('plus')}</button></div></div>
${r.serves?'':'<p class="dim small">The recipe doesn’t say how many it serves. Amounts assume 4.</p>'}<ul class="mlg">${r.ing.map(i=>{const l=ingLine(i,x);return`<li><b>${esc(l.a)}</b><span>${esc(l.n)}${l.note?`<small>${esc(l.note)}</small>`:''}</span></li>`}).join('')}</ul>
${r.ahead?.length?`<div class="mlah"><b>Get ahead</b>${r.ahead.map(a=>`<p>${esc(a.t)}</p>`).join('')}</div>`:''}${r.steps.length?`<h2>Method</h2><ol class="mlst">${r.steps.map(s=>`<li>${esc(inF(s))}</li>`).join('')}</ol>`:''}
<div class="row mlsr">${r.src?`<span class="dim">From ${r.url?`<a href="${esc(https(r.url))}" target="_blank" rel="noopener noreferrer">${esc(r.src)}</a>`:esc(r.src)}</span>`:''}${r.own?`<button class="btn q" data-act="mldel">Delete recipe</button>`:''}</div></div></div>`}
// Two codes for a phone's camera. The website's works anywhere. The tablet's copy has the amounts shown here, and needs Tailscale on the phone.
const SND={};
async function sendSheet(){const r=rec(ML.open);if(!r?.ing)return;const n=+$('.mlih b').textContent.match(/\d+/)[0],x=n/(r.serves||4);SND.id=r.id;SND.c=null;
sheet(`${hd('Send to phone')}<p class="dim">${esc(r.t)}</p><div id="mlqr"><p>${wt('Making the code')}</p></div>`);
if(!window.HUB)return $('#mlqr').innerHTML='<p>This works once the app is on your tablet. It shows a code here, and your phone’s camera opens the recipe.</p>';
try{const a=await fetch('/api/pick',{method:'POST',headers:{'X-Hub':'1','Content-Type':'application/json'},body:JSON.stringify({t:r.t,about:[`Serves ${n}`,rTime(r)].filter(Boolean).join(' · '),url:r.url?https(r.url):'',img:/^data:/.test(r.img||'')?r.img:'',steps:r.steps.map(inF),ing:r.ing.map(i=>{const l=ingLine(i,x);return[l.a,l.n].filter(Boolean).join(' ')+(l.note?', '+l.note:'')})})});
if(!a.ok)throw 0;const c=await a.json();if(SND.id!==r.id||!$('#mlqr'))return;SND.c=c;sendDraw(c.web?'web':'tablet')}catch{const e=$('#mlqr');if(e)e.innerHTML='<p>The code could not be made. Close this and try again.</p>'}}
function sendDraw(k){const c=SND.c,q=c?.[k],e=$('#mlqr');if(!e)return;
e.innerHTML=(c.web&&c.tablet?`<div class="seg" role="group" aria-label="What to send">${[['web','Website'],['tablet','Just the recipe']].map(([i,t])=>`<button class="btn ${i===k?'on':''}" aria-pressed="${i===k}" data-act="mlsendk" data-id="${i}">${t}</button>`).join('')}</div>`:'')
+(q?`<svg class="mlqr" viewBox="-4 -4 ${+q.size+8} ${+q.size+8}" role="img" aria-label="Code for the phone’s camera" shape-rendering="crispEdges"><path d="${esc(q.path)}"/></svg><p><b>Point your iPhone or iPad camera at the code</b>, then tap the link it finds.</p><p class="dim">${k==='web'?'Opens the recipe’s own page.':'Opens a plain page with the ingredients and steps, without ads. Tailscale has to be on, and the page is there for a day.'}</p>`
:'<p>This recipe has no web page of its own, and phones can’t reach the tablet because Tailscale is off. Connect it in Settings, under Screens and backup, then try again.</p>')}
async function recipeAfter(){const id=ML.open,r=rec(id);if(!r?.lite||ML.busy===id)return;ML.busy=id;try{const f=await(id[0]==='m'?SRC.mealdb:SRC.books).get(r);if(!f)throw 0;ML.cache[id]=f;if(ML.open===id&&cur==='meals')render()}catch{const w=$('#mlwait');if(w&&ML.open===id)w.innerHTML=`This recipe can’t be read here right now.${r.url?` <a href="${esc(https(r.url))}" target="_blank" rel="noopener noreferrer">Open it on ${esc(r.src.split(',')[0])}</a>`:''}`}ML.busy=0}
function planSheet(r){sheet(`${hd('Which day?')}<p class="dim">${esc(r.t)}</p><div style="margin-top:10px">${Array.from({length:14},(_,i)=>key(day(i))).map(k=>{const d=dinAt(k),e=evening(k);return`<button class="mlpd ${d&&recOf(d)?.id===r.id?'on':''}" data-act="mlset" data-id="${k}|${esc(r.id)}"><b>${dayWord(k)}</b><span>${d?esc(d.t):'Free'}${e?`<small>${esc(e.t)}, ${clock(e.s)}</small>`:''}</span></button>`}).join('')}</div>`)}

/* shopping */
const planned=(from,n)=>Array.from({length:n},(_,i)=>key(day(from+i))).map(k=>{const d=dinAt(k),r=recOf(d);return r?.ing&&!d.done?{k,d,r,x:(d.n||mlSet().n)/(r.serves||4)}:null}).filter(Boolean);
function shopItems(){const m=new Map;planned(0,ML.days).forEach(({k,r,x})=>r.ing.forEach(l=>{const o=parseIng(l);if(!m.has(o.key))m.set(o.key,{id:o.key,name:o.name,sum:{},d:new Set,for:[],size:''});const it=m.get(o.key);let u=o.k,q=o.q*(u==='v'||u==='w'?o.m:1)*x;if(o.key==='garlic'){q=u==='head'?q:q/10;u='head'}if(o.q)it.sum[u]=(it.sum[u]||0)+q;if(o.size)it.size=o.size;const tag=k+'/'+r.id;if(!it.d.has(tag)){it.d.add(tag);it.for.push([k,r.t])}}));
const have=new Set(mlSet().home),got=new Map((S.shopck||[]).map(c=>[c.id,c.d]));
return[...m.values()].map(it=>({...it,d:[...it.d],a:Object.entries(it.sum).map(([u,q])=>amount(u,q,1)).join(' + '),ai:aisle(it.id),home:have.has(it.id),ok:[...it.d].every(t=>got.get(it.id)?.includes(t))}))}
const cap1=s=>s[0].toUpperCase()+s.slice(1);
const shopName=it=>{const b=it.for.length>1||/^(canned|crushed)/.test(it.id)?it.id.replace('canned crushed','canned crushed'):(/cilantro|zucchini|eggplant|scallion|^ground/.test(it.id)?it.id:it.name.toLowerCase().replace(ADJ,'').replace(/\s+/g,' ').trim()||it.id),n=Object.entries(it.sum).some(([u,q])=>!u&&q>1.05||u==='can'||u==='w'||u==='v');let s=b;if(n&&!/s$|rice|flour|butter|sugar|milk|cream|stock|broth|sauce|cheese|parmesan|mozzarella|feta|cumin|powder|oil|vinegar|honey|ginger|basil|parsley|cilantro|yogurt|pepper flakes|masala|paprika|salt|spaghetti|beef|turkey|pork|chicken|steak|cod|salmon|spinach|kale|cabbage|dough|garlic|broccoli|bread|paste|water|cornstarch|syrup|soda|oregano|thyme|starch|corn|pasta|salt|juice|wine|meat|lamb|fish/.test(b))s=b.replace(/(o|ch|sh)$/,'$1e').replace(/([^aeiou])y$/,'$1ie').replace(/loaf$/,'loave')+'s';
return cap1(s.replace(/^canned (.*)$/,'$1, canned')).replace('parmesan','Parmesan')};
function shopV(){const all=shopItems(),need=all.filter(i=>!i.home&&!i.ok),got=all.filter(i=>!i.home&&i.ok),home=all.filter(i=>i.home),ex=S.todos.filter(r=>r.l==='Shopping'),n=need.length+ex.filter(r=>!r.done).length,row=it=>`<div class="mlsi ${it.ok?'done':''}"><button class="chk" role="checkbox" aria-checked="${it.ok}" aria-label="${esc(shopName(it))}" data-act="mlgot" data-id="${esc(it.id)}"></button><button class="t" data-act="mlitem" data-id="${esc(it.id)}"><b>${esc(shopName(it))}</b><span>${esc(it.a)}${it.size&&it.sum.can?` (${esc(it.size)})`:''}</span></button></div>`,ps=planned(0,ML.days);
return mlHead(`<div class="seg" role="group" aria-label="Shop for">${[[3,'3 days'],[7,'7 days'],[14,'2 weeks']].map(([d,l])=>`<button class="btn ${ML.days===d?'on':''}" data-act="mldays" data-id="${d}">${l}</button>`).join('')}</div>`)+
`<div class="mlb mlsh"><p class="mlsum">${n?`<b>${n} thing${n>1?'s':''} to buy</b>`:'<b>Everything is bought</b>'} ${ps.length?`for ${ps.length} dinner${ps.length>1?'s':''}`:'. No dinners with recipes are planned yet'}</p>
<div class="mlais">${AISLES.map(([a,c],i)=>{const v=need.filter(x=>x.ai===i).sort((p,q)=>p.id<q.id?-1:1);return v.length?`<section><h2 style="--c:${c}">${a}</h2>${v.map(row).join('')}</section>`:''}).join('')}
<section><h2 style="--c:#d9d9d4">Your own items</h2><form class="add" id="mlaf"><input type="text" id="mla-t" placeholder="Add an item" aria-label="Add an item" autocomplete="off"><button class="ib on" aria-label="Add">${ic('plus')}</button></form>${ex.sort((a,b)=>(a.done?1:0)-(b.done?1:0)).map(todo).join('')}<p class="dim small" style="margin-top:8px">Shared with the Shopping list in Reminders.</p></section>
${got.length?`<section><h2 style="--c:#b9e3a5">In the cart</h2>${got.map(row).join('')}</section>`:''}
${home.length?`<section><h2 style="--c:#e2e2de">Probably at home</h2><p class="dim small">Check you have enough. Tap one you need to buy.</p><div class="tags">${home.map(i=>`<button class="tag plain" data-act="mlneed" data-id="${esc(i.id)}">${esc(cap1(i.id))}</button>`).join('')}</div></section>`:''}</div></div>`}
function itemSheet(id){const it=shopItems().find(i=>i.id===id);if(!it)return;sheet(`${hd(shopName(it))}<p style="font-size:20px;font-weight:600">${esc(it.a)}</p><h2 style="margin:22px 0 6px">For</h2>${it.for.map(([k,t])=>`<p class="brt"><b>${esc(t)}</b><br><span class="dim">${dayWord(k)}</span></p>`).join('')}<div class="row" style="margin-top:24px"><button class="btn" data-act="mlgot" data-id="${esc(id)}">${it.ok?'Put back on the list':'Got it'}</button><button class="btn q" data-act="mlhome" data-id="${esc(id)}">We always have this</button></div>`)}

/* prep */
const CUT=/chop|slic|dic(e|ing)|minc|grat|shred|floret|wedge|cut|halv|peel|crumbl|zest/i;
const hash=s=>[...s].reduce((a,c)=>(a*31+c.charCodeAt(0))>>>0,7).toString(36);
function prepTasks(){const now=key(new Date()),out=[];planned(0,7).forEach(({k,r})=>{const n=daysApart(now,k),add=(d,t,why)=>{if(n-d<0)return;const on=key(day(n-d));out.push({id:'p-'+k+'-'+hash(r.id+t),on,k,r,t,why})};
(r.ahead||[]).forEach(a=>add(a.d,a.t));
if(!r.ahead)r.steps.forEach(s=>{const p=s.match(/[^.!?]+[.!?]?/g)||[s];p.forEach(x=>{if(/overnight|the (day|night) before|\b(8|10|12|24) hours/i.test(x)&&x.length<220)add(1,inF(x.trim()))})});
const meat=r.ing.find(i=>(MEAT.test(i)||FISH.test(i)||SHELL.test(i))&&!/stock|broth|sauce|bacon|ham\b/i.test(i));if(meat&&n>=2)add(1,`If the ${parseIng(meat).name.toLowerCase().replace(ADJ,'').replace(/\s+/g,' ').trim()} is frozen, move it to the fridge to thaw.`)});
return out.sort((a,b)=>a.on<b.on?-1:a.on>b.on?1:0)}
// Vegetables that keep once cut, gathered over the next three dinners.
function chopList(){const m=new Map;planned(0,7).slice(0,3).forEach(({k,r,x})=>r.ing.forEach(l=>{const o=parseIng(l);if(!CUT.test(o.note)||aisle(o.key)!==0||/avocado|lemon|lime|basil|apple|banana/.test(o.key))return;if(!m.has(o.key))m.set(o.key,[]);m.get(o.key).push({k,r,a:ingLine(l,x).a,note:o.note})}));return[...m].map(([id,v])=>({id,v,n:shopName({id,name:id,for:[1,2],sum:{'':2}}),ck:'c-'+hash(id+v.map(x=>x.k+x.r.id).join())})).sort((a,b)=>b.v.length-a.v.length)}
const ckd=id=>(S.mealck||[]).some(c=>c.id===id);
function prepV(){const ts=prepTasks(),ch=chopList(),days=[...new Set(ts.map(t=>t.on))],row=t=>`<div class="mlsi wide ${ckd(t.id)?'done':''}"><button class="chk" role="checkbox" aria-checked="${ckd(t.id)}" aria-label="${esc(t.t)}" data-act="mlck" data-id="${esc(t.id)}"></button><button class="t" data-act="mlopen" data-id="${esc(t.r.id)}"><b>${esc(t.t)}</b><small>${esc(t.r.t)}, ${dayWord(t.k)}</small></button></div>`,left=ts.filter(t=>!ckd(t.id));
return mlHead(left.length?`<button class="btn q" data-act="mlrem">${ic('reminders')}Add to Reminders</button>`:'')+`<div class="mlb mlpr"><div class="mlpa"><h2>Get ahead</h2>${days.map(d=>`<h3>${d===key(new Date())?'Today':dayWord(d)}</h3>${ts.filter(t=>t.on===d).map(row).join('')}`).join('')||'<p class="dim">Nothing to do ahead for the dinners you have planned.</p>'}</div>
<div class="mlpc"><h2>Chop once</h2>${ch.length?`<p>For the next three dinners. Keep each one covered in the fridge.</p>${ch.map(c=>`<div class="mlsi wide ${ckd(c.ck)?'done':''}"><button class="chk" role="checkbox" aria-checked="${ckd(c.ck)}" aria-label="${esc(c.n)}" data-act="mlck" data-id="${esc(c.ck)}"></button><div class="t"><b>${esc(c.n)}</b>${c.v.map(v=>`<small>${esc([v.a,v.note].filter(Boolean).join(', '))}. ${dayWord(v.k)}</small>`).join('')}</div></div>`).join('')}`:'<p>Plan a few dinners with recipes and the vegetables to cut show up here.</p>'}</div></div>`}

/* kitchen settings */
function kitSheet(){const p=mlSet(),y=$('#sheet').scrollTop;sheet(`${hd('Your kitchen')}<label>People at dinner</label><div class="row"><button class="ib" data-act="mlk" data-id="n|${Math.max(1,p.n-1)}" aria-label="Fewer people">${ic('minus')}</button><b style="font-size:30px;min-width:44px;text-align:center">${esc(p.n)}</b><button class="ib" data-act="mlk" data-id="n|${Math.min(12,p.n+1)}" aria-label="More people">${ic('plus')}</button></div>
<label>Leave out recipes with these</label><div class="tags">${Object.entries(DIET).map(([k,d])=>`<button class="tag plain" aria-pressed="${p.no.includes(k)}" data-act="mlk" data-id="no|${k}">${d[0]}</button>`).join('')}</div><p class="dim small" style="margin-top:10px">Checked by ingredient name only. For an allergy, always read the recipe and the label.</p>
<label for="mlk-at">Dinner time</label><select id="mlk-at">${Array.from({length:13},(_,i)=>960+i*30).map(m=>`<option value="${m}" ${m===p.at?'selected':''}>${clock(m)}</option>`).join('')}</select>
<label>Measurements</label><div class="seg">${[['us','Cups and pounds'],['metric','Metric']].map(([k,l])=>`<button class="btn ${p.units===k?'on':''}" data-act="mlk" data-id="units|${k}">${l}</button>`).join('')}</div>
<label>Always at home</label><div class="tags">${p.home.filter(h=>h!=='pepper').map(h=>`<button class="tag plain" data-act="mlk" data-id="home|${esc(h)}" aria-label="Remove ${esc(h)}">${esc(cap1(h))} ✕</button>`).join('')||'<span class="dim">Nothing yet</span>'}</div><p class="dim small" style="margin-top:10px">These stay off the shopping list. Add more by tapping an item there.</p>`);$('#sheet').scrollTop=y}
document.addEventListener('change',e=>{if(e.target.id==='mlk-at'){mlPut({at:+e.target.value});if(cur==='meals')render()}});

/* cooking view: one step at a time, with timers */
const CK={el:null,r:null,i:0,x:1,got:new Set};
function cookOpen(r){if(!r?.steps?.length)return;closeSheet();const d=dinners().find(d=>recOf(d)?.id===r.id&&d.id>=key(new Date())),n=(ML.open===r.id&&ML.n)||d?.n||mlSet().n;Object.assign(CK,{r,i:0,x:n/(r.serves||4),n,got:new Set});if(!CK.el){CK.el=document.createElement('div');CK.el.id='cook';CK.el.setAttribute('role','region');document.body.append(CK.el)}CK.back=document.activeElement;CK.live=true;CK.at=cur;CK.told=false;CK.el.setAttribute('aria-label','Cooking '+r.t);CK.el.hidden=false;cookFit();cookDraw();play(CK.el,[{opacity:0,translate:'0 24px'},{opacity:1,translate:'0 0'}]);$('.ckn',CK.el).focus({preventScroll:true})}
// Ingredients whose name turns up in the step are the ones to have at hand.
const inStep=(s,l)=>{const w=parseIng(l).key.split(' ').filter(x=>x.length>2);return w.length&&new RegExp('\\b'+w[w.length-1].replace(/[^\w-]/g,'').slice(0,Math.max(4,w[w.length-1].length-1)),'i').test(s)};
// It fills everything but the rail. Going to another area only hides it, and coming back finds the same step.
function cookFit(){if(!CK.el)return;const r=view.getBoundingClientRect(),low=innerHeight-r.bottom;CK.el.style.left=r.left>40?r.left+'px':0;CK.el.style.bottom=r.left<=40&&low>40?$('#rail').offsetHeight+'px':0}
addEventListener('resize',()=>requestAnimationFrame(cookFit));
{const r=render;render=function(){if(CK.live){if(Date.now()-CK.t>144e5)CK.live=false;const on=CK.live&&cur===CK.at,was=!CK.el.hidden;CK.el.hidden=!on;if(was&&!on&&CK.live&&!CK.told){CK.told=true;setTimeout(()=>CK.live&&cur!==CK.at&&toast(`${CK.r.t} waits at step ${CK.i+1}`,'Back to cooking',()=>go(CK.at)),350)}}r();if(cooking())cookFit()}}
function cookDraw(dir=0){CK.t=Date.now();const r=CK.r,n=r.steps.length,s=inF(r.steps[CK.i]),ts=[...new Set(secsIn(s).map(t=>t.s))].slice(0,3),last=CK.i===n-1;
CK.el.innerHTML=`<aside class="cki"><h2>${esc(r.t)}</h2><p>Serves ${esc(CK.n)}</p>${r.ing.map((l,i)=>{const o=ingLine(l,CK.x);return`<button role="checkbox" aria-checked="${CK.got.has(i)}" class="ckg ${inStep(s,l)?'now':''}" data-act="ckgot" data-id="${i}"><b>${esc(o.a)}</b><span>${esc(o.n)}</span></button>`}).join('')}</aside>
<div class="ckm"><header><b>Step ${CK.i+1} of ${n}</b><span class="ckts"></span><button class="ib" data-act="ckx" aria-label="Stop cooking">${ic('x')}</button></header><div class="ckb"><p class="cks ${s.length>220?'long':''}">${esc(s)}</p>${ts.length?`<div class="row">${ts.map(t=>`<button class="btn" data-act="cktm" data-id="${t}">${ic('timer')}Start ${tLen(t)}</button>`).join('')}</div>`:''}</div>
<footer><button class="btn q" data-act="ckgo" data-id="-1" ${CK.i?'':'disabled'}>${ic('left')}Back</button><div class="ckd">${r.steps.map((_,i)=>`<i class="${i<=CK.i?'on':''}"></i>`).join('')}</div><button class="btn ckn" data-act="${last?'ckdone':'ckgo'}" data-id="1">${last?'Finished':'Next'+ic('right')}</button></footer></div>`;
cookTick();$('.ckg.now',CK.el)?.scrollIntoView({block:'nearest'});if(dir)play($('.ckb',CK.el),[{opacity:0,translate:`${dir*36}px 0`},{opacity:1,translate:'0 0'}])}
const cooking=()=>CK.el&&!CK.el.hidden;
function cookTick(){if(!cooking())return;poke();const e=$('.ckts',CK.el);if(!e)return;const h=timers().map(t=>`<span class="${t.over?'over':''}">${ic('timer')}${t.over?'Done':tWord(tLeft(t))}</span>`).join('');if(e.innerHTML!==h)e.innerHTML=h}setInterval(cookTick,500);
function cookClose(){const e=CK.el;CK.live=false;const a=play(e,[{opacity:1},{opacity:0}],{duration:220,easing:'ease-out'});const f=()=>{e.hidden=true;CK.back?.focus?.({preventScroll:true})};a?a.onfinish=a.oncancel=f:f()}
document.addEventListener('keydown',e=>{if(!cooking()||!$('#sheet').hidden)return;if(e.key==='Escape')cookClose();else if(e.key==='ArrowRight')ACT.ckgo(1);else if(e.key==='ArrowLeft')ACT.ckgo(-1)});
{let p=null;addEventListener('pointerdown',e=>{p=cooking()&&e.pointerType!=='mouse'&&e.target.closest('.ckb')?{x:e.clientX,y:e.clientY}:null});addEventListener('pointerup',e=>{if(!p)return;const x=e.clientX-p.x,y=e.clientY-p.y;p=null;if(Math.abs(x)>70&&Math.abs(x)>Math.abs(y)*1.500)ACT.ckgo(x<0?1:-1)})}

/* ---------- actions ---------- */
Object.assign(ACT,{
mltab(id){mlGo({tab:id,open:null,for:null,n:null},1)},mloff(d){mlGo({off:Math.max(0,Math.min(3,ML.off+ +d))},1)},mlfill:mlFill,mlkit:kitSheet,
mlday(k){const r=recOf(dinAt(k));if(r)return mlGo({open:r.id,from:'week',for:null,n:dinAt(k).n||null},1);daySheet(k)},
mlfor(k){closeSheet();mlGo({tab:'find',open:null,for:k,q:'',cat:evening(k)?'Quick':'For you'},1)},mlnofor(){mlGo({for:null})},
mlclear(k){const old=JSON.stringify(dinners());S.dinners=dinners().filter(d=>d.id!==k);mlTidy();save();closeSheet();render();toast(`${dayWord(k)} is free again`,'Undo',()=>{S.dinners=JSON.parse(old);save();render()})},
mlset(v){const i=v.indexOf('|'),k=v.slice(0,i),r=rec(v.slice(i+1));if(!r)return;const old=JSON.stringify(dinners());mlKeep(r);setDinner(k,r.t,r.id,ML.open===r.id&&ML.n||undefined);closeSheet();mlGo({tab:'week',open:null,for:null,n:null,off:Math.max(0,Math.floor(daysApart(key(new Date()),k)/7))},1);toast(`${r.t} is on for ${dayWord(k).replace(/^T/,'t')}`,'Undo',()=>{S.dinners=JSON.parse(old);save();render()})},
mlopen(id){if(rec(id))mlGo({open:id,from:ML.tab,n:null},1)},mlback(){mlGo({open:null,n:null})},
mlcat(c){ML.q='';ML.cat=c;$('#mlq').value='';$$('.mlk .btn').forEach(b=>{const on=b.dataset.id===c;b.className='btn '+(on?'on':'q');b.setAttribute('aria-pressed',on)});webList();play($('#mlg'),[{opacity:0},{opacity:1}],{duration:260})},
async mlrand(x,b){const no=mlSet().no;b?.classList.add('busy');try{for(let i=0;i<5;i++){const r=await SRC.mealdb.random();if(r&&!r.tags.includes('Dessert')&&!mlClash(r).length){ML.cache[r.id]=r;return ACT.mlopen(r.id)}}throw 0}catch{const v=ML_BUILTIN.filter(r=>!mlClash(r).length&&r.id!==ML.last);const r=v[Math.random()*v.length|0];if(r){ML.last=r.id;ACT.mlopen(r.id)}else toast('No recipe fits your kitchen settings')}finally{b?.classList.remove('busy')}},
mllink:()=>linkSheet(),mlphone(){location.href='/share'},mlsend:sendSheet,mlsendk:sendDraw,mlfav(){const r=rec(ML.open),on=isFav(r.id);if(!on)mlKeep(r);else ML.cache[r.id]=r;S.mfav=on?S.mfav.filter(x=>x!==r.id):[...S.mfav||[],r.id];mlTidy();save();render();if(!on)play($('.mlv svg'),[{scale:.6},{scale:1.25,offset:.5},{scale:1}],{duration:380})},
mlplan(){const r=rec(ML.open);ML.for?ACT.mlset(ML.for+'|'+r.id):planSheet(r)},
mln(d){const r=rec(ML.open),c=+$('.mlih b').textContent.match(/\d+/)[0],n=Math.max(1,Math.min(24,c+ +d));ML.n=n;const v=dinners().filter(x=>x.t&&recOf(x)?.id===r.id&&x.id>=key(new Date()));if(v.length){v.forEach(x=>x.n=n);save()}render()},
mldel(){const r=rec(ML.open),o=[S.recipes,S.mfav,JSON.stringify(dinners())];S.recipes=kept().filter(x=>x!==r);S.mfav=(S.mfav||[]).filter(x=>x!==r.id);save();ACT.mlback();toast('Recipe deleted','Undo',()=>{[S.recipes,S.mfav]=o;save();render()})},
mldays(d){ML.days=+d;render()},mlgot(id){const it=shopItems().find(i=>i.id===id);if(!it)return;const v=(S.shopck||[]).filter(c=>c.id!==id&&c.d.some(t=>t.slice(0,10)>=key(new Date())));if(!it.ok)v.push({id,d:it.d});S.shopck=v;save();closeSheet();render();if(!it.ok)toast(`${shopName(it)} is in the cart`,'Undo',()=>ACT.mlgot(id))},
mlitem:itemSheet,mlhome(id){mlPut({home:[...mlSet().home.filter(x=>x!==id),id]});closeSheet();render();toast(`${cap1(id)} stays off the list from now on`,'Undo',()=>ACT.mlneed(id))},mlneed(id){mlPut({home:mlSet().home.filter(x=>x!==id)});render()},
mlck(id){S.mealck=ckd(id)?S.mealck.filter(c=>c.id!==id):[...(S.mealck||[]).slice(-60),{id}];save();render()},
mlrem(){const v=prepTasks().filter(t=>!ckd(t.id)&&!S.todos.some(r=>r.mp===t.id)).map(t=>({id:uid(),t:`${t.r.t}: ${t.t}`,l:S.lists.includes('Household')?'Household':S.lists[0],due:t.on,w:'all',done:0,mp:t.id}));if(!v.length)return toast('These are already in Reminders');S.todos.push(...v);save();toast(`${v.length} reminder${v.length>1?'s':''} added`,'Undo',()=>{S.todos=S.todos.filter(r=>!v.includes(r));save()})},
mlk(v){const[k,x]=[v.slice(0,v.indexOf('|')),v.slice(v.indexOf('|')+1)],p=mlSet();mlPut(k==='n'?{n:+x}:k==='units'?{units:x}:{[k]:p[k].includes(x)?p[k].filter(y=>y!==x):[...p[k],x]});kitSheet();if(cur==='meals')render()},
mlcook:id=>cookOpen(rec(id)),ckx:cookClose,ckgo(d){const i=CK.i+ +d;if(i<0||i>=CK.r.steps.length)return;CK.i=i;cookDraw(+d);$('.ckn',CK.el).focus({preventScroll:true})},ckgot(i,b){CK.got.has(+i)?CK.got.delete(+i):CK.got.add(+i);b.setAttribute('aria-checked',CK.got.has(+i))},cktm(s){addTimer(+s,CK.r.t.slice(0,24));cookTick()},
ckdone(){const d=dinners().find(d=>d.id===key(new Date())&&recOf(d)?.id===CK.r.id);if(d){d.done=1;save()}cookClose();if(cur==='meals'||cur==='home')render();toast('Enjoy your dinner')}});
document.addEventListener('submit',async e=>{const id=e.target.id,v=q=>$(q)?.value.trim();
if(id==='mldf'){const k=e.target.dataset.day,t=v('#mld-t');if(t){const r=[...ML_BUILTIN,...kept()].find(r=>r.t.toLowerCase()===t.toLowerCase());setDinner(k,t,r?.id||'')}else S.dinners=dinners().filter(d=>d.id!==k);save();closeSheet();render()}
if(id==='mlsf'){$('#mlq').blur();webList()}
if(id==='mlaf'){const t=v('#mla-t');if(!t)return;if(!S.lists.includes('Shopping'))S.lists.push('Shopping');S.todos.push({id:uid(),t,l:'Shopping',due:null,w:'all',done:0});save();render();$('#mla-t').focus()}
if(id==='mlof'){const r={id:'o-'+uid()+uid(),t:v('#mlo-t'),src:'',mins:+v('#mlo-m')||0,serves:+v('#mlo-n')||4,tags:[],ing:v('#mlo-i').split('\n').map(s=>s.trim()).filter(Boolean),steps:v('#mlo-s').split('\n').map(s=>s.trim()).filter(Boolean),own:1};S.recipes=[...kept(),r];save();closeSheet();mlGo({tab:'find',open:r.id},1)}
if(id==='mllf'){const say=t=>{const s=$('#mll-s');if(s)s.textContent=t};let u=v('#mll-u');if(u&&!/^https?:/i.test(u))u='https://'+u;u=u.replace(/^http:/i,'https:');try{if(!new URL(u).hostname.includes('.'))throw 0}catch{return say('That doesn’t look like a web address.')}
if(!window.HUB)return say('Links open once the app is on your tablet. This preview can’t read other websites, but you can type a recipe in below.');$('#mll-s').innerHTML=wt('Reading the page');
try{const a=await fetch('/api/recipe?url='+encodeURIComponent(u));if(a.status===404)return say('No recipe was found on that page. You can type it in below.');if(!a.ok)throw 0;const r=fromSchema(await a.json(),u);if(!r)return say('No recipe was found on that page. You can type it in below.');r.img=await shrink(r.img);S.recipes=[...kept(),r];save();if(!$('#mllf'))return toast(`${r.t} is saved`);closeSheet();mlGo({tab:'find',open:r.id},1)}catch{say('That page can’t be reached right now.')}}});
{let t;document.addEventListener('input',e=>{if(e.target.id!=='mlq')return;ML.q=e.target.value.trim();$$('.mlk .btn').forEach(b=>b.className='btn '+(!ML.q&&b.dataset.id===ML.cat?'on':'q'));clearTimeout(t);ML.seq++;ML.net=ML.q?'wait':'';mlGrid();t=setTimeout(webList,ML.q?550:0)})}

/* links shared from a phone */
// The hub has checked that each one holds a recipe. Every screen may read it, so the recipe's id comes from the link's.
// A shared recipe is a favorite. `at` says when it was sent, and the wall tablet opens the newest one that it has not opened yet.
{const wait={},FRESH=6e5;let busy=false,seen=Date.now()-FRESH;try{seen=Math.max(+localStorage.getItem('ml-opened')||0,seen)}catch{}const drop=id=>{S.mealin=(S.mealin||[]).filter(x=>x&&x.id!==id)};
const show=id=>{closeSheet();mlGo({tab:'find',open:id,for:null,n:null},1)};
// Typing, cooking, an open sheet or a layout being changed is left alone.
const free=()=>$('#sheet').hidden&&$('#viewer').hidden&&!H.edit&&!CK.live&&!/^(INPUT|TEXTAREA|SELECT)$/.test(document.activeElement?.tagName)&&!document.activeElement?.isContentEditable&&!(cur==='board'&&Date.now()-SVR.at<15000);
const arrive=()=>{const now=Date.now(),r=kept().filter(r=>r.at>seen&&r.at<now+6e4).sort((a,b)=>b.at-a.at)[0];if(!r)return;seen=r.at;try{localStorage.setItem('ml-opened',seen)}catch{}if(now-r.at>FRESH)return;
if(window.TabletScreen&&free()){if(svOn())svStop();poke();show(r.id);toast(`${r.t} is in your favorites`)}else toast(`${r.t} is in your favorites`,'Open',()=>show(r.id))};
const read=async()=>{const x=S.mealin.find(x=>x&&!(wait[x.id]?.at>Date.now()));if(!x)return;busy=true;const id='u-'+x.id,at=+x.at||0;
try{let r=kept().find(r=>r.id===id||r.url===x.u);if(!r){const a=await fetch('/api/recipe?url='+encodeURIComponent(x.u));r=a.ok?fromSchema(await a.json(),x.u):null;if(!r)throw 0;r.id=id;r.img=await shrink(r.img)}
const had=kept().find(k=>k.id===r.id);if(had){if(at>(had.at||0))had.at=at}else S.recipes=[...kept(),{...r,at}];
if(!isFav(r.id))S.mfav=[...S.mfav||[],r.id];drop(x.id);save();if(cur==='meals'&&ML.tab==='find'&&!ML.open)mlGrid()}
catch{const n=(wait[x.id]?.n||0)+1;wait[x.id]={n,at:Date.now()+Math.min(60,2**n)*3e4};if(n>7){drop(x.id);save();toast(`${x.t||'A shared recipe'} couldn’t be read. Share it again.`)}}
finally{busy=false}};
setInterval(()=>{if(!window.HUB||document.hidden)return;if(!HUB.offline&&!busy&&Array.isArray(S.mealin)&&S.mealin.length)read();arrive()},1500)}

/* home block and credits */
BODY.meals=el=>{const d=dinAt(key(new Date())),r=recOf(d);el.innerHTML=r?`<button class="h-photo mlhb" data-act="mlhome0" aria-label="Dinner tonight: ${esc(d.t)}">${rPic(r)}<span class="capt"><small>Dinner tonight</small>${esc(d.t)}</span></button>`:`<button class="h-note" style="background:#b9e3a5" data-act="mlhome0"><span>Dinner tonight</span><h2>${esc(d?.t||'Nothing planned')}</h2></button>`};
ACT.mlhome0=()=>{const r=recOf(dinAt(key(new Date())));Object.assign(ML,{tab:'week',off:0,open:r?.id||null,for:null,n:null});go('meals')};
{const about=PAGE.about;PAGE.about=()=>about()+'<p class="dim" style="margin-top:12px">Web recipes from <a href="https://www.themealdb.com/" target="_blank" rel="noopener">TheMealDB</a> and the <a href="https://en.wikibooks.org/wiki/Cookbook:Table_of_Contents" target="_blank" rel="noopener">Wikibooks Cookbook</a> (CC BY-SA 4.0). Built-in recipes and drawings were made for this app.</p>'}
