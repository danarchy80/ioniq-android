package com.ioniq.obd

import com.ioniq.data.model.ChargingState
import org.junit.Assert.*
import org.junit.Test

class UdsFrameParserTest {

    @Test
    fun parsesIsoTpMultiFrameWith3HexDigitLengthHeaderAndHexFrameIndices() {
        // Real ELM327 multi-frame format (ATH0, ATS0):
        // 03E = 62 total bytes (3 header bytes "620101" + 59 payload bytes)
        val payloadBytes = MutableList(59) { 0x00 }
        payloadBytes[4] = 160                  // socBms = 80.0%
        payloadBytes[9] = 0xC0                 // charging + DC plug
        payloadBytes[10] = 0xF8; payloadBytes[11] = 0x30 // current = -2000 -> -200.0 A
        payloadBytes[12] = 0x1D; payloadBytes[13] = 0x4C // voltage = 7500 -> 750.0 V
        payloadBytes[14] = 32                  // tempMax = 32 °C
        payloadBytes[15] = 28                  // tempMin = 28 °C
        payloadBytes[23] = 205                 // cellMaxV = 4.10 V
        payloadBytes[25] = 204                 // cellMinV = 4.08 V
        payloadBytes[57] = 0x03; payloadBytes[58] = 0xE8 // insulation = 1000 kΩ

        val fullMessage = listOf(0x62, 0x01, 0x01) + payloadBytes
        // Split into ISO-TP frames: 6 bytes in frame 0, 7 bytes per consecutive frame, plus trailing 0xAA padding
        val firstChunk = fullMessage.take(6).joinToString("") { "%02X".format(it) }
        val restChunks = fullMessage.drop(6).chunked(7).mapIndexed { idx, chunk ->
            val padded = if (chunk.size < 7) chunk + List(7 - chunk.size) { 0xAA } else chunk
            val hexIdx = "%X".format(idx + 1)
            "$hexIdx:" + padded.joinToString("") { "%02X".format(it) }
        }
        val rawElm = "03E\r0:$firstChunk\r" + restChunks.joinToString("\r") + ">"

        val main = BmsParsers.parseMain(rawElm)
        assertNotNull("Expected multi-frame BMS 220101 to parse cleanly", main)
        assertEquals(80.0f, main!!.socBms!!, 0.01f)
        assertEquals(-200.0f, main.currentA!!, 0.01f)
        assertEquals(750.0f, main.voltageV!!, 0.01f)
        assertEquals(32.0f, main.tempMaxC!!, 0.01f)
        assertEquals(28.0f, main.tempMinC!!, 0.01f)
        assertEquals(4.10f, main.cellMaxV!!, 0.01f)
        assertEquals(4.08f, main.cellMinV!!, 0.01f)
        assertEquals(1000, main.insulationResistanceKohm)
        assertEquals(150.0f, BmsParsers.computeBatteryPowerKw(main)!!, 0.01f)
        assertEquals(ChargingState.CHARGING_DC, BmsParsers.deriveChargingState(main))
    }

    @Test
    fun parsesSpacedMultiFrameAndTruncatesIsoTpPaddingForVin() {
        // 17-char Hyundai VIN "KM8KR4A56RU123456" -> 3 header + 17 payload = 20 (0x014) bytes.
        // Trailing CAN padding 0x55 ('U') in frame 2 would corrupt VIN to 18 chars if not truncated!
        val vin = "KM8KR4A56RU123456"
        val msg = listOf(0x62, 0xF1, 0x90) + vin.map { it.code }
        val f0 = msg.take(6).joinToString(" ") { "%02X".format(it) }
        val f1 = msg.drop(6).take(7).joinToString(" ") { "%02X".format(it) }
        val f2 = (msg.drop(13) + listOf(0x55)).joinToString(" ") { "%02X".format(it) }
        val raw = "014 0: $f0 1: $f1 2: $f2"

        assertEquals(vin, ObdParser.extractVin(raw))
    }

    @Test
    fun handlesHexFrameIndicesAboveNine() {
        // 12 frames (0: through B:)
        val frames = (0..11).map { idx ->
            val prefix = "%X:".format(idx)
            val data = if (idx == 0) "620102000102" else "03040506070809"
            prefix + data
        }
        val raw = "053 " + frames.joinToString(" ")
        val payload = UdsFrameParser.extractUdsPayload(raw, expectedDid = 0x0102)
        assertNotNull(payload)
        assertEquals(0x53 - 3, payload!!.size)
    }

    @Test
    fun stripsMode22AndMode01HeadersAndOptionalEcho() {
        // Mode 22 single-frame response: 62 01 05 03 20 -> 800 / 10 = 80.0%
        assertEquals(80.0f, ObdParser.parseSoc("6201050320")!!, 0.01f)
        assertEquals(80.0f, ObdParser.parseSoc("220105 62 01 05 03 20")!!, 0.01f)

        // Mode 01 speed: 41 0D 3C -> 60 km/h
        val resp = ObdParser.parseResponse("010D", "41 0D 3C")
        assertNull(resp.error)
        assertEquals(60.0f, resp.value!!, 0.01f)
    }

    @Test
    fun rejectsNegativeUdsResponsesWrongDidAndElmErrors() {
        assertNull(UdsFrameParser.extractUdsPayload("7F 22 31", expectedDid = 0x0101))
        assertNull(UdsFrameParser.extractUdsPayload("620102" + "AA".repeat(60), expectedDid = 0x0101))
        assertNull(UdsFrameParser.extractUdsPayload("NO DATA"))
        assertNull(UdsFrameParser.extractUdsPayload("SEARCHING... STOPPED"))
        assertNull(UdsFrameParser.extractUdsPayload("UNABLE TO CONNECT"))
        assertNull(UdsFrameParser.extractUdsPayload("?"))
    }
}
