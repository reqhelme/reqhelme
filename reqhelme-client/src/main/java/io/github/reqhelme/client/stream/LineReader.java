package io.github.reqhelme.client.stream;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Reads UTF-8 lines ending in LF, CR or CRLF, refusing lines longer than a byte limit. Not thread-safe. */
final class LineReader {

    private static final int CR = '\r';
    private static final int LF = '\n';
    private static final int BUFFER = 8192;

    private final InputStream in;
    private final int maxLineBytes;
    private final Runnable onLine;
    private final byte[] buffer = new byte[BUFFER];
    private final ByteArrayOutputStream line = new ByteArrayOutputStream(256);
    private int position;
    private int limit;
    private boolean skipLf;

    LineReader(InputStream in, int maxLineBytes, Runnable onLine) {
        this.in = in;
        this.maxLineBytes = maxLineBytes;
        this.onLine = onLine;
    }

    /** The next line without its terminator, or {@code null} at end of stream (a final unterminated line is returned). */
    String readLine() throws IOException {
        line.reset();
        while (true) {
            if (position == limit) {
                limit = in.read(buffer, 0, buffer.length);
                position = 0;
                if (limit < 0) {
                    limit = 0;
                    return line.size() == 0 ? null : decode();
                }
            }
            int b = buffer[position++] & 0xff;
            if (skipLf) {
                skipLf = false;
                if (b == LF) {
                    continue;
                }
            }
            if (b == LF) {
                return decode();
            }
            if (b == CR) {
                skipLf = true;
                return decode();
            }
            if (line.size() >= maxLineBytes) {
                throw new LineTooLongException(maxLineBytes);
            }
            line.write(b);
        }
    }

    private String decode() {
        onLine.run();
        return line.toString(StandardCharsets.UTF_8);
    }

    static final class LineTooLongException extends IOException {
        LineTooLongException(int limit) {
            super("Line exceeds " + limit + " bytes");
        }
    }
}
