'use strict';
const assert = require('assert');
const bm = require('../src/main/bookmarks');
const csv = require('../src/main/csv');

const list = [
  { url: 'https://a.com/?x=1&y=2', title: 'A "quoted" <site>', t: 1700000000000, folder: '' },
  { url: 'https://b.com/', title: 'B', t: 1700000001000, folder: 'Work' },
];
const html = bm.toHtml(list, ['Work', 'Empty']);
assert.ok(html.startsWith('<!DOCTYPE NETSCAPE-Bookmark-file-1>'));
assert.ok(html.includes('&amp;y=2') && html.includes('&lt;site&gt;'));
const back = bm.fromHtml(html);
assert.strictEqual(back.items.length, 2);
assert.strictEqual(back.items[0].url, 'https://a.com/?x=1&y=2');
assert.strictEqual(back.items[0].title, 'A "quoted" <site>');
assert.strictEqual(back.items[0].folder, '');
assert.strictEqual(back.items[1].folder, 'Work');
assert.strictEqual(back.items[1].t, 1700000001000);

// Chrome's own export: the bookmarks bar is the top level, other folders keep their names, bad links are dropped
const chrome = `<!DOCTYPE NETSCAPE-Bookmark-file-1><DL><p>
<DT><H3 ADD_DATE="1" PERSONAL_TOOLBAR_FOLDER="true">Bookmarks bar</H3><DL><p>
<DT><A HREF="https://one.example/" ADD_DATE="5">One</A>
<DT><H3>News</H3><DL><p><DT><A HREF="https://news.example/">News site</A><DT><A HREF="javascript:alert(1)">bad</A></DL><p>
</DL><p>
<DT><H3>Other bookmarks</H3><DL><p><DT><A HREF="http://two.example/">Two</A></DL><p>
</DL><p>`;
const c = bm.fromHtml(chrome);
assert.deepStrictEqual(c.items.map((i) => [i.url, i.folder]), [['https://one.example/', ''], ['https://news.example/', 'News'], ['http://two.example/', 'Other bookmarks']]);
assert.deepStrictEqual(c.folders.sort(), ['News', 'Other bookmarks']);
const ex = [{ url: 'https://one.example/', title: 'x', t: 1, folder: '' }];
assert.strictEqual(bm.merge(ex, c.items), 2); assert.strictEqual(ex.length, 3);

// passwords CSV
const rows = [{ origin: 'https://www.site.com', user: 'ann@x.com', pass: 'p"w,1\nz' }, { origin: 'https://b.org', user: '', pass: 'plain' }];
const text = csv.toCsv(rows);
assert.ok(text.startsWith('name,url,username,password,note\r\n'));
const parsed = csv.fromCsv(text);
assert.deepStrictEqual(parsed, [{ url: 'https://www.site.com', user: 'ann@x.com', pass: 'p"w,1\nz' }, { url: 'https://b.org', user: '', pass: 'plain' }]);
assert.deepStrictEqual(csv.fromCsv('url,username,password,httpRealm\nhttps://f.com,me,pw,\n'), [{ url: 'https://f.com', user: 'me', pass: 'pw' }]);
assert.deepStrictEqual(csv.fromCsv('nothing,here\n1,2\n'), []);
assert.deepStrictEqual(csv.fromCsv('name,url,username,password\nx,,u,p\ny,https://ok.com,u,\n'), []);
console.log('bookmarks+csv: all passed');
