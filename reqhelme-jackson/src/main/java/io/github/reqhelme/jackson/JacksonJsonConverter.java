package io.github.reqhelme.jackson;

import io.github.reqhelme.client.convert.BodyConverter;
import io.github.reqhelme.client.convert.ConversionHints;
import io.github.reqhelme.client.convert.FormData;
import io.github.reqhelme.client.http.MediaType;
import io.github.reqhelme.core.exception.ConversionException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Type;
import java.util.List;
import java.util.Objects;

/**
 * JSON converter backed by a Jackson 3 {@link ObjectMapper}. The mapper is used as-is and never
 * reconfigured; give each profile its own mapper instead of mutating a shared one.
 *
 * <p>{@code String}, {@code byte[]}, {@link FormData} and {@code InputStream} are left to the
 * built-in converters, so a JSON converter placed first never JSON-encodes raw strings.
 * Use {@link #HINT_VIEW} to serialize/deserialize with a Jackson view.
 */
public final class JacksonJsonConverter implements BodyConverter {

    /** Hint key whose value is a view class, e.g. {@code .hint(JacksonJsonConverter.HINT_VIEW, Public.class)}. */
    public static final String HINT_VIEW = "jackson.view";

    private static final List<MediaType> MEDIA_TYPES =
            List.of(MediaType.APPLICATION_JSON, new MediaType("application", "*+json"));

    private final ObjectMapper mapper;

    private JacksonJsonConverter(ObjectMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
    }

    public static JacksonJsonConverter of(ObjectMapper mapper) {
        return new JacksonJsonConverter(mapper);
    }

    /** Converter using a plain {@link JsonMapper} with Jackson defaults (no default typing). */
    public static JacksonJsonConverter createDefault() {
        return DefaultHolder.INSTANCE;
    }

    public ObjectMapper mapper() {
        return mapper;
    }

    @Override
    public boolean canRead(Type type, MediaType contentType) {
        return supportsType(type) && supportsMediaType(contentType);
    }

    @Override
    public boolean canWrite(Type type, MediaType contentType) {
        return supportsType(type) && supportsMediaType(contentType);
    }

    @Override
    public List<MediaType> supportedMediaTypes(Type type) {
        return MEDIA_TYPES;
    }

    @Override
    public MediaType defaultContentType(Type type) {
        return MediaType.APPLICATION_JSON;
    }

    @Override
    public Object read(Type type, MediaType contentType, InputStream body, ConversionHints hints) throws IOException {
        JavaType javaType = mapper.getTypeFactory().constructType(type);
        Class<?> view = hints.get(HINT_VIEW, Class.class);
        try {
            var reader = mapper.readerFor(javaType);
            if (view != null) {
                reader = reader.withView(view);
            }
            return reader.readValue(body);
        } catch (JacksonException e) {
            throw unwrap(e, ConversionException.Direction.DESERIALIZE, "Failed to read JSON as " + type.getTypeName());
        }
    }

    @Override
    public void write(Object value, Type type, MediaType contentType, OutputStream body, ConversionHints hints)
            throws IOException {
        JavaType javaType = mapper.getTypeFactory().constructType(type);
        Class<?> view = hints.get(HINT_VIEW, Class.class);
        try {
            var writer = mapper.writerFor(javaType);
            if (view != null) {
                writer = writer.withView(view);
            }
            writer.writeValue(body, value);
        } catch (JacksonException e) {
            throw unwrap(e, ConversionException.Direction.SERIALIZE, "Failed to write " + type.getTypeName() + " as JSON");
        }
    }

    private static IOException unwrap(JacksonException e, ConversionException.Direction direction, String message)
            throws IOException {
        if (e.getCause() instanceof IOException io) {
            throw io;
        }
        throw new ConversionException(direction, message, e);
    }

    private static boolean supportsType(Type type) {
        return type != String.class && type != byte[].class && type != FormData.class
                && !(type instanceof Class<?> c && InputStream.class.isAssignableFrom(c));
    }

    private static boolean supportsMediaType(MediaType contentType) {
        if (contentType == null) {
            return true;
        }
        MediaType plain = contentType.withoutParameters();
        for (MediaType supported : MEDIA_TYPES) {
            if (supported.includes(plain)) {
                return true;
            }
        }
        return false;
    }

    private static final class DefaultHolder {
        static final JacksonJsonConverter INSTANCE = new JacksonJsonConverter(JsonMapper.builder().build());
    }
}
