// Platform persistence for the web app. A run's save (engine metadata, board and the raw v8 journal
// payload as Base64) is one JSON value, written synchronously, so a page frozen or closed right after
// a write never leaves the parts out of step. Every storage access is guarded: if localStorage is
// missing, throws or is full, the value is kept in memory for the page session and the write reports
// failure so the app can say so.

const PREFIX = 'g2048.v2.';
const ZLIB = 'z1:';   // zlib-framed deflate, base64 (export format)
const RAW = 'r1:';    // raw journal payload, base64

export function toBase64(bytes) {
  let s = '';
  for (let i = 0; i < bytes.length; i += 0x8000) {
    s += String.fromCharCode.apply(null, bytes.subarray(i, i + 0x8000));
  }
  return btoa(s);
}

export function fromBase64(text) {
  const s = atob(text);
  const out = new Uint8Array(s.length);
  for (let i = 0; i < s.length; i++) out[i] = s.charCodeAt(i);
  return out;
}

async function pipeThrough(bytes, transform) {
  const stream = new Blob([bytes]).stream().pipeThrough(transform);
  return new Uint8Array(await new Response(stream).arrayBuffer());
}

export async function deflateZlib(bytes) {
  return pipeThrough(bytes, new CompressionStream('deflate'));
}

export async function inflateZlib(bytes) {
  return pipeThrough(bytes, new DecompressionStream('deflate'));
}

/** Views any byte array (Int8Array from the bridge, or Uint8Array) as unsigned bytes. */
function asBytes(payload) {
  return new Uint8Array(payload.buffer, payload.byteOffset, payload.byteLength);
}

/** Encodes a raw journal payload for storage. */
export async function encodeJournal(payload) {
  return ZLIB + toBase64(await deflateZlib(asBytes(payload)));
}

/** Decodes a stored journal back to the raw payload bytes. */
export async function decodeJournal(text) {
  if (!text.startsWith(ZLIB)) throw new Error('Unknown journal encoding');
  return inflateZlib(fromBase64(text.slice(ZLIB.length)));
}

/** Random 64-bit seed as decimal text, from crypto.getRandomValues. */
export function randomSeedText() {
  const a = new BigInt64Array(1);
  crypto.getRandomValues(a);
  return a[0].toString();
}

/**
 * Accepts an optional user seed, the same rule as the Android app: the trimmed text is an optional
 * sign and decimal digits, within signed 64-bit range.
 * Returns decimal text, or null when invalid or out of range.
 */
export function parseSeedText(text) {
  const t = String(text ?? '').trim();
  if (!/^[+-]?\d+$/.test(t)) return null;
  const v = BigInt(t);
  if (v < -(2n ** 63n) || v > 2n ** 63n - 1n) return null;
  return v.toString();
}

export class RunStore {
  constructor(storage) {
    this.storage = storage ?? null;
    this.mem = new Map();
    this.persistent = !!storage;
  }

  // A value that could not be written lives in memory and takes precedence for this page session.
  _get(key) {
    if (this.mem.has(key)) return this.mem.get(key);
    if (this.storage) {
      try {
        return this.storage.getItem(PREFIX + key);
      } catch (e) {
        return null;
      }
    }
    return null;
  }

  /** Returns false when the value could not be stored (it is then kept in memory only). */
  _set(key, value) {
    if (this.storage) {
      try {
        this.storage.setItem(PREFIX + key, value);
        this.mem.delete(key);
        return true;
      } catch (e) {
        this.mem.set(key, value);
        return false;
      }
    }
    this.mem.set(key, value);
    return !this.persistent;
  }

  _del(key) {
    if (this.storage) {
      try { this.storage.removeItem(PREFIX + key); } catch (e) { /* ignore */ }
    }
    this.mem.delete(key);
  }

  loadRuns() {
    try {
      const v = JSON.parse(this._get('runs') ?? '[]');
      return Array.isArray(v) ? v : [];
    } catch (e) {
      return [];
    }
  }

  saveRuns(runs) {
    return this._set('runs', JSON.stringify(runs));
  }

  /** Stores a run's save `{ metadata, board, journal }` (journal: any byte array). */
  putRunData(id, data) {
    const value = JSON.stringify({
      metadata: data.metadata,
      board: Array.from(data.board),
      journal: RAW + toBase64(asBytes(data.journal)),
    });
    return this._set('run.' + id, value);
  }

  /** The run's save as `{ metadata, board, journal: Uint8Array }`, or null. */
  getRunData(id) {
    const text = this._get('run.' + id);
    if (!text) return null;
    try {
      const v = JSON.parse(text);
      if (typeof v.journal !== 'string' || !v.journal.startsWith(RAW)) return null;
      return { metadata: v.metadata, board: v.board, journal: fromBase64(v.journal.slice(RAW.length)) };
    } catch (e) {
      return null;
    }
  }

  deleteRun(id) {
    this._del('run.' + id);
  }

  best(key) {
    const v = Number(this._get('best.' + key));
    return Number.isFinite(v) ? v : 0;
  }

  setBest(key, value) {
    return this._set('best.' + key, String(value));
  }

  loadSettings() {
    try {
      return JSON.parse(this._get('settings') ?? '{}') || {};
    } catch (e) {
      return {};
    }
  }

  saveSettings(settings) {
    this._set('settings', JSON.stringify(settings));
  }
}

export function createStore() {
  let storage = null;
  try {
    storage = globalThis.localStorage ?? null;
    if (storage) {
      const probe = PREFIX + 'probe';
      storage.setItem(probe, '1');
      storage.removeItem(probe);
    }
  } catch (e) {
    storage = null;
  }
  return new RunStore(storage);
}
