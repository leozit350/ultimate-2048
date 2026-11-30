import { createStore, randomSeedText, parseSeedText } from './store.js';

const E = globalThis['web-bridge'].game2048web;
const store = createStore();

const MODES = [
  { id: 0, name: 'Classic 2048' },
  { id: 1, name: 'Threes' },
  { id: 2, name: 'Fibonacci Add' },
  { id: 3, name: 'Negative' },
  { id: 5, name: 'Negative Positive' },
  { id: 6, name: 'Elements' },
  { id: 10, name: 'Clash' },
  { id: 7, name: 'Party' },
  { id: 8, name: 'Light' },
  { id: 9, name: 'Prism' },
];
const ELEMENTS = 6;
const PARTY = 7;
const LIGHT = 8;
const PRISM = 9;
const CLASH = 10;
// The main modes get their own buttons; the rest are under More, each with a one-line description.
const MAIN_MODES = new Set([0, 1, 2, 3]);
const MORE_TAGLINES = {
  5: 'Signed tiles. Exact opposites cancel out.',
  [ELEMENTS]: 'Fire, Water, Grass: convert the tiles you beat.',
  [CLASH]: 'Fire, Water, Grass: merge only the winning way round.',
  [PARTY]: 'Classic with Wild, Bomb, Wall and more.',
  [LIGHT]: 'Mix red, green and blue into white.',
  [PRISM]: 'Light where every colour levels up.',
};
// Short rules shown under the mode buttons for modes that need them.
const MODE_NOTES = {
  [ELEMENTS]: 'Fire beats Grass, Grass beats Water, Water beats Fire. Equal tiles of one element merge. ' +
    'Slide a tile into a tile it beats, of equal or lower value, to turn it into your element.',
  [PARTY]: 'Special tiles join the party. Wild doubles any tile up to 256. Bomb clears walls and tiles of 64 or less beside it. Wall blocks the way and crumbles after 10 moves. 2→4 turns a 2 into a 4. Split breaks a tile into two halves.',
  [CLASH]: 'Fire beats Grass, Grass beats Water, Water beats Fire. Equal tiles of one element merge. ' +
    "Equal tiles of different elements merge only when the winner slides into the loser, and the result takes the winner's element.",
  [LIGHT]: 'Red, green and blue tiles. Two different ones make yellow, cyan or magenta, and two different of those make white. Only white levels up: two equal whites make the next level. Reach white 8.',
  [PRISM]: 'Light where every colour levels up: two equal tiles of any colour make the next level, and colours mix only at the same level. Reach white 5.',
};
const BLACKJACK = 4;  // removed mode: old runs are hidden, an old setup falls back to Classic
const MODE_NAME = Object.fromEntries(MODES.map(m => [m.id, m.name]));
// Engine special types offered in setup (bit index = engine type id).
const SPECIALS = [
  [1, '÷2'], [2, '+N'], [3, '−N'], [4, 'Wildcard'], [5, 'Joker'],
  [6, 'Bomb'], [7, 'Blocker'], [8, 'Multiplier'], [9, 'Converter'], [11, 'Splitter'],
];
// Engine direction codes: 0 up, 1 right, 2 down, 3 left.
const DIRS = { ArrowUp: 0, ArrowRight: 1, ArrowDown: 2, ArrowLeft: 3 };
// Stored target for a new run. The engine resolves the real win target from the mode.
const DEFAULT_STORED_TARGET = 2048;
const UNDO_CHOICES = [
  { v: 0, label: 'Unlimited' },
  { v: -1, label: 'No undo' },
  { v: 1, label: '1 move' },
  { v: 5, label: '5 moves' },
];

// Board drawing constants. The animation is the engine's BoardAnimator; the tiles are drawn in
// ClearSans Bold, as on Android.
const FONT = '"ClearSans", sans-serif';
// ClearSans Bold vertical metrics (hhea and OS/2 win: ascender 2206, descender -563, 2048 units per
// em), the values Android's Paint.getFontMetrics() reports for the font.
const FONT_ASCENT = -2206 / 2048;
const FONT_DESCENT = 563 / 2048;

const $ = (id) => document.getElementById(id);
const el = (tag, cls, text) => {
  const n = document.createElement(tag);
  if (cls) n.className = cls;
  if (text !== undefined) n.textContent = text;
  return n;
};
// Icons are SVG files in icons/, drawn as a CSS mask in the text colour.
function setIcon(node, name) {
  node.style.setProperty('--ico', `url("icons/${name}.svg")`);
}
function iconEl(name) {
  const s = el('span', 'ico');
  s.setAttribute('aria-hidden', 'true');
  setIcon(s, name);
  return s;
}

