package io.github.reqhelme.client.convert;

import io.github.reqhelme.client.http.MediaType;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Type;
import java.util.List;

/** {@code byte[]} for any media type. */
public final class ByteArrayConverter implements BodyConverter {

    public static final ByteArrayConverter INSTANCE = new ByteArrayConverter();

    private static final List<MediaType> MEDIA_TYPES = List.of(MediaType.APPLICATION_OCTET_STREAM, MediaType.ALL);

    @Override
    public boolean canRead(Type type, MediaType contentType) {
        return type == byte[].class;
    }

    @Override
    public boolean canWrite(Type type, MediaType contentType) {
        return type == byte[].class;
    }

    @Override
    public List<MediaType> supportedMediaTypes(Type type) {
        return MEDIA_TYPES;
    }

    @Override
    public Object read(Type type, MediaType contentType, InputStream body, ConversionHints hints) throws IOException {
        return body.readAllBytes();
    }

    @Override
    public void write(Object value, Type type, MediaType contentType, OutputStream body, ConversionHints hints)
            throws IOException {
        body.write((byte[]) value);
    }
}
