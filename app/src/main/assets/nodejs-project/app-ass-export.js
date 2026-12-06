'use strict';

const { AsyncLocalStorage } = require('node:async_hooks');
const { once } = require('node:events');
const { createRequire, registerHooks } = require('node:module');
const path = require('node:path');
const { pathToFileURL } = require('node:url');
const { Worker, parentPort, workerData } = require('node:worker_threads');

const requestSignals = new AsyncLocalStorage();
const converterUrls = new Set();
const slot = new EventTarget();
let rendering = false;

// Route only the core's recognized ASS branch to the worker. The core still
// owns source lookup, authorization, format selection, styles and rendering.
const assBranch = "if (format === 'ass') return convertAss(danmuData, envs);";

function installAssExport(coreDirectory) {
  const url = pathToFileURL(path.join(coreDirectory, 'utils', 'dan-any.js')).href;
  if (converterUrls.has(url) || typeof registerHooks !== 'function') return;
  converterUrls.add(url);
  if (converterUrls.size !== 1) return;
  registerHooks({
    load(url, context, nextLoad) {
      const result = nextLoad(url, context);
      if (!converterUrls.has(url) || result.format !== 'module') return result;
      const source = Buffer.from(result.source).toString('utf8');
      if (!source.includes(assBranch)) return result;
      const helper = JSON.stringify(pathToFileURL(__filename).href);
      return { ...result, source: source.replace(assBranch,
        "if (format === 'ass') return renderAppAss(import.meta.url, danmuData, envs);") +
        '\nimport { renderAppAss } from ' + helper + ';\n' };
    },
  });
}

async function renderAppAss(moduleUrl, data, envs) {
  const signal = requestSignals.getStore();
  signal?.throwIfAborted();
  while (rendering) await once(slot, 'available', { signal });
  signal?.throwIfAborted();
  rendering = true;
  let worker;
  const abort = () => { void worker.terminate(); };
  try {
    const styles = Object.fromEntries(Object.entries(envs || {}).filter(([name]) => /^ass[A-Z]/.test(name)));
    worker = new Worker(__filename, { workerData: { moduleUrl, data, styles } });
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

async function convertInWorker({ moduleUrl, data, styles }) {
  require('./runtime-polyfills.js');
  await optimizeChunkCleanup(moduleUrl);
  const { convertDanAny } = await import(moduleUrl);
  parentPort.postMessage(await convertDanAny(data, 'ass', styles));
}

if (require.main === module && parentPort) {
  convertInWorker(workerData).catch(error => { setImmediate(() => { throw error; }); });
}

module.exports = { installAssExport, renderAppAss, requestSignals };
