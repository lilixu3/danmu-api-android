'use strict';

// XML 1.0 Char. Unicode mode matches lone surrogates, not valid pairs such as emoji.
const invalid = /[\u0000-\u0008\u000b\u000c\u000e-\u001f\ud800-\udfff\ufffe\uffff]/u;
const allInvalid = new RegExp(invalid.source, 'gu');

function cleanXmlText(value) {
  return typeof value === 'string' && invalid.test(value) ? value.replace(allInvalid, '') : value;
}

// The v2 adapter multiplies seconds by 1000 without rounding, and keeps unsigned
// ARGB. Normalize at the int32 encoder boundary, after the adapter has run.
function legacyDanuniPb(encode) {
  return (rows, context) => {
    const normalized = rows.map(row => {
      const progress = Number.isFinite(row.progress)
        ? Math.min(0x7fffffff, Math.max(0, Math.round(row.progress))) : 0;
      const color = Number.isInteger(row.color) ? row.color & 0xffffff : 0xffffff;
      return progress === row.progress && color === row.color ? row : { ...row, progress, color };
    });
    return encode(normalized, context);
  };
}

// CSV import treats tabs as column separators, even inside a comma-delimited row.
function cleanDelimitedText(value) {
  return typeof value === 'string' ? value.replace(/[\u0000-\u001f]/g, ' ') : value;
}

// Full rejects invalid XML text and Lite can emit it verbatim. Copy only affected
// rows so the shared comment cache stays intact for subsequent requests.
function prepareExportData(data, format) {
  const xml = format === 'xml' || (typeof format === 'string' && format.endsWith('.xml'));
  if ((!xml && format !== 'generic.delimited') || !Array.isArray(data?.comments)) return data;
  let comments;
  for (let i = 0; i < data.comments.length; i++) {
    const row = data.comments[i];
    if (!row) continue;
    const m = xml ? cleanXmlText(row.m) : cleanDelimitedText(row.m);
    const p = xml ? cleanXmlText(row.p) : row.p;
    const cid = xml ? cleanXmlText(row.cid) : row.cid;
    if (m === row.m && p === row.p && cid === row.cid) continue;
    comments ??= data.comments.slice();
    const copy = { ...row };
    if (m !== row.m) copy.m = m;
    if (p !== row.p) copy.p = p;
    if (cid !== row.cid) copy.cid = cid;
    comments[i] = copy;
  }
  return comments ? { ...data, comments } : data;
}

// Binary detection is ambiguous for Bili/Bstar and can miss the core's own
// Tencent and Xigua files. Only use an explicit suffix declared by this core.
function resolveExportAdapter(detected, filename, catalog) {
  const name = String(filename || '').toLowerCase();
  const matches = ext => ext && (name === ext || name.endsWith('.' + ext));
  // These two wire formats can both pass detection for the same payload.
  const ambiguousBili = detected === 'dan_any.adapter.bili-pb-bstar' && matches('bili.pb') ||
    detected === 'dan_any.adapter.bili-pb' && (matches('bili.pb.bstar.pb') || matches('bili.pb.bstar'));
  if (detected && !ambiguousBili) return detected;
  const entry = catalog.find(item => item.type === 'binary'
    ? matches(item.format) || matches(item.filename)
    : item.format === 'generic.delimited' && matches('generic.delimited.csv'));
  return entry?.adapterId ?? detected;
}

module.exports = { cleanXmlText, prepareExportData, legacyDanuniPb, resolveExportAdapter };
