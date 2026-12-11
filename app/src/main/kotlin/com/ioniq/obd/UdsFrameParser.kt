package com.ioniq.obd

/**
 * Single source of truth for cleaning ELM327 responses, reassembling ISO-TP
 * multi-frame messages, and stripping UDS / OBD-II positive response headers.
 *
 * Handles:
 *  - Single-frame responses with spaces on or off (`6201050320`, `62 01 05 03 20`)
 *  - Multi-frame ISO-TP responses with 3-hex-digit byte length headers and hex
 *    frame indices (`03E 0:620101... 1:... A:...`, or spaced `03E 0: 62 01 01 ...`)
 *  - ISO-TP trailing CAN padding truncation when the 3-hex-digit length header is present
 *  - Command echo removal (`ATE1` fallback)
 *  - ELM327 status/error rejection (`NO DATA`, `STOPPED`, `UNABLE TO CONNECT`, `?`, etc.)
 *  - UDS negative response rejection (`7F <service> <NRC>`)
 */
object UdsFrameParser {

    private val ERROR_TOKENS = arrayOf(
        "UNABLE TO CONNECT",
        "BUS INIT",
        "BUS ERROR",
        "CAN ERROR",
        "BUFFER FULL",
        "DATA ERROR",
        "ACT ALERT",
        "LV RESET",
        "NO DATA",
        "STOPPED",
        "ERROR",
        "?"
    )

    private val SEARCHING_REGEX = Regex("SEARCHING\\.*", RegexOption.IGNORE_CASE)
    private val WHITESPACE_REGEX = Regex("\\s+")
    private val THREE_HEX_LEN_REGEX = Regex("^[0-9A-Fa-f]{3}$")
    private val FRAME_TOKEN_REGEX = Regex("^([0-9A-Fa-f]{1,2}):([0-9A-Fa-f]*)$")
    private val PURE_HEX_REGEX = Regex("^[0-9A-Fa-f]+$")

    /**
     * True when [raw] is blank, contains an ELM327 error token, or cannot be
     * reassembled into at least one valid byte.
     */
    fun isErrorResponse(raw: String?): Boolean = reassembleBytes(raw) == null

    /**
     * Reassemble an ELM327 response (single-frame or ISO-TP multi-frame) into
     * raw message bytes (including the `62 <DID>` or `41 <PID>` service header).
     * Returns null on ELM errors, malformed hex, or empty payloads.
     */
    fun reassembleBytes(raw: String?): List<Int>? {
        if (raw.isNullOrBlank()) return null

        val normalized = raw
            .replace('\r', ' ')
            .replace('\n', ' ')
            .replace(">", " ")
            .replace(SEARCHING_REGEX, " ")
            .trim()

        if (normalized.isEmpty()) return null
        val upper = normalized.uppercase()
        if (ERROR_TOKENS.any { upper.contains(it) }) return null

        val tokens = normalized.split(WHITESPACE_REGEX).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return null

        val hasFrameMarkers = tokens.any { FRAME_TOKEN_REGEX.matches(it) }
        val hexBuilder = StringBuilder(normalized.length)
        var isoTpLength: Int? = null

        if (hasFrameMarkers) {
            var seenFirstFrame = false
            for (token in tokens) {
                val frameMatch = FRAME_TOKEN_REGEX.matchEntire(token)
                if (!seenFirstFrame) {
                    if (frameMatch != null) {
                        seenFirstFrame = true
                        hexBuilder.append(frameMatch.groupValues[2])
                    } else if (isoTpLength == null && THREE_HEX_LEN_REGEX.matches(token)) {
                        isoTpLength = token.toInt(16)
                    }
                    // Ignore any echoed command bytes appearing before the first frame marker.
                } else {
                    if (frameMatch != null) {
                        hexBuilder.append(frameMatch.groupValues[2])
                    } else if (PURE_HEX_REGEX.matches(token)) {
                        hexBuilder.append(token)
                    } else {
                        return null
                    }
                }
            }
        } else {
            for (token in tokens) {
                if (!PURE_HEX_REGEX.matches(token)) return null
                hexBuilder.append(token)
            }
        }

        if (hexBuilder.length < 2 || hexBuilder.length % 2 != 0) return null

        val bytes = ArrayList<Int>(hexBuilder.length / 2)
        var i = 0
        while (i < hexBuilder.length) {
            val byteVal = hexBuilder.substring(i, i + 2).toIntOrNull(16) ?: return null
            bytes.add(byteVal)
            i += 2
        }

        val declaredLen = isoTpLength
        return if (declaredLen != null && declaredLen in 3..bytes.size) {
            bytes.subList(0, declaredLen).toList()
        } else {
            bytes
        }
    }

    /**
     * Extract UDS Mode 22 (`ReadDataByIdentifier`) payload bytes AFTER the
     * 3-byte `62 <DID hi> <DID lo>` positive response header.
     *
     * @param expectedDid Optional 16-bit DID (e.g. `0x0101`, `0xB002`). When provided,
     *                    responses for any other DID are rejected (returns null).
     */
    fun extractUdsPayload(raw: String?, expectedDid: Int? = null): List<Int>? {
        var bytes = reassembleBytes(raw) ?: return null
        if (bytes.isEmpty() || bytes[0] == 0x7F) return null

        // Strip optional 3-byte Mode 22 command echo (22 <hi> <lo>) if ATE0 wasn't active.
        if (bytes.size >= 6 && bytes[0] == 0x22 && bytes[3] == 0x62) {
            if (expectedDid == null ||
                (bytes[1] == ((expectedDid shr 8) and 0xFF) && bytes[2] == (expectedDid and 0xFF))
            ) {
                bytes = bytes.drop(3)
            }
        }

        if (bytes.size < 3 || bytes[0] != 0x62) return null
        if (expectedDid != null) {
            val hi = (expectedDid shr 8) and 0xFF
            val lo = expectedDid and 0xFF
            if (bytes[1] != hi || bytes[2] != lo) return null
        }

        return bytes.drop(3)
    }

    /**
     * Extract payload bytes for any OBD-II / UDS request string (e.g. `"010D"`, `"220105"`).
     * Verifies the positive response service byte (`requestMode + 0x40`) and echoed PID/DID.
     */
    fun extractObdPayload(raw: String?, requestHex: String): List<Int>? {
        val cleanReq = requestHex.replace(" ", "").trim()
        if (cleanReq.length < 4 || cleanReq.length % 2 != 0 || !PURE_HEX_REGEX.matches(cleanReq)) {
            return null
        }
        val reqBytes = cleanReq.chunked(2).map { it.toInt(16) }
        val expectedHeader = listOf((reqBytes[0] + 0x40) and 0xFF) + reqBytes.drop(1)

        var bytes = reassembleBytes(raw) ?: return null
        if (bytes.isEmpty() || bytes[0] == 0x7F) return null

        // Strip optional command echo if present ahead of the positive response header.
        if (bytes.size >= reqBytes.size + expectedHeader.size &&
            bytes.subList(0, reqBytes.size) == reqBytes
        ) {
            bytes = bytes.drop(reqBytes.size)
        }

        if (bytes.size < expectedHeader.size) return null
        if (bytes.subList(0, expectedHeader.size) != expectedHeader) return null

        return bytes.drop(expectedHeader.size)
    }
}
