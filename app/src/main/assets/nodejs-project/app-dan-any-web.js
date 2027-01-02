'use strict';

const fs = require('node:fs');
const path = require('node:path');
const { pipeline } = require('node:stream/promises');

// Only public, prebuilt browser assets. Use the shared WASM compiled for these
// JS bindings, even if a custom core has a different private node_modules.
const prefix = '/ui/dan-any/';
const scripts = new Set(['dan-any-full.js', 'dan-any-lite.js', 'dan-any-stats-bridge.js']);
const modules = new Set(['dan-any-full.wasm', 'dan-any-full.gc.wasm']);

async function serveDanAnyWeb(req, res, pathname) {
  if (!pathname.startsWith(prefix)) return false;
  const name = pathname.slice(prefix.length);
  const wasm = modules.has(name);
  if ((!wasm && !scripts.has(name)) || !['GET', 'HEAD'].includes(req.method)) {
    res.writeHead(404).end();
    return true;
  }
  const file = wasm
    ? path.join(__dirname, 'node_modules/@ani-uni/dan-any/moonbit-dist/full', name)
    : path.join(__dirname, name);
  const info = await fs.promises.stat(file).catch(() => null);
  if (!info?.isFile()) {
    res.writeHead(404).end();
    return true;
  }
  const etag = '"' + info.size.toString(16) + '-' + info.mtimeMs.toString(16) + '"';
  res.setHeader('Cache-Control', 'public, no-cache');
  res.setHeader('ETag', 'W/' + etag);
  res.setHeader('X-Content-Type-Options', 'nosniff');
  res.setHeader('Content-Type', wasm ? 'application/wasm' : 'text/javascript; charset=utf-8');
  if (req.headers['if-none-match']?.split(',').some(v => ['*', etag].includes(v.trim().replace(/^W\//, '')))) {
    res.writeHead(304).end();
    return true;
  }
  res.setHeader('Content-Length', info.size);
  if (req.method === 'HEAD') res.end();
  else await pipeline(fs.createReadStream(file), res);
  return true;
}

module.exports = { serveDanAnyWeb };
