'use strict';
// Works out what a download really is, so it is saved as "clip.mp4" and never as "download.bin".
// Order: Content-Disposition, the link (and its query), the Content-Type, then the file's first bytes.

const MIME_TO_EXT = {
  'video/mp4': 'mp4', 'video/webm': 'webm', 'video/quicktime': 'mov', 'video/x-matroska': 'mkv',
  'video/mpeg': 'mpg', 'video/3gpp': '3gp', 'video/x-flv': 'flv', 'video/x-msvideo': 'avi', 'video/mp2t': 'ts',
  'audio/mpeg': 'mp3', 'audio/mp3': 'mp3', 'audio/mp4': 'm4a', 'audio/x-m4a': 'm4a', 'audio/aac': 'aac',
  'audio/ogg': 'ogg', 'audio/opus': 'opus', 'audio/wav': 'wav', 'audio/x-wav': 'wav', 'audio/flac': 'flac',
  'image/jpeg': 'jpg', 'image/png': 'png', 'image/gif': 'gif', 'image/webp': 'webp', 'image/avif': 'avif',
  'application/pdf': 'pdf', 'application/zip': 'zip', 'application/x-zip-compressed': 'zip',
  'application/vnd.android.package-archive': 'apk', 'application/x-rar-compressed': 'rar', 'application/vnd.rar': 'rar',
  'application/x-7z-compressed': '7z', 'application/gzip': 'gz', 'application/x-gzip': 'gz',
  'application/x-bittorrent': 'torrent', 'text/html': 'html', 'text/plain': 'txt',
  'application/x-msi': 'msi', 'application/x-ole-storage': 'msi', 'application/x-msdownload': 'exe',
  'application/x-dosexec': 'exe', 'application/vnd.microsoft.portable-executable': 'exe',
  'application/x-iso9660-image': 'iso', 'application/x-apple-diskimage': 'dmg', 'application/x-tar': 'tar',
  'application/msword': 'doc', 'application/vnd.ms-excel': 'xls', 'application/vnd.ms-powerpoint': 'ppt',
  'application/vnd.openxmlformats-officedocument.wordprocessingml.document': 'docx',
  'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet': 'xlsx',
  'application/vnd.openxmlformats-officedocument.presentationml.presentation': 'pptx',
  'application/java-archive': 'jar', 'application/vnd.ms-cab-compressed': 'cab',
};
const GENERIC_MIME = new Set(['', 'application/octet-stream', 'binary/octet-stream', 'application/force-download',
  'application/download', 'application/x-download', 'application/unknown']);
const GENERIC_EXT = new Set(['', 'bin', 'dat', 'download', 'tmp', 'unknown', 'file', 'php', 'asp', 'aspx', 'jsp', 'cgi', 'do', 'action']);
const GENERIC_BASE = new Set(['downloadfile', 'download', 'file', 'index', 'get', 'stream', 'videoplayback', 'unknown']);
const KNOWN_EXT = new Set([...Object.values(MIME_TO_EXT), 'm4v', 'wmv', 'iso', 'exe', 'msi', 'dmg', 'doc', 'docx', 'xls',
  'xlsx', 'ppt', 'pptx', 'csv', 'json', 'xml', 'srt', 'vtt', 'epub', 'jpeg', 'svg', 'tar', 'xz', 'bz2', 'jar', 'mpeg', 'cab']);

function extOf(name) {
  const n = String(name || '').split('/').pop().split('?')[0];
  const i = n.lastIndexOf('.');
  if (i < 1 || i >= n.length - 1) return '';
  const e = n.slice(i + 1).toLowerCase();
  return /^[a-z0-9]{1,5}$/.test(e) ? e : '';
}

function extFromMime(mime) {
  const m = String(mime || '').split(';')[0].trim().toLowerCase();
  if (GENERIC_MIME.has(m)) return null;
  return MIME_TO_EXT[m] || null;
}

