package dev.cardsigner.card

import android.nfc.TagLostException
import net.sf.scuba.smartcards.CardServiceException
import net.sf.scuba.smartcards.CommandAPDU
import net.sf.scuba.smartcards.IsoDepCardService
import net.sf.scuba.smartcards.ResponseAPDU
import org.jmrtd.PACEKeySpec
import org.jmrtd.PassportService
import org.jmrtd.lds.CardAccessFile
import org.jmrtd.lds.PACEInfo
import java.io.IOException

/*
 * The PACE secure channel and the plain ISO 7816 commands sent through it, shared by reading the
 * card and signing with it (CardSigner). From Pluma (ewallet), unchanged but for the error texts.
 */

internal fun newService(cardService: IsoDepCardService) = PassportService(
    cardService,
    PassportService.NORMAL_MAX_TRANCEIVE_LENGTH,
    PassportService.DEFAULT_MAX_BLOCKSIZE,
    false,
    false,
).also { it.open() }

internal fun readPaceInfos(service: PassportService): List<PACEInfo> {
    val access = try {
        CardAccessFile(service.getInputStream(PassportService.EF_CARD_ACCESS, PassportService.DEFAULT_MAX_BLOCKSIZE))
    } catch (e: Exception) {
        if (e is CardServiceException && e.cause is TagLostException) throw CardReadError.CardMoved(e)
        throw CardReadError.NotSupported("no EF.CardAccess")
    }
    return access.securityInfos.filterIsInstance<PACEInfo>()
        .ifEmpty { throw CardReadError.NotSupported("no PACE") }
}

internal fun doPace(service: PassportService, can: String, paceInfos: List<PACEInfo>) {
    val key = PACEKeySpec.createCANKey(can)
    var last: Exception? = null
    for (info in paceInfos) {
        try {
            service.doPACE(key, info.objectIdentifier, PACEInfo.toParameterSpec(info.parameterId), info.parameterId)
            return
        } catch (e: Exception) {
            if (e is CardServiceException && e.cause is TagLostException) throw CardReadError.CardMoved(e)
            last = e
        }
    }
    throw CardReadError.WrongCan(last)
}

/** SELECT (P2=0C, no response data) through the PACE secure-messaging channel. */
internal fun selectWrapped(service: PassportService, p1: Int, fid: Int) {
    val rsp = sendWrapped(service, CommandAPDU(0x00, 0xA4, p1, 0x0C, byteArrayOf((fid shr 8).toByte(), fid.toByte())))
    if (rsp.sw != 0x9000) throw IOException("SELECT P1=%02X %04X: SW %04X".format(p1, fid, rsp.sw))
}

/** READ BINARY of the selected EF in 200-byte chunks (as the sample code does), sized by its DER header. */
internal fun readBinaryWrapped(service: PassportService): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    var total = -1
    while (total < 0 || out.size() < total) {
        val offset = out.size()
        val want = if (total < 0) 8 else minOf(0xC8, total - offset)
        val rsp = sendWrapped(service, CommandAPDU(0x00, 0xB0, offset shr 8, offset and 0xFF, want))
        if (rsp.sw != 0x9000 && rsp.sw != 0x6282) throw IOException("READ BINARY at $offset: SW %04X".format(rsp.sw))
        val data = rsp.data ?: ByteArray(0)
        if (data.isEmpty()) break
        out.write(data)
        if (total < 0) total = derLength(out.toByteArray())
        if (rsp.sw == 0x6282) break
    }
    return out.toByteArray().copyOf(minOf(out.size(), if (total > 0) total else out.size()))
}

internal fun sendWrapped(service: PassportService, cmd: CommandAPDU): ResponseAPDU {
    val wrapper = service.wrapper ?: throw IOException("No secure channel")
    return wrapper.unwrap(service.transmit(wrapper.wrap(cmd)))
}

/** Total length (header + content) of the DER object starting at bytes[0]. */
internal fun derLength(bytes: ByteArray): Int {
    if (bytes.size < 2) return -1
    val first = bytes[1].toInt() and 0xFF
    if (first < 0x80) return 2 + first
    val n = first and 0x7F
    if (bytes.size < 2 + n) return -1
    var len = 0
    for (i in 0 until n) len = (len shl 8) or (bytes[2 + i].toInt() and 0xFF)
    return 2 + n + len
}

internal fun isConnectionLost(e: Throwable, cardService: IsoDepCardService): Boolean {
    var t: Throwable? = e
    while (t != null) {
        if (t is TagLostException) return true
        if (t is Exception && cardService.isConnectionLost(t)) return true
        if (t is IOException && t.message?.contains("Transceive failed", ignoreCase = true) == true) return true
        t = t.cause
    }
    return false
}
