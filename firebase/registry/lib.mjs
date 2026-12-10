// Pure logic of the pattern registry: no Firestore, no file system. Every check here mirrors one
// the app makes (PatternTemplate.fromEcho, TemplateSubmission.from, PatternPack.parse), so the
// server never promotes a template the app would refuse. The app re-verifies every pack anyway
// (PackVerifier), and CI runs that Kotlin verifier on the drafts before anything is published.
import { createHash } from 'node:crypto';

export const FORMAT = 1;
export const MIN_INSTALLS = 3;          // distinct installs that must agree before promotion
export const MAX_PATTERNS = 64;         // PatternPack.MAX_PATTERNS
export const MAX_TEMPLATE_CHARS = 640;  // PatternPack.MAX_TEMPLATE_CHARS
export const MAX_TOKENS = 24;           // PackVerifier.MAX_TOKENS
export const FIELDS = new Set(['amount', 'balance', 'account', 'party', 'ref', 'date']);
export const TAGS = new Set(['AMOUNT', 'BAL', 'ACCT', 'MERCHANT', 'DATE', 'TIME', 'REF', 'NAME',
  'PHONE', 'EMAIL', 'UPI', 'OTP', 'ADDR', 'URL', 'NUM']);

const SENDER_KEY = /^[A-Z0-9]{3,11}$/;
const COUNTRY = /^[A-Z]{2}$/;
const PLACEHOLDER = /\{([A-Z]+(?:_\d+)?)\}/g;

export const sha256 = (s) => createHash('sha256').update(s, 'utf8').digest('hex');

/** Kotlin's SortedMap.toString(): `{a=x, b=y}`, keys in UTF-16 order. */
function kotlinMapString(fields) {
  return '{' + Object.keys(fields).sort().map((k) => `${k}=${fields[k]}`).join(', ') + '}';
}

/** Same id the app computes in TemplateSubmission.from. */
export function submissionId(sender, template, fields) {
  return sha256(`${sender}\n${template}\n${kotlinMapString(fields)}`);
}

/**
 * Checks one submitted vote. Returns the reason it is refused, or null when it is acceptable.
 * [id] is the parent document id, which must be the hash of the content.
 */
export function rejectReason(id, vote) {
  if (!vote || typeof vote !== 'object') return 'not an object';
  const { format, country, sender, template, fields } = vote;
  if (format !== FORMAT) return 'format';
  if (typeof country !== 'string' || !COUNTRY.test(country)) return 'country';
  if (typeof sender !== 'string' || !SENDER_KEY.test(sender)) return 'sender';
  if (typeof template !== 'string' || template.length === 0 || template.length > MAX_TEMPLATE_CHARS) return 'template size';
  if (/\d{4,}/.test(template) || template.includes('@')) return 'unmasked text';  // PRIV-1
  const ids = [...template.matchAll(PLACEHOLDER)].map((m) => m[1]);
  if (ids.length === 0) return 'no placeholders';
  if (ids.length > MAX_TOKENS) return 'too many placeholders';
  if (ids.some((t) => !TAGS.has(t.split('_')[0]))) return 'unknown placeholder';
  if (!fields || typeof fields !== 'object' || Array.isArray(fields)) return 'fields';
  const idSet = new Set(ids);
  for (const [f, t] of Object.entries(fields)) {
    if (!FIELDS.has(f) || typeof t !== 'string' || !idSet.has(t)) return `field ${f}`;
  }
  if (!fields.amount || fields.amount.split('_')[0] !== 'AMOUNT') return 'no amount';
  if (submissionId(sender, template, fields) !== id) return 'id mismatch';
  return null;
}

/**
 * Folds new votes into the per-template tallies. Each vote is `{id, installId, at, data}` with
 * [at] its server time in ms. Firestore rules make a vote create-only, so one install votes at
 * most once per template and a new vote is always a new install. A tally remembers the newest
 * vote it counted (`countedUntil`), so re-reading votes after a crash never counts one twice.
 * Returns the changed tallies and the votes refused, with reasons.
 */
