// StarEdit's brush chooses cosmetic variants with Math.random. Freeze that one CLI process.
let seed = 0x1d9bf;
Math.random = () => {
  seed = (Math.imul(seed, 1664525) + 1013904223) >>> 0;
  return seed / 4294967296;
};
