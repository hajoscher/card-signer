"""Writes signed-once.pdf: classic.pdf signed once by pyHanko (PAdES, RSASSA-PSS) with the demo key,
so the tests add a second signature to a PDF signed elsewhere.

    <python with pyHanko> make_signed_once.py, in this folder.
"""
import logging
import os

from pyhanko.sign import signers
from pyhanko.sign.fields import SigSeedSubFilter
from pyhanko.pdf_utils.incremental_writer import IncrementalPdfFileWriter
from pyhanko_certvalidator.registry import SimpleCertificateStore
from asn1crypto import x509, keys

logging.disable(logging.CRITICAL)
ASSETS = os.path.join(os.path.dirname(os.path.abspath(__file__)), "../../../../app/src/main/assets")
with open(os.path.join(ASSETS, "demo_signer.crt"), "rb") as f:
    cert = x509.Certificate.load(f.read())
with open(os.path.join(ASSETS, "demo_signer.pk8"), "rb") as f:
    der = f.read()
key = keys.PrivateKeyInfo.load(der)
signer = signers.SimpleSigner(
    signing_cert=cert, signing_key=key, cert_registry=SimpleCertificateStore.from_certs([cert]),
    prefer_pss=True,
)
with open("classic.pdf", "rb") as src:
    signed = signers.sign_pdf(IncrementalPdfFileWriter(src), signers.PdfSignatureMetadata(field_name="Signature1", subfilter=SigSeedSubFilter.PADES),
                              signer=signer)
with open("signed-once.pdf", "wb") as out:
    out.write(signed.getbuffer())
print("signed-once.pdf")
