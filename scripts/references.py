"""Measure the stock 2-player pool plus selected maps with bridges and ridges."""
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
import json, os, subprocess, hashlib
root = Path(__file__).resolve().parents[1]
maps = Path(os.environ.get("SCMJS_STARCRAFT","/Applications/StarCraft")) / "Maps"
bw = maps / "BroodWar"
out = root / "build" / "references"
out.mkdir(exist_ok=True, parents=True)
def measure(path):
    def read(*args):
        return json.loads(subprocess.check_output([root / "scripts/scm","map", *args, "--json"],cwd=root))
    info=read("analyze", path)
    survey=read("run", "scripts/survey.mjs", path, "--command", "survey", "--dry-run")["result"]
    info["file"]=str(path.relative_to(maps))
    info["sha256"]=hashlib.sha256(path.read_bytes()).hexdigest()
    info["game"]=info.pop("copy")["label"]
    info.pop("ms",None)
    info["survey"]=survey
    (out / (path.stem + ".json")).write_text(json.dumps(info,indent=2))
    print(path.stem,info['tileset'],info['size']['width'],info['terrain']['walkable'],len(info['bases']),[s['main']['fields'] for s in info['starts']], [s['wayOut'] and s['wayOut']['width'] for s in info['starts']], [p['ratio'] for p in info['pairs']],survey['doodads'], len(survey['ramps']),len(survey['bridges']), flush=True)
if __name__ == '__main__':
    files = sorted([*maps.glob('(2)*.scm'), *bw.glob('(2)*.sc?'),
        maps/'(4)Bridge Too Near.scm', maps/'(4)Ruins of the Ancients.scm',
        bw/'(4)Ramparts.scm', bw/'(4)Jungle Siege.scm', bw/'(4)Heartwood.scm'])
    with ThreadPoolExecutor(3) as pool:
        list(pool.map(measure,files))
