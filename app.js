'use strict';
const $ = id => document.getElementById(id);
const VERSION = document.documentElement.dataset.version;
const TEXTURES = ['background', 'road_texture', 'container_front', 'container_side', 'container_top', 'obs_ramp_tex',
  'obs_train', 'obs_jump', 'obs_slide',
  'obs_urban_jump', 'obs_urban_slide', 'obs_urban_block', 'obs_tunnel_jump', 'obs_tunnel_slide', 'obs_tunnel_block',
  'run', 'jump', 'boost', 'slide', 'coin', 'magnet', 'sprite', 'revival', 'treadmill', 'random',
  'coin_neon', 'coin_subway', 'coin_dunes', 'coin_glacier', 'coin_changan', 'coin_route66', 'coin_campus', 'coin_exam',
  'obs_campus_jump', 'obs_campus_slide', 'obs_campus_block', 'obs_exam_jump', 'obs_exam_slide', 'obs_exam_block',
  'bldg_campus_hall', 'bldg_campus_flametree', 'bldg_campus_palm', 'bldg_campus_lotus', 'bldg_exam_shelf', 'bldg_exam_desk', 'bldg_exam_board',
  'pagoda', 'sakura', 'bldg_torii', 'bldg_castle', 'bldg_lantern', 'bldg_shop', 'bldg_bamboo', 'bldg_pine', 'bldg_kitsune', 'bldg_bell'];
const MODES = { DAILY: '每日挑战', ENDLESS: '无尽模式' };
const DIFFICULTIES = { EASY: '简单', MEDIUM: '普通', HARD: '困难' };
const TOUCH = matchMedia('(pointer: coarse)').matches;
const compact = matchMedia('(max-width: 1099px), (max-height: 580px)');
const canvas = $('game'), stage = $('stage');

// menu | info | running | countdown | paused | crashed | revive | quiz | dying | over
let state = 'menu';
let run = null;                 // { mode, difficulty, day, best }
let last = 0;                   // time of the previous animation frame, 0 after any break
let intervals = [], costs = []; // milliseconds per frame, since the run started
let entered = 0;                // when the current screen appeared
let drawsPerFrame = 1;          // raised only by tools/measure.mjs, to find the headroom

// ---- settings kept on this device; private windows may refuse

const unsaved = {}; // until the page is closed

function load(key, fallback) {
  if (key in unsaved) return unsaved[key];
  try { return JSON.parse(localStorage.getItem('ycom.' + key)) ?? fallback; } catch { return fallback; }
}
function save(key, value) {
  try { localStorage.setItem('ycom.' + key, JSON.stringify(value)); } catch { unsaved[key] = value; }
}
function bestKey(r) {
  return 'best.' + (r.mode === 'DAILY' ? 'daily' : 'endless') + '.' + r.difficulty;
}
/** Best score of the mode and difficulty; the daily one counts for its own day and rules only. */
function best(r) {
  const saved = load(bestKey(r), null);
  return saved && saved.day === r.day ? saved.score : 0;
}

// ---- canvas size and automatic quality

const quality = { scale: 1, samples: [], full: 0, settled: false };

function fit() {
  // Draw at screen resolution, but never above the game's own 1920x1080.
  const pixels = stage.clientWidth * (window.devicePixelRatio || 1);
  const scale = Math.max(0.2, Math.min(1, pixels / 1920) * quality.scale);
  if (canvas.width !== Math.round(1920 * scale)) attach(canvas, scale);
  const cropped = stage.clientWidth > innerWidth + 1;
  const smallHud = compact.matches || cropped;
  setCompactHud(smallHud ? Math.max(0, (1 - innerWidth / stage.clientWidth) * 960) : -1);
  $('hud').hidden = !run || !smallHud;
  showHud();
  if (state === 'dying') resizeAscent();
}

/** Lowers the resolution in two steps while frames are slow, and goes back if even that did not help. */
function watchQuality(elapsed) {
  if (quality.settled || elapsed > 250) return;
  quality.samples.push(elapsed);
  if (quality.samples.length < 90) return;
  const typical = quality.samples.reduce((a, b) => a + b, 0) / quality.samples.length;
  quality.samples = [];
  if (quality.scale === 1) {
    if (typical < 21) return;
    quality.full = typical;
    quality.scale = .7;
  } else if (typical < 21) {
    return;
  } else if (quality.scale === .7) {
    quality.scale = .5;
  } else {
    // A phone in power saving mode is fixed at 30 frames per second whatever the resolution.
    quality.settled = true;
    if (typical < quality.full * .9) return;
    quality.scale = 1;
  }
  fit();
}

