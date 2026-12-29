'use strict';
const $ = id => document.getElementById(id);
const VERSION = document.documentElement.dataset.version;
const ENDLESS_RULES = endlessRulesVersion();
const TEXTURES = ['background', 'road_texture', 'container_front', 'container_side', 'container_top', 'obs_ramp_tex',
  'obs_train', 'obs_jump', 'obs_slide',
  'obs_urban_jump', 'obs_urban_slide', 'obs_urban_block', 'obs_tunnel_jump', 'obs_tunnel_slide', 'obs_tunnel_block',
  'run', 'jump', 'boost', 'slide', 'coin', 'magnet', 'sprite', 'revival', 'treadmill', 'random', 'board',
  'coin_neon', 'coin_subway', 'coin_dunes', 'coin_glacier', 'coin_changan', 'coin_route66', 'coin_campus', 'coin_exam',
  'obs_campus_jump', 'obs_campus_slide', 'obs_campus_block', 'obs_exam_jump', 'obs_exam_slide', 'obs_exam_block',
  'obs_changan_jump', 'obs_changan_slide', 'obs_changan_block', 'obs_glacier_jump', 'obs_glacier_slide', 'obs_glacier_block',
  'obs_dunes_jump', 'obs_dunes_slide', 'obs_dunes_block', 'obs_route66_jump', 'obs_route66_slide', 'obs_route66_block',
  'bldg_campus_hall', 'bldg_campus_flametree', 'bldg_campus_palm', 'bldg_campus_lotus', 'bldg_exam_shelf', 'bldg_exam_desk', 'bldg_exam_board',
  'bldg_neon_apt', 'bldg_neon_arcade', 'bldg_neon_vending', 'bldg_neon_mall',
  'bldg_subway_escalator', 'bldg_subway_lightbox', 'bldg_subway_ticket', 'bldg_subway_pillar',
  'bldg_dunes_oasis', 'bldg_dunes_tent', 'bldg_dunes_camel', 'bldg_dunes_ruin',
  'bldg_route66_motel', 'bldg_route66_gas', 'bldg_route66_cactus', 'bldg_route66_billboard',
  'bldg_changan_tavern', 'bldg_changan_tree', 'bldg_changan_stall', 'bldg_changan_arch',
  'bldg_glacier_spruce', 'bldg_glacier_cabin', 'bldg_glacier_crystal', 'bldg_glacier_camp',
  'pagoda', 'sakura', 'bldg_torii', 'bldg_castle', 'bldg_lantern', 'bldg_shop', 'bldg_bamboo', 'bldg_pine', 'bldg_kitsune', 'bldg_bell'];
const MODES = { DAILY: '每日挑战', ENDLESS: '无尽模式', TARGET_RUN: '目标赛' };
const DIFFICULTIES = { EASY: '简单', MEDIUM: '普通', HARD: '困难' };
const TOUCH = matchMedia('(pointer: coarse)').matches;
const compact = matchMedia('(max-width: 1099px), (max-height: 580px)');
const canvas = $('game'), stage = $('stage');

