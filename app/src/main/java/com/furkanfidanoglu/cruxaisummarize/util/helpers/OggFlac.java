package com.furkanfidanoglu.cruxaisummarize.util.helpers;

import java.io.IOException;

/** Some Android extractors accept native FLAC but not the same frames in an Ogg container. */
final class OggFlac {
    private OggFlac() {}

    // Return null for other Ogg codecs so the platform can handle them directly.
    static byte[] unwrap(byte[] bytes) throws IOException {
        if (bytes.length < 33 || bytes[26] != 1 || bytes[28] != 127 || bytes[29] != 'F'
                || bytes[30] != 'L' || bytes[31] != 'A' || bytes[32] != 'C') return null;
        if (bytes.length < 79 || bytes[33] != 1 || bytes[37] != 'f' || bytes[38] != 'L'
                || bytes[39] != 'a' || bytes[40] != 'C') throw new IOException();
        int offset = 0, written = 0;
        while (offset < bytes.length) {
            if (bytes.length - offset < 27 || bytes[offset] != 'O' || bytes[offset+1] != 'g'
                    || bytes[offset+2] != 'g' || bytes[offset+3] != 'S' || bytes[offset+4] != 0)
                throw new IOException();
            int segments = bytes[offset+26] & 255;
            int start = offset + 27 + segments;
            if (start > bytes.length) throw new IOException();
            int end = start;
            for (int i = offset + 27; i < start; i++) end += bytes[i] & 255;
            if (offset == 0) start += 9;
            if (end > bytes.length || end < start) throw new IOException();
            System.arraycopy(bytes,start,bytes,written,end-start);
            written += end-start;
            offset = end;
        }
        return java.util.Arrays.copyOf(bytes,written);
    }
}
