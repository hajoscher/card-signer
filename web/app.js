/*
 * The demo page (mocks D1–D3): choose a PDF, scan the code with Card Signer, then connect, sign,
 * download. Everything happens in this browser; nothing is sent anywhere but to the phone.
 * Licence: EUPL-1.2.
 */
const CardSignerApp = (() => {
  'use strict';
  const L = CardSignerLink, Q = CardSignerQr, P = CardSignerPdf;
  const CODE_LIFETIME_MS = 120_000;
  const $ = sel => document.querySelector(sel);
  const esc = t => String(t).replace(/[&<>"']/g, c => `&#${c.charCodeAt(0)};`);
  const icon = id => `<svg aria-hidden="true"><use href="#i-${id}"/></svg>`;

  const STAMPS = [
    ['-1:bottom-right', 'Last page, bottom right'], ['-1:bottom-left', 'Last page, bottom left'],
    ['0:bottom-right', 'First page, bottom right'], ['0:top-right', 'First page, top right'],
    ['0:none', 'No visible stamp'],
  ];

  const state = { bluetooth: null, file: null, bytes: null, pages: 0, stamp: STAMPS[0][0], handshake: null, codeTimer: null, session: null, result: null };

  /** What went wrong, for the person: one sentence per error code. */
  function explain(e) {
    if (e instanceof L.LinkError) {
      return {
        declined: 'Declined on the phone. Nothing was signed.',
        wrong_pin: `The card refused the PIN${e.triesLeft !== null ? ` (${e.triesLeft} ${e.triesLeft === 1 ? 'try' : 'tries'} left)` : ''}. Nothing was signed.`,
        pin_locked: 'The signature PIN is locked. Only the card issuer can unlock it.',
        card_moved: 'The card moved away from the phone, or the phone was disconnected.',
        wrong_can: 'The card number (CAN) was not accepted.',
        no_signing_key: 'This card has no signing key Card Signer can use.',
        card_error: 'The card gave an unexpected answer.',
        timeout: 'The phone gave no answer in time.',
        bad_message: 'The phone and this page did not understand each other. Is Card Signer up to date?',
      }[e.code] || e.message;
    }
    if (e instanceof P.PdfError) {
      return {
        encrypted: 'This PDF is encrypted. Card Signer can sign only PDFs without a password.',
        unreadable: 'Card Signer could not read this PDF.',
        unsupported: `Card Signer can't sign this: ${e.message}.`,
        bad_signature: "The card's signature does not match its certificate. Nothing was saved.",
      }[e.code] || e.message;
    }
    if (e && e.name === 'NetworkError') return 'The connection to the phone failed. Keep the phone near, with Card Signer open, and try again.';
    return 'Something went wrong. Nothing was saved.';
  }

  // ── Screens ──
  function show(html) {
    $('#app').innerHTML = html;
  }

  function choose() {
    stopCode();
    state.file = state.bytes = state.result = null;
    if (!state.bluetooth) {
      const ua = navigator.userAgent;
      const linuxChrome = /Linux/.test(ua) && !/Android/.test(ua) && /Chrome\//.test(ua);
      const why = navigator.bluetooth ? 'This computer has no Bluetooth, or it is turned off.'
        : linuxChrome ? 'On Linux, Chrome has Web Bluetooth turned off. Turn on <b>chrome://flags/#enable-experimental-web-platform-features</b>, restart Chrome, and open this page again.'
          : 'To sign with your phone, open this page in <b>Chrome</b> or <b>Edge</b>. Firefox and Safari can’t use Bluetooth.';
      show(`<h1>Sign a PDF with your ID card</h1>
        <p>Your Android phone with Card Signer reads the card.</p>
        <div class="banner warn">${icon('info')}<span>${why}</span></div>`);
      return;
    }
    show(`<h1>Sign a PDF with your ID card</h1>
      <p>Your Android phone with Card Signer reads the card.</p>
      <label class="drop" id="drop">${icon('file')}<b>Choose a PDF</b> or drop it here
        <input type="file" id="pick" accept="application/pdf,.pdf"></label>
      <p class="fine">The PDF stays in this browser. Nothing is uploaded: this page has no server.</p>`);
    const drop = $('#drop');
    $('#pick').addEventListener('change', e => e.target.files[0] && open(e.target.files[0]));
    drop.addEventListener('dragover', e => { e.preventDefault(); drop.classList.add('over'); });
    drop.addEventListener('dragleave', () => drop.classList.remove('over'));
    drop.addEventListener('drop', e => { e.preventDefault(); drop.classList.remove('over'); const f = e.dataTransfer.files[0]; if (f) open(f); });
  }

  async function open(file) {
    let info;
    try {
      const bytes = new Uint8Array(await file.arrayBuffer());
      if (latinStart(bytes) !== '%PDF') throw new P.PdfError('unreadable');
      info = await P.inspect(bytes);
      Object.assign(state, { file, bytes, pages: info.pages });
    } catch (e) {
      return stopped(e, false);
    }
    await ready();
  }
  const latinStart = b => String.fromCharCode(...b.subarray(0, 4));

  async function newCode() {
    state.handshake = await L.Handshake.create(location.hostname || 'This computer');
    const box = $('#qr');
    if (box) box.innerHTML = Q.svg(state.handshake.qrText(), 'Code for Card Signer');
  }

  function stopCode() {
    clearInterval(state.codeTimer);
    state.codeTimer = null;
  }

  /** Step 1: the code alone. A new one every 2 minutes, until the person says it's scanned. */
  async function ready() {
    show(`<h1>${esc(state.file.name)} <span class="meta">· ${state.pages} ${state.pages === 1 ? 'page' : 'pages'}</span></h1>
      <label class="inline">Stamp: <select id="stamp">${STAMPS.map(([v, t]) => `<option value="${v}"${v === state.stamp ? ' selected' : ''}>${t}</option>`).join('')}</select></label>
      <div class="row">
        <div class="qr" id="qr"></div>
        <p>Open <b>Card Signer</b> on your phone and scan this code.</p>
      </div>
      <div class="buttons"><button class="primary" id="scanned">I’ve scanned it</button>
        <button class="text" id="other">Choose another PDF</button></div>`);
    $('#stamp').addEventListener('change', e => { state.stamp = e.target.value; });
    $('#scanned').addEventListener('click', connectStep);
    $('#other').addEventListener('click', choose);
    await newCode();
    stopCode();
    state.codeTimer = setInterval(newCode, CODE_LIFETIME_MS); // a code is good for 2 minutes
  }

  /** Step 2: the phone has the code and waits; the browser's chooser finds it by that code. */
  function connectStep() {
    stopCode(); // the phone holds this code now: a new one would not find it
    show(`<h1>${esc(state.file.name)} <span class="meta">· ${state.pages} ${state.pages === 1 ? 'page' : 'pages'}</span></h1>
      <p>Your phone is waiting for this computer. Keep Card Signer open.</p>
      <p>The browser then lists one device, perhaps as “Unknown or unsupported device”: pick it and press <b>Pair</b>.</p>
      <div class="buttons"><button class="primary" id="connect">Connect to my phone</button>
        <button class="text" id="again">Show the code again</button></div>`);
    $('#connect').addEventListener('click', run);
    $('#again').addEventListener('click', ready);
  }

  function progress(steps, now) {
    show(`<h1>Sign ${esc(state.file.name)}</h1>
      <ul class="steps">${steps.map(s => `<li>${icon('check')}${esc(s)}</li>`).join('')}${now ? `<li class="now">${esc(now)}</li>` : ''}</ul>
      ${now && steps.length === 1 ? '<p>Check the document on your phone, then type your card number (CAN) and PIN, and hold the card to the phone.</p>' : ''}
      ${now && steps.length === 2 ? '<p>Keep the card still on the phone.</p>' : ''}
      <div class="buttons"><button class="text" id="cancel">Cancel</button></div>`);
    $('#cancel').addEventListener('click', cancel);
  }

  async function run() {
    stopCode();
    const handshake = state.handshake;
    let link;
    try {
      link = await L.bluetooth(handshake); // the browser's chooser
    } catch (e) {
      if (e && e.name === 'NotFoundError') return connectStep(); // the chooser was closed: the phone still waits
      return stopped(e);
    }
    try {
      progress([], 'Connecting…');
      const session = state.session = await L.connect(link, handshake);
      progress(['Phone connected'], 'Waiting for your card…');
      const [pageIndex, corner] = state.stamp.split(':');
      const certificate = await session.request({ title: state.file.name.slice(0, 120), pages: state.pages, origin: location.hostname || 'this computer', signatures: 1 });
      const issuer = P.certificateParts(certificate).issuerName || 'the card issuer';
      progress(['Phone connected', `Certificate from ${issuer}`], 'Signing…');
      const when = new Date();
      const result = await P.sign(state.bytes, {
        certificate, when, page: Number(pageIndex), corner: corner === 'none' ? null : corner,
        signHash: hash => session.sign(hash),
      });
      await session.finish().catch(() => {}); // the signature is made; a missed "done" changes nothing
      state.session = null;
      done(result, issuer, when);
    } catch (e) {
      if (state.cancelled) { state.cancelled = false; return; } // Cancel closed the link: its screen is up already
      if (state.session) await state.session.abort(e instanceof L.LinkError ? e.code : 'bad_message');
      else await link.transport.close();
      state.session = null;
      stopped(e);
    }
  }

  async function cancel() {
    const s = state.session;
    state.session = null;
    state.cancelled = true;
    ready();
    if (s) await s.abort('declined');
  }

  function done(result, issuer, when) {
    const name = state.file.name.replace(/\.pdf$/i, '') + ' (signed).pdf';
    const url = URL.createObjectURL(new Blob([result.pdf], { type: 'application/pdf' }));
    show(`<div class="banner ok">${icon('check')}<span><b>Signed with your card.</b></span></div>
      <div class="rows">
        <div><span>File</span><span>${esc(name)}</span></div>
        <div><span>Certificate from</span><span>${esc(issuer)}</span></div>
        <div><span>Time</span><span>${when.toLocaleString([], { dateStyle: 'medium', timeStyle: 'short' })}, this computer’s clock</span></div>
      </div>
      <div class="buttons"><a class="button primary" id="download" download="${esc(name)}" href="${url}">Download</a>
        <button class="text" id="again">Sign another</button></div>
      <p class="fine">No timestamp: this page works without a server, so the signing time comes from this computer’s clock. To add another signature, sign the downloaded file again.</p>`);
    $('#again').addEventListener('click', () => { URL.revokeObjectURL(url); choose(); });
  }

  function stopped(e, retry = true) {
    show(`<div class="banner bad">${icon('alert')}<span><b>Stopped.</b> ${esc(explain(e))}</span></div>
      ${e instanceof L.LinkError && e.code === 'wrong_pin' ? '<p>Each failed try counts on the card. Check the PIN before trying again.</p>' : ''}
      <div class="buttons">${retry && state.file ? '<button class="primary" id="retry">Try again</button>' : ''}<button class="text" id="back">${retry && state.file ? 'Cancel' : 'Choose a PDF'}</button></div>`);
    $('#retry')?.addEventListener('click', ready);
    $('#back').addEventListener('click', choose);
  }

  async function start() {
    state.bluetooth = await L.hasBluetooth();
    choose();
  }

  if (typeof document !== 'undefined') start();
  return { explain, state, show, choose, ready, connectStep, progress, done, stopped };
})();
