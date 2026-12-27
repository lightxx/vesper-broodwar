"""Measure spontaneous movement on a copy, with no created units or orders."""
import json, subprocess
from pathlib import Path

root = Path(__file__).resolve().parents[1]
out = root/'build'
animals = json.loads((out/'generated.json').read_text())['result']['wildlife']
areas, expectations = [], []
for i,p in enumerate(animals):
    x,y = int(p['x']),int(p['y'])
    name = f'Spawn{i}'
    areas.append(dict(op='add_location',name=name,tiles=dict(x0=x,y0=y,x1=x+1,y1=y+1)))
    expectations.append(dict(units=p['id'],player=12,location=name))
subprocess.run([root/'scripts/scm','map','edit',out/'crown.scx','--edits','-','--out',out/'roam.scx'],
               input=json.dumps(areas),text=True,check=True,stdout=subprocess.DEVNULL)
# Re-run the same deterministic game to sample occupation at different frames.
totals = [{'units':90,'player':12,'is':10},{'units':94,'player':12,'is':6}]
tests = [dict(name=f'Roaming after {t} frames',seed=1,frames=t,
              expect=[{**a,'is':1 if t==1 else '>= 0'} for a in expectations]+totals)
         for t in (1,240,720,1440)]
(out/'roam.tests.json').write_text(json.dumps(tests,indent=2))
results = json.loads(subprocess.check_output([root/'scripts/simulate','test',out/'roam.scx','--json']))
samples = []
for s in results['scenarios']:
    values = [r['value'] for r in s['results']]
    samples.append(dict(frame=s['frame'],vacated=[i for i,n in enumerate(values[:-2]) if n==0],
                        bengalaas=values[-2],kakaru=values[-1]))
left = set().union(*(s['vacated'] for s in samples))
report = dict(seed=1,spawns=len(animals),observedDepartures=len(left),samples=samples)
(out/'roaming.json').write_text(json.dumps(report,indent=2)+'\n')
print(f"{len(left)}/{len(animals)} starting tiles vacated at least once",flush=True)
if len(left)!=len(animals) or results['passed']!=len(tests):
    raise RuntimeError(report)
