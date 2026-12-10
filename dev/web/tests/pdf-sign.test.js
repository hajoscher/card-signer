// node --test dev/web/tests/*.test.js — signs the PDFs in fixtures/ with the debug test key, the way
// the card does it (RSASSA-PSS from a hash), and writes them to $CARD_SIGNER_OUT (default: a temp
// folder). With CHECK_PYTHON set to a Python that has pyHanko, check_signed.py validates them.
const test = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { execFileSync } = require('node:child_process');
const P = require('../pdf-sign.js');

const ASSETS = path.join(__dirname, '../../../app/src/main/assets');
const certificate = new Uint8Array(fs.readFileSync(path.join(ASSETS, 'demo_signer.crt')));
const key = crypto.createPrivateKey({ key: fs.readFileSync(path.join(ASSETS, 'demo_signer.pk8')), format: 'der', type: 'pkcs8' });
const OUT = process.env.CARD_SIGNER_OUT || fs.mkdtempSync(path.join(os.tmpdir(), 'card-signer-web-'));

/** EMSA-PSS (SHA-256, MGF1-SHA-256) from a hash, then raw RSA: what the card does. */
function cardSign(hash, saltLength = 32) {
  const bits = key.asymmetricKeyDetails.modulusLength, emLen = Math.ceil((bits - 1) / 8);
  const salt = crypto.randomBytes(saltLength);
  const h = crypto.createHash('sha256').update(Buffer.concat([Buffer.alloc(8), Buffer.from(hash), salt])).digest();
  const db = Buffer.concat([Buffer.alloc(emLen - saltLength - 32 - 2), Buffer.from([1]), salt]);
  const mask = Buffer.alloc(db.length);
  for (let c = 0, o = 0; o < mask.length; c++, o += 32) {
    const counter = Buffer.alloc(4);
    counter.writeUInt32BE(c);
    crypto.createHash('sha256').update(Buffer.concat([h, counter])).digest().copy(mask, o);
  }
  for (let i = 0; i < db.length; i++) db[i] ^= mask[i];
  db[0] &= 0xff >> (8 * emLen - (bits - 1));
  const em = Buffer.concat([db, h, Buffer.from([0xbc])]);
  return new Uint8Array(crypto.privateEncrypt({ key, padding: crypto.constants.RSA_NO_PADDING }, Buffer.concat([Buffer.alloc(bits / 8 - em.length), em])));
}

const signWith = (salt = 32) => async hash => ({ signature: cardSign(hash, salt), algorithm: 'rsassa-pss-sha256' });
const written = [];

for (const name of ['classic', 'object-streams', 'linearized', 'signed-once']) {
  test(`${name}.pdf: signed, earlier bytes untouched`, async () => {
    const pdf = new Uint8Array(fs.readFileSync(path.join(__dirname, 'fixtures', `${name}.pdf`)));
    const info = await P.inspect(pdf);
    assert.strictEqual(info.pages, 1);
    const r = await P.sign(pdf, { certificate, signHash: signWith(), when: new Date('2026-12-07T12:00:00Z') });
    assert.deepStrictEqual(r.pdf.subarray(0, pdf.length), pdf, 'an incremental update');
    assert.strictEqual(r.salt, 32);
    assert.strictEqual(r.field, name === 'signed-once' ? 'Signature2' : 'Signature1');
    const out = path.join(OUT, `${name}-signed.pdf`);
    fs.writeFileSync(out, r.pdf);
    written.push(out);
  });
}

test('no visible stamp, a salt of 20, and signing the signed result again', async () => {
  const pdf = new Uint8Array(fs.readFileSync(path.join(__dirname, 'fixtures', 'object-streams.pdf')));
  const once = await P.sign(pdf, { certificate, signHash: signWith(20), corner: null });
  assert.strictEqual(once.salt, 20);
  const twice = await P.sign(once.pdf, { certificate, signHash: signWith(), corner: 'top-left' });
  assert.strictEqual(twice.field, 'Signature2');
  const out = path.join(OUT, 'twice-signed.pdf');
  fs.writeFileSync(out, twice.pdf);
  written.push(out);
});

