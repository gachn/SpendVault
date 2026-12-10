# Pattern registry backend

- `firestore.rules` — clients may only create `pattern_submissions/{templateId}/votes/{installId}`
  with a masked template; no client reads.
- Packs are static files on Firebase Hosting: `/packs/<COUNTRY>/manifest.json` and
  `/packs/<COUNTRY>/<SENDERKEY>.json` (format in `app/.../sync/PatternPack.kt`).
- The validator that promotes submissions to packs runs in GitHub Actions (Phase 4).

Deploy rules: `firebase deploy --only firestore:rules --project spendlens-95211`
