// Gera as animações (WebP), os quadros de referência e o README a partir de cenas.js.
// Uso: node gerar.js [NN,NN]   Requer playwright (Chromium) e Python com Pillow.
const {chromium}=require('playwright'),fs=require('fs'),os=require('os'),path=require('path'),{execFileSync}=require('child_process');
const CENAS=require('./cenas.js'),FORA=path.join(__dirname,'..'),FPS=20,sel=process.argv[2]?.split(',');
const fila=CENAS.filter(c=>!sel||sel.includes(c.n)),tmp=fs.mkdtempSync(path.join(os.tmpdir(),'movimento-'));
async function trabalhador(b){
  const abrir=async(w,k)=>{const p=await b.newPage({viewport:{width:w,height:740},deviceScaleFactor:k});await p.goto('file://'+path.join(__dirname,'index.html')+'#captura');await p.evaluate(()=>document.fonts.ready);return p};
  const p1=await abrir(360,1),p2=await abrir(1128,2);
  for(let c;c=fila.shift();){
    const d=path.join(tmp,`${c.n}-${c.id}`);fs.mkdirSync(d);
    await p1.evaluate(n=>{document.body.innerHTML='<div id="o"></div>';window.ir=montar(CENAS.find(c=>c.n==n),o)},c.n);
    for(let i=0,t=0;t<=c.dur;t=++i*1000/FPS){await p1.evaluate(t=>ir(t),t);await p1.screenshot({path:path.join(d,String(i).padStart(4,'0')+'.png')})}
    await p2.evaluate(n=>{const c=CENAS.find(c=>c.n==n);document.body.innerHTML='<div id="o" style="display:flex;gap:24px"></div>';[.1,.5,1].forEach(f=>{const e=document.createElement('div');o.append(e);montar(c,e)(c.dur*f)})},c.n);
    await p2.screenshot({path:path.join(tmp,`${c.n}-${c.id}.png`)});
  }
}
function leiame(){
  const nome=c=>`${c.n}-${c.id}`,grade=g=>{const l=CENAS.filter(c=>c.grupo==g),s=[];for(let i=0;i<l.length;i+=3){const t=l.slice(i,i+3);while(t.length<3)t.push(null);
    s.push('| '+t.map(c=>c?`**${c.n} ${c.titulo}**`:' ').join(' | ')+' |',...(i?[]:['|---|---|---|']),'| '+t.map(c=>c?`<img src="${nome(c)}.webp" width="240" alt="${c.titulo}">`:' ').join(' | ')+' |')}return s.join('\n')};
  const tab=g=>['| ID | Comportamento | Hoje no app | Onde | Fatia | Quadros |','|---|---|---|---|---|---|',...CENAS.filter(c=>c.grupo==g).map(c=>`| ${c.n} | **${c.titulo}.** ${c.spec} | ${c.hoje||(g=='Autopilot'?'Tela nova.':'Só falta o movimento.')} | ${c.onde.split(', ').map(x=>/\.kt$/.test(x)?'`'+x+'`':x).join(', ')} | ${c.fatia} | [ver](quadros/${nome(c)}.webp) |`)].join('\n');
  const base=fs.readFileSync(path.join(__dirname,'LEIAME.modelo.md'),'utf8');
  fs.writeFileSync(path.join(FORA,'README.md'),base.replace('{{TOTAL}}',CENAS.length).replace('{{GRADE_APP}}',grade('App atual')).replace('{{TABELA_APP}}',tab('App atual')).replace('{{GRADE_AUTOPILOT}}',grade('Autopilot')).replace('{{TABELA_AUTOPILOT}}',tab('Autopilot')));
}
(async()=>{leiame();if(sel?.[0]=='texto')return;const b=await chromium.launch();await Promise.all([1,2,3,4].map(()=>trabalhador(b)));await b.close();
execFileSync('python3',[path.join(__dirname,'montar.py'),tmp,FORA,String(FPS)],{stdio:'inherit'});fs.rmSync(tmp,{recursive:true})})();
