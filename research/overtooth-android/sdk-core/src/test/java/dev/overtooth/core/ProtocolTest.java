package dev.overtooth.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.ByteArrayInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.Test;

/** The wire format, checked against packets made by the host reference (Python) and by the firmware team's endpoint (C). */
public class ProtocolTest {

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(String resource) throws IOException {
        return (List<Map<String, Object>>) Json.parse(TestSupport.resource(resource));
    }

    @Test
    public void parsesEveryReferencePacket() throws IOException {
        for (Map<String, Object> row : rows("otd_vectors.json")) {
            String name = (String) row.get("name");
            byte[] framed = TestSupport.hex((String) row.get("framed_hex"));
            OtdPacket p = OtdPacket.read(new ByteArrayInputStream(framed));
            assertEquals(name, Json.intOf(row, "type", -1), p.type);
            assertEquals(name, Json.intOf(row, "flags", -1), p.flags);
            assertEquals(name, Json.intOf(row, "sequence", -1), p.sequence);
            assertEquals(name, ((Number) row.get("timestamp")).longValue(), p.timestamp);
            assertEquals(name, row.get("payload_hex"), TestSupport.hex(p.payload));
        }
    }

    @Test
    public void writesTheSameBytesAsTheReference() throws IOException {
        for (Map<String, Object> row : rows("otd_vectors.json")) {
            String name = (String) row.get("name");
            OtdPacket p = new OtdPacket(Json.intOf(row, "type", 0), Json.intOf(row, "flags", 0), Json.intOf(row, "sequence", 0),
                    ((Number) row.get("timestamp")).longValue(), TestSupport.hex((String) row.get("payload_hex")));
            assertEquals(name, row.get("framed_hex"), TestSupport.hex(p.frame()));
        }
    }

    @Test
    public void controlPacketsAreWrittenLikeTheReference() throws IOException {
        Map<String, Object> hello = new LinkedHashMap<>();
        hello.put("v", 0);
        String expected = null, start = null;
        for (Map<String, Object> row : rows("otd_vectors.json")) {
            if ("hello_host".equals(row.get("name"))) expected = (String) row.get("framed_hex");
            if ("start_10ms".equals(row.get("name"))) start = (String) row.get("framed_hex");
        }
        assertEquals(expected, TestSupport.hex(OtdPacket.control(OtdPacket.HELLO, hello).frame()));
        // START must echo the offered entry: parse the reference START and write it again
        OtdPacket parsed = OtdPacket.read(new ByteArrayInputStream(TestSupport.hex(start)));
        assertEquals(start, TestSupport.hex(OtdPacket.control(OtdPacket.START, parsed.json()).frame()));
    }

    @Test
    public void framerHandlesAnySplitOfTheStream() throws IOException {
        StringBuilder all = new StringBuilder();
        List<Map<String, Object>> rows = rows("otd_vectors.json");
        for (Map<String, Object> row : rows) all.append((String) row.get("framed_hex"));
        byte[] stream = TestSupport.hex(all.toString());
        for (int chunk : new int[]{1, 2, 3, 7, 64, stream.length}) {
            OtdPacket.Framer framer = new OtdPacket.Framer();
            List<OtdPacket> got = new ArrayList<>();
            for (int at = 0; at < stream.length; at += chunk) {
                OtdPacket p = framer.push(stream, at, Math.min(chunk, stream.length - at));
                while (p != null) {
                    got.add(p);
                    p = framer.push(stream, 0, 0);
                }
            }
            assertEquals("chunk " + chunk, rows.size(), got.size());
            for (int i = 0; i < got.size(); i++) {
                assertEquals(rows.get(i).get("payload_hex"), TestSupport.hex(got.get(i).payload));
            }
        }
    }

