// Run with the upstream repository root and an empty sample directory as arguments.
// Set DAN_ANY_TEST_SAMPLES to that directory for the Android format round-trip test.
import assert from 'node:assert/strict';
import { mkdtempSync, mkdirSync, cpSync, rmSync, symlinkSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { resolve, join } from 'node:path';
import { pathToFileURL } from 'node:url';
import { createRequire } from 'node:module';

const [upstream, samples] = process.argv.slice(2);
assert(upstream && samples, 'Expected: node node-tests/dan-any-core-smoke.mjs <upstream> <samples>');
const runtime = resolve('app/src/main/assets/nodejs-project');
const work = mkdtempSync(join(tmpdir(), 'dan-any-v3-'));
try {
  const core = join(work, 'core');
  cpSync(resolve(upstream, 'danmu_api'), core, { recursive: true });
  cpSync(resolve(upstream, 'package.json'), join(core, 'package.json'));
  symlinkSync(join(runtime, 'node_modules'), join(work, 'node_modules'));
  const { installExportHooks } = createRequire(import.meta.url)(join(runtime, 'app-ass-export.js'));
  installExportHooks(core);
  const { convertDanAny, danAnyFormatCatalog, setDanAnyBackendForTest } =
    await import(pathToFileURL(join(core, 'utils/dan-any.js')));
  const { parseLocalDanmu } = await import(pathToFileURL(join(core, 'utils/local-danmu-parser.js')));
  const message = '测试示例,a\b\t<&>🙂';
  const input = { count: 1, comments: [{ p: '1.05,1,4294967295,test', m: message }] };
  mkdirSync(samples, { recursive: true });
  const save = (name, data) => writeFileSync(join(samples, name), data, { flag: 'wx' });
  save('json', JSON.stringify(input));
  // Older cores expose 32 adapters. 3.6.8 adds jcy and dongmanguo.
  const formats = new Set(danAnyFormatCatalog.map(entry => entry.format));
  assert.equal(formats.size, danAnyFormatCatalog.length);
  assert.equal(formats.has('jcy.json'), formats.has('dongmanguo.json'));
  assert.equal(formats.size, formats.has('jcy.json') ? 34 : 32);
  for (const { format } of [...danAnyFormatCatalog, { format: 'xml' }, { format: 'ass' }]) {
    const out = await convertDanAny(input, format, { assResolution: '720p' });
    if (format === 'ass') assert.match(out.data, /PlayResX: 1280/);
    const bytes = Buffer.from(out.type === 'json' ? JSON.stringify(out.data) : out.data);
    assert.ok(bytes.length, format);
    if (out.type === 'xml') assert.ok(!bytes.includes(8), format);
    assert.equal(input.comments[0].m, message);
    save(format, bytes);
    if (out.type === 'binary' || format === 'generic.delimited') {
      const filename = 'test.' + (out.filename || 'generic.delimited.csv');
      for (const backend of ['js', 'wasm']) {
        setDanAnyBackendForTest(backend);
        const parsed = await parseLocalDanmu(bytes, filename);
        assert.equal(parsed.format, format);
        assert.equal(parsed.comments.length, 1);
        assert.equal(parsed.comments[0].m, format === 'generic.delimited' ? '测试示例,a  <&>🙂' : message);
      }
      setDanAnyBackendForTest('auto');
    }
  }
  console.log(formats.size + 3, 'core exports and binary/CSV JS/WASM imports OK');
} finally {
  rmSync(work, { recursive: true, force: true });
}
