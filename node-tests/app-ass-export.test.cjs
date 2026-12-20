'use strict';

const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const test = require('node:test');
const { setTimeout: delay } = require('node:timers/promises');
const { pathToFileURL } = require('node:url');
const runtime = path.resolve('app/src/main/assets/nodejs-project');
const { installAssExport, requestSignals } = require(path.join(runtime, 'app-ass-export.js'));

test('ASS exports release shared chunks, keep the event loop responsive and stop on disconnect', async t => {
  const core = fs.mkdtempSync(path.join(os.tmpdir(), 'danmu-ass-'));
  t.after(() => fs.rmSync(core, { recursive: true, force: true }));
  fs.symlinkSync(path.join(runtime, 'node_modules'), path.join(core, 'node_modules'));
  fs.mkdirSync(path.join(core, 'utils'));
  fs.writeFileSync(path.join(core, 'package.json'), '{"type":"module"}');
  const entry = path.join(core, 'utils', 'dan-any.js');
  fs.writeFileSync(entry, `
    import { isMainThread } from 'node:worker_threads';
    import { UniDB } from '@dan-uni/dan-any/core/main/pure';
    import { DdplayAdapter } from '@dan-uni/dan-any/adapters';
    function convertAss(data, envs) {
      if (data.started) {
        Atomics.store(data.started, 0, 1);
        Atomics.wait(data.started, 1, 0, 5000);
      }
      const db = new UniDB().init();
      const original = db.makeChunk({tmp:true});
      const shared = db.makeChunk({tmp:true});
      const adapter = DdplayAdapter({comments:[{p:'1,1,16777215,test',m:'test'}]});
      original.import(adapter);
      shared.import(adapter);
      shared.delete();
      const surviving = original.$danmakus.length;
      original.delete();
      return [isMainThread, surviving, db.$danmakus.length, envs];
    }
    export function convertDanAny(danmuData, format, envs) {
      if (format === 'ass') return convertAss(danmuData, envs);
      return isMainThread;
    }
  `);
  installAssExport(core);
  const { convertDanAny } = await import(pathToFileURL(entry).href);
  assert.equal(convertDanAny({}, 'json', {}), true);

  const started = new Int32Array(new SharedArrayBuffer(8));
  const active = new AbortController();
  const first = requestSignals.run(active.signal, () => convertDanAny({ started }, 'ass', {}));
  try {
    await t.test('management thread can run while the converter is blocked', async () => {
      const limit = Date.now() + 4000;
      while (!Atomics.load(started, 0) && Date.now() < limit) await delay(10);
      assert.equal(Atomics.load(started, 0), 1);
      assert.equal(convertDanAny({}, 'json', {}), true);
    });
    const queued = new AbortController();
    const waiting = requestSignals.run(queued.signal, () => convertDanAny({}, 'ass', {}));
    queued.abort();
    await assert.rejects(waiting, { name: 'AbortError' });
  } finally {
    active.abort();
    await assert.rejects(first, { name: 'AbortError' });
  }
  const style = { assFontSize: 32, assResolution: '720p', assOutline: '2', assLineGap: '8', assSideMargin: '5' };
  assert.deepEqual(await convertDanAny({}, 'ass', { ...style, unrelated: true }), [false, 1, 0, style]);
});

test('v3 routes both ASS names off-thread, preserves styles and leaves other formats alone', async t => {
  const core = fs.mkdtempSync(path.join(os.tmpdir(), 'danmu-ass-v3-'));
  t.after(() => fs.rmSync(core, { recursive: true, force: true }));
  fs.symlinkSync(path.join(runtime, 'node_modules'), path.join(core, 'node_modules'));
  fs.mkdirSync(path.join(core, 'utils'));
  fs.writeFileSync(path.join(core, 'package.json'), '{"type":"module"}');
  const entry = path.join(core, 'utils', 'dan-any.js');
  fs.writeFileSync(entry, `
    import { isMainThread } from 'node:worker_threads';
    import { adapterCatalog } from '@dan-uni/dan-any/adapters/catalog';
    const convertAss = (_, env) => [isMainThread, env, adapterCatalog.length];
    export function convertDanAny(danmuData, format, envs) {
      if (format === 'ass' || format === 'generic.ass') return convertAss(danmuData, envs);
      return isMainThread;
    }
  `);
  installAssExport(core);
  const { convertDanAny } = await import(pathToFileURL(entry).href);
  for (const format of ['ass', 'generic.ass']) {
    const [main, styles, size] = await convertDanAny({}, format, { assFontSize: 41, other: 'ignored' });
    assert.equal(main, false);
    assert.deepEqual(styles, { assFontSize: 41 });
    assert.ok(size >= 32);
  }
  assert.equal(convertDanAny({}, 'xml', {}), true);
});
