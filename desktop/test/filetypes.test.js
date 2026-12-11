'use strict';
const assert = require('assert');
const ft = require('../src/main/filetypes');
const mp4 = Buffer.concat([Buffer.from([0, 0, 0, 24]), Buffer.from('ftypisom'), Buffer.alloc(20)]);
const ole = Buffer.from([0xD0, 0xCF, 0x11, 0xE0, 0xA1, 0xB1, 0x1A, 0xE1, 0, 0, 0, 0]);
const html = Buffer.from('<!DOCTYPE html><html>');

// ssstik style: octet-stream, browser guessed ".bin"
assert.strictEqual(ft.resolveName({ suggested: 'downloadfile.bin', url: 'https://x.io/dl?id=1', mime: 'application/octet-stream', head: mp4 }), 'downloadfile.mp4');
// the link has the real name
assert.strictEqual(ft.resolveName({ suggested: 'downloadfile.bin', url: 'https://x.io/files/setup.msi', mime: 'application/octet-stream', head: ole }), 'setup.msi');
// the name is in the query
assert.strictEqual(ft.resolveName({ suggested: 'download.bin', url: 'https://x.io/get?file=tool.msi', mime: 'application/octet-stream', head: ole }), 'tool.msi');
// ole file with no hint at all becomes msi
assert.strictEqual(ft.resolveName({ suggested: 'a.bin', url: 'https://x.io/a', mime: '', head: ole }), 'a.msi');
// content-disposition wins
assert.strictEqual(ft.resolveName({ url: 'https://x.io/a', mime: 'application/octet-stream', disposition: 'attachment; filename="My Video.mp4"', head: mp4 }), 'My Video.mp4');
assert.strictEqual(ft.resolveName({ url: 'https://x.io/a', disposition: "attachment; filename*=UTF-8''na%C3%AFve.pdf", head: null }), 'naïve.pdf');
// mime alone
assert.strictEqual(ft.resolveName({ suggested: 'clip.bin', url: 'https://x.io/c', mime: 'video/mp4', head: null }), 'clip.mp4');
// a web page behind a download link
assert.strictEqual(ft.resolveName({ suggested: 'file.mp4', url: 'https://x.io/f.mp4', mime: 'text/html', head: html }), 'f.html');
// path tricks and reserved names
assert.strictEqual(ft.sanitize('../../etc/passwd'), 'passwd');
assert.strictEqual(ft.sanitize('C:\\Windows\\evil.exe'), 'evil.exe');
assert.strictEqual(ft.sanitize('con.txt'), '_con.txt');
// exe is not renamed to something else
assert.strictEqual(ft.resolveName({ suggested: 'setup.exe', url: 'https://x.io/setup.exe', mime: 'application/x-msdownload', head: Buffer.from('MZ\u0090\u0000') }), 'setup.exe');
console.log('filetypes: all passed');
