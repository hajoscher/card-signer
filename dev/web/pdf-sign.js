/*
 * Signs a PDF in the browser: an incremental update with a signature field (a visible stamp in
 * a box of the person's choosing, a form's own empty signature field, or none), and a PAdES signature (ETSI.CAdES.detached) whose RSASSA-PSS value comes from the
 * card, through the phone. The PDF never leaves the page.
 *
 * - reads classic and compressed cross-reference sections (xref streams, object streams)
 * - keeps every earlier byte: earlier signatures stay valid
 * - CMS SignedData with content type, message digest and signing-certificate-v2 attributes;
 *   the PSS salt length is measured from the card's signature
 * - no timestamp: a page on its own can't reach a timestamp server (no CORS)
 *
 * tests/pdf-sign.test.js signs test PDFs with the debug test key, and tests/check_signed.py
 * checks them with pyHanko's validator. Licence: EUPL-1.2.
 */
const CardSignerPdf = (() => {
  'use strict';
  const subtle = globalThis.crypto.subtle;
  const latin1 = bytes => { let s = ''; for (let i = 0; i < bytes.length; i += 8192) s += String.fromCharCode(...bytes.subarray(i, i + 8192)); return s; };
  const ascii = text => Uint8Array.from(text, c => c.charCodeAt(0) & 0xff);
  const concat = (...parts) => {
    const out = new Uint8Array(parts.reduce((n, p) => n + p.length, 0));
    let i = 0;
    for (const p of parts) { out.set(p, i); i += p.length; }
    return out;
  };
  const hex = bytes => Array.from(bytes, b => b.toString(16).padStart(2, '0')).join('');

  class PdfError extends Error {
    constructor(code, detail = '') { super(detail || code); this.code = code; }
  }

  // ── DER ────────────────────────────────────────────────────────────────────────────
  const der = {
    len(n) {
      if (n < 0x80) return [n];
      const b = [];
      for (; n > 0; n >>>= 8) b.unshift(n & 0xff);
      return [0x80 | b.length, ...b];
    },
    tlv(tag, ...content) { const c = concat(...content); return concat(new Uint8Array([tag, ...der.len(c.length)]), c); },
    seq: (...c) => der.tlv(0x30, ...c),
    set: (...c) => der.tlv(0x31, ...c),
    /** A DER SET OF: the elements sorted by their encodings. */
    setOf(...items) {
      const sorted = [...items].sort((a, b) => { for (let i = 0; i < Math.min(a.length, b.length); i++) if (a[i] !== b[i]) return a[i] - b[i]; return a.length - b.length; });
      return der.tlv(0x31, ...sorted);
    },
    oid(text) {
      const p = text.split('.').map(Number);
      const out = [40 * p[0] + p[1]];
      for (const n of p.slice(2)) {
        const b = [n & 0x7f];
        for (let v = Math.floor(n / 128); v > 0; v = Math.floor(v / 128)) b.unshift(0x80 | (v & 0x7f));
        out.push(...b);
      }
      return der.tlv(0x06, new Uint8Array(out));
    },
    int(n) {
      const b = [];
      do { b.unshift(n & 0xff); n >>>= 8; } while (n > 0);
      if (b[0] & 0x80) b.unshift(0);
      return der.tlv(0x02, new Uint8Array(b));
    },
    octets: bytes => der.tlv(0x04, bytes),
    explicit: (n, ...c) => der.tlv(0xa0 | n, ...c),

    /** The element at [pos]: { tag, start (of content), end, all: [pos, end) }. */
    read(bytes, pos = 0) {
      const tag = bytes[pos];
      let len = bytes[pos + 1], start = pos + 2;
      if (len & 0x80) {
        const n = len & 0x7f;
        len = 0;
        for (let i = 0; i < n; i++) len = len * 256 + bytes[start + i];
        start += n;
      }
      return { tag, start, end: start + len, pos };
    },
    children(bytes, el) {
      const out = [];
      for (let p = el.start; p < el.end;) { const c = der.read(bytes, p); out.push(c); p = c.end; }
      return out;
    },
  };
  const OID = {
    data: '1.2.840.113549.1.7.1', signedData: '1.2.840.113549.1.7.2', sha256: '2.16.840.1.101.3.4.2.1',
    contentType: '1.2.840.113549.1.9.3', messageDigest: '1.2.840.113549.1.9.4', signingCertificateV2: '1.2.840.113549.1.9.16.2.47',
    rsaPss: '1.2.840.113549.1.1.10', mgf1: '1.2.840.113549.1.1.8', rsaEncryption: '1.2.840.113549.1.1.1', commonName: '2.5.4.3',
  };

  /** The parts of an X.509 certificate this needs, as DER slices. */
  function certificateParts(cert) {
    const top = der.read(cert);
    const tbs = der.children(cert, top)[0];
    const f = der.children(cert, tbs);
    const i = f[0].tag === 0xa0 ? 1 : 0; // the version is optional
    const slice = el => cert.slice(el.pos, el.end);
    const spki = f[i + 5];
    const algorithm = der.children(cert, der.children(cert, spki)[0])[0];
    const commonName = name => {
      for (const rdn of der.children(cert, name)) for (const atv of der.children(cert, rdn)) {
        const [type, value] = der.children(cert, atv);
        if (hex(slice(type)) === hex(der.oid(OID.commonName))) return new TextDecoder().decode(cert.slice(value.start, value.end));
      }
      return '';
    };
    return {
      serial: slice(f[i]), issuer: slice(f[i + 2]), subject: slice(f[i + 4]), spki: slice(spki),
      isRsa: hex(slice(algorithm)) === hex(der.oid(OID.rsaEncryption)),
      issuerName: commonName(f[i + 2]), subjectName: commonName(f[i + 4]),
    };
  }

  // ── PDF objects ────────────────────────────────────────────────────────────────────
  // Values: numbers as { num: 'text' }, names { name }, strings { str: bytes }, refs { ref: [n, g] },
  // arrays as JS arrays, dictionaries as Map, booleans, null; a stream is a Map with .stream.
  const DELIM = '()<>[]{}/%';
  const isWhite = c => c === ' ' || c === '\n' || c === '\r' || c === '\t' || c === '\f' || c === '\0';

  class Parser {
    constructor(text, pos = 0) { this.s = text; this.p = pos; }

    skip() {
      for (;;) {
        while (this.p < this.s.length && isWhite(this.s[this.p])) this.p++;
        if (this.s[this.p] !== '%') return;
        while (this.p < this.s.length && this.s[this.p] !== '\n' && this.s[this.p] !== '\r') this.p++;
      }
    }

    token() {
      this.skip();
      const start = this.p;
      if (this.s.startsWith('<<', this.p) || this.s.startsWith('>>', this.p)) { this.p += 2; return this.s.slice(start, this.p); }
      if (DELIM.includes(this.s[this.p])) { this.p++; return this.s[start]; }
      while (this.p < this.s.length && !isWhite(this.s[this.p]) && !DELIM.includes(this.s[this.p])) this.p++;
      return this.s.slice(start, this.p);
    }

    value() {
      const t = this.token();
      if (t === '<<') {
        const map = new Map();
        for (;;) {
          this.skip();
          if (this.s.startsWith('>>', this.p)) { this.p += 2; return map; }
          const key = this.value();
          if (!key || key.name === undefined) throw new PdfError('unreadable', 'a dictionary key that is not a name');
          map.set(key.name, this.value());
        }
      }
      if (t === '[') {
        const arr = [];
        for (;;) {
          this.skip();
          if (this.s[this.p] === ']') { this.p++; return arr; }
          arr.push(this.value());
        }
      }
      if (t === '/') {
        const start = this.p;
        while (this.p < this.s.length && !isWhite(this.s[this.p]) && !DELIM.includes(this.s[this.p])) this.p++;
        return { name: this.s.slice(start, this.p).replace(/#([0-9A-Fa-f]{2})/g, (_, h) => String.fromCharCode(parseInt(h, 16))) };
      }
      if (t === '(') return { str: this.literal() };
      if (t === '<') {
        const end = this.s.indexOf('>', this.p);
        let h = this.s.slice(this.p, end).replace(/[^0-9A-Fa-f]/g, '');
        this.p = end + 1;
        if (h.length % 2) h += '0';
        return { str: Uint8Array.from(h.match(/../g) || [], b => parseInt(b, 16)) };
      }
      if (t === 'true') return true;
      if (t === 'false') return false;
      if (t === 'null') return null;
      if (/^[+-]?(\d+\.?\d*|\.\d+)$/.test(t)) {
        if (/^\d+$/.test(t)) { // perhaps "n g R"
          const save = this.p;
          const g = this.token(), r = this.token();
          if (/^\d+$/.test(g) && r === 'R') return { ref: [+t, +g] };
          this.p = save;
        }
        return { num: t };
      }
      throw new PdfError('unreadable', `unexpected "${t.slice(0, 20)}"`);
    }

    literal() {
      const out = [];
      let depth = 1;
      while (this.p < this.s.length) {
        const c = this.s[this.p++];
        if (c === '\\') {
          const e = this.s[this.p++];
          const map = { n: 10, r: 13, t: 9, b: 8, f: 12 };
          if (e in map) out.push(map[e]);
          else if (/[0-7]/.test(e)) {
            let o = e;
            while (o.length < 3 && /[0-7]/.test(this.s[this.p])) o += this.s[this.p++];
            out.push(parseInt(o, 8) & 0xff);
          } else if (e === '\r') { if (this.s[this.p] === '\n') this.p++; } else if (e !== '\n') out.push(e.charCodeAt(0));
        } else {
          if (c === '(') depth++;
          if (c === ')' && --depth === 0) break;
          out.push(c.charCodeAt(0));
        }
      }
      return Uint8Array.from(out);
    }
  }

  function serialize(v) {
    if (v === null) return 'null';
    if (v === true || v === false) return String(v);
    if (v instanceof Map) return '<<' + [...v].map(([k, x]) => serialize({ name: k }) + ' ' + serialize(x)).join(' ') + '>>';
    if (Array.isArray(v)) return '[' + v.map(serialize).join(' ') + ']';
    if (v.num !== undefined) return v.num;
    if (v.ref) return `${v.ref[0]} ${v.ref[1]} R`;
    if (v.name !== undefined) return '/' + v.name.replace(/[^!-~]|[#()<>[\]{}/%]/g, c => '#' + c.charCodeAt(0).toString(16).padStart(2, '0'));
    if (v.str) return '<' + hex(v.str) + '>';
    throw new PdfError('unreadable', 'a value that cannot be written');
  }

  async function inflate(bytes) {
    const stream = new Blob([bytes]).stream().pipeThrough(new DecompressionStream('deflate'));
    return new Uint8Array(await new Response(stream).arrayBuffer());
  }

  /** PNG predictors (10–15) as used by xref streams: each row starts with its filter type. */
  function unpredict(data, columns) {
    const rows = [];
    let prev = new Uint8Array(columns);
    for (let i = 0; i + columns < data.length + 1; i += columns + 1) {
      const type = data[i], row = data.slice(i + 1, i + 1 + columns);
      for (let x = 0; x < columns; x++) {
        const a = x > 0 ? row[x - 1] : 0, b = prev[x], c = x > 0 ? prev[x - 1] : 0;
        if (type === 1) row[x] = (row[x] + a) & 0xff;
        else if (type === 2) row[x] = (row[x] + b) & 0xff;
        else if (type === 3) row[x] = (row[x] + ((a + b) >> 1)) & 0xff;
        else if (type === 4) {
          const p = a + b - c, pa = Math.abs(p - a), pb = Math.abs(p - b), pc = Math.abs(p - c);
          row[x] = (row[x] + (pa <= pb && pa <= pc ? a : pb <= pc ? b : c)) & 0xff;
        }
      }
      rows.push(row);
      prev = row;
    }
    return concat(...rows);
  }

  const n = v => (v && v.num !== undefined ? Number(v.num) : v);

  class Document {
    static async open(bytes) {
      const d = new Document();
      d.bytes = bytes;
      d.text = latin1(bytes);
      d.where = new Map(); // object number → { offset } or { stream, index }
      d.cache = new Map();
      const sx = d.text.lastIndexOf('startxref');
      if (sx < 0) throw new PdfError('unreadable', 'no startxref');
      d.lastXref = parseInt(d.text.slice(sx + 9).trim(), 10);
      d.trailer = null;
      d.xrefIsStream = false;
      const seen = new Set();
      for (let at = d.lastXref, first = true; at !== null && !seen.has(at); first = false) {
        seen.add(at);
        const { trailer, isStream } = await d.readXref(at);
        if (first) { d.trailer = trailer; d.xrefIsStream = isStream; }
        if (trailer.has('XRefStm')) await d.readXref(n(trailer.get('XRefStm')));
        at = trailer.has('Prev') ? n(trailer.get('Prev')) : null;
      }
      if (d.trailer.has('Encrypt')) throw new PdfError('encrypted', 'the PDF is encrypted');
      return d;
    }

    async readXref(at) {
      const p = new Parser(this.text, at);
      p.skip();
      if (this.text.startsWith('xref', p.p)) {
        p.p += 4;
        for (;;) {
          p.skip();
          if (this.text.startsWith('trailer', p.p)) { p.p += 7; return { trailer: p.value(), isStream: false }; }
          const start = +p.token(), count = +p.token();
          p.skip();
          for (let i = 0; i < count; i++) {
            const line = this.text.slice(p.p, p.p + 20);
            p.p += 20;
            const m = /^(\d{10}) (\d{5}) ([nf])/.exec(line);
            if (!m) throw new PdfError('unreadable', 'a damaged cross-reference table');
            const num = start + i;
            if (!this.where.has(num) && m[3] === 'n') this.where.set(num, { offset: +m[1] });
            if (!this.where.has(num) && m[3] === 'f') this.where.set(num, null);
          }
        }
      }
      const obj = await this.objectAt(at);
      if (!(obj instanceof Map) || obj.get('Type')?.name !== 'XRef') throw new PdfError('unreadable', 'no cross-reference section where startxref points');
      const w = obj.get('W').map(n), data = await this.streamData(obj);
      const index = obj.has('Index') ? obj.get('Index').map(n) : [0, n(obj.get('Size'))];
      const width = w[0] + w[1] + w[2];
      const field = (pos, len, dflt) => { if (!len) return dflt; let v = 0; for (let i = 0; i < len; i++) v = v * 256 + data[pos + i]; return v; };
      let pos = 0;
      for (let k = 0; k < index.length; k += 2) {
        for (let i = 0; i < index[k + 1]; i++, pos += width) {
          const num = index[k] + i, type = field(pos, w[0], 1), a = field(pos + w[0], w[1], 0), b = field(pos + w[0] + w[1], w[2], 0);
          if (this.where.has(num)) continue;
          if (type === 1) this.where.set(num, { offset: a });
          else if (type === 2) this.where.set(num, { stream: a, index: b });
          else this.where.set(num, null);
        }
      }
      return { trailer: obj, isStream: true };
    }

    /** The object written at byte [offset] ("n g obj …"). */
    async objectAt(offset) {
      const p = new Parser(this.text, offset);
      p.token(); p.token();
      if (p.token() !== 'obj') throw new PdfError('unreadable', `no object at ${offset}`);
      const v = p.value();
      p.skip();
      if (v instanceof Map && this.text.startsWith('stream', p.p)) {
        let s = p.p + 6;
        if (this.text[s] === '\r') s++;
        if (this.text[s] === '\n') s++;
        let len = v.get('Length');
        if (len && len.ref) len = await this.get(len);
        v.stream = this.bytes.subarray(s, s + n(len));
      }
      return v;
    }

    async streamData(obj) {
      let filters = obj.get('Filter');
      filters = filters === undefined ? [] : Array.isArray(filters) ? filters : [filters];
      let data = obj.stream;
      for (const f of filters) {
        if (f.name !== 'FlateDecode') throw new PdfError('unsupported', `a ${f.name} stream`);
        data = await inflate(data);
      }
      const parms = obj.get('DecodeParms');
      const pr = parms instanceof Map ? parms : Array.isArray(parms) ? parms[0] : null;
      if (pr && n(pr.get('Predictor')) >= 10) data = unpredict(data, n(pr.get('Columns') || { num: '1' }));
      return data;
    }

    /** Follows references. */
    async get(v) {
      if (!v || !v.ref) return v;
      const num = v.ref[0];
      if (this.cache.has(num)) return this.cache.get(num);
      const at = this.where.get(num);
      let obj = null;
      if (at && at.offset !== undefined) obj = await this.objectAt(at.offset);
      else if (at) {
        const st = await this.get({ ref: [at.stream, 0] });
        const data = latin1(await this.streamData(st));
        const head = new Parser(data);
        const pairs = [];
        for (let i = 0; i < n(st.get('N')); i++) pairs.push([+head.token(), +head.token()]);
        const [, off] = pairs[at.index];
        obj = new Parser(data, n(st.get('First')) + off).value();
      }
      this.cache.set(num, obj);
      return obj;
    }

    async pages() {
      const out = [];
      const walk = async (ref, inherited) => {
        const node = await this.get(ref);
        const inh = new Map(inherited);
        for (const k of ['MediaBox', 'CropBox', 'Rotate']) if (node.has(k)) inh.set(k, node.get(k));
        if (node.get('Type')?.name === 'Pages' || node.has('Kids')) {
          for (const kid of await this.get(node.get('Kids'))) await walk(kid, inh);
        } else out.push({ ref, dict: node, inherited: inh });
        if (out.length > 10000) throw new PdfError('unreadable', 'too many pages');
      };
      const root = await this.get(this.trailer.get('Root'));
      await walk(root.get('Pages'), new Map());
      return out;
    }
  }

  // ── The signature ──────────────────────────────────────────────────────────────────
  const CONTENTS_BYTES = 8192; // room for the CMS: the certificate, the attributes, a 2048–4096-bit signature
  const pdfDate = d => {
    const p = x => String(x).padStart(2, '0'), off = -d.getTimezoneOffset();
    return `D:${d.getFullYear()}${p(d.getMonth() + 1)}${p(d.getDate())}${p(d.getHours())}${p(d.getMinutes())}${p(d.getSeconds())}${off === 0 ? 'Z' : (off > 0 ? '+' : '-') + p(Math.floor(Math.abs(off) / 60)) + "'" + p(Math.abs(off) % 60) + "'"}`;
  };
  /** Text for the standard Helvetica font (WinAnsi): accents dropped where the font has no glyph. */
  const winAnsi = text => text.normalize('NFC').replace(/[^\x20-\x7e\xa0-\xff]/g, c => c.normalize('NFD').replace(/[̀-ͯ]/g, '').replace(/[ħĦ]/g, m => (m === 'ħ' ? 'h' : 'H')).replace(/[^\x20-\x7e]/g, '?'));
  const pdfText = t => '(' + winAnsi(t).replace(/[\\()]/g, c => '\\' + c) + ')';

  /** A PDF text string: UTF-16BE with its mark, UTF-8 with its mark, else PDFDocEncoding (≈ Latin-1). */
  const textOf = b => (b[0] === 0xfe && b[1] === 0xff ? new TextDecoder('utf-16be').decode(b.subarray(2))
    : b[0] === 0xef && b[1] === 0xbb && b[2] === 0xbf ? new TextDecoder().decode(b.subarray(3)) : latin1(b));
  const box4 = r => { const [a, b, c, d] = r.map(n); return [Math.min(a, c), Math.min(b, d), Math.max(a, c), Math.max(b, d)]; };

  /**
   * Number of pages, whether it can be signed here, and the form's empty signature fields:
   * [{ name, page (index), rect (user space) }], one widget each, in form order.
   */
  async function inspect(bytes) {
    const doc = await Document.open(bytes);
    const pages = await doc.pages();
    const root = await doc.get(doc.trailer.get('Root'));
    const fields = (await emptySignatureFields(doc, root, pages)).map(({ name, page, rect }) => ({ name, page, rect }));
    return { pages: pages.length, xrefStream: doc.xrefIsStream, fields };
  }

  /** The form's terminal fields: full name, type (inherited), value, and their widgets. */
  async function formFields(doc, root) {
    const out = [];
    const form = await doc.get(root.get('AcroForm'));
    if (!(form instanceof Map)) return out;
    const walk = async (list, parentName, parentType, depth) => {
      if (depth > 20) return;
      for (const r of (await doc.get(list)) || []) {
        const dict = await doc.get(r);
        if (!(dict instanceof Map)) continue;
        const t = dict.get('T');
        const part = t && t.str ? textOf(t.str) : null;
        const name = part === null ? parentName : parentName ? `${parentName}.${part}` : part;
        const type = dict.get('FT')?.name || parentType;
        const kids = (await doc.get(dict.get('Kids'))) || [];
        const kidDicts = [];
        for (const k of kids) kidDicts.push(await doc.get(k));
        // Kids with names of their own are fields; kids without are this field's widgets.
        const childFields = kids.filter((k, i) => kidDicts[i] instanceof Map && kidDicts[i].has('T'));
        if (childFields.length) { await walk(childFields, name, type, depth + 1); continue; }
        const widgets = kids.length ? kids.map((k, i) => ({ ref: k.ref ? k : null, dict: kidDicts[i] })) : [{ ref: r.ref ? r : null, dict }];
        out.push({ name, ref: r.ref ? r : null, dict, type, value: dict.get('V'), widgets });
      }
    };
    await walk(form.get('Fields'), '', null, 0);
    return out;
  }

  /** Signature fields with no value, one widget with a size, on a page we can name. */
  async function emptySignatureFields(doc, root, pages) {
    const out = [];
    const pageOf = new Map(pages.map((p, i) => [p.ref.ref[0], i]));
    let annotsOf = null; // widget object number → page index, for widgets without /P
    for (const f of await formFields(doc, root)) {
      if (f.type !== 'Sig' || f.value || f.widgets.length !== 1 || !f.ref) continue;
      const w = f.widgets[0];
      if (!w.ref || !(w.dict instanceof Map) || !Array.isArray(w.dict.get('Rect'))) continue;
      const rect = box4(await Promise.all(w.dict.get('Rect').map(v => doc.get(v))));
      if (rect[2] - rect[0] < 1 || rect[3] - rect[1] < 1) continue;
      let page = w.dict.get('P')?.ref ? pageOf.get(w.dict.get('P').ref[0]) : undefined;
      if (page === undefined) {
        if (!annotsOf) {
          annotsOf = new Map();
          for (const [i, p] of pages.entries()) for (const a of (await doc.get(p.dict.get('Annots'))) || []) if (a.ref) annotsOf.set(a.ref[0], i);
        }
        page = annotsOf.get(w.ref.ref[0]);
      }
      if (page === undefined) continue;
      out.push({ name: f.name, page, rect, field: f, widget: w });
    }
    return out;
  }

  function stampRect(box, corner) {
    const [x0, y0, x1, y1] = box.map(n);
    const w = 210, h = 54, m = 36;
    const left = corner.endsWith('left') ? x0 + m : x1 - m - w;
    const bottom = corner.startsWith('bottom') ? y0 + m : y1 - m - h;
    return [left, bottom, left + w, bottom + h].map(v => Math.round(v * 100) / 100);
  }

  function stampStream(w, h, lines) {
    // Helvetica averages about 0.56 em per character: the longest line sets the size, 9 pt at most.
    const size = Math.max(5, Math.min(9, Math.floor((w - 16) / (0.56 * Math.max(...lines.map(l => l.length))) * 10) / 10));
    const body = [
      'q 0.16 0.34 0.75 RG 0.8 w 0.5 0.5 ' + (w - 1) + ' ' + (h - 1) + ' re S Q',
      `BT 0 0 0 rg /Helv ${size} Tf 8 ${h - 17} Td ${Math.round(size * 1.25 * 10) / 10} TL`,
      ...lines.map((l, i) => (i ? 'T* ' : '') + pdfText(l) + ' Tj'),
      'ET',
    ].join('\n');
    return ascii(body);
  }

  /**
   * Signs [bytes]. [certificate]: the card's (DER). [signHash]: async (sha256) → { signature,
   * algorithm } from the phone. Where the stamp goes, the first of: [field], the name of an
   * empty signature field (from inspect); [rect], [x0, y0, x1, y1] in the page's user space on
   * [page] (index, or -1 for the last); [corner] on [page]: 'bottom-right', 'bottom-left',
   * 'top-right', 'top-left', or null for no visible stamp. On a rotated page the stamp is
   * turned to read upright. [when]: the time the signature claims (this computer's clock).
   */
  async function sign(bytes, { certificate, signHash, page = -1, rect = null, field = null, corner = 'bottom-right', when = new Date() }) {
    const cert = certificateParts(certificate);
    if (!cert.isRsa) throw new PdfError('unsupported', 'only RSA cards for now');
    const doc = await Document.open(bytes);
    const root = await doc.get(doc.trailer.get('Root'));
    const pages = await doc.pages();
    let target, existing = null;
    if (field !== null) {
      existing = (await emptySignatureFields(doc, root, pages)).find(f => f.name === field);
      if (!existing) throw new PdfError('unsupported', 'no empty signature field of that name');
      target = pages[existing.page];
      rect = existing.rect;
    } else {
      target = pages[page < 0 ? pages.length + page : page];
      if (!target) throw new PdfError('unsupported', 'no such page');
      if (rect) {
        rect = box4(rect.map(v => ({ num: String(v) }))).map(v => Math.round(v * 100) / 100);
        if (rect[2] - rect[0] < 1 || rect[3] - rect[1] < 1) throw new PdfError('unsupported', 'the box has no size');
      } else if (corner) {
        const box = target.dict.get('CropBox') || target.inherited.get('CropBox') || target.dict.get('MediaBox') || target.inherited.get('MediaBox');
        rect = stampRect(await doc.get(box), corner);
      }
    }

    let name = existing && existing.name;
    if (!name) {
      const taken = new Set((await formFields(doc, root)).map(f => f.name));
      let k = 1;
      while (taken.has(`Signature${k}`)) k++;
      name = `Signature${k}`;
    }

    let next = n(doc.trailer.get('Size'));
    const add = () => next++;
    const objects = new Map(); // number → body text (or bytes for streams); new objects have generation 0
    const gens = new Map();    // number → generation, for objects that are rewritten
    const rewrite = (r, body) => { objects.set(r.ref[0], body); gens.set(r.ref[0], r.ref[1]); };
    const sigNum = add();
    const ref = num => ({ ref: [num, 0] });

    const placeholderBR = '[0 0000000000 0000000000 0000000000]';
    const sigDict = `<</Type /Sig /Filter /Adobe.PPKLite /SubFilter /ETSI.CAdES.detached /M ${pdfText(pdfDate(when))} /ByteRange ${placeholderBR} /Contents <${'0'.repeat(CONTENTS_BYTES * 2)}>>>`;
    objects.set(sigNum, sigDict);

    // The stamp: drawn upright (w × h as seen), turned by the page's /Rotate into the box.
    let ap = null, rot = 0;
    if (rect) {
      rot = ((n(await doc.get(target.dict.get('Rotate') ?? target.inherited.get('Rotate'))) || 0) % 360 + 360) % 360;
      if (rot % 90) rot = 0;
      const side = rot === 90 || rot === 270;
      const r2 = v => Math.round(v * 100) / 100;
      const w = r2(side ? rect[3] - rect[1] : rect[2] - rect[0]), h = r2(side ? rect[2] - rect[0] : rect[3] - rect[1]);
      const matrix = { 90: '0 1 -1 0 0 0', 180: '-1 0 0 -1 0 0', 270: '0 -1 1 0 0 0' }[rot];
      const fontNum = add(), apNum = add();
      objects.set(fontNum, '<</Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding>>');
      const stream = stampStream(w, h, [`Signed by ${cert.subjectName || 'the card holder'}`, `Date: ${when.toISOString().slice(0, 16).replace('T', ' ')} UTC`, 'Signed with Card Signer']);
      objects.set(apNum, concat(ascii(`<</Type /XObject /Subtype /Form /BBox [0 0 ${w} ${h}]${matrix ? ` /Matrix [${matrix}]` : ''} /Resources <</Font <</Helv ${fontNum} 0 R>>>> /Length ${stream.length}>>\nstream\n`), stream, ascii('\nendstream')));
      ap = ref(apNum);
    }
    const dressWidget = d => {
      if (ap) d.set('AP', new Map([['N', ap]]));
      if (ap && rot) d.set('MK', new Map([...(d.get('MK') instanceof Map ? d.get('MK') : []), ['R', { num: String(rot) }]]));
    };

    let fieldNum;
    if (existing) {
      // The form's own field: its value is the signature; its widget shows the stamp.
      const fieldDict = new Map(existing.field.dict);
      fieldDict.set('V', ref(sigNum));
      const merged = existing.widget.ref.ref[0] === existing.field.ref.ref[0];
      if (merged) dressWidget(fieldDict);
      else {
        const widgetDict = new Map(existing.widget.dict);
        dressWidget(widgetDict);
        rewrite(existing.widget.ref, serialize(widgetDict));
      }
      rewrite(existing.field.ref, serialize(fieldDict));
    } else {
      fieldNum = add();
      const fieldDict = new Map([
        ['Type', { name: 'Annot' }], ['Subtype', { name: 'Widget' }], ['FT', { name: 'Sig' }],
        ['T', { str: new TextEncoder().encode(name) }], ['V', ref(sigNum)], ['F', { num: '132' }], ['P', target.ref],
        ['Rect', (rect || [0, 0, 0, 0]).map(v => ({ num: String(v) }))],
      ]);
      dressWidget(fieldDict);
      objects.set(fieldNum, serialize(fieldDict));

      // The page lists the widget; the form lists the field.
      const annots = target.dict.get('Annots');
      if (annots && annots.ref) {
        rewrite(annots, serialize([...(await doc.get(annots)), ref(fieldNum)]));
      } else {
        const pageDict = new Map(target.dict);
        pageDict.set('Annots', [...(annots || []), ref(fieldNum)]);
        rewrite(target.ref, serialize(pageDict));
      }
    }
    const formRef = root.get('AcroForm');
    const form = new Map((await doc.get(formRef)) || []);
    const fieldsRef = form.get('Fields');
    if (!existing) { // a form's own field is listed already
      if (fieldsRef && fieldsRef.ref) rewrite(fieldsRef, serialize([...(await doc.get(fieldsRef)), ref(fieldNum)]));
      else form.set('Fields', [...(fieldsRef || []), ref(fieldNum)]);
    }
    form.set('SigFlags', { num: '3' });
    if (formRef && formRef.ref) rewrite(formRef, serialize(form));
    else {
      const rootDict = new Map(root);
      rootDict.set('AcroForm', form);
      rewrite(doc.trailer.get('Root'), serialize(rootDict));
    }

    // ── The update: the objects, then a cross-reference section like the last one ──
    const parts = [bytes];
    let at = bytes.length;
    if (bytes[bytes.length - 1] !== 0x0a && bytes[bytes.length - 1] !== 0x0d) { parts.push(ascii('\n')); at++; }
    const offsets = new Map();
    for (const [num, body] of [...objects].sort((a, b) => a[0] - b[0])) {
      const chunk = concat(ascii(`${num} ${gens.get(num) || 0} obj\n`), typeof body === 'string' ? ascii(body) : body, ascii('\nendobj\n'));
      offsets.set(num, at);
      parts.push(chunk);
      at += chunk.length;
    }
    const keep = ['Root', 'Info', 'ID'].filter(k => doc.trailer.has(k));
    if (doc.xrefIsStream) {
      const xnum = add();
      offsets.set(xnum, at);
      const nums = [...offsets.keys()].sort((a, b) => a - b);
      const rows = [], index = [];
      for (let i = 0; i < nums.length;) {
        let j = i;
        while (j + 1 < nums.length && nums[j + 1] === nums[j] + 1) j++;
        index.push(nums[i], j - i + 1);
        for (let x = i; x <= j; x++) { const o = offsets.get(nums[x]), g = gens.get(nums[x]) || 0; rows.push(1, (o >>> 24) & 255, (o >>> 16) & 255, (o >>> 8) & 255, o & 255, (g >>> 8) & 255, g & 255); }
        i = j + 1;
      }
      const dict = new Map([['Type', { name: 'XRef' }], ['Size', { num: String(next) }], ['W', [1, 4, 2].map(v => ({ num: String(v) }))], ['Index', index.map(v => ({ num: String(v) }))], ['Prev', { num: String(doc.lastXref) }]]);
      for (const k2 of keep) dict.set(k2, doc.trailer.get(k2));
      dict.set('Length', { num: String(rows.length) });
      parts.push(concat(ascii(`${xnum} 0 obj\n${serialize(dict)}\nstream\n`), Uint8Array.from(rows), ascii(`\nendstream\nendobj\nstartxref\n${at}\n%%EOF\n`)));
    } else {
      const nums = [...offsets.keys()].sort((a, b) => a - b);
      let table = 'xref\n';
      for (let i = 0; i < nums.length;) {
        let j = i;
        while (j + 1 < nums.length && nums[j + 1] === nums[j] + 1) j++;
        table += `${nums[i]} ${j - i + 1}\n`;
        for (let x = i; x <= j; x++) table += `${String(offsets.get(nums[x])).padStart(10, '0')} ${String(gens.get(nums[x]) || 0).padStart(5, '0')} n\r\n`;
        i = j + 1;
      }
      const trailer = new Map([['Size', { num: String(next) }], ['Prev', { num: String(doc.lastXref) }]]);
      for (const k2 of keep) trailer.set(k2, doc.trailer.get(k2));
      parts.push(ascii(`${table}trailer\n${serialize(trailer)}\nstartxref\n${at}\n%%EOF\n`));
    }
    const out = concat(...parts);

    // ── The byte range, the hash, the card's signature, the CMS ──
    const text = latin1(out.subarray(offsets.get(sigNum)));
    const contentsAt = offsets.get(sigNum) + text.indexOf('/Contents <') + '/Contents '.length;
    const contentsEnd = contentsAt + 2 + CONTENTS_BYTES * 2;
    const brAt = offsets.get(sigNum) + text.indexOf(placeholderBR);
    const br = `[0 ${contentsAt} ${contentsEnd} ${out.length - contentsEnd}]`;
    if (br.length > placeholderBR.length) throw new PdfError('unsupported', 'the PDF is too large');
    out.set(ascii(br.padEnd(placeholderBR.length, ' ')), brAt);
    const digest = new Uint8Array(await subtle.digest('SHA-256', concat(out.subarray(0, contentsAt), out.subarray(contentsEnd))));

    const certHash = new Uint8Array(await subtle.digest('SHA-256', certificate));
    const sha256Alg = der.seq(der.oid(OID.sha256));
    const attrs = [
      der.seq(der.oid(OID.contentType), der.set(der.oid(OID.data))),
      der.seq(der.oid(OID.messageDigest), der.set(der.octets(digest))),
      der.seq(der.oid(OID.signingCertificateV2), der.set(der.seq(der.seq(der.seq(
        der.octets(certHash),
        der.seq(der.seq(der.tlv(0xa4, cert.issuer)), cert.serial),
      ))))),
    ];
    const signedAttrs = der.setOf(...attrs);
    const { signature, algorithm } = await signHash(new Uint8Array(await subtle.digest('SHA-256', signedAttrs)));
    if (algorithm !== 'rsassa-pss-sha256') throw new PdfError('unsupported', `a ${algorithm} signature`);
    const salt = await pssSalt(cert.spki, signedAttrs, signature);
    if (salt === null) throw new PdfError('bad_signature', 'the signature does not match the certificate');

    const pss = der.seq(der.oid(OID.rsaPss), der.seq(
      der.explicit(0, sha256Alg),
      der.explicit(1, der.seq(der.oid(OID.mgf1), sha256Alg)),
      der.explicit(2, der.int(salt)),
    ));
    const signerInfo = der.seq(
      der.int(1),
      der.seq(cert.issuer, cert.serial),
      sha256Alg,
      concat(new Uint8Array([0xa0]), signedAttrs.subarray(1)), // the same SET, tagged [0] IMPLICIT
      pss,
      der.octets(signature),
    );
    const cms = der.seq(der.oid(OID.signedData), der.explicit(0, der.seq(
      der.int(1),
      der.set(sha256Alg),
      der.seq(der.oid(OID.data)),
      der.tlv(0xa0, certificate),
      der.set(signerInfo),
    )));
    if (cms.length > CONTENTS_BYTES) throw new PdfError('unsupported', 'the signature is larger than its place');
    out.set(ascii(hex(cms)), contentsAt + 1);
    return { pdf: out, field: name, salt, signer: cert.subjectName, issuer: cert.issuerName };
  }

  /** The PSS salt length the card used, or null if the signature doesn't verify at all. */
  async function pssSalt(spki, data, signature) {
    const key = await subtle.importKey('spki', spki, { name: 'RSA-PSS', hash: 'SHA-256' }, false, ['verify']);
    const most = signature.length - 32 - 2;
    const tries = [...new Set([32, 0, 20, 64, most, ...Array.from({ length: most + 1 }, (_, i) => i)])];
    for (const saltLength of tries) {
      if (saltLength < 0 || saltLength > most) continue;
      if (await subtle.verify({ name: 'RSA-PSS', saltLength }, key, signature, data)) return saltLength;
    }
    return null;
  }

  return { PdfError, inspect, sign, certificateParts, der };
})();
if (typeof module === 'object') module.exports = CardSignerPdf;
