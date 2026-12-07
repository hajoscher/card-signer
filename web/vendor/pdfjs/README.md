# pdf.js (vendored)

PDF.js 6.5.438 by Mozilla, Apache-2.0 (see `LICENSE`), from the npm package `pdfjs-dist`:
`build/pdf.min.mjs` and `build/pdf.worker.min.mjs`, unchanged. The demo page uses it only to
draw the PDF's pages, so the person can place the signature. Signing doesn't use it
(`../../pdf-sign.js`).

Left out on purpose: the standard fonts, cMaps and wasm decoders. The page allows no
network requests, so PDFs that rely on fonts they don't embed are drawn with system fonts,
and some JPEG 2000 or JBIG2 images may not show in the preview. The signed PDF isn't affected.

To update: `npm pack pdfjs-dist`, then copy the two files and `LICENSE` over these.
