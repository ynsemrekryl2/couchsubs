// SPDX-License-Identifier: AGPL-3.0-only
// "Üstünü örtsün" örtüsünün yeri (tv-webos/app.js). Android TV katmanında HDMI'yı TV'nin kendi ekranı büyüterek
// (overscan) çizer; örtü İngilizce satırdan dar kalıp yazı yanlardan görünüyordu (#473).
// Çalıştırma: node --test scripts/tv-cover.test.js
'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const app = fs.readFileSync(path.join(__dirname, '..', 'tv-webos', 'app.js'), 'utf8');
const start = app.indexOf('  var COVER_PAD');
const end = app.indexOf('  function placeCover(');
assert.ok(start > 0 && end > start, 'örtü işlevleri bulunamadı');

function load(bodyClass, zoom) {
  const context = { document: { body: { className: bodyClass } } };
  vm.createContext(context);
  vm.runInContext(app.slice(start, end) + '\nthis.api = { screenBox, coverBounds, isOverlay, zoom: function (v) { overlayZoom = v; } };', context);
  if (zoom) context.api.zoom(zoom);
  return context.api;
}

// TV resmi %5 büyütünce satırın ekrandaki yeri.
function zoomed(box, zoom) {
  const at = (v) => 0.5 + (v - 0.5) * zoom;
  return { left: at(box.left), top: at(box.top), right: at(box.right), bottom: at(box.bottom) };
}

function covers(outer, inner) {
  return outer.left <= inner.left && outer.top <= inner.top && outer.right >= inner.right && outer.bottom >= inner.bottom;
}

const line = { left: 0.2, top: 0.86, right: 0.8, bottom: 0.92 };

const near = (a, b) => Math.abs(a - b) < 1e-9;

test('uygulama içinde örtü satırın kutusu ve küçük payı kadardır', () => {
  const api = load('band');
  assert.equal(api.isOverlay(), false);
  const bounds = api.coverBounds(line, false);
  // Pay: yanlarda genişliğin %0,6'sı, üstte ve altta yüksekliğin %0,3'ü (eskiden yanlarda %1,2, üstte %1, altta %0,8).
  assert.ok(near(bounds.left, 0.194) && near(bounds.right, 0.806), JSON.stringify(bounds));
  assert.ok(near(bounds.top, 0.857) && near(bounds.bottom, 0.923), JSON.stringify(bounds));
});

test('katmanda TV resmi büyütse de örtü İngilizce satırı kaplar (#473)', () => {
  const api = load('band overlay');
  assert.equal(api.isOverlay(), true);
  const bounds = api.coverBounds(line, true);
  assert.ok(covers(bounds, zoomed(line, 1.05)), JSON.stringify(bounds));
  // Uygulama içindeki hesap büyütülmüş satırı kaplamaz.
  const inApp = load('band').coverBounds(line, false);
  assert.ok(!covers(inApp, zoomed(line, 1.05)));
});

test('katmanda TV resmi büyütmese de örtü satırı yine kaplar', () => {
  const api = load('overlay');
  for (const box of [line, { left: 0.05, top: 0.05, right: 0.4, bottom: 0.1 }, { left: 0.45, top: 0.48, right: 0.55, bottom: 0.52 }]) {
    const bounds = api.coverBounds(box, true);
    assert.ok(covers(bounds, box), JSON.stringify({ box, bounds }));
  }
});

// GTA 6: altyazının (alt kenarı ~0,924) ~20 piksel altında görev satırı (~0,941) durur. Örtü satırın altına yalnız küçük pay
// kadar iner; eskiden uygulama içinde %1,2, katmanda büyütülmüş yerin %2,2 altına (~0,967) iniyordu.
test('örtü satırın altına yalnız küçük pay kadar iner (GTA 6 görev satırı açıkta kalır)', () => {
  const gta = { left: 0.303, top: 0.88, right: 0.697, bottom: 0.924 };
  const inApp = load('').coverBounds(gta, false);
  assert.ok(inApp.bottom <= gta.bottom + 0.003 + 1e-9 && inApp.bottom < 0.941, JSON.stringify(inApp));
  // Katman: büyütülmüş yerin altına da yalnız aynı pay.
  const overlay = load('overlay').coverBounds(gta, true);
  assert.ok(near(overlay.bottom, zoomed(gta, 1.05).bottom + 0.003), JSON.stringify(overlay));
});

// Ayarlar › "TV görüntüyü büyütüyor mu" (style.overlayZoom): bilinince katmanda yalnız satırın tek yeri örtülür. Bilinmezken
// örtü büyütülmüş yerin altına da iniyor, en küçük puntoda İngilizce satırın ~2,5 katı boyda kalıyordu (Android TV, GTA 6).
test('katmanda TV büyütmüyorsa örtü yalnız karedeki yeri, büyütüyorsa yalnız büyütülmüş yeri kaplar', () => {
  const gta = { left: 0.303, top: 0.88, right: 0.697, bottom: 0.904 };
  const none = load('overlay', 'none');
  const plain = none.coverBounds(gta, true);
  assert.deepEqual(JSON.parse(JSON.stringify(plain)), JSON.parse(JSON.stringify(load("").coverBounds(gta, false))));
  assert.deepEqual(JSON.parse(JSON.stringify(none.screenBox(gta, true))), gta);
  const big = load('overlay', 'zoomed');
  const z = zoomed(gta, 1.05);
  const bounds = big.coverBounds(gta, true);
  assert.ok(near(bounds.top, z.top - 0.003) && near(bounds.bottom, z.bottom + 0.003), JSON.stringify(bounds));
  assert.ok(near(bounds.left, z.left - 0.006) && near(bounds.right, z.right + 0.006), JSON.stringify(bounds));
  // Bilinmiyorsa (eski bilgisayar da göndermez) iki yer birlikte.
  const auto = load('overlay', 'auto').coverBounds(gta, true);
  assert.ok(covers(auto, gta) && covers(auto, z), JSON.stringify(auto));
});