function sniff(buf) {
  if (!buf || buf.length < 4) return null;
  const u = (i) => (i < buf.length ? buf[i] : -1);
  const at = (i, s) => { for (let k = 0; k < s.length; k++) if (u(i + k) !== s.charCodeAt(k)) return false; return true; };
  if (at(4, 'ftyp')) {
    const brand = buf.length >= 12 ? buf.toString('latin1', 8, 12) : '';
    if (brand.startsWith('qt')) return 'mov';
    if (brand === 'M4A ' || brand === 'M4B ') return 'm4a';
    if (brand === 'M4V ') return 'm4v';
    if (brand.startsWith('3g')) return '3gp';
    if (brand.startsWith('heic') || brand.startsWith('heix') || brand === 'mif1') return 'heic';
    if (brand === 'avif') return 'avif';
    return 'mp4';
  }
  if (u(0) === 0x1A && u(1) === 0x45 && u(2) === 0xDF && u(3) === 0xA3) {
    return buf.toString('latin1', 0, Math.min(64, buf.length)).includes('webm') ? 'webm' : 'mkv';
  }
  if (at(0, 'FLV') && u(3) === 1) return 'flv';
  if (at(0, 'RIFF') && buf.length >= 12) {
    if (at(8, 'AVI ')) return 'avi';
    if (at(8, 'WAVE')) return 'wav';
    if (at(8, 'WEBP')) return 'webp';
  }
  if (at(0, 'OggS')) return 'ogg';
  if (at(0, 'fLaC')) return 'flac';
  if (at(0, 'ID3')) return 'mp3';
  if (u(0) === 0xFF && (u(1) & 0xE0) === 0xE0) return (u(1) & 0xF6) === 0xF0 ? 'aac' : 'mp3';
  if (u(0) === 0x47 && buf.length > 376 && u(188) === 0x47 && u(376) === 0x47) return 'ts';
  if (at(0, '#EXTM3U')) return 'm3u8';
  if (u(0) === 0xFF && u(1) === 0xD8 && u(2) === 0xFF) return 'jpg';
  if (u(0) === 0x89 && at(1, 'PNG')) return 'png';
  if (at(0, 'GIF8')) return 'gif';
  if (at(0, '%PDF')) return 'pdf';
  if (u(0) === 0x50 && u(1) === 0x4B && (u(2) === 3 || u(2) === 5) && (u(3) === 4 || u(3) === 6)) return 'zip';
  if (u(0) === 0xD0 && u(1) === 0xCF && u(2) === 0x11 && u(3) === 0xE0) return 'ole';
  if (u(0) === 0x4D && u(1) === 0x5A) return 'exe';
  if (at(0, 'MSCF')) return 'cab';
  if (at(0, 'Rar!')) return 'rar';
  if (u(0) === 0x37 && u(1) === 0x7A && u(2) === 0xBC && u(3) === 0xAF) return '7z';
  if (u(0) === 0x1F && u(1) === 0x8B) return 'gz';
  if (at(0, 'BZh')) return 'bz2';
  const text = buf.toString('latin1', 0, Math.min(256, buf.length)).trimStart().toLowerCase();
  if (text.startsWith('<!doctype html') || text.startsWith('<html')) return 'html';
  return null;
}

const GROUPS = {
  zip: 'zip', apk: 'zip', jar: 'zip', docx: 'zip', xlsx: 'zip', pptx: 'zip', epub: 'zip',
  mp4: 'mp4', m4v: 'mp4', mov: 'mp4', m4a: 'mp4', '3gp': 'mp4', heic: 'mp4', avif: 'mp4',
  mkv: 'mkv', webm: 'mkv', jpg: 'jpg', jpeg: 'jpg', gz: 'gz', tgz: 'gz', mpg: 'mpg', mpeg: 'mpg',
  ogg: 'ogg', oga: 'ogg', ogv: 'ogg', opus: 'ogg', mp3: 'audio', aac: 'audio',
  msi: 'ole', doc: 'ole', xls: 'ole', ppt: 'ole',
};
const compatible = (ext, sniffed) => ext === sniffed || (GROUPS[ext] || ext) === (GROUPS[sniffed] || sniffed);

