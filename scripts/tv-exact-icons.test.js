// SPDX-License-Identifier: AGPL-3.0-only
// #1735 (TV uygulaması 0.9.138): yanına yazılan Türkçenin içindeki kumanda simgeleri (fillText, .icon) yerleşimde yer
// kaplar. Ölçü yalnız yazıyı ölçüyordu; GTA 6 tuş çubuğunun Türkçesi ("FOTOĞRAF STÜDYOSU ▢ SEÇ ✕ GERİ ○") ayrılan yerden
// geniş çizilip sağındaki İngilizcenin ("PHOTO STUDIO") üstüne biniyordu. Simge resmi çizimden sonra yüklenince de satır
// yeniden sığdırılır. Ölçüm sayfanın load olayından sonra (simgeler yüklenmiş) alınır.
// node --test scripts/tv-exact-icons.test.js — tarayıcı yolu: COUCHSUBS_TEST_BROWSER.
'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { spawnSync } = require('node:child_process');
const { pathToFileURL } = require('node:url');

const root = path.join(__dirname, '..', 'tv-webos');
const app = fs.readFileSync(path.join(root, 'app.js'), 'utf8');
const browser = [process.env.COUCHSUBS_TEST_BROWSER, process.env.CHROME_BIN,
  'C:/Program Files/Google/Chrome/Application/chrome.exe',
  'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe',
  '/usr/bin/google-chrome', '/usr/bin/chromium', '/usr/bin/chromium-browser',
  '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome'].find(p => p && fs.existsSync(p));

function slice(from, to) {
  const start = app.indexOf(from);
  const end = app.indexOf(to, start);
  assert.ok(start > 0 && end > start, 'TV işlevi bulunamadı: ' + from);
  return app.slice(start, end);
}

const W = 1920, H = 1080;
const px = (l, t, r, b) => ({ left: l / W, top: t / H, right: r / W, bottom: b / H });
// 1×1 kare simge (kumanda düğmesi gibi kareye yakın).
const PNG = 'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==';

function render(list) {
  const temp = fs.mkdtempSync(path.join(os.tmpdir(), 'couchsubs-icons-'));
  try {
    const html = `<!doctype html><meta charset="utf-8"><style>${fs.readFileSync(path.join(root, 'style.css'), 'utf8')}</style>
      <div id="regions" class="hidden"></div><div id="screen"></div><pre id="result"></pre><script>
      Object.defineProperty(window, 'innerWidth', { value: ${W} });
      Object.defineProperty(window, 'innerHeight', { value: ${H} });
      function $(id) { return document.getElementById(id); }
      function hideSubtitle() {}
      function resolveLayers() {}
      function avoidRegions() {}
      var diag = { regions: 0, big: 0 };
      var setApart = true;
      var fontBase = 46;
      ${app.indexOf('  var pageProbe = null;') >= 0 ? app.slice(app.indexOf('  var pageProbe = null;'), app.indexOf('\n  var server = null;')) : ''}
      ${slice('  function validBox(box)', '\n  //')}
      ${slice('  function fillText(el, text, icons)', '\n  //')}
      ${slice('  var screenTimer = null;', '\n  // --- Ek alanlar')}
      showScreen(${JSON.stringify(list)}, 20000);
      window.addEventListener('load', function () {
        var out = Array.from($('screen').children).map(function (el) {
          var b = el.getBoundingClientRect();
          var lines = Array.from(el.querySelectorAll('.exact-line')).map(function (row) {
            var range = document.createRange();
            range.selectNodeContents(row);
            var r = range.getBoundingClientRect();
            return { text: row.textContent, left: r.left, right: r.right, icons: row.querySelectorAll('img').length };
          });
          return { text: el.textContent, left: b.left, right: b.right, font: parseFloat(getComputedStyle(el).fontSize), lines: lines };
        });
        $('result').textContent = btoa(unescape(encodeURIComponent(JSON.stringify(out))));
      });
      </script>`;
    const file = path.join(temp, 'icons.html');
    fs.writeFileSync(file, html);
    const run = spawnSync(browser, ['--headless=new', '--disable-gpu', '--disable-background-networking', '--no-first-run',
      '--no-default-browser-check', '--hide-scrollbars', '--force-device-scale-factor=1', '--window-size=' + W + ',' + (H + 200),
      ...(process.platform === 'linux' ? ['--no-sandbox'] : []), '--user-data-dir=' + path.join(temp, 'profile'), '--dump-dom',
      pathToFileURL(file).href], { encoding: 'utf8', timeout: 30000, maxBuffer: 4 * 1024 * 1024, windowsHide: true });
    assert.equal(run.status, 0, String(run.error || run.stderr));
    const match = run.stdout.match(/<pre id="result">([A-Za-z0-9+/=]+)<\/pre>/);
    assert.ok(match, 'Tarayıcı ölçüm üretmedi: ' + run.stdout.slice(-1000));
    return JSON.parse(Buffer.from(match[1], 'base64').toString('utf8'));
  } finally {
    fs.rmSync(temp, { recursive: true, force: true });
  }
}

