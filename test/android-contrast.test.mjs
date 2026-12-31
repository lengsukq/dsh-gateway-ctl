// Guards the text that sits on the larger Tide glass surfaces. The values are
// read from the real Android resources, including alpha compositing.
import assert from 'node:assert/strict';
import fs from 'node:fs';
import test from 'node:test';

const root = new URL('../', import.meta.url);
const themes = {
  light: 'apps/android/app/src/main/res/values/colors.xml',
  dark: 'apps/android/app/src/main/res/values-night/colors.xml',
};

function load(relative) {
  const xml = fs.readFileSync(new URL(relative, root), 'utf8');
  return Object.fromEntries(
    [...xml.matchAll(/<color name="([^"]+)">([^<]+)<\/color>/g)].map((match) => [match[1], match[2]]),
  );
}

function rgba(value, resources, seen = new Set()) {
  let raw = value;
  while (raw.startsWith('@color/')) {
    const key = raw.slice('@color/'.length);
    assert.ok(!seen.has(key), `cycle while resolving ${value}`);
    seen.add(key);
    raw = resources[key];
  }
  const hex = raw.replace('#', '');
  const channels = hex.length === 8
    ? [hex.slice(2, 4), hex.slice(4, 6), hex.slice(6, 8), hex.slice(0, 2)]
    : [hex.slice(0, 2), hex.slice(2, 4), hex.slice(4, 6), 'FF'];
  const [r, g, b, a] = channels.map((channel) => parseInt(channel, 16));
  return { r, g, b, a: a / 255 };
}

function over(foreground, background) {
  const mix = (channel) => Math.round(foreground[channel] * foreground.a + background[channel] * (1 - foreground.a));
  return { r: mix('r'), g: mix('g'), b: mix('b'), a: 1 };
}

function luminance({ r, g, b }) {
  const linear = (value) => {
    const channel = value / 255;
    return channel <= 0.04045 ? channel / 12.92 : ((channel + 0.055) / 1.055) ** 2.4;
  };
  return 0.2126 * linear(r) + 0.7152 * linear(g) + 0.0722 * linear(b);
}

function contrast(first, second) {
  const [light, dark] = [luminance(first), luminance(second)].sort((a, b) => b - a);
  return (light + 0.05) / (dark + 0.05);
}

for (const [theme, file] of Object.entries(themes)) {
  test(`${theme} Tide tokens keep text and state contrast`, () => {
    const tokens = load(file);
    const color = (name) => rgba(tokens[name], tokens);
    const surface = (name) => over(color(name), color('page_background'));

    for (const [foreground, background, minimum] of [
      ['text_primary', 'page_background', 7],
      ['text_secondary', 'page_background', 4.5],
      ['on_brand', 'brand_fill', 4.5],
      ['brand', 'accent_soft', 4.5],
      ['status_warning', 'warning_soft', 4.5],
      ['status_connected', 'success_soft', 4.5],
      ['status_error', 'danger_soft', 4.5],
    ]) {
      assert.ok(contrast(color(foreground), color(background)) >= minimum,
        `${theme}: ${foreground} on ${background} below ${minimum}:1`);
    }

    for (const layer of ['card_top', 'card_bottom']) {
      const glass = surface(layer);
      assert.ok(contrast(color('text_primary'), glass) >= 7, `${theme}: primary on ${layer}`);
      assert.ok(contrast(color('text_secondary'), glass) >= 4.5, `${theme}: secondary on ${layer}`);
    }

    for (const hero of ['hero_start', 'hero_end']) {
      assert.ok(contrast(color('hero_text'), color(hero)) >= 4.5, `${theme}: hero text on ${hero}`);
      assert.ok(contrast(over(color('hero_text_secondary'), color(hero)), color(hero)) >= 4.5,
        `${theme}: hero secondary text on ${hero}`);
    }
  });
}
