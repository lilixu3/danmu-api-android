'use strict';

const { AsyncLocalStorage } = require('node:async_hooks');
const { once } = require('node:events');
const { createRequire, registerHooks } = require('node:module');
const path = require('node:path');
const { pathToFileURL } = require('node:url');
const { Worker, parentPort, workerData } = require('node:worker_threads');

const requestSignals = new AsyncLocalStorage();
const exportHooks = new Map();
const dataHelper = JSON.stringify(pathToFileURL(path.join(__dirname, 'app-export-data.js')).href);
const slot = new EventTarget();
let rendering = false;

// Route only the core's recognized ASS branch to the worker. The core still
// owns source lookup, authorization, format selection, styles and rendering.
const legacyAss = "if (format === 'ass') return convertAss(danmuData, envs);";
const v3Ass = "if (format === 'ass' || format === 'generic.ass') return convertAss(danmuData, envs);";

function adaptImport(source) {
  const marker = 'if (!adapterId) return null;\n\n  await runtime.ensureAdapter(adapterId);';
  if (!source.includes('export async function parseDanAny(') ||
      !source.includes('let adapterId = detected.candidates') ||
      !source.includes('export const danAnyFormatCatalog =') || !source.includes(marker)) return source;
  // The new default Lite parser can return before the Full fallback runs.
  source = source.replace('const adapterId = detectLiteSync(liteInput, detectOpts);',
    'const adapterId = resolveExportAdapter(detectLiteSync(liteInput, detectOpts), filename, danAnyFormatCatalog);');
  return source.replace(marker,
    'adapterId = resolveExportAdapter(adapterId, filename, danAnyFormatCatalog);\n  ' + marker) +
    '\nimport { resolveExportAdapter } from ' + dataHelper + ';\n';
}

function adaptConverter(source) {
  const entry = /^[ \t]*export (?:async )?function convertDanAny\(danmuData, format\b[^)\r\n]*\)\s*\{/m;
  if (entry.test(source)) {
    source = source.replace(entry, '$&\n  danmuData = prepareExportData(danmuData, format);')
      .replace('chunk.export(DanuniPbTransformer)', 'chunk.export(legacyDanuniPb(DanuniPbTransformer))') +
      '\nimport { prepareExportData, legacyDanuniPb } from ' + dataHelper + ';\n';
  }
  source = adaptImport(source);
  const branch = [legacyAss, v3Ass].find(code => source.includes(code));
  if (!branch) return source;
  const legacy = branch === legacyAss;
  const routed = branch.replace('convertAss(danmuData, envs)',
    'renderAppAss(import.meta.url, danmuData, envs, ' + legacy + ')');
  return source.replace(branch, routed) +
    '\nimport { renderAppAss } from ' + JSON.stringify(pathToFileURL(__filename).href) + ';\n';
}

function adaptDanmuResponse(source) {
  // #633 wraps exported bytes with a cache tier. The initial #634 inline
  // branch still expects the direct export. Only match that exact call site.
  const inline = "const bundle = await convertFormatPayload(watermarkedData, 'danuni.v3.bundle', globals.envs, mode);";
  if (source.includes("format === 'json+statsbundle'") && source.includes('return { converted, tier:') &&
      source.includes("if (bundle?.type === 'binary')")) {
    source = source.replace(inline, inline.replace('const bundle', 'const { converted: bundle }'));
  }

  // Legacy fallback and previously cached Lite XML can bypass convertDanAny.
  const adapted = source.replace(/\breturn xmlResponse\((converted\.data|xmlData)\)/g,
    'return xmlResponse(cleanXmlText($1))');
  return adapted === source ? source : adapted + '\nimport { cleanXmlText } from ' + dataHelper + ';\n';
}

