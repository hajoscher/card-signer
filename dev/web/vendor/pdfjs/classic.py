"""Turns pdf.js's ES module builds into classic scripts, so the page also works opened as a file.

    python3 classic.py pdf.min.mjs pdf.worker.min.mjs   (from pdfjs-dist's build/)

Writes pdf.min.js (sets globalThis.pdfjsLib) and pdf.worker.min.js (sets globalThis.pdfjsWorker,
as the original does; inside a Worker it starts itself, as the original does). Chrome refuses
modules and module workers on file:// pages; there the page loads the worker script itself and
pdf.js runs it on the page. The other changes: each file is wrapped in a strict function scope
(they share top-level names), the trailing export goes, and import.meta.url (used by Node and by
optional decoders) becomes self.location.href.
"""
import re
import sys


def convert(text: str, worker: bool) -> str:
    exports = list(re.finditer(r"export\s*\{([^}]*)\};?\s*$", text))
    if len(exports) != 1:
        sys.exit("expected one trailing export")
    m = exports[0]
    body = text[: m.start()].replace("import.meta.url", "self.location.href")
    if "import.meta" in body or re.search(r"(^|[;}])\s*(import\s*[{*]|import\s+\w+\s+from|export\s*\{|export\s+(default|const|let|var|function|class)\b)", body):
        sys.exit("another module statement: check by hand")
    # Each in a scope of its own, strict, as a module is: the two files share top-level names.
    if worker:
        return '(() => {"use strict";\n' + body + "\n})();\n"
    pairs = []
    for item in m.group(1).split(","):
        local, _, public = item.strip().partition(" as ")
        pairs.append(f"{(public or local).strip()}:{local.strip()}")
    return '(() => {"use strict";\n' + body + "globalThis.pdfjsLib={" + ",".join(pairs) + "};\n})();\n"


for path in sys.argv[1:]:
    with open(path, encoding="utf-8") as f:
        src = f.read()
    out = path.removesuffix(".mjs") + ".js"
    with open(out, "w", encoding="utf-8") as f:
        f.write(convert(src, "worker" in path))
    print(out)
