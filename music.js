// Original background music, written for this game as note lists and rendered once by the browser.
// 138 beats per minute, D minor, 32 bars (about 56 seconds), then it loops.
'use strict';
const BEAT = 60 / 138, STEP = BEAT / 4, BAR = BEAT * 4, BARS = 32;
const MUSIC_RATE = 32000; // samples per second; the notes do not need more, and it saves memory

// Chords as MIDI notes, bass note first.
const CHORDS = {
  Dm: [38, 62, 65, 69], Bb: [34, 62, 65, 70], C: [36, 60, 64, 67], F: [41, 60, 65, 69],
  Gm: [43, 62, 67, 70], Am: [33, 60, 64, 69], A: [33, 61, 64, 69],
};
const VERSE = ['Dm', 'Dm', 'Bb', 'C', 'Dm', 'F', 'Gm', 'A'];
const BRIDGE = ['Bb', 'C', 'Am', 'Dm', 'Bb', 'C', 'F', 'A'];

// One line per bar: "step note length", in sixteenths of a bar.
const VERSE_TUNE = [
  '0 A4 3, 3 D5 3, 6 F5 2, 8 E5 2, 10 D5 2, 12 A4 4',
  '2 C5 2, 4 D5 4, 10 F5 2, 12 G5 2, 14 A5 2',
  '0 F5 3, 3 D5 3, 6 Bb4 4, 10 C5 2, 12 D5 4',
  '0 E5 3, 3 G5 3, 6 E5 2, 8 C5 6',
  '0 A4 3, 3 D5 3, 6 F5 2, 8 E5 2, 10 D5 2, 12 A5 4',
  '0 A5 3, 3 G5 3, 6 F5 2, 8 C5 4, 12 F5 4',
  '0 G5 3, 3 Bb5 3, 6 A5 2, 8 G5 2, 10 F5 2, 12 D5 4',
  '0 E5 4, 4 C#5 4, 8 A4 2, 10 C#5 2, 12 E5 2, 14 G5 2',
];
const BRIDGE_TUNE = [
  '0 D5 6, 6 F5 2, 8 Bb5 6, 14 A5 2',
  '0 G5 6, 6 E5 2, 8 C5 6, 14 D5 2',
  '0 E5 6, 6 C5 2, 8 A5 6, 14 G5 2',
  '0 F5 4, 4 E5 4, 8 D5 8',
  '0 D5 3, 3 D5 3, 6 F5 2, 8 Bb5 3, 11 A5 3, 14 F5 2',
  '0 G5 3, 3 G5 3, 6 E5 2, 8 C6 3, 11 Bb5 3, 14 G5 2',
  '0 A5 6, 6 G5 2, 8 F5 4, 12 C5 4',
  '0 C#5 4, 4 E5 4, 8 G5 2, 10 F5 2, 12 E5 4',
];

