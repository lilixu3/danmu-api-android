'use strict';

const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const test = require('node:test');
const { setTimeout: delay } = require('node:timers/promises');
const { pathToFileURL } = require('node:url');
const runtime = path.resolve('app/src/main/assets/nodejs-project');
const { installExportHooks, requestSignals } = require(path.join(runtime, 'app-ass-export.js'));

function installLegacyNodeModules(core) {
  const target = path.join(core, 'node_modules');
  const scoped = path.join(target, '@dan-uni');
  fs.mkdirSync(scoped, { recursive: true });
  for (const entry of fs.readdirSync(path.join(runtime, 'node_modules'))) {
    if (entry !== '@dan-uni') fs.symlinkSync(path.join(runtime, 'node_modules', entry), path.join(target, entry));
  }
  for (const entry of fs.readdirSync(path.join(runtime, 'node_modules', '@dan-uni'))) {
    if (entry !== 'dan-any') fs.symlinkSync(path.join(runtime, 'node_modules', '@dan-uni', entry), path.join(scoped, entry));
  }
  fs.symlinkSync(
    path.join(runtime, 'node_modules', '@dan-uni', 'dan-any-ext-ass', 'node_modules', '@dan-uni', 'dan-any'),
    path.join(scoped, 'dan-any'),
  );
}

test('XML exports clean only illegal characters without changing the source or other formats', async t => {
  const core = fs.mkdtempSync(path.join(os.tmpdir(), 'danmu-xml-'));
  t.after(() => fs.rmSync(core, { recursive: true, force: true }));
  const utils = path.join(core, 'utils');
  fs.mkdirSync(utils);
  fs.writeFileSync(path.join(core, 'package.json'), '{"type":"module"}');
  const entry = path.join(utils, 'dan-any.js');
  fs.writeFileSync(entry, [
    'export async function convertDanAny(danmuData, format, envs = {}, options = {}) {',
    '  if (options.fail) throw new Error("converter failed");',
    '  return danmuData;',
    '}',
  ].join('\n'));
  installExportHooks(core);
  installExportHooks(core);
  const { convertDanAny } = await import(pathToFileURL(entry).href);
  const valid = '甲\t乙\n丙\r丁<&>🎉𠀀';
  const dirty = Object.freeze({ m: valid + '\0\b\v\f\u001f\ud800!\udfff\ufffe\uffff',
    p: '1.01,1,123,[q\bq]', cid: '1\u00012', extra: 7 });
  const good = Object.freeze({ m: valid, p: '1,1,1,[qq]', cid: 42 });
  const input = Object.freeze({ count: 2, comments: Object.freeze([dirty, good]) });
  for (const format of ['xml', 'bili.xml', 'iqiyi.xml', 'tucao.xml']) {
    const out = await convertDanAny(input, format);
    assert.equal(out.count, 2);
    assert.deepEqual(out.comments[0], { m: valid + '!', p: '1.01,1,123,[qq]', cid: '12', extra: 7 });
    assert.equal(out.comments[1], good);
    assert.equal(await convertDanAny(out, format), out);
  }
  for (const format of ['json', 'ass', 'generic.ass', 'bili.pb', undefined]) {
    assert.equal(await convertDanAny(input, format), input);
  }
  const csv = await convertDanAny(input, 'generic.delimited');
  assert.equal(csv.comments[1].m, '甲 乙 丙 丁<&>🎉𠀀');
  assert.equal(csv.comments[0].p, dirty.p);
  await assert.rejects(convertDanAny(input, 'xml', {}, { fail: true }), /converter failed/);
});

