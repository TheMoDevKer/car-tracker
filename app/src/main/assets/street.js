/* Offline reverse-geocode: the Persian name of the street under a
 * GPS fix, read straight from the vector tiles in the offline
 * PMTiles file — no network, no server.
 *
 * Loaded by livemap.html (as a global) and by the Node test
 * (as a module). Depends on the global Pbf (pbf.js).
 *
 * The MVT decoder below is the one proven in map.html's label
 * manager, including the planetiler quirk: this file stores the
 * feature id in field 1 and GeomType in field 3 (swapped vs the
 * MVT spec).
 */
(function (root) {
  'use strict';

  function zz(n) { return (n >> 1) ^ (-(n & 1)); }

  function decodeGeom(geom) {
    var coords = [], x = 0, y = 0, i = 0;
    while (i < geom.length) {
      var cmd = geom[i++], id = cmd & 0x7, count = cmd >> 3;
      if (id === 1 || id === 2) {
        for (var j = 0; j < count; j++) {
          x += zz(geom[i++]); y += zz(geom[i++]);
          coords.push([x, y]);
        }
      }
    }
    return coords;
  }

  function readValue(tag, v, pbf) {
    if (tag === 1) v.v = pbf.readString();
    else if (tag === 2) v.v = pbf.readFloat();
    else if (tag === 3) v.v = pbf.readDouble();
    else if (tag === 4) v.v = pbf.readVarint();
    else if (tag === 5) v.v = pbf.readVarint();
    else if (tag === 6) v.v = pbf.readSVarint();
    else if (tag === 7) v.v = pbf.readBoolean();
  }

  function readFeature(tag, feat, pbf) {
    if (tag === 1) feat.id = pbf.readVarint();
    else if (tag === 2) feat.tags = pbf.readPackedVarint();
    else if (tag === 3) feat.type = pbf.readVarint();
    else if (tag === 4) feat.geom = pbf.readPackedVarint();
  }

  // Allow-list for the current decodeMVT call (null = all layers).
  // Planetiler writes the layer name (field 1) before features
  // (field 2), so by the time tag 2 arrives the name is known.
  var decodeAllow = null;

  function readLayer(tag, layer, pbf) {
    if (tag === 15) layer.version = pbf.readVarint();
    else if (tag === 1) layer.name = pbf.readString();
    else if (tag === 5) layer.extent = pbf.readVarint();
    else if (tag === 3) layer.keys.push(pbf.readString());
    else if (tag === 4) {
      var v = {};
      pbf.readFields(readValue, v, pbf.readVarint() + pbf.pos);
      layer.values.push(v.v);
    } else if (tag === 2) {
      if (decodeAllow && layer.name && !decodeAllow[layer.name]) {
        // Layer not wanted by this caller: do not decode its
        // features. pos is left untouched, so readFields() skips
        // the field bytes for us. findNearestStreet only reads
        // transportation / transportation_name, so the thousands
        // of building polygons in a city tile are never decoded.
      } else {
        var feat = { type: 0, tags: [], geom: [], id: 0 };
        pbf.readFields(readFeature, feat, pbf.readVarint() + pbf.pos);
        feat.coords = decodeGeom(feat.geom);
        layer.features.push(feat);
      }
    }
  }

  function readTile(tag, layers, pbf) {
    if (tag === 3) {
      var layer = { name: '', extent: 4096, keys: [], values: [], features: [] };
      pbf.readFields(readLayer, layer, pbf.readVarint() + pbf.pos);
      for (var fi = 0; fi < layer.features.length; fi++) {
        var feat = layer.features[fi];
        var props = {};
        for (var i = 0; i < feat.tags.length; i += 2) {
          var k = layer.keys[feat.tags[i]];
          if (k !== undefined) props[k] = layer.values[feat.tags[i + 1]];
        }
        feat.properties = props;
      }
      if (layer.features.length) layers[layer.name] = layer;
    }
  }

  /** Decode one raw MVT tile (Uint8Array) into {layerName: layer}.
   * With an allow-list ({layerName: 1, ...}) only those layers get
   * their features decoded; without one everything is decoded. */
  function decodeMVT(buf, allow) {
    var PbfCtor = (typeof Pbf !== 'undefined') ? Pbf
      : (typeof require === 'function' ? require('./pbf.js') : null);
    var pbf = new PbfCtor(buf);
    var layers = {};
    decodeAllow = allow || null;
    try { pbf.readFields(readTile, layers, pbf.length); }
    finally { decodeAllow = null; }
    return layers;
  }

  function faName(p) {
    return (p && (p['name:fa'] || p.name || p.name_en || p.name_int)) || '';
  }

  function latLonToTile(lat, lon, z) {
    var n = Math.pow(2, z);
    var x = Math.floor((lon + 180) / 360 * n);
    var rad = lat * Math.PI / 180;
    var y = Math.floor((1 - Math.log(Math.tan(rad) + 1 / Math.cos(rad)) / Math.PI) / 2 * n);
    return [x, y];
  }

  function tilePixelToLatLng(z, x, y, px, py, extent) {
    var n = Math.pow(2, z);
    var lon = (x + px / extent) / n * 360 - 180;
    var latRad = Math.atan(Math.sinh(Math.PI * (1 - 2 * (y + py / extent) / n)));
    return [latRad * 180 / Math.PI, lon];
  }

  /** Distance from point P to segment AB, in tile pixels. */
  function pointSegDist(px, py, ax, ay, bx, by) {
    var dx = bx - ax, dy = by - ay;
    var len2 = dx * dx + dy * dy;
    var t = len2 > 0 ? ((px - ax) * dx + (py - ay) * dy) / len2 : 0;
    if (t < 0) t = 0; else if (t > 1) t = 1;
    var cx = ax + t * dx, cy = ay + t * dy;
    var ex = px - cx, ey = py - cy;
    return Math.sqrt(ex * ex + ey * ey);
  }

  /**
   * The named road nearest to (lat, lon) in already-decoded tile
   * layers, or null. Only LineString features (type 2) in the
   * transportation / transportation_name layers count, and only
   * within maxMeters — a road further away than that is not "the
   * street we are on". Tile pixels are Web Mercator: 1 tile px =
   * (156543.03392 * cos(lat) / 2^z) / 16 metres at tile zoom z
   * (extent 4096 over a 256 CSS px tile).
   */
  function findNearestStreet(layers, lat, lon, z, tx, ty, maxMeters) {
    if (!layers) return null;
    var ext = 4096;
    var n = Math.pow(2, z);
    // Fix position in tile-pixel space.
    var fx = ((lon + 180) / 360 * n - tx) * ext;
    var fy = ((1 - Math.log(Math.tan(lat * Math.PI / 180)
      + 1 / Math.cos(lat * Math.PI / 180)) / Math.PI) / 2 * n - ty) * ext;
    var mPerPx = 156543.03392 * Math.cos(lat * Math.PI / 180)
      / Math.pow(2, z) / 16;
    var best = null, bestD = maxMeters;
    // Road names live in the transportation_name layer in this
    // planetiler file (the transportation layer itself carries no
    // name key at all — verified in the Kerman tiles). The name
    // layer's geometry is the road centreline, so it measures the
    // same. transportation is kept as a fallback for other builds.
    // v1.7.11: same class rule as the Java snap — footpaths are
    // excluded and a service/minor road pays +10/+5 m, so a
    // boulevard fix is not named after its frontage lane (کندرو).
    var layerNames = ['transportation_name', 'transportation'];
    for (var li = 0; li < layerNames.length; li++) {
      var L = layers[layerNames[li]];
      if (!L) continue;
      for (var i = 0; i < L.features.length; i++) {
        var ft = L.features[i];
        if (ft.type !== 2) continue;
        var props = ft.properties || {};
        var cls = props['class'] || '';
        if (cls === 'path' || cls === 'pedestrian' || cls === 'footway'
            || cls === 'cycleway' || cls === 'steps') continue;
        var penalty = (cls === 'service' || cls === 'track') ? 10
          : (cls === 'minor' ? 5 : 0);
        var name = faName(props);
        if (!name) continue;
        var coords = ft.coords;
        if (!coords || coords.length < 2) continue;
        // Split into runs at MultiLineString jumps (a segment
        // longer than one tile edge is a jump between parts, not
        // real road — never measure across it).
        for (var ci = 1; ci < coords.length; ci++) {
          var ax = coords[ci - 1][0], ay = coords[ci - 1][1];
          var bx = coords[ci][0], by = coords[ci][1];
          var dx = bx - ax, dy = by - ay;
          if (Math.sqrt(dx * dx + dy * dy) > 4096) continue;
          var dPx = pointSegDist(fx, fy, ax, ay, bx, by);
          var dM = dPx * mPerPx;
          if (dM + penalty < bestD) { bestD = dM + penalty; best = name; }
        }
      }
    }
    return best;
  }

  var api = {
    decodeMVT: decodeMVT,
    faName: faName,
    latLonToTile: latLonToTile,
    tilePixelToLatLng: tilePixelToLatLng,
    findNearestStreet: findNearestStreet
  };

  root.StreetLookup = api;
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
})(typeof window !== 'undefined' ? window : this);
