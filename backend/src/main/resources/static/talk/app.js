/* Front end only: shows state, plays sound, forwards key presses. No wallet logic here. */
const $ = id => document.getElementById(id);
const STATUS = { ready: 'Ready', ringing: 'Ringing customer', waiting: 'Waiting for approval', approved: 'Approved',
  declined: 'Declined', timeout: 'Timed out', cancelled: 'Cancelled', failed: 'Failed' };

// index.html?view=agent (laptop) or ?view=phone (customer's smartphone); no view shows both
const VIEW = new URLSearchParams(location.search).get('view');
if (VIEW) document.body.dataset.view = VIEW;
if (VIEW === 'phone') $('keypad').before($('error'));   // the phone must show its own errors

let view = { call: 'idle', expect: 'none', pinCount: 0, entry: '', status: 'ready' };
let audio, voice = null, speechRun = 0, current = null, idleTimer, ringTimer, endTimer;
let queue = Promise.resolve();

/* ---------- sound ---------- */
function beep(freq, ms) {
  if (!audio) return;
  const o = audio.createOscillator(), g = audio.createGain();
  o.frequency.value = freq; g.gain.value = 0.15;
  o.connect(g).connect(audio.destination);
  o.start(); o.stop(audio.currentTime + ms / 1000);
}
function startRing() {
  stopRing();
  const burst = () => { beep(440, 900); beep(480, 900); };
  burst(); ringTimer = setInterval(burst, 3000);
}
function stopRing() { clearInterval(ringTimer); }

/* ---------- speech (offline voices only, when one exists) ---------- */
// Browsers give no gender for a voice, so a woman's voice is picked by name (Windows, Mac and Android names).
const FEMALE = /zira|hazel|susan|heera|catherine|linda|jenny|aria|sonia|libby|natasha|clara|samantha|karen|moira|tessa|serena|fiona|female|woman/i;
const saved = () => { try { return localStorage.getItem('voiceName'); } catch { return null; } };
function pickVoice() {
  if (!window.speechSynthesis) { $('voiceInfo').textContent = 'No speech support. Use Chrome or Edge.'; return; }
  const local = speechSynthesis.getVoices().filter(v => v.localService && v.lang.startsWith('en'));
  const local_ = v => /GH|NG|GB/.test(v.lang);
  voice = local.find(v => v.name === saved()) || local.find(v => FEMALE.test(v.name) && local_(v)) ||
    local.find(v => FEMALE.test(v.name)) || local.find(local_) || local[0] || null;
  $('voiceSelect').replaceChildren(...local.map(v => Object.assign(document.createElement('option'),
    { value: v.name, textContent: v.name + (FEMALE.test(v.name) ? ' (female)' : ''), selected: v === voice })));
  $('voiceSelect').hidden = local.length < 2;
  $('voiceInfo').textContent = voice ? `Offline voice: ${voice.name}` : 'WARNING: no offline English voice found. Speech may fail without internet.';
}
let player = null, speaking = false;
function stopSpeech() { speechRun++; speaking = false; window.speechSynthesis?.cancel(); player?.pause(); player = null; }
function speak(lines, done) {
  stopSpeech();
  speaking = true;
  const run = speechRun;
  const clips = [];
  lines.forEach(line => {
    const item = typeof line === 'string' ? { text: line, clips: [{ text: line }] } : line;
    const li = document.createElement('li'); li.textContent = item.text; $('captions').append(li);
    clips.push(...item.clips);
  });
  $('captions').scrollTop = $('captions').scrollHeight;
  let i = 0;
  const next = () => {
    if (run !== speechRun) return;
    if (i >= clips.length) { speaking = false; return done(); }
    const { text, url } = clips[i++];
    let moved = false, guard;
    const advance = () => { if (!moved) { moved = true; clearTimeout(guard); next(); } };
    const say = () => {
      if (run !== speechRun) return;
      // guard: keeps the demo moving if the browser never reports the end of speech
      guard = setTimeout(advance, 3000 + text.length * 120 / Number($('rate').value));
      if (!window.speechSynthesis) return;
      current = new SpeechSynthesisUtterance(text);
      if (voice) current.voice = voice;
      current.rate = Number($('rate').value);
      current.onend = current.onerror = advance;
      speechSynthesis.speak(current);
    };
    if (!url) return say();
    // a native-speaker recording if the server has one, otherwise the offline voice
    player = new Audio(url);
    player.onended = advance;
    let fellBack = false;
    const fallback = () => { if (!fellBack) { fellBack = true; say(); } };
    player.onerror = fallback;
    player.play().catch(fallback);
  };
  next();
}

/* ---------- screen ---------- */
const noteText = n => `${n.count} × ${n.note}-cedi ${n.note === 1 ? 'coin' : 'note'}`;
function render() {
  const busy = view.call !== 'idle';
  const notes = (view.status === 'waiting' || view.status === 'approved') ? (view.notes || []) : [];
  $('notes').replaceChildren(...notes.map(n => Object.assign(document.createElement('li'), { textContent: noteText(n) })));
  $('notes').hidden = $('notesTitle').hidden = notes.length === 0;
  $('status').textContent = STATUS[view.status];
  $('status').dataset.s = view.status;
  const ringText = view.reason === 'CALLBACK' ? 'TideWise calling you back' : 'Incoming call: TideWise';
  $('callState').textContent = { idle: 'No call', ringing: ringText, active: 'On call', ending: 'Ending call' }[view.call];
  document.querySelector('.phone').classList.toggle('ringing', view.call === 'ringing');
  $('entry').textContent = view.entry;
  $('dial').disabled = busy;
  $('dots').textContent = view.expect === 'pin' ? '●'.repeat(view.pinCount) + '○'.repeat(4 - view.pinCount) : '';
  $('answer').disabled = view.call !== 'ringing';
  $('hangup').disabled = !busy;
  $('send').disabled = busy;
  document.querySelectorAll('#keypad button').forEach(b => b.disabled = view.expect === 'none');
}

