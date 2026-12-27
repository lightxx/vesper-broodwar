// Read the actual editor records. Flat tiles can represent extra features on some maps.
export default api => api.commands.register({ id: "survey", title: "Survey terrain", run: async () => {
  const sc = api.document.scenario(), objects = {}, floors = {}, ramps = [], bridges = [];
  for (const x of sc.doodads) {
    const d = api.palette.doodadInfo(x.doodadId);
    const type = d?.ramp ? 'Ramp' : d?.category ?? 'Other';
    objects[type] = (objects[type] ?? 0) + 1;
    const pos = [x.doodadId, x.x/32, x.y/32];
    if (d?.ramp) ramps.push(pos);
    if (/bridge/i.test(type)) bridges.push(pos);
  }
  const lookup = new Map();
  for (const tile of sc.editorTiles ?? sc.tiles) {
    if (!lookup.has(tile)) lookup.set(tile,api.terrain.tileInfo(tile).label);
    const label = lookup.get(tile);
    floors[label] = (floors[label] ?? 0) + 1;
  }
  return {objects, floors, ramps, bridges, doodads:sc.doodads.length, seams:api.terrain.seams(), isom:await api.terrain.checkIsom()};
}});
