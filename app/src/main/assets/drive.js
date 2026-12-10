/* drive.js — pure helpers for the driving-mode panel (v1.7.1).
 *
 * - Solar Hijri (Jalali) dates: the jalaali-js algorithm, ported
 *   from Coords.java (same breaks table, same arithmetic) so the
 *   panel date always agrees with the trip dates.
 * - destPoint / metersPerPixel: the navigation-style follow target
 *   (a point ahead of the car along its heading).
 *
 * UMD: in the app it loads as <script src="drive.js"> and exposes
 * window.Drive; in node, require() returns the same object, so
 * test/drive-panel-test.js can check it directly.
 */
(function (root, factory) {
  if (typeof module !== 'undefined' && module.exports) module.exports = factory();
  else root.Drive = factory();
})(typeof self !== 'undefined' ? self : this, function () {
  'use strict';

  // Solar Hijri (Jalali) dates — jalaali-js algorithm (breaks table).
  var BREAKS = [-61, 9, 38, 199, 426, 686, 756, 818,
    1111, 1181, 1210, 1635, 2060, 2097, 2192, 2262, 2324, 2394, 2456, 3178];

  // Java / and % truncate toward zero; Math.trunc and JS % do the same.
  function jdiv(a, b) { return Math.trunc(a / b); }
  function jmod(a, b) { return a % b; }

  function jalCal(jy) {
    var bl = BREAKS.length;
    var gy = jy + 621;
    var leapJ = -14;
    var jp = BREAKS[0];
    var jm = 0, jump = 0;
    for (var i = 1; i < bl; i++) {
      jm = BREAKS[i];
      jump = jm - jp;
      if (jy < jm) break;
      leapJ += jdiv(jump, 33) * 8 + jdiv(jmod(jump, 33), 4);
      jp = jm;
    }
    var n = jy - jp;
    leapJ += jdiv(n, 33) * 8 + jdiv(jmod(n, 33) + 3, 4);
    if (jmod(jump, 33) === 4 && jump - n === 4) leapJ += 1;
    var leapG = jdiv(gy, 4) - jdiv((jdiv(gy, 100) + 1) * 3, 4) - 150;
    var march = 20 + leapJ - leapG;
    if (jump - n < 6) n = n - jump + jdiv(jump + 4, 33) * 33;
    var leap = jmod(jmod(n + 1, 33) - 1, 4);
    if (leap === -1) leap = 4;
    return { leap: leap, gy: gy, march: march };
  }

  function g2d(gy, gm, gd) {
    var d = jdiv((gy + jdiv(gm - 8, 6) + 100100) * 1461, 4)
      + jdiv(153 * jmod(gm + 9, 12) + 2, 5)
      + gd - 34840408;
    d = d - jdiv(jdiv(gy + 100100 + jdiv(gm - 8, 6), 100) * 3, 4) + 752;
    return d;
  }

  function d2g(jdn) {
    var j = 4 * jdn + 139361631;
    j = j + jdiv(jdiv(4 * jdn + 183187720, 146097) * 3, 4) * 4 - 3908;
    var i = jdiv(jmod(j, 1461), 4) * 5 + 308;
    var gd = jdiv(jmod(i, 153), 5) + 1;
    var gm = jmod(jdiv(i, 153), 12) + 1;
    var gy = jdiv(j, 1461) - 100100 + jdiv(8 - gm, 6);
    return [gy, gm, gd];
  }

  /** Gregorian date -> [jalali year, month, day]. */
  function gregorianToJalali(gy, gm, gd) {
    var jdn = g2d(gy, gm, gd);
    var gy2 = d2g(jdn)[0];
    var jy = gy2 - 621;
    var r = jalCal(jy);
    var jdn1f = g2d(gy2, 3, r.march);
    var k = jdn - jdn1f;
    var jm, jd;
    if (k >= 0) {
      if (k <= 185) {
        jm = 1 + jdiv(k, 31);
        jd = jmod(k, 31) + 1;
        return [jy, jm, jd];
      }
      k -= 186;
    } else {
      jy -= 1;
      k += 179;
      if (r.leap === 1) k += 1;
    }
    jm = 7 + jdiv(k, 30);
    jd = jmod(k, 30) + 1;
    return [jy, jm, jd];
  }

  var JALALI_MONTHS = ['فروردین', 'اردیبهشت', 'خرداد', 'تیر', 'مرداد', 'شهریور',
    'مهر', 'آبان', 'آذر', 'دی', 'بهمن', 'اسفند'];

  /** Weekday names, indexed by Date.getDay() (0 = Sunday).
     (v1.10.21) the panel date shows the weekday too. */
  var JALALI_WEEKDAYS = ['یکشنبه', 'دوشنبه', 'سه‌شنبه', 'چهارشنبه',
    'پنجشنبه', 'جمعه', 'شنبه'];

  function faDigits(s) {
    return String(s).replace(/[0-9]/g, function (d) { return '۰۱۲۳۴۵۶۷۸۹'[d]; });
  }

  /** A Date -> "پنجشنبه ۵ آذر ۱۴۰۵" (weekday + Persian
     digits + month name). The Jalali weekday is the same
     as the Gregorian weekday, so getDay() maps directly. */
  function formatJalaliPanel(date) {
    var j = gregorianToJalali(date.getFullYear(), date.getMonth() + 1, date.getDate());
    return JALALI_WEEKDAYS[date.getDay()] + ' ' + faDigits(j[2]) + ' ' + JALALI_MONTHS[j[1] - 1] + ' ' + faDigits(j[0]);
  }

  /** Meters per screen pixel at a latitude and zoom (Web Mercator). */
  function metersPerPixel(lat, zoom) {
    return 156543.03392 * Math.cos(lat * Math.PI / 180) / Math.pow(2, zoom);
  }

  /** Destination point: [lat, lon] distM meters from (lat, lon)
   *  along bearingDeg (0 = north, 90 = east). */
  function destPoint(lat, lon, bearingDeg, distM) {
    var R = 6371008.8;
    var d = distM / R;
    var brng = bearingDeg * Math.PI / 180;
    var lat1 = lat * Math.PI / 180;
    var lon1 = lon * Math.PI / 180;
    var lat2 = Math.asin(Math.sin(lat1) * Math.cos(d)
      + Math.cos(lat1) * Math.sin(d) * Math.cos(brng));
    var lon2 = lon1 + Math.atan2(Math.sin(brng) * Math.sin(d) * Math.cos(lat1),
      Math.cos(d) - Math.sin(lat1) * Math.sin(lat2));
    var lon2deg = lon2 * 180 / Math.PI;
    lon2deg = ((lon2deg + 540) % 360) - 180;
    return [lat2 * 180 / Math.PI, lon2deg];
  }

  return {
    gregorianToJalali: gregorianToJalali,
    formatJalaliPanel: formatJalaliPanel,
    metersPerPixel: metersPerPixel,
    destPoint: destPoint
  };
});