    @Test
    public void rejectsImpossibleLengthsAndShortStreams() throws IOException {
        try {
            OtdPacket.read(new ByteArrayInputStream(new byte[]{3, 0, 1, 2, 3}));
            fail("a 3-byte packet has no header");
        } catch (EOFException unexpected) {
            fail("should be rejected by its length");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("length"));
        }
        try {
            OtdPacket.read(new ByteArrayInputStream(new byte[]{(byte) 0xFF, (byte) 0xFF}));
            fail("65535 bytes is not an OTD packet");
        } catch (EOFException unexpected) {
            fail("should be rejected by its length");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("length"));
        }
        try {
            OtdPacket.read(new ByteArrayInputStream(new byte[]{10, 0, 0x10, 0, 0}));
            fail("stream ended inside the packet");
        } catch (EOFException expected) {
            assertNotNull(expected);
        }
        try {
            OtdPacket.read(new ByteArrayInputStream(new byte[0]));
            fail("empty stream");
        } catch (EOFException expected) {
            assertNotNull(expected);
        }
    }

    @Test
    public void sequenceAndTimestampWrapLikeTheReference() {
        OtdPacket p = new OtdPacket(OtdPacket.AUDIO, 0, 65536 + 5, 0x1_0000_0003L, new byte[1]);
        assertEquals(5, p.sequence);
        assertEquals(3L, p.timestamp);
        OtdPacket back = OtdPacket.fromBytes(p.toBytes(), 0, p.toBytes().length);
        assertEquals(5, back.sequence);
        assertEquals(3L, back.timestamp);
    }

    /** The firmware team's endpoint: its HELLO must be understood, its audio must number and time-stamp as agreed. */
    @Test
    @SuppressWarnings("unchecked")
    public void understandsTheFirmwareEndpoint() throws IOException {
        Map<String, Object> doc = Json.object(TestSupport.resource("endpoint_transcript.json"));
        OtdPacket.Framer framer = new OtdPacket.Framer();
        List<OtdPacket> fromEarbud = new ArrayList<>();
        boolean stopSeen = false;
        int audioAfterStop = 0;
        for (Object stepObject : (List<Object>) doc.get("steps")) {
            Map<String, Object> step = (Map<String, Object>) stepObject;
            if ("stop".equals(step.get("host"))) stopSeen = true;
            for (Object chunk : (List<Object>) step.get("answer_hex")) {
                byte[] bytes = TestSupport.hex((String) chunk);
                OtdPacket p = framer.push(bytes, 0, bytes.length);
                while (p != null) {
                    fromEarbud.add(p);
                    if (stopSeen && p.type == OtdPacket.AUDIO) audioAfterStop++;
                    p = framer.push(bytes, 0, 0);
                }
            }
        }
        OtdPacket hello = fromEarbud.get(0);
        assertEquals(OtdPacket.HELLO, hello.type);
        assertEquals(0, Json.intOf(hello.json(), "v", -1));
        List<CodecConfig> offered = CodecConfig.offered(hello.json());
        assertTrue("at least the three required configurations", offered.size() >= 3);
        CodecConfig chosen = CodecConfig.choose(offered, CodecConfig.Preference.BALANCED);
        assertNotNull(chosen);
        assertEquals(10, chosen.frameMs);
        assertEquals(16000, chosen.sampleRate);
        // with only the required three, LOW_LATENCY falls back to 10 ms and ROBUST takes 20 ms
        assertEquals(10, CodecConfig.choose(offered.subList(0, 3), CodecConfig.Preference.LOW_LATENCY).frameMs);
        assertEquals(20, CodecConfig.choose(offered.subList(0, 3), CodecConfig.Preference.ROBUST).frameMs);

        // The START in the transcript was written by the Python reference and accepted by the endpoint (audio followed).
        // This SDK must send the same bytes for the same HELLO.
        String startSent = null;
        for (Object stepObject : (List<Object>) doc.get("steps")) {
            Map<String, Object> step = (Map<String, Object>) stepObject;
            if ("start".equals(step.get("host"))) startSent = (String) step.get("sent_hex");
        }
        assertEquals(startSent, TestSupport.hex(OtdPacket.control(OtdPacket.START, chosen.raw).frame()));

        int expectedSeq = 0, pongs = 0;
        for (OtdPacket p : fromEarbud) {
            if (p.type == OtdPacket.AUDIO) {
                assertEquals(expectedSeq, p.sequence);
                assertEquals((long) expectedSeq * 160, p.timestamp);
                assertEquals("first frame is flagged", expectedSeq == 0, (p.flags & OtdPacket.FLAG_RESET) != 0);
                assertEquals("10 ms at 24 kbit/s CBR", 30, p.payload.length);
                expectedSeq++;
            } else if (p.type == OtdPacket.PONG) {
                assertEquals(3, Json.intOf(p.json(), "id", -1));
                assertTrue(p.json().get("pos") instanceof Number);
                pongs++;
            }
        }
        assertTrue("audio flowed: " + expectedSeq, expectedSeq >= 30);
        assertEquals(1, pongs);
        assertTrue("at most frames already in flight follow STOP: " + audioAfterStop, audioAfterStop <= 2);
    }

    @Test
    public void jsonRoundTrip() {
        Map<String, Object> m = Json.object("{\"a\":1,\"b\":[true,null,\"x\\ny\"],\"c\":{\"d\":-2.5e1}}");
        assertEquals(1, Json.intOf(m, "a", 0));
        assertEquals("{\"a\":1,\"b\":[true,null,\"x\\u000ay\"],\"c\":{\"d\":-25}}", Json.write(m));
        assertNull(((List<?>) m.get("b")).get(1));
        assertArrayEquals(new byte[0], OtdPacket.control(OtdPacket.STOP).payload);
        try {
            Json.parse("{\"a\":}");
            fail();
        } catch (IllegalArgumentException expected) {
            assertNotNull(expected);
        }
    }
}
