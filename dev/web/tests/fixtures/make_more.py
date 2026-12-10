"""Writes rotated.pdf (one page, /Rotate 90) and form.pdf (two empty signature fields).

form.pdf: "Landlord" is a field and its widget in one object; "Tenant" is a field whose widget
is a kid. python3 make_more.py, in this folder.
"""


def write(name, objects):
    out = bytearray(b"%PDF-1.7\n%\xe2\xe3\xcf\xd3\n")
    offsets = []
    for i, body in enumerate(objects, 1):
        offsets.append(len(out))
        if isinstance(body, tuple):
            head, data = body
            out += f"{i} 0 obj\n{head[:-2]} /Length {len(data)}>>\nstream\n".encode() + data + b"\nendstream\nendobj\n"
        else:
            out += f"{i} 0 obj\n{body}\nendobj\n".encode()
    xref = len(out)
    out += f"xref\n0 {len(objects) + 1}\n0000000000 65535 f\r\n".encode()
    out += b"".join(f"{o:010d} 00000 n\r\n".encode() for o in offsets)
    out += f"trailer\n<</Size {len(objects) + 1} /Root 1 0 R>>\nstartxref\n{xref}\n%%EOF\n".encode()
    with open(name, "wb") as f:
        f.write(out)


text = b"BT /F1 18 Tf 72 760 Td (A test page) Tj ET"
write("rotated.pdf", [
    "<</Type /Catalog /Pages 2 0 R>>",
    "<</Type /Pages /Kids [3 0 R] /Count 1>>",
    "<</Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Rotate 90 /Contents 4 0 R /Resources <</Font <</F1 5 0 R>>>>>>",
    ("<<>>", text),
    "<</Type /Font /Subtype /Type1 /BaseFont /Helvetica>>",
])

form_text = b"BT /F1 18 Tf 72 760 Td (A tenancy form) Tj ET\n70 100 m 250 100 l 330 100 m 510 100 l S"
write("form.pdf", [
    "<</Type /Catalog /Pages 2 0 R /AcroForm <</Fields [6 0 R 7 0 R]>>>>",
    "<</Type /Pages /Kids [3 0 R] /Count 1>>",
    "<</Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Contents 4 0 R /Resources <</Font <</F1 5 0 R>>>> /Annots [6 0 R 8 0 R]>>",
    ("<<>>", form_text),
    "<</Type /Font /Subtype /Type1 /BaseFont /Helvetica>>",
    "<</Type /Annot /Subtype /Widget /FT /Sig /T (Landlord) /Rect [70 100 250 150] /F 4 /P 3 0 R>>",
    "<</FT /Sig /T (Tenant) /Kids [8 0 R]>>",
    "<</Type /Annot /Subtype /Widget /Parent 7 0 R /Rect [330 100 510 150] /F 4 /P 3 0 R>>",
])
