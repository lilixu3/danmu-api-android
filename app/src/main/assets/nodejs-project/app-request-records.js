'use strict';

const path = require('node:path');
const { pathToFileURL } = require('node:url');

function wrapRequestRecordDurations(handler, coreDirectory) {
  let pipeline;
  return async function handleRequest(request, ...args) {
    const response = await handler(request, ...args);
    if (request.method !== 'GET' || !response.ok || !request.url.includes('app_trace_duration')) return response;

    const url = new URL(request.url);
    if (!/\/api\/reqrecords\/?$/.test(url.pathname) || url.searchParams.get('app_trace_duration') !== '1' ||
        !response.headers.get('content-type')?.includes('application/json')) return response;

    // Join timings onto the page the core authorized and redacted for this caller.
    // Restored traces are in the same store as new ones. Only completed traces are retained.
    try {
      pipeline ??= import(pathToFileURL(path.join(coreDirectory, 'utils/pipeline-trace.js')).href);
      const traces = (await pipeline).getTraceRecords?.();
      if (!Array.isArray(traces) || !traces.length) return response;
      const page = await response.clone().json();
      if (!Array.isArray(page?.records)) return response;

      const durations = new Map();
      for (const trace of traces) {
        if (trace?.id != null && Number.isFinite(trace.totalMs) && trace.totalMs >= 0) {
          durations.set(String(trace.id), trace.totalMs);
        }
      }
      let changed = false;
      for (const record of page.records) {
        if (record?.requestId == null || (Number.isFinite(record.totalMs) && record.totalMs >= 0)) continue;
        const total = durations.get(String(record.requestId));
        if (total === undefined) continue;
        record.totalMs = total;
        changed = true;
      }
      if (!changed) return response;
      const headers = new Headers(response.headers);
      for (const key of ['content-length', 'content-encoding', 'etag']) headers.delete(key);
      return Response.json(page, { status: response.status, statusText: response.statusText, headers });
    } catch {
      // Older cores may lack the trace module or use a different records format.
      return response;
    }
  };
}

module.exports = { wrapRequestRecordDurations };
