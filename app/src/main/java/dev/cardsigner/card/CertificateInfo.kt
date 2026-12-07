package dev.cardsigner.card

import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.ASN1OctetString
import org.bouncycastle.asn1.ASN1Sequence
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x500.style.BCStyle
import java.security.cert.X509Certificate

/** Reads the EU qualified-certificate statements (ETSI EN 319 412-5) from an X.509 certificate. */
object CertificateInfo {
    const val QC_STATEMENTS = "1.3.6.1.5.5.7.1.3"
    const val QC_COMPLIANCE = "0.4.0.1862.1.1"
    const val QC_SSCD = "0.4.0.1862.1.4"

    fun qcStatementIds(cert: X509Certificate): Set<String> {
        val ext = cert.getExtensionValue(QC_STATEMENTS) ?: return emptySet()
        val seq = ASN1Sequence.getInstance(ASN1OctetString.getInstance(ext).octets)
        return seq.mapNotNull { st ->
            (ASN1Sequence.getInstance(st).getObjectAt(0) as? ASN1ObjectIdentifier)?.id
        }.toSet()
    }

    /** Qualified certificate, key in a qualified signature creation device, usable for non-repudiation. */
    fun isQualifiedSignature(cert: X509Certificate): Boolean {
        val ids = qcStatementIds(cert)
        val nonRepudiation = cert.keyUsage?.getOrNull(1) == true
        return QC_COMPLIANCE in ids && QC_SSCD in ids && nonRepudiation
    }

    fun commonName(principal: javax.security.auth.x500.X500Principal): String {
        val name = X500Name.getInstance(principal.encoded)
        return name.getRDNs(BCStyle.CN).firstOrNull()?.first?.value?.toString()
            ?: name.getRDNs(BCStyle.O).firstOrNull()?.first?.value?.toString()
            ?: principal.name
    }
}
