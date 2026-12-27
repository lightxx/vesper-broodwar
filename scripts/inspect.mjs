// Run on the reopened file. Check original ground under every painted doodad,
// and all 12 hall positions against actual unit records and buildable terrain.
export default api => api.commands.register({id:"audit",title:"Audit Crown",run:async()=>{
  const sc=api.document.scenario(), {doodads}=api.tileset.raw();
  const errors=[], ramps=[], bridges=[], stairs=[], hallTests=[], ruins=[], wildlife=[];
  for(const [index,u] of sc.doodads.entries()){
    const def=doodads.byId.get(u.doodadId);
    const x=u.x/32-def.width/2, y=u.y/32-def.height/2;
    if(!def.required.some(Boolean))errors.push([index,"no ground requirement"]);
    for(const [i,tile] of def.tiles.entries()){
      if(!tile)continue;
      const at=(y+Math.floor(i/def.width))*sc.width+x+i%def.width;
      const group=sc.editorTiles[at]>>4;
      if(def.required[i]&&def.required[i]!==group)errors.push([index,"wrong ground",at]);
      if(tile!==sc.tiles[at])errors.push([index,"tile mismatch",at]);
    }
    if([12,13].includes(u.doodadId))ramps.push(index);
    if([268,269].includes(u.doodadId))bridges.push(index);
    if([222,223].includes(u.doodadId))stairs.push(index);
    if(u.doodadId===88||def.category==='Ruins')ruins.push([u.doodadId,u.x/32,u.y/32]);
    if(def.overlay?.kind==='sprite' && !sc.sprites.some(s=>
       s.spriteId===def.overlay.id && s.x===u.x && s.y===u.y))errors.push([index,'missing sprite']);
  }
  const crossings=[...ramps,...bridges,...stairs].map(i=>sc.doodads[i]);
  for(const u of sc.units.filter(u=>[90,94].includes(u.unitId))){
    const x=u.x/32,y=u.y/32;
    wildlife.push([u.unitId,x,y]);
    const tile=api.terrain.tileInfo(sc.tiles[Math.floor(y)*sc.width+Math.floor(x)]);
    if(u.owner!==11 || (u.unitId===90 ? tile.walkable!==16 : tile.label!=='Water'))
      errors.push(['habitat',x,y]);
    if(crossings.some(d=>Math.hypot(d.x/32-x,d.y/32-y)<15))
      errors.push(['animal at crossing',x,y]);
  }
  for(const start of sc.units.filter(u=>u.unitId===214)){
    const hx=start.x/32,hy=start.y/32;
    for(const main of [true,false]){
      const x=main?hx:hx+(hx<128?28:-28), y=main?hy:hy+20;
      if(wildlife.some(([,a,b])=>Math.hypot(a-x,b-y)<20))errors.push(['animal at base',x,y]);
      const checks=[106,131,154].map(id=>api.query.placement(id,32*x,32*y).problem);
      const fields=sc.units.filter(u=>u.unitId!==214&&Math.hypot(u.x/32-x,u.y/32-y)<12);
      const gaps=fields.map(u=>Math.max(Math.abs(u.x/32-x)-2-(u.unitId===188?2:1),
                                           Math.abs(u.y/32-y)-1.5-(u.unitId===188?1:.5)));
      const gap=Math.min(...gaps);
      if(checks.some(Boolean)||gap<3||fields.length!==(main?10:8)||
          fields.some(u=>u.owner!==11||u.resourceAmount!==(u.unitId===188?5000:1500)))
        errors.push(["invalid base",start.owner+1,main,gap,checks]);
      hallTests.push({player:start.owner+1,main,x,y,gap,checks});
    }
  }
  return {errors,ramps,bridges,stairs,hallTests,ruins,wildlife,isom:await api.terrain.checkIsom()};
}});