function installExportHooks(coreDirectory) {
  if (typeof registerHooks !== 'function') return;
  const first = exportHooks.size === 0;
  const url = name => pathToFileURL(path.join(coreDirectory, 'utils', name)).href;
  exportHooks.set(url('dan-any.js'), adaptConverter);
  exportHooks.set(url('danmu-util.js'), adaptDanmuResponse);
  if (!first) return;
  registerHooks({
    load(url, context, nextLoad) {
      const result = nextLoad(url, context);
      const adapt = exportHooks.get(url);
      if (!adapt || result.format !== 'module') return result;
      const source = Buffer.from(result.source).toString('utf8');
      const adapted = adapt(source);
      return adapted === source ? result : { ...result, source: adapted };
    },
  });
}

async function renderAppAss(moduleUrl, data, envs, legacy = true) {
  const signal = requestSignals.getStore();
  signal?.throwIfAborted();
  while (rendering) await once(slot, 'available', { signal });
  signal?.throwIfAborted();
  rendering = true;
  let worker;
  const abort = () => { void worker.terminate(); };
  try {
    const styles = Object.fromEntries(Object.entries(envs || {}).filter(([name]) => /^ass[A-Z]/.test(name)));
    worker = new Worker(__filename, { workerData: { moduleUrl, data, styles, legacy } });
    signal?.addEventListener('abort', abort, { once: true });
    return await new Promise((resolve, reject) => {
      worker.once('message', resolve);
      worker.once('error', reject);
      worker.once('exit', code => reject(signal?.reason || new Error('ASS worker exited (' + code + ')')));
    });
  } finally {
    signal?.removeEventListener('abort', abort);
    try {
      if (worker) await worker.terminate();
    } finally {
      rendering = false;
      slot.dispatchEvent(new Event('available'));
    }
  }
}

// UniDB 2.3.9's delete scans all surviving links for each removed ID. The ASS
// plug-in keeps a second chunk sharing those IDs, making that cleanup quadratic.
async function optimizeChunkCleanup(moduleUrl) {
  const fromCore = createRequire(moduleUrl);
  let entry;
  try {
    entry = fromCore.resolve('@dan-uni/dan-any/core/main/pure');
    if (entry.endsWith('/@dan-uni/dan-any/compat/pure.mjs')) {
      const ext = fromCore.resolve('@dan-uni/dan-any-ext-ass');
      entry = createRequire(ext).resolve('@dan-uni/dan-any/core/main/pure');
    }
  } catch (error) {
    if (['MODULE_NOT_FOUND', 'ERR_PACKAGE_PATH_NOT_EXPORTED'].includes(error.code)) return;
    throw error;
  }
  if (!entry.endsWith('/dist/core/main/pure.cjs')) return;
  const manifest = path.resolve(path.dirname(entry), '../../../package.json');
  if (fromCore(manifest).version !== '2.3.9') return;
  const { UniChunk } = await import(pathToFileURL(path.join(path.dirname(entry), 'pure.mjs')).href);
  UniChunk.prototype.delete = function deleteChunk() {
    const { chunk2danmakus, danmakus, chunks } = this.$db;
    const removed = new Set();
    for (const link of chunk2danmakus.values()) {
      if (link.chunkID === this.id) {
        removed.add(link.DMID);
        chunk2danmakus.delete(link.id);
      }
    }
    for (const link of chunk2danmakus.values()) removed.delete(link.DMID);
    for (const id of removed) danmakus.delete(id);
    chunks.delete(this.id);
  };
}

async function convertInWorker({ moduleUrl, data, styles, legacy }) {
  require('./runtime-polyfills.js');
  // The v3 ASS adapter has no UniDB chunks.
  if (legacy) {
    await optimizeChunkCleanup(moduleUrl);
  }
  const { convertDanAny } = await import(moduleUrl);
  parentPort.postMessage(await convertDanAny(data, 'ass', styles));
}

if (require.main === module && parentPort) {
  convertInWorker(workerData).catch(error => { setImmediate(() => { throw error; }); });
}

module.exports = { installExportHooks, renderAppAss, requestSignals };
