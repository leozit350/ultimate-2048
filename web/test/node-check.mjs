// Node check for the web layer: bridge (WebGame over GameController) plus the storage round trip.
// Run after ./build.sh:
//   node web/test/node-check.mjs
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import { RunStore, encodeJournal, decodeJournal, randomSeedText, parseSeedText, deflateZlib } from '../store.js';

const require = createRequire(import.meta.url);
const here = path.dirname(fileURLToPath(import.meta.url));
const E = require(path.join(here, '..', 'dist', 'game2048-engine.js')).game2048web;

let checks = 0, fails = 0;
const eq = (a, b, msg) => { checks++; if (JSON.stringify(a) !== JSON.stringify(b)) { fails++; console.log('FAIL', msg); } };

const UNDO_UNLIMITED = 0;
const SCHEDULED = 1;
const NO_MODS = '';
const CLASSIC_MODS = () => E.buildModifiers(0, false, false, false, false, 2, false);

const modsFor = () => CLASSIC_MODS();

function startGame(game, seedText = '2024') {
  const g = new E.WebGame();
  g.newGame(game, 4, 4, UNDO_UNLIMITED, seedText, SCHEDULED, modsFor(game), 2048, 0, true, 0);
  return g;
}

/** Plain-data view of a run, compared between live and restored copies. */
// Threes rank value of one tile (GameRules.scoreValue for GAME_THREES): 3 = 3, 6 = 9, 12 = 27, ...
function threesTileScore(v) {
  if (v < 3 || v % 3 !== 0) return 0;
  let value = 3, rank = 1;
  while (value < v) { value *= 2; rank++; }
  return value === v ? 3 ** rank : 0;
}
const threesScoreOfBoard = (board) => Array.from(board).reduce((sum, v) => sum + threesTileScore(v), 0);
function view(g) {
  const s = g.snapshot();
  const h = s.history;
  return {
    board: Array.from(s.board), score: s.score, state: s.state, cursor: h.cursor,
    length: h.length, canUndo: s.canUndo, undoCount: h.undoCount,
  };
}

function moveView(r) {
  return { moved: r.moved, gain: r.scoreGained, spawned: r.spawned.map(t => [t.index, t.value]) };
}

/** Applies a swipe, clearing a win prompt first the way the UI does. */
function step(g, d) {
  if (g.snapshot().isAwaitingWinChoice) g.keepGoing();
  return moveView(g.move(d));
}

const SCRIPT = [0, 1, 2, 3, 0, 1, 2, 3, 2, 2, 1, 0, 3, 3, 1, 2, 0, 0, 3, 1];

/** Deterministic direction stream, so live and restored runs get the same swipes. */
function directions(seed, n) {
  let x = seed;
  const out = [];
  for (let i = 0; i < n; i++) {
    x = (x * 1103515245 + 12345) & 0x7fffffff;
    out.push((x >> 16) & 3);
  }
  return out;
}

/**
 * Saves through the bridge, sends the save through the storage layer as the app does (one JSON value
 * with the metadata, board and journal), and loads it into a fresh WebGame.
 */
async function saveAndLoadBack(store, id, live) {
  const save = live.save();
  eq(store.putRunData(id, { metadata: save.metadata, board: save.board, journal: save.journal }), true, 'run data written');
  const data = store.getRunData(id);
  const restored = new E.WebGame();
  restored.load(data, UNDO_UNLIMITED);
  return restored;
}

// 1. zlib framing: the stored bytes must be a zlib stream (header 0x78) that inflates back.
const sample = new Uint8Array(1000).map((_, i) => i % 7);
const z = await deflateZlib(sample);
eq(z[0] & 0x0f, 8, 'zlib CM=8 header');
eq(((z[0] << 8) | z[1]) % 31, 0, 'zlib header checksum');
const enc = await encodeJournal(sample);
eq(enc.startsWith('z1:'), true, 'z1 prefix');
eq(Array.from(await decodeJournal(enc)), Array.from(sample), 'journal round trip');
// The bridge hands over Int8Array; negative bytes must survive the same round trip.
const signed = new Int8Array([-128, -1, 0, 1, 127, -50, 60]);
eq(Array.from(await decodeJournal(await encodeJournal(signed))), [128, 255, 0, 1, 127, 206, 60], 'signed bytes round trip');
// Only the zlib ('z1:') encoding is read; anything else is rejected.
let rejected = false;
try { await decodeJournal('p1:AAEC'); } catch (e) { rejected = true; }
eq(rejected, true, 'unknown journal prefix rejected');