// Seed options. Both seeded options key each spawn to the seed and the board the move left, so the
// same moves replay the same tiles and a different move rolls new ones. Random rerolls every spawn.
const RNG_BOARD = 1;
const RNG_FRESH = 2;
const SEED_OPTIONS = {
  'set': { rng: RNG_BOARD, note: 'Your seed. The same moves always give the same tiles, also after an undo. A different move gives different tiles.' },
  'random-seed': { rng: RNG_BOARD, note: 'A new seed for each run, then the same as Set seed: undo and repeat a move to get the same tiles.' },
  'random': { rng: RNG_FRESH, note: 'No seed. Every tile is rolled fresh, so an undo rerolls the next tile.' },
};

const saved = store.loadSettings();
const setup = {
  mode: MODES.some(m => m.id === saved.mode) ? saved.mode : 0,
  cols: saved.cols ?? 4,
  rows: saved.rows ?? 4,
  undo: saved.undo ?? 0,
  seedOption: SEED_OPTIONS[saved.seedOption] ? saved.seedOption : (saved.seedCustom ? 'set' : 'random-seed'),
  seedText: saved.seedText ?? '',
  generation: saved.generation ?? 'scheduled',
  specials: new Set(saved.specials ?? []),
  movable: !!saved.movable,
  nonstandard: !!saved.nonstandard,
  spawnRule: saved.spawnRule ?? 'default',
  spawnsPerMove: saved.spawnsPerMove ?? 2,
  spawnSpecial: !!saved.spawnSpecial,
};

let current = null;   // { meta, game } where game is a bridge WebGame
let dirty = false;    // the run changed since it was last written (g.onPause writes it)

// ---------- helpers ----------

function modifiersFor(mode) {
  const hasSpecial = setup.specials.size > 0;
  let mask = 0;
  for (const bit of setup.specials) mask |= 1 << bit;
  return E.buildModifiers(
    mask,
    setup.movable && hasSpecial,
    setup.nonstandard && hasSpecial,
    setup.spawnSpecial && hasSpecial && setup.spawnRule !== 'none',
    setup.spawnRule === 'multiple',
    setup.spawnsPerMove,
    setup.spawnRule === 'none',
  );
}

function bestKey(meta) { return `${meta.game}-${meta.cols}x${meta.rows}`; }

function sizeLabel(meta) { return `${meta.cols}×${meta.rows}`; }

function undoLabel(undo) {
  return UNDO_CHOICES.find(u => u.v === undo)?.label ?? String(undo);
}

function liveRuns() {
  return store.loadRuns().filter(r => !r.lost && r.game !== BLACKJACK).sort((a, b) => b.updated - a.updated);
}

function matchingRun() {
  return liveRuns().find(r => r.game === setup.mode && r.cols === setup.cols && r.rows === setup.rows) ?? null;
}

function toast(msg) {
  const t = $('toast');
  t.textContent = msg;
  t.hidden = false;
  clearTimeout(toast.timer);
  toast.timer = setTimeout(() => { t.hidden = true; }, 2600);
}

function showView(name) {
  for (const v of ['setup', 'game', 'load']) $('view-' + v).hidden = v !== name;
}

// ---------- persistence ----------

// Writes the run synchronously: its save (metadata, board and journal) under one key first, then the
// run list. A page frozen right after this cannot leave the two out of step.
function persist() {
  const { meta, game } = current;
  const snap = game.snapshot();
  const save = game.save();
  meta.score = snap.score;
  meta.moves = snap.history.cursor;
  meta.state = snap.state;
  meta.updated = Date.now();
  // A lost run leaves the saved library; a restart clears the mark.
  meta.lost = snap.isGameOver;
  if (meta.lost) meta.starred = false;
  let ok = store.putRunData(meta.id, { metadata: save.metadata, board: Array.from(save.board), journal: save.journal });
  const runs = store.loadRuns().filter(r => r.id !== meta.id);
  runs.push(meta);
  ok = store.saveRuns(runs) && ok;
  const key = bestKey(meta);
  if (snap.highScore > store.best(key)) ok = store.setBest(key, snap.highScore) && ok;
  if (!ok) {
    // Storage full: drop lost and the oldest unstarred runs, then write again.
    pruneRuns(meta.id);
    ok = store.putRunData(meta.id, { metadata: save.metadata, board: Array.from(save.board), journal: save.journal })
      && store.saveRuns(store.loadRuns().filter(r => r.id !== meta.id).concat([meta]));
    if (!ok) toast('Browser storage is full. This run is kept only until the page is closed.');
  }
}

