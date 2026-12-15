(() => {
  'use strict';

  const MAX_STANDARD = 40;      // tenths: 4.0
  const MAX_PRESENTATION = 60;  // tenths: 6.0
  const POLL_INTERVAL = 350;
  const REQUEST_TIMEOUT = 2800;
  const TOKEN_KEY = 'tkd_referee_token_v1';

  const $ = (id) => document.getElementById(id);
  const ui = {
    judgeBadge: $('judgeBadge'),
    contestantName: $('contestantName'),
    contestantUnit: $('contestantUnit'),
    contestantEvent: $('contestantEvent'),
    connectionDot: $('connectionDot'),
    connectionText: $('connectionText'),
    statusPill: $('statusPill'),
    standardSide: $('standardSide'),
    presentationSide: $('presentationSide'),
    standardScore: $('standardScore'),
    presentationScore: $('presentationScore'),
    roundText: $('roundText'),
    onlineText: $('onlineText'),
    judgeState: $('judgeState'),
    judgeHint: $('judgeHint'),
    submitBtn: $('submitBtn'),
    submitLabel: $('submitLabel'),
    gate: $('connectionGate'),
    gateSpinner: $('gateSpinner'),
    gateTitle: $('gateTitle'),
    gateMessage: $('gateMessage'),
    retryBtn: $('retryBtn'),
    rotateGate: $('rotateGate'),
    landscapeBtn: $('landscapeBtn'),
    toast: $('toast'),
    centerStatus: document.querySelector('.center-status'),
    adjustButtons: Array.from(document.querySelectorAll('.adjust'))
  };

  let memoryToken = null;

  function createToken() {
    try {
      if (window.crypto && typeof window.crypto.randomUUID === 'function') {
        return window.crypto.randomUUID().replace(/-/g, '');
      }
    } catch (_) {
      // Fall through to the non-crypto identifier below.
    }
    let result = '';
    while (result.length < 32) {
      result += Math.floor(Math.random() * 0xffffffff).toString(36);
    }
    return ('tkd' + Date.now().toString(36) + result).slice(0, 40);
  }

  function getOrCreateToken() {
    try {
      let stored = window.localStorage.getItem(TOKEN_KEY);
      if (!stored || !/^[A-Za-z0-9_-]{8,80}$/.test(stored)) {
        stored = createToken();
        window.localStorage.setItem(TOKEN_KEY, stored);
      }
      return stored;
    } catch (_) {
      if (!memoryToken) {
        memoryToken = createToken();
      }
      return memoryToken;
    }
  }

  const token = getOrCreateToken();

  let state = null;
  let standardTenths = MAX_STANDARD;
  let presentationTenths = MAX_PRESENTATION;
  let currentInstanceId = null;
  let currentRoundId = null;
  let joined = false;
  let connected = false;
  let joining = false;
  let submitting = false;
  let mutationEpoch = 0;
  let joinTimer = null;
  let pollTimer = null;
  let toastTimer = null;
  let gateKind = null;

  function showToast(message, duration = 1700) {
    if (!message) return;
    window.clearTimeout(toastTimer);
    ui.toast.textContent = message;
    ui.toast.classList.add('show');
    toastTimer = window.setTimeout(() => ui.toast.classList.remove('show'), duration);
  }

  function showGate(kind, title, message, canRetry, spinning = true) {
    gateKind = kind;
    ui.gateTitle.textContent = title;
    ui.gateMessage.textContent = message;
    ui.gateSpinner.classList.toggle('hidden', !spinning);
    ui.retryBtn.style.display = canRetry ? '' : 'none';
    ui.gate.classList.add('show');
    updateConnectionUi();
  }

  function hideGate() {
    gateKind = null;
    ui.gate.classList.remove('show');
  }

  function updateConnectionUi() {
    ui.connectionDot.classList.toggle('online', connected);
    ui.connectionDot.classList.toggle('offline', !connected && joined);
    ui.connectionText.textContent = connected ? '已连接' : (joined ? '正在重连' : '正在连接');
  }

  async function requestJson(path, options = {}) {
    const controller = new AbortController();
    const timeout = window.setTimeout(() => controller.abort(), REQUEST_TIMEOUT);
    try {
      const response = await fetch(path, {
        cache: 'no-store',
        credentials: 'same-origin',
        ...options,
        signal: controller.signal
      });
      let payload = null;
      try {
        payload = await response.json();
      } catch (_) {
        payload = null;
      }
      return { status: response.status, ok: response.ok, data: payload };
    } finally {
      window.clearTimeout(timeout);
    }
  }

  function postJson(path, payload) {
    return requestJson(path, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(payload)
    });
  }

  function clearNetworkTimers() {
    window.clearTimeout(joinTimer);
    window.clearTimeout(pollTimer);
    joinTimer = null;
    pollTimer = null;
  }

  function startJoin(delay = 0) {
    window.clearTimeout(joinTimer);
    window.clearTimeout(pollTimer);
    joinTimer = window.setTimeout(joinNow, delay);
  }

  async function joinNow() {
    if (joining) return;
    joining = true;
    joined = false;
    try {
      const result = await postJson('/api/join', { token });
      if (result.data && result.data.ok && result.data.state) {
        joined = true;
        connected = true;
        joining = false;
        applyState(result.data.state, false);
        hideGate();
        schedulePoll(60);
        return;
      }
      joined = false;
      connected = false;
      if (result.status === 409 || (result.data && result.data.code === 'FULL')) {
        showGate('full', '裁判席位已满',
          '主机最多连接 7 位边裁。空出位置后会自动加入，也可以点击下方按钮重试。', true, true);
        startJoin(1800);
      } else {
        const detail = result.data && result.data.message ? result.data.message : '请确认已连接主机热点';
        showGate('error', '无法加入技术台', detail, true, false);
        startJoin(1800);
      }
    } catch (_) {
      joined = false;
      connected = false;
      showGate('offline', '正在连接技术台', '请保持手机与主机连接同一热点，正在自动重试…', true, true);
      startJoin(1400);
    } finally {
      joining = false;
    }
  }

  function schedulePoll(delay = POLL_INTERVAL) {
    window.clearTimeout(pollTimer);
    pollTimer = window.setTimeout(pollOnce, delay);
  }

  async function pollOnce() {
    if (!joined) return;
    const epoch = mutationEpoch;
    try {
      const result = await requestJson('/api/state?token=' + encodeURIComponent(token), { method: 'GET' });
      if (!joined) return;
      if (result.data && result.data.ok && result.data.state) {
        connected = true;
        if (epoch === mutationEpoch) {
          applyState(result.data.state, false);
        }
        schedulePoll(POLL_INTERVAL);
        return;
      }
      if (result.status === 404 || (result.data && result.data.code === 'NOT_JOINED')) {
        joined = false;
        connected = false;
        showGate('rejoin', '连接已刷新', '正在重新加入主机…', false, true);
        startJoin(180);
        return;
      }
      connected = false;
      updateConnectionUi();
      showGate('offline', '评分状态读取失败', result.data && result.data.message
        ? result.data.message : '正在自动重试，请稍候…', true, true);
      schedulePoll(1000);
    } catch (_) {
      if (!joined) return;
      connected = false;
      updateConnectionUi();
      showGate('offline', '与主机连接中断', '请确认手机仍在主机热点范围内，正在自动重连…', true, true);
      schedulePoll(900);
    }
  }

  function clamp(value, min, max) {
    return Math.max(min, Math.min(max, value));
  }

  function formatTenths(value) {
    return (value / 10).toFixed(1);
  }

  function safeText(value, fallback) {
    const text = typeof value === 'string' ? value.trim() : '';
    return text || fallback;
  }

  function animateScore(element) {
    element.classList.remove('bump');
    void element.offsetWidth;
    element.classList.add('bump');
    window.setTimeout(() => element.classList.remove('bump'), 120);
  }

  function applyState(nextState, fromSubmit) {
    if (!nextState) return;
    state = nextState;
    connected = true;

    const instanceChanged = currentInstanceId !== (nextState.instanceId || '');
    currentInstanceId = nextState.instanceId || '';
    const roundChanged = instanceChanged || currentRoundId !== nextState.roundId;
    currentRoundId = nextState.roundId;

    if (roundChanged) {
      standardTenths = MAX_STANDARD;
      presentationTenths = MAX_PRESENTATION;
      submitting = false;
    }

    if (nextState.you && nextState.you.submitted) {
      standardTenths = clamp(Number(nextState.you.standardTenths), 0, MAX_STANDARD);
      presentationTenths = clamp(Number(nextState.you.presentationTenths), 0, MAX_PRESENTATION);
    }

    ui.judgeBadge.textContent = safeText(nextState.you && nextState.you.slot, 'J--');
    ui.roundText.textContent = '场次 ' + String(nextState.matchNumber || nextState.roundId || 1).padStart(3, '0');
    ui.onlineText.textContent = (Number(nextState.onlineCount) || 0) + ' 位在线';

    const contestant = nextState.contestant || {};
    ui.contestantName.textContent = safeText(contestant.name, '等待主机录入参赛者');
    ui.contestantUnit.textContent = safeText(contestant.unit, '—');
    ui.contestantEvent.textContent = safeText(contestant.event, '—');

    if (nextState.mode !== 'poomsae') {
      renderScoreValues();
      renderScoreState();
      if (nextState.mode === 'idle') {
        showGate('idle', '等待主机进入比赛', '请等待技术台选择并进入一场比赛。', false, false);
      } else if (nextState.mode === 'sparring') {
        showGate('mode', '竞技比赛暂未开放', '当前比赛为竞技项目，评分功能将在下一阶段接入。', false, false);
      } else {
        showGate('mode', '品势评分暂不可用', '请等待技术台返回品势比赛。', false, false);
      }
      return;
    }

    hideGate();
    renderScoreValues();
    renderScoreState();
    updateConnectionUi();

    if (roundChanged && fromSubmit) {
      // This branch is practically handled through roundChanged during polling.
      submitting = false;
      renderScoreState();
    }
  }

  function renderScoreValues() {
    ui.standardScore.textContent = formatTenths(standardTenths);
    ui.presentationScore.textContent = formatTenths(presentationTenths);
  }

  function renderScoreState() {
    const hasState = Boolean(state);
    const isPoomsae = hasState && state.mode === 'poomsae';
    const locked = Boolean(hasState && state.you && state.you.submitted);
    const interactive = hasState && connected && isPoomsae && !locked && !submitting;

    ui.standardSide.classList.toggle('locked', locked);
    ui.presentationSide.classList.toggle('locked', locked);

    for (const button of ui.adjustButtons) {
      const side = button.dataset.side;
      const delta = Number(button.dataset.delta);
      const value = side === 'standard' ? standardTenths : presentationTenths;
      const max = side === 'standard' ? MAX_STANDARD : MAX_PRESENTATION;
      const nextValue = value + delta;
      button.disabled = !interactive || nextValue < 0 || nextValue > max;
    }

    ui.submitBtn.disabled = !interactive;
    ui.submitBtn.classList.toggle('submitted', locked);
    ui.centerStatus.classList.remove('submitted', 'stale');
    ui.statusPill.classList.remove('pending', 'submitted', 'locked');

    if (submitting) {
      ui.statusPill.textContent = '提交中';
      ui.statusPill.classList.add('pending');
      ui.submitLabel.textContent = '提交中';
      ui.judgeState.textContent = '正在提交评分';
      ui.judgeHint.textContent = '请保持网络连接';
    } else if (locked) {
      ui.statusPill.textContent = '已提交';
      ui.statusPill.classList.add('submitted');
      ui.submitLabel.textContent = '已提交';
      ui.judgeState.textContent = '已提交 · 评分已锁定';
      ui.judgeHint.textContent = '等待主机重置或进入下一局';
      ui.centerStatus.classList.add('submitted');
    } else if (connected) {
      ui.statusPill.textContent = '待提交';
      ui.statusPill.classList.add('pending');
      ui.submitLabel.textContent = '提交';
      ui.judgeState.textContent = '评分中';
      ui.judgeHint.textContent = '每次调整幅度 0.1';
    } else {
      ui.statusPill.textContent = '离线';
      ui.statusPill.classList.add('locked');
      ui.submitLabel.textContent = '离线';
      ui.judgeState.textContent = '等待重新连接';
      ui.judgeHint.textContent = '连接恢复后继续评分';
    }
  }

  function adjustScore(side, delta) {
    if (!state || state.mode !== 'poomsae' || !connected || submitting ||
        !state.you || state.you.submitted) {
      return;
    }
    if (side === 'standard') {
      const next = clamp(standardTenths + delta, 0, MAX_STANDARD);
      if (next === standardTenths) return;
      standardTenths = next;
      ui.standardScore.textContent = formatTenths(standardTenths);
      animateScore(ui.standardScore);
    } else {
      const next = clamp(presentationTenths + delta, 0, MAX_PRESENTATION);
      if (next === presentationTenths) return;
      presentationTenths = next;
      ui.presentationScore.textContent = formatTenths(presentationTenths);
      animateScore(ui.presentationScore);
    }
    renderScoreState();
    try {
      if (navigator.vibrate) navigator.vibrate(8);
    } catch (_) {
      // Vibration is optional.
    }
  }

  async function submitScore() {
    if (!state || state.mode !== 'poomsae' || !connected || submitting ||
        !state.you || state.you.submitted) {
      return;
    }
    submitting = true;
    mutationEpoch += 1;
    renderScoreState();

    const submittedRound = state.roundId;
    try {
      const result = await postJson('/api/submit', {
        token,
        roundId: submittedRound,
        standardTenths,
        presentationTenths
      });

      if (result.data && result.data.ok && result.data.state) {
        submitting = false;
        connected = true;
        applyState(result.data.state, true);
        try {
          if (navigator.vibrate) navigator.vibrate([18, 35, 24]);
        } catch (_) {
          // Vibration is optional.
        }
        showToast('评分已提交，等待主机刷新');
        return;
      }

      if (result.data && result.data.state) {
        submitting = false;
        connected = true;
        applyState(result.data.state, true);
        if (result.data.code === 'STALE_ROUND') {
          showToast('主机已刷新本轮，请按最新状态重新评分');
        } else if (result.data.code === 'ALREADY_SUBMITTED') {
          showToast('本轮已经提交，请等待主机刷新');
        } else {
          showToast(result.data.message || '提交失败，请重试');
        }
        return;
      }

      if (result.status === 404) {
        submitting = false;
        joined = false;
        connected = false;
        showGate('rejoin', '连接已刷新', '正在重新加入主机…', false, true);
        startJoin(150);
        return;
      }
      throw new Error('Unexpected submit response');
    } catch (_) {
      submitting = false;
      mutationEpoch += 1;
      connected = false;
      renderScoreState();
      updateConnectionUi();
      showGate('offline', '提交未送达', '网络连接中断，本次评分尚未提交。请确认热点后重试。', true, true);
      schedulePoll(800);
    }
  }

  for (const button of ui.adjustButtons) {
    button.addEventListener('click', () => {
      adjustScore(button.dataset.side, Number(button.dataset.delta));
    });
  }
  ui.submitBtn.addEventListener('click', submitScore);

  ui.retryBtn.addEventListener('click', () => {
    window.clearTimeout(joinTimer);
    window.clearTimeout(pollTimer);
    if (joined) {
      showGate('offline', '正在重新连接', '正在读取主机最新评分状态…', false, true);
      schedulePoll(0);
    } else {
      showGate('offline', '正在连接技术台', '请保持手机与主机连接同一热点…', false, true);
      startJoin(0);
    }
  });

  async function enterLandscape() {
    try {
      if (document.documentElement.requestFullscreen && !document.fullscreenElement) {
        await document.documentElement.requestFullscreen();
      }
    } catch (_) {
      // Orientation lock below can still work on some browsers.
    }
    try {
      if (window.screen && window.screen.orientation && typeof window.screen.orientation.lock === 'function') {
        await window.screen.orientation.lock('landscape');
        ui.rotateGate.style.display = 'none';
        return;
      }
    } catch (_) {
      // Fall through to the manual rotation hint.
    }
    if (window.innerHeight > window.innerWidth) {
      showToast('请将手机旋转为横屏', 1900);
    }
  }

  ui.landscapeBtn.addEventListener('click', enterLandscape);
  window.addEventListener('orientationchange', () => {
    ui.rotateGate.style.display = '';
  });
  window.addEventListener('resize', () => {
    ui.rotateGate.style.display = '';
  });

  // Try the Standards-based orientation lock silently. A user gesture still unlocks fullscreen.
  try {
    if (window.screen && window.screen.orientation && typeof window.screen.orientation.lock === 'function') {
      const attempt = window.screen.orientation.lock('landscape');
      if (attempt && typeof attempt.then === 'function') {
        attempt.then(() => {
          if (window.innerWidth > window.innerHeight) ui.rotateGate.style.display = 'none';
        }).catch(() => {});
      }
    }
  } catch (_) {
    // Portrait gate remains available as a fallback.
  }

  document.addEventListener('visibilitychange', () => {
    if (!document.hidden && joined) {
      schedulePoll(0);
    }
  });

  window.addEventListener('online', () => {
    if (!joined) startJoin(100);
    else schedulePoll(0);
  });

  window.addEventListener('offline', () => {
    if (joined) {
      connected = false;
      updateConnectionUi();
      renderScoreState();
      showGate('offline', '网络已断开', '请重新连接主机热点，网络恢复后会自动重连。', true, true);
    }
  });

  // Prevent pinch/double-tap zoom from disturbing the scoring surface.
  document.addEventListener('gesturestart', (event) => event.preventDefault(), { passive: false });
  document.addEventListener('dblclick', (event) => event.preventDefault(), { passive: false });

  renderScoreValues();
  renderScoreState();
  showGate('connecting', '正在连接技术台', '请保持手机与主机连接同一热点', false, true);
  joinNow();
})();
