/*
 * The computer's side of the Card Signer protocol, for a web page (WebCrypto, Web Bluetooth).
 * The protocol is docs/PROTOCOL.md; tests/link.test.js checks this against its fixed test
 * values in tests/phone_link_vectors.json, which the phone's tests use too.
 *
 * - the QR code's text: this page's one-time P-256 key, a 16-byte secret, the computer's name
 * - the UUID the phone advertises, made from the secret
 * - the handshake (ECDH P-256, HKDF-SHA256) and the messages (AES-256-GCM, a counter as nonce)
 * - framing: a 2-byte length, then the message, cut into pieces
 * - the conversation: hello, request, certificate, sign, signature, done
 * - bluetooth(): the link over Web Bluetooth
 *
 * A classic script (no modules), so the page also works opened from a file. Nothing is logged.
 * Licence: EUPL-1.2.
 */
const CardSignerLink = (() => {
  'use strict';
  const subtle = globalThis.crypto.subtle;
  const PREFIX = 'CARDSIGN1:';
  const VERSION = 1;
  const MAX_NAME = 32;
  const SERVICE = 'acfb1872-a94c-42c2-9f76-b3eee2e944ac';
  const TO_PHONE = '90e1d2f2-7e2b-47e6-96ad-288d317bc360';
  const TO_COMPUTER = '07345a7a-6d10-4787-b04a-0edb6f074530';
  const WAIT_HELLO = 30_000, WAIT_CERTIFICATE = 300_000, WAIT_SIGNATURE = 60_000;
  const ERRORS = new Set(['declined', 'wrong_pin', 'pin_locked', 'card_moved', 'wrong_can', 'no_signing_key', 'card_error', 'timeout', 'bad_message']);
  const enc = new TextEncoder(), dec = new TextDecoder();

  class LinkError extends Error {
    constructor(code, detail = '', triesLeft = null) {
      super(detail ? `${code}: ${detail}` : code);
      this.code = code;
      this.triesLeft = triesLeft;
    }
  }

  // ── Bytes ──
  const concat = (...parts) => {
    const out = new Uint8Array(parts.reduce((n, p) => n + p.length, 0));
    let i = 0;
    for (const p of parts) { out.set(p, i); i += p.length; }
    return out;
  };
  const b64 = bytes => btoa(String.fromCharCode(...bytes));
  const unb64 = text => {
    if (typeof text !== 'string') throw new LinkError('bad_message', 'not base64');
    try { return Uint8Array.from(atob(text), c => c.charCodeAt(0)); } catch { throw new LinkError('bad_message', 'not base64'); }
  };
  const b64url = bytes => b64(bytes).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
  const unb64url = text => unb64(text.replace(/-/g, '+').replace(/_/g, '/') + '='.repeat((4 - text.length % 4) % 4));
  const hex = bytes => Array.from(bytes, b => b.toString(16).padStart(2, '0')).join('');

  // ── Keys ──
  async function hkdf(ikm, salt, info, length) {
    const key = await subtle.importKey('raw', ikm, 'HKDF', false, ['deriveBits']);
    return new Uint8Array(await subtle.deriveBits({ name: 'HKDF', hash: 'SHA-256', salt, info }, key, length * 8));
  }

  /** The UUID the phone advertises: new each session, known only to who saw the code. */
  async function advertUuid(secret) {
    const b = await hkdf(secret, new Uint8Array(0), enc.encode('cardsign adv'), 16);
    b[6] = (b[6] & 0x0f) | 0x40;
    b[8] = (b[8] & 0x3f) | 0x80;
    const h = hex(b);
    return `${h.slice(0, 8)}-${h.slice(8, 12)}-${h.slice(12, 16)}-${h.slice(16, 20)}-${h.slice(20)}`;
  }

  async function sessionKeys(shared, secret, computerKey, phoneKey) {
    const k = await hkdf(shared, secret, concat(enc.encode('cardsign v1'), computerKey, phoneKey), 64);
    return [k.slice(0, 32), k.slice(32)];
  }

  /** AES-256-GCM, one key and one counter per direction; the counter is the nonce. */
  class Channel {
    static async create(sendKey, receiveKey, sendDir, receiveDir) {
      const c = new Channel();
      c.send = await subtle.importKey('raw', sendKey, 'AES-GCM', false, ['encrypt']);
      c.receive = await subtle.importKey('raw', receiveKey, 'AES-GCM', false, ['decrypt']);
      c.sendDir = enc.encode(sendDir);
      c.receiveDir = enc.encode(receiveDir);
      c.sent = 0;
      c.received = 0;
      return c;
    }

    static nonce(n) {
      const iv = new Uint8Array(12);
      new DataView(iv.buffer).setUint32(8, n);
      return iv;
    }

    async seal(message) {
      const iv = Channel.nonce(this.sent++);
      return new Uint8Array(await subtle.encrypt({ name: 'AES-GCM', iv, additionalData: this.sendDir }, this.send, enc.encode(JSON.stringify(message))));
    }

    async open(data) {
      let plain;
      try {
        plain = await subtle.decrypt({ name: 'AES-GCM', iv: Channel.nonce(this.received), additionalData: this.receiveDir }, this.receive, data);
      } catch {
        throw new LinkError('bad_message', "a message that doesn't decrypt");
      }
      this.received++;
      let message;
      try { message = JSON.parse(dec.decode(plain)); } catch { throw new LinkError('bad_message', 'not JSON'); }
      if (!message || typeof message !== 'object' || typeof message.op !== 'string') throw new LinkError('bad_message', 'no op');
      return message;
    }
  }

  /** This page's half: makes the QR code, then turns the phone's key into a channel. */
  class Handshake {
    /** [name]: what the phone shows for this computer. [keyPair], [secret]: for the tests only. */
    static async create(name, keyPair = null, secret = null) {
      const h = new Handshake();
      h.keys = keyPair || await subtle.generateKey({ name: 'ECDH', namedCurve: 'P-256' }, false, ['deriveBits']);
      h.publicKey = new Uint8Array(await subtle.exportKey('raw', h.keys.publicKey));
      h.secret = secret || globalThis.crypto.getRandomValues(new Uint8Array(16));
      h.name = String(name).slice(0, MAX_NAME) || 'This computer';
      h.advertised = await advertUuid(h.secret);
      return h;
    }

    qrText() {
      return `${PREFIX}${b64url(concat(this.publicKey, this.secret))}:${encodeURIComponent(this.name)}`;
    }

    async accept(phoneKey) {
      if (phoneKey.length !== 65 || phoneKey[0] !== 4) throw new LinkError('bad_message', 'not an uncompressed P-256 key');
      let phone;
      try {
        phone = await subtle.importKey('raw', phoneKey, { name: 'ECDH', namedCurve: 'P-256' }, false, []);
      } catch {
        throw new LinkError('bad_message', 'not a P-256 key');
      }
      const shared = new Uint8Array(await subtle.deriveBits({ name: 'ECDH', public: phone }, this.keys.privateKey, 256));
      const [toPhone, toComputer] = await sessionKeys(shared, this.secret, this.publicKey, phoneKey);
      return Channel.create(toPhone, toComputer, 'c', 'p');
    }
  }

  // ── Framing ──
  function frame(message, piece) {
    if (message.length > 0xffff) throw new LinkError('bad_message', 'message too long');
    const data = concat(new Uint8Array([message.length >> 8, message.length & 0xff]), message);
    const out = [];
    for (let i = 0; i < data.length; i += piece) out.push(data.slice(i, i + piece));
    return out;
  }

  class Reassembler {
    constructor() { this.buffer = new Uint8Array(0); }

    /** The messages that [piece] completes (none, one, or several). */
    feed(piece) {
      this.buffer = concat(this.buffer, piece);
      const out = [];
      while (this.buffer.length >= 2) {
        const n = (this.buffer[0] << 8) | this.buffer[1];
        if (this.buffer.length < 2 + n) break;
        out.push(this.buffer.slice(2, 2 + n));
        this.buffer = this.buffer.slice(2 + n);
      }
      return out;
    }
  }

  /**
   * Whole messages over a transport: { pieceSize, send(piece) → Promise, close() }, which calls
   * link.piece(bytes) for each piece from the phone and link.lost(error) when it goes away.
   */
  class Link {
    constructor(transport) {
      this.transport = transport;
      this.reassembler = new Reassembler();
      this.ready = [];
      this.waiting = null;
      this.failure = null;
    }

    piece(bytes) {
      this.ready.push(...this.reassembler.feed(bytes));
      this.wake();
    }

    lost(error) {
      this.failure = this.failure || error || new LinkError('card_moved', 'the phone was disconnected');
      this.wake();
    }

    wake() {
      if (this.waiting && (this.ready.length || this.failure)) {
        const w = this.waiting;
        this.waiting = null;
        w();
      }
    }

    async send(message) {
      if (this.failure) throw this.failure;
      for (const p of frame(message, this.transport.pieceSize)) await this.transport.send(p);
    }

    receive(timeoutMs) {
      return new Promise((resolve, reject) => {
        const timer = setTimeout(() => { this.waiting = null; reject(new LinkError('timeout', `nothing for ${timeoutMs / 1000} s`)); }, timeoutMs);
        const take = () => {
          clearTimeout(timer);
          if (this.ready.length) resolve(this.ready.shift());
          else reject(this.failure);
        };
        if (this.ready.length || this.failure) take(); else this.waiting = take;
      });
    }
  }

  /** After the handshake: one request, its certificate, then one signature per hash. */
  class Session {
    constructor(link, channel, phoneApp) {
      Object.assign(this, { link, channel, phoneApp, wanted: 0, certificate: null, next: 0 });
    }

    async sendMessage(message) { await this.link.send(await this.channel.seal(message)); }

    async receiveMessage(timeoutMs, ...ops) {
      const message = await this.channel.open(await this.link.receive(timeoutMs));
      if (message.op === 'error') {
        const code = ERRORS.has(message.error) ? message.error : 'bad_message';
        throw new LinkError(code, 'from the phone', Number.isInteger(message.tries_left) ? message.tries_left : null);
      }
      if (!ops.includes(message.op)) throw new LinkError('bad_message', `expected ${ops.join('/')}, got ${message.op}`);
      return message;
    }

    /** Asks the person to sign; resolves to the signing certificate (DER) once the card was read. */
    async request({ title, pages, origin, signatures }) {
      if (!(signatures >= 1 && signatures <= 20)) throw new RangeError('1 to 20 signatures');
      await this.sendMessage({ op: 'request', title, pages, from: origin, signatures });
      const answer = await this.receiveMessage(WAIT_CERTIFICATE, 'certificate', 'declined');
      if (answer.op === 'declined') throw new LinkError('declined', 'on the phone');
      this.certificate = unb64(answer.cert);
      this.wanted = signatures;
      return this.certificate;
    }

    /**
     * The next signature over a 32-byte SHA-256 hash. Not checked here: WebCrypto verifies over
     * the data, not a hash, so the caller (pdf-sign.js) checks it against the signed data.
     */
    async sign(sha256) {
      if (!this.certificate || this.next >= this.wanted) throw new LinkError('bad_message', 'no signature left in this request');
      if (sha256.length !== 32) throw new RangeError('a SHA-256 hash has 32 bytes');
      const index = this.next;
      await this.sendMessage({ op: 'sign', index, sha256: b64(sha256) });
      const answer = await this.receiveMessage(WAIT_SIGNATURE, 'signature');
      if (answer.index !== index) throw new LinkError('bad_message', `signature ${answer.index} for hash ${index}`);
      this.next++;
      return { signature: unb64(answer.signature), algorithm: answer.algorithm };
    }

    async finish() {
      await this.receiveMessage(WAIT_HELLO, 'done');
      await this.link.transport.close();
    }

    /** Tells the phone why this page stops (best effort), then closes. */
    async abort(code) {
      try { await this.sendMessage({ op: 'error', error: ERRORS.has(code) ? code : 'bad_message' }); } catch { /* gone already */ }
      await this.link.transport.close();
    }
  }

  /** The handshake from this page's side, once the transport is connected to the phone. */
  async function connect(link, handshake) {
    const phoneKey = await link.receive(WAIT_HELLO); // in plain, the only message that is
    const channel = await handshake.accept(phoneKey);
    await link.send(await channel.seal({ op: 'hello', v: VERSION, name: handshake.name }));
    const hello = await channel.open(await link.receive(WAIT_HELLO));
    if (hello.op !== 'hello' || hello.v !== VERSION) throw new LinkError('bad_message', 'no hello from the phone');
    return new Session(link, channel, String(hello.app || ''));
  }

  // ── Web Bluetooth ──
  const hasBluetooth = async () => !!(globalThis.navigator?.bluetooth) && await navigator.bluetooth.getAvailability().catch(() => false);

  /**
   * Opens the browser's chooser for the phone that scanned [handshake]'s code (call it from a
   * click), connects, and returns a Link ready for connect(). Older Card Signer versions serve
   * the advertised UUID as their service; that is tried when the fixed one isn't there.
   */
  async function bluetooth(handshake) {
    const device = await navigator.bluetooth.requestDevice({
      filters: [{ services: [handshake.advertised] }],
      optionalServices: [SERVICE, handshake.advertised],
    });
    const gatt = await device.gatt.connect();
    let service;
    try { service = await gatt.getPrimaryService(SERVICE); } catch { service = await gatt.getPrimaryService(handshake.advertised); }
    const toPhone = await service.getCharacteristic(TO_PHONE);
    const toComputer = await service.getCharacteristic(TO_COMPUTER);
    let writes = Promise.resolve();
    const transport = {
      pieceSize: 512, // the browser makes a long write of anything larger than a packet
      send: piece => (writes = writes.then(() => toPhone.writeValueWithResponse(piece))),
      close: async () => { try { device.gatt.disconnect(); } catch { /* already */ } },
    };
    const link = new Link(transport);
    toComputer.addEventListener('characteristicvaluechanged', e => link.piece(new Uint8Array(e.target.value.buffer.slice(0))));
    device.addEventListener('gattserverdisconnected', () => link.lost());
    await toComputer.startNotifications(); // the phone speaks first (its key) once this is on
    return link;
  }

  return { PREFIX, VERSION, SERVICE, TO_PHONE, TO_COMPUTER, LinkError, Handshake, Channel, Link, Session, connect, frame, Reassembler, advertUuid, sessionKeys, hasBluetooth, bluetooth, b64, unb64, b64url, unb64url, hex, concat };
})();
if (typeof module === 'object') module.exports = CardSignerLink;
