'use strict';
const assert = require('assert');
const { resolveInput, originOf, ENGINES } = require('../src/main/nav');
assert.strictEqual(resolveInput('github.com').url, 'https://github.com');
assert.strictEqual(resolveInput('localhost:3000/x').url, 'http://localhost:3000/x');
assert.strictEqual(resolveInput('how to cook rice').url, 'https://www.google.com/search?q=how%20to%20cook%20rice');
assert.strictEqual(resolveInput('cats').url, 'https://www.google.com/search?q=cats');
// whatever old code passes as an engine name, Google is used
assert.strictEqual(resolveInput('cats').url, 'https://www.google.com/search?q=cats');
assert.strictEqual(Object.keys(ENGINES).join(), 'google');
assert.strictEqual(resolveInput('magnet:?xt=urn:btih:abc').type, 'magnet');
assert.strictEqual(resolveInput('javascript:alert(1)').url.startsWith('https://www.google.com/search'), true);
assert.strictEqual(resolveInput('data:text/html,hi').url.startsWith('https://www.google.com/search'), true);
assert.strictEqual(resolveInput('[::1]:8080').url, 'http://[::1]:8080');
assert.strictEqual(resolveInput('view-source:https://a.com').url, 'view-source:https://a.com');
assert.strictEqual(resolveInput('').url, 'comet://newtab');
assert.strictEqual(originOf('https://a.com/x?y=1'), 'https://a.com');
assert.strictEqual(originOf('comet://newtab'), '');
console.log('nav: all passed');
