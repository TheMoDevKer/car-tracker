/* Node test for drive.js (driving-mode panel helpers).
 * Run: node test/drive-panel-test.js
 * drive.js is UMD, so require() works directly. */
'use strict';
const path = require('path');
const Drive = require(path.join(__dirname, '..', 'app', 'src', 'main', 'assets', 'drive.js'));

let checks = 0;
function check(ok, msg) {
  checks++;
  if (!ok) throw new Error('FAIL: ' + msg);
  console.log('ok: ' + msg);
}
function eq(a, b) { return JSON.stringify(a) === JSON.stringify(b); }
function near(a, b, eps) { return Math.abs(a - b) <= eps; }

// Jalali conversions (anchors: 21 Mar 2026 = 1 Farvardin 1405;
// 18 Nov 2026 = 27 Aban 1405).
check(eq(Drive.gregorianToJalali(2026, 11, 18), [1405, 8, 27]), '2026-11-18 -> 1405/8/27');
check(eq(Drive.gregorianToJalali(2026, 3, 21), [1405, 1, 1]), '2026-03-21 -> 1405/1/1 (Nowruz)');
check(eq(Drive.gregorianToJalali(2026, 1, 1), [1404, 10, 11]), '2026-01-01 -> 1404/10/11');
check(eq(Drive.gregorianToJalali(2025, 12, 22), [1404, 10, 1]), '2025-12-22 -> 1404/10/1');
check(eq(Drive.gregorianToJalali(2025, 3, 21), [1404, 1, 1]), '2025-03-21 -> 1404/1/1');
check(eq(Drive.gregorianToJalali(2024, 3, 20), [1403, 1, 1]), '2024-03-20 -> 1403/1/1');
check(eq(Drive.gregorianToJalali(2026, 11, 19), [1405, 8, 28]), '2026-11-19 -> 1405/8/28');
check(Drive.formatJalaliPanel(new Date(2026, 10, 18)) === 'چهارشنبه ۲۷ آبان ۱۴۰۵',
  'panel date 2026-11-18 -> چهارشنبه ۲۷ آبان ۱۴۰۵');
check(Drive.formatJalaliPanel(new Date(2026, 2, 21)) === 'شنبه ۱ فروردین ۱۴۰۵',
  'panel date 2026-03-21 -> شنبه ۱ فروردین ۱۴۰۵');
// (v1.10.21) weekday coverage: Thu 26 Nov, Fri 27 Nov,
// Sat 28 Nov 2026, and Nowruz (Sat 21 Mar 2026).
check(Drive.formatJalaliPanel(new Date(2026, 10, 26)) === 'پنجشنبه ۵ آذر ۱۴۰۵',
  'panel date 2026-11-26 -> پنجشنبه ۵ آذر ۱۴۰۵');
check(Drive.formatJalaliPanel(new Date(2026, 10, 27)) === 'جمعه ۶ آذر ۱۴۰۵',
  'panel date 2026-11-27 -> جمعه ۶ آذر ۱۴۰۵');
check(Drive.formatJalaliPanel(new Date(2026, 10, 28)) === 'شنبه ۷ آذر ۱۴۰۵',
  'panel date 2026-11-28 -> شنبه ۷ آذر ۱۴۰۵');
check(Drive.formatJalaliPanel(new Date(2026, 2, 21)) === 'شنبه ۱ فروردین ۱۴۰۵',
  'panel date 2026-03-21 -> شنبه ۱ فروردین ۱۴۰۵ (weekday)');

// Destination point (from Kerman, 30N 57E).
var east = Drive.destPoint(30.0, 57.0, 90, 1000);
check(near(east[0], 30.0, 1e-4) && near(east[1], 57.01037, 1e-4),
  'dest east 1000 m from (30,57)');
var north = Drive.destPoint(30.0, 57.0, 0, 1000);
check(near(north[0], 30.00899, 1e-4) && near(north[1], 57.0, 1e-4),
  'dest north 1000 m from (30,57)');
var zero = Drive.destPoint(30.0, 57.0, 123, 0);
check(near(zero[0], 30.0, 1e-9) && near(zero[1], 57.0, 1e-9),
  'dest 0 m returns the same point');

// Meters per pixel: z16 at lat 30 is ~2.07 m/px.
check(near(Drive.metersPerPixel(30.0, 16), 2.07, 0.01), 'mpp lat 30 z16 ~ 2.07');
check(near(Drive.metersPerPixel(0.0, 0), 156543.03, 0.01), 'mpp equator z0 ~ 156543');

console.log('drive-panel-test: ' + checks + ' checks passed');