test('a box of the person\'s choosing, on a chosen page', async () => {
  const pdf = new Uint8Array(fs.readFileSync(path.join(__dirname, 'fixtures', 'classic.pdf')));
  const r = await P.sign(pdf, { certificate, signHash: signWith(), page: 0, rect: [320.4, 160, 120, 100] });
  const tail = Buffer.from(r.pdf.subarray(pdf.length)).toString('latin1');
  assert.match(tail, /\/Rect \[120 100 320\.4 160\]/, 'the box, corners in order');
  assert.match(tail, /\/BBox \[0 0 200\.4 60\]/);
  const out = path.join(OUT, 'box-signed.pdf');
  fs.writeFileSync(out, r.pdf);
  written.push(out);
});

test('a rotated page: the stamp is turned to read upright', async () => {
  const pdf = new Uint8Array(fs.readFileSync(path.join(__dirname, 'fixtures', 'rotated.pdf')));
  const r = await P.sign(pdf, { certificate, signHash: signWith(), page: 0, rect: [500, 600, 560, 800] });
  const tail = Buffer.from(r.pdf.subarray(pdf.length)).toString('latin1');
  assert.match(tail, /\/BBox \[0 0 200 60\] \/Matrix \[0 1 -1 0 0 0\]/, 'drawn 200 wide as seen, turned by 90°');
  assert.match(tail, /\/MK <<\/R 90>>/);
  const out = path.join(OUT, 'rotated-signed.pdf');
  fs.writeFileSync(out, r.pdf);
  written.push(out);
});

test("a form's empty signature fields: listed, then filled one by one", async () => {
  const pdf = new Uint8Array(fs.readFileSync(path.join(__dirname, 'fixtures', 'form.pdf')));
  assert.deepStrictEqual((await P.inspect(pdf)).fields, [
    { name: 'Landlord', page: 0, rect: [70, 100, 250, 150] },
    { name: 'Tenant', page: 0, rect: [330, 100, 510, 150] },
  ]);
  const tenant = await P.sign(pdf, { certificate, signHash: signWith(), field: 'Tenant' });
  assert.strictEqual(tenant.field, 'Tenant');
  assert.deepStrictEqual((await P.inspect(tenant.pdf)).fields.map(f => f.name), ['Landlord'], 'Tenant is signed now');
  const tail = Buffer.from(tenant.pdf.subarray(pdf.length)).toString('latin1');
  assert.match(tail, /\/Parent 7 0 R[^]*\/AP <<\/N \d+ 0 R>>/, "the kid widget shows the stamp");
  assert.strictEqual(tail.match(/\/FT \/Sig/g).length, 1, 'no new field: only Tenant is rewritten');
  const both = await P.sign(tenant.pdf, { certificate, signHash: signWith(), field: 'Landlord' });
  assert.strictEqual(both.field, 'Landlord');
  assert.deepStrictEqual((await P.inspect(both.pdf)).fields, []);
  await assert.rejects(P.sign(both.pdf, { certificate, signHash: signWith(), field: 'Landlord' }), e => e.code === 'unsupported');
  const out = path.join(OUT, 'form-signed.pdf');
  fs.writeFileSync(out, both.pdf);
  written.push(out);
});

test('a signature that does not match the certificate is refused', async () => {
  const pdf = new Uint8Array(fs.readFileSync(path.join(__dirname, 'fixtures', 'classic.pdf')));
  const wrong = async () => ({ signature: new Uint8Array(256).fill(7), algorithm: 'rsassa-pss-sha256' });
  await assert.rejects(P.sign(pdf, { certificate, signHash: wrong }), e => e.code === 'bad_signature');
});

test('pyHanko validates every signature', { skip: !process.env.CHECK_PYTHON && 'set CHECK_PYTHON to a Python with pyHanko' }, () => {
  const report = execFileSync(process.env.CHECK_PYTHON, [path.join(__dirname, 'check_signed.py'), path.join(ASSETS, 'demo_signer.crt'), ...written], { encoding: 'utf8' });
  process.stdout.write(report.replace(/^/gm, '# '));
  assert.doesNotMatch(report, /FAIL/);
});
