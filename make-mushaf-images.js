// يولّد صور صفحات المصحف (٦٠٤ صفحة × ٣ درجات) من نفس عارض المصحف داخل index.html
// يكتب أيضًا لكل صفحة ملف JSON بإحداثيات الكلمات والآيات (نسبًا مئوية) ليعمل تحديد الآية وتظليل التلاوة فوق الصورة
// الاستعمال: node tools/make-mushaf-images.js <المخرجات> [--z=0|1|2] [--from=1] [--to=604] [--index=index.html] [--local]
//   z0 = الحجم الأصلي، z1 = تكبير، z2 = تكبير كبير.
//   بلا --local: يجلب توزيع الأسطر الأصلي (١٥ سطرًا) من الإنترنت كما يفعل التطبيق، ويفشل إن تعذّر (لئلا تُولَّد صور بتوزيع تقريبي).
//   --local: يسمح بالتوزيع التقريبي دون إنترنت (للتجربة فقط).
const {chromium}=require("playwright");
const fs=require("fs"),path=require("path"),cp=require("child_process"),url=require("url");
const arg=(k,d)=>{const a=process.argv.find(x=>x.startsWith("--"+k+"="));return a?a.split("=")[1]:d};
const out=process.argv[2];if(!out){console.error("usage: node make-mushaf-images.js <outdir> [--z=] [--from=] [--to=]");process.exit(1)}
const Z=(arg("z","0,1,2")).split(",").map(Number),FROM=+arg("from",1),TO=+arg("to",604),LOCAL=process.argv.includes("--local");
const INDEX=path.resolve(arg("index",[path.join(__dirname,"..","index.html"),path.join(__dirname,"index.html"),path.join(process.cwd(),"index.html")].find(f=>fs.existsSync(f))||"index.html"));
const Q=+arg("q",60);
let sharp=null;try{sharp=require("sharp")}catch(e){}
function toWebp(png,dest){
 if(sharp)return sharp(png).webp({quality:Q,alphaQuality:90,effort:6}).toFile(dest);
 const tmp=dest+".png";fs.writeFileSync(tmp,png);
 cp.execFileSync("python3",["-c","import sys;from PIL import Image;Image.open(sys.argv[1]).save(sys.argv[2],quality=int(sys.argv[3]),method=6)",tmp,dest,String(Q)]);fs.unlinkSync(tmp)}
(async()=>{
 const b=await chromium.launch();
 for(const z of Z){
  const dir=path.join(out,"z"+z);fs.mkdirSync(dir,{recursive:true});
  const ctx=await b.newContext({viewport:{width:430,height:z?6000:820},deviceScaleFactor:2,locale:"ar"});
  const p=await ctx.newPage();
  p.on("pageerror",e=>console.log("pageerror",e.message));
  if(LOCAL)await p.route(/^https?:\/\//,r=>r.abort());
  await p.goto(url.pathToFileURL(INDEX).href,{waitUntil:"load"});
  await p.waitForTimeout(2000);
  await p.addStyleTag({content:"body>*:not(#qv){display:none!important}html,body,#qv,#qpg{background:transparent!important}#qback,#qh,#qf,.qbar,#ascb,#qtoast{display:none!important}"});
  await p.evaluate(z=>{S.qimg=false;S.qz=z;S.qst="";S.qcol="white";S.theme="light";qopen(1)},z);
  for(let n=FROM;n<=TO;n++){
   let ok=false;
   for(let t=0;t<6&&!ok;t++){
    ok=await p.evaluate(async n=>{
     S.qz=+S.qz;qp(n);
     let v=null;for(let i=0;i<3&&!v;i++){v=await qlnLoad(n);if(!v)await new Promise(r=>setTimeout(r,1500))}
     const real=!!v||n<=2;
     QL={n,b:qbuild(n),k:1};const t=document.querySelector("#qtx");t._sg=null;t._sb=null;QL.sn=0;qlay();
     if(document.fonts)await document.fonts.ready;
     await new Promise(r=>setTimeout(r,60));
     return real},n);
    if(!ok&&!LOCAL){await p.waitForTimeout(2000*(t+1))}else break}
   if(!ok&&!LOCAL){console.error("تعذّر جلب توزيع الأسطر للصفحة "+n);process.exit(2)}
   const el=await p.$("#qtx");
   const rects=await p.evaluate(()=>{const t=document.querySelector("#qtx"),r=t.getBoundingClientRect(),o=[],f=x=>+x.toFixed(2);
    t.querySelectorAll(".v,.qbs").forEach(e=>{const b=e.getBoundingClientRect();if(!b.width||!b.height)return;
     const bs=e.classList.contains("qbs"),vn=e.classList.contains("vn");
     o.push([+e.dataset.s,bs?0:+e.dataset.a,bs?-2:vn?-1:+e.dataset.w,f((b.left-r.left)/r.width*100),f((b.top-r.top)/r.height*100),f(b.width/r.width*100),f(b.height/r.height*100)])});return o});
   fs.writeFileSync(path.join(dir,String(n).padStart(3,"0")+".json"),JSON.stringify(rects));
   const png=await el.screenshot({omitBackground:true});
   await toWebp(png,path.join(dir,String(n).padStart(3,"0")+".webp"));
   if(n%25==0||n==TO)console.log("z"+z+" page "+n)}
  await ctx.close()}
 await b.close()})().catch(e=>{console.error(e);process.exit(1)});
