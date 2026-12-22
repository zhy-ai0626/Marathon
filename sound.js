// Every sound is synthesised here, so there are no audio files and no rights to clear.
'use strict';
const sound = { context: null, output: null, muted: false, last: {} };

/** Browsers only allow sound after a tap or key press, so this runs on every one of them. */
function wakeSound() {
  const Context = window.AudioContext || window.webkitAudioContext;
  if (!Context) return;
  if (!sound.context) {
    sound.context = new Context();
    connectSound(sound.context);
  }
  if (sound.context.state !== 'running') sound.context.resume().catch(() => {});
}

function connectSound(context) {
  const limiter = context.createDynamicsCompressor();
  sound.output = context.createGain();
  sound.output.gain.value = 0.55;
  sound.output.connect(limiter).connect(context.destination);
}

function envelope(context, start, length, volume) {
  const gain = context.createGain();
  gain.gain.setValueAtTime(0.0001, start);
  gain.gain.exponentialRampToValueAtTime(volume, start + 0.008);
  gain.gain.exponentialRampToValueAtTime(0.0001, start + length);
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
  note.stop(start + length + 0.02);
}

/** Filtered hiss for whooshes and impacts. */
function hiss(from, to, length, volume) {
  const context = sound.context, start = context.currentTime;
  const buffer = context.createBuffer(1, Math.ceil(context.sampleRate * length), context.sampleRate);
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

const SOUNDS = {
  coin() { tone('triangle', 988, 988, 0.07, 0.35); tone('triangle', 1319, 1319, 0.16, 0.35, 0.05); },
  win() { [523, 659, 784, 1047].forEach((pitch, i) => tone('triangle', pitch, pitch, 0.18, 0.4, i * 0.06)); },
  invincible() { tone('sawtooth', 180, 880, 0.45, 0.18); tone('triangle', 360, 1760, 0.45, 0.25); },
  obstacle_break() { hiss(900, 160, 0.25, 0.9); tone('square', 170, 60, 0.18, 0.2); },
  jump() { tone('sine', 300, 640, 0.15, 0.4); },
  slide() { hiss(1600, 420, 0.22, 0.45); },
  lane() { tone('sine', 520, 430, 0.06, 0.22); },
  crash() { hiss(700, 90, 0.45, 1); tone('sawtooth', 170, 45, 0.4, 0.35); },
  count() { tone('sine', 523, 523, 0.12, 0.35); },
  go() { tone('sine', 1047, 1047, 0.3, 0.35); },
};

/** Called by the game's rules through AudioManager, and by app.js. */
function playSound(key) {
  if (sound.muted || !SOUNDS[key] || !sound.context || sound.context.state !== 'running') return;
  const now = sound.context.currentTime;
  if (now - (sound.last[key] ?? -1) < 0.05) return; // a row of coins must not stack up
  sound.last[key] = now;
  SOUNDS[key]();
}
