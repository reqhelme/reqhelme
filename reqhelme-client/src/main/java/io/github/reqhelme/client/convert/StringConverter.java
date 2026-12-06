package io.github.reqhelme.client.convert;

import io.github.reqhelme.client.http.MediaType;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Type;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * {@link String} for any media type. Uses the {@code charset} parameter when present, otherwise
 * UTF-8. (Spring's {@code StringHttpMessageConverter} defaults to ISO-8859-1 for {@code text/*}
 * without charset; ReqHelme deliberately defaults to UTF-8 — documented difference.)
 */
public final class StringConverter implements BodyConverter {

    public static final StringConverter INSTANCE = new StringConverter();

    private static final List<MediaType> MEDIA_TYPES = List.of(MediaType.TEXT_PLAIN, MediaType.ALL);

    @Override
    public boolean canRead(Type type, MediaType contentType) {
        return type == String.class;
    }

    @Override
    public boolean canWrite(Type type, MediaType contentType) {
        return type == String.class;
    }

    @Override
    public List<MediaType> supportedMediaTypes(Type type) {
        return MEDIA_TYPES;
    }

    @Override
    public MediaType defaultContentType(Type type) {
        return MediaType.TEXT_PLAIN.withCharset(StandardCharsets.UTF_8);
    }

    @Override
    public Object read(Type type, MediaType contentType, InputStream body, ConversionHints hints) throws IOException {
        return new String(body.readAllBytes(), charset(contentType));
    }

    @Override
    public void write(Object value, Type type, MediaType contentType, OutputStream body, ConversionHints hints)
            throws IOException {
        body.write(((String) value).getBytes(charset(contentType)));
    }

    private static Charset charset(MediaType contentType) {
        Charset charset = contentType == null ? null : contentType.charset();
        return charset == null ? StandardCharsets.UTF_8 : charset;
    }
}
