// Usage: node scripts/refresh-dan-any-web.mjs <danmu_api checkout with esbuild installed>
// Browser entry points from huangxd-/danmu_api PR #634 (3e39b794, AGPL-3.0).
// Bundle against the APK's exact JS/WASM dependency pair, never the core's floating ranges.
import { createRequire } from 'node:module';
import { mkdir, copyFile, mkdtemp, rm, writeFile } from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import assert from 'node:assert/strict';

assert(process.argv[2], 'Pass the upstream checkout directory');
const checkout = path.resolve(process.argv[2]);
const esbuild = createRequire(path.join(checkout, 'package.json'))('esbuild');
const project = fileURLToPath(new URL('../app/src/main/assets/nodejs-project/', import.meta.url));
const src = path.join(checkout, 'danmu_api/ui/js/dan-any-web');
const entries = ['full-entry', 'lite-entry', 'bridge-entry', 'stats-client'];
const scratch = path.resolve(project, '../../../../../build');
await mkdir(scratch, { recursive: true });
const staging = await mkdtemp(path.join(scratch, 'dan-any-web-'));
try {
  for (const entry of entries) await copyFile(path.join(src, entry + '.js'), path.join(staging, entry + '.js'));
  const assets = [];
  for (const [entry, filename, format] of [
    ['full-entry', 'dan-any-full.js', 'esm'],
    ['lite-entry', 'dan-any-lite.js', 'esm'],
    ['bridge-entry', 'dan-any-stats-bridge.js', 'iife'],
  ]) {
    const result = await esbuild.build({
      entryPoints: [path.join(staging, entry + '.js')],
      nodePaths: [path.join(project, 'node_modules')],
      platform: 'browser', target: 'es2022', bundle: true, format,
      define: { 'globalThis.process': 'undefined' },
      minify: true, write: false, legalComments: 'none', metafile: true,
    });
    for (const input of Object.keys(result.metafile.inputs)) {
      const absolute = path.resolve(input);
      assert([staging, path.join(project, 'node_modules')].some(dir => absolute.startsWith(dir + path.sep)),
        'Unexpected browser dependency: ' + input);
    }
    assets.push([filename, result.outputFiles[0].contents]);
  }
  for (const [file, data] of assets) await writeFile(path.join(project, file), data);
} finally {
  await rm(staging, { force: true, recursive: true });
}