function dispositionName(header) {
  if (!header) return null;
  let m = /filename\*\s*=\s*([^']*)'[^']*'([^;]+)/i.exec(header);
  if (m) {
    try { return decodeURIComponent(m[2].trim().replace(/^"|"$/g, '')); } catch (_) { /* fall through */ }
  }
  m = /filename\s*=\s*"([^"]+)"/i.exec(header);
  if (m) return m[1];
  m = /filename\s*=\s*([^;]+)/i.exec(header);
  return m ? m[1].trim() : null;
}

function sanitize(raw) {
  let n = String(raw || '').split('/').pop().split('\\').pop();
  n = n.replace(/[\u0000-\u001f<>:"|?*]/g, '').replace(/\s+/g, ' ').trim().replace(/^\.+|\.+$/g, '').trim();
  // Windows reserved device names.
  if (/^(con|prn|aux|nul|com[1-9]|lpt[1-9])(\..*)?$/i.test(n)) n = '_' + n;
  if (n.length > 120) {
    const e = extOf(n);
    n = n.slice(0, 110).trimEnd() + (e ? '.' + e : '');
  }
  return n;
}

function queryName(url) {
  let q;
  try { q = new URL(url).searchParams; } catch (_) { return null; }
  const rcd = q.get('response-content-disposition');
  if (rcd) {
    const n = sanitize(dispositionName(rcd) || '');
    if (extOf(n)) return n;
  }
  for (const k of ['filename', 'file', 'name', 'fn', 'download', 'title']) {
    const v = q.get(k);
    if (!v) continue;
    const n = sanitize(v);
    const e = extOf(n);
    if (e && !GENERIC_EXT.has(e) && (KNOWN_EXT.has(e) || e.length <= 4)) return n;
  }
  return null;
}

function resolveName({ suggested, url, mime, disposition, head }) {
  const fromHeader = sanitize(dispositionName(disposition) || '') || null;
  const fromSuggestion = sanitize(suggested || '') || null;
  let fromUrl = '';
  try { fromUrl = sanitize(decodeURIComponent(new URL(url).pathname.split('/').pop() || '')); } catch (_) { /* none */ }

  let name = fromHeader || fromSuggestion || fromUrl || 'download';
  const stem = (n) => (extOf(n) ? n.slice(0, -(extOf(n).length + 1)) : n);
  if (!fromHeader && GENERIC_BASE.has(stem(name).toLowerCase()) && fromUrl && fromUrl.length <= 60
      && !GENERIC_BASE.has(stem(fromUrl).toLowerCase()) && !GENERIC_EXT.has(extOf(fromUrl))) name = fromUrl;
  const q = queryName(url);
  if (!fromHeader && GENERIC_EXT.has(extOf(name)) && q) name = q;

  const oldExt = extOf(name);
  const sniffed = head ? sniff(head) : null;
  const byMime = extFromMime(mime);
  let newExt;
  if (sniffed === 'html' && oldExt !== 'html' && oldExt !== 'htm') newExt = 'html';
  else if (GENERIC_EXT.has(oldExt)) newExt = (sniffed === 'ole' ? (byMime || 'msi') : sniffed) || byMime || oldExt || 'bin';
  else if (sniffed && sniffed !== 'exe' && !compatible(oldExt, sniffed)) newExt = sniffed;
  else newExt = oldExt;
  if (newExt === oldExt) return name;
  const base = oldExt && name.toLowerCase().endsWith('.' + oldExt) ? name.slice(0, -(oldExt.length + 1)) : name;
  return sanitize(base || 'download') + '.' + newExt;
}

const RISKY = new Set(['exe', 'msi', 'bat', 'cmd', 'sh', 'jar', 'scr', 'com', 'vbs', 'ps1', 'lnk', 'apk']);
module.exports = { resolveName, sniff, sanitize, extOf, extFromMime, dispositionName, isRisky: (e) => RISKY.has(e) };
