// The Glass Road. All positions are in build tiles until serialization.
const W=256;
const sq = n => n*n;
const {abs, floor, hypot, min, max} = Math;
function hash(x,y,k=0) {
  let n = Math.imul(x,377711) ^ Math.imul(y,988207) ^ Math.imul(k+43,319691);
  n = Math.imul(n ^ n >>> 16,0x45d9f3b);
  n = Math.imul(n ^ n >>> 16,0x45d9f3b);
  return ((n ^ n >>> 16) >>> 0) / 4294967296;
}
function noise(x,y,s,k) {
  const u = x/s, v = y/(s*.82), i = floor(u), j = floor(v);
  const a = u-i, b = v-j;
  return ((1-a)*hash(i,j,k)+a*hash(i+1,j,k))*(1-b) + ((1-a)*hash(i,j+1,k)+a*hash(i+1,j+1,k))*b;
}
const homes=[[118,27,1],[230,75,-1],[232,157,-1],[146,198,-1],[24,157,1],[26,75,1]];
const mesas=[[62,25],[194,25],[52,121],[204,121],[62,218],[194,218]];
const forts=[[128,103],[128,142]];
// The build grid uses an even horizontal pitch for diamond brushes. An odd
// intercept gives exactly two rows of tar diamonds and accepts an intact bridge.
const canals=[[32,33,-1,17,45],[26,102,1,7,39],[30,196,1,10,43],
              [102,80,-1,81,128],[102,168,1,81,128]];