function midi(name) {
  const [, letter, sharp, octave] = name.match(/^([A-G])([#b]?)(\d)$/);
  return 12 * (+octave + 1) + { C: 0, D: 2, E: 4, F: 5, G: 7, A: 9, B: 11 }[letter] + (sharp === '#' ? 1 : sharp === 'b' ? -1 : 0);
}
const pitch = note => 440 * 2 ** ((note - 69) / 12);

/**
 * Builds the whole piece bar by bar. Every bar rings on over the next one, and the last over the first,
 * so the loop has no gap.
 */
async function renderMusic() {
  const length = Math.round(BARS * BAR * MUSIC_RATE);
  const loop = new AudioBuffer({ numberOfChannels: 2, length, sampleRate: MUSIC_RATE });
  for (let bar = 0; bar < BARS; bar++) {
    const rendered = await renderBar(bar), from = Math.round(bar * BAR * MUSIC_RATE);
    for (const side of [0, 1]) {
      const source = rendered.getChannelData(side), target = loop.getChannelData(side);
      for (let i = 0, to = from; i < source.length; i++, to++) {
        if (to === length) to = 0;
        target[to] += source[i];
      }
    }
  }
  return loop;
}

/** One bar with the notes and echoes that ring on after it. */
function renderBar(bar) {
  const Offline = window.OfflineAudioContext || window.webkitOfflineAudioContext;
  const audio = new Offline(2, Math.ceil((BAR + 1.6) * MUSIC_RATE), MUSIC_RATE);

  const master = audio.createGain();
  master.connect(audio.destination);
  const channel = (volume, pan = 0, filter = 0) => {
    const gain = audio.createGain();
    gain.gain.value = volume;
    let last = gain;
    if (filter) {
      const low = audio.createBiquadFilter();
      low.type = 'lowpass';
      low.frequency.value = filter;
      last = last.connect(low);
    }
    if (pan && audio.createStereoPanner) {
      const side = audio.createStereoPanner();
      side.pan.value = pan;
      last = last.connect(side);
    }
    last.connect(master);
    return gain;
  };
  const drums = channel(0.42), hats = channel(0.3, 0.25), bass = channel(0.15, 0, 1100), chords = channel(0.085, -0.35, 3500),
    arp = channel(0.1, 0.4, 5000), lead = channel(0.24, 0, 6500), second = channel(0.09, -0.2, 4500);
  // Echo on the tune, three sixteenths later.
  const echo = audio.createDelay(1), repeat = audio.createGain(), echoOut = audio.createGain();
  echo.delayTime.value = STEP * 3;
  repeat.gain.value = 0.35;
  echoOut.gain.value = 0.3;
  lead.connect(echo);
  echo.connect(repeat).connect(echo);
  echo.connect(echoOut).connect(master);

  const noise = audio.createBuffer(1, MUSIC_RATE / 2, MUSIC_RATE), samples = noise.getChannelData(0);
  for (let i = 0, seed = 1; i < samples.length; i++) {
    seed = seed * 16807 % 2147483647;
    samples[i] = seed / 1073741824 - 1;
  }
  const shape = (out, start, hold, fade, volume) => {
    const gain = audio.createGain();
    gain.gain.setValueAtTime(0, start);
    gain.gain.linearRampToValueAtTime(volume, start + 0.005);
    gain.gain.setValueAtTime(volume, start + 0.005 + hold);
    gain.gain.exponentialRampToValueAtTime(volume * 0.01, start + 0.005 + hold + fade);
    gain.gain.linearRampToValueAtTime(0, start + 0.015 + hold + fade);
    gain.connect(out);
    return gain;
  };
  const play = (out, type, note, start, seconds, volume = 1, detune = 0) => {
    const voice = audio.createOscillator();
    voice.type = type;
    voice.frequency.value = pitch(note);
    voice.detune.value = detune;
    voice.connect(shape(out, start, seconds * 0.55, seconds * 0.45, volume));
    voice.start(start);
    voice.stop(start + seconds + 0.03);
  };
  const drop = (out, from, to, start, seconds, volume) => {
    const voice = audio.createOscillator();
    voice.frequency.setValueAtTime(from, start);
    voice.frequency.exponentialRampToValueAtTime(to, start + seconds * 0.5);
    voice.connect(shape(out, start, seconds * 0.2, seconds * 0.8, volume));
    voice.start(start);
    voice.stop(start + seconds + 0.03);
  };
  const burst = (out, type, frequency, start, seconds, volume) => {
    const source = audio.createBufferSource(), filter = audio.createBiquadFilter();
    source.buffer = noise;
    filter.type = type;
    filter.frequency.value = frequency;
    source.connect(filter).connect(shape(out, start, 0, seconds, volume));
    source.start(start);
    source.stop(start + seconds + 0.03);
  };

  const part = bar >> 3, inPart = bar % 8, at = step => step * STEP;
  const calm = part === 2, full = part === 3, chord = CHORDS[(calm ? BRIDGE : VERSE)[inPart]];

  // Drums: steady running beat, thinner in the bridge, with a fill at the end of every part.
  for (const step of calm ? [0, 10] : [0, 4, 8, 12]) {
    drop(drums, 160, 48, at(step), 0.22, 0.75);
    burst(drums, 'bandpass', 2500, at(step), 0.02, 0.35);
  }
  for (const step of calm ? [8] : [4, 12]) {
    burst(drums, 'bandpass', 1900, at(step), 0.16, 0.75);
    drop(drums, 260, 170, at(step), 0.1, 0.25);
  }
  if (inPart === 7) for (const step of [13, 14, 15]) burst(drums, 'bandpass', 1500 + step * 60, at(step), 0.09, 0.45);
  for (let step = 0; step < 16; step += calm ? 4 : 2) burst(hats, 'highpass', 7500, at(step), step % 4 === 2 ? 0.09 : 0.035, step % 4 === 2 ? 1 : 0.6);

  // Bass: bouncing octaves.
  for (const [step, up, size] of calm ? [[0, 0, 6], [8, 0, 3], [12, 12, 3]] : [[0, 0, 2], [3, 0, 1], [4, 12, 1], [6, 0, 2], [8, 0, 1], [10, 12, 1], [11, 0, 1], [14, 12, 2]]) {
    play(bass, 'sawtooth', chord[0] + up, at(step), STEP * size * 0.9);
    play(bass, 'square', chord[0] + up + 12, at(step), STEP * size * 0.9, 0.35);
  }

  // Chords on the off-beats, held in the bridge.
  for (const step of calm ? [0] : [2, 6, 10, 14]) for (const note of chord.slice(1)) {
    play(chords, 'sawtooth', note, at(step), calm ? BAR * 0.95 : STEP * 1.4, 0.8, 6);
    play(chords, 'sawtooth', note, at(step), calm ? BAR * 0.95 : STEP * 1.4, 0.8, -6);
  }

  // Broken chords carry the first part and stay in the background later.
  const pattern = [1, 2, 3, 2, 1, 3, 2, 3];
  for (let i = 0; i < 16; i++) if (part === 0 || i % 2 === 0) play(arp, 'square', chord[pattern[i % 8]] + 12, at(i), STEP * 0.8, part === 0 ? 1 : 0.6);

  // Tune, with a second voice below it in the last part.
  if (part > 0) for (const text of (calm ? BRIDGE_TUNE : VERSE_TUNE)[inPart].split(', ')) {
    const [step, name, size] = text.split(' '), note = midi(name), seconds = STEP * size * 0.92;
    play(lead, 'triangle', note, at(+step), seconds, 1.1);
    play(lead, 'square', note, at(+step), seconds, 0.4, 5);
    if (full) {
      const below = Math.max(...chord.slice(1).flatMap(n => [n, n + 12]).filter(n => n < note - 2));
      play(second, 'square', below, at(+step), seconds, 0.8);
    }
  }
  return audio.startRendering();
}

// ---- playing it

const music = { on: true, level: 0, buffer: null, rendering: false, source: null, gain: null, startedAt: 0, position: 0 };
const MUSIC_VOLUME = 0.42; // about -23 dB, below every sound effect

/** Called in the menu already, so that the work is done before a run starts. */
function prepareMusic() {
  if (music.rendering || !music.on) return;
  music.rendering = true;
  renderMusic().then(buffer => { music.buffer = buffer; updateMusic(); }).catch(error => console.warn('No music:', error));
}

/** 0 stops the music where it is, 1 is normal, anything between is quieter. */
function setMusicLevel(level) {
  music.level = level;
  updateMusic();
}

function updateMusic() {
  const context = sound.context, wanted = music.on && !sound.muted ? music.level : 0;
  if (!context) return;
  if (!music.gain) {
    music.gain = context.createGain();
    music.gain.gain.value = 0;
    music.gain.connect(sound.limiter);
  }
  if (wanted && !music.buffer) {
    prepareMusic();
    return;
  }
  if (wanted && !music.source) {
    music.source = context.createBufferSource();
    music.source.buffer = music.buffer;
    music.source.loop = true;
    music.source.connect(music.gain);
    music.source.start(0, music.position);
    music.startedAt = context.currentTime - music.position;
  } else if (!wanted && music.source) {
    music.position = (context.currentTime - music.startedAt) % music.buffer.duration;
    music.source.stop(context.currentTime + 0.3);
    music.source = null;
  }
  music.gain.gain.cancelScheduledValues(context.currentTime);
  music.gain.gain.setTargetAtTime(wanted * MUSIC_VOLUME, context.currentTime, wanted ? 0.12 : 0.05);
}
