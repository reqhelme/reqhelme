package io.github.reqhelme.client.internal;

import io.github.reqhelme.client.convert.ConversionHints;
import io.github.reqhelme.client.convert.ConverterRegistry;
import io.github.reqhelme.client.convert.MultipartData;
import io.github.reqhelme.client.http.MediaType;
import io.github.reqhelme.core.exception.ConversionException;
import io.github.reqhelme.core.exception.ReqHelmeException;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;

/** Writes {@code multipart/form-data} directly to the output, so file parts are never buffered. */
final class MultipartWriter {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final char[] BOUNDARY_CHARS =
            "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ".toCharArray();
    private static final byte[] CRLF = {'\r', '\n'};

    private final MultipartData data;
    private final ConverterRegistry converters;
    private final ConversionHints hints;
    private final String boundary;

    MultipartWriter(MultipartData data, ConverterRegistry converters, ConversionHints hints) {
        this.data = data;
        this.converters = converters;
        this.hints = hints;
        this.boundary = newBoundary();
    }

    MediaType contentType() {
        return MediaType.MULTIPART_FORM_DATA.withParameter(MediaType.PARAM_BOUNDARY, boundary);
    }

    boolean hasStreamingParts() {
        return data.parts().stream().anyMatch(p -> p.value() instanceof Path || p.value() instanceof InputStream);
    }

    void writeTo(OutputStream out) throws IOException {
        for (MultipartData.Part part : data.parts()) {
            ascii(out, "--" + boundary);
            out.write(CRLF);
            StringBuilder disposition = new StringBuilder("Content-Disposition: form-data; name=\"")
                    .append(escape(part.name())).append('"');
            if (part.filename() != null) {
                disposition.append("; filename=\"").append(escape(part.filename())).append('"');
            }
            utf8(out, disposition.toString());
            out.write(CRLF);
            MediaType contentType = writePartHeaders(out, part);
            out.write(CRLF);
            writeValue(out, part, contentType);
            out.write(CRLF);
        }
        ascii(out, "--" + boundary + "--");
        out.write(CRLF);
    }

    private MediaType writePartHeaders(OutputStream out, MultipartData.Part part) throws IOException {
        MediaType contentType = part.contentType();
        Object value = part.value();
        if (contentType == null && (value instanceof Path || value instanceof InputStream || value instanceof byte[])) {
            contentType = MediaType.APPLICATION_OCTET_STREAM;
        }
        if (contentType == null && !(value instanceof String)) {
            ConverterRegistry.WriteSelection selection = converters.findWriter(part.type(), null);
            contentType = selection == null ? null : selection.contentType();
        }
        if (contentType != null) {
            utf8(out, "Content-Type: " + contentType);
            out.write(CRLF);
        }
        for (String name : part.headers().names()) {
            for (String headerValue : part.headers().get(name)) {
                utf8(out, name + ": " + headerValue);
                out.write(CRLF);
            }
        }
        return contentType;
    }

    private void writeValue(OutputStream out, MultipartData.Part part, MediaType contentType) throws IOException {
        Object value = part.value();
        switch (value) {
            case String s -> out.write(s.getBytes(contentType != null && contentType.charset() != null
                    ? contentType.charset() : StandardCharsets.UTF_8));
            case byte[] bytes -> out.write(bytes);
            case Path path -> Files.copy(path, out);
            case InputStream stream -> stream.transferTo(out);
            default -> {
                ConverterRegistry.WriteSelection selection = converters.findWriter(part.type(), contentType);
                if (selection == null) {
                    throw new ConversionException(ConversionException.Direction.SERIALIZE,
                            "No converter for multipart part '" + part.name() + "' of type "
                                    + part.type().getTypeName(), null);
                }
                try {
                    selection.converter().write(value, part.type(), selection.contentType(), out, hints);
                } catch (ReqHelmeException | IOException e) {
                    throw e;
                } catch (RuntimeException e) {
                    throw new ConversionException(ConversionException.Direction.SERIALIZE,
                            "Failed to write multipart part '" + part.name() + "'", e);
                }
            }
        }
    }

    private static String newBoundary() {
        char[] chars = new char[32];
        for (int i = 0; i < chars.length; i++) {
            chars[i] = BOUNDARY_CHARS[RANDOM.nextInt(BOUNDARY_CHARS.length)];
        }
        return "reqhelme-" + new String(chars);
    }

    private static String escape(String value) {
        return value.replace("\\", "\\\\").replace("\"", "%22").replace("\r", "%0D").replace("\n", "%0A");
    }

    private static void ascii(OutputStream out, String value) throws IOException {
        out.write(value.getBytes(StandardCharsets.US_ASCII));
    }

    private static void utf8(OutputStream out, String value) throws IOException {
        out.write(value.getBytes(StandardCharsets.UTF_8));
    }
}