/** Deletes lost runs and the oldest unstarred runs (keeping [keepId]) to free storage. */
function pruneRuns(keepId) {
  const runs = store.loadRuns();
  const drop = runs.filter(r => r.id !== keepId && (r.lost || !r.starred)).sort((a, b) => a.updated - b.updated);
  const n = Math.max(1, Math.ceil(drop.length / 2));
  const gone = new Set(drop.filter(r => r.lost).concat(drop.filter(r => !r.lost).slice(0, n)).map(r => r.id));
  for (const id of gone) store.deleteRun(id);
  store.saveRuns(runs.filter(r => !gone.has(r.id)));
}

function newRunId() {
  return 'r' + Date.now().toString(36) + Math.random().toString(36).slice(2, 8);
}

function metaFrom(extra) {
  return Object.assign({
    id: newRunId(), game: setup.mode, cols: setup.cols, rows: setup.rows,
    undo: setup.undo, seed: null, seeded: false, spawnMode: setup.generation === 'random' ? 0 : 1,
    mods: '', starred: false, lost: false, score: 0, moves: 0, state: 0,
    created: Date.now(), updated: Date.now(),
  }, extra);
}

function currentSettingsMeta() {
  return {
    seedText: setup.seedText, mode: setup.mode, cols: setup.cols, rows: setup.rows, undo: setup.undo,
    seedOption: setup.seedOption, generation: setup.generation, specials: [...setup.specials],
    movable: setup.movable, nonstandard: setup.nonstandard, spawnRule: setup.spawnRule,
    spawnsPerMove: setup.spawnsPerMove, spawnSpecial: setup.spawnSpecial,
  };
}

// ---------- run lifecycle ----------

function startNew() {
  let seedText;
  const seeded = setup.seedOption === 'set';
  const rngMode = SEED_OPTIONS[setup.seedOption].rng;
  if (seeded) {
    if (setup.seedText.trim() === '') { toast('Type a seed, or pick Random seed.'); return; }
    seedText = parseSeedText(setup.seedText);
    if (seedText === null) { toast('Seed must be a whole number from -9223372036854775808 to 9223372036854775807.'); return; }
  } else {
    seedText = randomSeedText();
  }
  const mods = modifiersFor(setup.mode);
  const meta = metaFrom({ seed: seedText, seeded, rngMode, mods, spawnMode: setup.generation === 'random' ? 0 : 1 });
  const game = new E.WebGame();
  try {
    game.newGame(setup.mode, setup.cols, setup.rows, setup.undo, seedText,
      setup.generation === 'random' ? 0 : 1, mods, DEFAULT_STORED_TARGET, store.best(bestKey(meta)),
      seeded, rngMode);
  } catch (err) {
    toast(String(err.message ?? err));
    return;
  }
  current = { meta, game };
  persist();
  dirty = false;
  saveSettings();
  openGame();
}

function resume(meta) {
  const data = store.getRunData(meta.id);
  if (!data) { toast('Saved game is missing or unreadable.'); return; }
  const game = new E.WebGame();
  try {
    game.load(data, meta.undo);
    current = { meta, game };
    dirty = false;
    openGame();
  } catch (err) {
    toast('Could not restore this run: ' + (err.message ?? err));
  }
}

function leaveToSetup() {
  flush();
  closeGameView();
  // A lost run is dropped when returning to setup, so it cannot be continued.
  if (current && current.meta.lost) {
    const runs = store.loadRuns().filter(r => r.id !== current.meta.id);
    store.saveRuns(runs);
    store.deleteRun(current.meta.id);
  }
  current = null;
  renderSetup();
  showView('setup');
}

// ---------- setup screen ----------

function saveSettings() { store.saveSettings(currentSettingsMeta()); }

