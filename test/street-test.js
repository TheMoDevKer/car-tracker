/* Node test for street.js (offline reverse-geocode) against the
 * real kerman-z16.pmtiles. Run: node test/street-test.js
 * Requires the Kerman file at
 * ~/workspace/projects/gps-coords-android/offline-maps/kerman-z16.pmtiles
 * (SHA-256 536cb7a4…, the same file the app downloads). */
'use strict';
const fs = require('fs');
const path = require('path');

const ASSETS = path.join(__dirname, '..', 'app', 'src', 'main', 'assets');
const PMTILES = process.env.HOME
  + '/workspace/projects/gps-coords-android/offline-maps/kerman-z16.pmtiles';

// pbf.js is UMD: require works.
global.Pbf = require(path.join(ASSETS, 'pbf.js'));
// pmtiles.js is a browser bundle (var pmtiles = ...); eval it and
// take the variable. street.js is UMD too.
const pmtilesSrc = fs.readFileSync(path.join(ASSETS, 'pmtiles.js'), 'utf8');
const pmtiles = eval(pmtilesSrc + '\n;pmtiles;'); // eslint-disable-line no-eval
const Street = require(path.join(ASSETS, 'street.js'));

let checks = 0;
function check(ok, msg) {
  checks++;
  if (!ok) throw new Error('FAIL: ' + msg);
  console.log('ok: ' + msg);
}

class NodeSource {
  constructor(file) { this.file = file; this.fd = fs.openSync(file, 'r'); }
  getKey() { return this.file; }
  setHeaders() {}
  async getBytes(offset, length) {
    const buf = Buffer.alloc(length);
    fs.readSync(this.fd, buf, 0, length, offset);
    // Return a copy whose byteOffset is 0, so .data is exact.
    const ab = buf.buffer.slice(buf.byteOffset, buf.byteOffset + buf.byteLength);
    return { data: ab };
  }
}

async function main() {
  const pm = new pmtiles.PMTiles(new NodeSource(PMTILES));
  const header = await pm.getHeader();
  check(header.tileType === 1, 'tile type is mvt, got ' + header.tileType);
  check(header.maxZoom === 16, 'max zoom 16, got ' + header.maxZoom);
  console.log('bounds:', JSON.stringify(header.bounds));

  // A z16 tile over central Kerman city.
  const Z = 16;
  const lat0 = 30.283, lon0 = 57.083;
  const [tx, ty] = Street.latLonToTile(lat0, lon0, Z);
  const resp = await pm.getZxy(Z, tx, ty);
  check(resp && resp.data && resp.data.byteLength > 100,
    'tile ' + Z + '/' + tx + '/' + ty + ' has data (' +
    (resp && resp.data ? resp.data.byteLength : 0) + ' bytes)');
  const layers = Street.decodeMVT(new Uint8Array(resp.data));
  check(!!layers.transportation_name, 'transportation_name layer present');
  const roads = layers.transportation_name.features.filter(
    (f) => f.type === 2 && Street.faName(f.properties || ''));
  check(roads.length > 0, 'named roads in tile: ' + roads.length);
  console.log('sample roads:', roads.slice(0, 5).map(
    (f) => Street.faName(f.properties)).join(' | '));

  // Take the LONGEST named road's midpoint as the test fix and
  // assert the lookup returns that road's name.
  const road = roads.slice().sort(
    (a, b) => b.coords.length - a.coords.length)[0];
  const want = Street.faName(road.properties);
  const mid = road.coords[Math.floor(road.coords.length / 2)];
  const [fixLat, fixLon] = Street.tilePixelToLatLng(Z, tx, ty, mid[0], mid[1], 4096);
  const got = Street.findNearestStreet(layers, fixLat, fixLon, Z, tx, ty, 60);
  check(got === want, 'midpoint of "' + want + '" resolves to "' + got + '"');

  // A fix ~7 m off the road (diagonal) still resolves.
  const off = Street.tilePixelToLatLng(Z, tx, ty, mid[0] + 40, mid[1] + 40, 4096);
  const got2 = Street.findNearestStreet(layers, off[0], off[1], Z, tx, ty, 60);
  check(got2 === want, '~7 m off the road still resolves to "' + got2 + '"');

  // Allow-listed decode (v1.7.8): only road layers are decoded,
  // so the building layer is absent - but the street lookup still
  // resolves to the same road.
  const roadLayers = Street.decodeMVT(new Uint8Array(resp.data),
    { transportation: 1, transportation_name: 1 });
  check(!!roadLayers.transportation_name, 'allow-list keeps transportation_name');
  check(!roadLayers.building, 'allow-list drops the building layer');
  check(!roadLayers.place, 'allow-list drops the place layer');
  const got3 = Street.findNearestStreet(roadLayers, fixLat, fixLon, Z, tx, ty, 60);
  check(got3 === want, 'allow-listed decode still resolves to "' + got3 + '"');

  // An empty tile (desert east of Kerman) has no named road nearby.
  const [ex, ey] = Street.latLonToTile(30.35, 57.60, Z);
  const eresp = await pm.getZxy(Z, ex, ey);
  let ename = null;
  if (eresp && eresp.data && eresp.data.byteLength > 100) {
    const elayers = Street.decodeMVT(new Uint8Array(eresp.data));
    ename = Street.findNearestStreet(elayers, 30.35, 57.60, Z, ex, ey, 60);
  }
  check(ename === null, 'empty area resolves to null, got ' + JSON.stringify(ename));

  console.log('street-test: ' + checks + ' checks passed');
}

main().catch((e) => { console.error(e); process.exit(1); });