// 2. Seed helpers.
// Seed 42, Classic 4x4, scheduled generation: the opening puts 2 at column 0, row 2 and 4 at
// column 1, row 2. The engine index is column * rows + row, so those are indices 2 and 6.
{
  const opening = Array.from(startGame(0, '42').snapshot().board);
  const placed = opening.map((v, i) => (v ? [Math.floor(i / 4), i % 4, v] : null)).filter(Boolean);
  eq(placed, [[0, 2, 2], [1, 2, 4]], 'seed 42 opening matches the Android app');
}
eq(parseSeedText(' 42 '), '42', 'seed trims');
eq(parseSeedText('9223372036854775808'), null, 'seed overflow rejected');
eq(parseSeedText('abc'), null, 'seed text rejected');
// Same rule as the Android app (Long.parseLong on the trimmed text): optional sign, signed 64-bit range.
eq(parseSeedText('+42'), '42', 'seed accepts a plus sign');
eq(parseSeedText('-77'), '-77', 'seed accepts a minus sign');
eq(parseSeedText('-9223372036854775808'), '-9223372036854775808', 'seed minimum accepted');
eq(parseSeedText('9223372036854775807'), '9223372036854775807', 'seed maximum accepted');
eq(parseSeedText('4 2'), null, 'seed with inner space rejected');
eq(parseSeedText(''), null, 'empty seed rejected');
eq(/^-?\d+$/.test(randomSeedText()), true, 'random seed text');

// 3. Restore and continue, for each mode: the restored run must match the live run at every step.
const store = new RunStore(null);
for (const game of [0, 1, 2, 3, 5, 6, 7, 8, 9, 10]) {
  const live = startGame(game);
  for (const d of SCRIPT) {
    if (live.snapshot().isGameOver) break;
    step(live, d);
  }
  const restored = await saveAndLoadBack(store, 'run-' + game, live);
  // Threes restore recalculates the score from the board,
  // while live Threes accumulates merge gains, so the score is excluded from the Threes comparisons.
  const cmp = (g) => (game === 1 ? { ...view(g), score: 0 } : view(g));
  if (game === 1) {
    eq(restored.snapshot().score, threesScoreOfBoard(restored.snapshot().board), 'Threes restore score is board sum');
  }
  eq(cmp(restored), cmp(live), `mode ${game} restored view`);
  for (const d of [1, 0, 3, 2, 1, 1, 0]) {
    eq(step(restored, d), step(live, d), `mode ${game} continuation move result`);
    eq(cmp(restored), cmp(live), `mode ${game} continuation view`);
  }
  // Undo after restore reproduces the position before the last move.
  eq(restored.undo(), true, `mode ${game} undo after restore`);
  eq(live.undo(), true, `mode ${game} live undo`);
  eq(cmp(restored), cmp(live), `mode ${game} undo view`);
}

// 4. Dedicated save/load continuation: a seeded 4x4 Classic game and a seeded Negative Positive game,
// saved at the midpoint of a 40-swipe run and loaded back. The restored copy must continue
// exactly like the uninterrupted live game.
for (const [label, game] of [['classic 4x4', 0], ['negative positive', 5]]) {
  const swipes = directions(20240601 + game, 40);
  const live = startGame(game, '20240601');
  for (const d of swipes.slice(0, 20)) step(live, d);
  const restored = await saveAndLoadBack(store, 'midpoint-' + game, live);
  eq(view(restored), view(live), `${label} midpoint view`);
  for (const d of swipes.slice(20)) {
    eq(step(restored, d), step(live, d), `${label} continuation after load`);
  }
  eq(view(restored), view(live), `${label} final view after load`);
}

// 5. Storage that throws or is full: writes report failure, values stay readable for the session.
const broken = { getItem() { throw new Error('denied'); }, setItem() { throw new Error('QuotaExceededError'); }, removeItem() {} };
const s2 = new RunStore(broken);
eq(s2.saveRuns([{ id: 'x' }]), false, 'a failed write reports failure');
eq(s2.loadRuns(), [{ id: 'x' }], 'the failed value is still read back');
eq(s2.putRunData('j', { metadata: { a: 1 }, board: [2, 0], journal: new Int8Array([1, 2, 3, -4]) }), false, 'run data write reports failure');
eq(Array.from(s2.getRunData('j').journal), [1, 2, 3, 252], 'run data kept in memory when storage is full');
// Reads of other keys still go to storage after a failed write (it is not dropped).
let reads = 0;
const flaky = { getItem(k) { reads++; return k.endsWith('settings') ? '{"mode":1}' : null; }, setItem() { throw new Error('full'); }, removeItem() {} };
const s3 = new RunStore(flaky);
s3.saveRuns([]);
eq(s3.loadSettings(), { mode: 1 }, 'storage still read after a failed write');

