// The Sunken Crown. Coordinates are tiles, except the editor's ISOM diamonds and unit pixels.
// Draft the west shore and reflect it. The two sides need opposite doodads at the joins.
const W = 256;
const seats = [[60,36.5], [19,111.5], [60,187.5]];
const reverse = x => W - x;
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
function fields(x,y) {
  const grain = (noise(x,y,9,13)-.5)*.34 + (noise(x,y,4,12)-.5)*.15;
  const oval = (a,b,rx,ry,slant=0) => sq((x-a)/rx)+sq((y-b-(x-a)*slant)/ry)<1+grain;
  const d = 128-x;
  // Oblique cuts have a fixed six-tile channel at each masonry bridge.
  const n = y-52-x/2, s = y-188+x/2;
  let water = (x<=68 && abs(n)<=2) || (x<=66 && abs(s)<=2)
    || oval(1,54,30,12,.5) || oval(3,194,30,14,-.5)
    || oval(65,84,12,7,.35) || oval(71,90,7,5,.25)
    || oval(71,153,9,5,-.35) || oval(70,153,6,6,-.15)
    || oval(4,5,28,30,-.3) || oval(18,19,10,19,.4)
    || oval(1,239,39,32,-.15) || oval(15,220,12,21,.23)
    || oval(68,254,36,14,.1) || oval(0,148,18,8,.15)
    || oval(8,78,10,8) || oval(90,0,14,16,.33);
  // Two islands. Leave the bridge footprints straight, widen both ends into lagoons.
  const north = y - x/2 + 12, south = y + x/2 - 268;
  if (x>=96) {
    water ||= y <= 9+noise(x,y,11,101)*5 || y >= 245-noise(x,y,9,13)*6 || (x>=104 && abs(north)<=2) || (x>=104 && abs(south)<=2) ||
      (x>=104 && x<110 && (north<0 || south>0)) || (x<114 && (y<19 || y>237) && x>102) || oval(102,7,10,19,-.3) || oval(103,250,11,17,.25) ||
      oval(112,6,9,15,.2) || oval(110,248,10,16) ||
      oval(127,60,10,8,-.25) || oval(127,196,10,9,.2);
  }
  // Strongholds share their southern ramp profile, but follow different shorelines.
  let main = false, buffer = false, landing = false;
  for (const [i,[a,b]] of seats.entries()) {
    const u=x-a, v=y-(b-.5);
    const inside = (u>6 && v>0) ? (v+u/2<=21 && u<=24)
      : (sq(u/24)+sq(v/19) < 1+grain || (v<0 && sq((u+4)/18)+sq((v+10)/12)<1+grain));
    main ||= (inside && u>=-26 && v>=-16) || (i===0&&oval(42,38,12,12,.22))
      || (i===1&&oval(11,99,15,19,-.4)) || (i===2&&oval(46,195,11,14,.35));
    buffer ||= (abs(u)<12 && abs(v)<10) || (abs(u-28)<12 && abs(v-20)<11);
    landing ||= u>=7 && u<30 && v>=5 && v<23;
  }
  const ridge = oval(69,118,6,10,-.42) || oval(72,111,8,4,-.4)
    || oval(71,130,5,4,.32) || oval(43,10,8,6)
    || oval(29,143,10,5,.3) || oval(31,50,7,5,.25)
    || oval(84,74,6,4,-.46) || oval(99,181,6,4,.55)
    || oval(106,88,5,4,-.2) || oval(110,84,6,4,-.4)
    || oval(108,166,6,4,.35) || oval(105,169,5,4,-.35)
    || oval(40,225,9,8,-.6) || oval(91,233,10,6,-.35)
    || oval(14,167,8,5,-.4);
  // A stepped, three-point sanctuary. The two long south-facing edges take real stairs.
  const crown = d<=22 && y<=140-d/2 &&
    (y>=120 || y>=107+d*1.1 || y>=113+abs(d-18)*1.25);
  const outpost = (d<=6 && (abs(y-29)+d/2<=3.5 || abs(y-226)+d/2<=3.5));
  const temple = crown || outpost;
  const ruins = (d<43 && y>89 && y<163 && (abs(y-125)+d/2 < 33 || abs(y-126)<6))
    || (x>115 && (abs(y-30)<10 || abs(y-230)<10))
    || (abs(x-48)/2+abs(y-88)<6) || (abs(x-49)/2+abs(y-157)<6);
  const grove = noise(x,y,15,7)*.56 + noise(x,y,6,8)*.29 + noise(x,y,30,9)*.15;
  const jungle = grove>.49 || temple || ruins;
  const rock = !buffer && !landing && !ruins && noise(x,y,10,6)>.77 && grove<.4;
  const mud = noise(x,y,9,0)>.69 && !jungle;
  const high = main || (ridge && !buffer && !landing);
  if (water && !buffer && !main) return [5];
  if (high) return grove>.49 && !landing ? [3,10] : [3];
  if (landing || buffer) return buffer && !landing && grove>.585 ? [8] : [];
  if (temple) return [8,16];
  if (d<34 && y>=132 && y<157) return [8];
  if (ruins) return [8,11];
  return jungle ? [8] : rock ? [15] : mud ? [4] : [];
}
export default api => api.commands.register({ id:"build", title:"The Sunken Crown", run: async (phase="final") => {
  const sc = api.document.scenario(), placed=[], sites=[], missing=[], relics=[], wildlife=[];
  if(sc.width!==W||sc.height!==W||sc.era!==4) throw Error("Expected an empty 256-square Jungle scenario");
  const strokes = new Map([4,8,15,11,3,10,16,5].map(k=>[k,[]]));
  for(const d of api.terrain.diamondsIn({x0:0,y0:0,x1:W,y1:W})){
    for(const k of fields(min(2*d.x,W-2*d.x),d.y)) strokes.get(k).push(d);
  }
  api.document.edit("The six shores",tx=>{
    tx.removeUnits(sc.units.map((_,i)=>i));
    for(const [id,dots] of strokes) for(const d of dots) tx.paintIsom(d,id);
    function pair(id, twin, cx, cy, radius, label){
      const def = api.palette.doodadInfo(id), {width:w,height:h}=def;
      let best, score=Infinity;
      for(let x=0;x<=128-w;x+=2)for(let y=max(0,floor(cy-radius-h/2));y<=cy+radius-h/2;y++){
        const cost=hypot(cx-x-w/2,cy-y-h/2);
        if(cost>radius||cost>=score)continue;
        if(!api.query.doodadPlacement(id,x,y)?.ok||!api.query.doodadPlacement(twin,W-x-w,y)?.ok)continue;
        best=[x,y];score=cost;
      }
      if(!best){missing.push([label,id,cx,cy]);return;}
      const [x,y]=best;
      for(const [which,X] of [[id,x],[twin,W-w-x]]) {
        if(tx.placeDoodad(which,X,y,11)<0)throw Error(label);
        placed.push({label,id:which,x:X+w/2,y:y+h/2,w,h});
      }
    }
    for(const [x,y] of seats)pair(13,12,x+16,y+14,6,"main");
    pair(268,269,47,76,6,"northwest");
    pair(269,268,53,162,7,"southwest");
    pair(268,269,113,45,6,"north");
    pair(269,268,113,212,6,"south");
    pair(223,222,115,137,8,"stairs");
    const put=(id,p,x,y,amount)=>{
      const u=tx.makeUnit(id,p,32*x,32*y);
      if(amount)u.resourceAmount=amount;
      if(!tx.canPlaceUnit(id,u.x,u.y)) missing.push(["resource",id,x,y]);
      tx.addUnits([u]);
    };
    for(let i=0;i<6;i++) {
      const [a,b]=seats[i<3?i:5-i], dir=i<3?1:-1;
      const X=x=>dir===1?x:reverse(x);
      put(214,i,X(a),b);
      for(const main of [true,false]){
        const x=main?a:a+28, y=main?b:b+20;
        sites.push({player:i+1,main,x:X(x),y});
        const line=main?[[-4,-5],[-6,-4],[-6,-3],[-6,-2],[-6,-1],[-6,0],[-6,1],[-6,2],[-6,3]]:
          [[4,-5],[6,-4],[6,-3],[6,-2],[6,-1],[6,0],[6,1]];
        line.forEach(([u,v],j)=>put(176+(j*2+1)%3,11,X(x+u),y+v,1500));
        put(188,11,X(x+(main?1:-1)),y-5.5,5000);
      }
    }
    if (phase==="final") {
      // Keep all scenery out of mining boxes, production space and approaches.
      // Favor small ground details, broken masonry, and groves at cliff edges.
      const blocked = new Uint8Array(W*W);
      const mark=(x,y,w,h,r)=>{
        for(let j=max(0,y-r);j<min(W,y+h+r);j++)
          blocked.fill(1,j*W+max(0,x-r),j*W+min(W,x+w+r));
      };
      for(const p of placed) mark(p.x-p.w/2,p.y-p.h/2,p.w,p.h,p.label==="main"?6:4);
      for(const p of sites) mark(p.x-10,p.y-8.5,20,17,p.main?3:2);
      const clear=(x,y,w,h)=>{
        for(let j=y;j<y+h;j++) for(let i=x;i<x+w;i++) if(blocked[j*W+i])return false;
        return true;
      };
      const decorate=(ids,target,seed,pick,r=1)=>{
        let count=0;
        for(let j=0;j<32000&&count<target;j++){
          const id=ids[floor(hash(j,1,seed)*ids.length)];
          const {width:w,height:h,required}=api.palette.doodadInfo(id);
          if (!required.some(Boolean)) throw Error("Unchecked scenery footprint #"+id);
          const x=2*floor(hash(j,2,seed)*((128-w)/2)), y=floor(hash(j,3,seed)*(W-h));
          const u=W-x-w;
          if(!pick(x+w/2,y+h/2)||!clear(x,y,w,h)||!clear(u,y,w,h))continue;
          if(!api.query.doodadPlacement(id,x,y)?.ok||!api.query.doodadPlacement(id,u,y)?.ok)continue;
          for(const px of [x,u]) {
            if(tx.placeDoodad(id,px,y,11)<0)throw Error("Decoration failed");
            mark(px,y,w,h,r);
          }
          count++;
        }
      };
      const shore=(x,y)=>x<28||y<17||y>235||abs(x-128)<25;
      const high=(x,y)=>x<81 || y<90 || y>162;
      const grove=(x,y)=> (x<42 || y<26 || y>228 || (y>60 && y<187 && x<80 && abs(y-125)>29))
          && noise(x,y,11,19)>.42;
      const all=()=>true;
      decorate([200,201,202,203,204,205,206,207,210,211],9,45,(x,y)=>y<46||y>212||x<70||y<104,2);
      decorate([160,161],7,906,shore,4);
      decorate([162,163],19,22,all,3);
      decorate([180,181,182,183,185,186,187],42,332,grove,1);
      decorate([248,249,250,251,253,254,255],33,713,high,1);
      decorate([127,128,129,131,132,133,134],20,81,grove,2);
      decorate([146,147,148,149,150,151],5,67,grove);
      decorate([95,96,97,98,99,100,101,102,103,104,107,112,113,114,116,117,118,119],112,18,all,2);
      decorate([32,33,34,35,36,37,38,39,40,41,42,45,49,50],27,84,high);
      decorate([208],5,504,(x,y)=>x>84,3);

      // The old road. These finds need specific stretches of intact paving.
      // Check real footprints here, without the spacing halos used for groves.
      function relic(label,id,x,y){
        const {width:w,height:h}=api.palette.doodadInfo(id);
        const left=x-w/2, top=y-h/2;
        const near=(p,margin)=>abs(p.x-x)<(p.w+w)/2+margin && abs(p.y-y)<(p.h+h)/2+margin;
        if(placed.some(p=>near(p,6)) ||
           sites.some(p=>near({...p,w:20,h:17},3)) ||
           !api.query.doodadPlacement(id,left,top)?.ok || tx.placeDoodad(id,left,top,11)<0)
          throw Error('Cannot place '+label);
        relics.push({label,id,x,y,w,h});
        mark(left,top,w,h,1);
      }
      relic('The sundial',209,127,98);
      relic('Western guardian',210,96,114.5);
      relic('Eastern guardian',211,160,114.5);
      relic('The sunken vault',207,116,107.5);
      relic('The empty plinth',206,140,107.5);
      relic('Collapsed hall',200,94,130);
      relic('The last arch',201,162,130);
      relic('The lost observatory',88,175,223);
      // Scattered remnants of two colonnades. Keep some space between
      // stones and let each bank weather independently.
      for(const east of [false,true]){
        let count=0;
        for(let j=0;j<100&&count<2;j++){
          const x=(east?155:89)+2*floor(hash(j,1,16)*7);
          const y=110.5+floor(hash(j,2,17)*6);
          const id=202+floor(hash(j,3,east?18:19)*3);
          if(!api.query.doodadPlacement(id,x-1,y-1.5)?.ok||
             sc.doodads.some(d=>hypot(d.x/32-x,d.y/32-y)<3.6))continue;
          relic((east?'East':'West')+' colonnade '+(++count),id,x,y);
        }
        if(count!==2)throw Error('Missing colonnade');
      }

      // Sample each habitat independently. Only the starting positions have
      // a fixed seed. Player 12's critters choose their own wander orders.
      const tile=(x,y)=>api.terrain.tileInfo(sc.tiles[y*W+x]);
      function inhabit(id,habitats){
        const flies=id===94;
        for(const [index,[cx,cy,r]] of habitats.entries()){
          const key=index+(flies?0:2);
          let found=false;
          for(let n=0;n<500&&!found;n++){
            const i=floor(cx+(2*hash(n,key,id)-1)*r), j=floor(cy+(2*hash(n,key,id+100)-1)*r);
            const x=i+.5,y=j+.5;
            if(hypot(x-cx,y-cy)>r||!clear(i,j,1,1)||
               sites.some(p=>hypot(p.x-x,p.y-y)<20)||
               placed.some(p=>hypot(p.x-x,p.y-y)<15)||
               wildlife.some(p=>hypot(p.x-x,p.y-y)<4)) continue;
            if(flies){
              if(tile(i,j).label!=='Water')continue;
            }else{
              if(tile(i,j).height!==0||!clear(i-1,j-1,3,3))continue;
              let room=true;
              for(let a=i-2;a<=i+2;a++)for(let b=j-2;b<=j+2;b++)
                if(tile(a,b).walkable!==16)room=false;
              if(!room)continue;
            }
            if(!tx.canPlaceUnit(id,x*32,y*32))continue;
            put(id,11,x,y);
            wildlife.push({label:flies?'Kakaru':'Bengalaas',id,x,y});
            found=true;
          }
          if(!found)throw Error('No safe habitat at '+cx+','+cy);
        }
      }
      inhabit(90,[[54,95,6],[203,94,7],
                  [120,97,8],[154,111,8],[100,130,8],[188,139,8],
                  [116,152,8],[132,178,7],[64,226,8],[185,227,10]]);
      inhabit(94,[[68,86,5],[188,85,6],[129,60,6],[69,152,5],[186,153,5],
                  [126,196,6]]);
    }
  });
  const isom=await api.terrain.checkIsom();
  return {phase,placed,sites,relics,wildlife,missing,isom,objects:sc.doodads.length};
}});
