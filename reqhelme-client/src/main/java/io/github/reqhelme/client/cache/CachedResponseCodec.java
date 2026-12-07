package io.github.reqhelme.client.cache;

import io.github.reqhelme.client.http.HttpHeaders;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Compact binary form of a {@link CachedResponse} for caches that store bytes (Redis, Memcached,
 * Spring Cache backends, files). The format is versioned; data with an unknown magic or version is
 * rejected, never guessed. Only header names and values, the body, timestamps and vary values are
 * written: no class names, so decoding never instantiates arbitrary types.
 */
public final class CachedResponseCodec {

    private static final int MAGIC = 0x52484331; // "RHC1"
    private static final int VERSION = 1;
    /** Refuses lengths that could not come from a stored entry, so corrupt data cannot force huge allocations. */
    private static final int MAX_LENGTH = 64 * 1024 * 1024;

    private CachedResponseCodec() {
    }

    public static byte[] encode(CachedResponse entry) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(entry.body().length + 256);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(MAGIC);
            out.writeByte(VERSION);
            out.writeShort(entry.status());
            out.writeLong(entry.storedAt().getEpochSecond());
            out.writeInt(entry.storedAt().getNano());
            out.writeLong(entry.freshFor().toMillis());
            List<Map.Entry<String, String>> headerValues = new ArrayList<>();
            entry.headers().forEach((name, values) -> values.forEach(v -> headerValues.add(Map.entry(name, v))));
            out.writeInt(headerValues.size());
            for (Map.Entry<String, String> header : headerValues) {
                out.writeUTF(header.getKey());
                out.writeUTF(header.getValue());
            }
            out.writeInt(entry.varyValues().size());
            for (Map.Entry<String, String> vary : entry.varyValues().entrySet()) {
                out.writeUTF(vary.getKey());
                out.writeUTF(vary.getValue());
            }
            out.writeInt(entry.body().length);
            out.write(entry.body());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    /**
     * @throws IllegalArgumentException if the data is not a supported encoded entry
     */
    public static CachedResponse decode(byte[] data) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            if (data.length < Integer.BYTES + 1 || in.readInt() != MAGIC) {
                throw new IllegalArgumentException("Not an encoded cached response");
            }
            int version = in.readUnsignedByte();
            if (version != VERSION) {
                throw new IllegalArgumentException("Unsupported cached response version " + version);
            }
            int status = in.readUnsignedShort();
            Instant storedAt = Instant.ofEpochSecond(in.readLong(), in.readInt());
            Duration freshFor = Duration.ofMillis(in.readLong());
            HttpHeaders headers = new HttpHeaders();
            int headerCount = length(in.readInt());
            for (int i = 0; i < headerCount; i++) {
                headers.add(in.readUTF(), in.readUTF());
            }
            int varyCount = length(in.readInt());
            Map<String, String> vary = new LinkedHashMap<>();
            for (int i = 0; i < varyCount; i++) {
                vary.put(in.readUTF(), in.readUTF());
            }
            byte[] body = new byte[length(in.readInt())];
            in.readFully(body);
            return new CachedResponse(status, headers, body, storedAt, freshFor, vary);
        } catch (IOException | RuntimeException e) {
            if (e instanceof IllegalArgumentException illegal) {
                throw illegal;
            }
            throw new IllegalArgumentException("Corrupt cached response", e);
        }
    }

    private static int length(int value) {
        if (value < 0 || value > MAX_LENGTH) {
            throw new IllegalArgumentException("Corrupt cached response length " + value);
        }
        return value;
    }
}