// 6. The game screen (the shared GameScreenSession through WebScreen) with a recording canvas.
eq(E.tileCornerRadius(2, 100, 100), 8, 'tile corner 4 dp at density 2');
eq(E.tileCornerRadius(2, 10, 10), 5, 'tile corner clamps to half the tile');
eq(E.rgb565(0xFFFAF8EF | 0) >>> 0, 0xFFF7F7EF, 'background through RGB_565');
const fakeMeasurer = {
  measure: (font, size, text) => Math.round(text.length * size * 0.55),
  ink: (font, size) => [-Math.round(size * 0.7), 0],
};
function recorder() {
  return {
    tiles: [], rects: 0, layers: 0,
    fill() {}, roundRect() { this.rects++; }, oval() {}, text() {},
    tile(v, l, t, r, b) { this.tiles.push({ value: v, l, t, r, b }); },
    beginLayer() { this.layers++; }, endLayer() {},
  };
}
// View 480 x 800 at layout scale 1: h = 97, g = 9, frame at (24, 232) (board centre
// H/2 + min(W/5, H/7)/2 = 448). Cell (x, y) is at 33 + 106 x, 241 + 106 y.
const cellLeft = (x) => 33 + 106 * x, cellTop = (y) => 241 + 106 * y;
const cellOf = (l, t) => {
  for (let i = 0; i < 16; i++) if (cellLeft(Math.floor(i / 4)) === l && cellTop(i % 4) === t) return i;
  return -1;
};
const host = { starred: () => false, toggleStar() {}, changed() {} };
function openScreen(g) {
  const sc = new E.WebScreen(g, host);
  const extent = Array.from(sc.layout(480, 800, 480, 800, 1, fakeMeasurer));
  eq(extent[1] <= 800, true, 'layout fits a 480 x 800 view');
  sc.onStart();
  return sc;
}
const VSYNC_MS = 16.7;
let clockMs = 1000;
const frame = (sc) => { const rec = recorder(); const more = sc.frame(rec, () => clockMs); return { tiles: rec.tiles, more, rec }; };
{
  const g = startGame(0);
  const sc = openScreen(g);
  // Idle board: one static tile per nonzero cell, x-major (engine index order).
  const idle = frame(sc);
  const board0 = Array.from(g.snapshot().board);
  eq(idle.tiles.map(d => [cellOf(d.l, d.t), d.value]), board0.map((v, i) => [i, v]).filter(([, v]) => v), 'idle board draws every tile in index order');
  eq(idle.more, false, 'idle board requests no frame');

  let moves = 0, firstBad = [], valueBad = [], settleBad = [], frameCounts = [];
  for (const d of directions(777, 120)) {
    if (g.snapshot().isGameOver) break;
    const pre = Array.from(g.snapshot().board);
    const before = JSON.stringify(pre);
    clockMs += 3;
    sc.key(d, clockMs);
    const post = Array.from(g.snapshot().board);
    const moved = JSON.stringify(post) !== before;
    if (!moved) {
      // Blocked: every tile gets a zero-length slide drawn on its own cell until it expires.
      const expectStatic = JSON.stringify(post.map((v, i) => [i, v]).filter(([, v]) => v));
      for (let k = 0; k < 20; k++) {
        const f = frame(sc);
        const got = f.tiles.map(d => [cellOf(d.l, d.t), d.value]).sort((a, b) => a[0] - b[0]);
        if (JSON.stringify(got) !== expectStatic) settleBad.push(['blocked', moves, k]);
        clockMs += VSYNC_MS;
        if (!f.more) break;
      }
      clockMs += 50;
      continue;
    }
    moves++;
    const over = g.snapshot().isGameOver || g.snapshot().isAwaitingWinChoice;
    // Frame 0 comes one vsync after the input and draws elapsed 0: every slide copy sits on a whole cell.
    clockMs += VSYNC_MS;
    let f = frame(sc);
    for (const t of f.tiles) if (cellOf(t.l, t.t) < 0) firstBad.push([moves, t]);
    let frames = 1;
    while (f.more && frames < 100) {
      clockMs += VSYNC_MS;
      f = frame(sc);
      // Slides show their own (pre-move) value, merge grows and spawns the post-move value.
      for (const t of f.tiles) if (!post.includes(t.value) && !pre.includes(t.value)) valueBad.push([moves, frames, t.value]);
      frames++;
    }
    // 14 frames for an ordinary move (12 advances, the sticky frame, frame 0). A win or game over keeps
    // the records 700 ms (42 advances); with input closed each frame also checks the records for the
    // new-game button, which takes the sticky frame, and the ended-redraw flag adds one: 44 for the
    // first ending.
    const expectFrames = over ? 44 : 14;
    if (frames !== expectFrames) frameCounts.push([moves, frames, expectFrames]);
    const settled = f.tiles.map(d => [cellOf(d.l, d.t), d.value]);
    const expect = post.map((v, i) => [i, v]).filter(([, v]) => v);
    if (JSON.stringify(settled) !== JSON.stringify(expect)) settleBad.push([moves, settled, expect]);
    clockMs += 50;
  }
  eq(moves > 20, true, 'seeded run made enough moves');
  eq(firstBad, [], 'frame 0: slide copies on whole cells (elapsed 0)');
  eq(valueBad, [], 'every copy shows its own pre-move value or a post-move value');
  eq(settleBad, [], 'board settles to the static post-move board; blocked swipes clear at once');
  eq(frameCounts, [], 'frame count per move (redraw while records are active)');
}
{
  // Frame 0 positions for one known move. Seed 42 opening: 2 at engine 2 (x0, y2), 4 at 6 (x1, y2).
  // Swipe right (1): in row y=2 the 2 slides from x=0 to x=2 and the 4 from x=1 to x=3.
  const g = startGame(0, '42');
  const sc = openScreen(g);
  clockMs = 5000;
  sc.key(1, clockMs);
  const f0 = frame(sc).tiles.filter(d => d.value === 2 || d.value === 4);
  eq(f0.filter(d => d.value === 2).map(d => [d.l, d.t]), [[cellLeft(0), cellTop(2)]], 'seed 42 right: the 2 is drawn at its source on frame 0');
  eq(f0.filter(d => d.value === 4).map(d => [d.l, d.t]), [[cellLeft(1), cellTop(2)]], 'seed 42 right: the 4 is drawn at its source on frame 0');
  // The clock read after frame 0 (5000) is applied on frame 1: set it 50 ms later, then draw.
  clockMs = 5050;
  frame(sc);
  const f1 = frame(sc).tiles.filter(d => d.value === 4);
  // Frame 2 shows elapsed 50 ms: the 4 is halfway from x=1 to x=3, offset (3 - 1) * 106 * (0.5 - 1) = -106.
  eq(f1.map(d => d.l), [cellLeft(3) - 106], 'seed 42 right: halfway at 50 ms');
}