const crossings=[],sites=[],finds=[],fauna=[],missing=[];
const site=(kind,x,y,side,fields,owner=null)=>sites.push({kind,x,y:y+.5,side,fields,owner,gas:kind==='Exchange'?2:1});
for(const [i,[x,y,d]] of homes.entries()){
  site('Main',x,y,-d,10,i+1);
  site('Foothill',x+28*d,y+22,d,8,i+1);
}
for(const [x,y] of mesas)site('Mesa',x,y,x<128?-1:1,7);
for(const [x,y] of [[16,16],[240,16],[14,124],[242,124],[17,223],[239,223]])site('Frontier',x,y,x<128?-1:1,6);
site('Exchange',88,126,-1,8);
site('Exchange',168,126,1,8);
function terrain(x,y){
  const u=min(x,W-x), rough=(noise(x,y,11,2)-.5)*.34+(noise(x,y,5,12)-.5)*.26;
  const oval=(a,b,w,h,m=0)=>sq((u-a)/w)+sq((y-b-(u-a)*m)/h)<1+rough;
  const dune=noise(x,y-x*.24,15,2)*.62+noise(x,y,7,8)*.24+noise(x,y,31,34)*.14;
  const sand=dune>.49;
  let landing=false;
  for(const [a,b,dir] of homes){
    const dx=(x-a)*dir,dy=y-b;
    // Keep an unbroken run of cliff on the side facing the natural.
    const slope=dx>=4&&dy>=1;
    const inside=slope?dx<=26&&dy+dx/2<=21:
      (sq(dx/23)+sq(dy/18)<1+rough||sq((dx+8)/16)+sq((dy+(b===198?1:6))/13)<1+rough);
    landing ||= dx>=4&&dx<=31&&dy>=4&&dy<=22;
    if(inside)return sand&&!(dx>3&&dy>2)?[3,10]:[3];
  }
  for(const [a,b] of mesas){
    const dx=abs(x-a),dy=y-b;
    if(dy>=0&&dx<=21&&dy<20)landing=true;
    const inside=dy>=0?dx<=18&&dy+dx/2<=15:sq(dx/17.5)+sq(dy/12.5)<1+rough*1.6+.15*Math.sin(.31*x+.1*y);
    if(inside)return dy<0&&sand?[3,10]:[3];
  }
  for(const [a,b] of forts){
    const dx=abs(x-a),dy=y-b;
    if(dx<25&&dy>=-17&&dy<=20){
      const back=b===103?max(-15+abs(x-a+6)*.5,-11-(x-a)*.5):
        min(-14+abs(x-a-8)*.5,-7+abs(x-a+16)*.5);
      if(dx<=19&&dy+dx/2<=12&&dy>=back)return [8,16];
      if(dy>=-8&&dy<=17)return [8];
    }
  }
  const mining=sites.some(p=>abs(x-p.x)<10&&abs(y-p.y)<9);
  if(mining||landing)return [];
  for(const [cx,cy,m,start,end] of canals){
    const d=abs(y-cy-m*(u-cx)/2);
    if(u>=start&&u<=end&&d<=1)return [5];
    if(abs(u-cx)<16&&abs(y-cy)<11)return [];
  }
  // Old tar beds, the two horns of the dry sea, and broken coves at its edge.
  const tar=oval(3,47,17,10,-.35)||oval(10,40,9,4,-.54)||oval(14,32,5,4)||oval(1,56,8,7)||oval(8,94,12,8,.35)||
    oval(1,151,12,13,-.45)||oval(2,106,5,7,.35)||oval(8,177,6,6)||oval(8,185,12,8,.5)||oval(3,204,9,10)||
    oval(83,89,6,6,-.5)||oval(128,65,11,6)||oval(126,65,8,7,.55)||oval(86,93,9,5,.3)||
    oval(127,177,10,5)||oval(120,177,8,4,.45)||oval(84,159,4,4,.32)||
    oval(38,1,8,7)||oval(84,0,15,9)||oval(57,250,27,9,-.22)||
    oval(10,255,37,8,-.25)||oval(96,255,14,10,.4)||oval(4,233,6,7,.42)||oval(46,45,7,4,.42)||oval(34,240,6,6)||oval(126,255,17,7);
  if(tar)return [5];
  // Three fossil beds down each margin. The two compounds frame a clear low road.
  const pit=oval(80,57,11,8,-.5)||oval(20,141,8,5,.2)||oval(84,198,7,5,-.2)||
    oval(32,233,6,5,.3)||oval(92,11,6,6)||oval(129,241,13,7)||oval(54,158,8,6,.2)||oval(20,46,8,6,.45);
  if(pit)return [8,9];
  if(oval(14,79,6,9)||
     oval(99,60,4,4)||oval(19,209,5,5)||oval(81,241,6,4,-.4)||
     oval(35,11,5,4))
    return sand?[3,10]:[3];
  if(oval(110,90,9,3,-.48)||oval(106,161,10,3,.4)||
    oval(66,70,6,8,-.25)||oval(37,111,5,5)||oval(32,247,11,4)||oval(86,25,4,7))return [8,11];
  const road=y-124-2*Math.sin(x/11);
  if(u>80&&abs(road)<6)return abs(road)<2.7?[4]:[8];
  const grit=noise(x,y,10,15);
  if(grit>.75&&dune<.44)return [15];
  if(sand)return [8];
  return noise(x,y,10,16)>.59?[4]:[];
}

