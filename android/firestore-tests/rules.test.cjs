const { before, after, test } = require('node:test');
const { readFileSync } = require('node:fs');
const { initializeTestEnvironment, assertSucceeds, assertFails } = require('@firebase/rules-unit-testing');
const { doc, setDoc, getDoc, getDocs, collection, query, orderBy, where, limit } = require('firebase/firestore');

let env;
const dailyQuizScore = (uid, points = 80) => ({
  user_id: uid, display_name: 'Test Player', score: points, correct_count: 4,
  total_questions: 5, achieved_at_ms: Date.parse('2026-09-29T10:00:00Z'), date_key: '2026-09-29',
});
before(async () => {
  env = await initializeTestEnvironment({
    projectId: 'demo-ecosort',
    firestore: { host: '127.0.0.1', port: 8080, rules: readFileSync('../firestore.rules', 'utf8') },
  });
  await env.withSecurityRulesDisabled(async context => {
    const db = context.firestore();
    await setDoc(doc(db, 'daily_quiz/2026-09-29'), {
      questions: [
        { id: 'q1', image_url: 'https://example.com/q1.jpg', category: 'plastic',
          bounding_box: { left: 0.1, top: 0.1, right: 0.9, bottom: 0.9 } },
      ],
    });
    await setDoc(doc(db, 'daily_quiz_leaderboard/2026-09-29_alice'), dailyQuizScore('alice'));
    await setDoc(doc(db, 'users/alice/profile/state'), { accumulated_xp: 100 });
    await setDoc(doc(db, 'recycle_points/osm_node_1'), {
      name: 'Recycling centre', latitude: 3.07, longitude: 101.60, geohash: 'w2832pkabc',
      type: 'centre', categories: ['paper'], status: 'approved', source: 'osm', note: '',
    });
    await setDoc(doc(db, 'recycle_points/alice_pending'), {
      name: 'Alice spot', latitude: 3.06, longitude: 101.60, geohash: 'w281rvzabc',
      type: 'bin', categories: ['glass'], status: 'pending', source: 'community', note: '',
      created_by: 'alice',
    });
  });
});
after(async () => { await env?.cleanup(); });

