// The CLI preview only draws terrain and dots. Ask the editor for the actual
// visible objects in map coordinates, in painter's order, for the local guide.
export default api => api.commands.register({id:'scene', title:'Map details', run:async()=>{
  const sc=api.document.scenario(), gfx=api.graphics;
  const objects=[
    ...sc.sprites.map(s=>({kind:'sprite',id:s.spriteId,x:s.x,y:s.y,owner:s.owner})),
    ...sc.units.filter(u=>u.unitId!==214).map(u=>({kind:'unit',id:u.unitId,x:u.x,y:u.y,owner:u.owner,
      flying:api.palette.unitSize(u.unitId).flyer}))
  ].sort((a,b)=>Number(!!a.flying)-Number(!!b.flying)||a.y-b.y);
  await gfx.load();
  const types=[...new Map(objects.map(o=>[o.kind+o.id,o])).values()];
  for(let tries=0;!types.map(o=>gfx.requestSprite(o.kind,o.id)).every(Boolean);tries++){
    if(tries>150)throw Error('Missing local graphics');
    await new Promise(resolve=>setTimeout(resolve,20));
  }
  // scmJS paints each frame into a browser canvas. The CLI only needs its pixels.
  globalThis.ImageData=class {constructor(w,h){this.data=new Uint8ClampedArray(4*w*h)}};
  globalThis.document={createElement:()=>({getContext(){
    return {putImageData:im=>{this.pixels=im.data}};
  }})};
  const rows=[];
  for(const {kind,id,x,y,owner} of objects){
    const {image,width:w,height:h}=gfx.spriteImage(kind,id,{owner});
    const p=image.pixels;
    for(let j=0;j<h;j++){
      const left=x-Math.floor(w/2),top=y-Math.floor(h/2)+j;
      if(top<0||top>=32*sc.height)continue;
      let start=-1,colors='';
      for(let i=0;i<w;i++){
        const at=4*(j*w+i);
        if(p[at+3]&&left+i>=0&&left+i<32*sc.width){
          if(start===-1)start=left+i;
          colors+=String.fromCharCode(p[at],p[at+1],p[at+2]);
        } else if(start!==-1){
          rows.push([start,top,btoa(colors)]);start=-1;colors='';
        }
      }
      if(start!==-1)rows.push([start,top,btoa(colors)]);
    }
  }
  return {count:objects.length,rows};
}});
