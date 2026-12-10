// node --test dev/web/tests/*.test.js — qr.js against segno (qr_segno_cases.json: text, version, mask, matrix).
//
// segno pads one zero byte more than the standard asks when the data ends on a byte boundary
// (always, in byte mode), so the data modules differ while both codes are valid. So: the
// function patterns, format and version bits must equal segno's, and the data must decode,
// every block passing the Reed–Solomon check. The decoder is checked on segno's codes too.
const test = require('node:test');
const assert = require('node:assert');
const Q = require('../qr.js');
const CASES = require('./qr_segno_cases.json');

const MASK = [
  (x, y) => (x + y) % 2 === 0, (x, y) => y % 2 === 0, (x, y) => x % 3 === 0, (x, y) => (x + y) % 3 === 0,
  (x, y) => (Math.floor(x / 3) + Math.floor(y / 2)) % 2 === 0, (x, y) => x * y % 2 + x * y % 3 === 0,
  (x, y) => (x * y % 2 + x * y % 3) % 2 === 0, (x, y) => ((x + y) % 2 + x * y % 3) % 2 === 0,
];

/** Reads [rows] (strings of 0/1) as version [v], mask [mask], level M: the text, after checking every block. */
function decode(rows, v, mask) {
  const { fn, blocks, eccPerBlock, raw, mul } = Q.layout(v);
  const size = rows.length;
  const bits = [];
  for (let right = size - 1; right >= 1; right -= 2) {
    if (right === 6) right = 5;
    for (let vert = 0; vert < size; vert++) for (let j = 0; j < 2; j++) {
      const x = right - j, y = ((right + 1) & 2) === 0 ? size - 1 - vert : vert;
      if (!fn[y][x]) bits.push((rows[y][x] === '1') !== MASK[mask](x, y) ? 1 : 0);
    }
  }
  const cw = [];
  for (let i = 0; i < raw; i++) cw.push(bits.slice(i * 8, i * 8 + 8).reduce((a, b) => (a << 1) | b, 0));
  const nShort = blocks - raw % blocks, shortLen = Math.floor(raw / blocks);
  const lens = Array.from({ length: blocks }, (_, j) => shortLen + (j < nShort ? 0 : 1));
  // In the interleaved order the ECC bytes come after all data bytes: move them back to each block's end.
  const dataLens = lens.map(n => n - eccPerBlock);
  const order = [];
  for (let i = 0; i < Math.max(...dataLens); i++) for (let j = 0; j < blocks; j++) if (i < dataLens[j]) order.push([j, i]);
  for (let i = 0; i < eccPerBlock; i++) for (let j = 0; j < blocks; j++) order.push([j, dataLens[j] + i]);
  const fixed = lens.map(n => new Array(n));
  order.forEach(([j, i], n) => { fixed[j][i] = cw[n]; });
  const data = [];
  fixed.forEach((b, j) => {
    let alpha = 1;
    for (let r = 0; r < eccPerBlock; r++) { // every syndrome is zero for a valid block
      let s = 0;
      for (const c of b) s = mul(s, alpha) ^ c;
      assert.strictEqual(s, 0, `block ${j}, syndrome ${r}`);
      alpha = mul(alpha, 2);
    }
    data.push(...b.slice(0, dataLens[j]));
  });
  const db = data.flatMap(b => [7, 6, 5, 4, 3, 2, 1, 0].map(i => (b >>> i) & 1));
  const take = n => db.splice(0, n).reduce((a, b) => (a << 1) | b, 0);
  assert.strictEqual(take(4), 4, 'byte mode');
  const n = take(v <= 9 ? 8 : 16);
  return new TextDecoder().decode(Uint8Array.from({ length: n }, () => take(8)));
}

for (const c of CASES) {
  test(`version ${c.version}, mask ${c.mask}, ${c.text.length} bytes: segno's patterns, and it decodes`, () => {
    const rows = Q.encode(c.text, { version: c.version, mask: c.mask }).map(r => r.map(d => (d ? '1' : '0')).join(''));
    const { fn } = Q.layout(c.version);
    for (let y = 0; y < rows.length; y++) for (let x = 0; x < rows.length; x++) {
      if (fn[y][x]) assert.strictEqual(rows[y][x], c.rows[y][x], `function module ${x},${y}`);
    }
    assert.strictEqual(decode(rows, c.version, c.mask), c.text);
    assert.strictEqual(decode(c.rows, c.version, c.mask), c.text, 'the test decoder on segno');
  });
}

test('picks the smallest version that fits, and makes an SVG', () => {
  assert.strictEqual(Q.encode('hello').length, 21);
  assert.strictEqual(Q.encode('x'.repeat(130)).length, 8 * 4 + 17);
  assert.match(Q.svg('hello'), /^<svg [^>]*viewBox="0 0 29 29"/);
});