test('import fallback is limited to exact suffixes in the active catalog', () => {
  const { resolveExportAdapter } = require(path.join(runtime, 'app-export-data.js'));
  const catalog = ['tencent.pb', 'xigua.pb', 'bili.pb'].map(format => ({
    format, type: 'binary', adapterId: 'dan_any.adapter.' + format.replace('.', '-')
  }));
  catalog.push({ format: 'bili.pb.bstar', filename: 'bili.pb.bstar.pb', type: 'binary', adapterId: 'dan_any.adapter.bili-pb-bstar' });
  const resolve = (name, detected) => resolveExportAdapter(detected, name, catalog);
  assert.equal(resolve('episode.TENCENT.PB'), 'dan_any.adapter.tencent-pb');
  assert.equal(resolve('xigua.pb'), 'dan_any.adapter.xigua-pb');
  assert.equal(resolve('episode.bili.pb', 'dan_any.adapter.bili-pb-bstar'), 'dan_any.adapter.bili-pb');
  assert.equal(resolve('episode.bili.pb.bstar.pb', 'dan_any.adapter.bili-pb'), 'dan_any.adapter.bili-pb-bstar');
  assert.equal(resolve('episode.xigua.pb', 'another'), 'another');
  for (const name of ['episode.unknown.pb', 'episode.pb', 'notxigua.pb', 'xigua.pb.json']) {
    assert.equal(resolve(name), undefined);
  }
  assert.equal(resolveExportAdapter(undefined, 'xigua.pb', []), undefined);
});

test('old converter and XML cache hits preserve valid content and XML escaping', async t => {
  const core = fs.mkdtempSync(path.join(os.tmpdir(), 'danmu-xml-cache-'));
  t.after(() => fs.rmSync(core, { recursive: true, force: true }));
  const utils = path.join(core, 'utils');
  fs.mkdirSync(utils);
  fs.writeFileSync(path.join(core, 'package.json'), '{"type":"module"}');
  fs.writeFileSync(path.join(utils, 'dan-any.js'),
    'export function convertDanAny(danmuData, format) { return danmuData.comments[0].m; }');
  fs.writeFileSync(path.join(utils, 'danmu-util.js'), [
    'const xmlResponse = data => data;',
    'export function fallback(xmlData) { return xmlResponse(xmlData); }',
    'export function cached(converted) {',
    "  if (converted?.type === 'xml') return xmlResponse(converted.data);",
    '  return converted.data;',
    '}',
  ].join('\n'));
  installExportHooks(core);
  const { convertDanAny } = await import(pathToFileURL(path.join(utils, 'dan-any.js')).href);
  const { fallback, cached } = await import(pathToFileURL(path.join(utils, 'danmu-util.js')).href);
  const raw = '<i><d>甲\b&amp;🎉</d></i>';
  const clean = '<i><d>甲&amp;🎉</d></i>';
  assert.equal(convertDanAny({ comments: [{ m: '甲\b乙' }] }, 'xml'), '甲乙');
  assert.equal(fallback(raw), clean);
  assert.equal(cached({ type: 'xml', data: raw }), clean);
  assert.equal(cached({ type: 'json', data: raw }), raw);
});

test('legacy DanUni Protobuf accepts ARGB without altering cached comments', async t => {
  const core = fs.mkdtempSync(path.join(os.tmpdir(), 'danmu-legacy-pb-'));
  t.after(() => fs.rmSync(core, { recursive: true, force: true }));
  installLegacyNodeModules(core);
  fs.mkdirSync(path.join(core, 'utils'));
  fs.writeFileSync(path.join(core, 'package.json'), '{"type":"module"}');
  const entry = path.join(core, 'utils', 'dan-any.js');
  fs.writeFileSync(entry, [
    "import { UniDB } from '@dan-uni/dan-any/core/main/pure';",
    "import { DdplayAdapter, DanuniPbTransformer, DanuniPbAdapter } from '@dan-uni/dan-any/adapters';",
    'export function convertDanAny(danmuData, format) {',
    "  if (format !== 'danuni.binpb') return danmuData;",
    '  const chunk = new UniDB().init().makeChunk({ tmp: true });',
    '  chunk.import(DdplayAdapter(danmuData));',
    '  return chunk.export(DanuniPbTransformer);',
    '}',
    'export async function decode(bytes) {',
    '  const chunk = new UniDB().init().makeChunk({ tmp: true });',
    '  await chunk.import(DanuniPbAdapter(bytes));',
    '  return chunk.$danmakus;',
    '}',
  ].join('\n'));
  installExportHooks(core);
  const { convertDanAny, decode } = await import(pathToFileURL(entry).href);
  const raw = Object.freeze({ p: '129.26,1,4294967295,[qq]', m: '弹幕🙂' });
  const valid = Object.freeze({ p: '2,1,16777215,[qq]', m: '下一条' });
  const input = { count: 2, comments: Object.freeze([raw, valid]) };
  const rows = await decode(convertDanAny(input, 'danuni.binpb'));
  assert.equal(rows.length, 2);
  const decoded = rows.find(row => row.content === raw.m);
  assert.equal(decoded.color, 16777215);
  assert.equal(decoded.progress, 129260);
  assert.equal(convertDanAny(input, 'danuni.json'), input);
  assert.equal(convertDanAny(input, 'danuni.v2.binpb'), input);
});