export function tally(existing, votes) {
  const out = new Map();
  const refused = [];
  const sorted = [...votes].sort((a, b) => a.at - b.at);
  for (const { id, installId, at, data } of sorted) {
    const reason = rejectReason(id, data);
    if (reason) { refused.push({ id, installId, reason }); continue; }
    const prev = out.get(id) ?? existing.get(id) ?? {
      country: data.country, sender: data.sender, template: data.template,
      fields: { ...data.fields }, votes: 0, status: 'pending', countedUntil: 0,
    };
    if (at <= (existing.get(id)?.countedUntil ?? 0)) continue;  // already counted
    out.set(id, { ...prev, votes: prev.votes + 1, countedUntil: Math.max(prev.countedUntil ?? 0, at) });
  }
  return { changed: out, refused };
}

/** Templates that are promoted: enough installs, not refused by the app's verifier or by hand. */
export function promoted(tallies, minInstalls = MIN_INSTALLS) {
  return [...tallies].filter(([, t]) => t.status !== 'rejected' && t.status !== 'blocked' && t.votes >= minInstalls);
}

/** Groups promoted templates into packs: `{country: {senderKey: [pattern]}}`, most voted first. */
export function buildDrafts(promotedEntries) {
  const byCountry = {};
  for (const [id, t] of promotedEntries) {
    ((byCountry[t.country] ??= {})[t.sender] ??= []).push({ id, t });
  }
  for (const senders of Object.values(byCountry)) {
    for (const [key, list] of Object.entries(senders)) {
      list.sort((a, b) => b.t.votes - a.t.votes || (a.id < b.id ? -1 : 1));
      senders[key] = list.slice(0, MAX_PATTERNS).map(({ id, t }) => ({
        id: id.slice(0, 16),
        submissionId: id,
        name: `Shared: ${key}`,
        template: t.template,
        fields: sortKeys(t.fields),
      }));
    }
  }
  return byCountry;
}

function sortKeys(o) {
  return Object.fromEntries(Object.keys(o).sort().map((k) => [k, o[k]]));
}

/** Maps the app verifier's `["IN/HDFCBK/<patternId>", ...]` back to submission ids. */
export function rejectedSubmissionIds(drafts, rejected) {
  const wanted = new Set(rejected);
  const out = new Set();
  for (const [country, senders] of Object.entries(drafts)) {
    for (const [key, patterns] of Object.entries(senders)) {
      for (const p of patterns) if (wanted.has(`${country}/${key}/${p.id}`)) out.add(p.submissionId);
    }
  }
  return out;
}

/** Exact bytes of a pack file. The app checks them against the manifest's sha256. */
export function packJson(senderKey, version, patterns) {
  return JSON.stringify({
    format: FORMAT,
    senderKey,
    v: version,
    patterns: patterns.map(({ id, name, template, fields }) => ({ id, name, template, fields: sortKeys(fields) })),
  });
}

/**
 * Turns one country's drafts into published files. A pack keeps its version while its patterns
 * are unchanged and bumps it when they change; a sender with no patterns left is not listed, which
 * tells devices to drop it. [state] is `{senders: {KEY: {v, contentSha}}}` from the last publish.
 */
export function publishCountry(country, drafts, state, rejectedIds = new Set()) {
  const prev = state?.senders ?? {};
  const files = {};
  const manifest = { format: FORMAT, country, senders: {} };
  const next = { senders: {} };
  for (const key of Object.keys(drafts).sort()) {
    const patterns = drafts[key].filter((p) => !rejectedIds.has(p.submissionId));
    if (patterns.length === 0) continue;
    const contentSha = sha256(packJson(key, 0, patterns));
    const old = prev[key];
    const v = old && old.contentSha === contentSha ? old.v : (old?.v ?? 0) + 1;
    const body = packJson(key, v, patterns);
    files[`${key}.json`] = body;
    manifest.senders[key] = { v, sha256: sha256(body) };
    next.senders[key] = { v, contentSha };
  }
  // A withdrawn sender keeps its last version in state, so a comeback continues from there.
  for (const [key, old] of Object.entries(prev)) {
    if (!next.senders[key]) next.senders[key] = { v: old.v, contentSha: null };
  }
  files['manifest.json'] = JSON.stringify(manifest);
  return { files, state: next };
}
