/* STAND-IN ONLY. The real wallet and voice menu flow are Elikem's.
 * The screen talks to exactly one function: Backend.send(event) -> Promise<response>
 *
 * event:    {type:'dial'}                     customer calls TideWise
 *           {type:'request', phone, amount}   agent asks for a cash-out
 *           {type:'answer'} | {type:'key', key} | {type:'timeout'} | {type:'hangup'} | {type:'reset'}
 * response: {ok, error, say: string[]|null, call:'idle'|'ringing'|'active'|'ending',
 *            expect:'keys'|'pin'|'none', pinCount, entry, waitMs,
 *            status:'ready'|'ringing'|'waiting'|'approved'|'declined'|'timeout'|'cancelled'|'failed'}
 * status is for the agent screen: it only changes for agent cash-out.
 * say = null means "nothing new to speak". waitMs = silence allowed after speech.
 * All data is sample data. Wording, limits and waits are assumptions: check the project brief.
 */
(function (root) {
  const SAMPLE = {
    phone: '0240000000', pin: '1234', balance: 500, agent: 'Ama',
    recipients: { '0200000000': 'Sample Kofi' },
    maxAmount: 1000, dailyLimit: 1000, maxTries: 3
  };
  const PRACTICE = [
    ['5', 'Find the middle key, second row. That is 5. Press it.'],
    ['2', 'Move up one row for 2. Press it.'],
    ['1', 'Left of 2 is 1. Press it.'],
    ['0', 'Bottom middle is 0. Press it.'],
    ['*', 'Left of 0 is star, to cancel. Press it.'],
    ['#', 'Right of 0 is hash, to finish. Press it.']
  ];
  const WAIT = { ringing: 30000, offer: 5000, practice: 10000, other: 20000 };
  const TYPING = ['number', 'amount'];
  let s, wallet;

  function newCall(step = 'idle') {
    return { step, purpose: null, buffer: '', pin: '', idle: 0, wrong: 0, lesson: 0, to: '', amount: 0 };
  }
  function fresh() {
    wallet = { balance: SAMPLE.balance, spent: 0, tries: 0, locked: false, firstCall: true };
    s = { ...newCall(), status: 'ready' };
  }
  fresh();

  const money = n => `${n} cedi${n === 1 ? '' : 's'}`;
  const spell = d => d.split('').join(' ');

  const PROMPTS = {
    offer: () => ['Welcome to TideWise, a prototype.', 'To practise the keypad, press any key. To skip, wait.'],
    practice: () => [PRACTICE[s.lesson][1]],
    menu: () => ['For balance, press 1. To send money, press 2.', 'To repeat, press 0.'],
    balanceWarn: () => ['Others may hear your balance.', 'To continue, press 1. To stop, press 2. To repeat, press 0.'],
    number: () => ["Enter the receiver's number, then press hash, bottom right.", 'To cancel, press star.'],
    numberConfirm: () => [`You entered ${spell(s.to)}.`, `This number belongs to ${SAMPLE.recipients[s.to]}.`,
      'If correct, press 1. If wrong, press 2. To repeat, press 0.'],
    amount: () => ['Enter the amount in cedis, then press hash.', 'To cancel, press star.'],
    sendConfirm: () => [`Send ${money(s.amount)} to ${SAMPLE.recipients[s.to]}?`,
      'To approve, press 1. To cancel, press 2. To repeat, press 0.'],
    cashConfirm: () => [`Agent ${SAMPLE.agent} requests ${money(s.amount)} cash-out.`,
      'To approve, press 1. To reject, press 2. To repeat, press 0.'],
    pin: () => ['Enter your PIN. Do not say it aloud.', 'To start again, press hash. To cancel, press star.']
  };

  function reply(say = null) {
    const call = s.step === 'idle' || s.step === 'ringing' || s.step === 'ending' ? s.step : 'active';
    const expect = s.step === 'pin' ? 'pin' : call === 'active' ? 'keys' : 'none';
    const waitMs = s.step === 'ringing' ? WAIT.ringing : s.step === 'offer' ? WAIT.offer
      : s.step === 'practice' ? WAIT.practice : WAIT.other;
    return { ok: true, error: null, say, call, expect, waitMs, pinCount: s.pin.length,
      entry: TYPING.includes(s.step) ? s.buffer : '', status: s.status };
  }
  const fail = error => ({ ok: false, error });
  function go(step, before = []) {
    Object.assign(s, { step, buffer: '', pin: '', idle: 0 });
    return reply([...before, ...PROMPTS[step]()]);
  }
  function end(lines, status) {
    if (s.purpose === 'cashout' && status) s.status = status;
    Object.assign(s, { step: 'ending', buffer: '', pin: '' });
    return reply(lines);
  }
  const cancel = () => end(['Cancelled. No money moved. Goodbye.'], s.purpose === 'cashout' ? 'declined' : null);

  function dial() {
    if (s.step !== 'idle') return fail('A call is already in progress.');
    Object.assign(s, newCall(), { status: 'ready' });
    if (wallet.locked) return end(['Wallet locked. Goodbye.']);
    if (wallet.firstCall) { wallet.firstCall = false; return go('offer'); }
    return go('menu', ['Welcome to TideWise, a prototype.']);
  }

  function request({ phone, amount }) {
    if (s.step !== 'idle') return fail('The customer line is busy.');
    if (phone !== SAMPLE.phone) return fail('No sample wallet for that number.');
    if (!/^\d+$/.test(String(amount)) || +amount < 1 || +amount > SAMPLE.maxAmount)
      return fail(`Enter whole cedis, from 1 to ${SAMPLE.maxAmount}.`);
    if (wallet.locked) return fail('This wallet cannot accept requests.');
    Object.assign(s, newCall('ringing'), { purpose: 'cashout', amount: +amount, status: 'ringing' });
    return reply();
  }

  function authorise() {
    if (s.pin !== SAMPLE.pin) {
      s.pin = '';
      const left = SAMPLE.maxTries - ++wallet.tries;
      if (left <= 0) { wallet.locked = true; return end(['Wrong PIN. Wallet locked. No money moved. Goodbye.'], 'failed'); }
      return go('pin', [`Wrong PIN. ${left} ${left === 1 ? 'try' : 'tries'} left.`]);
    }
    wallet.tries = 0;
    if (s.purpose === 'balance') return end([`Your balance is ${money(wallet.balance)}. Goodbye.`]);
    if (s.amount > wallet.balance) return end(['Not enough money. No money moved. Goodbye.'], 'failed');
    if (wallet.spent + s.amount > SAMPLE.dailyLimit) return end(['Daily limit reached. No money moved. Goodbye.'], 'failed');
    wallet.balance -= s.amount; wallet.spent += s.amount;
    if (s.purpose === 'cashout')
      return end([`Approved. Collect ${money(s.amount)} from the agent. Goodbye.`], 'approved');
    return end([`Sent. ${money(s.amount)} to ${SAMPLE.recipients[s.to]}. Goodbye.`]);
  }

  function lesson(k) {
    const [want] = PRACTICE[s.lesson];
    if (k !== want && ++s.wrong < 3) {
      const name = { '*': 'star', '#': 'hash' }[k] || k;
      return go('practice', [`That is ${name}. Try again.`]);
    }
    const word = k === want ? 'Good.' : 'We can practise again later.';
    s.wrong = 0;
    if (++s.lesson < PRACTICE.length) return go('practice', [word]);
    return go('menu', [word, 'Practice complete. 1 means yes, 2 no, 0 repeat.']);
  }

  function key(k) {
    s.idle = 0;
    const step = s.step;
    if (step === 'offer') {
      s.lesson = 0; s.wrong = 0;
      return go('practice', ['Practice only. No money moves. Never enter your PIN.']);
    }
    if (step === 'practice') return lesson(k);
    if (step === 'pin') {
      if (k === '*') return cancel();
      if (k === '#') return go('pin');
      s.pin += k;
      return s.pin.length < 4 ? reply() : authorise();
    }
    if (TYPING.includes(step)) {
      if (k === '*') return cancel();
      if (k !== '#') {
        if (s.buffer.length >= (step === 'number' ? 10 : 6)) return go(step, ['Too many digits. Start again.']);
        s.buffer += k;
        return reply();
      }
      if (step === 'number') {
        if (!/^0\d{9}$/.test(s.buffer)) return go('number', ['That number is not complete.']);
        if (s.buffer === SAMPLE.phone) return go('number', ['That is your own number.']);
        if (!SAMPLE.recipients[s.buffer]) return go('number', ['No wallet found for that number.']);
        s.to = s.buffer;
        return go('numberConfirm');
      }
      const n = Number(s.buffer);
      if (n < 1 || n > SAMPLE.maxAmount) return go('amount', [`Enter from 1 to ${SAMPLE.maxAmount} cedis.`]);
      s.amount = n;
      return go('sendConfirm');
    }
    // choice menus
    if (k === '*') return cancel();
    if (k === '0') return go(step);
    if (step === 'menu') {
      if (k === '1') { s.purpose = 'balance'; return go('balanceWarn'); }
      if (k === '2') { s.purpose = 'send'; return go('number'); }
    } else {
      const next = { balanceWarn: 'pin', numberConfirm: 'amount', sendConfirm: 'pin', cashConfirm: 'pin' }[step];
      if (next && k === '1') return go(next);
      if (k === '2') return step === 'numberConfirm' ? go('number') : cancel();
    }
    return go(step, ['Wrong key.']);
  }

  function timeout() {
    if (s.step === 'ringing') { const r = end(null, 'timeout'); return r; }
    if (s.step === 'offer') return go('menu');
    if (s.step === 'idle' || s.step === 'ending') return reply();
    if (s.idle === 0) { const r = go(s.step); s.idle = 1; return r; }
    if (s.step === 'practice') return end(['Ending practice. Goodbye.']);
    return end(['No answer. No money moved. Goodbye.'], 'timeout');
  }

  function handle(e) {
    switch (e.type) {
      case 'dial': return dial();
      case 'request': return request(e);
      case 'answer':
        if (s.step !== 'ringing') return reply();
        s.status = 'waiting';
        return go('cashConfirm', ['This is TideWise, a prototype.']);
      case 'key': return /^[0-9*#]$/.test(e.key) ? key(e.key) : reply();
      case 'timeout': return timeout();
      case 'hangup':
        if (s.purpose === 'cashout' && !['idle', 'ending'].includes(s.step))
          s.status = s.step === 'ringing' ? 'declined' : 'cancelled';
        Object.assign(s, newCall());
        return reply();
      case 'reset': fresh(); return reply();
      default: return fail('Unknown event.');
    }
  }

  const Backend = { send: async e => handle(e) };
  if (typeof module !== 'undefined') module.exports = { Backend, SAMPLE };
  else { root.Backend = Backend; root.SAMPLE = SAMPLE; }
})(this);
