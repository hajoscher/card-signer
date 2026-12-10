// node --test dev/web/tests — link.js against the protocol's shared test values, and a fake phone.
const test = require('node:test');
const assert = require('node:assert');
const L = require('../link.js');
const V = require('./phone_link_vectors.json');

const subtle = globalThis.crypto.subtle;
const fromHex = h => Uint8Array.from(h.match(/../g), b => parseInt(b, 16));
const enc = new TextEncoder();

/** A P-256 key pair from a raw scalar and its public point (as the vectors give them). */
async function keyPair(privateHex, publicBytes) {
  const jwk = { kty: 'EC', crv: 'P-256', d: L.b64url(fromHex(privateHex.padStart(64, '0'))), x: L.b64url(publicBytes.slice(1, 33)), y: L.b64url(publicBytes.slice(33, 65)) };
  const privateKey = await subtle.importKey('jwk', jwk, { name: 'ECDH', namedCurve: 'P-256' }, false, ['deriveBits']);
  const { d, ...pub } = jwk;
  const publicKey = await subtle.importKey('jwk', pub, { name: 'ECDH', namedCurve: 'P-256' }, true, []);
  return { privateKey, publicKey };
}

async function computerHandshake() {
  const raw = L.unb64url(V.qr_text.slice(L.PREFIX.length).split(':')[0]);
  const keys = await keyPair(V.computer_private, raw.slice(0, 65));
  return L.Handshake.create(V.computer_name, keys, fromHex(V.secret));
}

test('the QR code and the advertised UUID', async () => {
  const h = await computerHandshake();
  assert.strictEqual(h.qrText(), V.qr_text);
  assert.strictEqual(h.advertised, V.service_uuid);
});

test('the session keys and the first message each way', async () => {
  const h = await computerHandshake();
  const channel = await h.accept(fromHex(V.phone_public));
  const sealed = await channel.seal(JSON.parse(V.hello_to_phone_plain));
  assert.strictEqual(L.hex(sealed), V.hello_to_phone_sealed);
  assert.deepStrictEqual(await channel.open(fromHex(V.hello_to_computer_sealed)), JSON.parse(V.hello_to_computer_plain));
  const [toPhone, toComputer] = await L.sessionKeys(fromHex(V.ecdh_shared), fromHex(V.secret), h.publicKey, fromHex(V.phone_public));
  assert.strictEqual(L.hex(toPhone), V.key_to_phone);
  assert.strictEqual(L.hex(toComputer), V.key_to_computer);
});

test('framing, and putting pieces back together', () => {
  const pieces = L.frame(fromHex(V.hello_to_phone_sealed), 20);
  assert.deepStrictEqual(pieces.map(L.hex), V.framed_hello_to_phone_pieces_of_20);
  const r = new L.Reassembler();
  const all = L.concat(...pieces, ...L.frame(new Uint8Array([7]), 20));
  const got = [];
  for (let i = 0; i < all.length; i += 3) got.push(...r.feed(all.slice(i, i + 3)));
  assert.deepStrictEqual(got.map(L.hex), [V.hello_to_phone_sealed, '07']);
});

test('a message that does not decrypt ends the session', async () => {
  const h = await computerHandshake();
  const channel = await h.accept(fromHex(V.phone_public));
  const bad = fromHex(V.hello_to_computer_sealed);
  bad[0] ^= 1;
  await assert.rejects(channel.open(bad), e => e.code === 'bad_message');
});

/** The phone's side, enough for a conversation: a pipe both ways. */
async function fakePhone(handshake, { decide = true, sign = null, cert = new Uint8Array([1, 2, 3]) } = {}) {
  const phoneKeys = await subtle.generateKey({ name: 'ECDH', namedCurve: 'P-256' }, true, ['deriveBits']);
  const phonePublic = new Uint8Array(await subtle.exportKey('raw', phoneKeys.publicKey));
  const qrRaw = L.unb64url(handshake.qrText().slice(L.PREFIX.length).split(':')[0]);
  const computerKey = await subtle.importKey('raw', qrRaw.slice(0, 65), { name: 'ECDH', namedCurve: 'P-256' }, false, []);
  const shared = new Uint8Array(await subtle.deriveBits({ name: 'ECDH', public: computerKey }, phoneKeys.privateKey, 256));
  const [toPhone, toComputer] = await L.sessionKeys(shared, qrRaw.slice(65), qrRaw.slice(0, 65), phonePublic);
  const channel = await L.Channel.create(toComputer, toPhone, 'p', 'c');
  const fromComputer = new L.Reassembler();
  let computerLink;
  const toComputerPieces = async bytes => { for (const p of L.frame(bytes, 20)) computerLink.piece(p); };
  const seen = [];
  const transport = {
    pieceSize: 512,
    async send(piece) {
      for (const m of fromComputer.feed(piece)) {
        const msg = await channel.open(m);
        seen.push(msg.op);
        if (msg.op === 'hello') await toComputerPieces(await channel.seal({ op: 'hello', v: 1, app: 'FakePhone' }));
        if (msg.op === 'request') await toComputerPieces(await channel.seal(decide ? { op: 'certificate', cert: L.b64(cert) } : { op: 'declined' }));
        if (msg.op === 'sign') {
          await toComputerPieces(await channel.seal({ op: 'signature', index: msg.index, signature: L.b64(await sign(L.unb64(msg.sha256))), algorithm: 'rsassa-pss-sha256' }));
          if (msg.index === seen.filter(o => o === 'sign').length - 1 && sign.last?.(msg.index)) await toComputerPieces(await channel.seal({ op: 'done' }));
        }
      }
    },
    async close() { this.closed = true; },
  };
  computerLink = new L.Link(transport);
  setTimeout(() => toComputerPieces(phonePublic), 0); // the phone speaks first: its key, in plain
  return { link: computerLink, seen, transport };
}

test('a whole conversation with a fake phone', async () => {
  const h = await L.Handshake.create('test-computer');
  const sign = async digest => digest.map(b => b ^ 0xff);
  sign.last = index => index === 1;
  const phone = await fakePhone(h, { sign });
  const session = await L.connect(phone.link, h);
  assert.strictEqual(session.phoneApp, 'FakePhone');
  assert.deepStrictEqual(await session.request({ title: 'T.pdf', pages: 1, origin: 'test', signatures: 2 }), new Uint8Array([1, 2, 3]));
  for (const i of [0, 1]) {
    const hash = new Uint8Array(32).fill(i);
    const { signature } = await session.sign(hash);
    assert.deepStrictEqual(signature, hash.map(b => b ^ 0xff));
  }
  await assert.rejects(session.sign(new Uint8Array(32)), e => e.code === 'bad_message');
  await session.finish();
  assert.ok(phone.transport.closed);
  assert.deepStrictEqual(phone.seen, ['hello', 'request', 'sign', 'sign']);
});

test('declined on the phone', async () => {
  const h = await L.Handshake.create('test-computer');
  const phone = await fakePhone(h, { decide: false });
  const session = await L.connect(phone.link, h);
  await assert.rejects(session.request({ title: 'T.pdf', pages: 1, origin: 'test', signatures: 1 }), e => e.code === 'declined');
});

test('a lost link fails the wait at once', async () => {
  const h = await L.Handshake.create('test-computer');
  const link = new L.Link({ pieceSize: 20, send: async () => {}, close: async () => {} });
  setTimeout(() => link.lost(), 0);
  await assert.rejects(L.connect(link, h), e => e.code === 'card_moved');
});