test('ASS exports release shared chunks, keep the event loop responsive and stop on disconnect', async t => {
  const core = fs.mkdtempSync(path.join(os.tmpdir(), 'danmu-ass-'));
  t.after(() => fs.rmSync(core, { recursive: true, force: true }));
  installLegacyNodeModules(core);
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
  installExportHooks(core);
  const { convertDanAny } = await import(pathToFileURL(entry).href);
  assert.equal(convertDanAny({}, 'json', {}), true);

  const started = new Int32Array(new SharedArrayBuffer(8));
  const active = new AbortController();
  const first = requestSignals.run(active.signal, () => convertDanAny({ started }, 'ass', {}));
  try {
    await t.test('management thread can run while the converter is blocked', async () => {
      const limit = performance.now() + 4000;
      while (!Atomics.load(started, 0) && performance.now() < limit) await delay(10);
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
  installExportHooks(core);
  const { convertDanAny } = await import(pathToFileURL(entry).href);
  for (const format of ['ass', 'generic.ass']) {
    const [main, styles, size] = await convertDanAny({}, format, { assFontSize: 41, other: 'ignored' });
    assert.equal(main, false);
    assert.deepEqual(styles, { assFontSize: 41 });
    assert.ok(size >= 32);
  }
  assert.equal(convertDanAny({}, 'xml', {}), true);
});

test('inline statistics work with direct, tiered and upstream-corrected converters without a second export', async t => {
  for (const [tiered, corrected] of [[false, false], [true, false], [true, true]]) {
    const core = fs.mkdtempSync(path.join(os.tmpdir(), 'danmu-inline-'));
    t.after(() => fs.rmSync(core, { recursive: true, force: true }));
    fs.mkdirSync(path.join(core, 'utils'));
    fs.writeFileSync(path.join(core, 'package.json'), '{"type":"module"}');
    const entry = path.join(core, 'utils', 'danmu-util.js');
    const source = [
      'export let calls = 0;',
      'function convertFormatPayload(converted) { calls++;',
      tiered ? 'return { converted, tier: "lite" }; }' : 'return converted; }',
      'export async function reply(watermarkedData, format, globals={}, mode="lite") {',
      "if (format === 'json+statsbundle') {",
      (corrected ? 'const { converted: bundle }' : 'const bundle') +
        " = await convertFormatPayload(watermarkedData, 'danuni.v3.bundle', globals.envs, mode);",
      "if (bundle?.type === 'binary') return bundle.data; }",
      'return null; }',
    ].join('\n');
    fs.writeFileSync(entry, source);
    installExportHooks(core);
    const api = await import(pathToFileURL(entry).href);
    const payload = { type: 'binary', data: Buffer.from([0, 255, 132]) };
    assert.equal(await api.reply(payload, 'json'), null);
    assert.equal(await api.reply(payload, 'json+statsbundle'), payload.data);
    assert.equal(api.calls, 1);
    assert.equal(fs.readFileSync(entry, 'utf8'), source);
  }
});
