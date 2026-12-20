import assert from 'node:assert/strict';
import { createRequire } from 'node:module';
import { pathToFileURL } from 'node:url';
import { readFileSync, existsSync, readdirSync } from 'node:fs';
import { resolve } from 'node:path';

const projectRoot = resolve('app/src/main/assets/nodejs-project');
const nodeModulesRoot = resolve(projectRoot, 'node_modules');
const lock = JSON.parse(readFileSync(resolve(projectRoot, 'package-lock.json'), 'utf8'));
const packageRoots = new Set();
const excludedPackageRoots = new Set([
  '@electric-sql/pglite',
  '@electric-sql/pglite-tools',
  'drizzle-orm',
  // Node >= 16.5 内置 node:stream/web；该包仅作为 fetch-blob 在
  // 无原生 ReadableStream 环境的兜底，内嵌 Node 24 永不触达。
  'web-streams-polyfill',
]);

for (const lockPath of Object.keys(lock.packages ?? {})) {
  if (!lockPath.startsWith('node_modules/')) continue;
  const relative = lockPath.slice('node_modules/'.length);
  const parts = relative.split('/');
  if (parts[0].startsWith('@')) {
    if (parts.length >= 2) packageRoots.add(`${parts[0]}/${parts[1]}`);
  } else if (parts[0]) {
    packageRoots.add(parts[0]);
  }
}

assert(packageRoots.has('@dan-uni/dan-any'));
assert(packageRoots.has('opencc-js'));
assert(packageRoots.size > 2, '必须验证完整传递依赖闭包，而不是只有两个直接包');

const missing = [...packageRoots]
  .filter((name) => !excludedPackageRoots.has(name))
  .sort()
  .filter((name) => !existsSync(resolve(projectRoot, 'node_modules', name, 'package.json')));
assert.deepEqual(missing, [], `基础运行时缺少锁文件包：${missing.join(', ')}`);

const unexpected = [...excludedPackageRoots]
  .sort()
  .filter((name) => existsSync(resolve(projectRoot, 'node_modules', name, 'package.json')));
assert.deepEqual(unexpected, [], `基础运行时不应包含未使用的数据库依赖：${unexpected.join(', ')}`);

const runtimeNoise = [];
function scanRuntimeNoise(directory) {
  for (const entry of readdirSync(directory, { withFileTypes: true })) {
    const absolute = resolve(directory, entry.name);
    if (entry.isDirectory()) {
      scanRuntimeNoise(absolute);
      continue;
    }
    const lower = entry.name.toLowerCase();
    if (
      lower.endsWith('.d.ts') ||
      lower.endsWith('.d.cts') ||
      lower.endsWith('.d.mts') ||
      lower.endsWith('.ts') ||
      lower.endsWith('.mts') ||
      lower.endsWith('.cts') ||
      lower.endsWith('.map') ||
      lower === 'readme' ||
      lower.startsWith('readme.') ||
      lower.startsWith('readme-') ||
      lower === 'changelog' ||
      lower.startsWith('changelog.')
    ) {
      runtimeNoise.push(absolute.slice(nodeModulesRoot.length + 1));
    }
  }
}
scanRuntimeNoise(nodeModulesRoot);
assert.deepEqual(runtimeNoise, [], `基础运行时混入非运行时文件：${runtimeNoise.slice(0, 20).join(', ')}`);

// Cores before and after the introduction of the ASS extension use these same v2 imports.
const fromRuntime = createRequire(resolve(projectRoot, 'main.js'));
// The core loads the standalone package dynamically, even with native fetch.
const { Agent } = await import(pathToFileURL(fromRuntime.resolve('undici')));
const dispatcher = new Agent();
assert.equal(typeof dispatcher.dispatch, 'function');
await dispatcher.close();
const fromAss = createRequire(fromRuntime.resolve('@dan-uni/dan-any-ext-ass'));
for (const [subpath, symbol] of [['core/main/pure', 'UniDB'], ['adapters', 'DdplayAdapter']]) {
  const name = '@dan-uni/dan-any/' + subpath;
  const legacy = await import(pathToFileURL(fromRuntime.resolve(name)));
  const nested = await import(pathToFileURL(fromAss.resolve(name).replace(/\.cjs$/, '.mjs')));
  assert.equal(typeof legacy[symbol], 'function');
  assert.equal(legacy[symbol], nested[symbol]);
}
const { adapterCatalog } = await import(pathToFileURL(fromRuntime.resolve('@dan-uni/dan-any/adapters/catalog')));
assert.ok(adapterCatalog.some(item => item.npmPath === 'adapters/generic/ass'));

// dan-any CJS 产物的 fast-xml-builder interop 在 Node 24 require(esm) 下
// 会把 ESM namespace 塞进 .default；refresh 流程必须已应用防护补丁。
for (const entry of readdirSync(resolve(nodeModulesRoot, '@dan-uni/dan-any-ext-ass/node_modules/@dan-uni/dan-any/dist'), { withFileTypes: true })) {
  if (!entry.name.startsWith('adapters-') || !entry.name.endsWith('.cjs')) continue;
  const text = readFileSync(resolve(nodeModulesRoot, '@dan-uni/dan-any-ext-ass/node_modules/@dan-uni/dan-any/dist', entry.name), 'utf8');
  assert(
    !text.includes('new o.default('),
    `${entry.name} 缺少 fast-xml-builder interop 防护补丁（Node24 require(esm) 兼容）`,
  );
}

console.log(`Bundled lock closure smoke: OK (${packageRoots.size} packages)`);
