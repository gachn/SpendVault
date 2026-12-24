# SpendVault — manual QA checklist

Run on all three: **Pixel** (stock Android 14/15), **Samsung** (One UI, dual-SIM), **Xiaomi** (HyperOS/MIUI, dual-SIM).
Use a debug build unless a step says otherwise. Mark each box per device: ✅ pass · ❌ fail (file a bug) · ➖ n/a.

## 1. Onboarding (fresh install)

| # | Check | Pixel | Samsung | Xiaomi |
|---|-------|:-----:|:-------:|:------:|
| 1.1 | Cold start shows the splash (teal vault mark on dark background) that fades into the 3-step intro: inbox preview → OTP card with copy icon → privacy step | | | |
| 1.2 | Privacy step shows the exact copy and "Privacy & data sharing" opens the Privacy screen; Back returns to the intro | | | |
| 1.3 | "Skip" and "Get started" both land on "Set SpendVault as your SMS app" (Step 2 of 2) | | | |
| 1.4 | "Set as default SMS app" shows the system role dialog; accepting then asks for Contacts + Notifications | | | |
| 1.5 | After granting, the Messages tab fills; "Importing your messages… n of N" shows during the first import and disappears when done | | | |
| 1.6 | Declining the role dialog falls back to Companion mode: asks only for SMS read/receive (+ contacts, notifications), inbox shows the Companion banner | | | |
| 1.7 | "Not now — use read-only mode" goes straight to Companion mode | | | |
| 1.8 | Denying SMS entirely shows the permission rescue screen; "Open settings" works after a permanent deny | | | |
| 1.9 | Kill and relaunch: onboarding does not show again | | | |

## 2. Default role grant / revoke

| # | Check | Pixel | Samsung | Xiaomi |
|---|-------|:-----:|:-------:|:------:|
| 2.1 | Companion banner "Set default" grants the role from the inbox; banner disappears | | | |
| 2.2 | System Settings → Default apps → SMS → pick the stock app, return: toast "no longer your default SMS app", Companion banner back, no crash | | | |
| 2.3 | After revoke, composing/replying opens the system SMS app (no silent failure) | | | |
| 2.4 | After revoke, a reply from an old notification shows the "open the chat to reply" toast and does not send | | | |
| 2.5 | Re-granting restores in-app sending without restarting the app | | | |
| 2.6 | Xiaomi: role grant survives the MIUI "autostart"/battery-saver prompt; incoming SMS still arrive after a reboot | ➖ | ➖ | |

## 3. Send / receive / deliver

| # | Check | Pixel | Samsung | Xiaomi |
|---|-------|:-----:|:-------:|:------:|
| 3.1 | Receive an SMS while app is closed: notification on the right channel, thread opens on tap | | | |
| 3.2 | Receive while the thread is open: no heads-up, message appears in place | | | |
| 3.3 | Send a short SMS: status goes Sending → Sent → Delivered (if the carrier reports it) | | | |
| 3.4 | Send a long (multipart, >160 chars / Unicode) SMS: arrives as one message | | | |
| 3.5 | Dual-SIM: SIM picker appears; message goes out on the chosen SIM; received SMS show the right SIM | ➖ | | |
| 3.6 | Airplane mode send → Failed; tap the bubble retries | | | |
| 3.7 | Messages sent from SpendVault appear in the stock app's history (and vice versa in Companion mode) | | | |
| 3.8 | Search finds a word inside an old imported message | | | |

## 4. OTPs

| # | Check | Pixel | Samsung | Xiaomi |
|---|-------|:-----:|:-------:|:------:|
| 4.1 | Bank OTP SMS → OTP notification with the code and a Copy action; Copy puts it on the clipboard | | | |
| 4.2 | Tapping the OTP notification opens Messages on the OTP chip with that code's detail sheet | | | |
| 4.3 | Messages → OTP shows active codes on top with a countdown; expired codes disappear from there and clean up after the configured time | | | |
| 4.4 | Screenshot / screen recording on the OTP chip is blocked (FLAG_SECURE), and the app switcher preview is blank | | | |
| 4.5 | Settings → OTP settings opens OTP settings directly; Back returns to Settings | | | |
| 4.6 | OTP biometric lock (if enabled) hides the active codes behind Unlock, and inbox chips show only "OTP" | | | |
| 4.7 | Notification-access OTPs from another app (optional) appear under Messages → OTP while active | | | |

## 5. Notification reply

| # | Check | Pixel | Samsung | Xiaomi |
|---|-------|:-----:|:-------:|:------:|
| 5.1 | Inline reply from the notification sends and the notification clears | | | |
| 5.2 | "Mark read" action clears the notification and the unread badge | | | |
| 5.3 | Reply from the lock screen asks for unlock first (per system setting) | | | |

## 6. Transaction colours and links

| # | Check | Pixel | Samsung | Xiaomi |
|---|-------|:-----:|:-------:|:------:|
| 6.1 | Debit SMS bubble and inbox chip are red (− ₹…), credit are green (+ ₹…) | | | |
| 6.2 | Tapping a transaction bubble or an inbox chip opens Transaction detail | | | |
| 6.3 | Transaction notification tap opens Transaction detail | | | |
| 6.4 | Editing category in Transaction detail reflects in Finance totals | | | |

## 7. Upgrade over an existing install (database migration)

Install an older internal build (DB v21), import SMS, create a budget and a goal, enable app lock. Then install the current build over it (no uninstall).

| # | Check | Pixel | Samsung | Xiaomi |
|---|-------|:-----:|:-------:|:------:|
| 7.1 | App opens without crash; app lock still asks for unlock | | | |
| 7.2 | All transactions, budgets, goals, categories and settings are intact | | | |
| 7.3 | Existing bank SMS show in the Messages inbox, read, grouped by sender, with red/green chips | | | |
| 7.4 | After the Telephony import finishes, no duplicate messages per thread | | | |

## 8. Lock and privacy

| # | Check | Pixel | Samsung | Xiaomi |
|---|-------|:-----:|:-------:|:------:|
| 8.1 | App lock covers Messages, conversation, OTPs, Transaction detail and deep links from notifications | | | |
| 8.2 | Backgrounding longer than the grace period re-locks | | | |
| 8.3 | With a proxy (e.g. mitmproxy on a debug build), no request body contains message text, account numbers or phone numbers | | | |