test('anyone can read the published daily quiz, signed in or not', async () => {
  const signedOut = env.unauthenticatedContext().firestore();
  await assertSucceeds(getDoc(doc(signedOut, 'daily_quiz/2026-09-29')));
  const guest = env.authenticatedContext('guest', { firebase: { sign_in_provider: 'anonymous' } }).firestore();
  await assertSucceeds(getDoc(doc(guest, 'daily_quiz/2026-09-29')));
});
test('no client, however authenticated, can write the daily quiz', async () => {
  const alice = env.authenticatedContext('alice').firestore();
  await assertFails(setDoc(doc(alice, 'daily_quiz/2026-09-29'), { questions: [] }));
});
test('signed-in players can read todays leaderboard', async () => {
  const bob = env.authenticatedContext('bob').firestore();
  await assertSucceeds(getDocs(query(collection(bob, 'daily_quiz_leaderboard'),
    where('date_key', '==', '2026-09-29'), orderBy('score', 'desc'), limit(50))));
});
test('signed-out guests can read the leaderboard but cannot post to it', async () => {
  const db = env.unauthenticatedContext().firestore();
  await assertSucceeds(getDoc(doc(db, 'daily_quiz_leaderboard/2026-09-29_alice')));
  await assertSucceeds(getDocs(query(collection(db, 'daily_quiz_leaderboard'),
    where('date_key', '==', '2026-09-29'), orderBy('score', 'desc'), limit(50))));
  await assertFails(getDocs(collection(db, 'daily_quiz_leaderboard')));
  await assertFails(setDoc(doc(db, 'daily_quiz_leaderboard/2026-09-29_guest'), dailyQuizScore('guest')));
});
test('unbounded and oversized leaderboard queries are denied', async () => {
  const bob = env.authenticatedContext('bob').firestore();
  await assertFails(getDocs(collection(bob, 'daily_quiz_leaderboard')));
  // 350 is the Weekly ranking's own query, the largest the app sends.
  await assertSucceeds(getDocs(query(collection(bob, 'daily_quiz_leaderboard'), limit(350))));
  await assertFails(getDocs(query(collection(bob, 'daily_quiz_leaderboard'), limit(351))));
});
test('owners can read and write all current private sync paths', async () => {
  const db = env.authenticatedContext('alice').firestore();
  for (const path of ['profile/state', 'scan_history/1', 'daily_stats/2026-09-29']) {
    await assertSucceeds(setDoc(doc(db, `users/alice/${path}`), { value: 1 }));
    await assertSucceeds(getDoc(doc(db, `users/alice/${path}`)));
  }
});
// The three requests a History restore and a deleted scan make (FirestoreSyncApi).
test('owners can list their newest scans, find one by timestamp, and delete it', async () => {
  const db = env.authenticatedContext('alice').firestore();
  const scans = collection(db, 'users/alice/scan_history');
  await assertSucceeds(setDoc(doc(scans, '1773115200000-plastic_bottle-3f69d4fe'),
    { label: 'plastic_bottle', captured_at_ms: 1773115200000, confidence: 0.9134 }));
  await assertSucceeds(getDocs(query(scans, orderBy('captured_at_ms', 'desc'), limit(500))));
  await assertSucceeds(getDocs(query(scans, where('captured_at_ms', '==', 1773115200000))));
  await assertSucceeds(deleteDoc(doc(scans, '1773115200000-plastic_bottle-3f69d4fe')));
  const bob = env.authenticatedContext('bob').firestore();
  await assertFails(getDocs(query(collection(bob, 'users/alice/scan_history'),
    orderBy('captured_at_ms', 'desc'), limit(500))));
});
test('other users cannot read or write private data', async () => {
  const db = env.authenticatedContext('bob').firestore();
  await assertFails(getDoc(doc(db, 'users/alice/profile/state')));
  await assertFails(setDoc(doc(db, 'users/alice/profile/state'), { value: 2 }));
});
test('players can only submit their own row, keyed by date and uid', async () => {
  const bob = env.authenticatedContext('bob').firestore();
  await assertSucceeds(setDoc(doc(bob, 'daily_quiz_leaderboard/2026-09-29_bob'), dailyQuizScore('bob', 60)));
  // A re-played run may only raise the day's row. The gate is enforced here,
  // not just in the client that anticipates it: a lower score is denied, and
  // so is an equal one, which keeps the earlier achieved_at_ms.
  await assertFails(setDoc(doc(bob, 'daily_quiz_leaderboard/2026-09-29_bob'), dailyQuizScore('bob', 20)));
  await assertFails(setDoc(doc(bob, 'daily_quiz_leaderboard/2026-09-29_bob'), dailyQuizScore('bob', 60)));
  await assertSucceeds(setDoc(doc(bob, 'daily_quiz_leaderboard/2026-09-29_bob'), dailyQuizScore('bob', 80)));
});
test('clients cannot write another players score', async () => {
  const bob = env.authenticatedContext('bob').firestore();
  await assertFails(setDoc(doc(bob, 'daily_quiz_leaderboard/2026-09-29_alice'), dailyQuizScore('alice', 999)));
});
test('a document id that does not match its own date_key and user_id is denied', async () => {
  const bob = env.authenticatedContext('bob').firestore();
  await assertFails(setDoc(doc(bob, 'daily_quiz_leaderboard/wrong-id'), dailyQuizScore('bob')));
});
test('malformed, impersonated, and incomplete score rows are denied', async () => {
  const alice = env.authenticatedContext('alice').firestore();
  await assertFails(setDoc(doc(alice, 'daily_quiz_leaderboard/2026-09-29_alice'), { ...dailyQuizScore('alice'), user_id: 'bob' }));
  await assertFails(setDoc(doc(alice, 'daily_quiz_leaderboard/2026-09-29_alice'), { ...dailyQuizScore('alice'), score: '999' }));
  await assertFails(setDoc(doc(alice, 'daily_quiz_leaderboard/2026-09-29_alice'), { ...dailyQuizScore('alice'), secret: 'extra' }));
  const { date_key, ...withoutDateKey } = dailyQuizScore('alice');
  await assertFails(setDoc(doc(alice, 'daily_quiz_leaderboard/2026-09-29_alice'), withoutDateKey));
});
test('unmatched collections remain inaccessible', async () => {
  const db = env.authenticatedContext('alice').firestore();
  await assertFails(setDoc(doc(db, 'other/data'), { value: 1 }));
});

// --- recycle_points (ui/map/) -------------------------------------------------
const { serverTimestamp, updateDoc, deleteDoc } = require('firebase/firestore');

