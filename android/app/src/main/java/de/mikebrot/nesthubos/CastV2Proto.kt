package de.mikebrot.nesthubos

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException

/**
 * Spec-compliant Protobuf wire-format encoder/decoder for Google Cast V2 `CastMessage`:
 *   1: protocol_version (enum/varint, 0 = CASTV2_1_0)
 *   2: source_id (string)
 *   3: destination_id (string)
 *   4: namespace (string)
 *   5: payload_type (enum/varint, 0 = STRING, 1 = BINARY)
 *   6: payload_utf8 (string)
 *   7: payload_binary (bytes)
 */
data class CastV2Message(
    val protocolVersion: Int = 0,
    val sourceId: String,
    val destinationId: String,
    val namespace: String,
    val payloadType: Int = 0,
    val payloadUtf8: String? = null,
    val payloadBinary: ByteArray? = null,
)

object CastV2Proto {

    const val PROTOCOL_VERSION_CASTV2_1_0 = 0
    const val PAYLOAD_TYPE_STRING = 0
    const val PAYLOAD_TYPE_BINARY = 1

    fun encode(msg: CastV2Message): ByteArray {
        val out = ByteArrayOutputStream()
        writeVarintField(out, 1, msg.protocolVersion)
        writeStringField(out, 2, msg.sourceId)
        writeStringField(out, 3, msg.destinationId)
        writeStringField(out, 4, msg.namespace)
        writeVarintField(out, 5, msg.payloadType)
        if (msg.payloadType == PAYLOAD_TYPE_STRING && msg.payloadUtf8 != null) {
            writeStringField(out, 6, msg.payloadUtf8)
        } else if (msg.payloadType == PAYLOAD_TYPE_BINARY && msg.payloadBinary != null) {
            writeBytesField(out, 7, msg.payloadBinary)
        }
        return out.toByteArray()
    }

    fun decode(bytes: ByteArray): CastV2Message {
        var protocolVersion = 0
        var sourceId = ""
        var destinationId = ""
        var namespace = ""
        var payloadType = 0
        var payloadUtf8: String? = null
        var payloadBinary: ByteArray? = null

        var pos = 0
        while (pos < bytes.size) {
            val (tag, nextAfterTag) = readVarint(bytes, pos)
            pos = nextAfterTag
            val fieldNumber = tag ushr 3
            val wireType = tag and 0x07

            when (wireType) {
                0 -> {
                    val (value, nextPos) = readVarint(bytes, pos)
                    pos = nextPos
                    when (fieldNumber) {
                        1 -> protocolVersion = value
                        5 -> payloadType = value
                    }
                }
                2 -> {
                    val (len, afterLen) = readVarint(bytes, pos)
                    if (len < 0 || afterLen + len > bytes.size) {
                        throw IOException("Malformed CastMessage length-delimited field")
                    }
                    val slice = bytes.copyOfRange(afterLen, afterLen + len)
                    pos = afterLen + len
                    when (fieldNumber) {
                        2 -> sourceId = String(slice, Charsets.UTF_8)
                        3 -> destinationId = String(slice, Charsets.UTF_8)
                        4 -> namespace = String(slice, Charsets.UTF_8)
                        6 -> payloadUtf8 = String(slice, Charsets.UTF_8)
                        7 -> payloadBinary = slice
                    }
                }
                1 -> pos += 8
                5 -> pos += 4
                else -> throw IOException("Unsupported protobuf wireType=$wireType")
            }
        }

        return CastV2Message(
            protocolVersion = protocolVersion,
            sourceId = sourceId,
            destinationId = destinationId,
            namespace = namespace,
            payloadType = payloadType,
            payloadUtf8 = payloadUtf8,
            payloadBinary = payloadBinary,
        )
    }

    fun writeFramed(output: DataOutputStream, msg: CastV2Message) {
        val payload = encode(msg)
        output.writeInt(payload.size)
        output.write(payload)
        output.flush()
    }

    fun readFramed(input: DataInputStream): CastV2Message {
        val length = input.readInt()
        if (length <= 0 || length > 4 * 1024 * 1024) {
            throw IOException("Invalid CastV2 frame length: $length")
        }
        val buf = ByteArray(length)
        input.readFully(buf)
        return decode(buf)
    }

    private fun writeVarintField(out: ByteArrayOutputStream, fieldNumber: Int, value: Int) {
        writeVarint(out, (fieldNumber shl 3) or 0)
        writeVarint(out, value)
    }

    private fun writeStringField(out: ByteArrayOutputStream, fieldNumber: Int, value: String) {
        writeBytesField(out, fieldNumber, value.toByteArray(Charsets.UTF_8))
    }

    private fun writeBytesField(out: ByteArrayOutputStream, fieldNumber: Int, value: ByteArray) {
        writeVarint(out, (fieldNumber shl 3) or 2)
        writeVarint(out, value.size)
        out.write(value)
    }

    private fun writeVarint(out: ByteArrayOutputStream, rawValue: Int) {
        var v = rawValue
        while ((v and 0x7F.inv()) != 0) {
            out.write((v and 0x7F) or 0x80)
            v = v ushr 7
        }
        out.write(v and 0x7F)
    }

    private fun readVarint(bytes: ByteArray, startPos: Int): Pair<Int, Int> {
        var result = 0
        var shift = 0
        var pos = startPos
        while (pos < bytes.size && shift < 35) {
            val b = bytes[pos++].toInt()
            result = result or ((b and 0x7F) shl shift)
            if ((b and 0x80) == 0) {
                return result to pos
            }
            shift += 7
        }
        throw IOException("Truncated varint in CastMessage")
    }
}
