// Expose only the two ESM subpaths still used by 2.x cores. Keep their UniDB
// instance identical to the one resolved by the legacy ASS plug-in.
import { readFileSync, writeFileSync, mkdirSync, existsSync } from 'node:fs';
import { join } from 'node:path';

const root = join(process.argv[2], '@dan-uni/dan-any');
const legacy = '../dan-any-ext-ass/node_modules/@dan-uni/dan-any';
const manifest = dir => JSON.parse(readFileSync(join(dir, 'package.json'), 'utf8'));
const pkg = manifest(root);
if (!['3.4.2', '3.6.5', '3.6.6', '3.6.8'].includes(pkg.version) || manifest(join(root, legacy)).version !== '2.3.9') {
  throw new Error('Review the dan-any compatibility exports for these versions');
}
for (const name of ['adapters', 'core/main/pure']) {
  const key = './' + name;
  const entry = './compat/' + name.split('/').pop() + '.mjs';
  const source = legacy + '/dist/' + name + '.mjs';
  if ((pkg.exports[key] && pkg.exports[key] !== entry) || !existsSync(join(root, source))) {
    throw new Error('Unexpected dan-any export ' + key);
  }
  mkdirSync(join(root, 'compat'), { recursive: true });
  writeFileSync(join(root, entry), "export * from '../" + source + "';\n");
  pkg.exports[key] = entry;
}
writeFileSync(join(root, 'package.json'), JSON.stringify(pkg, null, 2) + '\n');