const submission = (uid, overrides = {}) => ({
  name: 'Block B lobby bins', latitude: 3.0640, longitude: 101.6007, geohash: 'w281rvzxyz',
  type: 'bin', categories: ['paper', 'plastic'], status: 'approved', source: 'community',
  note: '', created_by: uid, created_at: serverTimestamp(), ...overrides,
});
const password = { firebase: { sign_in_provider: 'password' } };
const anonymous = { firebase: { sign_in_provider: 'anonymous' } };


test('anyone, signed in or not, can read and range-query approved recycle points', async () => {
  const signedOut = env.unauthenticatedContext().firestore();
  await assertSucceeds(getDoc(doc(signedOut, 'recycle_points/osm_node_1')));
  await assertSucceeds(getDocs(query(collection(signedOut, 'recycle_points'),
    where('status', '==', 'approved'), orderBy('geohash'), limit(200))));
});
test('a recycle point query that could return pending rows, or is unbounded, is denied', async () => {
  const bob = env.authenticatedContext('bob', password).firestore();
  await assertFails(getDocs(query(collection(bob, 'recycle_points'), limit(200))));
  await assertFails(getDocs(query(collection(bob, 'recycle_points'), where('status', '==', 'approved'))));
  await assertFails(getDocs(query(collection(bob, 'recycle_points'),
    where('status', '==', 'approved'), limit(201))));
});
// A point a moderator set back to 'pending' in the console to hide it.
test('a pending point is visible to its author and nobody else', async () => {
  const alice = env.authenticatedContext('alice', password).firestore();
  await assertSucceeds(getDoc(doc(alice, 'recycle_points/alice_pending')));
  await assertSucceeds(getDocs(query(collection(alice, 'recycle_points'),
    where('created_by', '==', 'alice'), limit(200))));
  const bob = env.authenticatedContext('bob', password).firestore();
  await assertFails(getDoc(doc(bob, 'recycle_points/alice_pending')));
  await assertFails(getDocs(query(collection(bob, 'recycle_points'),
    where('created_by', '==', 'alice'), limit(200))));
  await assertFails(getDoc(doc(env.unauthenticatedContext().firestore(), 'recycle_points/alice_pending')));
});
test('a signed-in account can submit a community point that everyone sees at once', async () => {
  const bob = env.authenticatedContext('bob', password).firestore();
  await assertSucceeds(setDoc(doc(bob, 'recycle_points/bob_new'), submission('bob')));
  await assertSucceeds(getDoc(doc(env.unauthenticatedContext().firestore(), 'recycle_points/bob_new')));
});
test('guests, anonymous sessions and impersonators cannot submit points', async () => {
  await assertFails(setDoc(doc(env.unauthenticatedContext().firestore(), 'recycle_points/x1'), submission('nobody')));
  const anon = env.authenticatedContext('anon', anonymous).firestore();
  await assertFails(setDoc(doc(anon, 'recycle_points/x2'), submission('anon')));
  const bob = env.authenticatedContext('bob', password).firestore();
  await assertFails(setDoc(doc(bob, 'recycle_points/x3'), submission('alice')));
});
test('a submission cannot be filed hidden or break the field contract', async () => {
  const bob = env.authenticatedContext('bob', password).firestore();
  const bad = [
    { status: 'pending' },
    { source: 'osm' },
    { type: 'landfill' },
    { categories: [] },
    { categories: ['organic'] },
    { name: '' },
    { name: 'x'.repeat(81) },
    { note: 'x'.repeat(281) },
    { latitude: 91 },
    { longitude: '101.6' },
    { created_at: new Date('2026-01-01T00:00:00Z') },
    { extra: true },
  ];
  for (const [i, overrides] of bad.entries()) {
    await assertFails(setDoc(doc(bob, `recycle_points/bad_${i}`), submission('bob', overrides)));
  }
  const { geohash, ...withoutGeohash } = submission('bob');
  await assertFails(setDoc(doc(bob, 'recycle_points/bad_missing'), withoutGeohash));
});
test('clients cannot edit, unhide or delete any recycle point', async () => {
  const alice = env.authenticatedContext('alice', password).firestore();
  await assertFails(updateDoc(doc(alice, 'recycle_points/alice_pending'), { status: 'approved' }));
  await assertFails(deleteDoc(doc(alice, 'recycle_points/alice_pending')));
  await assertFails(updateDoc(doc(alice, 'recycle_points/osm_node_1'), { name: 'Mine now' }));
});