function renderSetup() {
  for (const b of document.querySelectorAll('#modes button[data-mode], #more-mode-list button')) {
    b.setAttribute('aria-pressed', String(Number(b.dataset.mode) === setup.mode));
  }
  const more = MAIN_MODES.has(setup.mode) ? null : MODE_NAME[setup.mode];
  $('more-mode').textContent = more ? `More: ${more}` : 'More…';
  $('more-mode').setAttribute('aria-pressed', String(!!more));
  for (const id of ['cols', 'rows']) {
    for (const b of $(id).children) b.setAttribute('aria-pressed', String(Number(b.dataset.n) === setup[id]));
  }
  for (const r of document.querySelectorAll('input[name=undo]')) r.checked = Number(r.value) === setup.undo;
  for (const r of document.querySelectorAll('input[name=seed-option]')) r.checked = r.value === setup.seedOption;
  $('seed-text').value = setup.seedText;
  $('seed-text').hidden = setup.seedOption !== 'set';
  $('seed-note').textContent = SEED_OPTIONS[setup.seedOption].note;
  $('generation-field').hidden = setup.mode !== 0;
  $('mode-note').textContent = MODE_NOTES[setup.mode] ?? '';
  $('mode-note').hidden = !MODE_NOTES[setup.mode];
  // Special cells and spawn rules do not apply to Elements, Clash, Light or Prism, and Party has its own
  // (the engine ignores the setup's choices in all five).
  $('special-section').hidden = [ELEMENTS, CLASH, PARTY, LIGHT, PRISM].includes(setup.mode);
  for (const r of document.querySelectorAll('input[name=generation]')) r.checked = r.value === setup.generation;
  for (const [bit, cb] of Object.entries(specialBoxes)) cb.checked = setup.specials.has(Number(bit));
  $('movable').checked = setup.movable;
  $('nonstandard').checked = setup.nonstandard;
  $('spawn-rule').value = setup.spawnRule;
  $('spawns-per-move').value = String(setup.spawnsPerMove);
  $('spawns-per-move-field').hidden = setup.spawnRule !== 'multiple';
  $('spawn-special').checked = setup.spawnSpecial;
  $('spawn-special').disabled = setup.spawnRule === 'none';

  const match = matchingRun();
  $('continue').hidden = !match;
  $('continue').onclick = () => match && resume(match);
  $('load').hidden = liveRuns().length === 0;
  $('best-score').textContent = String(store.best(bestKey({ game: setup.mode, cols: setup.cols, rows: setup.rows })));
  $('size-label').textContent = `${setup.cols} × ${setup.rows}`;
}

const specialBoxes = {};

function buildSetup() {
  const modes = $('modes');
  const moreList = $('more-mode-list');
  const dialog = $('more-modes');
  for (const m of MODES) {
    if (MAIN_MODES.has(m.id)) {
      const b = el('button', 'mode', m.name);
      b.type = 'button';
      b.dataset.mode = String(m.id);
      b.onclick = () => { setup.mode = m.id; saveSettings(); renderSetup(); };
      modes.appendChild(b);
    } else {
      const b = el('button', 'mode');
      b.type = 'button';
      b.dataset.mode = String(m.id);
      b.append(el('strong', '', m.name), el('span', '', MORE_TAGLINES[m.id] ?? ''));
      b.onclick = () => { setup.mode = m.id; saveSettings(); renderSetup(); dialog.close(); };
      moreList.appendChild(b);
    }
  }
  const moreButton = el('button', 'mode', 'More…');
  moreButton.type = 'button';
  moreButton.id = 'more-mode';
  moreButton.setAttribute('aria-haspopup', 'dialog');
  moreButton.onclick = () => dialog.showModal();
  modes.appendChild(moreButton);
  $('more-modes-close').onclick = () => dialog.close();
  // A click on the backdrop (outside the menu box) closes it too.
  dialog.addEventListener('click', (e) => { if (e.target === dialog) dialog.close(); });
  for (const id of ['cols', 'rows']) {
    for (let n = 2; n <= 8; n++) {
      const b = el('button', '', String(n));
      b.type = 'button';
      b.dataset.n = String(n);
      b.onclick = () => { setup[id] = n; saveSettings(); renderSetup(); };
      $(id).appendChild(b);
    }
  }
  const undoBox = $('undo-choices');
  for (const u of UNDO_CHOICES) {
    const label = el('label');
    const input = el('input');
    input.type = 'radio'; input.name = 'undo'; input.value = String(u.v);
    input.onchange = () => { setup.undo = u.v; saveSettings(); renderSetup(); };
    label.append(input, el('span', '', u.label));
    undoBox.appendChild(label);
  }
  for (const r of document.querySelectorAll('input[name=seed-option]')) {
    r.onchange = () => { setup.seedOption = r.value; saveSettings(); renderSetup(); };
  }
  $('seed-text').oninput = (e) => { setup.seedText = e.target.value; saveSettings(); };
  for (const r of document.querySelectorAll('input[name=generation]')) {
    r.onchange = () => { setup.generation = r.value; saveSettings(); };
  }

  const specialList = $('special-list');
  for (const [bit, name] of SPECIALS) {
    const label = el('label', 'check');
    const cb = el('input');
    cb.type = 'checkbox';
    cb.onchange = () => {
      if (cb.checked) setup.specials.add(bit); else setup.specials.delete(bit);
      saveSettings(); renderSetup();
    };
    specialBoxes[bit] = cb;
    label.append(cb, ' ' + name);
    specialList.appendChild(label);
  }
  $('movable').onchange = (e) => { setup.movable = e.target.checked; saveSettings(); };
  $('nonstandard').onchange = (e) => { setup.nonstandard = e.target.checked; saveSettings(); };
  $('spawn-special').onchange = (e) => { setup.spawnSpecial = e.target.checked; saveSettings(); renderSetup(); };
  $('spawn-rule').onchange = (e) => {
    setup.spawnRule = e.target.value;
    if (setup.spawnRule === 'none') setup.spawnSpecial = false;
    saveSettings(); renderSetup();
  };
  $('spawns-per-move').onchange = (e) => { setup.spawnsPerMove = Number(e.target.value); saveSettings(); };
  for (let n = 2; n <= 8; n++) $('spawns-per-move').appendChild(el('option', '', String(n)));
  $('spawns-per-move').value = String(setup.spawnsPerMove);

  $('start-new').onclick = startNew;
  $('load').onclick = openLoad;
  renderSetup();
}

