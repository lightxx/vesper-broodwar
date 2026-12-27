// Run against the two generated Crown fixtures only. Never execute code from a report.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { runInThisContext, Script } from 'node:vm';
const source = name => readFileSync(new URL(name,import.meta.url),'utf8');
const model = source('debrief.mjs');
const analyze = runInThisContext(model+'\ndebrief;');
const template = source('debrief.html');
new Script(template.split('<!--MATCH-->')[1].split('<script>')[1].split('</script>')[0]);
function read(path) {
  const page=readFileSync(path,'utf8');
  assert.ok(page.includes(model) && !page.includes('<!--MATCH-->'));
  assert.ok(page.includes("connect-src 'none'") && !page.includes('<script src'));
  const d=JSON.parse(page.split('<script id="data" type="application/json">')[1].split('</script>')[0]);
  assert.equal(d.matched,false);
  assert.equal(d.capped,false);
  assert.equal(d.last,d.length);
  assert.equal(atob(d.terrain).length,256*256);
  assert.equal(d.players.length,6);
  for(const p of d.players) assert.deepEqual(Object.keys(p).sort(),['defeat','exit','id','race','start','team']);
  assert.ok(d.signals.every(s=>s[4].startsWith('Replay · ')));
  assert.equal(d.samples.length,Math.ceil(d.last/24)+1);
  for(const [i,row] of d.samples.entries()) {
    assert.equal(row[0],Math.min(d.last,i*24));
    assert.equal(atob(row[1]).length%3,0);
    assert.equal(row[2].length,24);
    assert.equal(row.length,9);
    assert.ok(row.slice(3).every(v=>v.length===11 && v.every(Number.isInteger)));
  }
  return d;
}
const complete=read(process.argv[2]), partial=read(process.argv[3]);
const m=analyze(complete), early=analyze(partial);
assert.equal(early.result,'Incomplete');
assert.equal(early.last,2400);
assert.deepEqual(early.moments,[]);
assert.equal(m.map,'The Sunken Crown');
assert.equal(m.result,'Defeat');
assert.equal(m.at(m.last),m.end);
assert.equal(m.frame(m.end),m.last);
assert.equal(m.moments.length,3);
const [raid,small]=m.moments;
const sw=m.players.find(p=>p.side==='SW');
const count=(f,k)=>m.near(m.at(f),sw,k);
const workers=f=>m.score(m.at(f),sw)[7];
assert.equal(raid.f,10656);
assert.equal(m.clock(raid.f),'7:27');
assert.deepEqual(raid.links.slice(0,3),[[10633,'Order'],[10896,'First worker loss'],[10920,'Backup']]);
assert.equal(m.frame(m.at(10633)),10632);
assert.equal(count(raid.f,0),5);
assert.equal(count(raid.f,1),3);
assert.equal(workers(10896)-workers(10872),1);
assert.ok(count(10896,2)<2 && count(10920,2)>=2);
assert.equal(m.near(m.at(small.f),m.players.find(p=>p.side==='NW'),1),1);
assert.ok(m.events.every((e,i)=>e.f<=m.last && (!i || e.f>=m.events[i-1].f)));
const noOrders=analyze({...complete,signals:[]});
assert.ok(noOrders.moments.every(t=>t.links.every(link=>link[1]!=='Order')));
assert.ok(noOrders.moments[0].links.some(link=>link[1]==='Backup'));
const quit=analyze({...complete,result:'Incomplete',players:complete.players.map((p,i)=>i?p:{...p,exit:10656})});
assert.ok(quit.moments.every(t=>t.f<10656 && t.links.every(([f])=>f<10656)));
assert.equal(quit.frame(quit.limit),10632);
assert.ok(quit.impact.slice(quit.limit+1).every(pair=>pair.every(n=>n===0)));
console.log('PASS offline debrief, sampled sight, order before loss before backup, early exit and partial recording');

// A small scouting party can grow into a wave even if no worker dies.
const slow=structuredClone(partial);
for(const [i,n] of [1,2,3,4,5].entries()) {
  const pos=slow.samples[i+3][2];
  pos[sw.id*4]=pos[sw.id*4+1]=n;
}
const contact=analyze(slow).moments[0];
assert.equal(contact.f,120);
assert.equal(contact.topic,'Defense');

// A group at an unrelated base or a sample before an announcement cannot prove co-presence.
const push=structuredClone(partial);
push.signals=[[304,'order',-1,-1,'Host · Vesper announced a push toward southeast with 8.']];
const se=m.players.find(p=>p.side==='SE'), ne=m.players.find(p=>p.side==='NE');
function together(i,seat) {
  const counts=push.samples[i][2];
  counts[seat.id*4+2]=counts[seat.id*4+3]=2;
}
together(12,se);
together(13,ne);
assert.equal(analyze(push).moments.length,0);
together(15,se);
const joint=analyze(push).moments[0];
assert.equal(joint.f,304);
assert.deepEqual(joint.links.at(-1),[360,'Together']);
console.log('PASS growing contact and co-presence at the announced start after the call');