test('simgeli tuş çubuğu Türkçesi sağındaki İngilizceye binmez, boş alana uzar, küçülmez', { skip: !browser && 'tarayıcı yok' }, () => {
  // Özgün "PHOTO STUDIO ▢ SELECT ✕ BACK ○" 1500-1890; Türkçe solunda (spot 1110-1490, boş alan 760'a kadar).
  const text = 'FOTOĞRAF STÜDYOSU SEÇ GERİ';
  const bar = {
    text, box: px(1502, 1002, 1888, 1034), cover: px(1500, 1000, 1890, 1036), line: 36 / H, lineH: 36 / H,
    fg: '#FFFFFF', bg: '#202020', bgPat: true, weight: 700, upper: true, align: 'right',
    mode: 'beside', spot: px(1110, 1000, 1490, 1036), spotRoom: px(760, 1000, 1490, 1036),
    icons: [{ at: 17, src: PNG }, { at: 21, src: PNG }, { at: text.length, src: PNG }],
    surface: { background: '#202020', foreground: '#FFFFFF', flat: false },
    style: { align: 'right', bold: true, condensed: false, upper: true },
  };
  const drawn = render([bar]);
  assert.equal(drawn.length, 1);
  const el = drawn[0];
  assert.equal(el.lines.length, 1, 'tek satır');
  assert.equal(el.lines[0].icons, 3, 'simgeler çizilir');
  assert.ok(el.lines[0].right <= 1490 + 1, `Türkçe İngilizcenin (1500) üstüne binmez: ${el.lines[0].right}`);
  assert.ok(el.lines[0].left >= 760 - 1, `boş alanın dışına taşmaz: ${el.lines[0].left}`);
  assert.ok(Math.abs(el.font - 0.95 * 36) <= 0.5, `yer varken yazı küçülmez: ${el.font}`);
});

test('dar yerde simgeli Türkçe yüklenen simgelerle yeniden sığdırılır', { skip: !browser && 'tarayıcı yok' }, () => {
  const text = 'FOTOĞRAF STÜDYOSU SEÇ GERİ';
  const bar = {
    text, box: px(1502, 1002, 1888, 1034), cover: px(1500, 1000, 1890, 1036), line: 36 / H, lineH: 36 / H,
    fg: '#FFFFFF', bg: '#202020', bgPat: true, weight: 700, upper: true, align: 'right',
    mode: 'beside', spot: px(1110, 1000, 1490, 1036), spotRoom: px(1110, 1000, 1490, 1036),
    icons: [{ at: 17, src: PNG }, { at: 21, src: PNG }, { at: text.length, src: PNG }],
    surface: { background: '#202020', foreground: '#FFFFFF', flat: false },
    style: { align: 'right', bold: true, condensed: false, upper: true },
  };
  const el = render([bar])[0];
  assert.ok(el.lines[0].right <= 1490 + 1, `Türkçe İngilizcenin üstüne binmez: ${el.lines[0].right}`);
  assert.ok(el.lines[0].left >= 1110 - 1, `ayrılan yerde kalır: ${el.lines[0].left}`);
});
