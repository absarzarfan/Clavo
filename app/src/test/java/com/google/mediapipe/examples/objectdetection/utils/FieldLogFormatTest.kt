package com.google.mediapipe.examples.objectdetection.utils

import java.io.StringReader
import java.io.StringWriter
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FieldLogFormatTest {
    private val utc = FieldLogFormat.isoFormatter(TimeZone.getTimeZone("UTC"))

    @Test
    fun csvField_plainTextIsNotQuoted() {
        assertEquals("abc=1;d=2", FieldLogFormat.csvField("abc=1;d=2"))
    }

    @Test
    fun csvField_commaIsQuoted() {
        assertEquals("\"a,b\"", FieldLogFormat.csvField("a,b"))
    }

    @Test
    fun csvField_quoteIsDoubledAndQuoted() {
        assertEquals("\"dia bilang \"\"ya\"\"\"", FieldLogFormat.csvField("dia bilang \"ya\""))
    }

    @Test
    fun csvLine_hasSixColumnsAndIsoUtc() {
        val e = LogEvent(1_700_000_000_123L, 1500, "deteksi", "Camera", "model=Cengkeh;jumlah=2")
        assertEquals(
            "2023-11-14T22:13:20.123Z,1700000000123,1500,deteksi,Camera,model=Cengkeh;jumlah=2",
            FieldLogFormat.csvLine(e, utc)
        )
    }

    @Test
    fun csvLine_messageWithCommaAndQuoteRoundTrips() {
        val e = LogEvent(0L, 7, "usb", "webcam", "detail=a,b \"c\"")
        val cols = FieldLogFormat.parseCsvLine(FieldLogFormat.csvLine(e, utc))
        assertEquals(6, cols.size)
        assertEquals("detail=a,b \"c\"", cols[5])
        assertEquals("7", cols[2])
    }

    @Test
    fun message_sanitizesSemicolonAndNewline() {
        assertEquals("a=x,y z;b=2", FieldLogFormat.message("a" to "x;y\nz", "b" to 2))
    }

    @Test
    fun message_nullValueIsEmpty() {
        assertEquals("k=", FieldLogFormat.message("k" to null))
    }

    @Test
    fun detectionMessage_limitsToTenClassesButCountsAll() {
        val dets = (1..12).map { "k$it" to 0.5f }
        val msg = FieldLogFormat.detectionMessage("Cengkeh", 130, dets)
        assertTrue(msg.startsWith("model=Cengkeh;infer_ms=130;jumlah=12;kelas=k1:0.50|k2:0.50"))
        assertTrue(msg.contains("k10:0.50"))
        assertTrue(!msg.contains("k11"))
    }

    @Test
    fun detectionMessage_noDetections() {
        assertEquals("model=M;infer_ms=5;jumlah=0;kelas=", FieldLogFormat.detectionMessage("M", 5, emptyList()))
    }

    @Test
    fun txtLine_format() {
        assertEquals("[01:02.345] deteksi Camera model=X", FieldLogFormat.txtLine(62_345, "deteksi", "Camera", "model=X"))
    }

    @Test
    fun txtLine_minutesBeyondSixtyAndNegative() {
        assertEquals("[125:00.000] a b c", FieldLogFormat.txtLine(125 * 60_000L, "a", "b", "c"))
        assertEquals("[00:00.000] a b c", FieldLogFormat.txtLine(-5, "a", "b", "c"))
    }

    @Test
    fun csvToTxt_convertsAndSkipsHeaderAndBrokenLines() {
        val csv = FieldLogFormat.CSV_HEADER + "\n" +
            "2023-11-14T22:13:20.123Z,1,1500,usb,webcam,\"detail=a,b\"\n" +
            "\n" +
            "terpotong,2,3\n" +
            "2023-11-14T22:13:21.000Z,2,2000,aplikasi,app,pause\n"
        val out = StringWriter()
        val n = FieldLogFormat.csvToTxt(StringReader(csv), out)
        assertEquals(2, n)
        assertEquals(
            "[00:01.500] usb webcam detail=a,b\n[00:02.000] aplikasi app pause\n",
            out.toString()
        )
    }

    @Test
    fun parseCsvLine_emptyFieldsAndEscapedQuotes() {
        assertEquals(listOf("a", "", "b\"c"), FieldLogFormat.parseCsvLine("a,,\"b\"\"c\""))
    }

    @Test
    fun usbKind_mapsKnownEventsAndIgnoresNoise() {
        assertEquals("attach", FieldLogFormat.usbKind("ATTACHED", ""))
        assertEquals("detach", FieldLogFormat.usbKind("DETACHED", ""))
        assertEquals("permission", FieldLogFormat.usbKind("usb-request-permission", ""))
        assertEquals("open", FieldLogFormat.usbKind("connect-result", "OK"))
        assertEquals("stall", FieldLogFormat.usbKind("decision-stall", ""))
        assertEquals("retry", FieldLogFormat.usbKind("decision-retry", ""))
        assertEquals("gave-up", FieldLogFormat.usbKind("connect-gave-up", ""))
        assertEquals("error", FieldLogFormat.usbKind("camera-closed", "error=boom"))
        assertEquals("closed", FieldLogFormat.usbKind("camera-closed", "error=null"))
        assertNull(FieldLogFormat.usbKind("decision-ignore", ""))
    }
}
