{
// Motor: cada cena declara o que se move; o relógio é único, para reproduzir e para capturar quadro a quadro.
const E={padrao:'cubic-bezier(.2,0,0,1)',entrada:'cubic-bezier(.05,.7,.1,1)',saida:'cubic-bezier(.3,0,.8,.15)',linear:'linear'};
function montar(c,box){
  const ph=document.createElement('div');ph.className='ph '+(c.tema||'');ph.innerHTML=c.html;box.replaceChildren(ph);
  const F=[],T=[],q=s=>typeof s=='string'?[...ph.querySelectorAll(s)]:[s];
  const z=()=>ph.getBoundingClientRect().width/360;
  const go=(s,kf,at,d,ease='padrao',fill='forwards',step=0)=>q(s).forEach((e,i)=>F.push([e,kf,{delay:at+i*step,duration:d,easing:E[ease]||ease,fill}]));
  const m={
    to:(s,kf,at,d=300,ease)=>go(s,kf,at,d,ease),
    entra:(s,at,{y=14,x=0,d=300,step=40}={})=>go(s,[{opacity:0,transform:`translate(${x}px,${y}px)`},{opacity:1,transform:'none'}],at,d,'entrada','both',step),
    sai:(s,at,d=150)=>go(s,{opacity:0},at,d,'saida'),
    surge:(s,at,d=250)=>go(s,[{opacity:0},{opacity:1}],at,d,'padrao','both'),
    cresce:(s,at,d=600,ate=1)=>go(s,[{transform:'scaleX(0)'},{transform:`scaleX(${ate})`}],at,d,'padrao','both'),
    mola:(s,at)=>go(s,[{transform:'scale(1)'},{transform:'scale(1.35)',offset:.4},{transform:'scale(1)'}],at,380,'padrao'),
    gira:(s,at,ate)=>go(s,[{transform:'rotate(0)'},{transform:`rotate(${(ate-at)*.36}deg)`}],at,ate-at,'linear'),
    troca:(s,k,at,d=200)=>q(s).forEach(e=>{go(e.children[k-1],{opacity:0},at,d*.5);go(e.children[k],{opacity:1},at+d*.4,d*.6)}),
    recolhe:(s,at,d=300)=>q(s).forEach(e=>{const h=e.offsetHeight;go(e,[{height:h+'px',opacity:1,marginBottom:'12px'},{height:0,opacity:0,marginBottom:0,paddingTop:0,paddingBottom:0,borderWidth:0}],at,d)}),
    abre:(s,at,d=300)=>q(s).forEach(e=>{const h=e.offsetHeight,g=getComputedStyle(e);go(e,[{height:0,opacity:0,paddingTop:0,paddingBottom:0,marginBottom:0},{height:h+'px',opacity:1,paddingTop:g.paddingTop,paddingBottom:g.paddingBottom,marginBottom:g.marginBottom}],at,d,'padrao','both')}),
    folha:(at,fim)=>{go('.dim',{opacity:1},at,250);go('.sheet',[{transform:'translateY(100%)'},{transform:'none'}],at,350,'entrada','both');if(fim){go('.dim',{opacity:0},fim,200);go('.sheet',{transform:'translateY(100%)'},fim,220,'saida')}},
    dialogo:(at,fim)=>{go('.dim',{opacity:1},at,200);go('.dlg',[{opacity:0,transform:'scale(.92)'},{opacity:1,transform:'none'}],at,250,'entrada','both');if(fim){go('.dim',{opacity:0},fim,150);go('.dlg',{opacity:0},fim,150)}},
    aviso:(at,fim)=>{go('.snack',[{opacity:0,transform:'translateY(20px)'},{opacity:1,transform:'none'}],at,250,'entrada','both');if(fim)go('.snack',{opacity:0},fim,150)},
    toque:(s,at,seg=0)=>{const t=document.createElement('div');t.className='tap';ph.append(t);T.push([t,q(s)[0],at]);const d=420+seg;go(t,[{opacity:0,transform:'scale(1.5)'},{opacity:1,transform:'scale(1)',offset:120/d},{opacity:1,transform:'scale(1)',offset:1-160/d},{opacity:0,transform:'scale(1.3)'}],at-120,d,'linear');return t},
    alt:s=>q(s)[0].offsetHeight
  };
  c.anim(m);
  // Criar na ordem de início: quando duas animações tocam a mesma propriedade, vale a que começa depois.
  const L=F.sort((a,b)=>a[2].delay-b[2].delay).map(([e,kf,o])=>{const a=e.animate(kf,o);a.pause();return a});
  const ir=t=>L.forEach(a=>{a.currentTime=t});
  T.forEach(([t,e,at])=>{ir(at);const a=ph.getBoundingClientRect(),b=e.getBoundingClientRect(),k=z();t.style.left=(b.left-a.left+b.width/2)/k+'px';t.style.top=(b.top-a.top+b.height/2)/k+'px'});
  ir(0);return ir;
}
window.montar=montar;
if(!location.hash.startsWith('#captura')){
  const g=document.getElementById('g'),off=matchMedia('(prefers-reduced-motion:reduce)').matches;let anda=!off,F='',V=[];
  const pinta=()=>{V=CENAS.filter(c=>!F||c.grupo==F).map(c=>{const f=document.createElement('figure');f.innerHTML=`<div class="box"></div><figcaption><small>${c.n} · ${c.fatia}</small><b>${c.titulo}</b>${c.spec}${c.hoje?`<br><small>Hoje: ${c.hoje}</small>`:''}</figcaption>`;g.append(f);const v={c,f,t:off?c.dur:0,vis:false};v.ir=montar(c,f.firstChild);v.ir(v.t);io.observe(f);return v})};
  const io=new IntersectionObserver(es=>es.forEach(e=>{const v=V.find(v=>v.f==e.target);if(v)v.vis=e.isIntersecting}));
  let u=0;const passo=n=>{const d=Math.min(50,n-u);u=n;if(anda)V.forEach(v=>{if(v.vis){v.t=(v.t+d)%(v.c.dur+1200);v.ir(Math.min(v.t,v.c.dur))}});requestAnimationFrame(passo)};
  const P=document.getElementById('pausa'),rot=()=>P.textContent=anda?'Pausar':'Reproduzir';P.onclick=()=>{anda=!anda;rot()};
  document.querySelectorAll('[data-f]').forEach(b=>b.onclick=()=>{F=b.dataset.f;document.querySelectorAll('[data-f]').forEach(x=>x.classList.toggle('on',x==b));io.disconnect();g.replaceChildren();pinta()});
  (document.fonts?.ready||Promise.resolve()).then(()=>{pinta();rot();requestAnimationFrame(passo)});
}
}
