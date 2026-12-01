/* Connects the screen to Elikem's TideWise server (branch backend/voice-steps).
 * Same shape as mock-backend.js: Backend.send(event) -> Promise<response>.
 * All menus, wording, money rules and PIN checks live on the server.
 * Open index.html?mock to use the offline stand-in instead.
 */
(function (root) {
  const DEFAULT_PHONE = '0245100001';               // sample customer: the browser phone is hers unless ?phone= says otherwise
  const STATUS = { WAITING_APPROVAL: 'waiting', APPROVED: 'approved', REFUSED: 'declined',
    EXPIRED: 'timeout', PIN_LOCKED: 'failed', DECLINED: 'failed' };

  function create({ base, fetchFn, every, role, phone }) {
    const PHONE = phone || DEFAULT_PHONE;
    let callId = null, step = null, ringing = false, ringReason = null, buffer = '', swallowHash = false;
    let status = 'ready', cashoutId = null, cashoutNotes = [], epoch = 0;
    const api = { SAMPLE: { phone: PHONE } };

    async function http(path, body) {
      const options = body === undefined ? {} :
        { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) };
      const r = await fetchFn(base + path, options);
      const data = await r.json().catch(() => ({}));
      if (!r.ok) throw Object.assign(new Error(data.error || `Server error ${r.status}`), { code: data.code });
      return data;
    }

    const clip = (lang, key, text) => ({ text, url: key ? `${base}/voice/${lang}/${key}.mp3` : null });
    const toSay = s => s.say.map(x => ({ text: x.text,
      clips: (x.parts || [x]).map(p => clip(s.lang, p.key, p.text)) }));

    function view(say = null) {
      const input = step && step.input;
      const call = ringing ? 'ringing' : !step ? 'idle' : step.end ? 'ending' : 'active';
      const secret = !!(input && input.secret);
      return { ok: true, error: null, say, call, status, notes: cashoutNotes, reason: ringing ? ringReason : null,
        expect: call !== 'active' || !input ? 'none' : secret ? 'pin' : 'keys',
        pinCount: secret ? buffer.length : 0,
        entry: input && !secret && input.maxDigits > 1 ? buffer : '',
        waitMs: ringing ? 125000 : input ? input.timeoutSec * 1000 : 20000 };
    }
    function take(next) {
      step = next; callId = next.callId; ringing = false; ringReason = null; buffer = ''; swallowHash = false;
      return view(toSay(next));
    }
    function clear() { callId = null; step = null; ringing = false; ringReason = null; buffer = ''; swallowHash = false; }

    async function submit(digits, auto) {
      const typed = step.input.maxDigits > 1;
      buffer = '';
      const res = take(await http(`/api/voice/calls/${callId}/input`, { digits, stepId: step.stepId }));
      // The prompt says "then press hash", but a full entry is sent at once. Without this,
      // that extra # would reach the NEXT prompt, where # means go back or cancel.
      swallowHash = auto && typed;
      return res;
    }

    async function key(k) {
      if (!step || !step.input || step.end) return view();
      const input = step.input;
      if (swallowHash) { swallowHash = false; if (k === '#') return { ...view(), ignored: true }; }
      if (k === '*') return submit('*', false);
      if (input.maxDigits === 1) return submit(k, false);
      if (k === input.finishOnKey) return submit(buffer || '#', false);
      if (!/^\d$/.test(k)) return view();
      buffer += k;
      return buffer.length >= input.maxDigits ? submit(buffer, true) : view();
    }

    async function handle(e) {
      switch (e.type) {
        case 'dial':
          if (step || ringing) return view();
          status = 'ready';
          return take(await http('/api/voice/calls', { phone: PHONE }));
        case 'answer':
          return ringing ? take(await http(`/api/voice/calls/${callId}/answer`, {})) : view();
        case 'key': return key(e.key);
        case 'timeout':
          if (!step || !step.input || step.end) return { ...view(), ignored: true };
          return take(await http(`/api/voice/calls/${callId}/timeout`, { stepId: step.stepId }));
        case 'hangup': {
          const id = callId, ended = step && step.end;
          clear();
          if (id && !ended) await http(`/api/voice/calls/${id}/hangup`, {});
          return view();
        }
        case 'request': {
          const agents = await http('/api/demo/agents');
          const made = await http('/api/agent/cashouts',
            { agentId: agents[0].id, customerPhone: e.phone, amount: Number(e.amount) });
          cashoutId = made.id; cashoutNotes = made.notes || []; status = STATUS[made.status] || 'waiting';
          return view();
        }
        case 'reset': {
          if (callId) await http(`/api/voice/calls/${callId}/hangup`, {}).catch(() => {});
          clear(); cashoutId = null; cashoutNotes = []; status = 'ready';
          await http(`/api/demo/wallets/${PHONE}/unlock`, {});
          return view();
        }
        default: return view();
      }
    }

    api.send = async e => {
      epoch++;
      try { return await handle(e); }
      catch (err) {
        if (err.code === 'STALE_STEP') return { ...view(), ignored: true };
        if (err.code === 'CALL_ENDED' || err.code === 'CALL_NOT_FOUND') { clear(); return view(); }
        return { ok: false, error: err.code ? err.message : 'Cannot reach the server. Is it running?' };
      } finally { epoch++; }
    };
    api.ignores = k => swallowHash && k === '#';

    /* One poll: has the agent's request changed, and is the phone ringing? */
    api.poll = async (onUpdate, onStatus) => {
      const before = epoch;
      try {
        if (cashoutId !== null) {
          const id = cashoutId, c = await http(`/api/agent/cashouts/${id}`);
          if (id === cashoutId && STATUS[c.status]) {
            if (Array.isArray(c.notes)) cashoutNotes = c.notes;
            if (STATUS[c.status] !== status) { status = STATUS[c.status]; onStatus(status); }
            if (c.status !== 'WAITING_APPROVAL') cashoutId = null;
          }
        }
        if (role === 'agent') return;              // the agent's screen never rings
        if (step && !step.end) return;
        const inc = await http(`/api/demo/phones/${PHONE}/incoming`);
        if (before !== epoch) return;               // a key or button got in first
        if (inc.ringing && !ringing && !step) { ringing = true; ringReason = inc.reason || null; callId = inc.callId; onUpdate(view()); }
        else if (!inc.ringing && ringing) { clear(); onUpdate(view()); }
      } catch { /* try again on the next poll */ }
    };
    api.subscribe = (onUpdate, onStatus) => {
      const loop = async () => { await api.poll(onUpdate, onStatus); setTimeout(loop, every); };
      loop();
    };
    /* Texts sent to her number (the demo outbox). Quiet if the demo outbox is off or the server is away. */
    api.subscribeSms = onList => {
      if (role === 'agent') return;
      const loop = async () => {
        try { const list = await http(`/api/demo/sms?phone=${PHONE}`); if (Array.isArray(list)) onList(list); } catch { /* next time */ }
        setTimeout(loop, 3000);
      };
      loop();
    };
    return api;
  }

  if (typeof module !== 'undefined') module.exports = { create, PHONE: DEFAULT_PHONE };
  else if (!location.search.includes('mock')) {
    const base = location.protocol === 'file:' ? 'http://localhost:8080' : '';
    const params = new URLSearchParams(location.search);
    const role = params.get('view');
    const asked = params.get('phone');                 // ?phone=0245100002 rings that sample wallet instead
    const phone = /^\d{10}$/.test(asked || '') ? asked : undefined;
    const real = create({ base, fetchFn: (...a) => fetch(...a), every: 1000, role, phone });
    root.Backend = real; root.SAMPLE = real.SAMPLE;
  }
})(this);