// ---- statistics

function percentile(values, p) {
  const sorted = [...values].sort((a, b) => a - b);
  return sorted[Math.min(sorted.length - 1, Math.floor(sorted.length * p))] ?? 0;
}

function stats() {
  const line = v => ({ p50: percentile(v, .5), p95: percentile(v, .95), p99: percentile(v, .99), max: v.reduce((a, b) => Math.max(a, b), 0) });
  return { frames: intervals.length, interval: line(intervals), script: line(costs),
    over20ms: intervals.filter(v => v > 20).length, over34ms: intervals.filter(v => v > 34).length,
    canvas: canvas.width + 'x' + canvas.height };
}

function framesPerSecond() {
  const total = intervals.reduce((a, b) => a + b, 0);
  return total ? Math.round(1000 * intervals.length / total) : 0;
}

const WECHAT = /MicroMessenger/.test(navigator.userAgent);
const IPAD = /iPad/.test(navigator.userAgent) || /Macintosh/.test(navigator.userAgent) && navigator.maxTouchPoints > 1;

function device() {
  const agent = navigator.userAgent;
  const system = /iPhone/.test(agent) ? 'iPhone' : IPAD ? 'iPad'
    : /Android/.test(agent) ? 'Android' : /Windows/.test(agent) ? 'Windows' : /Mac/.test(agent) ? 'Mac' : '其他系统';
  const browser = WECHAT ? '微信' : /Edg/.test(agent) ? 'Edge' : /Firefox|FxiOS/.test(agent) ? 'Firefox'
    : /Chrome|CriOS/.test(agent) ? 'Chrome' : /Safari/.test(agent) ? 'Safari' : '其他浏览器';
  return system + ' ' + browser;
}

// ---- screens

/** As on desktop, the death clip plays alone, including its tail on the result screen. */
const MUSIC_LEVELS = { running: 1, countdown: 1, crashed: .4 };
const PANELS = ['menu', 'info', 'paused', 'revive', 'quiz', 'over'];

function enter(next, focus) {
  state = next;
  document.body.dataset.screen = next;
  if (PANELS.includes(next)) $(next).scrollTop = 0;
  last = 0;
  entered = performance.now();
  for (const id of PANELS) $(id).hidden = id !== next;
  if (next !== 'dying') $('ascent').hidden = true;
  fingers.clear();
  $('tools').hidden = !['running', 'countdown', 'paused'].includes(next);
  $('pause').hidden = next !== 'running' && next !== 'countdown';
  $('count').hidden = next !== 'countdown';
  if (next !== 'running') {
    $('practice').hidden = true;
    $('hud').removeAttribute('data-practice');
  }
  setMusicLevel(MUSIC_LEVELS[next] ?? 0);
  if (focus) $(focus).focus({ preventScroll: true });
  else document.activeElement?.blur();
}

function choice(name) {
  return document.querySelector(`input[name=${name}]:checked`).value;
}

function describeMode() {
  const mode = choice('mode'), difficulty = choice('difficulty');
  const daily = mode === 'DAILY';
  $('map-choice').hidden = daily;
  $('daily-course').hidden = !daily;
  $('daily-map').textContent = daily ? dailyMap() : '';
  $('mode-note').textContent = daily
    ? '所有人挑战同一赛道，每天北京时间早上 8 点更新。'
    : '没有终点。每 800 米切换地图，速度与障碍逐步升级。';
  const points = best({ mode, difficulty, day: daily ? dailyCourse() : null });
  $('mode-best').textContent = DIFFICULTIES[difficulty] + ' · ' + (daily ? '今日最高分' : '本机最高分') + '　' + (points || '暂无纪录');
}

function showRecords() {
  const day = dailyCourse();
  $('scores').replaceChildren(...Object.entries(DIFFICULTIES).map(([difficulty, label]) => {
    const row = document.createElement('tr');
    row.insertCell().textContent = label;
    row.insertCell().textContent = best({ mode: 'ENDLESS', difficulty, day: null }) || '—';
    row.insertCell().textContent = best({ mode: 'DAILY', difficulty, day }) || '—';
    return row;
  }));
  const study = load('study', { correct: 0, distance: 0 });
  $('study-total').textContent = `累计答对 ${study.correct} 题 · 答题复活最远 ${study.distance} 米`;
}

function showInfo(page) {
  for (const section of $('info').querySelectorAll('section')) section.hidden = section.id !== page;
  if (page === 'records') showRecords();
  enter('info', page === 'settings' ? 'set-mute' : 'close-info');
}

