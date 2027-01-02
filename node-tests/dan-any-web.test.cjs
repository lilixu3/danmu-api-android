'use strict';
const assert = require('node:assert/strict');
const { test } = require('node:test');
const { copyFile, mkdtemp, readFile, rm, writeFile } = require('node:fs/promises');
const { tmpdir } = require('node:os');
const { basename, join, resolve } = require('node:path');
const { pathToFileURL } = require('node:url');

const assets = resolve('app/src/main/assets/nodejs-project');
// Two locally generated V3 comments, one black and one red.
const sample = 'ClAKATESNgoDCOgHEhEKDwoEbGl0ZRIHW2xvY2FsXSIMCAESCAgZEICAgPgPKg4KDOWJjeaWuemrmOiDvRoTCgdmbnYxYTY0EghUaHskSXsghwpLCgEyEjEKBAiY8gESEQoPCgRsaXRlEgdbbG9jYWxdIgwIAxIICBkQgID8/w8qCAoG5rWL6K+VGhMKB2ZudjFhNjQSCGT/Jhf5HX4hQgIIAQ==';

for (const engine of ['full', 'lite']) {
  test('bundled statistics bridge computes all reports with ' + engine, async t => {
    const dir = await mkdtemp(join(tmpdir(), 'dan-any-web-'));
    t.after(() => rm(dir, { force: true, recursive: true }));
    await writeFile(join(dir, 'package.json'), '{"type":"module"}');
    for (const name of ['dan-any-full.js', 'dan-any-lite.js', 'dan-any-stats-bridge.js']) {
      await copyFile(join(assets, name), join(dir, name));
    }
    const bridge = pathToFileURL(join(dir, 'dan-any-stats-bridge.js'));
    t.mock.method(globalThis, 'fetch', async url => {
      const name = basename(url.pathname);
      assert.ok(['dan-any-full.wasm', 'dan-any-full.gc.wasm'].includes(name));
      if (engine === 'lite') return new Response(null, { status: 404 });
      const bytes = await readFile(join(assets, 'node_modules/@ani-uni/dan-any/moonbit-dist/full', name));
      return new Response(bytes, { headers: { 'Content-Type': 'application/wasm' } });
    });
    let reply;
    globalThis.self = { postMessage(message) { reply = message; } };
    globalThis.location = bridge;
    t.after(() => { delete globalThis.self; delete globalThis.location; });
    await import(bridge.href);
    await self.onmessage({ data: { id: 1, bytes: Buffer.from(sample, 'base64'), options: { videoDurationMs: 50000 } } });
    assert.ok(!reply.error, reply.error);
    assert.equal(reply.result.engine, engine);
    const { reports } = reply.result;
    assert.equal(reports.field_stats.totalRecords, 2);
    assert.deepEqual(reports.field_stats.colors.map(item => item.key).sort(), ['#000000', '#ff0000']);
    assert.equal(reports.content_stats.entries.length, 2);
    assert.equal(reports.heatmap.totalRecords, 2);
    assert.ok(reports.daily_heatmap);
  });
}
