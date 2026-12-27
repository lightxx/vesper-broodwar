// Pure analysis of the exported snapshots. Inlined in the local report and exercised by the Node tests.
function debrief(data) {
  const {center, samples: rows, last, result} = data;
  const direction = center ? ['NW','W','SW','SE','E','NE'] : ['N','NE','SE','S','SW','NW'];
  const compass={N:'north',NE:'northeast',E:'east',SE:'southeast',S:'south',SW:'southwest',W:'west',NW:'northwest'};
  const players = data.players.map((p,i) => ({...p, col:i+3, side:direction[p.id], home:p.team===1,
    race:['Zerg','Terran','Protoss'][p.race] || 'Unknown', name:p.id===center?'Vesper':direction[p.id]}));
  const us = players.filter(p => p.home), them = players.filter(p => !p.home);
  const byId = Object.fromEntries(players.map(p => [p.id,p]));
  const host = byId[center];
  const clock = f => {
    const s = Math.floor(f*42/1000);
    return Math.floor(s/60)+':'+String(s%60).padStart(2,'0');
  };
  const elapsed = (a,b) => Math.round((b-a)*0.042);
  const at = f => Math.max(0, Math.min(rows.length-1, f===last ? rows.length-1 : Math.floor(f/24)));
  const frame = i => rows[i][0];
  const distance = (a,b) => Math.hypot(a[0]-b[0],a[1]-b[1]);
  const score = (i,p) => rows[i][p.col];
  const near = (i,p,k) => rows[i][2][p.id*4+k];
  const end = rows.length-1;
  const firstExit = Math.min(...players.filter(p=>p.exit>=0).map(p=>p.exit), last+1);
  // A departure can destroy an entire army. Keep the samples, exclude the cleanup from coaching.
  const limit = at(Math.min(last,firstExit-1));
  const units = i => {
    const buf=atob(rows[i][1]), list=[];
    for (let k=0;k<buf.length;k+=3) {
      const flags=buf.charCodeAt(k+2);
      list.push({x:buf.charCodeAt(k), y:buf.charCodeAt(k+1), id:flags&7, kind:(flags>>3)&7, seen:!!(flags&64)});
    }
    return list;
  };
  // Frame, encoded units, exact proximity counts, then one vector per occupied seat.
  const WORKERS=0, BASES=1, LOST=6, DEAD=7, BUILDINGS=8, KILLS=9, RAZED=10;
  const delta = (a,b,p,k) => score(b,p)[k]-score(a,p)[k];
  const label = (n,word) => n+' '+word+(n===1?'':'s');
  const fight = u => u.kind===1 || u.kind===2;
  const events = [], choices=[];
  const event = (f,kind,text,point=null) => {
    const line={f,kind,text,point};
    events.push(line);
    return line;
  };
  const signals = data.signals.map(([f,kind,x,y,text]) => event(f,kind,text,x>=0 && y>=0?[x,y]:null));
  const moment = (f,point,title,topic,seen,replay,idea,links) => ({f,point,title,topic,seen,replay,idea,links});
  const consider = item => {
    if (!item || choices.length>=3 || choices.some(e=>Math.abs(e.f-item.f)<45*24)) return false;
    choices.push(item);
    return true;
  };
  const links = (...list) => list.filter(Boolean);
  const find = (start,stop,test) => {
    for(let i=start;i<=stop;i++) if(test(i)) return i;
    return -1;
  };
  const nearLabel = (i,p) => near(i,p,1)+' of '+label(near(i,p,0),'enemy fighter')+
    ' visible within 18 tiles of the '+p.side+' start.';
  const windows = [];
  for (const p of players) {
    const who = p.name+' · '+p.race;
    let peak=null, lastArrival=-Infinity;
    for(let i=1;i<=limit;i++) {
      const f=frame(i);
      if (p.defeat>=0 && f>p.defeat) break;
      if (score(i,p)[BASES]>=2 && score(i-1,p)[BASES]<2) {
        const depots=units(i).filter(u=>u.id===p.id && u.kind===4)
          .sort((a,b)=>distance([b.x,b.y],p.start)-distance([a.x,a.y],p.start));
        const loc=depots.length && [depots[0].x,depots[0].y];
        event(f,'economy',who+' reached two completed depots.',loc||null);
      }
      if(p!==host && near(i,p,2)>=2 && near(i-1,p,2)<2 && f-lastArrival>714) {
        event(f,'movement',label(near(i,p,2),'Vesper fighter')+' observed near the '+p.side+' start.',p.start);
        lastArrival=f;
      }
      if(p.defeat===f) event(f,'battle',who+' was defeated.',p.start);
      const a=i-30;
      if(a<0) continue;
      const lost=delta(a,i,p,LOST), dead=delta(a,i,p,DEAD), buildings=delta(a,i,p,BUILDINGS);
      const weight=lost+dead+2*buildings;
      if(weight>0 && (!peak || weight>peak.weight)) peak={a,b:i,p,lost,dead,buildings,weight};
    }
    if(peak) windows.push(peak);
    if(p.exit>=0 && p.exit<=last) event(p.exit,'exit',p.name+' left. Later losses can include cleanup.');
  }
  windows.sort((a,b)=>b.weight-a.weight);
  // Group global casualty ticks into short exchanges. The location is a contact reference,
  // never an attribution of a player's entire score delta to one patch of ground.
  function hotspot(i,buildingsOnly=false) {
    const list=units(i), attackers=list.filter(u=>fight(u)&&!byId[u.id].home&&u.seen);
    let best=null, high=0;
    for(const a of list) {
      if(!byId[a.id].home || !a.seen || (buildingsOnly ? a.kind<4 : !(fight(a)||a.kind>=4))) continue;
      let n=0;
      for(const u of attackers) if((u.x-a.x)**2+(u.y-a.y)**2<=12**2) n++;
      if(n>high) { high=n; best={i,x:a.x,y:a.y,n,id:a.id}; }
    }
    return best;
  }
  const impact=rows.map((r,i)=>{
    const changes=side => !i || i>limit ? 0 : side.reduce((v,p)=>v+delta(i-1,i,p,LOST)+delta(i-1,i,p,BUILDINGS),0);
    return [changes(us),changes(them)];
  });
  for(let i=1;i<=limit;) {
    if(!impact[i].some(Boolean)) { i++; continue; }
    let a=0,b=0,j=i;
    while(j<=limit && j<i+12) { a+=impact[j][0]; b+=impact[j][1]; j++; }
    const contact=hotspot(i) || hotspot(i-1);
    const marker=contact?' Marker shows contact '+(contact.i===i?'at this sample.':'one sample earlier.'):'';
    event(frame(i),'battle',clock(frame(i-1))+'–'+clock(frame(j-1))+' · Units and buildings lost across the map. '+
      'Home '+a+', away '+b+'.'+marker,contact?[contact.x,contact.y]:null);
    i=j;
  }
  // Prefer one real defensive incident per exposed flank. A smaller incursion
  // qualifies only with worker losses. One sighting alone never establishes a wave.
  const raids=[];
  for(const p of us.filter(p=>p!==host)) {
    for(let i=1;i<limit;i++) {
      if(p.defeat>=0 && frame(i)>=p.defeat) break;
      if(!near(i,p,1) || !near(i+1,p,1)) continue;
      const wave=near(i,p,1)>=3 && near(i+1,p,1)>=3;
      if(wave ? near(i-1,p,1)>=3 : near(i-1,p,1)>0) continue;
      const a=i, f=frame(a), b=Math.min(limit,a+30);
      const dead=delta(a,b,p,DEAD);
      if(!wave) {
        if(!dead) continue;
        // A scout can precede a growing force. Prefer the sustained wave when
        // it forms before the first loss during the same continuous contact.
        let grows=false;
        for(let j=i+1;j<=b && j<limit && near(j,p,1) && !delta(i,j,p,DEAD);j++) {
          if(near(j,p,1)>=3 && near(j+1,p,1)>=3) { grows=true; break; }
        }
        if(grows) continue;
      }
      const stop=Math.min(limit,a+60);
      const arrived=find(a,stop,j=>near(j,p,2)>=2);
      const fell=find(a+1,b,j=>score(j,p)[DEAD]>score(a,p)[DEAD]);
      const order=signals.find(e=>e.kind==='order' && e.point && distance(p.start,e.point)<=18.8 &&
        e.f>=f-240 && e.f<=(arrived<0?frame(stop):frame(arrived)) && e.text.includes('attack-move'));
      const present=arrived===a;
      const timing=present?'At least two of mine were already there.':
        arrived<0?'Two of mine were never spotted together there through '+clock(frame(stop))+'.':
        'The replay first shows two or more of my fighters there at '+clock(frame(arrived))+', '+elapsed(f,frame(arrived))+'s after this sighting.';
      const losses=dead ? p.name+' lost '+label(dead,'worker')+' map-wide by '+clock(frame(b))+
        ', the first at '+clock(frame(fell))+'.' : 'No worker losses for '+p.name+' through '+clock(frame(b))+'.';
      const seen='I could see '+label(near(a,p,1),'enemy fighter')+' near the '+p.side+' main.'+
        (order && order.f<=f?' I ordered a group toward it at '+clock(order.f)+'.':'');
      const hidden=near(a,p,0)-near(a,p,1);
      const detail=(hidden?(hidden===1?'One':hidden===2?'Two':hidden)+' more '+(hidden===1?'was':'were')+' out of sight. ':'')+
        (order && order.f>f?'I ordered a group toward the base at '+clock(order.f)+'. ':'')+timing+' '+losses;
      const idea=wave ? 'A guard already on the approach could buy time. Try moving spare defenders before the wave reaches the mineral line.' :
          'A small raid can slip past a group warning. Keep one defender by the workers and call for help on first contact.';
      const story=moment(f,p.start,wave?p.name+' under pressure':near(a,p,1)===1?'One fighter spotted at '+p.name:'A small raid at '+p.name,'Defense',
        seen,detail,idea,links(order&&[order.f,'Order'],fell>=0&&[frame(fell),'First worker loss'],
                               arrived>a&&[frame(arrived),'Backup'],[frame(b),'Afterward']));
      event(f,'battle',p.name+' contact · '+nearLabel(a,p),p.start);
      if(fell>=0) event(frame(fell),'economy',p.name+' registered a worker loss after contact. Location unconfirmed.');
      raids.push({story,priority:dead*4+Math.min(near(a,p,1),10),id:p.id});
      i=b;
    }
  }
  const used=new Set();
  for(const {story,id} of raids.sort((a,b)=>b.priority-a.priority)) {
    if(used.size>=2) break;
    if(!used.has(id) && consider(story)) used.add(id);
  }
  // An announcement proves intent. Measure co-presence separately, without
  // assuming the same units traveled or that an announced destination was reached.
  const launch=signals.find(e=>e.kind==='order' && e.text.includes('announced a push') && e.f<=frame(limit));
  if(launch) {
    const i=at(launch.f);
    const call=launch.text.match(/push toward (.+) with (\d+)[.]/);
    const seen=count=>count?'We could see '+label(count,'enemy fighter')+' across the map.':'We couldn’t see a single enemy fighter anywhere on the map.';
    const count=units(i).filter(u=>!byId[u.id].home&&fight(u));
    let arrival=null;
    for(const p of them) {
      if(!call || compass[p.side]!==call[1]) continue;
      const j=find(i,Math.min(limit,i+180),j=>frame(j)>=launch.f && near(j,p,2)>=2 && near(j,p,3)>=2);
      if(j>=0 && (!arrival || j<arrival.j)) arrival={j,p};
    }
    if(arrival) {
      const {j,p}=arrival;
      const announce=signals.findLast(e=>e.kind==='order' && e.text.includes('plans to push toward '+call[1]+'.') &&
        e.f<launch.f && launch.f-e.f<=1440);
      const wait=elapsed(launch.f,frame(j));
      const delay=wait?', '+(wait>=60?Math.floor(wait/60)+'m ':'')+wait%60+'s after the call':' at the time of the call';
      consider(moment(launch.f,null,'From call to contact','Coordination',
        'I called for '+label(Number(call[2]),'fighter')+' to push '+call[1]+'. '+seen(count.filter(u=>u.seen).length),
        'The opponents had '+label(count.length,'mobile fighter')+'. At '+clock(frame(j))+', '+near(j,p,2)+' of mine and '+near(j,p,3)+
          ' allied fighters were together near the '+p.side+' enemy start'+delay+'.',
        'Our route may have been exposed. Scout the far ramp before committing the next wave.',
        links(announce&&[announce.f,'Heads-up'],[launch.f,'Move-out'],[frame(j),'Together'])));
    }
  }
  const peak=windows.find(w=>w.p.home && w.weight>=4);
  if(peak) {
    const {a,b,p,lost,dead,buildings}=peak;
    let best=null;
    for(let i=a;i<=b;i++) {
      const found=hotspot(i,true);
      if(found && (!best || found.n>best.n)) best=found;
    }
    const i=best?best.i:a;
    const second=them.find(t=>near(i,t,2)>=2 && best && distance(t.start,[best.x,best.y])>40);
    const pressure=best ? 'I saw '+label(best.n,'enemy fighter')+' within 12 tiles of a building held by '+byId[best.id].name+'.' :
      'No cluster of visible attackers near a friendly structure in this window. Check mobile forces on the map.';
    const split=second?' Meanwhile '+near(i,second,2)+' of mine were near the '+second.side+' enemy start.':'';
    const traded=delta(a,b,p,KILLS), razed=delta(a,b,p,RAZED);
    const fact=p.name+' lost '+[label(lost,'unit')+(dead?' including '+label(dead,'worker'):''),buildings?label(buildings,'building'):''].filter(Boolean).join(' and ')+
      ' across the map from '+clock(frame(a))+' to '+clock(frame(b))+'.'+
      (traded || razed ? ' '+p.name+' scored '+label(traded,'kill')+' and destroyed '+label(razed,'building')+'.':'');
    const tip=dead>=3?'A shorter evacuation route could limit worker losses. Move workers toward a second base before defenders get overwhelmed.' :
      second?'A forward fight can stretch the home reserve. Leave a small screen on the threatened crossing before reinforcing the push.':
      'Staggered reinforcements can be costly. Regroup near a defended crossing and move out together.';
    consider(moment(frame(i),best?[best.x,best.y]:null,dead>=3?'The worker line breaks':second?'Two fronts at once':'The costliest exchange',
      'Home losses',pressure+split,fact,tip,[[frame(a),'Before'],[frame(i),'Contact'],[frame(b),'After']]));
  }
  for(const w of windows.filter(w=>!w.p.home && w.weight>=6)) {
    const {a,b,p,dead,lost,buildings}=w;
    const force=near(a,p,2)+near(a,p,3);
    const text=force || near(a,p,1)?
      'I saw '+label(near(a,p,1),'enemy fighter')+' near the '+p.side+' start. Our side had '+label(force,'fighter')+' there.':
      'I saw no fighters near the '+p.side+' start. The losses below may have occurred elsewhere.';
    const damage='From '+clock(frame(a))+' to '+clock(frame(b))+', the '+p.race+' player in the '+compass[p.side]+' lost '+label(lost,'unit')+
      ' ('+label(dead,'worker')+') and '+label(buildings,'building')+' map-wide. Workers went from '+
      score(a,p)[WORKERS]+' to '+score(b,p)[WORKERS]+'.';
    consider(moment(frame(a),force||near(a,p,1)?p.start:null,dead>=6?p.race+' loses '+label(dead,'worker')+' ('+p.side+')':p.side+' takes losses',
      'Enemy losses',text,damage,'The opponent may struggle to replace losses. Scout the remaining bases before sending more of the reserve.',
      [[frame(a),'Before'],[frame(b),'After']]));
  }
  for(const p of us) {
    const i=find(1,limit,j=>score(j,p)[BASES]>=2);
    if(i<0) continue;
    const e=events.find(e=>e.f===frame(i) && e.kind==='economy' && e.text.startsWith(p.name+' ·'));
    consider(moment(frame(i),e?.point||null,p.name+' finishes a second depot','Economy',
      p===host?label(score(i,p)[WORKERS],'worker')+' and '+score(i,p)[2]+' minerals in reserve.':'A second completed depot appeared for '+p.name+'.',
      'Across the map, '+label(them.filter(t=>score(i,t)[BASES]>=2).length,'opponent')+' also had two or more completed depots.',
      'A second location can be hard to hold. Check its approach with a scout before transferring workers.',
      [[frame(i),'Completion']]));
  }
  for(const item of choices) item.links=item.links.filter(([f],k,l)=>l.findIndex(([other])=>other===f)===k).sort((a,b)=>a[0]-b[0]);
  const moments=choices.sort((a,b)=>a.f-b.f);
  events.sort((a,b)=>a.f-b.f);
  return {players,host,us,them,byId,rows,impact,events,moments,at,frame,clock,units,score,near,end,limit,
    map:center?'The Sunken Crown':'The Glass Road',last,result};
}