function openMenu() {
  run = null;
  $('hud').hidden = true;
  describeMode();
  enter('menu', state === 'menu' ? null : 'go');
}

function begin(startRun) {
  stopAscension();
  startRun();
  fit();
  intervals = [];
  costs = [];
  resumePlay();
}

function newRun(practice) {
  wakeSound();
  const mode = choice('mode'), difficulty = choice('difficulty');
  save('mode', mode);
  save('difficulty', difficulty);
  run = { mode, difficulty, day: mode === 'DAILY' ? dailyCourse() : null };
  run.best = best(run);
  save('map', $('map').value);
  const names = [...$('map').options].map(option => option.value).filter(Boolean);
  const map = $('map').value || names[Math.floor(Math.random() * names.length)];
  begin(() => start(mode, difficulty, run.best, map, practice));
}

function resumePlay() {
  guardBack();
  enter('running');
  requestAnimationFrame(loop);
}

let countdown = 0; // timer id

/** 3-2-1 before play continues, like the desktop game. */
function countDown() {
  enter('countdown');
  const steps = ['3', '2', '1', '开始！'];
  const step = () => {
    if (!steps.length) return resumePlay();
    const text = steps.shift();
    const value = document.createElement('strong');
    value.textContent = text;
    $('count').classList.toggle('go', !steps.length);
    $('count').replaceChildren(value);
    playSound(steps.length ? 'count' : 'go');
    countdown = setTimeout(step, steps.length ? 800 : 500);
  };
  step();
}

function pause() {
  if (state !== 'running' && state !== 'countdown') return;
  clearTimeout(countdown);
  dropPresses();
  $('paused-text').textContent = isPractising() ? '教程进行中' : `${score()} 分 · ${distance()} 米`;
  $('quit').textContent = isPractising() ? '返回菜单' : '结束本局';
  enter('paused', 'resume');
}

function crash() {
  if (state !== 'running') return;
  enter('crashed');
  prepareAscension();
  // Leave the web collision cue and mis-tap guard intact before the desktop death sequence.
  setTimeout(() => {
    if (canQuizRevive() || canCapsuleRevive() || canCoinRevive()) askRevive();
    else ascend();
  }, 600);
}

// DeathSequence and PlayingState.drawDeathAnimation, in visible CSS pixels.
// The game stage may be wider than the phone or shorter than its viewport.
const ASCENT_SECONDS = 3.5, ASCENT_SKIP_AFTER = 0.5;
const reducedMotion = matchMedia('(prefers-reduced-motion: reduce)');
let ascentTime = 0;

function resizeAscent() {
  const layer = $('ascent');
  const scale = Math.min(devicePixelRatio || 1, 1920 / Math.max(innerWidth, innerHeight));
  layer.width = Math.round(innerWidth * scale);
  layer.height = Math.round(innerHeight * scale);
  layer.getContext('2d').setTransform(layer.width / innerWidth, 0, 0, layer.height / innerHeight, 0, 0);
  drawAscent(ascentTime);
}

function ascend() {
  enter('dying');
  ascentTime = 0;
  $('ascent').hidden = false;
  resizeAscent();
  playSound('ascension');
  const start = entered;
  const step = now => {
    if (state !== 'dying') return;
    ascentTime = Math.max(0, (now - start) / 1000);
    if (ascentTime >= ASCENT_SECONDS) return finish();
    drawAscent(ascentTime);
    requestAnimationFrame(step);
  };
  requestAnimationFrame(step);
}

function skipAscent() {
  if (state === 'dying' && ascentTime >= ASCENT_SKIP_AFTER) finish();
}

