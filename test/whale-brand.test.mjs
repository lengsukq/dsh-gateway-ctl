// One Tide character, everywhere. Android's VectorDrawable, the DSH plugin
// mark and the gateway's login page must keep using the canonical artwork.
import assert from 'node:assert/strict';
import fs from 'node:fs';
import test from 'node:test';

const read = (path) => fs.readFileSync(new URL(`../${path}`, import.meta.url), 'utf8');
const design = read('apps/android/design/whale-girl.svg');
const vector = read('apps/android/app/src/main/res/drawable/whale_avatar.xml');
const plugin = read('lib/client.js');
const gateway = read('gateway/gateway.mjs');

const normalize = (value) => value.replace(/[^A-Za-z0-9.#-]+/g, '');

const designPaths = [...design.matchAll(/<path[^>]*?\bd="([^"]+)"/g)].map((match) => match[1]);
const vectorPaths = [...vector.matchAll(/android:pathData="([^"]+)"/g)].map((match) => match[1]);
const vectorPathSet = new Set(vectorPaths.map(normalize));

test('Android whale-girl vector is derived from the canonical design', () => {
  assert.ok(designPaths.length >= 30, 'canonical design lost its path data');
  assert.equal(vectorPaths.length, designPaths.length);
  for (const path of designPaths) {
    assert.ok(vectorPathSet.has(normalize(path)), `missing design path in whale_avatar.xml: ${path.slice(0, 36)}`);
  }
  assert.match(read('apps/android/app/src/main/res/drawable/ic_launcher_foreground.xml'),
    /@drawable\/whale_avatar/);
  assert.match(read('apps/android/app/src/main/res/drawable/ic_launcher.xml'),
    /@drawable\/whale_avatar/);
  assert.equal(read('apps/android/dist/whale-avatar.svg'), design);
});

test('plugin and gateway marks both embed the same canonical design', () => {
  const inner = design.slice(design.indexOf('>', design.indexOf('<svg')) + 1, design.lastIndexOf('</svg>')).trim();
  const canonical = inner
    .replaceAll('id="ocean"', 'id="dshGwOcean"')
    .replaceAll('id="tress"', 'id="dshGwTress"')
    .replaceAll('id="iris"', 'id="dshGwIris"')
    .replaceAll('id="skin"', 'id="dshGwSkin"')
    .replaceAll('url(#ocean)', 'url(#dshGwOcean)')
    .replaceAll('url(#tress)', 'url(#dshGwTress)')
    .replaceAll('url(#iris)', 'url(#dshGwIris)')
    .replaceAll('url(#skin)', 'url(#dshGwSkin)');

  assert.match(plugin, /const WHALE_GIRL_ART = `/);
  assert.ok(plugin.includes(canonical), 'plugin mark drifted from the canonical whale-girl design');
  assert.ok(gateway.includes(canonical), 'gateway login page mark drifted from the canonical design');
});
