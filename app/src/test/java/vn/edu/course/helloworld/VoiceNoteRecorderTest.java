package vn.edu.course.helloworld;

import org.junit.Test;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import static org.junit.Assert.assertEquals;

public class VoiceNoteRecorderTest {
    @Test public void wavHeaderDescribesMonoPcm() {
        byte[] header = VoiceNoteRecorder.header(16000, 32000);
        ByteBuffer data = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals("RIFF", new String(header, 0, 4, StandardCharsets.US_ASCII));
        assertEquals(32036, data.getInt(4));
        assertEquals(1, data.getShort(20));
        assertEquals(1, data.getShort(22));
        assertEquals(16000, data.getInt(24));
        assertEquals(16, data.getShort(34));
        assertEquals(32000, data.getInt(40));
    }
}