function drawAscent(time) {
  const g = $('ascent').getContext('2d');
  const t = time / ASCENT_SECONDS, W = innerWidth, H = innerHeight;
  // Match the desktop 1920 × 1080 coordinates. Cap only the foreground on narrow phones.
  const unit = Math.min(H / 1080, W / 840);
  const still = reducedMotion.matches;
  g.clearRect(0, 0, W, H);
  g.globalAlpha = Math.min(.82, t * 1.6);
  g.fillStyle = 'rgb(20 0 6)';
  g.fillRect(0, 0, W, H);

  const phase = still ? .2 : t;
  const ease = 1 - (1 - phase) ** 2, y = (.72 - .52 * ease) * H;
  const size = 594 * unit * (1 - .25 * phase);
  const alpha = t < .65 ? 1 : Math.max(0, (1 - t) / .35);
  g.globalAlpha = alpha * .45;
  g.fillStyle = 'rgb(255 244 200)';
  g.beginPath();
  g.arc(W / 2, y, size * (.62 + .12 * Math.sin(phase * Math.PI * 4)), 0, 2 * Math.PI);
  g.fill();
  const width = size * ascentImage.naturalWidth / ascentImage.naturalHeight;
  g.globalAlpha = alpha;
  g.save();
  g.translate(W / 2, y);
  if (!still) g.rotate(t * 150 * Math.PI / 180);
  g.drawImage(ascentImage, -width / 2, -size / 2, width, size);
  g.restore();

  const text = (words, height, font, line, stroke, fill) => {
    g.font = `bold ${font}px Arial, "PingFang SC", "Microsoft YaHei", "Noto Sans CJK SC", sans-serif`;
    g.lineWidth = line;
    g.strokeStyle = stroke;
    g.fillStyle = fill;
    g.strokeText(words, W / 2, height);
    g.fillText(words, W / 2, height);
  };
  g.textAlign = 'center';
  g.lineJoin = 'round';
  g.globalAlpha = Math.max(0, Math.min(1, (t - .3) / .4));
  text('你跑不过我！', H * .22, 120 * unit, 8 * unit, '#6e0000', '#ffd700');
  g.globalAlpha = 1;
  if (time >= ASCENT_SKIP_AFTER) {
    text(TOUCH ? '点一下跳过' : '按任意键跳过', Math.min(H * .92, H - 36),
      Math.max(16, 28 * unit), Math.max(3, 5 * unit), '#3c0000', 'rgb(255 255 255 / .9)');
  }
}

function askRevive() {
  const cost = coinReviveCost();
  $('revive-score').textContent = `${score()} 分 · ${distance()} 米`;
  $('revive-balance').textContent = coins();
  $('revive-quiz').textContent = '答题复活' + (TOUCH ? '' : ' (Q)') + ' · 免费，不限次数';
  $('revive-capsule').hidden = !canCapsuleRevive();
  $('revive-capsule').textContent = `使用胶囊（剩 ${capsules()} 个）`;
  $('revive-coins').hidden = !canCoinRevive();
  $('revive-coins').textContent = `使用 ${cost} 金币`;
  $('revive-quiz').hidden = $('revive-note').hidden = !canQuizRevive();
  $('revive-note').textContent = quizRevives() ? `计入最高分的成绩：${rankedScore()} 分` : '首次答题复活后，新增得分不计入最高分。';
  enter('revive', canQuizRevive() ? 'revive-quiz' : canCapsuleRevive() ? 'revive-capsule' : 'revive-coins');
}

// ---- quiz revive: any number of questions, one right answer pays for one revive

let asking = false;

function showQuestion() {
  const { phase, topic, stem, options, correct, chosen, explanation } = JSON.parse(question());
  const right = phase === 'RIGHT';
  asking = phase === 'ASKING';
  $('quiz-topic').textContent = topic;
  $('quiz-stem').textContent = stem;
  $('quiz-options').replaceChildren(...options.map((text, i) => {
    const button = document.createElement('button'), label = document.createElement('span');
    label.textContent = text;
    button.append(label);
    button.dataset.number = i + 1;
    button.disabled = !asking;
    button.onclick = () => chooseAnswer(i);
    if (!asking) {
      button.className = i === correct ? 'right' : i === chosen ? 'wrong' : 'other';
      button.dataset.mark = i === correct ? '正确答案' : i === chosen ? '你的选择' : '';
    }
    return button;
  }));
  const tally = quizAnswered() ? `本局答对 ${quizCorrect()} / ${quizAnswered()} 题。` : '';
  $('quiz-verdict').textContent = asking ? '' : right ? '答对了！' : '答错了，看看解析，再来一题。';
  $('quiz-explanation').textContent = asking ? (TOUCH ? '点一个选项作答' : '按 1–4 或点选项作答') + '，不限时间。答错会换一题。' + tally : explanation;
  $('quiz-next').hidden = asking;
  $('quiz-next').textContent = right ? '复活，继续跑' : '下一题';
  $('quiz-back').hidden = right; // a right answer is already worth a revive
  enter('quiz', asking ? null : 'quiz-next');
  $('quiz').scrollTop = 0;
}

function chooseAnswer(option) {
  if (state !== 'quiz' || !asking) return;
  const before = quizCorrect();
  answerQuiz(option);
  save('missed', missedQuestions());
  playSound(quizCorrect() > before ? 'win' : 'slide');
  showQuestion();
}

