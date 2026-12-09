'use strict';
// `node --test tools/bridge-tests/` hands this directory to Node as a single module on Node 22+,
// which loads this file: it runs every *.test.js here. (Node 20 finds *.test.js by itself and
// never loads this file.)
const fs = require('node:fs');
const path = require('node:path');

for (const file of fs.readdirSync(__dirname).sort()) {
  if (file.endsWith('.test.js')) require(path.join(__dirname, file));
}