// ---------- load / saved games ----------

function seedLabel(meta) {
  if (meta.rngMode === RNG_FRESH) return 'Random';
  return `${meta.seeded ? 'Seed' : 'Random seed'} ${meta.seed}`;
}

function openLoad() {
  const list = $('load-list');
  list.replaceChildren();
  const runs = liveRuns();
  if (runs.length === 0) list.appendChild(el('p', 'muted', 'No saved runs.'));
  for (const meta of runs) {
    const row = el('div', 'run');
    const info = el('button', 'run-info');
    info.type = 'button';
    info.append(
      el('strong', '', `${meta.starred ? 'Saved' : 'Recent'} · ${MODE_NAME[meta.game]} ${sizeLabel(meta)}`),
      el('span', 'muted', `Score ${meta.score} · ${meta.moves} moves · ${seedLabel(meta)} · ${new Date(meta.updated).toLocaleString()}`),
    );
    info.onclick = () => resume(meta);
    const del = el('button', 'ghost');
    del.type = 'button';
    del.append(iconEl('icon-trash'), ' Delete');
    del.onclick = () => {
      if (!confirm('Delete this run?')) return;
      store.saveRuns(store.loadRuns().filter(r => r.id !== meta.id));
      store.deleteRun(meta.id);
      openLoad();
    };
    row.append(info, del);
    list.appendChild(row);
  }
  showView('load');
}

// ---------- game screen: the shared GameScreenSession drawn on a full-window canvas ----------

// Screen fonts: ClearSans Bold (tiles and titles), Roboto (score panels) and
// FontAwesome (buttons; letters fall back to Roboto, as Android's font fallback does).
const FONT_FAMILY = ['700 {}px "ClearSans"', '400 {}px "Roboto2048"', '400 {}px "FontAwesome2048", "Roboto2048"'];
const fontFor = (font, size) => FONT_FAMILY[font].replace('{}', String(size));
const BACKGROUND = 0xFFFAF8EF | 0;

const css = (argb) => {
  const a = (argb >>> 24) & 255;
  const rgb = `${(argb >>> 16) & 255},${(argb >>> 8) & 255},${argb & 255}`;
  return a === 255 ? `rgb(${rgb})` : `rgba(${rgb},${a / 255})`;
};

// Text measurement as Android's Paint reports it: integer glyph advances (hinted text, no subpixel
// positioning) and integer ink bounds. The browser's advances are unhinted, so widths can differ from
// an Android phone by a pixel or two.
const measureCtx = document.createElement('canvas').getContext('2d');
const measureCache = new Map();
const measurer = {
  measure(font, size, text) {
    const key = `${font}|${size}|${text}`;
    let w = measureCache.get(key);
    if (w === undefined) {
      measureCtx.font = fontFor(font, size);
      w = 0;
      for (const ch of text) w += Math.round(measureCtx.measureText(ch).width);
      measureCache.set(key, w);
    }
    return w;
  },
  ink(font, size, text) {
    const key = `i${font}|${size}|${text}`;
    let r = measureCache.get(key);
    if (r === undefined) {
      measureCtx.font = fontFor(font, size);
      const m = measureCtx.measureText(text);
      r = [Math.floor(-m.actualBoundingBoxAscent), Math.ceil(m.actualBoundingBoxDescent)];
      measureCache.set(key, r);
    }
    return r;
  },
};

function roundRectPath(ctx, l, t, w, h, r) {
  ctx.beginPath();
  if (r <= 0) { ctx.rect(l, t, w, h); return; }
  ctx.moveTo(l + r, t);
  ctx.arcTo(l + w, t, l + w, t + h, r);
  ctx.arcTo(l + w, t + h, l, t + h, r);
  ctx.arcTo(l, t + h, l, t, r);
  ctx.arcTo(l, t, l + w, t, r);
  ctx.closePath();
}