function afterAnswer() {
  if (state !== 'quiz' || asking) return;
  if (reviveWithQuiz()) {
    showHud();
    countDown();
  } else {
    nextQuestion();
    showQuestion();
  }
}

/** Leaves the question for the other choices. A right answer can only be spent. */
function closeQuiz() {
  if (state === 'quiz' && !$('quiz-back').hidden) askRevive();
}

/** Right answers and the longest quiz run on this device, kept apart from the best scores. */
function studyRecord() {
  const total = load('study', { correct: 0, distance: 0 });
  total.correct += quizCorrect();
  if (quizRevives()) total.distance = Math.max(total.distance, distance());
  save('study', total);
  return `答对 ${quizCorrect()} / ${quizAnswered()} 题，答题复活 ${quizRevives()} 次`
    + (quizRevives() ? ` · 计入最高分的是第一次答题复活前的 ${rankedScore()} 分` : '')
    + ` · 累计答对 ${total.correct} 题` + (total.distance ? `，答题最远 ${total.distance} 米` : '');
}

function useRevive(capsule) {
  if (state !== 'revive' || !revive(capsule)) return;
  showHud();
  countDown();
}

function finish() {
  const points = rankedScore(), record = points > run.best;
  if (record) {
    run.best = points;
    save(bestKey(run), { day: run.day, score: points });
    if (state !== 'dying') playSound('win');
  }
  $('again').textContent = TOUCH ? '再跑一次' : '再跑一次 (R)';
  $('record').textContent = record ? `新纪录！${points} 分` : '';
  $('over-score').textContent = '得分：' + score();
  $('over-detail').textContent = `金币 ${coins()}　|　胶囊 ${capsules()}　|　最高分 ${run.best}`;
  $('over-stats').textContent = `${MODES[run.mode]} · ${DIFFICULTIES[run.difficulty]}　${distance()} 米 · ${seconds()} 秒`;
  const tasks = missionRows(window.missions());
  $('task-list').replaceChildren(...tasks);
  $('task-total').textContent = missionsDone() + ' / ' + tasks.length;
  $('tasks').hidden = !tasks.length;
  $('study').hidden = !quizAnswered();
  $('over-quiz').textContent = quizAnswered() ? studyRecord() : '';
  $('copy-note').textContent = '';
  $('copy-text').hidden = true;
  enter('over', 'again');
}

/** What the copy button puts on the clipboard; nothing is ever sent anywhere by the page. */
function resultText() {
  return `YCOM 跑酷 · ${MODES[run.mode]}${run.day ? ' ' + run.day.split('|')[0] : ''} · ${DIFFICULTIES[run.difficulty]}\n`
    + `${score()} 分 · ${distance()} 米${reviveUsed() ? ' · 用过复活' : ''}\n`
    + (quizAnswered() ? `政治题答对 ${quizCorrect()} / ${quizAnswered()} · 答题复活 ${quizRevives()} 次` + (quizRevives() ? ` · 答题复活前 ${rankedScore()} 分` : '') + '\n' : '')
    + `${device()} · ${framesPerSecond()} 帧/秒 · 画质 ${Math.round(quality.scale * 100)}% · 版本 ${VERSION}`;
}

async function copyResult() {
  const text = resultText();
  try {
    await navigator.clipboard.writeText(text);
    $('copy-note').textContent = '已复制，去群里粘贴吧。';
  } catch {
    // Plain http pages and some in-app browsers have no clipboard access.
    $('copy-text').value = text;
    $('copy-text').hidden = false;
    $('copy-text').select();
    $('copy-note').textContent = '请长按下面的文字复制（电脑按 Ctrl+C 或 ⌘C）。';
  }
}

// ---- frame loop

function loop(now) {
  if (state !== 'running') return;
  const elapsed = last ? now - last : 0;
  last = now;
  const started = performance.now(), wasPractising = isPractising();
  frame(elapsed / 1000);
  for (let i = 1; i < drawsPerFrame; i++) frame(0);
  costs.push(performance.now() - started);
  if (elapsed) {
    intervals.push(elapsed);
    watchQuality(elapsed);
  }
  showPractice();
  showHud();
  if (wasPractising && !isPractising()) {
    save('practised', true);
    return countDown();
  }
  if (isDead()) return crash();
  requestAnimationFrame(loop);
}

const GESTURES = TOUCH ? { MOVE_LEFT: '向左滑', MOVE_RIGHT: '向右滑', JUMP: '向上滑', SLIDE: '向下滑' }
  : { MOVE_LEFT: '按 ← 或 A', MOVE_RIGHT: '按 → 或 D', JUMP: '按 ↑ 或 W', SLIDE: '按 ↓ 或 S' };

