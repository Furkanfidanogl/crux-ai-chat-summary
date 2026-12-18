package com.furkanfidanoglu.cruxaisummarize.util.helpers;

import org.junit.Test;
import static org.junit.Assert.*;
import java.io.IOException;
import java.util.Arrays;

public class OggFlacTest {
    private byte[] sample() {
        byte[] data = new byte[109];
        for (int i : new int[]{0,79}) {
            System.arraycopy(new byte[]{79,103,103,83},0,data,i,4);
            data[i+26] = 1;
        }
        data[27] = 51;
        data[106] = 2;
        data[107] = 12;
        data[108] = 34;
        System.arraycopy(new byte[]{127,70,76,65,67,1,0,0,1,102,76,97,67},0,data,28,13);
        return data;
    }
    @Test public void keepsOnlyNativeStreamAndPayload() throws IOException {
        byte[] result = OggFlac.unwrap(sample());
        assertEquals(44,result.length);
        assertArrayEquals(new byte[]{102,76,97,67},Arrays.copyOf(result,4));
        assertArrayEquals(new byte[]{12,34},Arrays.copyOfRange(result,42,44));
    }
    @Test public void otherCodecsPassThroughAndBrokenPagesAreRejected() throws IOException {
        byte[] unrelated = sample();
        unrelated[28] = 79;
        assertNull(OggFlac.unwrap(unrelated));
        for (int length=33; length<109; length++) {
            if (length==79) continue;
            byte[] truncated = Arrays.copyOf(sample(),length);
            assertThrows(IOException.class, () -> OggFlac.unwrap(truncated));
        }
    }
}
