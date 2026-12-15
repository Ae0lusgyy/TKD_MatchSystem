(() => {
  'use strict';
  const TOKEN_KEY = 'tkd_referee_token_v1';
  const POLL_MS = 260;
  const $ = (id) => document.getElementById(id);
  const ui = {
    judge: $('spJudge'), weight: $('spWeight'), matchNo: $('spMatchNo'), round: $('spRound'), time: $('spTime'),
    dot: $('spDot'), conn: $('spConn'), refs: $('spRefs'),
    redName: $('redName'), redUnit: $('redUnit'), redScore: $('redScore'), redFouls: $('redFouls'),
    redP1: $('redP1'), redP2: $('redP2'), redP4: $('redP4'),
    blueName: $('blueName'), blueUnit: $('blueUnit'), blueScore: $('blueScore'), blueFouls: $('blueFouls'),
    blueP1: $('blueP1'), blueP2: $('blueP2'), blueP4: $('blueP4'),
    statusCard: $('spStatusCard'), state: $('spState'), hint: $('spHint'),
    gate: $('spGate'), gateRing: $('spGateRing'), gateTitle: $('spGateTitle'), gateText: $('spGateText'),
    restCount: $('spRestCount'), retry: $('spRetry'), rotate: $('spRotate'), landscape: $('spLandscape'),
    toast: $('spToast'), keys: Array.from(document.querySelectorAll('.sp-key'))
  };

  function createToken() {
    try { if (window.crypto && window.crypto.randomUUID) return window.crypto.randomUUID().replace(/-/g, ''); } catch (_) {}
    let s = 'sp'; while (s.length < 32) s += Math.random().toString(36).slice(2); return s.slice(0, 36);
  }
  function token() {
    try {
      let t = localStorage.getItem(TOKEN_KEY);
      if (!t || !/^[A-Za-z0-9_-]{8,80}$/.test(t)) { t = createToken(); localStorage.setItem(TOKEN_KEY, t); }
      return t;
    } catch (_) { return createToken(); }
  }
  const TOKEN = token();
  let state = null, joined = false, connected = false, joining = false, submitting = false;
  let joinTimer = null, pollTimer = null, toastTimer = null, epoch = 0;
  const cooldown = new Map();
  let lastScores = { red: 0, blue: 0 };

  function showToast(message, ms = 1500) {
    if (!message) return;
    clearTimeout(toastTimer); ui.toast.textContent = message; ui.toast.classList.add('show');
    toastTimer = setTimeout(() => ui.toast.classList.remove('show'), ms);
  }
  function showGate(kind, title, text, retry = false, black = false) {
    ui.gate.className = 'sp-gate show ' + (kind || '');
    ui.gate.classList.toggle('black', black);
    ui.gateTitle.textContent = title; ui.gateText.textContent = text;
    ui.gateRing.style.display = kind === 'connecting' || kind === 'offline' ? '' : 'none';
    ui.restCount.style.display = kind === 'rest' ? '' : 'none';
    ui.retry.style.display = retry ? '' : 'none';
  }
  function hideGate() { ui.gate.className = 'sp-gate'; }
  function clockText(ms) {
    if (ms <= 10000) return (Math.max(0, ms) / 1000).toFixed(1) + '秒';
    const s = Math.max(0, Math.ceil(ms / 1000));
    return Math.floor(s / 60) + ':' + String(s % 60).padStart(2, '0');
  }
  function clockShort(ms) {
    const s = Math.max(0, Math.ceil(ms / 1000));
    return Math.floor(s / 60) + ':' + String(s % 60).padStart(2, '0');
  }
  function pad3(n) { return String(Math.max(1, Number(n) || 1)).padStart(3, '0'); }

  async function request(path, options = {}) {
    const c = new AbortController(); const timer = setTimeout(() => c.abort(), 2500);
    try {
      const r = await fetch(path, { cache: 'no-store', ...options, signal: c.signal });
      let data = null; try { data = await r.json(); } catch (_) {}
      return { ok: r.ok, status: r.status, data };
    } finally { clearTimeout(timer); }
  }
  function post(path, body) { return request(path, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) }); }
  function redirectIfNeeded(mode) {
    if (mode === 'poomsae' && location.pathname !== '/') { location.replace('/'); return true; }
    return false;
  }
  function schedulePoll(delay = POLL_MS) { clearTimeout(pollTimer); pollTimer = setTimeout(pollOnce, delay); }
  function scheduleJoin(delay = 0) { clearTimeout(joinTimer); clearTimeout(pollTimer); joinTimer = setTimeout(joinNow, delay); }

  async function joinNow() {
    if (joining) return; joining = true; joined = false;
    try {
      const r = await post('/api/join', { token: TOKEN });
      if (r.data && r.data.ok && r.data.state) {
        joined = true; connected = true; joining = false;
        if (redirectIfNeeded(r.data.state.mode)) return;
        applyState(r.data.state); hideGate(); schedulePoll(80); return;
      }
      connected = false;
      if (r.status === 409) {
        showGate('connecting', '裁判席位已满', '竞技比赛最多 3 位边裁，空出位置后会自动重试。', true);
        scheduleJoin(1600);
      } else {
        showGate('offline', '无法加入竞技主机', (r.data && r.data.message) || '请确认连接主机热点', true);
        scheduleJoin(1500);
      }
    } catch (_) {
      joined = false; connected = false;
      showGate('offline', '正在连接主机', '请保持手机与主机连接同一热点，正在自动重试…', true);
      scheduleJoin(1200);
    } finally { joining = false; }
  }

  async function pollOnce() {
    if (!joined) return;
    const myEpoch = epoch;
    try {
      const r = await request('/api/state?token=' + encodeURIComponent(TOKEN));
      if (!joined) return;
      if (r.data && r.data.ok && r.data.state) {
        connected = true;
        if (redirectIfNeeded(r.data.state.mode)) return;
        if (myEpoch === epoch) applyState(r.data.state);
        schedulePoll(POLL_MS); return;
      }
      if (r.status === 404) {
        joined = false; connected = false; showGate('offline', '连接已刷新', '正在重新加入主机…', false);
        scheduleJoin(160); return;
      }
      throw new Error('state failed');
    } catch (_) {
      connected = false; updateConnection();
      showGate('offline', '与主机连接中断', '正在自动重连，请确认仍在主机热点范围内…', true);
      schedulePoll(850);
    }
  }

  function applyState(next) {
    if (!next) return;
    state = next; connected = true;
    ui.judge.textContent = (next.you && next.you.slot) || 'J--';
    ui.matchNo.textContent = '场次 ' + pad3(next.matchNumber || 1);
    updateConnection();
    if (next.mode !== 'sparring' || !next.sparring) {
      hideGate();
      showGate('mode', next.mode === 'idle' ? '等待主机进入比赛' : '等待主机切换竞技界面',
        next.mode === 'idle' ? '请等待技术台进入一场竞技比赛。' : '主机当前不在竞技板块。', false);
      updateButtons(); return;
    }
    const sp = next.sparring;
    const title = [sp.weightClass, sp.stage].filter(Boolean).join(' · ') || '竞技比赛 · 无击头模式';
    ui.weight.textContent = title;
    ui.round.textContent = 'ROUND ' + sp.currentRound + ' / ' + sp.totalRounds;
    ui.time.textContent = clockText(sp.remainingMs);
    ui.refs.textContent = '裁判 ' + sp.refereeCount + '/' + sp.maxReferees;
    ui.redName.textContent = sp.redName || '红方选手'; ui.redUnit.textContent = sp.redUnit || '单位未录入';
    ui.blueName.textContent = sp.blueName || '青方选手'; ui.blueUnit.textContent = sp.blueUnit || '单位未录入';
    setScore(ui.redScore, sp.redScore, 'red', lastScores.red); setScore(ui.blueScore, sp.blueScore, 'blue', lastScores.blue);
    lastScores = { red: sp.redScore, blue: sp.blueScore };
    ui.redFouls.textContent = '犯规 ' + sp.redFouls + ' / ' + sp.foulLimit;
    ui.blueFouls.textContent = '犯规 ' + sp.blueFouls + ' / ' + sp.foulLimit;
    ui.redP1.textContent = sp.redPlus1; ui.redP2.textContent = sp.redPlus2; ui.redP4.textContent = sp.redPlus4;
    ui.blueP1.textContent = sp.bluePlus1; ui.blueP2.textContent = sp.bluePlus2; ui.blueP4.textContent = sp.bluePlus4;

    if (!sp.eligible) { showGate('mode', '本机不在本场上场名单', '竞技比赛仅支持 J1–J3 上场，请让 J1–J3 裁判操作。', false); updateButtons(); return; }
    if (sp.phase === 'rest') {
      showGate('rest', '局间休息', '第 ' + Math.min(sp.totalRounds, sp.currentRound + 1) + ' 回合准备中，请等待主机恢复界面', false, true);
      ui.restCount.textContent = clockShort(sp.remainingMs);
      updateButtons(); return;
    }
    if (sp.phase === 'ended') {
      const w = sp.winnerSide === 'red' ? '红方获胜' : '青方获胜';
      showGate('ended', '比赛结束', w + ' · 评分按键已锁定', false); updateButtons(); return;
    }
    hideGate(); renderStatus(); updateButtons();
  }

  function setScore(el, value, side, old) {
    el.textContent = value;
    if (value !== old) { el.classList.remove('bump'); void el.offsetWidth; el.classList.add('bump'); }
  }
  function updateConnection() {
    ui.dot.classList.toggle('online', connected);
    ui.dot.classList.toggle('offline', !connected && joined);
    ui.conn.textContent = connected ? '已连接' : (joined ? '正在重连' : '正在连接');
  }
  function renderStatus() {
    if (!state || !state.sparring) return;
    const sp = state.sparring;
    ui.statusCard.className = 'sp-status-card' + (sp.phase === 'running' ? ' running' : sp.phase === 'paused' ? ' rest' : '');
    if (sp.phase === 'running') {
      ui.state.textContent = sp.canScore ? '比赛进行中' : '等待至少 2 位裁判在线';
      ui.hint.textContent = sp.canScore ? '至少 2 名裁判在 0.5 秒内按下同一方同一得分键才得分' : '当前仅 ' + sp.refereeCount + ' 位裁判在线，得分按键暂不可用';
    } else if (sp.phase === 'paused') {
      ui.state.textContent = '比赛暂停'; ui.hint.textContent = '等待主机继续计时，评分按键已锁定';
    } else if (sp.phase === 'ready') {
      ui.state.textContent = '等待主机开始'; ui.hint.textContent = '主机点击开始后，本页按键自动启用';
    }
  }
  function updateButtons() {
    const sp = state && state.mode === 'sparring' ? state.sparring : null;
    const active = Boolean(joined && connected && sp && sp.eligible && sp.canScore && sp.phase === 'running');
    const now = Date.now();
    for (const key of ui.keys) {
      const id = key.dataset.side + '-' + key.dataset.points;
      const cooling = now < (cooldown.get(id) || 0);
      key.disabled = !active || cooling;
      key.classList.toggle('cooling', cooling);
    }
    if (sp && sp.phase === 'rest') ui.restCount.textContent = clockShort(sp.remainingMs);
    if (state && state.mode === 'sparring' && state.sparring) ui.time.textContent = clockText(state.sparring.remainingMs);
  }

  async function pressKey(button) {
    const sp = state && state.mode === 'sparring' ? state.sparring : null;
    if (!sp || !sp.eligible || !sp.canScore || sp.phase !== 'running' || submitting) return;
    const side = button.dataset.side, points = Number(button.dataset.points);
    const id = side + '-' + points, now = Date.now();
    if (now < (cooldown.get(id) || 0)) return;
    cooldown.set(id, now + 520); updateButtons();
    submitting = true; epoch += 1;
    try {
      if (navigator.vibrate) navigator.vibrate(10);
      const r = await post('/api/sparring/press', { token: TOKEN, side, points });
      if (r.data && r.data.state) {
        connected = true;
        if (redirectIfNeeded(r.data.state.mode)) return;
        applyState(r.data.state);
      }
      if (r.data && r.data.ok && r.data.accepted) {
        showToast(r.data.awarded ? (side === 'red' ? '红方' : '青方') + ' +' + points : '已记录按键，等待另一名裁判确认');
      } else if (r.data && r.data.code === 'COOLDOWN') {
        showToast('按钮冷却中，请稍后再按');
      } else if (r.data && r.data.message) {
        showToast(r.data.message);
      }
    } catch (_) {
      connected = false; updateConnection(); renderStatus();
      showGate('offline', '按键未送达', '网络中断，本次按键未计入，请等待重连后重试。', true);
      schedulePoll(800);
    } finally {
      submitting = false; epoch += 1;
      setTimeout(updateButtons, 530);
    }
  }

  ui.keys.forEach((b) => b.addEventListener('click', () => pressKey(b)));
  ui.retry.addEventListener('click', () => {
    clearTimeout(joinTimer); clearTimeout(pollTimer);
    if (joined) { showGate('offline', '正在重新连接', '正在读取主机最新竞技状态…', false); schedulePoll(0); }
    else { showGate('offline', '正在连接主机', '请保持手机与主机连接同一热点…', false); scheduleJoin(0); }
  });
  async function enterLandscape() {
    try { if (document.documentElement.requestFullscreen && !document.fullscreenElement) await document.documentElement.requestFullscreen(); } catch (_) {}
    try { if (screen.orientation && screen.orientation.lock) { await screen.orientation.lock('landscape'); ui.rotate.style.display = 'none'; return; } } catch (_) {}
    showToast('请将手机旋转为横屏');
  }
  ui.landscape.addEventListener('click', enterLandscape);
  window.addEventListener('orientationchange', () => { ui.rotate.style.display = ''; });
  window.addEventListener('resize', () => { ui.rotate.style.display = ''; });
  document.addEventListener('visibilitychange', () => { if (!document.hidden && joined) schedulePoll(0); });
  window.addEventListener('online', () => { if (!joined) scheduleJoin(100); else schedulePoll(0); });
  window.addEventListener('offline', () => {
    if (joined) { connected = false; updateConnection(); updateButtons(); showGate('offline', '网络已断开', '请重新连接主机热点，恢复后会自动重连。', true); }
  });
  document.addEventListener('gesturestart', (e) => e.preventDefault(), { passive: false });
  document.addEventListener('dblclick', (e) => e.preventDefault(), { passive: false });

  showGate('connecting', '正在连接主机', '请保持手机与主机连接同一热点');
  joinNow();
  setInterval(updateButtons, 100);
})();
