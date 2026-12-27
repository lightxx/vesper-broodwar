"""Rebuild the six-player map and test it. Only writes to build/."""
import argparse, hashlib, json, os, subprocess, sys
from pathlib import Path

root = Path(__file__).resolve().parents[1]
os.chdir(root)
out = Path('build')
out.mkdir(exist_ok=True)
target = out/'crown.scx'
args = argparse.ArgumentParser(description=__doc__)
args.add_argument('--simulate', action='store_true', help='Run wildlife, 90 individual walks and group tests')
args.add_argument('--full', action='store_true', help='Render the large map preview with scenery and units')
options = args.parse_args()

def check(test, why):
    if not test:
        raise RuntimeError(why)

def run(*items, data=None, report=False):
    cmd = ['scripts/scm','map',*items]
    if report:
        cmd.append('--json')
    r = subprocess.run(cmd, check=True, input=data, text=True, stdout=subprocess.PIPE if report else None)
    if report:
        return json.loads(r.stdout)

def save(file, content):
    (out/file).write_text(json.dumps(content,indent=2)+'\n')

def build():
    run('new','build/blank.scx','--tileset','jungle','--players','6','--size','256x256',
        '--name','The Sunken Crown','--force','--description',
        'Six jungle strongholds, six gas expansions and a drowned temple. Take the bridges or march through the old city.')
    meta = run('run','scripts/crown.mjs','build/blank.scx','--command','build','--arg','final',
               '--out',target,report=True)
    save('generated.json',meta)
    check(not meta['result']['missing'],meta['result']['missing'])
    run('check',target)
    info = run('info',target,report=True)
    check(info['usedSlots']==list(range(6)) and info['width']==info['height']==256,'Player slots or size')
    check(info['statistics']['resources']==dict(minerals=144000,gas=60000,fields=96,geysers=12),'Resources')
    check(info['statistics']['triggers']['count']==0,'Unexpected scenario triggers')
    audit = run('run','scripts/inspect.mjs',target,'--command','audit','--dry-run',report=True)
    save('checks.json',audit)
    a = audit['result']
    check(not a['errors'] and not a['isom']['mismatched'],a)
    check(len(a['ramps'])==6 and len(a['bridges'])==8 and len(a['stairs'])==2
          and len(a['hallTests'])==12,'Missing crossings or sites')
    design = meta['result']
    check(len(design['relics'])==12 and all([p['id'],p['x'],p['y']] in a['ruins']
          for p in design['relics']),'Missing ruins')
    check(a['wildlife']==[[p['id'],p['x'],p['y']] for p in design['wildlife']] and
          [u[0] for u in a['wildlife']].count(90)==10 and [u[0] for u in a['wildlife']].count(94)==6,
          'Wildlife mismatch')
    layout = run('analyze',target,report=True)
    save('paths.json',layout)
    check(len(layout['pairs'])==15 and all(p['ground'] for p in layout['pairs']),'Missing route')
    check(len(layout['bases'])==12 and len({s['natural']['base'] for s in layout['starts']})==6,'Expansion assignment')
    check(all(s['main']['fields']==9 and s['natural']['fields']==7 and s['wayOut']['width']==2.5
              for s in layout['starts']),'Main or expansion layout')
    check(not any(item['level']=='warn' for item in layout['verdicts']),layout['verdicts'])
    detours = {}
    for name in ('ramps','bridges'):
        tmp = out/f'without-{name}.scx'
        edits = json.dumps([dict(op='remove_doodads',indices=a[name])])
        run('edit',target,'--edits','-','--out',tmp,data=edits)
        routes = run('analyze',tmp,report=True)
        save(f'without-{name}.json',routes)
        detours['without'+name.title()] = [pair['ground'] for pair in routes['pairs']]
        check(len(routes['pairs'])==15 and all((p['ground'] is None)==(name=='ramps') for p in routes['pairs']),
              f'Unexpected connectivity without {name}')
    digest = hashlib.sha256(target.read_bytes()).hexdigest()
    print('Map SHA-256',digest,flush=True)
    run('preview',target,'--scale','4','--out','build/overview.png')
    if options.full:
        run('preview',target,'--scale','32','--no-units','--out','build/terrain.png')
        subprocess.run(['node','scripts/render.mjs',target,out/'terrain.png',out/'full.png'],check=True)
        (out/'full.sha256').write_text(digest)
    if options.simulate:
        subprocess.run([sys.executable,'scripts/wildlife.py'],check=True)
        trips = {}
        for unit in (7,66,5):
            readings = json.loads(subprocess.check_output(['scripts/simulate','rush',target,'--unit',str(unit),'--json']))
            save(f'walk-{unit}.json',readings)
            edges = {(w['from'],w['to']) for w in readings['walks'] if w['outcome']=='arrived'}
            check(len(edges)==30,readings['unit'])
            trips[readings['unit']['name']] = readings['walks']
            print(readings['unit']['name'],len(edges),'arrivals',flush=True)
        subprocess.run([sys.executable,'scripts/groups.py'],check=True)
        group = json.loads((out/'group-results.json').read_text())
        check(group['passed']==4 and sum(len(s['results']) for s in group['scenarios'])==32,group)
        print('All group crossings passed')
        save('crown-checks.json',dict(
            map='(6)The Sunken Crown.scx',sha256=digest,scmjs='0.21.0',runner='1248410ad2a0',
            gameData=meta['game']['label'],layout=design,checks=a,**detours,
            terrain=layout['terrain'],verdicts=layout['verdicts'],starts=layout['starts'],pairs=layout['pairs'],
            roaming=json.loads((out/'roaming.json').read_text()),walkSeed=readings['seed'],walks=trips,
            groups=[dict(name=s['name'],frames=s['frame'],results=s['results']) for s in group['scenarios']]))
        (out/'walks.sha256').write_text(digest)
    if all((out/f'{name}.sha256').exists() and (out/f'{name}.sha256').read_text()==digest
           for name in ('full','walks')) and Path('scripts/atlas.html').exists():
        data=dict(design=meta['result'], layout=layout, digest=digest,
                  walks=[json.loads((out/f'walk-{i}.json').read_text())['walks'] for i in (7,66,5)])
        html=Path('scripts/atlas.html').read_text().replace('/*DATA*/',json.dumps(data))
        (out/'atlas.html').write_text(html)
        print('Open build/atlas.html')

if __name__=='__main__':
    build()