export default api=>api.commands.register({id:'build',title:'The Glass Road',run:async(phase='final',variation='0')=>{
  const sc=api.document.scenario(),raw=api.tileset.raw().doodads.byId;
  if(sc.width!==W||sc.height!==W||sc.era!==5||sc.doodads.length)throw Error('Use an empty 256-square Desert map');
  const paint=new Map([4,8,11,9,15,3,10,16,5].map(k=>[k,[]]));
  for(const d of api.terrain.diamondsIn({x0:0,y0:0,x1:W,y1:W}))
    for(const k of terrain(d.x*2,d.y))paint.get(k).push(d);
  api.document.edit('The Glass Road',tx=>{
    tx.removeUnits(sc.units.map((_,i)=>i));
    for(const [k,dots] of paint)for(const d of dots)tx.paintIsom(d,k);
    function fit(kind,id,cx,cy,radius,dir,owner=null){
      const {width:w,height:h}=raw.get(id);
      let best,score=Infinity;
      for(let x=0;x<=W-w;x+=2)for(let y=max(0,floor(cy-radius-h/2));y<=min(W-h,cy+radius-h/2);y++){
        const d=hypot(cx-x-w/2,cy-y-h/2);
        if(d>radius||d>=score||!api.query.doodadPlacement(id,x,y)?.ok)continue;
        score=d;best=[x,y];
      }
      if(!best){missing.push([kind,id,cx,cy]);return;}
      const [x,y]=best;
      if(tx.placeDoodad(id,x,y,11)<0)throw Error(kind);
      crossings.push({kind,id,x:x+w/2,y:y+h/2,w,h,dir,owner});
    }
    for(const [i,[x,y,d]] of homes.entries())fit('Main ramp',d>0?230:231,x+15*d,y+14,6,d,i+1);
    for(const [x,y] of mesas)for(const d of [-1,1])fit('Mesa ramp',d>0?230:231,x+10*d,y+10,5,d);
    for(const [x,y] of forts)for(const d of [-1,1])fit('Compound',d>0?191:190,x+10*d,y+8,5,d);
    for(const [x,y,m] of canals)for(const d of [1,-1])fit('Bridge',d*m>0?83:84,d>0?x:W-x,y,4,d*m);
    const put=(id,p,x,y,amount=0)=>{
      const u=tx.makeUnit(id,p,32*x,32*y);
      if(amount)u.resourceAmount=amount;
      if(!tx.canPlaceUnit(id,u.x,u.y))missing.push(['unit',id,x,y]);
      tx.addUnits([u]);
    };
    for(const {kind,x,y,owner,side,fields,gas} of sites){
      if(kind==='Main')put(214,owner-1,x,y);
      const across=kind==="Foothill"&&(owner===1||owner===4);
      const offsets=across?[[-7,-4],[-5,-5],[-3,-5],[-1,-5],[1,-5],[3,-5],[5,-5],[7,-4]].map(([i,j])=>[i,owner===1?j:-j]):kind=== 'Exchange'?[[3,-5],[-3,-5],[1,-5],[-1,-5],[6,-4],[-6,-4],[6,-3],[-6,-3]]:
        [[6,-3],[6,-2],[6,-1],[6,0],[6,1],[6,2],[6,3],[6,-4],[6,4],[4,-5]];
      offsets.slice(0,fields).forEach(([dx,dy],i)=>put(176+(i+floor(x/2))%3,11,x+side*dx,y+dy,1500));
      if(gas===2)for(const dx of [-7,7])put(188,11,x+dx,y+.5,5000);
      else if(across)put(188,11,x+side*7,y+.5,5000);
      else put(188,11,x-side,y-5.5,5000);
    }
    if(phase==='final'){
      const blocked=new Uint8Array(W*W),seed=Number(variation)*101;
      function mark(x,y,w,h,r=0){
        for(let j=max(0,y-r);j<min(W,y+h+r);j++)
          blocked.fill(1,j*W+max(0,x-r),j*W+min(W,x+w+r));
      }
      function clear(x,y,w,h){
        for(let j=y;j<y+h;j++)for(let i=x;i<x+w;i++)if(blocked[j*W+i])return false;
        return true;
      }
      for(const p of crossings)mark(p.x-p.w/2,p.y-p.h/2,p.w,p.h,p.kind==='Main ramp'?6:4);
      for(const p of sites)mark(p.x-10,p.y-8.5,20,17,p.kind==='Main'?3:1);
      mark(98,121,60,8);
      // Preserve a turning area at the ends of the long diagonal spans.
      for(const {kind,x,y,dir} of crossings)if(kind==='Bridge')
        for(const d of [-1,1])mark(x+dir*d*11-6,y-d*5-6,12,12);
      mark(86,172,26,13);mark(144,172,26,13);
      // The large pieces choose their own nearest compatible footprint. A
      // second pass puts the remains of each settlement around its centerpiece.
      function near(id,cx,cy,r,gap=1){
        const {width:w,height:h,required}=raw.get(id);
        if(!required.some(Boolean))throw Error('Undefined scenery '+id);
        let best,score=r*r+.01;
        for(let x=max(2,2*floor((cx-w/2-r)/2));x<=min(W-w-1,cx-w/2+r);x+=2)
          for(let y=max(1,floor(cy-h/2-r));y<=min(W-h-1,cy-h/2+r);y++){
            const ds=sq(x+w/2-cx)+sq(y+h/2-cy);
            if(ds>=score||!clear(x,y,w,h)||!api.query.doodadPlacement(id,x,y)?.ok)continue;
            best=[x,y];score=ds;
          }
        if(!best)return;
        const [x,y]=best;
        if(tx.placeDoodad(id,x,y,11)<0)throw Error('Decoration failed');
        mark(x,y,w,h,gap);
        return {id,x:x+w/2,y:y+h/2};
      }
      const scenes=[
        ['Hull of the Meridian',39,72,100,17,'The convoy’s last freighter broke in two short of the western exchange. Follow the debris back into the dunes.',[38,37,35,31,26,17,2,6]],
        ['The Long Sleep',210,76,58,12,'The miners stopped digging here. The bones continue under the western rim of the basin.',[211,212,208,209,207,5,0]],
        ['North Relay',102,97,26,19,'The last radio dish still points down the pass. There was a whole company town on this ridge.',[95,92,97,99,100,106,88]],
        ['The Teeth',206,176,57,12,'Tracks end abruptly in this hollow. The sand around the opening is suspiciously smooth.',[207,208,212,209,6,2]],
        ['The Black Museum',173,126,64,8,'Tar trapped more than tankers. Look for the curved horns rising between the two northern bridges.',[175,174,171,172,177,171]],
        ['Sealed Customs House',196,124,97,7,'An unbroken hatch survives among the ruins. Its sister vault across the road was forced open.',[194,194,195,196,194]],
        ['South Vault',195,133,138,8,'Rusted beams show through the pavement. Who got here first, and where did they take the cargo?',[195,194,194,196,195]],
        ['The Tin Bazaar',95,181,105,19,'Once a market for drill parts and cool water. Only the stalls and a few empty tanks remain.',[96,94,97,98,93,89,85,101]],
        ['The Buried Dynamo',40,188,153,16,'A ring of steel in the lee of the ridge marks the old power station. The rest is deep under the sand.',[22,20,18,21,6,3,14]],
        ['Wrecker’s Yard',13,62,185,18,'The salvage crews dragged their prizes here, well away from the southern patrols.',[12,11,34,32,28,36,21,5]],
        ['Saltbone Strand',211,129,242,14,'The dry sea left a chain of ribs along its southern shore. Scantids shelter here at noon.',[210,212,208,207,209,0]],
        ['Last Light',7,218,233,19,'One workshop kept its antenna up long after the southern road disappeared.',[10,12,16,19,23,5,2]],
        ['The Sump',172,174,165,11,'A slow whirlpool marks the end of the drain. A few dark stones still break the surface.',[171,171,176,177,174]],
        ['Old Pump Six',97,49,49,17,'A leaking standpipe, a patched hut and a scattering of scrub mark a forgotten water stop.',[93,100,88,87,85,86,86]],
        ['Beacon Hill',67,234,58,18,'A hilltop receiver watched the northeastern span until the road went silent.',[55,60,62,64,49,48]],
        ['The Foundry',113,159,211,18,'Beyond the last turn, the ground is littered with broken machines from the refinery.',[112,106,104,101,109,88,85]]
      ];
      for(const [name,id,x,y,r,note] of scenes){
        const p=near(id,x,y,r);
        if(!p)missing.push([name,id,x,y]);else finds.push({...p,name,note});
      }
      for(const [i,p] of finds.entries()){
        const pieces=scenes.find(s=>s[0]===p.name)[6];
        for(const [j,id] of pieces.entries()){
          const a=2*Math.PI*hash(i,j,74),d=3+4*hash(i,j,62);
          near(id,p.x+d*Math.cos(a),p.y+d*.7*Math.sin(a),6,0);
        }
      }
      // A few accents on the shoulders, beyond the build and travel lanes.
      for(const [i,p] of crossings.entries())if(p.kind.includes('ramp')){
        near(i%3?88:86,p.x-p.dir*9,p.y+6,5);
        near(i%3?47:52,p.x+p.dir*10,p.y-7,5);
      }
      // Scatter in drifts and leave the broad central track bare.
      const oneIn=(n,k,j)=>floor(hash(j,k,seed+581)*n);
      function drift(ids,n,k,pick,margin=1){
        for(let j=0;j<11000&&n>0;j++){
          const x=oneIn(W,k,j),y=oneIn(W,k+1,j);
          if(!pick(x,y))continue;
          if(near(ids[oneIn(ids.length,k+2,j)],x,y,3,margin))n--;
        }
      }
      const edge=(x,y)=>x<22||x>234||y<16||y>234;
      const grove=(x,y)=>edge(x,y)||noise(x,y,10,57)>.56;
      const all=()=>true;
      drift([173,174,175],12,60,edge,2);
      drift([171,171,171,172,176,177],59,64,all,2);
      drift([207,208,209,210,211,212],25,68,all,1);
      drift([224,225,226,227,228],20,72,all,1);
      drift([194,194,195,196],10,76,(x,y)=>abs(x-128)<21,1);
      drift([53,54,55,56,57,58,59,61,62,63,64,65,66,67,131,133,135,137,142,146,153],28,80,grove,2);
      drift([14,15,16,17,18,20,24,25,26,26,29,30,31,33,34,36,98,100,101,103,105,108,110,111],46,84,grove);
      drift([47,48,49,50,51,52,124,125,126,127,128,129,130],74,88,grove);
      drift([0,1,1,2,3,4,5,6,85,85,86,87,88,89],166,92,grove);
      drift([0,1,2,3,85,86,87],47,96,all);
      // Random positions with fixed seeds. No orders or triggers in the map.
      const tile=(x,y)=>api.terrain.tileInfo(sc.tiles[x+y*W]);
      for(const [id,n,label] of [[93,16,'Scantid'],[94,4,'Kakaru']]){
        for(let i=0;i<n;i++){
          let best,score=Infinity;
          const cx=id===93?32+64*(i%4):64+128*(i%2),cy=id===93?32+64*floor(i/4):64+128*floor(i/2);
          for(let j=0;j<3500;j++){
            const x=5+oneIn(246,113+id+2*i,j),y=5+oneIn(246,114+id+2*i,j);
            const d=hypot(cx-x,cy-y)+hash(j,i,id)*20;
            if(d>=score||!clear(x-2,y-2,5,5)||crossings.some(p=>hypot(p.x-x-.5,p.y-y-.5)<14)||
              sites.some(p=>hypot(p.x-x-.5,p.y-y-.5)<17)||fauna.some(p=>hypot(p.x-x-.5,p.y-y-.5)<22))continue;
            if(id===94?tile(x,y).label!=='Tar':!['Dirt','Sand Dunes','Dried Mud'].includes(tile(x,y).label))continue;
            if(id===93){
              let ok=true;
              for(let a=x-2;a<=x+2;a++)for(let b=y-2;b<=y+2;b++)if(tile(a,b).walkable!==16)ok=false;
              if(!ok)continue;
            }
            score=d;best={id,x:x+.5,y:y+.5,label};
          }
          if(!best)missing.push([label,i]);else{fauna.push(best);put(id,11,best.x,best.y);}
        }
      }
    }
  });
  return {crossings,sites,finds,fauna,missing,doodads:sc.doodads.length,objects:sc.sprites.length};
}});
