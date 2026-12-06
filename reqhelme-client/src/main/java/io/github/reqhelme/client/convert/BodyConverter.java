package io.github.reqhelme.client.convert;

import io.github.reqhelme.client.http.MediaType;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Type;
import java.util.List;

/**
 * Plain-Java body conversion SPI (no Spring or Jackson types). Implementations must be
 * thread-safe and stateless per call; they must never mutate shared configuration (e.g. a
 * user-supplied mapper) per request.
 *
 * <p>Converters are consulted in order; the first one that {@code canRead}/{@code canWrite} wins.
 * Converters must not close the streams they are given.
 */
public interface BodyConverter {

    /**
     * @param type        full generic target type
     * @param contentType response content type, or {@code null} if the response has none
     */
    boolean canRead(Type type, MediaType contentType);

    /**
     * @param type        declared body type (full generic type)
     * @param contentType explicitly requested content type, or {@code null} to let the converter choose
     */
    boolean canWrite(Type type, MediaType contentType);

    /** Media types this converter can produce/consume for {@code type}, most preferred first. */
    List<MediaType> supportedMediaTypes(Type type);

    /** Reads a value. Returns {@code null} only if the format represents null. */
    Object read(Type type, MediaType contentType, InputStream body, ConversionHints hints) throws IOException;

    /** Writes a value using the given (resolved, concrete) content type. */
    void write(Object value, Type type, MediaType contentType, OutputStream body, ConversionHints hints)
            throws IOException;

    /** Content type used when none was requested. */
    default MediaType defaultContentType(Type type) {
        List<MediaType> supported = supportedMediaTypes(type);
        for (MediaType mediaType : supported) {
            if (!mediaType.isWildcardType() && !mediaType.isWildcardSubtype()) {
                return mediaType;
            }
        }
        return MediaType.APPLICATION_OCTET_STREAM;
    }
}
