# SpendVault — All-in-One SMS Organizer + Finance Tracker

**Status:** Draft v2 · 2026-12-10 (design review comments + mask-first privacy decision)
**Owner:** Gaurav Chauhan
**Design canvas:** https://claude.ai/artifact/GynR4bdjPfjzuRgjgSeKPx

---

## 1. Summary

SpendVault today is a read-only SMS *parser*: it listens for bank SMS, extracts transactions, and shows budgets and analytics. Version 2.0 turns it into the user's **primary SMS app** (Android default SMS handler) that:

1. **Reads and sends SMS** — full messaging client with conversations, compose, quick reply, dual-SIM, search, spam control.
2. **Organizes the inbox automatically** — smart tabs: Personal · Transactions · OTP · Offers · Bills & Updates · Spam.
3. **Smart OTP parser + OTP Vault** — extracts codes from SMS *and* from other apps' notifications (email, WhatsApp, authenticator pushes), shows them with a countdown, one-tap copy, auto-expire and auto-delete.
4. **Smart transaction messages** — every debit is rendered **red** (− ₹, down-arrow), every credit **green** (+ ₹, up-arrow), inside the inbox list, inside the conversation thread, and in notifications.
5. **Finance section** — everything SpendLens/SpendVault already does (dashboard, history, bank accounts, credit cards, budgets, bills & subscriptions, goals, insights, AI categorization, backup), now fed by the same message store.

Raw messages stay **on-device** and **encrypted** (SQLCipher). Only two things leave the phone: anonymous **SMS patterns** (templates with every value masked) shared to the SpendVault server, and **masked** financial SMS sent to AI for parsing when on-device patterns fail. See §5.7.

### 1.1 Goals
- G1: User can replace Google Messages / Samsung Messages with SpendVault for day-to-day SMS.
- G2: Zero-effort OTP retrieval: from arrival to clipboard in ≤ 1 tap.
- G3: Every money SMS is understood at a glance (colour + sign + amount + account) without opening it.
- G4: Keep all existing finance features working with no regression.

### 1.2 Non-goals (v2.0)
- RCS / chat features, end-to-end encrypted chat, group MMS beyond basic display.
- Cloud sync across devices (local encrypted backup only, as today).
- Bank account linking via Account Aggregator / APIs.
- iOS.

### 1.3 Success metrics
| Metric | Target |
|---|---|
| Users who accept default-SMS role at onboarding | ≥ 55 % |
| OTP copy actions per OTP received | ≥ 0.6 |
| Transaction SMS parsed automatically (no review) | ≥ 95 % |
| Crash-free sessions | ≥ 99.5 % |
| Cold start to inbox | ≤ 800 ms on mid-range device |

---

## 2. Users & key scenarios

| Persona | Scenario |
|---|---|
| **Everyday user** | Opens app many times a day to read SMS from people and services; wants clutter (offers, spam) out of the way. |
| **Online shopper** | Waits for an OTP during checkout; wants it on screen and copied before switching apps back. |
| **Budget-conscious earner** | Wants to see what came in (salary, refunds) and what went out, by account and category, and get warned before overspending. |
| **Card holder** | Wants credit-card statements, due dates and minimum dues surfaced and reminded. |

---

## 3. Product modes

