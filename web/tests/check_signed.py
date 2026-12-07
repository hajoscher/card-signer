"""Checks PDFs signed by pdf-sign.js with pyHanko's validator: check_signed.py <trusted cert> <pdf>...

Every signature must be intact, valid and trusted (the trusted certificate is the debug test
key's), and later changes must be ones a signature allows. Prints one line per signature.
"""
import logging
import sys

from asn1crypto import x509
from pyhanko.pdf_utils.reader import PdfFileReader
from pyhanko.sign.validation import validate_pdf_signature
from pyhanko_certvalidator import ValidationContext

logging.disable(logging.CRITICAL)
trust = x509.Certificate.load(open(sys.argv[1], 'rb').read())
for path in sys.argv[2:]:
    with open(path, 'rb') as f:
        reader = PdfFileReader(f)
        for s in reader.embedded_signatures:
            st = validate_pdf_signature(s, ValidationContext(trust_roots=[trust]))
            algo = s.signer_info['signature_algorithm']
            ok = st.intact and st.valid and st.trusted and st.docmdp_ok is not False
            level = st.modification_level.name if st.modification_level else '?'
            print(f"{'ok  ' if ok else 'FAIL'} {path.rsplit('/', 1)[-1]} {s.field_name}: intact {st.intact}, valid {st.valid}, "
                  f"trusted {st.trusted}, {algo['algorithm'].native} salt {algo['parameters']['salt_length'].native}, "
                  f"later changes {level}, coverage {st.coverage.name}")
