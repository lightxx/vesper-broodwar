"""Rebuild The Glass Road in build/desert. This never updates installed maps."""
import argparse, hashlib, json, os, subprocess, sys
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from access import access

root = Path(__file__).resolve().parents[2]
os.chdir(root)
out = Path('build/desert')
out.mkdir(exist_ok=True,parents=True)
target = out/'road.scx'
src = Path('scripts/desert')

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
    (out/file).write_text(json.dumps(content,indent=2,ensure_ascii=False)+'\n')

def read(file):
    return json.loads((out/file).read_text())

def render(digest):
    run('preview',target,'--scale','32','--no-units','--out',out/'terrain.png')
    subprocess.run(['node','scripts/render.mjs',target,out/'terrain.png',out/'full.png'],check=True)
    (out/'full.sha256').write_text(digest)

def walk(unit):
    result=json.loads(subprocess.check_output(['scripts/simulate','rush',target,'--unit',str(unit),'--json']))
    save(f'walk-{unit}.json',result)
    edges={(w['from'],w['to']) for w in result['walks'] if w['outcome']=='arrived'}
    check(len(edges)==30,[w for w in result['walks'] if w['outcome']!='arrived'])
    print(result['unit']['name'],len(edges),'arrivals',flush=True)
    return result

def groups():
    subprocess.run([sys.executable,src/'groups.py'],check=True)
    group=read('group-results.json')
    check(group['passed']==12 and sum(len(s['results']) for s in group['scenarios'])==64,'Group traversal')
    print('All 64 group crossings passed')
    return [dict(name=s['name'],frames=s['frame'],results=s['results']) for s in group['scenarios']]

def build(options):
    run('new',out/'blank.scx','--tileset','desert','--players','6','--size','256x256',
        '--name','The Glass Road','--force','--description',
        'Six desert holds. Two lost refineries. Take the high mines or fight over the twin gas exchanges along the Glass Road.')
    meta=run('run',src/'road.mjs',out/'blank.scx','--command','build','--arg','final','0',
             '--out',target,report=True)
    save('build.json',meta)
    design=meta['result']
    check(not design['missing'],design['missing'])
    run('check',target)
    info=run('info',target,report=True)
    check(info['usedSlots']==list(range(6)) and info['width']==info['height']==256 and
          info['tileset']=='Desert','Player slots, terrain or size')
    check(info['statistics']['resources']==dict(minerals=303000,gas=140000,fields=202,geysers=28),'Resources')
    check(info['statistics']['triggers']['count']==0,'Unexpected scenario triggers')
    audit=run('run',src/'inspect.mjs',target,'--command','audit','--arg',json.dumps(design),
              '--dry-run',report=True)
    save('checks.json',audit)
    a=audit['result']
    check(not a['errors'] and not a['isom']['mismatched'],a['errors'])
    check(len(a['ramps'])==18 and len(a['bridges'])==10 and len(a['stairs'])==4 and
          len(a['hallTests'])==26 and len(a['relics'])==16,'Missing crossings, landmarks or sites')
    check(a['wildlife']==[[p['id'],p['x'],p['y']] for p in design['fauna']] and
          [u[0] for u in a['wildlife']].count(93)==16 and [u[0] for u in a['wildlife']].count(94)==4,
          'Wildlife mismatch')
    layout=run('analyze',target,report=True)
    save('analysis.json',layout)
    check(len(layout['pairs'])==15 and all(p['ground'] for p in layout['pairs']),'Missing route')
    check(len(layout['bases'])==26 and len({s['natural']['base'] for s in layout['starts']})==6,'Expansion assignment')
    check(all(s['main']['fields']==10 and s['natural']['fields']==8 and s['wayOut']['width']==3.5
              for s in layout['starts']),'Main or expansion layout')
    check(not any(item['level']=='warn' for item in layout['verdicts']),layout['verdicts'])
    detours={}
    for name,indices in [('main-ramps',a['ramps'][:6]),('bridges',a['bridges'])]:
        tmp=out/f'without-{name}.scx'
        edits=json.dumps([dict(op='remove_doodads',indices=indices)])
        run('edit',target,'--edits','-','--out',tmp,data=edits)
        routes=run('analyze',tmp,report=True)
        save(f'without-{name}.json',routes)
        detours[name]=[pair['ground'] for pair in routes['pairs']]
        check(len(routes['pairs'])==15 and all((p['ground'] is None)==(name=='main-ramps') for p in routes['pairs']),
              f'Unexpected connectivity without {name}')
    mines=access(target,design)
    digest=hashlib.sha256(target.read_bytes()).hexdigest()
    print('Map SHA-256',digest,flush=True)
    run('preview',target,'--scale','4','--out',out/'map.png')
    if options.simulate:
        subprocess.run([sys.executable,src/'roam.py'],check=True)
        with ThreadPoolExecutor(4) as pool:
            team=pool.submit(groups)
            results=list(pool.map(walk,[7,66,5]))
            if options.full:
                render(digest)
            group=team.result()
        save('glass-road-checks.json',dict(
            map='(6)The Glass Road.scx',sha256=digest,scmjs='0.21.0',runner='1248410ad2a0',
            gameData=meta['game']['label'],layout=design,checks=a,removed=detours,expansionAccess=mines,
            terrain=layout['terrain'],verdicts=layout['verdicts'],starts=layout['starts'],pairs=layout['pairs'],
            roaming=read('roaming.json'),walkSeed=results[0]['seed'],
            walks={r['unit']['name']:r['walks'] for r in results},groups=group))
        (out/'walks.sha256').write_text(digest)
    elif options.full:
        render(digest)
    if all((out/f'{name}.sha256').exists() and (out/f'{name}.sha256').read_text()==digest
           for name in ('full','walks')) and (src/'atlas.html').exists():
        data=dict(design=design,digest=digest,walks=[read(f'walk-{i}.json')['walks'] for i in (7,66,5)])
        (out/'atlas.html').write_text((src/'atlas.html').read_text().replace('/*DATA*/',json.dumps(data)))
        print('Open build/desert/atlas.html')

if __name__=='__main__':
    args=argparse.ArgumentParser(description=__doc__)
    args.add_argument('--simulate',action='store_true',help='Test wildlife, 90 individual walks and 64 group crossings')
    args.add_argument('--full',action='store_true',help='Render all tiles and scenery at native resolution')
    build(args.parse_args())
