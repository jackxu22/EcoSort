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
test('signed-out clients cannot read the leaderboard', async () => {
  const db = env.unauthenticatedContext().firestore();
  await assertFails(getDocs(query(collection(db, 'daily_quiz_leaderboard'), limit(50))));
});
test('unbounded and oversized leaderboard queries are denied', async () => {
  const bob = env.authenticatedContext('bob').firestore();
  await assertFails(getDocs(collection(bob, 'daily_quiz_leaderboard')));
  await assertFails(getDocs(query(collection(bob, 'daily_quiz_leaderboard'), limit(51))));
});
test('owners can read and write all current private sync paths', async () => {
  const db = env.authenticatedContext('alice').firestore();
  for (const path of ['profile/state', 'scan_history/1', 'daily_stats/2026-09-29']) {
    await assertSucceeds(setDoc(doc(db, `users/alice/${path}`), { value: 1 }));
    await assertSucceeds(getDoc(doc(db, `users/alice/${path}`)));
  }
});
test('other users cannot read or write private data', async () => {
  const db = env.authenticatedContext('bob').firestore();
  await assertFails(getDoc(doc(db, 'users/alice/profile/state')));
  await assertFails(setDoc(doc(db, 'users/alice/profile/state'), { value: 2 }));
});
test('players can only submit their own row, keyed by date and uid', async () => {
  const bob = env.authenticatedContext('bob').firestore();
  await assertSucceeds(setDoc(doc(bob, 'daily_quiz_leaderboard/2026-09-29_bob'), dailyQuizScore('bob', 60)));
  // Overwriting the same day's row (a re-played run) is allowed -- there is
  // no personal-best gate, unlike the retired Challenge leaderboard.
  await assertSucceeds(setDoc(doc(bob, 'daily_quiz_leaderboard/2026-09-29_bob'), dailyQuizScore('bob', 20)));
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