| Mode | Requirement | Capabilities |
|---|---|---|
| **Full mode (default SMS app)** | User grants `RoleManager.ROLE_SMS` | Read all SMS/MMS, send SMS, write to Telephony provider (mark read, delete, archive), receive `SMS_DELIVER`, quick reply, block. |
| **Companion mode** | User declines role; grants `READ_SMS`/`RECEIVE_SMS` | Read-only inbox, OTP parsing, finance tracking (today's behaviour). Send button opens system SMS app via `ACTION_SENDTO`. Banner offers to switch to Full mode. |

The app must work in both modes. Mode is re-evaluated on every resume (`RoleManager.isRoleHeld`).

---

## 4. Information architecture

### 4.1 Bottom navigation (3 tabs)
1. **Messages** — smart-tab inbox; its OTP tab shows the active OTPs on top.
2. **Finance** — money dashboard and all finance sub-screens.
3. **Insights** — analytics (spending + messaging stats).

Top app bar: search (global), avatar → Settings.

### 4.2 Navigation map
```
Onboarding → Permissions/Default SMS → (App Lock setup) → Messages
Messages ─┬─ Conversation (personal)
          ├─ Conversation (bank/merchant, transaction bubbles) → Transaction Detail
          ├─ OTP tab (active OTPs on top, OTP conversations below) → OTP Detail
          ├─ Compose / New chat
          ├─ Search (messages + transactions + contacts)
          ├─ Archived · Spam & Blocked
          └─ Message actions (pin, mute, archive, block, delete, mark read)
Finance ──┬─ Transactions → Transaction Detail → Split / Edit
          ├─ Bank accounts → Account Detail
          ├─ Credit cards → Card Statement
          ├─ Budgets → Budget Editor
          ├─ Bills & Subscriptions → Bill Detail
          ├─ Goals → Goal Detail
          ├─ Merchants · Categories · Senders · Patterns
          └─ Manual Entry
Insights
Settings ─┬─ General (default SMS app, notifications, OTP settings (sources, auto-copy, auto-delete), spam filter, categories)
          └─ Privacy & security (app lock, AI parsing, privacy & data sharing, backup & export)
```

---

## 5. Functional requirements

Priority: **P0** = v2.0 launch, **P1** = v2.1, **P2** = later.

### 5.1 Messaging core

| ID | Requirement | P |
|---|---|---|
| MSG-1 | App requests `ROLE_SMS` during onboarding and from Settings; handles grant/deny and later revocation. | P0 |
| MSG-2 | Implement components required for default SMS role: `SMS_DELIVER` receiver, `WAP_PUSH_DELIVER` receiver (MMS), `RESPOND_VIA_MESSAGE` service (`HeadlessSmsSendService`), `ACTION_SENDTO` activity for `sms:/smsto:/mms:/mmsto:`. | P0 |
| MSG-3 | Initial sync: import all existing SMS from `Telephony.Sms` into local store, threaded by `thread_id`, in background with progress; incremental thereafter via `ContentObserver`. | P0 |
| MSG-4 | Conversation list: avatar (contact photo / bank brand tile / initials), name, last message preview, time, unread count, pinned on top, muted indicator. | P0 |
| MSG-5 | Conversation view: chat bubbles grouped by day; sent status (sending / sent / delivered / failed + retry); long-press actions (copy, forward, delete, star, info). | P0 |
| MSG-6 | Send SMS via `SmsManager` (multipart for > 160 chars, char/segment counter), per-SIM `SubscriptionManager` selection, delivery reports optional. | P0 |
| MSG-7 | Compose new message: contact search (`ContactsContract`), raw number entry, multiple recipients (sent as individual SMS, P0; group MMS P2). | P0 |
| MSG-8 | Notifications: one channel per category (Personal, Transactions, OTP, Offers, Bills); `MessagingStyle`; inline **Reply** and **Mark read** actions; transaction notifications show coloured signed amount. | P0 |
| MSG-9 | Thread actions: pin, mute, archive, mark read/unread, delete (with undo snackbar), block sender. | P0 |
| MSG-10 | Global search across message bodies, contacts, senders and transactions with filters (category, date, sender). Backed by FTS4 table. | P0 |
| MSG-11 | Spam & blocked: block number/sender ID; heuristic spam score (unknown 10-digit sender + links + keywords); Spam folder; "Not spam" trains rule. | P0 |
| MSG-12 | MMS receive & display images (read-only). | P1 |
| MSG-13 | Scheduled send, message templates/quick replies. | P1 |
| MSG-14 | Starred messages, per-thread custom notification sound. | P2 |

### 5.2 Smart inbox (categorization)

| ID | Requirement | P |
|---|---|---|
| INB-1 | Every incoming message classified into exactly one category: **Personal, Transactions, OTP, Offers, Bills & Updates, Spam**. | P0 |
| INB-2 | Classifier pipeline (on-device): (a) user sender rules → (b) DLT sender-ID suffix heuristics (`-S` service, `-P` promo, `-T` transactional, `-G` govt) → (c) OTP detector → (d) transaction PatternEngine match → (e) promo keyword/link model → (f) contact-in-phonebook ⇒ Personal → fallback Personal. Existing `SenderClassificationEntity` and `PromotionalExclusionEntity` are reused. | P0 |
| INB-3 | Category tabs on inbox with unread counts; "All" tab default. | P0 |
| INB-4 | User can move a sender to another category ("Always show X in Offers"); creates a sender rule. | P0 |
| INB-5 | Smart cards on threads: bill due (amount + due date + Pay reminder), delivery status, travel PNR (P1). | P1 |
| INB-6 | Auto-cleanup: delete Offers older than N days, OTPs older than N hours (opt-in). | P1 |

### 5.3 OTP parser & OTP Vault

| ID | Requirement | P |
|---|---|---|
| OTP-1 | Detect OTP in SMS: keyword set (OTP, one time password, verification code, code is, PIN, `is your … code`) within ±60 chars of a 4–8 digit (or 6-char alphanumeric) token; exclude amounts (`₹`, `Rs`, `INR` prefix), dates, phone numbers, account masks. | P0 |
| OTP-2 | Extract: code, issuer (sender brand), purpose (login / transaction / delivery / sign-up), amount + merchant if transaction OTP, stated validity ("valid for 10 mins") → computed `expiresAt` (default 10 min). | P0 |
| OTP-3 | **OTP notification**: high-priority heads-up notification showing code in large type with **Copy** action; copy puts code on clipboard with `ClipDescription.EXTRA_IS_SENSITIVE` so Android hides it in previews. | P0 |
| OTP-4 | **Auto-copy** setting (off by default): copy OTP to clipboard on arrival and show toast. | P0 |
| OTP-5 | **OTP from other apps**: optional `NotificationListenerService` reads notifications from user-selected apps (Gmail, Outlook, WhatsApp, Telegram, bank apps) and runs the same OTP detector; never stores non-OTP notification content. | P0 |
| OTP-6 | **OTP tab in Messages** (no separate bottom tab): active OTPs on top, from SMS and other apps, with live countdown; copy button, tap → details; a card disappears when its OTP expires. OTP conversations below. Outside the tab, a conversation whose newest message has an OTP shows a lavender code chip (plain "OTP" label when biometric is required), and the thread shows the code with a copy action. | P0 |
| OTP-7 | Security: OTPs never leave device, excluded from backup by default, masked in notification on lock screen (`VISIBILITY_PRIVATE`), auto-delete from vault after 24 h (configurable 1 h–7 d, or never). | P0 |
| OTP-8 | Fraud hint: when OTP is for a transaction, show amount + merchant and a "Never share this code with anyone who calls you" warning. | P0 |
| OTP-9 | Optional floating bubble over other apps (`SYSTEM_ALERT_WINDOW`) showing the code. | P2 |

### 5.4 Smart transaction messages (credit/debit)

| ID | Requirement | P |
|---|---|---|
| TXN-1 | Reuse existing SmsProcessor + PatternEngine + AI fallback; trigger from `SMS_DELIVER` in Full mode and `SMS_RECEIVED` in Companion mode. | P0 |
| TXN-2 | **Visual language**: Debit = red `#FF6B6B`, "− ₹" prefix, ↓-out arrow icon. Credit = green `#34D399`, "+ ₹" prefix, ↑-in arrow icon. Colour is never the only signal (sign + icon + label "Debited/Credited"). | P0 |
| TXN-3 | Inbox row for a transaction message shows amount chip (coloured) before the preview. | P0 |
| TXN-4 | Bank/merchant conversation renders parsed messages as **transaction bubbles**: big signed amount, merchant/counterparty, account mask, balance after, category chip; "View original" expands raw SMS text. | P0 |
| TXN-5 | Tap bubble → Transaction Detail (finance). Edit category/merchant inline from bubble (bottom sheet). | P0 |
| TXN-6 | Card bill / statement messages render as a **bill card** (due amount, min due, due date, status Paid/Due). | P0 |
| TXN-7 | Balance messages update `BalanceSnapshotEntity` and render as a neutral (blue-grey) balance bubble. | P0 |
| TXN-8 | Failed / reversed / refund detection: refunds green with "Refund" label; failed txns struck-through grey. | P1 |

### 5.5 Finance (carried over from SpendVault 1.x)

All existing features remain; screens are re-skinned to the new design and linked from messages.

| ID | Feature | Existing code | P |
|---|---|---|---|
| FIN-1 | Finance home: month in/out/net, account balances strip, upcoming bills, budget health, recent transactions. | `DashboardScreen` | P0 |
| FIN-2 | Transactions history: search, filters (account, category, type, date, amount), date groups, manual entry, split, tags, notes, receipt. | `History`, `ManualEntry` | P0 |
| FIN-3 | Transaction detail incl. link back to source SMS. | new + `TransactionEntity` | P0 |
| FIN-4 | Bank accounts and credit cards on **separate screens**, with bank branding. Cards: outstanding, min due, due date, limit used, payment detection. Finance home shows both as horizontal tile rows. | `Accounts`, `CreditCards`, `CardBillEntity`, `BankBranding.kt` | P0 |
| FIN-5 | Budgets per category with rollover and alerts at 80 % / 100 %. | `Budgets`, `BudgetEntity` | P0 |
| FIN-6 | Bills & subscriptions auto-detect + reminders. | `Bills`, `Subscriptions`, `BillEntity` | P0 |
| FIN-7 | Savings goals (manual + account-linked). | `Goals`, `SavingsGoalEntity` | P0 |
| FIN-8 | Insights: cash-flow chart, category breakdown, top merchants, trends; plus messaging stats (P1). | `Insights` | P0 |
| FIN-9 | ~~Review queue~~ — deferred, not built in 2.0. Unparsed messages go to the masked-AI path (PRIV-3); duplicates auto-merged. | — | Deferred |
| FIN-10 | Merchants, categories, senders, patterns management. | existing | P0 |
| FIN-11 | Multi-currency with FX conversion. | existing | P0 |
| FIN-12 | AI categorization / pattern generation / merchant consolidation (Premium, OpenRouter). Only **masked** financial SMS is sent (PRIV-2), never personal or OTP messages. | existing | P0 |
| FIN-13 | Export (CSV) & encrypted backup (AES-256-GCM, PBKDF2). | `BackupManager` | P0 |

### 5.6 Security & privacy

| ID | Requirement | P |
|---|---|---|
| SEC-1 | Database encrypted with SQLCipher (existing); message bodies stored only in encrypted DB, not in plaintext caches. | P0 |
| SEC-2 | Biometric/device-credential app lock with grace period (existing), now also gating the active OTPs in Messages separately (option). | P0 |
| SEC-3 | `FLAG_SECURE` on the OTP tab of Messages and OTP Detail (option, default on). | P0 |
| SEC-4 | Raw message text never leaves the device. Only masked templates (PRIV-1, §5.7) and masked financial SMS for AI (PRIV-2) are sent; personal messages and OTPs are hard-excluded at the call site. | P0 |
| SEC-5 | Backup excludes OTPs by default; personal messages included only if user opts in. | P0 |
| SEC-6 | Notification listener ignores everything that does not match OTP detector; nothing persisted otherwise. | P0 |

### 5.7 Data sharing & AI — mask first

Decision (2026-12-10): **raw SMS never leaves the device. Everything sent out is masked first.**

| ID | Requirement | P |
|---|---|---|
| PRIV-1 | **Pattern sharing.** When a financial SMS is parsed, the app derives a template by replacing every variable span with a typed token (`{AMOUNT}`, `{ACCT}`, `{MERCHANT}`, `{DATE}`, `{BAL}`, `{REF}`, `{NAME}`, `{PHONE}`), plus sender ID and field mapping. Only the template is uploaded. Server merges templates across users and ships improved patterns back to `PatternEngine`. | P0 |
| PRIV-2 | **Masker runs on device before any network call.** Masks: person names, account/card numbers (all digits), phone numbers, emails, UPI IDs, reference/UTR numbers, OTP codes, addresses. Amounts, merchants and dates become typed tokens with positions, so AI returns a field map and the real values are filled back in locally. | P0 |
| PRIV-3 | **AI parsing path.** Only financial SMS that on-device patterns fail on go to AI, and only after PRIV-2. AI response is a template + field map, which also becomes a PRIV-1 pattern. | P0 |
| PRIV-4 | **Masker is the only exit.** One `OutboundSanitizer` class is the single code path for anything sent to server or AI; network clients accept only its `MaskedPayload` type, never `String` bodies. Unit-tested against a corpus: zero unmasked digits runs ≥ 4, zero names from contacts. | P0 |
| PRIV-5 | **User control.** Settings → Privacy & security: "AI parsing" toggle and "Share message patterns" toggle (both on by default, disclosed in onboarding). Off = fully offline; parsing falls back to on-device patterns only. "Privacy & data sharing" screen shows an example of a masked payload. | P0 |
| PRIV-6 | Personal, OTP and spam categories are never sent, even masked. | P0 |

Onboarding copy (as designed): *"Your messages are stored encrypted on this phone. We share only message patterns, never your texts. Unknown bank SMS may be read by AI, with names and numbers masked."*

### 5.8 Settings
Two groups, kept short:
- **General:** Default SMS app · Notifications · OTP settings · Spam filter · Categories
- **Privacy & security:** App lock · AI parsing · Privacy & data sharing · Backup & export

SIM choice, delivery reports, signature, currency and theme move into sub-screens. Version shown as footer text.

---

## 6. Screen inventory

Legend: **New** = new screen, **Re-skin** = existing screen restyled, **Merge** = existing content moved.

| # | Screen | Section | Type | Design artboard |
|---|---|---|---|---|
| 1 | Welcome / onboarding carousel | Onboarding | New | `Onboarding` |
| 2 | Permissions & Set as default SMS app | Onboarding | New | `DefaultSmsRole` |
| 3 | App lock (biometric) | Security | Re-skin | `AppLock` |
| 4 | Messages inbox with smart tabs | Messages | New | `Main` |
| 5 | Conversation — personal | Messages | New | `Conversation` |
| 6 | Conversation — bank (transaction bubbles) | Messages | New | `BankThread` |
| 7 | Compose / new chat | Messages | New | `Compose` |
| 8 | Global search | Messages | New | `Search` |
| 9 | Spam & blocked | Messages | New | `SpamBlocked` |
| 10 | Archived conversations | Messages | New | (list variant of #4) |
| 11 | Thread action sheet / message info | Messages | New | (sheet, spec only) |
| 12 | Notifications (SMS reply, transaction, OTP) | System | New | `Notifications` |
| 13 | Messages OTP tab (active OTPs on top) | OTP | New | `OtpVault` |
| 14 | OTP detail sheet | OTP | New | `OtpDetail` |
| 15 | OTP heads-up popup | OTP | New | `OtpPopup` |
| 16 | OTP settings & sources | OTP | New | `OtpSettings` |
| 17 | Finance home | Finance | Re-skin | `FinanceHome` |
| 18 | Transactions history | Finance | Re-skin | `Transactions` |
| 19 | Transaction detail | Finance | New | `TransactionDetail` |
| 20 | Bank accounts | Finance | Re-skin | `Accounts` |
| 20b | Credit cards | Finance | New | `CreditCards` |
| 21 | Budgets (4 options A–D, pick one) | Finance | Re-skin | `Budgets`, `BudgetsB`, `BudgetsC`, `BudgetsD` |
| 22 | Bills & subscriptions | Finance | Re-skin | `Bills` |
| 23 | Goals | Finance | Re-skin | `Goals` |
| 24 | ~~Review queue~~ | Finance | Deferred | — |
| 25 | Insights | Insights | Re-skin | `Insights` |
| 26 | Settings root | Settings | Re-skin | `Settings` |
| 27 | Manual entry / edit transaction | Finance | Re-skin | (spec only) |
| 28 | Merchants, Categories, Senders, Patterns | Finance | Re-skin | (spec only, list pattern) |
| 29 | Budget editor, Goal editor, Bill detail | Finance | Re-skin | (spec only, sheet pattern) |
| 30 | Backup & export, Debug | Settings | Re-skin | (spec only) |

Designs cover screens 1–9, 12–26 (24 artboards). The rest reuse the list / sheet / form patterns from those artboards.

---

## 7. Design system — "Luminous Ledger 2"

Direction "Night desk" (December 2026). One layout in two palettes, dark and light. Source: `LL2` in `LuminousLedger2.kt`.

| Token | Dark | Light | Use |
|---|---|---|---|
| `bg` | `#0F1312` | `#F1F4F2` | App background, nav bar |
| `surface-1` | `#181E1C` | `#FFFFFF` | Panels, without borders |
| `surface-2` | `#232B28` | `#E6EBE8` | Tiles, tracks, raised parts |
| `outline` | `rgba(255,255,255,.10)` | `rgba(15,19,18,.10)` | Hairline dividers only |
| `text` | `#ECEFEA` | `#121816` | Primary text, money out |
| `text-muted` | `#9BA7A1` | `#55605B` | Secondary text |
| `primary` / `credit` | `#6FE3C4` | `#0B7A62` | Actions, active states, money in |
| `on-primary` | `#04211A` | `#FFFFFF` | Text on primary |
| `debit` | `#FF7A70` | `#BF2C24` | Problems only: overdue, failed, over budget, delete |
| `warning` | `#F2B85C` | `#8A5300` | Due soon, budget 80 % |
| `bar` | `#7E8A84` | `#8A958F` | Chart series other than the highlighted one |

| Other | Value | Use |
|---|---|---|
| Display font | Plus Jakarta Sans 700–800 | Titles, amounts, OTP codes |
| Body font | Inter 400–600 | Everything else |
| Radius | 12 (chips/tiles), 14 (cards), 24 (sheets) | |
| Touch target | ≥ 44 dp | |

Rules: transaction amounts always carry a sign; totals and tiles show whole units (`Money.whole`); money out is plain text colour, never red; OTP codes in display font, 4-px letter-spacing, grouped 3+3.

---

## 8. Architecture changes

### 8.1 New modules / packages
```
sms/
  role/        DefaultSmsRoleManager (RoleManager wrapper, mode state flow)
  deliver/     SmsDeliverReceiver, MmsWapPushReceiver, HeadlessSmsSendService
  send/        SmsSender (SmsManager, multipart, per-SIM, sent/delivered PendingIntents)
  sync/        TelephonySyncWorker (initial import), SmsContentObserver
  classify/    InboxClassifier (category pipeline, sender rules)
otp/
  OtpDetector (pure Kotlin, unit-tested), OtpRepository, OtpNotifier,
  OtpNotificationListener (NotificationListenerService), OtpCleanupWorker
messaging/
  ConversationRepository, MessageRepository, ContactResolver, NotificationBuilder
ui/messages, ui/otp, ui/finance (existing screens moved), ui/onboarding
```

### 8.2 Data model additions (Room, SQLCipher)
| Entity | Key fields |
|---|---|
| `ConversationEntity` | `threadId` (PK), `address(es)`, `displayName`, `category`, `isPinned`, `isMuted`, `isArchived`, `isBlocked`, `lastMessageAt`, `unreadCount`, `bankBrandKey?` |
| `MessageEntity` | `id`, `providerId` (Telephony `_id`), `threadId`, `address`, `body`, `timestamp`, `direction` (IN/OUT), `status` (PENDING/SENT/DELIVERED/FAILED), `subId`, `category`, `transactionId?`, `otpId?`, `isStarred` |
| `MessageFts` | FTS4 over `body`, `address`, `displayName` |
| `OtpEntity` | `id`, `code`, `issuer`, `purpose`, `amountMinor?`, `merchant?`, `source` (SMS/APP), `sourcePackage?`, `messageId?`, `receivedAt`, `expiresAt`, `copiedAt?` |
| `SenderRuleEntity` | `addressPattern`, `category`, `createdBy` (USER/AUTO) |
| `BlockedSenderEntity` | `address`, `reason`, `createdAt` |

`RawSmsEntity` is kept for the finance pipeline; `MessageEntity.rawSmsId` links them so transaction ⇄ message navigation works. Migration: existing `RawSmsEntity` rows are backfilled into `MessageEntity` on first launch of 2.0.

### 8.3 Pipeline (Full mode)
```
SMS_DELIVER ─▶ SmsDeliverReceiver
   ├─ write to Telephony provider (required for default app)
   ├─ MessageRepository.insert
   ├─ OtpDetector ──▶ OtpRepository + OtpNotifier (heads-up, copy)
   ├─ InboxClassifier ──▶ category
   ├─ SmsProcessor (existing) ──▶ TransactionEntity (if financial)
   └─ NotificationBuilder (category channel, coloured amount, reply action)
```
Companion mode uses `SMS_RECEIVED` with the same steps minus the provider write.

### 8.4 Manifest / permissions
Add: `SEND_SMS`, `RECEIVE_MMS`, `RECEIVE_WAP_PUSH`, `READ_CONTACTS`, `READ_PHONE_STATE` (SIM selection), `BIND_NOTIFICATION_LISTENER_SERVICE` (service), optional `SYSTEM_ALERT_WINDOW` (P2). Keep existing READ_SMS, RECEIVE_SMS, POST_NOTIFICATIONS, INTERNET.

---

## 9. Play Store policy & compliance (critical)

- SMS permissions are restricted. Eligible use case: **Default SMS handler**. Play Console Permissions Declaration Form must be filed with a demo video showing the default-handler prompt and core messaging.
- Companion mode (non-default) uses READ_SMS under the "SMS-based money management" exception — keep this declaration as fallback, and confirm it is still allowed alongside default-handler declaration before release.
- Notification listener usage must be disclosed in-app (prominent disclosure before the system settings screen) and in the privacy policy.
- Data safety form: messages processed and stored on device. Declare data shared: masked financial SMS templates (to SpendVault server) and masked financial SMS (to AI provider, OpenRouter) for app functionality; both user-controllable (PRIV-5). No raw message content leaves the device.
- Privacy policy must describe the masker (PRIV-2) and the pattern-sharing server.

---

## 10. Phased delivery

| Phase | Scope | Est. |
|---|---|---|
| **P0-a Foundation** | Role manager, deliver receivers, Telephony sync, MessageEntity/Conversation/FTS, migration | 2 wk |
| **P0-b Messaging UI** | Inbox + tabs, conversation, compose, send, notifications with reply, search, spam/block | 3 wk |
| **P0-c OTP** | OtpDetector (+ test corpus ≥ 300 real-world samples), vault, heads-up notification, listener service, cleanup | 1.5 wk |
| **P0-d Smart transactions** | Transaction bubbles, bill cards, inbox amount chips, thread → transaction links | 1 wk |
| **P0-e Finance re-skin** | Move finance screens under Finance tab, apply LL2 tokens | 1.5 wk |
| **P0-f Hardening** | Onboarding, permissions flows, Play declaration video, perf, QA on Samsung/Xiaomi/Pixel dual-SIM | 1.5 wk |
| **P1** | MMS display, scheduled send, smart cards, auto-cleanup, refund/failed detection, messaging insights | — |

---

## 11. Testing

- Unit: `OtpDetector` and `InboxClassifier` against a labelled corpus (Indian banks, wallets, e-commerce, government, international); false-positive rate on amounts < 0.5 %.
- Instrumented: default-role grant/revoke, send/deliver/fail on emulator with two SIMs, notification reply.
- Migration test: 1.x DB → 2.0 with existing transactions intact.
- Manual device matrix: Pixel (stock), Samsung One UI, Xiaomi HyperOS (aggressive background limits, autostart), OnePlus.

## 12. Open questions
1. Keep brand name **SpendVault**, or rename toward messaging (store listing positioning)?
2. Should OTP Vault require separate biometric unlock by default?
3. Spam: on-device heuristics only, or ship a small TFLite text classifier (≈ 1 MB)?
4. Free vs Premium split — is OTP from other apps / AI categorization Premium?
5. Budgets layout: option A, B, C or D?
6. Pattern server: retention period for templates, and does it need per-user IDs at all (prefer none)?
