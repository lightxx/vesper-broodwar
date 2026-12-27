"""Run small-group crossing tests on a copy with named probe locations."""
from pathlib import Path
import json, subprocess, sys
root=Path(__file__).resolve().parents[1]
out=root/'build'
src=Path(sys.argv[1]) if len(sys.argv)>1 else out/'crown.scx'
assert src.is_file()
data=json.loads((out/'generated.json').read_text())['result']
locations=[]
def add(name,x,y,r=5):
    x,y=round(x),round(y)
    locations.append(dict(op="add_location",name=name,tiles=dict(x0=x-r,y0=y-r,x1=x+r,y1=y+r)))
    return name
ramps=[]
crossings=[]
for i in range(6):
    main,other=data['sites'][2*i:2*i+2]
    sign=1 if i<3 else -1
    ramps.append((add(f'Shelf{i}',main['x']+sign*4,main['y']+2),add(f'Mine{i}',other['x']-sign*3,other['y']+2)))
for i,p in enumerate(data['placed']):
    x,y=p['x'],p['y']
    if p['id'] in (268,269):
        dx=9 if p['id']==268 else -9
        crossings.append((add(f'Bank{i}',x-dx,y+5,5),add(f'Landing{i}',x+dx,y-5,5)))
    if p['id'] in (222,223):
        dx=4 if p['id']==223 else -4
        crossings.append((add(f'Ground{i}',x-dx,y+5,5),add(f'Top{i}',x+dx,y-5,5)))
(out/'places.json').write_text(json.dumps(locations))
scenarios=[]
for title,pairs in [('main ramps',ramps),('bridges and stairs',crossings)]:
    for backwards in (False,True):
        setup,steps,expect=[],[],[]
        for i,(a,b) in enumerate(pairs):
            if backwards:a,b=b,a
            setup.append(dict(create=66,count=6,player=1,location=a))
            steps.append(dict(at=72+4*i,order='move',unit=66,location=a,to=b))
            expect.append({'units':66,'player':1,'location':b,'is':6})
        scenarios.append(dict(name=title+(' reverse' if backwards else ' forward'),frames=850,setup=setup,steps=steps,expect=expect))
(out/'groups.tests.json').write_text(json.dumps(scenarios,indent=2))
subprocess.run([root/'scripts/scm','map','edit',src,'--edits',out/'places.json','--out',out/'groups.scx'],check=True,stdout=subprocess.DEVNULL)
with (out/'group-results.json').open('w') as stream:
    subprocess.run([root/'scripts/simulate','test',out/'groups.scx','--json'],stdout=stream,check=True)
