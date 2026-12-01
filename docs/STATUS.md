# Status

Update this in every PR. Keep it short. Last updated: Tue 1 Dec, 12:00.

## Deadlines
- **Tue 1 Dec midday:** core flow works end to end; blindfolded test.
- **Tue 1 Dec evening:** feature freeze.
- **Wed 2 Dec 9:45 a.m.:** five-minute pitch with live demo.

## Backend (Elikem): all priorities built, waiting for review
| # | Task | State |
|---|---|---|
| 1 | PIN + call session: * repeat, 0 help, # back, silence ladder, lockout | Built (#5, #7, #9, #15) |
| 2 | Balance by voice, behind her PIN once per call | Built (#6) |
| 3 | Send: full-name read-back, spoken confirmation, cooling-off over 200 cedis | Built (#8) |
| 4 | Receive: her phone rings with who sent how much | Built (#10) |
| 5 | Receipt replay: 9 = last transactions | Built (#5) |
| 6 | English / Dagbani, chosen on the first call, remembered | Built (#5); Dagbani recordings to come |
| 7 | Agent cash-out with note breakdown on the call and the agent screen | Built (#4, #11) |
| 8 | Trusted helper alerts (SMS and voice), never the PIN | Built (#2, #14) |
| — | Keypad practice on the first call; stray-# fix; prompts-file check; demo resets | Built (#9, #12) |
| — | Review fixes (PIN lock under parallel guesses, privacy before the PIN, …) | Built (#15) |
| — | Africa's Talking voice adapter (real phone line; not tried live) | Built (#16) |
| — | USSD error safety | Built (#13, independent) |

**Merge order:** #2 → #3 → … → #12 → #14 → #15 → #16 (each one's base moves to `main` as the one below merges).
#13 goes into `main` any time. Fastest review: one pass over the compare view `main...backend/at-voice`.

## Today
| Who | Lane | Task |
|---|---|---|
| Elikem + Joey | contract | Agree and freeze `docs/VOICE.md` (this PR) |
| Joey | voice | **Done and tested by hand (cash-out + notes, send, receive ring, first call, wrong PIN, `#` back):** `static/talk/` on current backend; `notes` on the agent screen; `?phone=`; prompts file (7 keys, `PromptsFileTest` passes); female offline voice with a picker; restyled page. **Also on `voice/real-sms-ui`:** SMS badge on the phone ("Sent to her real phone" / "Not delivered"; nothing for simulated) and a "TideWise calling you back" ring for reason CALLBACK. **Still open:** Dagbani recordings (recording sheet ready, no speaker yet) |
| Elikem + Joey | demo | One branch with both the backend and `static/talk/`; rehearse on the demo laptop with Wi-Fi off (`DEMO-RUNBOOK`, `stage-check.ps1`) |
| Paa Akwasi | testing | Blindfolded test at midday; `first-call` reset before each tester; findings in `docs/test-findings.md` |
| Rahinatu | business | Business model, interviews, consent, agent training plan; Dagbani recordings (incl. `lang.first` in both languages) |

**Afternoon:** fix only what the blindfolded test finds. **Evening:** feature freeze, then a full five-minute rehearsal.

## Done
- Susu build (parked): collector app, SMS receipts, USSD, score, lender page, disputes. Its backend, PIN hashing, rate limits, SMS outbox and demo console are reused.

## Requests (one lane asking another)
- Backend → voice: record every key in `docs/VOICE.md` ("Prompt keys and English text"); `lang.first` needs both languages.
- Backend → voice: the agent screen should show `notes` from the cash-out response.
- Voice → backend (SMS texts, `SmsTexts`; not edited by Joey):
  - No text says it is a prototype or uses sample data. Add a short mark, e.g. "TideWise (demo)" at the start, or "Sample data." at the end.
  - `wallet_held` says "call TideWise and press 4" but names no number. With the SMS-only method there is nothing to call. Name the number, or say "use the TideWise phone".
  - `wallet_cashout` says "Notes 1x50". Reads badly aloud on a screen reader: "1 note of 50" or "one 50-cedi note".
  - `wallet_cashout` and `wallet_sent` show the balance. It is her own phone, so OK; confirm that is intended, since anyone holding the phone sees it.
  - Helper alerts (`wallet_alert.*`) are good: no balance, no PIN. Keep it that way.
- Voice → backend: `POST /api/voice/sms` is not on `backend/real-phone` (67b97a4), so it is not in `docs/VOICE.md` yet. Push it, with the request body and the signature header, so the contract PR can name them.

## Open questions
- Twi: in the code, not offered (the brief asks for English and Dagbani). Keep it out of the menu?
- 1 cedi spoken as a coin, 2 cedis as a note: OK?
- Real Africa's Talking number on stage, or browser phone only? Default: browser phone only.
- Known and left until after the freeze: anyone can look up a cash-out by its id (`GET /api/agent/cashouts/{id}`).