function showPractice() {
  const active = isPractising(), action = active ? practiceAction() : '';
  $('practice').hidden = !active;
  $('hud').toggleAttribute('data-practice', active);
  if (!active) return;
  const key = action ? GESTURES[action] : '很好！';
  if ($('practice-key').textContent !== key) {
    $('practice-key').textContent = key;
    if (!action) playSound('coin');
  }
  const text = practiceText(), progress = practiceProgress();
  if ($('practice-text').textContent !== text) $('practice-text').textContent = text;
  if ($('practice-progress').textContent !== progress) $('practice-progress').textContent = progress;
}

function setText(id, text) {
  if ($(id).textContent !== text) $(id).textContent = text;
}

let shownMissions = '';

/** Phones only: the numbers in the picture would be about 7 pixels high there. */
function showHud() {
  if ($('hud').hidden) return;
  setText('hud-score', score() + ' 分');
  setText('hud-distance', distance() + ' 米');
  setText('hud-coins', '金币 ' + coins());
  setText('hud-capsules', '胶囊 ' + capsules());
  const missions = window.missions();
  if (missions === shownMissions) return;
  shownMissions = missions;
  $('hud-missions').replaceChildren(...missionRows(missions));
}

function missionRows(missions) {
  return missions.split('\n').filter(Boolean).map(line => {
    const [done, description, progress] = line.split('\t'), row = document.createElement('div');
    row.className = done === '1' ? 'done' : '';
    row.append(description, Object.assign(document.createElement('span'), { textContent: done === '1' ? '完成' : progress }));
    return row;
  });
}

// ---- input

const KEYS = { ArrowLeft: 'MOVE_LEFT', KeyA: 'MOVE_LEFT', ArrowRight: 'MOVE_RIGHT', KeyD: 'MOVE_RIGHT',
  ArrowUp: 'JUMP', KeyW: 'JUMP', Space: 'JUMP', ArrowDown: 'SLIDE', KeyS: 'SLIDE' };

addEventListener('keydown', event => {
  wakeSound();
  if (event.ctrlKey || event.metaKey || event.altKey) return;
  if (state === 'menu' && event.code === 'Enter' && event.target === document.body && !event.repeat && !$('options').hidden) {
    event.preventDefault();
    $('go').click();
    return;
  }
  if (state === 'dying') {
    event.preventDefault();
    if (!event.repeat) skipAscent();
    return;
  }
  if (state === 'info' && event.code === 'Escape') return openMenu();
  if (!event.repeat && performance.now() - entered > 300) {
    if (state === 'over' && event.code === 'KeyR') return newRun(false);
    if (state === 'revive') {
      const id = { KeyQ: 'revive-quiz', KeyY: 'revive-capsule', KeyC: 'revive-coins', Escape: 'revive-no' }[event.code];
      if (id && !$(id).hidden) return $(id).click();
    }
  }
  if (event.code === 'KeyP' || event.code === 'Escape') {
    if (event.repeat) return;
    if (state === 'quiz') { if (event.code === 'Escape') closeQuiz(); }
    else if (state === 'paused') countDown();
    else pause();
    return;
  }
  if (event.code === 'KeyM' && !event.repeat) return toggleMute();
  if (event.code === 'KeyN' && !event.repeat) return toggleMusic();
  if (event.code === 'Space' && !SPACE_PRESSES_BUTTONS.includes(state)) event.preventDefault();
  const number = /^(Digit|Numpad)([1-4])$/.exec(event.code);
  if (state === 'quiz' && number && !event.repeat) return chooseAnswer(number[2] - 1);
  const action = KEYS[event.code];
  if (!action || state !== 'running') return;
  event.preventDefault();
  if (!event.repeat) press(action);
});

// Someone still tapping Space to jump must not spend coins or skip the result after a crash.
const SPACE_PRESSES_BUTTONS = ['menu', 'info', 'paused'];
addEventListener('keyup', event => {
  if (event.code === 'Space' && !SPACE_PRESSES_BUTTONS.includes(state)) event.preventDefault();
});

// The second tap of a double tap must not press a button of the screen that just appeared.
addEventListener('click', event => {
  if (performance.now() - entered > 300 || !event.target.closest('.panel')) return;
  event.preventDefault();
  event.stopPropagation();
}, true);

addEventListener('click', event => { if (!event.target.closest('button')) skipAscent(); });