/* ---------- texts to her phone (only shown once a text really went to a phone) ---------- */
const BADGE = { SENT: ['Sent to her real phone', 'sent'], FAILED: ['Not delivered', 'failed'] };
function renderSms(list) {
  const real = list.some(m => BADGE[m.status]);
  $('smsBox').hidden = !real;                       // no Android phone set up: the page is unchanged
  if (!real) return;
  $('sms').replaceChildren(...list.slice(0, 3).map(m => {
    const li = document.createElement('li');
    const text = document.createElement('p'); text.textContent = m.body;
    li.append(text);
    const b = BADGE[m.status];                      // SIMULATED gets no badge
    if (b) li.append(Object.assign(document.createElement('span'), { className: 'badge ' + b[1], textContent: b[0] }));
    return li;
  }));
}

function apply(res) {
  const was = view.call;
  if (!res.ok) { $('error').textContent = res.error; return; }
  if (res.ignored) return;
  $('error').textContent = '';
  view = res;
  clearTimeout(idleTimer); clearTimeout(endTimer);
  if (res.call === 'ringing' && was !== 'ringing') { startRing(); idleTimer = setTimeout(() => send({ type: 'timeout' }), res.waitMs); }
  if (res.call !== 'ringing') stopRing();
  if (res.call === 'idle') stopSpeech();
  const afterSpeech = () => {
    clearTimeout(idleTimer);
    if (view.call === 'active') idleTimer = setTimeout(() => send({ type: 'timeout' }), view.waitMs);
    if (view.call === 'ending') endTimer = setTimeout(() => send({ type: 'hangup' }), 800);
  };
  if (res.say?.length) speak(res.say, afterSpeech);
  // empty say: play nothing and keep waiting. A prompt still playing arms the timer when it ends.
  else if (res.call === 'active') { if (!speaking) afterSpeech(); }
  else if (res.call === 'ending') send({ type: 'hangup' });
  render();
}

function send(event) {
  queue = queue.then(() => Backend.send(event)).then(apply)
    .catch(() => { $('error').textContent = 'Cannot reach the backend.'; });
  return queue;
}

function press(k) {
  if (view.expect === 'none') return;
  beep(700, 90);          // same tone for every key, so the speaker reveals no PIN digit
  if (Backend.ignores?.(k)) { send({ type: 'key', key: k }); return; }
  stopSpeech();           // a key press interrupts the menu
  clearTimeout(idleTimer);
  send({ type: 'key', key: k });
}

/* ---------- controls ---------- */
['1','2','3','4','5','6','7','8','9','*','0','#'].forEach(k => {
  const b = document.createElement('button');
  b.type = 'button'; b.textContent = k; b.onclick = () => press(k);
  $('keypad').append(b);
});
$('voiceSelect').onchange = () => {
  voice = speechSynthesis.getVoices().find(v => v.name === $('voiceSelect').value) || voice;
  try { localStorage.setItem('voiceName', voice.name); } catch { /* private window: pick again next time */ }
  $('voiceInfo').textContent = `Offline voice: ${voice.name}`;
  speechSynthesis.cancel(); speechSynthesis.speak(Object.assign(new SpeechSynthesisUtterance('Welcome to TideWise.'), { voice }));
};
$('start').onclick = () => {
  audio = new (window.AudioContext || window.webkitAudioContext)();
  audio.resume(); beep(700, 150); pickVoice();
  $('gate').hidden = true;
  // mobile browsers only allow speech after it has been used once inside a tap
  if (VIEW === 'phone') window.speechSynthesis?.speak(new SpeechSynthesisUtterance('Phone ready'));
  else $('amount').focus();
};
$('agentForm').onsubmit = e => {
  e.preventDefault();
  send({ type: 'request', phone: $('phone').value.replace(/\s/g, ''), amount: $('amount').value.trim() });
  document.activeElement.blur();   // so keyboard keys go to the phone
};
$('dial').onclick = () => { send({ type: 'dial' }); $('dial').blur(); };
$('answer').onclick = () => { stopRing(); send({ type: 'answer' }); };
$('hangup').onclick = () => { stopSpeech(); stopRing(); send({ type: 'hangup' }); };
$('reset').onclick = () => {
  stopSpeech(); stopRing();
  send({ type: 'reset' }).then(() => { $('captions').replaceChildren(); $('amount').value = ''; });
};
document.addEventListener('keydown', e => {
  if (VIEW === 'agent' || e.target.tagName === 'INPUT' || e.repeat || e.ctrlKey || e.metaKey) return;
  if (/^[0-9*#]$/.test(e.key)) press(e.key);
  else if (e.key === 'a' && view.call === 'ringing') $('answer').click();
  else if (e.key === 'c' && view.call === 'idle') $('dial').click();
  else if (e.key === 'Escape' && view.call !== 'idle') $('hangup').click();
});

$('phone').value = SAMPLE.phone;
if (window.speechSynthesis) speechSynthesis.onvoiceschanged = pickVoice;
pickVoice(); render();
// real server only: it can ring the phone and change the agent's status on its own
Backend.subscribe?.(apply, status => { view.status = status; render(); });
Backend.subscribeSms?.(renderSms);