// menu | info | running | countdown | paused | crashed | revive | quiz | dying | over
let state = 'menu';
let run = null;                 // { mode, difficulty, day, best }
let activeChallenge = null;
let pendingChallenge = null;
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
  try {
    localStorage.setItem('ycom.' + key, JSON.stringify(value));
    delete unsaved[key];
    return true;
  } catch {
    unsaved[key] = value;
    return false;
  }
}
function bestKey(r) {
  return r.mode === 'DAILY'
    ? 'best.daily.' + r.difficulty
    : 'best.' + ENDLESS_RULES + '.' + r.difficulty;
}
/** Best score of the mode and difficulty; the daily one counts for its own day and rules only. */
function best(r) {
  const saved = load(bestKey(r), null);
  return saved && saved.day === r.day ? saved.score : 0;
}
/** Read-only legacy endless best, kept on disk but never compared with current-rule scores. */
function historicalEndlessBest(difficulty) {
  const legacy = load('best.endless.' + difficulty, null);
  const points = typeof legacy === 'number' ? legacy : legacy?.score || 0;
  return Number.isFinite(points) && points > 0 ? points : 0;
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
const PANELS = ['menu', 'challenge', 'info', 'paused', 'revive', 'quiz', 'over'];

function enter(next, focus) {
  state = next;
  document.body.dataset.screen = next;
  if (PANELS.includes(next)) $(next).scrollTop = 0;
  last = 0;
  entered = performance.now();
  for (const id of PANELS) $(id).hidden = id !== next;
  if (next !== 'dying') $('ascent').hidden = true;
  if (next !== 'running') fingers.clear(); // one put down during the countdown may swipe right after it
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
  const history = daily ? 0 : historicalEndlessBest(difficulty);
  $('mode-history').textContent = history ? `历史规则最高分 ${history} 分` : '';
  $('mode-history').hidden = !history;
}

function showRecords() {
  const day = dailyCourse();
  $('scores').replaceChildren(...Object.entries(DIFFICULTIES).map(([difficulty, label]) => {
    const row = document.createElement('tr');
    row.insertCell().textContent = label;
    row.insertCell().textContent = best({ mode: 'ENDLESS', difficulty, day: null }) || '—';
    row.insertCell().textContent = best({ mode: 'DAILY', difficulty, day }) || '—';
    const history = historicalEndlessBest(difficulty);
    row.insertCell().textContent = history || '—';
    return row;
  }));
  const study = load('study', { correct: 0, distance: 0 });
  $('study-total').textContent = `累计答对 ${study.correct} 题 · 答题复活最远 ${study.distance} 米`;
}

let infoPage = '';

function showInfo(page) {
  infoPage = page;
  guardBack(); // the back button closes the page, not the game
  for (const section of $('info').querySelectorAll('section')) section.hidden = section.id !== page;
  $('close-info').textContent = BANK_PAGES.includes(page) ? '返回题库' : '返回菜单';
  if (page === 'records') showRecords();
  if (page === 'banks') showBanks();
  enter('info', page === 'settings' ? 'set-mute' : 'close-info');
}

/** Importing and exporting are steps of the bank page. */
const BANK_PAGES = ['import', 'export'];
function closeInfo() {
  if (BANK_PAGES.includes(infoPage)) showInfo('banks');
  else openMenu();
}

// ---- question banks: the game keeps them, this page stores and shows them

let banksMissing = false;
let bankPrompt = ''; // what an AI needs to know to write a bank

function saveStudy() { return save('quizStudy', JSON.parse(savedStudy())); }
function saveBanks() { return save('quizBanks', JSON.parse(savedBanks())) & saveStudy(); }

function element(tag, text, className) {
  const e = document.createElement(tag);
  if (text) e.textContent = text;
  if (className) e.className = className;
  return e;
}

function accuracy(asked, wrong) {
  return Math.round(100 * (asked - wrong) / asked) + '%';
}

function bankNote(text) { $('bank-note').textContent = text; }

function showBanks(note = '') {
  const data = JSON.parse(banks());
  $('bank-list').replaceChildren(...data.banks.map(bank => {
    const row = element('div', '', 'bank'), label = element('label'), box = element('input'), text = element('span', bank.title);
    box.type = 'checkbox';
    box.checked = bank.chosen;
    box.onchange = () => {
      const done = chooseBank(bank.id, box.checked);
      showBanks(!done ? '至少要留一个题库。' : saveStudy() ? '' : NOT_SAVED);
      [...$('bank-list').querySelectorAll('input')][data.banks.indexOf(bank)].focus();
    };
    text.append(element('small', `${bank.questions} 题` + (bank.asked
      ? ` · 做过 ${bank.done} 题 · 正确率 ${accuracy(bank.asked, bank.wrong)}` : ' · 还没做过')));
    label.append(box, text);
    row.append(label);
    if (bank.own) {
      const share = element('button', '分享'), remove = element('button', '删除');
      share.onclick = () => showExport(`分享「${bank.title}」`, '同学在「导入题库」里粘贴这段内容，或选择保存的文件，就能用这份题库。',
        shareBank(bank.id), bank.title);
      remove.onclick = () => {
        // "Keep" takes the place of the button just pressed, so a double click deletes nothing.
        const sure = element('button', '确定删除'), keep = element('button', '取消');
        sure.onclick = () => {
          removeBank(bank.id);
          showBanks(saveBanks() ? `已删除「${bank.title}」。答题记录还留着，重新导入会接上。` : NOT_SAVED);
        };
        keep.onclick = () => showBanks();
        share.replaceWith(sure);
        remove.replaceWith(keep);
        keep.focus();
      };
      row.append(share, remove);
    }
    return row;
  }));
  $('missed-first').checked = data.missedFirst;
  showMistakes();
  bankNote(note || (banksMissing ? '有内容没有加载成功，刷新页面再试。' : ''));
}

const NOT_SAVED = '浏览器没有空间或不允许保存，关掉这个页面后改动会丢失。';
let mistakesShown = 50;

function showMistakes() {
  const { topics, questions } = JSON.parse(mistakes()), rows = JSON.parse(banks()).banks;
  const asked = rows.reduce((sum, row) => sum + row.asked, 0), wrong = rows.reduce((sum, row) => sum + row.wrong, 0);
  const open = questions.filter(q => q.missed).length;
  $('missed-count').textContent = open ? `有 ${open} 道错题还没改正，只抽上面选中的题库` : '现在没有要改正的错题';
  $('mistake-total').textContent = !asked ? '还没有答题记录。跑一局无尽模式，撞倒后选「答题复活」。'
    : `一共答了 ${asked} 次，正确率 ${accuracy(asked, wrong)}。` + (open ? `还有 ${open} 道错题没改正。` : questions.length ? '错题都改正了。' : '还没有错题。');
  $('weak').hidden = !topics.length;
  $('weak-list').replaceChildren(...topics.slice(0, 8).map(topic => {
    const row = element('div', topic.name);
    row.append(element('small', `答错 ${topic.wrong} / ${topic.asked} 次`));
    return row;
  }));
  $('mistake-list').replaceChildren(...questions.slice(0, mistakesShown).map(q => {
    const row = element('details'), summary = element('summary', q.stem), answer = element('p', '答案：');
    const day = q.lastWrong ? ' · 最近答错 ' + new Date(q.lastWrong).toLocaleDateString('zh-CN') : '';
    summary.append(element('small', `${q.missed ? '没改正' : '已改正'} · 答错 ${q.wrong} / ${q.asked} 次${day}`, q.missed ? 'missed' : ''));
    answer.append(element('strong', q.answer));
    row.append(summary, answer, element('p', q.explanation));
    return row;
  }));
  $('more-mistakes').hidden = questions.length <= mistakesShown;
}

function showBankTab() {
  const mistakesTab = choice('banks') === 'mistakes';
  $('bank-choose').hidden = mistakesTab;
  $('bank-mistakes').hidden = !mistakesTab;
  bankNote('');
}

/** Copies, or says no: plain http pages and some in-app browsers have no clipboard access. */
async function copy(text) {
  try {
    await navigator.clipboard.writeText(text);
    return true;
  } catch { return false; }
}

let exportName = '';

/** A text to copy or save. Downloads do not work everywhere, WeChat for one, so the text itself is always there. */
function showExport(title, hint, text, name, type = 'json') {
  $('export-title').textContent = title;
  $('export-hint').textContent = hint;
  $('export-text').value = text;
  $('export-note').textContent = '';
  exportName = name.replace(/[\\/:*?"<>|]/g, '_') + '.' + type;
  showInfo('export');
}

async function copyExport() {
  if (await copy($('export-text').value)) $('export-note').textContent = '已复制。';
  else {
    $('export-text').focus();
    $('export-text').select();
    $('export-note').textContent = '请长按上面的文字复制（电脑按 Ctrl+C 或 ⌘C）。';
  }
}

function saveExport() {
  const link = element('a');
  link.href = URL.createObjectURL(new Blob([$('export-text').value], { type: exportName.endsWith('.json') ? 'application/json' : 'text/plain' }));
  link.download = exportName;
  link.click();
  setTimeout(() => URL.revokeObjectURL(link.href), 60000);
  $('export-note').textContent = WECHAT ? '微信里可能保存不了文件，请改用「复制」。' : '已保存到浏览器的下载位置。';
}

function resetImport() {
  $('copy-problems').textContent = '复制问题给 AI';
  $('import-summary').textContent = '';
  $('import-problems').hidden = $('import-actions').hidden = true;
}

let importProblems = [];

function inspectImport() {
  resetImport();
  let result;
  try { result = JSON.parse(checkImport($('import-text').value)); } catch { result = { error: '这段内容读不了，请让 AI 检查后重新输出' }; }
  if (result.error) {
    $('import-summary').textContent = result.error + '。';
    return;
  }
  const names = result.titles.map(title => `「${title}」`).join('、');
  $('import-summary').textContent = (names ? `${names}：新增 ${result.fresh} 题` : '没有新题库')
    + (result.replaced ? `，更新 ${result.replaced} 题` : '') + (result.backup ? `，恢复 ${result.answers} 题的答题记录` : '')
    + (result.problems.length ? `。另有 ${result.problems.length} 处问题，这些题会跳过：` : '。');
  importProblems = result.problems;
  $('import-problems').replaceChildren(...importProblems.slice(0, 30).map(problem => element('li', problem)));
  if (importProblems.length > 30) $('import-problems').append(element('li', `还有 ${importProblems.length - 30} 处，复制后可以看到全部`));
  $('import-problems').hidden = $('copy-problems').hidden = !importProblems.length;
  $('import-actions').hidden = false;
  $('import-actions').scrollIntoView({ block: 'nearest' });
}

function finishImport() {
  acceptImport();
  const saved = saveBanks();
  $('import-text').value = '';
  resetImport();
  document.querySelector('input[name=banks][value=choose]').checked = true;
  showBankTab();
  showInfo('banks');
  bankNote(saved ? '导入成功，已经选上了。' : NOT_SAVED);
}

/** Notepad on Chinese Windows may still save in GB 18030. */
async function readFile(file) {
  if (file.size > 6e7) throw new Error('文件太大，请分成几份导入。');
  const bytes = await file.arrayBuffer();
  try { return new TextDecoder('utf-8', { fatal: true }).decode(bytes); } catch { return new TextDecoder('gb18030').decode(bytes); }
}

function openMenu() {
  run = null;
  activeChallenge = null;
  $('hud').hidden = true;
  describeMode();
  enter('menu', state === 'menu' ? null : 'go');
  showPendingChallenge();
}

const CHALLENGE_PASTE_LIMIT = 16384;
let displayedChallenge = null;

function challengeNumber(value) {
  const number = Number(value);
  if (!Number.isSafeInteger(number) || number < 0) throw new Error('挑战链接里的数字无效');
  return number;
}

function inspectChallengeCode(code) {
  try {
    const info = JSON.parse(inspectChallenge(code));
    if (info.error) return info;
    if (!Object.prototype.hasOwnProperty.call(MODES, info.mode)
      || !Object.prototype.hasOwnProperty.call(DIFFICULTIES, info.difficulty)
      || typeof info.map !== 'string' || !info.map
      || typeof info.code !== 'string' || !/^[A-Za-z0-9_-]+$/.test(info.code)
      || info.code.length > 8192
      || typeof info.dailyDate !== 'string' || info.dailyDate && !/^\d{4}-\d{2}-\d{2}$/.test(info.dailyDate)) {
      throw new Error('挑战链接内容无效，请重新复制');
    }
    return { ...info, score: challengeNumber(info.score), distance: challengeNumber(info.distance),
      ticks: challengeNumber(info.ticks) };
  } catch (error) {
    return { error: error instanceof Error ? error.message : '挑战链接内容无效，请重新复制' };
  }
}

function renderChallenge(result, allowPaste) {
  displayedChallenge = result && !result.error ? result : null;
  $('challenge-info').textContent = displayedChallenge
    ? `${displayedChallenge.map} · ${MODES[displayedChallenge.mode]} · ${DIFFICULTIES[displayedChallenge.difficulty]} · 追赶 ${displayedChallenge.score.toLocaleString('en-US')} 分 · ${displayedChallenge.distance.toLocaleString('en-US')} 米`
      + (displayedChallenge.dailyDate ? ` · ${displayedChallenge.dailyDate}` : '')
    : '';
  $('challenge-history').textContent = displayedChallenge?.historyLabel || '';
  $('challenge-history').hidden = !displayedChallenge?.historyLabel;
  $('challenge-error').textContent = result?.error || '';
  $('challenge-note').textContent = displayedChallenge ? '接受后从 0 金币、0 胶囊开始，不进入新手教程。' : '';
  $('challenge-entry').hidden = !allowPaste;
  $('challenge-accept').disabled = !displayedChallenge;
  guardBack();
  enter('challenge', displayedChallenge ? 'challenge-accept' : 'challenge-input');
}

function showPendingChallenge() {
  if (!pendingChallenge || state !== 'menu' || $('options').hidden) return;
  const pending = pendingChallenge;
  pendingChallenge = null;
  renderChallenge(pending.result, pending.allowPaste);
}

function readChallengeHash() {
  const match = /^#c=([^&]*)/.exec(location.hash);
  if (!match) return;
  let result;
  try {
    history.replaceState(history.state, '', location.pathname + location.search);
    result = inspectChallengeCode(match[1]);
  } catch {
    result = { error: '挑战链接无法读取，请复制后粘贴重试' };
  }
  pendingChallenge = { result, allowPaste: !!result.error };
  if (['over', 'info', 'challenge'].includes(state)) return openMenu(); // which shows it
  pause(); // a run is never thrown away; the pause and result pages say that a link is waiting
  if (state === 'paused') $('paused-text').textContent = pausedText();
  if (state === 'revive') showReviveNote();
  showPendingChallenge();
}

function extractChallengeCode(text) {
  const input = text.trim();
  const match = /(?:^|[#&])c=([A-Za-z0-9_-]+)/.exec(input);
  return match ? match[1] : input;
}

function parsePastedChallenge() {
  const text = $('challenge-input').value;
  if (text.length > CHALLENGE_PASTE_LIMIT) {
    return renderChallenge({ error: '粘贴内容超过长度上限，请只粘贴挑战链接或编码' }, true);
  }
  renderChallenge(inspectChallengeCode(extractChallengeCode(text)), true);
}

function openChallengePaste() {
  $('challenge-input').value = '';
  renderChallenge(null, true);
  $('challenge-note').textContent = '正在尝试读取剪贴板；没有权限时可直接在上方手动粘贴。';
  pasteChallengeClipboard();
}

async function pasteChallengeClipboard() {
  const before = $('challenge-input').value, shown = displayedChallenge;
  const changed = () => state !== 'challenge' || $('challenge-input').value !== before || displayedChallenge !== shown;
  try {
    const text = await navigator.clipboard.readText();
    if (changed()) return;
    if (text.length > CHALLENGE_PASTE_LIMIT) {
      $('challenge-note').textContent = '剪贴板内容超过长度上限，请手动粘贴挑战链接或编码。';
      return;
    }
    $('challenge-input').value = text;
    $('challenge-error').textContent = '';
    $('challenge-note').textContent = text ? '已读取剪贴板，点击「解析挑战码」。' : '剪贴板为空，请手动粘贴。';
  } catch {
    if (changed()) return;
    $('challenge-note').textContent = '浏览器未授权读取剪贴板，请在上方手动粘贴。';
    $('challenge-input').focus({ preventScroll: true });
  }
}

function begin(startRun) {
  stopAscension();
  resetHudCues();
  startRun();
  fit();
  intervals = [];
  costs = [];
  resumePlay();
}

function newRun(practice) {
  wakeSound();
  activeChallenge = null;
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

function launchChallenge(link) {
  const info = inspectChallengeCode(link.code); // again: midnight may have passed since the page showed it
  if (info.error) throw new Error(info.error);
  const day = info.mode === 'DAILY' ? `${info.dailyDate}|${info.rulesVersion}` : null;
  const eligible = info.recordEligible === true;
  const bestScore = eligible ? best({ mode: info.mode, difficulty: info.difficulty, day }) : 0;
  run = { mode: info.mode, difficulty: info.difficulty, day, best: bestScore,
    challenge: true, challengeInfo: info, recordEligible: eligible };
  activeChallenge = info;
  stopAscension();
  resetHudCues();
  startChallenge(info.code, bestScore);
  guardBack();
  fit();
  intervals = [];
  costs = [];
  countDown();
}

function acceptChallenge() {
  if (!displayedChallenge || state !== 'challenge') return;
  try {
    wakeSound();
    launchChallenge(displayedChallenge);
  } catch {
    renderChallenge({ error: '挑战无法启动，请返回菜单后重新打开链接' }, true);
  }
}

function againRun() {
  if (!run?.challenge || !activeChallenge) return newRun(false);
  wakeSound();
  launchChallenge(activeChallenge);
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

const LINK_WAITING = '收到新的挑战链接，返回菜单后会打开。';

function pausedText() {
  return (isPractising() ? '教程进行中' : `${score()} 分 · ${distance()} 米`) + (pendingChallenge ? '　' + LINK_WAITING : '');
}

function pause() {
  if (state !== 'running' && state !== 'countdown') return;
  clearTimeout(countdown);
  dropPresses();
  $('paused-text').textContent = pausedText();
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

function showReviveNote() {
  $('revive-note').textContent = (quizRevives() ? `计入最高分的成绩：${rankedScore()} 分` : '首次答题复活后，新增得分不计入最高分。')
    + (pendingChallenge ? ' ' + LINK_WAITING : '');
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
  showReviveNote();
  enter('revive', canQuizRevive() ? 'revive-quiz' : canCapsuleRevive() ? 'revive-capsule' : 'revive-coins');
}

// ---- quiz revive: any number of questions, one right answer pays for one revive

let asking = false;

function showQuestion() {
  const { phase, subject, topic, stem, options, correct, chosen, explanation } = JSON.parse(question());
  const right = phase === 'RIGHT';
  asking = phase === 'ASKING';
  $('quiz-topic').textContent = topic ? subject + ' · ' + topic : subject;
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
  saveStudy();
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
  const eligible = run.recordEligible !== false;
  const newRecord = eligible && record;
  if (newRecord) {
    run.best = points;
    save(bestKey(run), { day: run.day, score: points });
    if (state !== 'dying') playSound('win');
  }
  $('again').textContent = run.challenge ? '再来一局' : TOUCH ? '再跑一次' : '再跑一次 (R)';
  $('normal').hidden = !run.challenge;
  $('record').textContent = newRecord ? `新纪录！${points} 分`
    : eligible ? '' : [run.challengeInfo.historyLabel, '本局不计入任何最高分'].filter(Boolean).join(' · ');
  $('over-score').textContent = '得分：' + score();
  $('over-detail').textContent = `金币 ${coins()}　|　胶囊 ${capsules()}${eligible ? `　|　最高分 ${run.best}` : ''}`;
  $('over-stats').textContent = `${MODES[run.mode]} · ${DIFFICULTIES[run.difficulty]}　${distance()} 米 · ${seconds()} 秒`;
  $('challenge-result').hidden = !run.challenge;
  $('challenge-result').textContent = run.challenge ? '正在算影子的最终成绩…' : '';
  const tasks = missionRows(window.missions());
  $('task-list').replaceChildren(...tasks);
  $('task-total').textContent = missionsDone() + ' / ' + tasks.length;
  $('tasks').hidden = !tasks.length;
  $('study').hidden = !quizAnswered();
  $('over-quiz').textContent = quizAnswered() ? studyRecord() : '';
  $('copy-note').textContent = '';
  let share;
  try { share = JSON.parse(makeChallengeLink()); } catch {
    share = { error: '本局记录无法分享，请重新开始后再试' };
  }
  $('copy-challenge').disabled = !!share.error;
  $('challenge-share-note').textContent = [share.error, pendingChallenge && LINK_WAITING].filter(Boolean).join(' ');
  $('copy-text').hidden = true;
  enter('over', 'again');
  if (run.challenge) settleShadow(run, points);
}

/** The player usually falls first: play the rest of the shadow's run in short slices, then compare. */
function settleShadow(settled, points) {
  if (run !== settled || state !== 'over') return;
  const until = performance.now() + 8;
  while (!finishShadow(30)) if (performance.now() > until) return void setTimeout(settleShadow, 0, settled, points);
  $('challenge-result').textContent = challengeResultText(points);
}

function challengeResultText(playerScore) {
  const opponent = shadowScore();
  const result = playerScore < opponent
    ? `你 ${playerScore.toLocaleString('en-US')} 分，影子 ${opponent.toLocaleString('en-US')} 分，还差 ${(opponent - playerScore).toLocaleString('en-US')} 分`
    : playerScore > opponent
      ? `你赢了影子 ${(playerScore - opponent).toLocaleString('en-US')} 分`
      : `你和影子打平，都是 ${playerScore.toLocaleString('en-US')} 分`;
  // Points after a quiz revive never count, so say why this is not the score shown above.
  return (quizRevives() ? '按答题复活前的分数比：' : '') + result + (shadowMatchesLink() ? '' : ' · 影子成绩与链接不符');
}

/** What the copy button puts on the clipboard; nothing is ever sent anywhere by the page. */
function resultText() {
  return `YCOM 跑酷 · ${MODES[run.mode]}${run.day ? ' ' + run.day.split('|')[0] : ''} · ${DIFFICULTIES[run.difficulty]}\n`
    + `${score()} 分 · ${distance()} 米${reviveUsed() ? ' · 用过复活' : ''}\n`
    + (quizAnswered() ? `答对 ${quizCorrect()} / ${quizAnswered()} 题 · 答题复活 ${quizRevives()} 次` + (quizRevives() ? ` · 答题复活前 ${rankedScore()} 分` : '') + '\n' : '')
    + `${device()} · ${framesPerSecond()} 帧/秒 · 画质 ${Math.round(quality.scale * 100)}% · 版本 ${VERSION}`;
}

async function copyResult() {
  const text = resultText();
  if (await copy(text)) $('copy-note').textContent = '已复制，去群里粘贴吧。';
  else {
    $('copy-text').value = text;
    $('copy-text').hidden = false;
    $('copy-text').select();
    $('copy-note').textContent = '请长按下面的文字复制（电脑按 Ctrl+C 或 ⌘C）。';
  }
}

async function copyChallenge() {
  let link;
  try { link = JSON.parse(makeChallengeLink()); } catch {
    $('challenge-share-note').textContent = '本局记录无法分享，请重新开始后再试';
    return;
  }
  if (link.error) {
    $('copy-challenge').disabled = true;
    $('challenge-share-note').textContent = link.error;
    return;
  }
  let score;
  try { score = challengeNumber(link.score); } catch {
    $('challenge-share-note').textContent = '本局记录里的分数无效，不能生成挑战链接';
    return;
  }
  const url = `${location.origin}${location.pathname}#c=${link.code}`;
  const text = `YCOM 跑酷：${link.map} · ${DIFFICULTIES[link.difficulty]} · ${score.toLocaleString('en-US')} 分，来追我的影子\n${url}`;
  $('copy-text').value = text;
  if (await copy(text)) $('challenge-share-note').textContent = '挑战链接已复制。';
  else {
    $('copy-text').value = text;
    $('copy-text').hidden = false;
    $('copy-text').focus();
    $('copy-text').select();
    $('challenge-share-note').textContent = '请长按下面的文字复制（电脑按 Ctrl+C 或 ⌘C）。';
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

const MISSION_HIGHLIGHT_MS = 2000;
let shownMissions = '';
let shownFlowTier = -1;
let flowBumpTimer = 0;
let shownCueKind = '', shownCueText = '';
let shownMissionDone = [];
const missionHighlightUntil = new Map();

function resetHudCues() {
  clearTimeout(flowBumpTimer);
  shownFlowTier = -1;
  shownCueKind = shownCueText = '';
  shownMissions = '';
  shownMissionDone = [];
  missionHighlightUntil.clear();
  $('hud-flow').classList.remove('flow-bump', 'flow-dim', 'flow-full');
  const cue = $('hud-cue');
  cue.hidden = true;
  cue.textContent = '';
  cue.removeAttribute('data-kind');
}

function formatFlow(value) {
  return value.toFixed(2).replace(/0$/, '') + '×';
}

function flowTier(value) {
  return value >= 2 ? 3 : value >= 1.5 ? 2 : value >= 1.25 ? 1 : 0;
}

/** Phones only: the numbers in the picture would be about 7 pixels high there. */
function showHud() {
  if ($('hud').hidden) return;
  setText('hud-score', score() + ' 分');
  setText('hud-distance', distance() + ' 米');
  setText('hud-coins', '金币 ' + coins());
  setText('hud-capsules', '胶囊 ' + capsules());
  showFlow();
  showCue();
  showMissions();
}

function showMissions() {
  const missions = window.missions();
  const lines = missions.split('\n').filter(Boolean);
  const now = performance.now();
  const done = lines.map(line => line.startsWith('1\t'));
  for (let i = 0; i < done.length; i++) {
    if (done[i] && shownMissionDone[i] === false && !isDead()) missionHighlightUntil.set(i, now + MISSION_HIGHLIGHT_MS);
  }
  shownMissionDone = done;
  if (isDead()) missionHighlightUntil.clear();
  for (const [i, until] of missionHighlightUntil) if (until <= now) missionHighlightUntil.delete(i);

  const container = $('hud-missions');
  if (missions !== shownMissions) {
    shownMissions = missions;
    if (container.children.length !== lines.length) container.replaceChildren(...missionRows(missions));
    for (let i = 0; i < lines.length; i++) {
      const [isDone, description, progress] = lines[i].split('\t');
      const row = container.children[i];
      row.className = isDone === '1' ? 'done' : '';
      row.firstChild.nodeValue = description;
      row.lastChild.textContent = isDone === '1' ? '完成' : progress;
    }
  }
  for (let i = 0; i < container.children.length; i++) {
    container.children[i].classList.toggle('just-done', (missionHighlightUntil.get(i) ?? 0) > now);
  }
}

function showFlow() {
  const value = flowMultiplier();
  const tier = flowTier(value);
  const flow = $('hud-flow');
  setText('hud-flow-value', formatFlow(value));
  flow.classList.toggle('flow-dim', tier === 0);
  flow.classList.toggle('flow-full', tier === 3);
  if (tier > shownFlowTier && shownFlowTier >= 0) {
    flow.classList.remove('flow-bump');
    void flow.offsetWidth;
    flow.classList.add('flow-bump');
    clearTimeout(flowBumpTimer);
    flowBumpTimer = setTimeout(() => flow.classList.remove('flow-bump'), 400);
  }
  shownFlowTier = tier;
}

function showCue() {
  const raw = cue();
  const box = $('hud-cue');
  if (!raw) {
    if (shownCueText || shownCueKind) {
      shownCueKind = shownCueText = '';
      box.hidden = true;
      box.textContent = '';
      box.removeAttribute('data-kind');
    }
    return;
  }
  const parts = raw.split('\t');
  const kind = parts[0], text = parts.slice(2).join('\t');
  if (kind === shownCueKind && text === shownCueText) return;
  shownCueKind = kind;
  shownCueText = text;
  box.textContent = text;
  box.dataset.kind = kind;
  box.hidden = false;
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
  if (state === 'info' && event.code === 'Escape') return closeInfo();
  if (state === 'challenge' && event.code === 'Escape') return openMenu();
  if (event.target.tagName === 'TEXTAREA' && !event.target.readOnly) return; // typing, not playing
  if (!event.repeat && performance.now() - entered > 300) {
    if (state === 'over' && event.code === 'KeyR') return againRun();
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
const SPACE_PRESSES_BUTTONS = ['menu', 'info', 'paused', 'challenge'];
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

// A swipe is sent as soon as the finger has moved far enough. A finger that stays down can go on to
// another direction: moving on in the same one belongs to the same swipe, and a new one has to be longer
// and clearly along one axis, so a curved swipe or the small rebound at its end does nothing.
// Swipes may start anywhere, including the empty bars beside the picture where thumbs rest, and
// fingers may overlap.
const FIRST_SWIPE = 24, NEXT_SWIPE = 36;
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
  if (event.pointerType === 'mouse' && !event.buttons) { // released where the page could not see it
    fingers.delete(event.pointerId);
    return;
  }
  if (state !== 'running') { // movement during a countdown must not count later
    from.x = event.clientX;
    from.y = event.clientY;
    return;
  }
  const dx = event.clientX - from.x, dy = event.clientY - from.y;
  const far = Math.max(Math.abs(dx), Math.abs(dy)), near = Math.min(Math.abs(dx), Math.abs(dy));
  const action = Math.abs(dx) > Math.abs(dy) ? (dx < 0 ? 'MOVE_LEFT' : 'MOVE_RIGHT') : (dy < 0 ? 'JUMP' : 'SLIDE');
  if (action !== from.action) {
    if (from.action ? far < NEXT_SWIPE || far < 2 * near : far < FIRST_SWIPE) return;
    press(action);
    from.action = action;
    if (from.tool) swipedTool = event.pointerId;
  }
  from.x = event.clientX;
  from.y = event.clientY;
});
for (const type of ['pointerup', 'pointercancel']) addEventListener(type, event => fingers.delete(event.pointerId));
// A long press must still offer to paste into a text field.
addEventListener('contextmenu', event => { if (TOUCH && event.target.tagName !== 'TEXTAREA') event.preventDefault(); });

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
addEventListener('popstate', () => {
  if (location.hash.startsWith('#c=')) return; // a link was opened, not Back: hashchange handles it
  if (state === 'quiz') closeQuiz();
  else if (state === 'info') closeInfo();
  else if (state === 'challenge') openMenu();
  else pause();
});
addEventListener('hashchange', readChallengeHash);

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
  // Act on contact: a click comes only when the finger lifts, and not at all while another one is down.
  button.onpointerdown = event => { if (event.button === 0 && state === 'running') press(button.dataset.action); };
  button.onclick = event => {
    if (!event.detail && state === 'running') press(button.dataset.action); // keyboard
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
$('again').onclick = againRun;
$('paste-challenge').onclick = openChallengePaste;
$('challenge-clipboard').onclick = pasteChallengeClipboard;
$('challenge-parse').onclick = parsePastedChallenge;
$('challenge-accept').onclick = acceptChallenge;
$('challenge-back').onclick = openMenu;
$('copy-challenge').onclick = copyChallenge;
$('normal').onclick = () => newRun(false);
$('back').onclick = openMenu;
$('copy').onclick = copyResult;
for (const input of document.querySelectorAll('#options input')) input.onchange = describeMode;
for (const input of document.querySelectorAll('#bank-tabs input')) input.onchange = showBankTab;
$('missed-first').onchange = event => {
  setMissedFirst(event.target.checked);
  bankNote(saveStudy() ? '' : NOT_SAVED);
};
$('more-mistakes').onclick = () => { mistakesShown += 50; showMistakes(); };
$('open-import').onclick = () => {
  resetImport();
  $('copy-prompt').textContent = '复制提示词';
  $('copy-prompt').disabled = !bankPrompt;
  showInfo('import');
};
$('open-backup').onclick = () => showExport('导出备份', '包含你导入的题库和全部答题记录。换手机或换浏览器时，在「导入题库」里粘贴或选择这个文件就能恢复。',
  backup(), 'YCOM 题库备份');
$('copy-prompt').onclick = async () => {
  if (await copy(bankPrompt)) $('copy-prompt').textContent = '已复制，去发给 AI 吧';
  else showExport('给 AI 的提示词', '复制下面的文字，和你的资料一起发给 AI。', bankPrompt, 'YCOM 出题提示词', 'txt');
};
$('choose-file').onclick = () => $('import-file').click();
$('import-file').onchange = async event => {
  const file = event.target.files[0];
  event.target.value = ''; // the same file can be chosen again after a correction
  if (!file) return;
  try {
    $('import-text').value = await readFile(file);
    inspectImport();
  } catch (error) {
    resetImport();
    $('import-summary').textContent = error.message.startsWith('文件') ? error.message : '文件打不开，请改用粘贴。';
  }
};
$('import-text').oninput = resetImport;
$('check-import').onclick = inspectImport;
$('accept-import').onclick = finishImport;
$('copy-problems').onclick = async () => {
  const text = '下面这些题不符合要求，请改好后按原来的格式输出，title 保持不变，只要改过的题：\n' + importProblems.join('\n');
  if (await copy(text)) $('copy-problems').textContent = '已复制';
  else showExport('要修改的题', '复制下面的文字发给 AI。', text, 'YCOM 要修改的题', 'txt');
};
$('copy-export').onclick = copyExport;
$('save-export').onclick = saveExport;
$('next-map').onclick = () => {
  const map = $('map');
  map.selectedIndex = map.selectedIndex % (map.options.length - 1) + 1;
};
for (const button of document.querySelectorAll('[data-page]')) button.onclick = () => showInfo(button.dataset.page);
$('close-info').onclick = closeInfo;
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

async function loadText(name) {
  for (let attempt = 1; ; attempt++) {
    try {
      const response = await fetch(`assets/${name}?v=${VERSION}`);
      if (!response.ok) throw new Error(name + ': ' + response.status);
      return await response.text();
    } catch (error) {
      if (attempt === 3) throw error;
      await new Promise(resolve => setTimeout(resolve, attempt * 1000));
    }
  }
}

async function loadQuestions() {
  const files = ['kaoyan-politics', 'kaoyan-408', 'kaoyan-math', 'kaoyan-english'].map(name => name + '.json');
  const loaded = await Promise.allSettled(['bank-prompt.txt', ...files].map(loadText));
  const [text, ...builtIn] = loaded.map(result => result.value ?? '');
  bankPrompt = text;
  // One missing bank is no reason not to run.
  builtIn.filter(Boolean).forEach(addBuiltInBank);
  banksMissing = loaded.some(result => result.reason);
  openSavedDesk();
}

function openSavedDesk() {
  openDesk();
  restore('quizBanks', restoreBanks);
  // Before 1225 only the ids of missed politics questions were kept.
  if (!restore('quizStudy', restoreStudy)) restoreMissed(load('missed', ''));
}

// Another tab has saved: take that over, or the next save here would undo it.
addEventListener('storage', event => {
  if (event.key !== 'ycom.quizBanks' && event.key !== 'ycom.quizStudy' || !event.newValue) return;
  openSavedDesk();
  if (state === 'info' && infoPage === 'banks') showBanks();
});

/** Hands a saved text back to the game. A damaged one is set aside, because the next save replaces it. */
function restore(key, accept) {
  const saved = load(key, null);
  if (!saved) return false;
  if (accept(JSON.stringify(saved))) return true;
  save(key + '.damaged', saved);
  return false;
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
  readChallengeHash();
  prepareMusic();
})().catch(error => {
  scriptFailed();
  console.error(error);
});