// One swipe is one action, sent as soon as the finger has moved far enough. Swipes may start
// anywhere, including the empty bars beside the picture where thumbs rest, and fingers may overlap.
const fingers = new Map();
let swipedTool;
$('tools').addEventListener('click', event => {
  if (swipedTool != null && swipedTool === event.pointerId) event.stopPropagation();
}, true);
// Phones accept the end of a touch as permission to play sound, but not its start.
for (const type of ['pointerup', 'touchend', 'click']) addEventListener(type, wakeSound, { capture: true, passive: true });
addEventListener('pointerdown', event => {
  wakeSound();
  swipedTool = null;
  // The corner buttons lie where a thumb swipes, so swipes may start on them as well.
  if (!event.target.closest('.panel, #practice button, #pad')) {
    fingers.set(event.pointerId, { x: event.clientX, y: event.clientY, tool: !!event.target.closest('#tools') });
  }
});
addEventListener('pointermove', event => {
  const from = fingers.get(event.pointerId);
  if (!from) return;
  if (state !== 'running') { // movement during a countdown must not count later
    from.x = event.clientX;
    from.y = event.clientY;
    return;
  }
  const dx = event.clientX - from.x, dy = event.clientY - from.y;
  if (Math.max(Math.abs(dx), Math.abs(dy)) < 24) return;
  press(Math.abs(dx) > Math.abs(dy) ? (dx < 0 ? 'MOVE_LEFT' : 'MOVE_RIGHT') : (dy < 0 ? 'JUMP' : 'SLIDE'));
  if (from.tool) swipedTool = event.pointerId;
  fingers.delete(event.pointerId);
});
for (const type of ['pointerup', 'pointercancel']) addEventListener(type, event => fingers.delete(event.pointerId));
addEventListener('contextmenu', event => { if (TOUCH) event.preventDefault(); });

/** A menu left open overnight would name yesterday's map. */
function refreshMenu() {
  if (state === 'menu' && !$('options').hidden) describeMode();
  if (state === 'info' && !$('records').hidden) showRecords();
}
document.addEventListener('visibilitychange', () => {
  if (document.hidden) {
    pause();
    sound.context?.suspend().catch(() => {}); // no music from a page nobody is looking at
  } else {
    refreshMenu();
    if (sound.context) wakeSound();
  }
});
addEventListener('focus', refreshMenu);
addEventListener('blur', pause);
document.addEventListener('fullscreenchange', () => { if (!document.fullscreenElement) pause(); });

/** The first Back button press or edge swipe in a run pauses it; only the next one leaves the page. */
function guardBack() {
  if (!history.state?.run) history.pushState({ run: true }, '');
}
addEventListener('popstate', () => { if (state === 'quiz') closeQuiz(); else if (state === 'info') openMenu(); else pause(); });

addEventListener('resize', fit);
// Fullscreen is optional. Keep the current orientation and the in-browser layout on failure.
const full = $('fullscreen');
function setting(id, on) {
  $(id).setAttribute('aria-pressed', String(on));
  $(id).querySelector('span').textContent = on ? '开' : '关';
}

full.hidden = $('set-full').hidden = !document.fullscreenEnabled;
setting('set-full', !!document.fullscreenElement);
full.onclick = async () => {
  try {
    if (document.fullscreenElement) await document.exitFullscreen();
    else await document.documentElement.requestFullscreen({ navigationUI: 'hide' });
  } catch { full.hidden = $('set-full').hidden = true; }
};
document.addEventListener('fullscreenchange', () => {
  setting('set-full', !!document.fullscreenElement);
  full.setAttribute('aria-label', document.fullscreenElement ? '退出全屏' : '全屏');
});

const SPEAKER = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" aria-hidden="true"><path d="M4 9v6h4l5 4V5L8 9z" fill="currentColor"/>';
function showMute() {
  setting('set-mute', !sound.muted);
  $('mute').innerHTML = SPEAKER + (sound.muted ? '<path d="M16 9l6 6M22 9l-6 6"/></svg>' : '<path d="M16.5 8.5a5 5 0 0 1 0 7M19 6a9 9 0 0 1 0 12"/></svg>');
  $('mute').setAttribute('aria-label', sound.muted ? '打开声音' : '关闭声音');
}
function toggleMute() {
  sound.muted = !sound.muted;
  if (sound.muted) stopAscension();
  save('muted', sound.muted);
  showMute();
  updateMusic();
}