// The ScreenCanvas the shared code draws through. Coordinates are view pixels.
function makeCanvasSink() {
  return {
    ctx: null, base: null, layer: null, layerAlpha: 255,
    fill(argb) {
      this.ctx.fillStyle = css(argb);
      this.ctx.fillRect(0, 0, view.width, view.height);
    },
    roundRect(l, t, r, b, radius, argb) {
      this.ctx.fillStyle = css(argb);
      roundRectPath(this.ctx, l, t, r - l, b - t, radius);
      this.ctx.fill();
    },
    oval(l, t, r, b, fill, stroke, strokeWidth) {
      // GradientDrawable oval: the fill and the stroke both on the rectangle inset by half the stroke.
      const ctx = this.ctx;
      const inset = strokeWidth / 2;
      const rx = (r - l) / 2 - inset, ry = (b - t) / 2 - inset;
      if (rx <= 0 || ry <= 0) return;
      ctx.beginPath();
      ctx.ellipse((l + r) / 2, (t + b) / 2, rx, ry, 0, 0, Math.PI * 2);
      ctx.fillStyle = css(fill);
      ctx.fill();
      ctx.lineWidth = strokeWidth;
      ctx.strokeStyle = css(stroke);
      ctx.stroke();
    },
    text(text, x, y, font, size, argb, align) {
      const ctx = this.ctx;
      ctx.font = fontFor(font, size);
      ctx.fillStyle = css(argb);
      ctx.textAlign = align === 1 ? 'center' : 'left';
      ctx.textBaseline = 'alphabetic';
      ctx.fillText(text, x, y);
    },
    tile(value, l, t, r, b) { drawTile(this.ctx, value, l, t, r, b); },
    beginLayer(alpha, l, t, r, b) {
      if (!this.layer) this.layer = document.createElement('canvas');
      if (this.layer.width !== view.width || this.layer.height !== view.height) {
        this.layer.width = view.width;
        this.layer.height = view.height;
      }
      const lctx = this.layer.getContext('2d');
      lctx.setTransform(1, 0, 0, 1, 0, 0);
      lctx.clearRect(0, 0, view.width, view.height);
      lctx.save();
      lctx.beginPath();
      lctx.rect(l, t, r - l, b - t);
      lctx.clip();
      this.layerAlpha = alpha;
      this.base = this.ctx;
      this.ctx = lctx;
    },
    endLayer() {
      this.ctx.restore();
      const base = this.base;
      this.ctx = base;
      base.save();
      base.globalAlpha = Math.max(0, Math.min(255, this.layerAlpha)) / 255;
      base.drawImage(this.layer, 0, 0);
      base.restore();
    },
  };
}

let view = null;  // { screen (WebScreen), canvas, ctx, sink, width, height, offsetX, density, raf, pointers }

function colourFor(value) {
  let c = view.colours.get(value);
  if (!c) {
    const game = current.meta.game;
    c = { fill: E.tileColorHex(game, value), text: E.tileTextColorHex(game, value), label: E.tileLabel(game, value) };
    view.colours.set(value, c);
  }
  return c;
}

// One tile, as Android's TilePainter draws it: rounded fill, then the label at
// 0.43 h, shrunk to 0.82 w, then to a 0.62 h font height, on the font's own ascent and descent.
function drawTile(ctx, value, l, t, r, b) {
  const w = r - l, h = b - t;
  if (w <= 0 || h <= 0) return;
  const c = colourFor(value);
  ctx.fillStyle = c.fill;
  roundRectPath(ctx, l, t, w, h, E.tileCornerRadius(view.density, w, h));
  ctx.fill();
  let size = h * 0.43;
  ctx.font = `700 ${size}px ${FONT}`;
  const measured = ctx.measureText(c.label).width;
  if (measured > w * 0.82 && measured > 0) size *= (w * 0.82) / measured;
  const glyph = (FONT_DESCENT - FONT_ASCENT) * size;
  if (glyph > h * 0.62 && glyph > 0) size *= (h * 0.62) / glyph;
  ctx.font = `700 ${size}px ${FONT}`;
  ctx.fillStyle = c.text;
  ctx.textAlign = 'center';
  ctx.textBaseline = 'alphabetic';
  ctx.fillText(c.label, l + w / 2, t + h / 2 - (FONT_ASCENT + FONT_DESCENT) * size * 0.5);
}

// Frame loop: a frame is requested after every input event and engine change and, while animation
// records remain, after every frame. Nothing is painted outside a frame, so the first frame after a
// move shows elapsed 0, as on Android.
function requestFrame() {
  if (!view || view.raf) return;
  view.raf = requestAnimationFrame(onFrame);
}

function onFrame() {
  if (!view) return;
  view.raf = 0;
  if (paint()) requestFrame();
}

const nowMs = () => performance.now();

function paint() {
  if (!view || !view.screen) return false;
  const { ctx, sink, canvas } = view;
  ctx.setTransform(1, 0, 0, 1, 0, 0);
  ctx.fillStyle = css(E.rgb565(BACKGROUND));
  ctx.fillRect(0, 0, canvas.width, canvas.height);
  ctx.translate(view.offsetX, 0);
  ctx.beginPath();
  ctx.rect(0, 0, view.width, view.height);
  ctx.clip();
  sink.ctx = ctx;
  return view.screen.frame(sink, nowMs);
}

