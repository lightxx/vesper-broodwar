"""Verify ground access to the non-starting mines on disposable copies."""
from pathlib import Path
import subprocess, json

def access(target,design):
    out=target.parent
    def run(*args):
        return json.loads(subprocess.check_output(['scripts/scm','map',*args,'--json']))
    units=run('units',target)['units']
    starts=sorted([u for u in units if u['id']==214],key=lambda u:u['player'])
    anchor=design['sites'][0]
    mines=[s for s in design['sites'] if s['kind']!='Main']
    # Keep P1 on its original plateau. Each other slot visits four new sites.
    readings=[]
    for i in range(0,len(mines),5):
        copy=out/f'mines-{i//5}.scx'
        sites=mines[i:i+5]
        edits=[dict(op='move_units',indices=[u['index']],x=s['x']*32,y=int(s['y']*32)) for u,s in zip(starts[1:],sites)]
        subprocess.run(['scripts/scm','map','edit',target,'--edits','-','--out',copy],text=True,
                       input=json.dumps(edits),check=True,stdout=subprocess.DEVNULL)
        layout=run('analyze',copy)
        if [(s['x']/32,s['y']/32) for s in layout['starts']]!=[(s['x'],s['y']) for s in [anchor,*sites]]:
            raise RuntimeError('Probe moved to the wrong mine')
        if len(layout['pairs'])!=15 or not all(p['ground'] for p in layout['pairs']):
            raise RuntimeError(f'No ground access in {copy}')
        for p in layout['pairs']:
            if p['a']==1:
                s=sites[p['b']-2]
                readings.append(dict(kind=s['kind'],x=s['x'],y=s['y'],groundFromP1=p['ground']))
    if len(readings)!=20:
        raise RuntimeError('Incomplete access test')
    print('All 20 expansion sites reachable by ground')
    return readings

if __name__=='__main__':
    out=Path('build/desert')
    access(out/'road.scx',json.loads((out/'build.json').read_text())['result'])
