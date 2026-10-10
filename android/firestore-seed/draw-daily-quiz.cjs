#!/usr/bin/env node
// Draws today's Daily Quiz from daily_quiz_pool into daily_quiz/{dateKey}.
//
// This is the step seed-daily-quiz-pool.cjs's own header describes as "not
// yet built": the curated bank in daily_quiz_pool sits still; this script is
// what actually samples 5-10 questions from it each day into
// daily_quiz/{dateKey}, which is all the app itself ever reads
// (FirestoreDailyQuizRepository.fetchTodayQuiz) -- see android/FIRESTORE.md.
//
//   node draw-daily-quiz.cjs                 dry run -- prints what it would write
//   node draw-daily-quiz.cjs --write         also upsert into Firestore
//   node draw-daily-quiz.cjs --write --date 2026-10-15   draw for a specific
//                                             UTC date (YYYY-MM-DD) instead of
//                                             today -- e.g. to pre-fill ahead,
//                                             or backfill a missed day
//   COUNT=8 node draw-daily-quiz.cjs --write draw a fixed count instead of a
//                                             random 5-10
//
// --write uses Application Default Credentials: GOOGLE_APPLICATION_CREDENTIALS
// pointing at a service-account key for ecosort-386b1, or `gcloud auth
// application-default login`. The Admin SDK bypasses firestore.rules, which
// denies all client access to both daily_quiz_pool (read) and daily_quiz
// (write) outright -- this script is the only writer either collection has.
//
// dateKey must match DailyQuizDateKey.kt's dailyQuizDateKey(): the UTC
// calendar date as ISO_LOCAL_DATE (YYYY-MM-DD), e.g. "2026-10-11". Re-running
// for the same date is safe -- it overwrites that day's draw with a fresh
// random sample, it does not append.

const PROJECT_ID = 'ecosort-386b1';
const POOL_COLLECTION = 'daily_quiz_pool';
const QUIZ_COLLECTION = 'daily_quiz';
const MIN_COUNT = 5;
const MAX_COUNT = 10;

function todayUtcDateKey() {
  return new Date().toISOString().slice(0, 10);
}

function parseArgs(argv) {
  const write = argv.includes('--write');
  const dateIndex = argv.indexOf('--date');
  const date = dateIndex !== -1 ? argv[dateIndex + 1] : todayUtcDateKey();
  if (!/^\d{4}-\d{2}-\d{2}$/.test(date)) {
    throw new Error(`--date must be YYYY-MM-DD, got "${date}"`);
  }
  const count = process.env.COUNT
    ? Number(process.env.COUNT)
    : MIN_COUNT + Math.floor(Math.random() * (MAX_COUNT - MIN_COUNT + 1));
  if (!Number.isInteger(count) || count < 1) {
    throw new Error(`COUNT must be a positive integer, got "${process.env.COUNT}"`);
  }
  return { write, date, count };
}

function sample(array, n) {
  const pool = array.slice();
  const picked = [];
  for (let i = 0; i < n && pool.length > 0; i++) {
    const index = Math.floor(Math.random() * pool.length);
    picked.push(pool.splice(index, 1)[0]);
  }
  return picked;
}

async function fetchPool(db) {
  const snapshot = await db.collection(POOL_COLLECTION).get();
  return snapshot.docs.map(doc => ({ id: doc.id, ...doc.data() }));
}

(async () => {
  const { write, date, count } = parseArgs(process.argv.slice(2));

  const { initializeApp, applicationDefault } = require('firebase-admin/app');
  const { getFirestore } = require('firebase-admin/firestore');
  initializeApp({ credential: applicationDefault(), projectId: PROJECT_ID });
  const db = getFirestore();

  const pool = await fetchPool(db);
  if (pool.length === 0) {
    throw new Error(`${POOL_COLLECTION} is empty -- run seed-daily-quiz-pool.cjs --write first`);
  }
  if (count > pool.length) {
    throw new Error(`asked for ${count} questions but ${POOL_COLLECTION} only has ${pool.length}`);
  }

  const chosen = sample(pool, count);
  const byCategory = chosen.reduce(
    (acc, q) => ({ ...acc, [q.category]: (acc[q.category] || 0) + 1 }),
    {},
  );
  console.log(`drawing ${chosen.length} questions for ${date} from a pool of ${pool.length}`, byCategory);

  const questions = chosen.map(q => ({
    id: q.id,
    image_url: q.image_url,
    category: q.category,
    bounding_box: q.bounding_box,
  }));

  if (write) {
    await db.doc(`${QUIZ_COLLECTION}/${date}`).set({ questions });
    console.log(`wrote ${QUIZ_COLLECTION}/${date}`);
  } else {
    console.log('dry run: pass --write to upsert into Firestore');
    console.log(JSON.stringify(questions, null, 2));
  }
})().catch(error => { console.error(error.message); process.exit(1); });
