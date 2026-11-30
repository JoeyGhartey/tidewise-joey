# TideWise Voice: demo front end (prototype, sample data)

## Run
Open `index.html` in Chrome or Edge, then click **Start demo**. No install, server or internet.
After any file change, refresh the page (F5).

## Sample data (top of `mock-backend.js`)
Customer 0240000000 · receiver 0200000000 (Sample Kofi) · PIN 1234 · balance 500
Amount limit 1000 per payment and per day. Whole cedis only.

## Keys
1 yes, 2 no, 0 repeat. While typing: `#` finishes, `*` cancels.
PIN ends after 4 digits; `#` starts it again.
Keyboard: `c` call, `a` answer, `Esc` hang up.

## Test sheet (click Reset demo before each row)
| # | Steps | Expected | Pass? |
|---|---|---|---|
| 1 | Call, press nothing for 5 s | Practice skipped, main menu | |
| 2 | Call, any key, then 5 2 1 0 * # | Practice complete, main menu | |
| 3 | In practice, press 8 when asked for 5 | "That is 8. Try again." | |
| 4 | Call, wait, 1, 1, PIN | Balance 500 spoken | |
| 5 | Call, wait, 2, 0200000000#, 1, 50#, 1, PIN | Sent 50 to Sample Kofi | |
| 6 | Same, but press 2 at the name | Asks for the number again | |
| 7 | Same, but press 2 at "Send?" | Cancelled, no money moved | |
| 8 | Send 600 | Not enough money | |
| 9 | Wrong PIN three times | Wallet locked; next call refused | |
| 10 | Agent requests 50; answer, 1, PIN | Agent screen: Approved | |
| 11 | Agent requests 500; answer, 2 | Agent screen: Declined | |
| 12 | Agent request, never answer (30 s) | Agent screen: Timed out | |
| 13 | At the menu, press nothing twice | Repeats once, then ends | |
| 14 | Wi-Fi off, run rows 5 and 10 | Voice still speaks | |

## Handover to Elikem
`mock-backend.js` is a stand-in for his wallet and menu flow.
The screen only calls `Backend.send(event)`; shapes are documented at the top of that file.
Agree the shapes with him before connecting. A real server must reject duplicate or stale events.

## Not covered
Real phone calls, flash-and-callback, receiving money, SMS, Dagbani and Twi audio.
