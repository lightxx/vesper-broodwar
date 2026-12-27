"""Read the installed classic melee pool, leaving the maps untouched."""
from pathlib import Path
from concurrent.futures import ThreadPoolExecutor
import os,json,subprocess,csv,hashlib
root=Path(__file__).resolve().parents[2]
os.chdir(root)
maps=Path(os.environ.get("SCMJS_STARCRAFT","/Applications/StarCraft"))/'Maps'
folder=Path('build/desert/refs')
folder.mkdir(exist_ok=True,parents=True)
def read(*a):
    return json.loads(subprocess.check_output(['scripts/scm','map',*a,'--json']))
def study(m):
    p=files[m['file']['name']]
    tag=folder/p.stem
    layout=read('analyze',p)
    s=read('run','scripts/survey.mjs',p,'--command','survey','--dry-run')['result']
    d=read('doodads',p)['doodads']
    animals=[u for u in read('units',p)['units'] if u.get('id') in [89,90,93,94,95,96]]
    (folder/(p.stem+'.json')).write_text(json.dumps(dict(survey=s,layout=layout,objects=d,animals=animals),indent=2))
    subprocess.run(['scripts/scm','map','preview',p,'--out',str(tag)+'.png','--scale','2'],check=True,capture_output=True)
    stats=m['statistics']['resources']
    row=[str(p.relative_to(maps)),m['width'],m['height'],m['tileset'],len(layout['starts']),stats['fields'],stats['geysers'],len(layout['bases']),len(animals),len(d),len(s['ramps']),len(s['bridges']),layout['terrain']['walkable'],sum(t['ground']!=None for t in layout['pairs']),len(layout['pairs']),hashlib.sha256(p.read_bytes()).hexdigest()]
    print(row[:-1],sorted(set(r[0] for r in s['ramps'])),flush=True)
    return row
files={p.name:p for p in [*maps.glob('(*.scm'),*(maps/'BroodWar').glob('(*.sc?')]}
library=read('info',*files.values())
targets=[m for m in library if m['width']==m['height']==256 or m['tileset']=='Desert' and m['file']['name'].startswith('(6)')]
with ThreadPoolExecutor(4) as pool, (folder/'study.csv').open('w') as stream:
    writer=csv.writer(stream)
    writer.writerow('path width height tileset players patches geysers resource_clusters critters doodads ramps bridges walkable_pct connected_pairs total_pairs sha256'.split())
    writer.writerows(pool.map(study,targets))
