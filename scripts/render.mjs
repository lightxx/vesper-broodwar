// Render a local static map preview from the installed game. The pinned CLI
// writes an unfiltered RGB PNG with a single IDAT chunk. Keep its header intact.
import {execFileSync} from 'node:child_process';
import {readFileSync,writeFileSync} from 'node:fs';
import {crc32,deflateSync,inflateSync} from 'node:zlib';
const [map,terrain,output]=process.argv.slice(2);
const png=readFileSync(terrain), w=png.readUInt32BE(16), h=png.readUInt32BE(20);
const pitch=3*w+1, end=41+png.readUInt32BE(33);
if(png[25]!==2||png.toString('ascii',37,41)!=='IDAT'||end+16!==png.length)throw Error('Unexpected PNG format');
const raw=inflateSync(png.subarray(41,end));
if(raw.length!==pitch*h||Array.from({length:h},(_,j)=>raw[j*pitch]).some(Boolean))throw Error('Unexpected row format');
const {result}=JSON.parse(execFileSync('scripts/scm',['map','run','scripts/scene.mjs',map,'--command','scene','--dry-run','--json'],{maxBuffer:24*1024*1024}));
for(const [x,y,row] of result.rows){
  const rgb=Buffer.from(row,'base64');
  if(x<0||y<0||x*3+rgb.length>w*3||y>=h)throw Error('Object outside map');
  rgb.copy(raw,y*pitch+1+x*3);
}
const data=deflateSync(raw), checksum=Buffer.alloc(4);
png.writeUInt32BE(data.length,33);
checksum.writeUInt32BE(crc32(data,crc32('IDAT')));
writeFileSync(output,Buffer.concat([png.subarray(0,41),data,checksum,png.subarray(end+4)]));
console.log('Rendered',result.count,'objects on',output);
