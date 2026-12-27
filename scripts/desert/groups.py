"""Run small-group crossing tests on a copy with named probe locations."""
from pathlib import Path
import json, subprocess, sys
root=Path(__file__).resolve().parents[2]
out=root/'build/desert'
src=Path(sys.argv[1]) if len(sys.argv)>1 else out/'road.scx'
assert src.is_file()
data=json.loads((out/'build.json').read_text())['result']
locations=[]
def add(name,x,y,r=5):
    x,y=round(x),round(y)
    locations.append(dict(op="add_location",name=name,tiles=dict(x0=x-r,y0=y-r,x1=x+r,y1=y+r)))
    return name

tests={}
for i,p in enumerate(data['crossings']):
    x,y,d=p['x'],p['y'],p['dir']
    title=p['kind']
    if title=='Main ramp':
        main,other=data['sites'][2*i:2*i+2]
        a=(main['x']+d*4,main['y']+2,5)
        b=(other['x']-d*3,other['y']+1,5)
    elif title=='Bridge':
        a=(x-d*10,y+5,4)
        b=(x+d*10,y-5,4)
    else:
        title+=' west' if d<0 else ' east'
        a=(x-d*5,y-5,4)
        b=(x+d*6,y+5,4)
    tests.setdefault(title,[]).append((add(f'Entry{i}',*a),add(f'Exit{i}',*b)))
(out/'places.json').write_text(json.dumps(locations))
scenarios=[]
for title,pairs in tests.items():
    for backwards in (False,True):
        setup,steps,expect=[],[],[]
        for i,(a,b) in enumerate(pairs):
            if backwards:a,b=b,a
            setup.append(dict(create=66,count=4,player=1,location=a))
            steps.append(dict(at=72+4*i,order='move',unit=66,location=a,to=b))
            expect.append({'units':66,'player':1,'location':b,'is':4})
        scenarios.append(dict(name=title+(' reverse' if backwards else ' forward'),frames=850,setup=setup,steps=steps,expect=expect))
(out/'groups.tests.json').write_text(json.dumps(scenarios,indent=2))
subprocess.run([root/'scripts/scm','map','edit',src,'--edits',out/'places.json','--out',out/'groups.scx'],check=True,stdout=subprocess.DEVNULL)
with (out/'group-results.json').open('w') as stream:
    subprocess.run([root/'scripts/simulate','test',out/'groups.scx','--json'],stdout=stream,check=True)
