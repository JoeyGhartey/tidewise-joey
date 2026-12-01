# Voice contract: backend ↔ talking phone ↔ agent screen

**Status: PROPOSED for the freeze, Tue 1 Dec.** Written from what is built on `backend/at-voice` (PRs #2 to #12 and #14 to #16).
Elikem and Joey agree it, then it's frozen: after that, any change is a `[CONTRACT]` PR both of them approve.
Prototype: simulated wallet, sample data only.

## The idea
The backend runs each call as a series of **steps**. Each step says what to play, which keys to collect, and whether
to hang up. The backend interprets every key, so the browser phone (`demo.html`, `static/voice-console/`) and a
later Africa's Talking line behave the same. The phone never decides anything about money or the menu.

## Step (every voice endpoint returns this)
```json
{
  "callId": "c_gzh8csva7x",
  "state": "CASHOUT_READBACK",
  "lang": "en",
  "say": [
    { "key": "cashout.readback", "text": "Kofi at Aboabo Market wants to give you 70 cedis cash.",
      "parts": [ {"key": null, "text": "Kofi"}, {"key": "cashout.readback.1", "text": "at"},
                 {"key": null, "text": "Aboabo Market"}, {"key": "cashout.readback.2", "text": "wants to give you"},
                 {"key": null, "text": "70 cedis", "amount": "70.00"}, {"key": "cashout.readback.3", "text": "cash."} ] },
    { "key": "cashout.notes", "text": "You will get one 50-cedi note and one 20-cedi note.",
      "parts": [ {"key": "cashout.notes.1", "text": "You will get"},
                 {"key": null, "text": "one 50-cedi note and one 20-cedi note",
                  "notes": [ {"note": 50, "count": 1}, {"note": 20, "count": 1} ]} ] },
    { "key": "cashout.confirm", "text": "Press 1 to approve, or 2 to refuse." }
  ],
  "input": { "maxDigits": 1, "timeoutSec": 15, "secret": false, "finishOnKey": null },
  "end": false,
  "stepId": 7
}
```

| Field | Meaning |
|---|---|
| `say` | Play in order. For each item, play `/voice/{lang}/{key}.mp3` if it exists, else speak `text` (English). May be **empty**: play nothing and keep waiting (see "stray #"). |
| `say[].parts` | Only when the prompt has placeholders. Recorded pieces are `{key}.1`, `{key}.2`, ... and filled-in values have `key: null`. Punctuation alone (the "." after a value) gets no piece, so every piece can be recorded. A money value also has `amount` ("70.00"); a cash-out note breakdown has `notes` ([{note, count}]), so number and note clips can be played instead of the English `text`. |
| `input` | `null` when nothing is collected. |
| `input.maxDigits` | 1 = a menu: send each key at once. More = typing: collect digits. |
| `input.finishOnKey` | `"#"` while typing (number, amount, PIN); `null` on menus. |
| `input.secret` | `true` = the PIN: one identical beep per key, show dots, never speak or show the digits. |
| `input.timeoutSec` | Silence allowed after `say` finishes, before calling `/timeout`: 15 on menus and the practice offer, 20 while typing. |
| `end` | `true` = play `say`, then hang up. |
| `stepId` | New on every response. Send it back with every `/input` and `/timeout`. |
| `lang` | `en`, `dag` (or `twi`, kept in code, not offered). The recording folder to try first. |

### How the phone collects keys
- **`*` at any time:** send `"*"` at once and clear anything typed. The backend repeats the current prompt.
- **Menus** (`maxDigits` 1): send each key at once, including `0` and `#`.
- **Typing** (`maxDigits` > 1): add digits to a buffer.
  - **Send** it when it reaches `maxDigits`, or when `#` is pressed. Send the buffer without the `#`.
  - **`#` with nothing typed** sends `""` (or `"#"`): that means "back".
- **Timeouts:** after `say` has finished, wait `timeoutSec`, then `POST /timeout` with the `stepId`.
- **409 `STALE_STEP`:** ignore it. You already have a newer step.
- **Empty `say`:** play nothing, and start the silence timer again.

## Keys (FIN-B: every step, * repeats and 0 gives help)
| Key | Meaning |
|---|---|
| `*` | Repeat the current prompt, everywhere. While typing it also throws away what was typed. |
| `0` | Help, on every one-key menu. While typing a number, amount or PIN, `0` is a digit. |
| `#` alone | Back to the main menu, from a menu or while typing. At a send read-back or the PIN it cancels; at a cash-out PIN it refuses. |
| `9` | On the main menu: last transactions. |
| Wrong key | "Sorry, that key is not on the menu." then the same prompt. The third wrong key in a row also plays the help. Never a hang-up. |
| Silence | 1st: the prompt again. 2nd: the help, then the prompt. 3rd: "We did not hear anything. Goodbye." |

During **keypad practice**, `*`, `0` and `#` are lesson answers, not repeat, help or back.

**Stray `#`:** a full 10-digit number or 4-digit PIN is sent at its last digit, but the prompt says "then press hash".
So after such an entry, one lone `#` is ignored. The reply is the same step with an empty `say`. Any other key or a
silence clears it, so `#` twice still goes back.

## Rules the backend enforces
- **PIN:** typed only on her own keypad (`secret: true`). It's never stored, logged, spoken or returned. BCrypt hash. 3 wrong tries lock voice payments for 15 minutes from the third (shared by balance, send and cash-out, across calls; parallel guesses are checked one at a time) and end the call.
- **Balance and last transactions** need her PIN once per call. A correct PIN while sending also opens them.
- **Read-back before money moves:** a send is always number → amount → read-back → `1` → PIN. A cash-out is always read-back with the agent, amount and notes → `1` → PIN. No path skips the read-back.
- **Funds and the daily limit** (500 cedis, send plus cash-out, Accra day) are checked only after a correct PIN.
- **Cooling-off:** a send **over** 200 cedis leaves her balance at once but waits 2 minutes before the receiver gets it. She can cancel with 2 right away, or with 4 on a later call. No PIN is needed to cancel.
- **Cash-out:** the agent never touches her phone, and never sees her PIN or balance (`DECLINED` hides why). Cash is whole cedis.
- **Every confirmation is spoken; SMS is a backup.** Received money rings her phone.

## Call states, prompt keys and keys
`[...]` = only when it applies. Prompts are at most two short sentences.

| State | Say | Input | Keys |
|---|---|---|---|
| `LANGUAGE_FIRST` | `lang.first` | menu | 1 English, 2 Dagbani → `PRACTICE_OFFER` |
| `PRACTICE_OFFER` | `practice.offer` | menu, 15 s | any key → `PRACTICE`; silence → main menu |
| `PRACTICE` | `practice.intro`, then one of `practice.5` `.2` `.1` `.0` `.star` `.hash` | menu | the lesson's key → `practice.good`, next lesson; wrong → `practice.wrong`; 3 wrong → `practice.later`, next lesson; after the last → `practice.good`, `practice.done`, welcome, main menu. 1st silence repeats, 2nd skips to the menu |
| `MAIN_MENU` | `main.welcome`, `main.keys`, [`main.news`], `main.menu`, [`main.cancel_held`] | menu | 1 balance, 2 send, 3 language, 9 last transactions, [4 cancel the waiting send], # menu again. Before her PIN, `main.news` says only THAT there is news; who sent how much comes after the PIN |
| `PIN` | `pin.enter` (send, cash-out) or `pin.enter_view` (balance, history) | PIN | 4 digits; wrong → `pin.wrong` + the PIN prompt; # alone cancels |
| `PIN_LOCKED` | `pin.locked` | none, `end` | |
| `BALANCE` | [`receive.missed` ×≤3, `receive.more`, right after the PIN], [`balance.held` …], `balance.say` | menu | 9 last transactions, # main menu |
| `HISTORY` | `history.say` with `history.item.*` inside, or `history.none` | menu | 9 again, # main menu |
| `SEND_NUMBER` | `send.enter_number` (or `send.unknown_number`, `send.self`) | number (10, #) | # alone → main menu |
| `SEND_AMOUNT` | `send.enter_amount` (after a bad amount: `common.invalid` first) | amount (5, #) | whole cedis 1 to 10000; # alone → main menu |
| `SEND_READBACK` | `send.readback` | menu | 1 → PIN; 2 or # → `send.cancelled` + main menu |
| after the send PIN | `send.done` + main menu; or `SEND_HELD`; or `send.insufficient` / `limit.daily` + main menu | | |
| `SEND_HELD` | `send.held` | menu | 2 → `send.held_cancelled` + main menu (or `send.too_late`); # → main menu |
| `RECEIVE_ALERT` | `receive.intro`, `receive.say` ×≤3, [`receive.more`], `receive.menu` | menu | 1 main menu, # → `main.goodbye`, `end` |
| `HELPER_ALERT` | `helper.intro`, `helper.send` or `helper.cashout`, `helper.menu` | menu | # → `main.goodbye`, `end`. To her trusted contact: no balance, no PIN, no menu |
| `CASHOUT_READBACK` | `cashout.readback`, `cashout.notes`, `cashout.confirm` | menu | 1 → PIN; 2 → `cashout.refused`, `end`. Silence ×3, hang-up or decline also refuse |
| after the cash-out PIN | `cashout.done`, `cashout.count`, `main.goodbye`, `end`; or `cashout.insufficient` / `limit.daily` + `main.goodbye`; or `cashout.expired` | | |
| `LANGUAGE` | `lang.menu` | menu | 1 English, 2 Dagbani → `lang.set` + main menu; # main menu |
| `DONE` | a goodbye (`main.goodbye`, `common.timeout_goodbye`, `main.not_registered`, …) | none, `end` | |
| `RINGING` | (not sent to the phone; the call is waiting to be answered) | | |

Help keys: `help.main`, `help.info` (balance and history), `help.send_number`, `help.amount`, `help.readback`,
`help.pin`, `help.language`, `help.held`, `help.receive`, `help.helper`, `help.cashout`. Errors: `common.invalid`, `common.error`.

## Prompt keys and English text
The backend's built-in English is below. The voice lane's `backend/src/main/resources/voice/prompts_en.properties`
replaces any key it has (same `{placeholders}`). Keys are fixed once frozen; wording can still improve.

| Key | English |
|---|---|
| `lang.first` | Welcome to TideWise. Press 1 for English, or 2 for Dagbani. *(record in both languages)* |
| `lang.menu` | Press 1 for English, or 2 for Dagbani. |
| `lang.set` | Language changed. |
| `practice.offer` | To practise the keypad first, press any key. To skip, just wait. |
| `practice.intro` | Practice only, no money moves. Never type your PIN here. |
| `practice.5` | Find the middle key, in the second row. That is 5, press it. |
| `practice.2` | Move up one row to 2. Press it. |
| `practice.1` | Left of 2 is 1. Press it. |
| `practice.0` | Bottom middle is 0, for help. Press it. |
| `practice.star` | Left of 0 is star, to repeat. Press it. |
| `practice.hash` | Right of 0 is hash, to go back or finish. Press it. |
| `practice.wrong` | That is {key}. Try again. |
| `practice.good` | Good. |
| `practice.later` | We can practise again later. |
| `practice.done` | Practice complete. Star repeats, 0 is help, and hash goes back. |
| `main.welcome` | Welcome to TideWise, {name}. |
| `main.keys` | Press star to repeat a message, or 0 on a menu for help. |
| `main.menu` | Press 1 for your balance, 2 to send money, 9 for your last transactions, or 3 for language. |
| `main.news` | There is news about your money. Press 1 and your PIN to hear it. |
| `main.cancel_held` | Press 4 to cancel the payment that is waiting. |
| `main.not_registered` | This number has no TideWise wallet yet. Goodbye. |
| `main.goodbye` | Thank you for using TideWise. Goodbye. |
| `pin.enter` | Enter your 4-digit PIN on your keypad. |
| `pin.enter_view` | To hear your account, enter your 4-digit PIN on your keypad. |
| `pin.wrong` | That PIN is not right, you have {tries} left. Enter your PIN again. |
| `pin.locked` | Too many wrong PINs, so payments are locked for {minutes} minutes. Goodbye. |
| `balance.say` | Your balance is {balance}. Press hash for the main menu, or 9 for your last transactions. |
| `balance.held` | {amount} is waiting to be sent to {name}. |
| `history.say` | Your last transactions. {items} Press star to hear them again, or hash for the main menu. |
| `history.none` | You have no transactions yet. Press hash for the main menu. |
| `history.item.SEND_OUT` | {amount} sent to {name}. |
| `history.item.SEND_IN` | {amount} received from {name}. |
| `history.item.CASHOUT` | {amount} cash out with {name}. |
| `history.item.DEPOSIT` | {amount} added to your wallet. |
| `history.item.SEND_HELD` | {amount} to {name}, waiting to be sent. |
| `history.item.SEND_CANCELLED` | {amount} to {name}, cancelled. |
| `history.item.SEND_REFUND` | {amount} came back to your wallet. |
| `send.enter_number` | Enter the 10-digit number to send to, then press hash. |
| `send.unknown_number` | That number has no TideWise wallet. Enter the number again, then press hash. |
| `send.self` | You cannot send money to your own number. Enter another number, then press hash. |
| `send.enter_amount` | Enter the amount in cedis, then press hash. |
| `send.readback` | You are sending {amount} to {name}. Press 1 to confirm, or 2 to cancel. |
| `send.done` | Sent {amount} to {name}. Your balance is {balance}. |
| `send.cancelled` | Cancelled. No money was sent. |
| `send.insufficient` | You do not have enough money for this. Your balance is {balance}. |
| `send.held` | {amount} will go to {name} in {wait}. Press 2 now to cancel, or hash to finish. |
| `send.held_cancelled` | Cancelled, {amount} is back in your wallet. Your balance is {balance}. |
| `send.too_late` | That money has already been sent, so it cannot be cancelled. |
| `limit.daily` | This is over your daily limit. You can still use {remaining} today. |
| `receive.intro` | This is TideWise. |
| `receive.say` | {name} sent you {amount}. |
| `receive.more` | You also have {more}. Press 9 on the main menu to hear them. |
| `receive.menu` | Press 1 for the main menu, or hash to end the call. |
| `receive.missed` | While you were away, {name} sent you {amount}. |
| `helper.intro` | This is TideWise, with a safety alert. |
| `helper.send` | {owner} is sending {amount} to {name}. |
| `helper.cashout` | {owner} took out {amount} cash with {name}. |
| `helper.menu` | If this was not expected, please call {first}. Press star to hear this again, or hash to end the call. |
| `cashout.readback` | {name} at {place} wants to give you {amount} cash. |
| `cashout.notes` | You will get {notes}. |
| `cashout.confirm` | Press 1 to approve, or 2 to refuse. |
| `cashout.done` | Approved, {amount} withdrawn. Your balance is {balance}. |
| `cashout.count` | Count them: {notes}. |
| `cashout.refused` | Refused, no money was taken. Goodbye. |
| `cashout.expired` | This cash out request has ended. Ask the agent to send it again. |
| `cashout.insufficient` | You do not have enough money for this cash out. Your balance is {balance}. |
| `common.invalid` | Sorry, that key is not on the menu. |
| `common.timeout_goodbye` | We did not hear anything. Goodbye. |
| `common.error` | Sorry, something went wrong. Please try again later. |
| `help.main` | Press star to hear a message again, or hash to go back. Names and amounts are read to you before you confirm. |
| `help.info` | Press hash to go back to the main menu. Press star to hear this again. |
| `help.send_number` | Type the 10-digit phone number, then press hash. Press hash alone to go back. |
| `help.amount` | Type the amount in whole cedis, then press hash. Press hash alone to go back. |
| `help.readback` | Press 1 if the name and amount are right, or 2 to cancel. Press star to hear them again. |
| `help.pin` | Type your 4-digit PIN on your own keypad, nobody else ever needs it. Press hash alone to cancel. |
| `help.language` | Press 1 for English, or 2 for Dagbani. You can change it later from the main menu. |
| `help.held` | Press 2 to cancel this payment and keep your money, or hash to let it go. |
| `help.receive` | Press star to hear this again, 1 for the main menu, or hash to end the call. |
| `help.helper` | This is only an alert, you never need her PIN. Press star to hear it again, or hash to end the call. |
| `help.cashout` | Press 1 to approve this cash out with your PIN, or 2 to refuse it. The agent never needs your PIN. |

**Values the backend fills in:**
- **Amounts** are spoken as "50 cedis", "1 cedi", "12 cedis 50 pesewas" (with `amount` on the part).
- **`{notes}`** is "one 50-cedi note and one 20-cedi note". Counts are words and values are numbers; 1 cedi is a coin (with `notes` on the part).
- **Names:** `{name}` is the receiver's full name in `send.*`, the sender's full name in `receive.*`, and the agent's first name in `cashout.readback`. Names in history items are "Rabi at Kalpohin, Tamale".
- **The rest:** `{tries}` is "2 tries" or "1 try"; `{wait}` is "2 minutes"; `{more}` is "2 more payments".

**Recordings:** `backend/src/main/resources/static/voice/{en|dag}/{key}.mp3`, recorded by native speakers. Never
machine-translated, never text-to-speech. A prompt with placeholders is split into `{key}.1.mp3`, `{key}.2.mp3`, ...
around the values. Until a recording exists, the phone speaks the English text.

## Endpoints
All errors use `{"success": false, "code", "error"}`.

| Method | Path | Body | Returns | Who calls it |
|---|---|---|---|---|
| POST | `/api/voice/calls` | `{phone}` | Step | phone: she dials |
| POST | `/api/voice/calls/{callId}/input` | `{digits, stepId}` | Step | phone: keys |
| POST | `/api/voice/calls/{callId}/timeout` | `{stepId}` | Step | phone: silence |
| POST | `/api/voice/calls/{callId}/answer` | none | Step | phone: she answers a ringing call |
| POST | `/api/voice/calls/{callId}/hangup` | none | `{ok}` | phone: hang up, or decline a ringing call (refuses a cash-out) |
| POST | `/api/voice/flash` | `{phone}` | `{ok}` | phone: she flashes; the backend rings her back free |
| POST | `/api/voice/at` (+ `/at/{callId}/input`, `/at/{callId}/timeout`) | AT form fields | AT voice XML | a real Africa's Talking line (not the demo): the same Steps as `<GetDigits>`/`<Say>`/`<Play>` |
| GET | `/api/demo/phones/{phone}/incoming` | none | `{ringing, callId, reason}` | phone: poll every 1 s |
| POST | `/api/agent/cashouts` | `{agentId, customerPhone, amount}` | 201 `{id, status, customerFirstName, amount, agentName, notes}` | agent screen |
| GET | `/api/agent/cashouts/{id}` | none | `{id, status, customerFirstName, amount, agentName, notes}` | agent screen: poll every 1 s |

**Incoming `reason`:** `CASHOUT_APPROVAL` (an agent is waiting), `HELPER_ALERT` (a safety alert to her trusted contact, on a send or cash-out of 200 or more; also by SMS), `RECEIVED` (money arrived), `CALLBACK` (after a flash; at most 5 per phone per 10 minutes, then 429).
One ring at a time, in that priority. A safety alert replaces an unanswered `RECEIVED` ring: that money is still read at the start of her next call. There's no `RECEIVED` ring while she is on a call; she hears it at the start of her next one. A ring lasts 2 minutes.

**Cash-out `status`:**
- `WAITING_APPROVAL` → `APPROVED` | `REFUSED` | `EXPIRED` (2 min) | `PIN_LOCKED` | `DECLINED`.
- `DECLINED` means not enough money or over the limit. It's one status on purpose, so the agent learns nothing about her balance.
- `notes` is `[{note, count}]`, the same list she hears. There's no login on the agent screen (prototype).

**Error codes:**

| HTTP | Code | When |
|---|---|---|
| 400 | `BAD_REQUEST`, `SEND_TO_SELF` | Bad amount (cash-out: whole cedis 1 to 1000), or sending to yourself |
| 404 | `CALL_NOT_FOUND`, `WALLET_NOT_FOUND`, `AGENT_NOT_FOUND`, `NOT_FOUND` | Unknown call, wallet, agent or demo route |
| 409 | `CALL_ENDED`, `NOT_ANSWERED`, `NOT_RINGING`, `STALE_STEP`, `CASHOUT_PENDING` | Call is over; keys before answering; answering twice; an old `stepId`; one cash-out already waiting |
| 429 | `RATE_LIMITED` | More than 5 cash-out requests, or 5 flashes, for one phone in 10 minutes |

**Demo-only** (refused unless `DEMO_ENABLED=true`, which is on for the hackathon):

| Method | Path | What |
|---|---|---|
| GET | `/api/demo/wallets` | `[{phone, firstName, name, place, balance, lang, languageChosen, locked}]`, never a PIN |
| GET | `/api/demo/agents` | `[{id, name, firstName, place}]` |
| GET | `/api/demo/sms?phone=` | SMS outbox |
| POST | `/api/demo/wallets/{phone}/unlock` | Clear a rehearsal PIN lock |
| POST | `/api/demo/wallets/{phone}/first-call` | Her next call is a first call again (language, then keypad practice): for the blindfolded test |
| POST | `/api/demo/wallets/{phone}/release-held` | Send her waiting payments now (skips the 2-minute wait on stage) |
| POST | `/api/demo/transfers` | `{fromPhone, toPhone, amount}`: a **simulated** payment, as if the sender confirmed on their phone (skips their PIN; funds, limit and cooling-off still apply). Shows the receive alert on stage. |

## Real phone (SMS): optional, off by default

The stage demo stays on the browser phone (`/talk/index.html`): every call, every key and every spoken confirmation. A real basic phone only adds **texts** as a record. SMS is a backup for her or her trusted contact, not how she uses TideWise: most basic phones cannot read a text aloud.

- `SMS_MODE=android`: a spare Android phone running the open-source "SMS Gateway for Android" app sends the texts from its own SIM, over the local network (`ANDROID_SMS_URL`, `ANDROID_SMS_USER`, `ANDROID_SMS_PASSWORD`). No internet is needed. Default `SMS_MODE=log`: texts go to the demo outbox only.
- `REAL_PHONES=<sample number>=<real number>`: **only listed phones are ever texted.** Every other sample number stays in the outbox. Real numbers are never written in code, docs or commits.
- `GET /api/demo/sms?phone=` gives each text a `status`: `SENT` (went to a real phone), `FAILED` (the Android phone did not take it), `SIMULATED` (outbox only), `QUEUED`. The talking phone shows "Sent to her real phone" for `SENT` and "Not delivered" for `FAILED`, and nothing for `SIMULATED`. A failed text never fails a payment.
- Text to call back (optional, needs internet and a tunnel): a text from a listed real phone to the Android phone makes TideWise ring that wallet back. The ring reaches the browser phone through `GET /api/demo/phones/{phone}/incoming` with `reason` `CALLBACK`; the phone shows "TideWise calling you back". The Android phone reaches the backend with `POST /api/voice/sms`: **TODO (Elikem): request body, signature header and replies. The endpoint is not on `backend/real-phone` yet.**
- Twilio voice line: built in code, **off** (`VOICE_MODE=twilio`), not used on stage. A paid Twilio number is needed in Ghana. Endpoints: `POST /api/voice/twilio` (a call comes in), `POST /api/voice/twilio/{callId}/input`, `POST /api/voice/twilio/{callId}/timeout`, `POST /api/voice/twilio/status`. Every request must carry a valid Twilio signature, or it gets 403.
- Setup and fixes: `docs/REAL-PHONE.md` on `backend/real-phone`.

## Demo seed (sample data only, PIN 1234 for all)
| Who | Number | Balance | Language | Notes |
|---|---|---|---|---|
| Zuweira Abdulai (blind, the hero) | 0245100001 | 280 | English, chosen | The stage cash-out of 50 ends on 230. Trusted contact: Rabi |
| Issahaku Mahama (partially sighted) | 0245100002 | 150 | Dagbani, not chosen | First call: language, then keypad practice |
| Rabi Abdulai (Zuweira's daughter) | 0245100003 | 60 | English, chosen | |
| Agent Kofi Mensah | id from `/api/demo/agents` | | | Aboabo Market |
| Agent Wumpini Yakubu | | | | Tamale Central Market |

Reset: stop the server and delete `backend/data/`; the seed comes back on the next start.

## Settings (`application.properties`)
`tidewise.wallet.daily-limit=500`, `alert-threshold=200` (SMS to the trusted contact), `pin-max-failures=3`,
`pin-lock=15m`, `cooling-off-threshold=200`, `cooling-off=2m`, `cash-notes=200,100,50,20,10,5,2,1`, `cash-coins=1`,
`demo-pin=1234`. Offline by default: H2, `SMS_MODE=log`, `MOMO_MODE=simulated`.

## Still open (settle before freezing)
1. **Twi:** in the code but not offered (the brief asks for English and Dagbani). Keep it out of the menu?
2. **`lang.first`:** she hears it before choosing, so it needs one recording in both languages. Who records it?
3. **1 cedi as a coin, 2 cedis as a note.** OK?
4. **Not built:** Dagbani recordings. The Africa's Talking voice adapter (`POST /api/voice/at`, PR #16) is built but not tried on a live number; the browser phone is the demo.
5. **Voice lane's file:** `main.pending` is retired (no names or amounts before the PIN); use `main.news` and `main.cancel_held`.
