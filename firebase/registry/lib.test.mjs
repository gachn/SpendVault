import test from 'node:test';
import assert from 'node:assert/strict';
import { submissionId, rejectReason, tally, promoted, buildDrafts, publishCountry, rejectedSubmissionIds, sha256 } from './lib.mjs';

const T = 'Your A/c {ACCT} is debited with INR {AMOUNT} on {DATE} at {MERCHANT}. Avl Bal INR {BAL}. Ref {REF}';
const F = { amount: 'AMOUNT', account: 'ACCT', balance: 'BAL', date: 'DATE', party: 'MERCHANT', ref: 'REF' };
const vote = (over = {}) => ({ format: 1, country: 'IN', sender: 'HDFCBK', template: T, fields: F, createdAt: 0, ...over });
const ID = submissionId('HDFCBK', T, F);

// Same vector as TemplateSubmissionParityTest on the Kotlin side; key order must not matter.
test('id matches the app', () => {
  const fields = { party: 'MERCHANT', amount: 'AMOUNT' };
  assert.equal(submissionId('HDFCBK', 'debited INR {AMOUNT} at {MERCHANT}', fields), '157e3b12cefaa81ed4ab1f9ee0a9e158005d65aad94eec9e846b5cea3ad21174');
});

test('accepts a masked template', () => {
  assert.equal(rejectReason(ID, vote()), null);
});

test('refuses unsafe or inconsistent votes', () => {
  const cases = {
    'unmasked text': [vote({ template: T.replace('{ACCT}', 'XX123456') })],
    'unmasked text ': [vote({ template: T + ' mail x@y.in' })],
    'no amount': [vote({ fields: { party: 'MERCHANT' } })],
    'field amount': [vote({ fields: { ...F, amount: 'AMOUNT_2' } })],
    'field iban': [vote({ fields: { ...F, iban: 'ACCT' } })],
    'sender': [vote({ sender: 'VM-HDFCBK' })],
    'unknown placeholder': [vote({ template: T + ' {SECRET}' })],
    'format': [vote({ format: 2 })],
  };
  for (const [want, [v]] of Object.entries(cases)) {
    const id = submissionId(v.sender, v.template, v.fields);
    assert.equal(rejectReason(id, v), want.trim(), want);
  }
  // Content that does not hash to its document id cannot ride on another template's votes.
  assert.equal(rejectReason(ID, vote({ template: T + ' extra' })), 'id mismatch');
});

test('promotion needs enough distinct installs', () => {
  const votes = ['a', 'b'].map((installId, i) => ({ id: ID, installId, at: 10 + i, data: vote() }));
  let { changed } = tally(new Map(), votes);
  assert.equal(promoted(changed).length, 0);
  // Re-reading already counted votes (a crash before the watermark was saved) changes nothing.
  ({ changed } = tally(changed, votes));
  assert.equal(changed.size, 0);
  ({ changed } = tally(new Map([[ID, { ...tally(new Map(), votes).changed.get(ID) }]]),
    [...votes, { id: ID, installId: 'c', at: 12, data: vote() }]));
  assert.equal(changed.get(ID).votes, 3);
  assert.equal(promoted(changed).length, 1);
  changed.get(ID).status = 'rejected';
  assert.equal(promoted(changed).length, 0);
});

test('publish keeps versions until content changes and drops empty senders', () => {
  const tallies = new Map([[ID, { country: 'IN', sender: 'HDFCBK', template: T, fields: F, votes: 5, status: 'pending' }]]);
  const drafts = buildDrafts(promoted(tallies)).IN;
  const first = publishCountry('IN', drafts, null);
  const m1 = JSON.parse(first.files['manifest.json']);
  assert.equal(m1.senders.HDFCBK.v, 1);
  assert.equal(m1.senders.HDFCBK.sha256, sha256(first.files['HDFCBK.json']));
  const pack = JSON.parse(first.files['HDFCBK.json']);
  assert.deepEqual(Object.keys(pack), ['format', 'senderKey', 'v', 'patterns']);
  assert.equal(pack.patterns[0].submissionId, undefined);

  const same = publishCountry('IN', drafts, first.state);
  assert.equal(JSON.parse(same.files['manifest.json']).senders.HDFCBK.v, 1);

  const T2 = 'Rs {AMOUNT} credited to A/c {ACCT}';
  const F2 = { amount: 'AMOUNT', account: 'ACCT' };
  const id2 = submissionId('HDFCBK', T2, F2);
  tallies.set(id2, { country: 'IN', sender: 'HDFCBK', template: T2, fields: F2, votes: 3, status: 'pending' });
  const changed = publishCountry('IN', buildDrafts(promoted(tallies)).IN, same.state);
  assert.equal(JSON.parse(changed.files['manifest.json']).senders.HDFCBK.v, 2);

  const gone = publishCountry('IN', buildDrafts(promoted(tallies)).IN, changed.state, new Set([ID, id2]));
  assert.deepEqual(JSON.parse(gone.files['manifest.json']).senders, {});
  assert.equal(gone.files['HDFCBK.json'], undefined);
  const back = publishCountry('IN', buildDrafts(promoted(tallies)).IN, gone.state);
  assert.equal(JSON.parse(back.files['manifest.json']).senders.HDFCBK.v, 3);
});

test('app verifier rejections map back to submissions', () => {
  const tallies = new Map([[ID, { country: 'IN', sender: 'HDFCBK', template: T, fields: F, votes: 5, status: 'pending' }]]);
  const drafts = buildDrafts(promoted(tallies));
  const pid = drafts.IN.HDFCBK[0].id;
  assert.deepEqual([...rejectedSubmissionIds(drafts, [`IN/HDFCBK/${pid}`, 'IN/OTHER/x'])], [ID]);
  assert.equal(rejectedSubmissionIds(drafts, []).size, 0);
});
