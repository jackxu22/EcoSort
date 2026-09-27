const { before, after, test } = require('node:test');
const { readFileSync } = require('node:fs');
const { initializeTestEnvironment, assertSucceeds, assertFails } = require('@firebase/rules-unit-testing');
const { doc, setDoc, getDoc, getDocs, collection, query, orderBy, where, limit } = require('firebase/firestore');

let env;
const score = (uid, points = 350) => ({
  user_id: uid, display_name: 'Test Player', best_score: points,
  achieved_at_ms: Date.parse('2026-09-27T10:00:00Z'), date_key: '2026-09-27', week_key: '2026-W39',
});
before(async () => {
  env = await initializeTestEnvironment({
    projectId: 'demo-ecosort',
    firestore: { host: '127.0.0.1', port: 8080, rules: readFileSync('../firestore.rules', 'utf8') },
  });
  await env.withSecurityRulesDisabled(async context => {
    const db = context.firestore();
    await setDoc(doc(db, 'leaderboard/alice'), score('alice'));
    await setDoc(doc(db, 'users/alice/profile/state'), { accumulated_xp: 100 });
  });
});
after(async () => { await env?.cleanup(); });

test('signed-in players can query all three periods after the old expiry date', async () => {
  const db = env.authenticatedContext('bob').firestore();
  for (const start of [null, '2026-09-27T00:00:00Z', '2026-09-21T00:00:00Z']) {
    const filters = start ? [
      where('achieved_at_ms', '>=', Date.parse(start)),
      where('achieved_at_ms', '<', Date.parse('2026-09-28T00:00:00Z')),
    ] : [];
    await assertSucceeds(getDocs(query(collection(db, 'leaderboard'), ...filters,
      orderBy('best_score', 'desc'), ...(start ? [orderBy('achieved_at_ms', 'desc')] : []), limit(50))));
  }
});
test('anonymous Firebase sessions can read rankings', async () => {
  const db = env.authenticatedContext('guest', { firebase: { sign_in_provider: 'anonymous' } }).firestore();
  await assertSucceeds(getDocs(query(collection(db, 'leaderboard'), orderBy('best_score', 'desc'), limit(50))));
});
test('signed-out clients cannot read rankings', async () => {
  const db = env.unauthenticatedContext().firestore();
  await assertFails(getDocs(query(collection(db, 'leaderboard'), limit(50))));
});
test('unbounded and oversized leaderboard queries are denied', async () => {
  const db = env.authenticatedContext('bob').firestore();
  await assertFails(getDocs(collection(db, 'leaderboard')));
  await assertFails(getDocs(query(collection(db, 'leaderboard'), limit(51))));
});
test('owners can read and write all current private sync paths', async () => {
  const db = env.authenticatedContext('alice').firestore();
  for (const path of ['profile/state', 'scan_history/1', 'daily_stats/2026-09-27']) {
    await assertSucceeds(setDoc(doc(db, `users/alice/${path}`), { value: 1 }));
    await assertSucceeds(getDoc(doc(db, `users/alice/${path}`)));
  }
});
test('other users cannot read or write private data', async () => {
  const db = env.authenticatedContext('bob').firestore();
  await assertFails(getDoc(doc(db, 'users/alice/profile/state')));
  await assertFails(setDoc(doc(db, 'users/alice/profile/state'), { value: 2 }));
});
test('owners can submit and improve their own score', async () => {
  const db = env.authenticatedContext('bob').firestore();
  await assertSucceeds(getDoc(doc(db, 'leaderboard/bob')));
  await assertSucceeds(setDoc(doc(db, 'leaderboard/bob'), score('bob', 100)));
  await assertSucceeds(setDoc(doc(db, 'leaderboard/bob'), score('bob', 200)));
});
test('clients cannot overwrite another players score', async () => {
  const db = env.authenticatedContext('bob').firestore();
  await assertFails(setDoc(doc(db, 'leaderboard/alice'), score('alice', 999)));
});
test('malformed, impersonated, and decreasing scores are denied', async () => {
  const db = env.authenticatedContext('alice').firestore();
  await assertFails(setDoc(doc(db, 'leaderboard/alice'), score('alice', 1)));
  await assertFails(setDoc(doc(db, 'leaderboard/alice'), score('bob', 999)));
  await assertFails(setDoc(doc(db, 'leaderboard/alice'), { ...score('alice'), best_score: '999' }));
  await assertFails(setDoc(doc(db, 'leaderboard/alice'), { ...score('alice'), secret: 'extra' }));
});
test('unmatched collections remain inaccessible', async () => {
  const db = env.authenticatedContext('alice').firestore();
  await assertFails(setDoc(doc(db, 'other/data'), { value: 1 }));
});