function showMusic() {
  setting('set-music', music.on);
  $('music').innerHTML = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" aria-hidden="true"><path d="M9 18V5l11-2v13"/><circle cx="6.5" cy="18" r="2.5" fill="currentColor"/><circle cx="17.5" cy="16" r="2.5" fill="currentColor"/>'
    + (music.on ? '</svg>' : '<path d="M3 3l18 18"/></svg>');
  $('music').setAttribute('aria-label', music.on ? '关闭音乐' : '打开音乐');
}
function toggleMusic() {
  music.on = !music.on;
  save('music', music.on);
  showMusic();
  updateMusic();
}

$('menu-card').onsubmit = event => { event.preventDefault(); if (state === 'menu') newRun(!load('practised', false)); };
$('go-practice').onclick = () => newRun(true);
$('practice-skip').onclick = () => { skipPractice(); save('practised', true); countDown(); };
$('music').onclick = event => { toggleMusic(); event.currentTarget.blur(); };
$('mute').onclick = event => { toggleMute(); event.currentTarget.blur(); };
for (const button of $('pad').querySelectorAll('button')) {
  button.onclick = () => {
    if (state === 'running') press(button.dataset.action);
    button.blur();
  };
}
$('pause').onclick = pause;
$('resume').onclick = countDown;
$('quit').onclick = () => { if (isPractising()) openMenu(); else finish(); };
$('revive-quiz').onclick = () => { if (state === 'revive') { openQuiz(); showQuestion(); } };
$('quiz-next').onclick = afterAnswer;
$('quiz-back').onclick = closeQuiz;
$('revive-capsule').onclick = () => useRevive(true);
$('revive-coins').onclick = () => useRevive(false);
$('revive-no').onclick = ascend;
$('again').onclick = () => newRun(false);
$('back').onclick = openMenu;
$('copy').onclick = copyResult;
for (const input of document.querySelectorAll('#options input')) input.onchange = describeMode;
$('next-map').onclick = () => {
  const map = $('map');
  map.selectedIndex = map.selectedIndex % (map.options.length - 1) + 1;
};
for (const button of document.querySelectorAll('[data-page]')) button.onclick = () => showInfo(button.dataset.page);
$('close-info').onclick = openMenu;
$('set-full').onclick = full.onclick;
$('set-mute').onclick = toggleMute;
$('set-music').onclick = toggleMusic;

// ---- start-up

const ascentImage = new Image();

async function loadAscensionImage() {
  ascentImage.src = `assets/ascension.png?v=${VERSION}`;
  await ascentImage.decode();
}

async function loadTexture(key) {
  const image = new Image();
  image.src = `assets/${key}.webp?v=${VERSION}`;
  await image.decode();
  addImage(key, image, image.naturalWidth, image.naturalHeight);
}

async function loadQuestions() {
  const response = await fetch(`assets/kaoyan-politics.json?v=${VERSION}`);
  if (!response.ok) throw new Error('questions: ' + response.status);
  loadQuiz(await response.text(), load('missed', ''));
}

(async () => {
  sound.muted = load('muted', false);
  showMute();
  music.on = load('music', true);
  showMusic();
  if (loadProblem) return; // already explained by index.html
  let loaded = 0;
  const parts = [...TEXTURES.map(key => () => loadTexture(key)), loadQuestions, loadAscensionImage];
  await Promise.all(parts.map(async part => {
    for (let attempt = 1; ; attempt++) {
      try { await part(); break; } catch (error) {
        if (attempt === 3) throw error;
        await new Promise(resolve => setTimeout(resolve, attempt * 1000));
      }
    }
    loaded++;
    if (!loadProblem) $('status').textContent = `正在加载 ${loaded} / ${parts.length}`;
  }));
  attach(canvas, 1);
  for (const name of ['mode', 'difficulty']) {
    const saved = document.querySelector(`input[name=${name}][value="${load(name, '')}"]`);
    if (saved) saved.checked = true;
  }
  for (const line of maps().split('\n')) {
    const [name, label] = line.split('\t');
    $('map').add(new Option(label, name));
  }
  $('map').value = load('map', $('map').options[1].value);
  if ($('map').selectedIndex < 0) $('map').selectedIndex = 1; // a map that was removed: the classic one
  $('controls-hint').textContent = TOUCH ? '左右滑换道　上滑跳跃　下滑滑铲'
    : '方向键 / WASD 移动　 P 暂停　 N 音乐　 M 静音';
  $('status').hidden = true;
  $('options').hidden = false;
  openMenu();
  prepareMusic();
})().catch(error => {
  scriptFailed();
  console.error(error);
});