// Device-pixel size of the canvas: exact from ResizeObserver where the browser reports it.
// Device-pixel size of the canvas. ResizeObserver's device-pixel box is exact where the browser has it;
// it is used only when it agrees with the CSS size times the pixel ratio (emulated devices report CSS px).
function canvasDeviceSize(entry) {
  const dpr = window.devicePixelRatio || 1;
  const r = view.canvas.getBoundingClientRect();
  const estimate = [Math.round(r.width * dpr), Math.round(r.height * dpr)];
  const box = entry?.devicePixelContentBoxSize?.[0];
  if (box && Math.abs(box.inlineSize - estimate[0]) <= 2 && Math.abs(box.blockSize - estimate[1]) <= 2) {
    return [box.inlineSize, box.blockSize];
  }
  return estimate;
}

// Layout for a new size. A portrait window that spans the screen width is laid out as the Android
// app on that display (scale from the display metrics, view = the window). Anything else (a desktop
// window, or a layout that would not fit) gets a phone-shaped column as both view and display.
function layoutView(deviceW, deviceH) {
  if (!view || deviceW <= 0 || deviceH <= 0) return;
  const dpr = window.devicePixelRatio || 1;
  if (view.canvas.width !== deviceW || view.canvas.height !== deviceH) {
    view.canvas.width = deviceW;
    view.canvas.height = deviceH;
  }
  const key = `${deviceW}x${deviceH}@${dpr}`;
  if (view.layoutKey === key) { requestFrame(); return; }
  view.layoutKey = key;
  // ?density=2.625 and ?display=1080x2400 override the device values (for comparing with a phone).
  const params = new URLSearchParams(location.search);
  view.density = Number(params.get('density')) || dpr;
  const displayParam = /^(\d+)x(\d+)$/.exec(params.get('display') ?? '');
  let w = deviceW, h = deviceH, offsetX = 0;
  const spansScreen = Math.abs(window.innerWidth - screen.width) <= 1;
  let fits = false;
  if (w < h && (spansScreen || displayParam)) {
    const displayW = displayParam ? Number(displayParam[1]) : w;
    const displayLong = displayParam ? Number(displayParam[2]) : Math.round(Math.max(screen.width, screen.height) * dpr);
    const extent = view.screen.layout(w, h, displayW, Math.max(displayLong, h), view.density, measurer);
    fits = extent[0] >= 0 && extent[1] <= h;
  }
  if (!fits) {
    w = Math.min(deviceW, Math.floor(deviceH * 0.45));
    offsetX = Math.floor((deviceW - w) / 2);
    view.screen.layout(w, h, w, h, view.density, measurer);
  }
  view.width = w;
  view.height = h;
  view.offsetX = offsetX;
  requestFrame();
}

// ---------- game screen ----------

const screenHost = {
  starred: () => !!current?.meta.starred,
  toggleStar() {
    if (!current) return;
    if (current.meta.lost || current.game.snapshot().isGameOver) { toast('A lost game cannot be saved.'); return; }
    current.meta.starred = !current.meta.starred;
    dirty = true;
    flush();
  },
  changed() { dirty = true; },
};

function openGame() {
  const canvas = $('screen');
  view = {
    screen: new E.WebScreen(current.game, screenHost),
    canvas, ctx: canvas.getContext('2d'), sink: makeCanvasSink(),
    width: 0, height: 0, offsetX: 0, density: window.devicePixelRatio || 1,
    raf: 0, layoutKey: '', colours: new Map(), pointers: [],
  };
  // Screen start: a run opened from setup starts from its own save with no records.
  view.screen.onStart();
  showView('game');
  if (history.state?.view !== 'game') history.pushState({ view: 'game' }, '');
  const [w, h] = canvasDeviceSize(null);
  layoutView(w, h);
  canvas.focus({ preventScroll: true });
}

function closeGameView() {
  if (view) cancelAnimationFrame(view.raf);
  view = null;
}

// Pointer input in the game view's coordinates. Android reports pointer 0 (the first finger still down)
// on every move and sends ACTION_DOWN for the first finger and ACTION_UP for the last.
function viewPoint(e) {
  const r = view.canvas.getBoundingClientRect();
  const sx = view.canvas.width / r.width, sy = view.canvas.height / r.height;
  return [(e.clientX - r.left) * sx - view.offsetX, (e.clientY - r.top) * sy];
}

