// Run on the reopened file. Check original ground under every painted doodad,
// and all 26 hall positions against actual unit records and buildable terrain.
export default api => api.commands.register({id:"audit",title:"Audit Glass Road",run:async(payload)=>{
  const {sites,finds,crossings}=JSON.parse(payload);
  const sc=api.document.scenario(), {doodads}=api.tileset.raw();
  const errors=[], ramps=[], bridges=[], stairs=[], hallTests=[], relics=[], wildlife=[];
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

    if([230,231].includes(u.doodadId))ramps.push(index);
    if([83,84].includes(u.doodadId))bridges.push(index);
    if([190,191].includes(u.doodadId))stairs.push(index);
    if(finds.some(p=>p.id===u.doodadId&&u.x===32*p.x&&u.y===32*p.y))relics.push(index);
    if(def.overlay?.kind==='sprite' && !sc.sprites.some(s=>
       s.spriteId===def.overlay.id && s.x===u.x && s.y===u.y))errors.push([index,'missing sprite']);
  }
  for(const [i,p] of crossings.entries()){
    const d=sc.doodads[i];
    if(!d||p.id!==d.doodadId||d.x!==32*p.x||d.y!==32*p.y)errors.push(['crossing mismatch',i]);
  }
  for(const u of sc.units.filter(u=>[93,94].includes(u.unitId))){
    const x=u.x/32,y=u.y/32;
    wildlife.push([u.unitId,x,y]);
    const tile=api.terrain.tileInfo(sc.tiles[Math.floor(y)*sc.width+Math.floor(x)]);
    if(u.owner!==11 || (u.unitId===93 ? tile.walkable!==16 : tile.label!=='Tar'))
      errors.push(['habitat',x,y,tile.label]);
    if(crossings.some(d=>Math.hypot(d.x-x,d.y-y)<14)||sites.some(d=>Math.hypot(d.x-x,d.y-y)<17))
      errors.push(['animal at crossing or mine',x,y]);
  }
  for(const {kind,owner,x,y,fields:count,gas} of sites){
    if(kind==='Main'&&!sc.units.some(u=>u.unitId===214&&u.owner===owner-1&&u.x===32*x&&u.y===32*y))
      errors.push(['start mismatch',owner]);
    const checks=[106,131,154].map(id=>api.query.placement(id,32*x,32*y).problem);
    const fields=sc.units.filter(u=>u.unitId!==214&&Math.hypot(u.x/32-x,u.y/32-y)<12);
    const gaps=fields.map(u=>Math.max(Math.abs(u.x/32-x)-2-(u.unitId===188?2:1),
                                        Math.abs(u.y/32-y)-1.5-(u.unitId===188?1:.5)));
    const gap=Math.min(...gaps);
    if(checks.some(Boolean)||gap<3||fields.length!==count+gas||fields.filter(u=>u.unitId===188).length!==gas||
          fields.some(u=>u.owner!==11||u.resourceAmount!==(u.unitId===188?5000:1500)))
      errors.push(["invalid base",kind,x,y,gap,checks,fields.length]);
    hallTests.push({kind,x,y,gap,checks});
  }
  return {errors,ramps,bridges,stairs,hallTests,relics,wildlife,isom:await api.terrain.checkIsom()};
}});
