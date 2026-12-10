# Pattern registry backend

Zero-cost, no-LLM pipeline that turns patterns learned on devices into shared per-bank packs.

```
app (share on)  --create vote-->  Firestore pattern_submissions/{templateId}/votes/{installId}
GitHub Actions (daily, .github/workflows/pattern-registry.yml):
  registry.mjs collect   new votes -> tallies (pattern_registry_templates) -> drafts
  DraftPackVerifierTest  the app's own PackVerifier checks every draft -> rejected.json
  registry.mjs publish   drafts - rejected -> registry/public/packs/<C>/{manifest,<KEY>}.json
  firebase deploy        hosting + firestore rules/indexes
app (daily)  --GET-->  /packs/IN/manifest.json, then only its inbox banks' packs
```

- `firestore.rules`: clients may only *create* a vote with a masked template (no 4+ digit run,
  no `@`, exact fields). Nothing is readable by clients.
- A template is published once `MIN_INSTALLS` (3) distinct installs voted for it and it passes
  `lib.mjs` checks (mirror of `PatternTemplate.fromEcho`; the id must be the hash of the content)
  and the Kotlin `PackVerifier`. Up to 64 per bank, most voted first.
- A pack keeps its version until its patterns change. A bank with no patterns left disappears from
  the manifest and devices drop it.
- To pull a template by hand: set `status: "blocked"` on its `pattern_registry_templates/{id}` doc;
  the next run republishes without it.

Local: `cd firebase/registry && npm ci && npm test`.
Secrets: `FIREBASE_SERVICE_ACCOUNT` (see workflow header), `GOOGLE_SERVICES_JSON`.

Known limit: install ids are self-chosen, so a determined attacker could fake 3 installs. Damage
is bounded (a template must still parse as a transaction for one bank key, and only adds a
lower-priority pattern), and Firebase App Check on Firestore is the fix if it ever matters.
