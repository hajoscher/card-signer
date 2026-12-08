/*
 * The demo page (mocks D1–D3): choose a PDF, then on one screen: place the stamp on its page
 * (pdf.js draws it), OK, scan the code with Card Signer while the browser's list looks for the
 * phone, sign, and see and download the signed PDF. Everything happens in this browser; nothing
 * is sent anywhere but to the phone.
 * Licence: EUPL-1.2.
 */
const CardSignerApp = (() => {
  'use strict';
  const L = CardSignerLink, Q = CardSignerQr, P = CardSignerPdf;
  const CODE_LIFETIME_MS = 120_000;
  // Card Signer's demo key (CAN 000000; app/src/main/assets, tools/make-demo-key.sh): its certificate's SHA-256.
  const DEMO_CERTIFICATE = '77e31732321fb4ca2686f6994f32a5869c64f3fc3fd6e7a24296d9be8e9df994';
  const isDemo = async certificate => [...new Uint8Array(await crypto.subtle.digest('SHA-256', certificate))]
    .map(b => b.toString(16).padStart(2, '0')).join('') === DEMO_CERTIFICATE;
  const $ = sel => document.querySelector(sel);
  const esc = t => String(t).replace(/[&<>"']/g, c => `&#${c.charCodeAt(0)};`);
  const icon = id => `<svg aria-hidden="true"><use href="#i-${id}"/></svg>`;

  // The stamp, in PDF points as seen on the page: pdf-sign.js shrinks its text to fit.
  const STAMP = { w: 210, h: 54, margin: 36, minW: 72, minH: 24 };
  const SHEET = { w: 340, h: 440 }; // the preview's frame, in CSS pixels: every page fits inside

  const state = {
    bluetooth: null, file: null, bytes: null, pages: 0, fields: [], handshake: null, codeAt: 0, session: null,
    phase: 'place', // 'place': the box can move; 'scan', 'sign': it's fixed; 'done': the signed PDF is shown
    attempt: 0,     // each OK or Connect: a chooser that answers after the person went back is ignored
    pdf: null,      // pdf.js document, or null when the preview can't be drawn
    view: 0,        // the page shown
    viewport: null, // pdf.js viewport of the page shown
    place: null,    // { field } | { page, rect: [x0, y0, x1, y1] in user space } | { page: -1, corner } | null: no visible stamp
    render: 0,
  };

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
  function show(html, wide = false) {
    state.render++; // a page still being drawn for the last screen is dropped
    $('#app').innerHTML = html;
    $('#app').classList.toggle('wide', wide);
  }

  function choose() {
    state.attempt++;
    if (state.pdf) state.pdf.loadingTask.destroy(); // frees the worker's copy
    state.file = state.bytes = state.pdf = state.viewport = state.handshake = null;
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
      Object.assign(state, { file, bytes, pages: info.pages, fields: info.fields });
    } catch (e) {
      return stopped(e);
    }
    state.pdf = await loadPreview(state.bytes);
    state.place = await defaultPlace();
    state.view = state.place && state.place.page >= 0 ? state.place.page : state.place?.field ? fieldNamed(state.place.field).page : state.pages - 1;
    work();
  }

  // ── The preview (pdf.js, only to draw pages) ──
  let pdfjs = null;
  const loadScript = src => new Promise((resolve, reject) => {
    const el = Object.assign(document.createElement('script'), { src, onload: resolve, onerror: () => reject(new Error(`${src} not loaded`)) });
    document.head.append(el);
  });
  async function loadPreview(bytes) {
    try {
      if (!pdfjs) {
        // Classic scripts (vendor/pdfjs/classic.py), so the page also works opened as a file. There
        // Chrome allows no workers from files: with the worker script loaded here, pdf.js runs it
        // on the page. Served over HTTPS or from localhost, it runs in a worker of its own.
        const asFile = location.protocol === 'file:';
        if (asFile) await loadScript('vendor/pdfjs/pdf.worker.min.js');
        await loadScript('vendor/pdfjs/pdf.min.js');
        pdfjs = globalThis.pdfjsLib;
        if (!asFile) pdfjs.GlobalWorkerOptions.workerSrc = new URL('vendor/pdfjs/pdf.worker.min.js', document.baseURI).href;
      }
      // pdf.js takes the buffer over: give it a copy. No fonts or decoders are fetched (the page allows no requests).
      return await pdfjs.getDocument({ data: bytes.slice(), isEvalSupported: false, enableXfa: false }).promise;
    } catch (e) {
      console.warn('No preview:', e);
      return null;
    }
  }

  const fieldNamed = name => state.fields.find(f => f.name === name);

  /** The form's first empty signature field; else the bottom right of the last page as seen. */
  async function defaultPlace() {
    if (state.fields.length) return { field: state.fields[0].name };
    if (!state.pdf) return { page: -1, corner: 'bottom-right' };
    const last = state.pages - 1;
    const vp = (await state.pdf.getPage(last + 1)).getViewport({ scale: 1 });
    const x1 = vp.width - STAMP.margin, y1 = vp.height - STAMP.margin;
    return { page: last, rect: toPdf(vp, [x1 - STAMP.w, y1 - STAMP.h, x1, y1]) };
  }

  /** A box on screen (x0, y0, x1, y1 in viewport pixels) in user space, and back. */
  const order = ([a, b, c, d]) => [Math.min(a, c), Math.min(b, d), Math.max(a, c), Math.max(b, d)];
  const toPdf = (vp, [a, b, c, d]) => order([...vp.convertToPdfPoint(a, b), ...vp.convertToPdfPoint(c, d)]).map(v => Math.round(v * 100) / 100);
  const toView = (vp, [a, b, c, d]) => order([...vp.convertToViewportPoint(a, b), ...vp.convertToViewportPoint(c, d)]);

  async function drawPage() {
    const sheet = $('#sheet');
    if (!sheet) return;
    if (!state.pdf) { hint(); return; }
    const token = ++state.render;
    const page = await state.pdf.getPage(state.view + 1);
    if (token !== state.render || !$('#sheet')) return;
    const base = page.getViewport({ scale: 1 });
    const viewport = page.getViewport({ scale: Math.min(SHEET.w / base.width, SHEET.h / base.height) });
    const dpr = window.devicePixelRatio || 1;
    const canvas = document.createElement('canvas');
    canvas.width = Math.floor(viewport.width * dpr);
    canvas.height = Math.floor(viewport.height * dpr);
    canvas.style.width = `${viewport.width}px`;
    canvas.style.height = `${viewport.height}px`;
    try {
      // Every annotation's appearance, signatures included: the page as it prints.
      await page.render({ canvas, viewport, annotationMode: pdfjs.AnnotationMode.ENABLE, transform: dpr === 1 ? null : [dpr, 0, 0, dpr, 0, 0] }).promise;
    } catch (e) {
      console.warn('Page not drawn:', e);
    }
    if (token !== state.render || !$('#sheet')) return;
    state.viewport = viewport;
    const stage = $('#stage');
    stage.style.width = canvas.style.width;
    stage.style.height = canvas.style.height;
    stage.querySelector('canvas')?.remove();
    stage.prepend(canvas);
    $('#pageno').textContent = `Page ${state.view + 1} of ${state.pages}`;
    $('#prev').disabled = state.view === 0;
    $('#next').disabled = state.view === state.pages - 1;
    drawBoxes();
  }

  /** Where the stamp is on the page shown: { rect (viewport px), field } or null. */
  function shownPlace() {
    const p = state.place;
    if (!p || !state.viewport) return null;
    if (p.field) {
      const f = fieldNamed(p.field);
      return f.page === state.view ? { rect: toView(state.viewport, f.rect), field: f } : null;
    }
    return p.rect && p.page === state.view ? { rect: toView(state.viewport, p.rect), field: null } : null;
  }

  /** The stamp's text as pdf-sign.js draws it: 8 pt in, the longest line sets the size (5–9 pt). */
  function stampText(rect) {
    const lines = ['Signed by (the name on your card)', `Date: ${new Date().toISOString().slice(0, 16).replace('T', ' ')} UTC`, 'Signed with Card Signer'];
    const scale = state.viewport.scale, wPt = (rect[2] - rect[0]) / scale;
    const size = Math.max(5, Math.min(9, Math.floor((wPt - 16) / (0.56 * lines[0].length) * 10) / 10));
    // Drawn in points, then scaled: browsers won't draw text below a few pixels.
    return `<span class="lines" style="font-size:${size}px;left:${8 * scale}px;top:${(17 - size) * scale}px;width:${wPt - 12}px;transform:scale(${scale})">${lines.map(esc).join('<br>')}</span>`;
  }

  function drawBoxes() {
    const layer = $('#boxes');
    if (!layer || !state.viewport) return;
    const shown = state.phase === 'done' ? null : shownPlace(), fixed = state.phase !== 'place';
    $('#stage').classList.toggle('fixed', fixed);
    const others = fixed ? [] : state.fields.filter(f => f.page === state.view && !(shown && shown.field === f));
    layer.innerHTML = others.map(f => {
      const [x0, y0, x1, y1] = toView(state.viewport, f.rect);
      return `<button class="field" data-field="${esc(f.name)}" style="left:${x0}px;top:${y0}px;width:${x1 - x0}px;height:${y1 - y0}px" title="Sign here instead">${esc(f.name)}</button>`;
    }).join('') + (shown ? `<div class="stamp${shown.field ? ' in-field' : ''}${fixed ? ' fixed' : ''}" id="stamp" ${fixed ? '' : 'tabindex="0" '}role="group" aria-label="${fixed ? 'Your signature stamp' : 'Your signature stamp. Arrow keys move it, Delete removes it.'}"
        style="left:${shown.rect[0]}px;top:${shown.rect[1]}px;width:${shown.rect[2] - shown.rect[0]}px;height:${shown.rect[3] - shown.rect[1]}px">
        ${stampText(shown.rect)}
        ${fixed ? '' : `<button class="bin" id="bin" title="No visible stamp" aria-label="No visible stamp"><svg aria-hidden="true"><use href="#i-trash"/></svg></button>
        ${shown.field ? '' : ['tl', 'tr', 'bl', 'br'].map(c => `<b class="hd ${c}" data-corner="${c}"></b>`).join('')}`}
      </div>` : '');
    layer.querySelectorAll('.field').forEach(b => b.addEventListener('click', e => {
      e.stopPropagation();
      state.place = { field: b.dataset.field };
      drawBoxes();
    }));
    const stamp = $('#stamp');
    if (stamp && !fixed) {
      $('#bin').addEventListener('pointerdown', e => e.stopPropagation());
      $('#bin').addEventListener('click', e => { e.stopPropagation(); state.place = null; drawBoxes(); });
      stamp.addEventListener('pointerdown', startDrag);
      stamp.addEventListener('keydown', keyMove);
    }
    hint();
  }

  function hint() {
    const el = $('#hint');
    if (!el) return;
    const p = state.place, shown = shownPlace();
    const fieldsHere = state.fields.length;
    const onPage = p ? (p.field ? fieldNamed(p.field)?.page : p.page) + 1 : 0;
    if (state.phase === 'done') { el.textContent = 'The signed PDF, as you download it.'; return; }
    if (state.phase !== 'place') {
      el.textContent = !p ? 'No visible stamp: the signature is in the file only.' : shown ? 'Your signature goes here.' : onPage > 0 ? `Your signature goes on page ${onPage}.` : 'Your signature goes at the bottom right of the last page.';
      return;
    }
    el.textContent = !state.pdf
      ? (p && p.field ? `No preview in this browser. The signature goes in the form’s field “${p.field}”.` : 'No preview in this browser. The stamp goes at the bottom right of the last page.')
      : !p ? 'No visible stamp: the signature is in the file only. Click the page to place one.'
        : !shown ? `Your stamp is on page ${onPage}. Click this page to move it here.`
          : shown.field ? (fieldsHere > 1 ? `This PDF has signature fields. The signature goes in “${shown.field.name}”; click another to use it.` : `The signature goes in the form’s field “${shown.field.name}”. Drag it to place it elsewhere.`)
            : 'Drag the box to move it, pull a corner to resize it.';
  }

  /** A click on the page itself: put the stamp there, when it isn't on this page already. */
  function pageClick(e) {
    if (state.phase !== 'place' || !state.viewport || shownPlace() || e.target.closest('.field, .stamp')) return;
    const r = $('#stage').getBoundingClientRect(), scale = state.viewport.scale;
    const w = STAMP.w * scale, h = STAMP.h * scale;
    const x = Math.min(Math.max(e.clientX - r.left - w / 2, 0), r.width - w);
    const y = Math.min(Math.max(e.clientY - r.top - h / 2, 0), r.height - h);
    state.place = { page: state.view, rect: toPdf(state.viewport, [x, y, x + w, y + h]) };
    drawBoxes();
  }

  /** Moving (from anywhere on the box) or resizing (from a corner); a field's box becomes a box of its own. */
  function startDrag(e) {
    if (e.button !== 0) return;
    const stamp = e.currentTarget, shown = shownPlace();
    if (!shown) return;
    e.preventDefault();
    stamp.focus();
    stamp.setPointerCapture(e.pointerId);
    const corner = e.target.dataset.corner || null;
    const start = shown.rect.slice(), sx = e.clientX, sy = e.clientY;
    const W = state.viewport.width, H = state.viewport.height, scale = state.viewport.scale;
    const minW = STAMP.minW * scale, minH = STAMP.minH * scale;
    let rect = start, moved = false;
    const move = ev => {
      const dx = ev.clientX - sx, dy = ev.clientY - sy;
      if (!moved && Math.abs(dx) + Math.abs(dy) < 3) return;
      moved = true;
      let [x0, y0, x1, y1] = start;
      if (!corner) {
        const w = x1 - x0, h = y1 - y0;
        x0 = Math.min(Math.max(x0 + dx, 0), W - w); y0 = Math.min(Math.max(y0 + dy, 0), H - h);
        x1 = x0 + w; y1 = y0 + h;
      } else {
        if (corner[1] === 'l') x0 = Math.min(Math.max(x0 + dx, 0), x1 - minW); else x1 = Math.max(Math.min(x1 + dx, W), x0 + minW);
        if (corner[0] === 't') y0 = Math.min(Math.max(y0 + dy, 0), y1 - minH); else y1 = Math.max(Math.min(y1 + dy, H), y0 + minH);
      }
      rect = [x0, y0, x1, y1];
      Object.assign(stamp.style, { left: `${x0}px`, top: `${y0}px`, width: `${x1 - x0}px`, height: `${y1 - y0}px` });
      stamp.querySelector('.lines').outerHTML = stampText(rect);
    };
    const end = () => {
      stamp.removeEventListener('pointermove', move);
      stamp.removeEventListener('pointerup', end);
      stamp.removeEventListener('pointercancel', end);
      if (!moved) return;
      state.place = { page: state.view, rect: toPdf(state.viewport, rect) };
      drawBoxes();
      $('#stamp')?.focus();
    };
    stamp.addEventListener('pointermove', move);
    stamp.addEventListener('pointerup', end);
    stamp.addEventListener('pointercancel', end);
  }

  function keyMove(e) {
    const shown = shownPlace();
    if (!shown) return;
    if (e.key === 'Delete' || e.key === 'Backspace') { e.preventDefault(); state.place = null; drawBoxes(); return; }
    const d = { ArrowLeft: [-1, 0], ArrowRight: [1, 0], ArrowUp: [0, -1], ArrowDown: [0, 1] }[e.key];
    if (!d) return;
    e.preventDefault();
    const step = e.shiftKey ? 10 : 2;
    const [x0, y0, x1, y1] = shown.rect, w = x1 - x0, h = y1 - y0;
    const x = Math.min(Math.max(x0 + d[0] * step, 0), state.viewport.width - w);
    const y = Math.min(Math.max(y0 + d[1] * step, 0), state.viewport.height - h);
    state.place = { page: state.view, rect: toPdf(state.viewport, [x, y, x + w, y + h]) };
    drawBoxes();
    $('#stamp')?.focus();
  }

  function turnPage(by) {
    const to = state.view + by;
    if (to < 0 || to >= state.pages) return;
    state.view = to;
    drawPage();
  }
  const latinStart = b => String.fromCharCode(...b.subarray(0, 4));

  async function newCode() {
    state.handshake = await L.Handshake.create(location.hostname || 'This computer');
    state.codeAt = Date.now();
  }

  // ── One screen: the PDF on the left, the steps on the right ──
  const title = () => `<h1>${esc(state.file.name)} <span class="meta">· ${state.pages} ${state.pages === 1 ? 'page' : 'pages'}</span></h1>`;

  function work() {
    show(`${title()}
      <div class="split">
        <div class="viewer">
          ${state.pdf ? `<div class="pager"><button id="prev" aria-label="Previous page">${icon('back')}</button><span id="pageno">Page ${state.view + 1} of ${state.pages}</span><button id="next" aria-label="Next page">${icon('next')}</button></div>
          <div class="sheet" id="sheet"><div class="stage" id="stage"><div class="boxes" id="boxes"></div></div></div>` : '<div id="sheet"></div>'}
          <p class="hint" id="hint" aria-live="polite"></p>
        </div>
        <div class="side" id="side" aria-live="polite"></div>
      </div>`, true);
    if (state.pdf) {
      $('#prev').addEventListener('click', () => turnPage(-1));
      $('#next').addEventListener('click', () => turnPage(1));
      $('#stage').addEventListener('click', pageClick);
    }
    drawPage();
    placeStep();
  }

  function side(html) {
    $('#side').innerHTML = html;
  }

  /** 1: place the signature, then OK. */
  function placeStep() {
    state.phase = 'place';
    state.attempt++;
    drawBoxes();
    hint();
    side(`<p class="step"><span>1</span>Place your signature</p>
      <p>Drag the box where your signature should go${state.fields.length ? ', or click one of the form’s fields' : ''}. The bin on the box leaves the signature out of sight.</p>
      <div class="buttons"><button class="primary" id="ok">OK</button><button class="text" id="other">Choose another PDF</button></div>`);
    $('#ok').addEventListener('click', ok);
    $('#other').addEventListener('click', choose);
  }

  /** OK: the box is fixed, the code appears, and the browser's list starts looking for the phone (this click opens it). */
  async function ok() {
    state.phase = 'scan';
    drawBoxes();
    hint();
    await newCode();
    scanStep(false);
    connect(++state.attempt);
  }

  /** 2: the code; the browser's list is open, or was closed ([closed]). */
  function scanStep(closed) {
    side(`<p class="step"><span>2</span>Scan this with Card Signer</p>
      <div class="qr big" id="qr">${Q.svg(state.handshake.qrText(), 'Code for Card Signer')}</div>
      ${closed
        ? '<p>The browser’s list was closed before your phone was picked.</p>'
        : '<p class="fine">Your browser’s list is looking for your phone already. When it appears (perhaps as “Unknown or unsupported device”), pick it and press <b>Pair</b>.</p>'}
      <div class="buttons">${closed ? '<button class="primary" id="connect">Connect to my phone</button>' : ''}<button class="text" id="change">Change the place</button></div>`);
    $('#change').addEventListener('click', placeStep);
    $('#connect')?.addEventListener('click', async () => {
      if (Date.now() - state.codeAt > CODE_LIFETIME_MS) await newCode(); // an old code: a fresh one to scan
      scanStep(false);
      connect(++state.attempt);
    });
  }

  function progress(steps, now) {
    side(`<p class="step"><span>3</span>Sign on your phone</p>
      <ul class="steps">${steps.map(s => `<li>${icon('check')}${esc(s)}</li>`).join('')}${now ? `<li class="now">${esc(now)}</li>` : ''}</ul>
      ${now && steps.length === 1 ? '<p>Check the document on your phone, then type your card number (CAN) and PIN, and hold the card to the phone.</p>' : ''}
      ${now && steps.length === 2 ? '<p>Keep the card still on the phone.</p>' : ''}
      <div class="buttons"><button class="text" id="cancel">Cancel</button></div>`);
    $('#cancel').addEventListener('click', cancel);
  }

  async function connect(attempt) {
    const handshake = state.handshake;
    let link;
    try {
      link = await L.bluetooth(handshake); // the browser's list: open from the click until a phone is picked
    } catch (e) {
      if (attempt !== state.attempt) return;
      if (e && e.name === 'NotFoundError') return scanStep(true); // closed: the phone still waits
      return stopped(e);
    }
    if (attempt !== state.attempt) { link.transport.close(); return; } // the person went back meanwhile
    try {
      state.phase = 'sign';
      progress([], 'Connecting…');
      const session = state.session = await L.connect(link, handshake);
      progress(['Phone connected'], 'Waiting for your card…');
      const p = state.place;
      const where = !p ? { corner: null } : p.field ? { field: p.field } : p.rect ? { page: p.page, rect: p.rect } : { page: p.page, corner: p.corner };
      const certificate = await session.request({ title: state.file.name.slice(0, 120), pages: state.pages, origin: location.hostname || 'this computer', signatures: 1 });
      const issuer = P.certificateParts(certificate).issuerName || 'the card issuer';
      const demo = await isDemo(certificate);
      progress(['Phone connected', `Certificate from ${issuer}`], 'Signing…');
      const when = new Date();
      const result = await P.sign(state.bytes, {
        certificate, when, ...where,
        signHash: hash => session.sign(hash),
      });
      await session.finish().catch(() => {}); // the signature is made; a missed "done" changes nothing
      state.session = null;
      await done(result, issuer, when, demo);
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
    placeStep();
    if (s) await s.abort('declined');
  }

  /** Done: the signed PDF takes the original's place on the left. A demo signature says so (DM5). */
  async function done(result, issuer, when, demo = false) {
    state.phase = 'done';
    const name = state.file.name.replace(/\.pdf$/i, '') + ' (signed).pdf';
    const url = URL.createObjectURL(new Blob([result.pdf], { type: 'application/pdf' }));
    side(`${demo ? `<div class="banner warn">${icon('info')}<span><b>Signed with the demo key.</b> This signature is not valid: try it with your card for a real one.</span></div>`
      : `<div class="banner ok">${icon('check')}<span><b>Signed with your card.</b></span></div>`}
      <div class="rows">
        <div><span>File</span><span>${esc(name)}</span></div>
        <div><span>Certificate from</span><span>${esc(issuer)}</span></div>
        <div><span>Time</span><span>${when.toLocaleString([], { dateStyle: 'medium', timeStyle: 'short' })}, this computer’s clock</span></div>
      </div>
      <div class="buttons"><a class="button primary" id="download" download="${esc(name)}" href="${url}">Download</a>
        <button class="text" id="again">Sign another</button></div>
      <p class="fine">No timestamp: this page works without a server, so the signing time comes from this computer’s clock. To add another signature, sign the downloaded file again.</p>`);
    $('#again').addEventListener('click', () => { URL.revokeObjectURL(url); choose(); });
    const signed = await loadPreview(result.pdf);
    if (signed && state.phase === 'done') {
      state.pdf.loadingTask.destroy();
      state.pdf = signed;
      drawPage();
    } else hint();
  }

  /** What went wrong: on the right when the PDF is open, else on its own. */
  function stopped(e) {
    const message = `<div class="banner bad">${icon('alert')}<span><b>Stopped.</b> ${esc(explain(e))}</span></div>
      ${e instanceof L.LinkError && e.code === 'wrong_pin' ? '<p>Each failed try counts on the card. Check the PIN before trying again.</p>' : ''}`;
    if (!$('#side') || !state.file) {
      show(`${message}<div class="buttons"><button class="text" id="back">Choose a PDF</button></div>`);
      $('#back').addEventListener('click', choose);
      return;
    }
    state.phase = 'place'; // the box can move again; the next OK makes a new code
    state.attempt++;
    drawBoxes();
    hint();
    side(`${message}<div class="buttons"><button class="primary" id="retry">Try again</button><button class="text" id="back">Choose another PDF</button></div>`);
    $('#retry').addEventListener('click', ok);
    $('#back').addEventListener('click', choose);
  }

  async function start() {
    state.bluetooth = await L.hasBluetooth();
    choose();
  }

  if (typeof document !== 'undefined') start();
  return { explain, state, show, choose, work, placeStep, ok, progress, done, stopped };
})();
