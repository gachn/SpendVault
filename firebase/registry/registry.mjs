#!/usr/bin/env node
// Pattern registry job, run by .github/workflows/pattern-registry.yml.
//
//   node registry.mjs collect   new votes -> tallies in Firestore -> out/drafts/<C>/<KEY>.json
//   (CI then runs the app's own PackVerifier on the drafts and writes out/drafts/rejected.json)
//   node registry.mjs publish   drafts minus rejected -> public/packs/<C>/... + versions in Firestore
//
// Credentials: GOOGLE_APPLICATION_CREDENTIALS (service account JSON). Admin SDK bypasses the
// Firestore rules; clients cannot read any of this.
import { initializeApp, applicationDefault } from 'firebase-admin/app';
import { getFirestore, Timestamp } from 'firebase-admin/firestore';
import { mkdirSync, readFileSync, writeFileSync, existsSync, rmSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import { tally, promoted, buildDrafts, packJson, publishCountry, rejectedSubmissionIds, MIN_INSTALLS } from './lib.mjs';

const HERE = dirname(fileURLToPath(import.meta.url));
const OUT = join(HERE, 'out');
const DRAFTS = join(OUT, 'drafts');
const PUBLIC = join(HERE, 'public');
const COUNTRIES = ['IN'];                 // always publish a manifest for these, even if empty
const SETTLE_MS = 60_000;                 // leave the newest minute of votes for the next run
const PAGE = 500;

const SUBMISSIONS = 'pattern_submissions';
const TALLIES = 'pattern_registry_templates';
const META = 'pattern_registry';

const minInstalls = Number(process.env.MIN_INSTALLS || MIN_INSTALLS);

initializeApp({ credential: applicationDefault(), projectId: process.env.FIREBASE_PROJECT || 'spendlens-95211' });
const db = getFirestore();

async function loadTallies() {
  const snap = await db.collection(TALLIES).get();
  return new Map(snap.docs.map((d) => [d.id, d.data()]));
}

async function commitInBatches(writes) {
  for (let i = 0; i < writes.length; i += 400) {
    const batch = db.batch();
    for (const w of writes.slice(i, i + 400)) w(batch);
    await batch.commit();
  }
}

async function collect() {
  const metaRef = db.collection(META).doc('votes');
  const since = (await metaRef.get()).data()?.lastVoteAt ?? Timestamp.fromMillis(0);
  const until = Timestamp.fromMillis(Date.now() - SETTLE_MS);

  const votes = [];
  let last = null;
  let indexReady = true;
  for (;;) {
    let q = db.collectionGroup('votes')
      .where('createdAt', '>', since).where('createdAt', '<=', until)
      .orderBy('createdAt').limit(PAGE);
    if (last) q = q.startAfter(last);
    let snap;
    try {
      snap = await q.get();
    } catch (e) {
      // FAILED_PRECONDITION: the votes.createdAt index is still building (first deploy). Read
      // nothing and keep the watermark, so these votes are counted on the next run.
      if (e.code !== 9) throw e;
      console.warn(`votes index not ready, skipping vote collection this run: ${e.details ?? e.message}`);
      indexReady = false;
      votes.length = 0;
      break;
    }
    for (const d of snap.docs) {
      const parent = d.ref.parent.parent;
      if (!parent || parent.parent.id !== SUBMISSIONS) continue;
      votes.push({ id: parent.id, installId: d.id, at: d.get('createdAt').toMillis(), data: d.data() });
    }
    if (snap.size < PAGE) break;
    last = snap.docs[snap.docs.length - 1];
  }

  const tallies = await loadTallies();
  const { changed, refused } = tally(tallies, votes);
  await commitInBatches([
    ...[...changed].map(([id, t]) => (b) => b.set(db.collection(TALLIES).doc(id), t)),
    ...(indexReady ? [(b) => b.set(metaRef, { lastVoteAt: until }, { merge: true })] : []),
  ]);
  for (const [id, t] of changed) tallies.set(id, t);

  const drafts = buildDrafts(promoted(tallies, minInstalls));
  rmSync(OUT, { recursive: true, force: true });
  mkdirSync(DRAFTS, { recursive: true });   // the verifier runs (and writes rejected.json) even when empty
  for (const [country, senders] of Object.entries(drafts)) {
    mkdirSync(join(DRAFTS, country), { recursive: true });
    for (const [key, patterns] of Object.entries(senders)) {
      writeFileSync(join(DRAFTS, country, `${key}.json`), packJson(key, 0, patterns));
    }
  }
  writeFileSync(join(OUT, 'drafts.json'), JSON.stringify(drafts));
  const reasons = refused.reduce((m, r) => ({ ...m, [r.reason]: (m[r.reason] ?? 0) + 1 }), {});
  console.log(`votes read ${votes.length}, refused ${refused.length} ${JSON.stringify(reasons)}, ` +
    `templates changed ${changed.size}, promoted ${Object.values(drafts).flatMap(Object.values).flat().length} ` +
    `(min installs ${minInstalls})`);
}

async function publish() {
  const draftsFile = join(OUT, 'drafts.json');
  const rejectedFile = join(DRAFTS, 'rejected.json');
  if (!existsSync(draftsFile)) throw new Error('run collect first');
  // Refuse to publish drafts the app's verifier has not looked at.
  if (!existsSync(rejectedFile)) throw new Error(`${rejectedFile} missing: run the app verifier first`);
  const drafts = JSON.parse(readFileSync(draftsFile, 'utf8'));
  const rejected = JSON.parse(readFileSync(rejectedFile, 'utf8')); // ["IN/HDFCBK/<patternId>", ...]

  const rejectedIds = rejectedSubmissionIds(drafts, rejected);
  await commitInBatches([...rejectedIds].map((id) => (b) =>
    b.set(db.collection(TALLIES).doc(id), { status: 'rejected', reason: 'app verifier' }, { merge: true })));

  rmSync(PUBLIC, { recursive: true, force: true });
  for (const country of new Set([...COUNTRIES, ...Object.keys(drafts)])) {
    const stateRef = db.collection(META).doc(`state_${country}`);
    const state = (await stateRef.get()).data() ?? null;
    const { files, state: next } = publishCountry(country, drafts[country] ?? {}, state, rejectedIds);
    const dir = join(PUBLIC, 'packs', country);
    mkdirSync(dir, { recursive: true });
    for (const [name, body] of Object.entries(files)) writeFileSync(join(dir, name), body);
    await stateRef.set(next);
    console.log(`${country}: ${Object.keys(files).length - 1} packs, ${rejectedIds.size} rejected by the app verifier`);
  }
}

const cmd = process.argv[2];
if (cmd === 'collect') await collect();
else if (cmd === 'publish') await publish();
else { console.error('usage: registry.mjs collect|publish'); process.exit(2); }