function onPointerDown(e) {
  if (!view || (e.pointerType === 'mouse' && e.button !== 0)) return;
  e.preventDefault();
  view.canvas.setPointerCapture?.(e.pointerId);
  view.pointers.push(e.pointerId);
  if (view.pointers.length === 1) {
    const [x, y] = viewPoint(e);
    view.screen.pointerDown(x, y);
    requestFrame();
  }
}

function onPointerMove(e) {
  if (!view || view.pointers[0] !== e.pointerId) return;
  const [x, y] = viewPoint(e);
  view.screen.pointerMove(x, y, nowMs());
  requestFrame();
}

function onPointerUp(e) {
  if (!view) return;
  const i = view.pointers.indexOf(e.pointerId);
  if (i < 0) return;
  view.pointers.splice(i, 1);
  if (view.pointers.length > 0) return;
  if (e.type === 'pointercancel') return;  // ACTION_CANCEL: no button action
  const [x, y] = viewPoint(e);
  view.screen.pointerUp(x, y, nowMs());
  requestFrame();
}

// The run is written when the page is hidden or closed, and when leaving the game.
function flush() {
  if (!current || !dirty) return;
  dirty = false;
  persist();
}

function setupIcons() {
  for (const node of document.querySelectorAll('[data-icon]')) setIcon(node, node.dataset.icon);
}

function setupBindings() {
  $('load-back').onclick = () => { renderSetup(); showView('setup'); };
  $('delete-all-saved').onclick = () => {
    if (!confirm('Delete all starred saved games? Recent runs are kept.')) return;
    const runs = store.loadRuns();
    for (const r of runs.filter(x => x.starred)) store.deleteRun(r.id);
    store.saveRuns(runs.filter(x => !x.starred));
    openLoad();
  };

  // g.onKeyDown: the arrow keys move with no gate of their own. Escape is the Android back key.
  document.addEventListener('keydown', (e) => {
    if (!current || !view || $('view-game').hidden) return;
    if (e.altKey || e.ctrlKey || e.metaKey) return;
    if (e.key in DIRS) {
      e.preventDefault();
      view.screen.key(DIRS[e.key], nowMs());
      requestFrame();
    } else if (e.key === 'Escape') {
      e.preventDefault();
      history.back();
    }
  });
  window.addEventListener('popstate', () => {
    if (current && !$('view-game').hidden) leaveToSetup();
  });

  const canvas = $('screen');
  canvas.addEventListener('pointerdown', onPointerDown);
  canvas.addEventListener('pointermove', onPointerMove);
  canvas.addEventListener('pointerup', onPointerUp);
  canvas.addEventListener('pointercancel', onPointerUp);
  canvas.addEventListener('contextmenu', (e) => e.preventDefault());
  new ResizeObserver((entries) => {
    if (!view) return;
    const [w, h] = canvasDeviceSize(entries[0]);
    layoutView(w, h);
  }).observe(canvas);

  document.addEventListener('visibilitychange', () => {
    if (document.visibilityState === 'hidden') flush();
    // The run is restored from its save when the game is shown again.
    else if (view && current) {
      view.screen.onStart();
      requestFrame();
    }
  });
  window.addEventListener('pagehide', flush);
  // Another tab changed the saved runs: refresh the lists shown here.
  window.addEventListener('storage', (e) => {
    if (!e.key || !e.key.startsWith('g2048.')) return;
    if (!$('view-setup').hidden) renderSetup();
    else if (!$('view-load').hidden) openLoad();
  });
}

// ---------- start ----------

// The screen measures and draws text with its fonts, so they must be loaded before a game opens.
const fontsReady = Promise.race([
  Promise.all([`700 20px "ClearSans"`, `400 20px "Roboto2048"`, `400 20px "FontAwesome2048"`]
    .map(f => document.fonts?.load(f) ?? Promise.resolve())).catch(() => {}),
  new Promise(resolve => setTimeout(resolve, 4000)),
]);

function init() {
  // Lost runs left behind by a closed page are dropped, as returning to setup would have done.
  const runs = store.loadRuns();
  const lost = runs.filter(r => r.lost);
  if (lost.length) {
    for (const r of lost) store.deleteRun(r.id);
    store.saveRuns(runs.filter(r => !r.lost));
  }
  setupIcons();
  buildSetup();
  setupBindings();
  showView('setup');
  history.replaceState({ view: 'setup' }, '');
  if (!store.persistent) toast('Browser storage is unavailable. Runs will not survive a reload.');
  const startButtons = ['start-new', 'continue', 'load'].map($);
  for (const b of startButtons) b.disabled = true;
  fontsReady.then(() => {
    for (const b of startButtons) b.disabled = false;
    measureCache.clear();
    if (view) { view.layoutKey = ''; const [w, h] = canvasDeviceSize(null); layoutView(w, h); }
  });
}

init();