// 7. Touch through the screen: a swipe on the board moves; a touch that starts on a button does not.
{
  const g = startGame(0, '42');
  const sc = openScreen(g);
  const before = JSON.stringify(Array.from(g.snapshot().board));
  sc.pointerDown(100, 400);
  sc.pointerMove(140, 400, 0);
  sc.pointerUp(140, 400, 0);
  eq(JSON.stringify(Array.from(g.snapshot().board)) !== before, true, 'a 40 px swipe right on the board moves');
  // New-game button of a 480 x 800 view: x 385..433 (uiRight - M), y 160..208 (J = (232 + 136) / 2 - 24).
  const g2 = startGame(0, '42');
  const sc2 = openScreen(g2);
  const b2 = JSON.stringify(Array.from(g2.snapshot().board));
  sc2.pointerDown(400, 180);
  sc2.pointerMove(300, 180, 0);
  sc2.pointerUp(300, 180, 0);
  eq(JSON.stringify(Array.from(g2.snapshot().board)), b2, 'a touch that starts on the new-game button does not swipe');
}

// ---------- seed options ----------
{
  const start = (rng, seeded = true, seedText = '77') => {
    const g = new E.WebGame();
    g.newGame(0, 4, 4, UNDO_UNLIMITED, seedText, SCHEDULED, CLASSIC_MODS(), 2048, 0, seeded, rng);
    return g;
  };
  const route = [0, 1, 2, 3, 0, 2, 1, 3, 0, 0, 2, 1];
  const playRoute = (g) => route.map(d => step(g, d)).filter(r => r.moved);
  // Set seed (board-keyed): undo every move, replay the same moves, same tiles.
  const g = start(1);
  const first = playRoute(g);
  for (let i = 0; i < first.length; i++) g.undo();
  eq(playRoute(g), first, 'board-keyed seed replays the same spawns after undoing every move');
  eq(playRoute(start(1, false)), first, 'random seed with the same seed number plays like set seed');
  eq(g.save().metadata.rngMode, 1, 'seed option is saved with the run');
  const restored = new E.WebGame();
  restored.load(g.save(), UNDO_UNLIMITED);
  eq(restored.save().metadata.rngMode, 1, 'seed option survives a reload');
  // Random: undo and the same move again rerolls (over several tries).
  const f = start(2);
  const seen = new Set();
  for (let i = 0; i < 12; i++) {
    let r = step(f, 0);
    if (!r.moved) r = step(f, 2);
    if (r.moved) { seen.add(JSON.stringify(r.spawned)); f.undo(); }
  }
  eq(seen.size > 1, true, 'random mode rerolls the spawn after an undo');
}

console.log(`checks ${checks} fails ${fails}`);
process.exitCode = fails ? 1 : 0;
