#!/usr/bin/env node
// Seeds recycle_points from OpenStreetMap: every amenity=recycling in Malaysia.
//
//   node seed-recycle-points.cjs            dry run -- fetch, map, write osm-preview.json
//   node seed-recycle-points.cjs --write    also upsert into Firestore
//
// --write uses Application Default Credentials: GOOGLE_APPLICATION_CREDENTIALS
// pointing at a service-account key for ecosort-386b1, or `gcloud auth
// application-default login`. The Admin SDK bypasses firestore.rules, which is
// why seeded rows can be written as 'approved'.
//
// Re-running is safe: ids are stable ("osm_<type>_<id>") and each run
// overwrites the OSM-derived rows it finds, so a fix made in the Firebase
// console to an osm_ row is lost on the next run -- correct it on
// openstreetmap.org instead. Community rows are never touched.
//
// OSM data is ODbL: the app credits "© OpenStreetMap contributors" under the map.

const { writeFileSync } = require('node:fs');
const { geohashForLocation } = require('geofire-common');

const PROJECT_ID = 'ecosort-386b1';
const OVERPASS_URL = 'https://overpass-api.de/api/interpreter';
const QUERY = `[out:json][timeout:90];
area["ISO3166-1"="MY"][admin_level=2]->.my;
nwr["amenity"="recycling"](area.my);
out tags center;`;

// OSM recycling:* keys -> the app's category labels (model/WasteCategory.kt).
// Anything not listed here is ignored rather than guessed at.
const CATEGORY_TAGS = {
  paper: ['paper', 'cardboard', 'newspaper', 'magazines', 'paper_packaging', 'books'],
  plastic: ['plastic', 'plastic_bottles', 'plastic_packaging', 'plastic_bags', 'pet'],
  metal: ['cans', 'scrap_metal', 'aluminium', 'metal', 'tins'],
  glass: ['glass', 'glass_bottles'],
  e_waste: ['batteries', 'electrical_items', 'electrical_appliances', 'small_appliances',
            'mobile_phones', 'computers'],
};

function categoriesOf(tags) {
  return Object.entries(CATEGORY_TAGS)
    .filter(([, keys]) => keys.some(key => tags[`recycling:${key}`] === 'yes'))
    .map(([label]) => label)
    .sort();
}

function toDocument(element) {
  const tags = element.tags || {};
  const latitude = element.lat ?? element.center?.lat;
  const longitude = element.lon ?? element.center?.lon;
  if (typeof latitude !== 'number' || typeof longitude !== 'number') return null;
  const type = tags.recycling_type === 'centre' ? 'centre' : 'bin';
  const fallbackName = type === 'centre' ? 'Recycling centre' : 'Recycling bin';
  const name = (tags.name || tags['name:en'] || (tags.operator && `${tags.operator} recycling`) || fallbackName)
    .slice(0, 80);
  const note = [tags.opening_hours && `Hours: ${tags.opening_hours}`, tags.description]
    .filter(Boolean).join(' · ').slice(0, 280);
  return {
    id: `osm_${element.type}_${element.id}`,
    data: {
      name,
      latitude,
      longitude,
      // Same precision (10) as the app's GeoFireUtils.getGeoHashForLocation.
      geohash: geohashForLocation([latitude, longitude]),
      type,
      categories: categoriesOf(tags),
      status: 'approved',
      source: 'osm',
      note,
      osm_id: `${element.type}/${element.id}`,
    },
  };
}

// The public Overpass server sheds load with 429/504; a short backoff usually clears it.
async function fetchOsm(attempts = 4) {
  for (let attempt = 1; ; attempt++) {
    const response = await fetch(OVERPASS_URL, {
      method: 'POST',
      headers: { 'Content-Type': 'application/x-www-form-urlencoded', 'User-Agent': 'EcoSort-seed/1.0' },
      body: new URLSearchParams({ data: QUERY }),
    });
    if (response.ok) return (await response.json()).elements;
    if (attempt >= attempts || ![429, 502, 503, 504].includes(response.status)) {
      throw new Error(`Overpass answered ${response.status}`);
    }
    console.log(`Overpass answered ${response.status}; retrying (${attempt}/${attempts - 1})`);
    await new Promise(resolve => setTimeout(resolve, attempt * 15_000));
  }
}

async function upsert(documents) {
  const { initializeApp, applicationDefault } = require('firebase-admin/app');
  const { getFirestore } = require('firebase-admin/firestore');
  initializeApp({ credential: applicationDefault(), projectId: PROJECT_ID });
  const db = getFirestore();
  for (let i = 0; i < documents.length; i += 400) {
    const batch = db.batch();
    for (const { id, data } of documents.slice(i, i + 400)) {
      batch.set(db.doc(`recycle_points/${id}`), data);
    }
    await batch.commit();
    console.log(`wrote ${Math.min(i + 400, documents.length)} / ${documents.length}`);
  }
}

(async () => {
  const elements = await fetchOsm();
  const documents = elements.map(toDocument).filter(Boolean);
  writeFileSync('osm-preview.json', JSON.stringify(documents, null, 2));
  const byType = documents.reduce((acc, d) => ({ ...acc, [d.data.type]: (acc[d.data.type] || 0) + 1 }), {});
  const unlisted = documents.filter(d => d.data.categories.length === 0).length;
  console.log(`${documents.length} points from ${elements.length} OSM elements`, byType);
  console.log(`${unlisted} list no accepted streams; preview in osm-preview.json`);
  if (process.argv.includes('--write')) {
    await upsert(documents);
  } else {
    console.log('dry run: pass --write to upsert into Firestore');
  }
})().catch(error => { console.error(error.message); process.exit(1); });
