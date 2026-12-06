// Reviewed compatibility changes from danmu_api 1.22.2 (scripts/patch-ass.js).
import { createHash } from 'node:crypto';
import { readFileSync, writeFileSync } from 'node:fs';

const entry = process.argv[2];
const sha256 = bytes => createHash('sha256').update(bytes).digest('hex');
let source = readFileSync(entry, 'utf8');
const patchedHash = 'f2a1c24a15c91ff9c411e9c64d6a8c053b9030114bcb97d2afcb9ca3a039d73a';
if (sha256(source) === patchedHash) process.exit(0);
if (sha256(source) !== '0e24c5794a94cdc10c274ad8538cf64cf72e68809f75cf41dd4a8dcb5c8aff2a') {
  throw new Error('Unexpected dan-any-ext-ass entry. Review compatibility with the current core.');
}
const replacements = [
  [
    ";var u=",
    ";import q from \"brotli/decompress.js\";var u="
  ],
  [
    "),q=u(`brotli/decompress.js`),J=",
    "),J="
  ],
  [
    "import c from\"@bokuweb/zstd-wasm\";",
    "import*as c from\"@bokuweb/zstd-wasm\";"
  ],
  [
    "e.mode===`Bottom`?n=b.BOTTOM:e.mode===`Top`&&(n=b.TOP)",
    "n=e.mode===`Bottom`?b.BOTTOM:e.mode===`Top`?b.TOP:b.SCROLL"
  ],
  [
    "fontSizeType:e.fontsize,",
    "fontSizeType:e.fontsize<=18?0:e.fontsize<=25?1:2,"
  ],
  [
    "return w(r.map(i).filter(e=>!!e))",
    "return r.map(i).filter(e=>!!e)"
  ],
  [
    "...e.map(e=>V(H(e,t),t))",
    "...e.map(e=>V(e,t))"
  ],
  [
    "let a=C(e),o=[K(n,r),te(n),U(a,n)]",
    "let o=[K(n,r),te(n),U(e,n)]"
  ],
  [
    "return t.color=_(g(t.color)),t.outlineColor=t.outlineColor&&_(g(t.outlineColor)),t.backColor=t.backColor&&_(g(t.backColor)),t};async function ae",
    "return t};async function ae"
  ],
  [
    "F=e=>{let t=(e,t)=>Math.floor(e/t),n=e=>e<10?`0${e}`:String(e),r=Math.floor(e),i=t(r,3600),a=t(r,60)%60,o=r%60,s=Math.floor((e-r)*100);return`${i}:${n(a)}:${n(o)}.${s}`}",
    "F=seconds=>{const ticks=Math.round(seconds*100),pad=value=>String(value).padStart(2,\"0\");return`${Math.floor(ticks/360000)}:${pad(Math.floor(ticks/6000)%60)}:${pad(Math.floor(ticks/100)%60)}.${pad(ticks%100)}`}"
  ],
  [
    ",await e.export(n),i,",
    ",i.includeRaw?await e.export(n):null,i,"
  ]
];
for (const [before, after] of replacements) {
  if (source.split(before).length !== 2) throw new Error('Unexpected ASS patch target');
  source = source.replace(before, () => after);
}
if (sha256(source) !== patchedHash) throw new Error('ASS patch checksum mismatch');
writeFileSync(entry, source);
