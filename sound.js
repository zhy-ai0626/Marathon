// The death clip comes from the desktop game. The other sounds are synthesised here.
'use strict';
const sound = { context: null, output: null, limiter: null, muted: false, last: {} };

/**
 * Browsers only allow sound after a tap or key press, so this runs on every one of them. That also
 * brings sound back after a phone call or another app has stopped it.
 */
function wakeSound() {
  const Context = window.AudioContext || window.webkitAudioContext;
  if (!Context) return;
  if (!sound.context) {
    sound.context = new Context();
    connectSound(sound.context);
    prepareAscension();
    updateMusic();
  }
  if (sound.context.state !== 'running') sound.context.resume().catch(() => {});
}

function connectSound(context) {
  // Only catches peaks when several effects overlap. The default settings made everything far too quiet.
  const limiter = context.createDynamicsCompressor();
  limiter.threshold.value = -4;
  limiter.knee.value = 0;
  limiter.ratio.value = 20;
  limiter.attack.value = 0.001;
  limiter.release.value = 0.08;
  sound.limiter = limiter;
  sound.output = context.createGain();
  sound.output.gain.value = 0.8;
  sound.output.connect(limiter).connect(context.destination);
}

// Loading must never hold up the menu or a run. Retry at the crash if the network failed.
const ascension = { buffer: null, loading: false, source: null };
async function prepareAscension() {
  if (!sound.context || ascension.buffer || ascension.loading) return;
  ascension.loading = true;
  try {
    const response = await fetch(`assets/ascension.wav?v=${VERSION}`);
    if (!response.ok) throw new Error('HTTP ' + response.status);
    ascension.buffer = await sound.context.decodeAudioData(await response.arrayBuffer());
  } catch (error) {
    console.warn('升天音效加载失败', error);
  } finally {
    ascension.loading = false;
  }
}

function stopAscension() {
  ascension.source?.stop();
  ascension.source = null;
}

function playAscension() {
  if (!ascension.buffer) return;
  stopAscension();
  const source = sound.context.createBufferSource();
  source.buffer = ascension.buffer;
  const gain = sound.context.createGain();
  gain.gain.value = .18; // AudioManager.applyVolumes with the desktop defaults
  source.connect(gain).connect(sound.limiter);
  source.onended = () => {
    if (ascension.source === source) ascension.source = null;
  };
  ascension.source = source;
  source.start();
}

/** Quick attack, held for the first third, then a fade of 26 dB and a short tail to silence. */
function envelope(context, start, length, volume) {
  const gain = context.createGain();
  gain.gain.setValueAtTime(0, start);
  gain.gain.linearRampToValueAtTime(volume, start + 0.006);
  gain.gain.setValueAtTime(volume, start + length * 0.33);
  gain.gain.exponentialRampToValueAtTime(volume * 0.05, start + length);
  gain.gain.linearRampToValueAtTime(0, start + length + 0.02);
  gain.connect(sound.output);
  return gain;
}

/** A note gliding from one pitch to another. */
function tone(type, from, to, length, volume, delay = 0) {
  const context = sound.context, start = context.currentTime + delay, note = context.createOscillator();
  note.type = type;
  note.frequency.setValueAtTime(from, start);
  note.frequency.exponentialRampToValueAtTime(to, start + length);
  note.connect(envelope(context, start, length, volume));
  note.start(start);
  note.stop(start + length + 0.03);
}

/** Filtered hiss for whooshes and impacts. */
function hiss(from, to, length, volume) {
  const context = sound.context, start = context.currentTime;
  const buffer = context.createBuffer(1, Math.ceil(context.sampleRate * (length + 0.03)), context.sampleRate);
  const data = buffer.getChannelData(0);
  for (let i = 0; i < data.length; i++) data[i] = Math.random() * 2 - 1;
  const source = context.createBufferSource(), filter = context.createBiquadFilter();
  source.buffer = buffer;
  filter.type = 'bandpass';
  filter.frequency.setValueAtTime(from, start);
  filter.frequency.exponentialRampToValueAtTime(to, start + length);
  source.connect(filter).connect(envelope(context, start, length, volume));
  source.start(start);
}

// Volumes are set so that the loudest 50 ms of each effect leave the page at about -11 to -20 dB.
// Phone speakers play almost nothing below 300 Hz, so every effect also has higher parts.
const SOUNDS = {
  coin() { tone('triangle', 988, 988, 0.07, 0.4); tone('triangle', 1319, 1319, 0.2, 0.4, 0.06); },
  win() { [523, 659, 784, 1047].forEach((pitch, i) => tone('triangle', pitch, pitch, 0.2, 0.4, i * 0.09)); },
  invincible() { tone('sawtooth', 240, 960, 0.5, 0.16); tone('triangle', 480, 1920, 0.5, 0.3); },
  obstacle_break() { hiss(1800, 300, 0.28, 1.4); tone('square', 320, 110, 0.2, 0.16); },
  jump() { tone('triangle', 380, 860, 0.16, 0.38); },
  slide() { hiss(2400, 700, 0.24, 0.9); },
  slide_soft() { hiss(2400, 700, 0.2, 0.36); },
  air_slide() { hiss(1800, 320, 0.12, 0.75); tone('triangle', 520, 210, 0.11, 0.3); },
  lane() { tone('triangle', 740, 560, 0.09, 0.48); },
  lane_roof() { tone('triangle', 680, 440, 0.12, 0.44); tone('triangle', 900, 600, 0.06, 0.2, 0.03); },
  crash() { hiss(1500, 200, 0.5, 1.5); tone('sawtooth', 330, 80, 0.45, 0.28); },
  ascension: playAscension,
  count() { tone('triangle', 659, 659, 0.14, 0.4); },
  go() { tone('triangle', 1047, 1047, 0.35, 0.4); },
};

/** Called by the game's rules through AudioManager, and by app.js. */
function playSound(key) {
  if (sound.muted || !SOUNDS[key] || !sound.context || sound.context.state !== 'running') return;
  const now = sound.context.currentTime;
  if (now - (sound.last[key] ?? -1) < 0.05) return; // a row of coins must not stack up
  sound.last[key] = now;
  SOUNDS[key]();
}
