'use strict';
const fs = require('fs'); const path = require('path'); const { spawnSync } = require('child_process');
for (const f of fs.readdirSync(__dirname).filter((x) => x.endsWith('.test.js'))) {
  const r = spawnSync(process.execPath, [path.join(__dirname, f)], { stdio: 'inherit' });
  if (r.status !== 0) { console.error('FAILED: ' + f); process.exit(1); }
}
