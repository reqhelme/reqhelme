package io.github.reqhelme.client.convert;

import io.github.reqhelme.client.http.MediaType;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Type;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/** {@link FormData} &lt;-&gt; {@code application/x-www-form-urlencoded}. */
public final class FormConverter implements BodyConverter {

    public static final FormConverter INSTANCE = new FormConverter();

    private static final List<MediaType> MEDIA_TYPES = List.of(MediaType.APPLICATION_FORM_URLENCODED);

    @Override
    public boolean canRead(Type type, MediaType contentType) {
        return type == FormData.class && (contentType == null
                || MediaType.APPLICATION_FORM_URLENCODED.includes(contentType.withoutParameters()));
    }

    @Override
    public boolean canWrite(Type type, MediaType contentType) {
        return type == FormData.class && (contentType == null
                || MediaType.APPLICATION_FORM_URLENCODED.includes(contentType.withoutParameters()));
    }

    @Override
    public List<MediaType> supportedMediaTypes(Type type) {
        return MEDIA_TYPES;
    }

    @Override
    public MediaType defaultContentType(Type type) {
        return MediaType.APPLICATION_FORM_URLENCODED;
    }

    @Override
    public Object read(Type type, MediaType contentType, InputStream body, ConversionHints hints) throws IOException {
        Charset charset = charset(contentType);
        String content = new String(body.readAllBytes(), charset);
        FormData form = FormData.create();
        if (content.isEmpty()) {
            return form;
        }
        for (String pair : content.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int eq = pair.indexOf('=');
            String name = URLDecoder.decode(eq < 0 ? pair : pair.substring(0, eq), charset);
            String value = eq < 0 ? "" : URLDecoder.decode(pair.substring(eq + 1), charset);
            form.add(name, value);
        }
        return form;
    }

    @Override
    public void write(Object value, Type type, MediaType contentType, OutputStream body, ConversionHints hints)
            throws IOException {
        Charset charset = charset(contentType);
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, List<String>> field : ((FormData) value).asMap().entrySet()) {
            for (String fieldValue : field.getValue()) {
                if (!sb.isEmpty()) {
                    sb.append('&');
                }
                sb.append(URLEncoder.encode(field.getKey(), charset)).append('=')
                        .append(URLEncoder.encode(fieldValue, charset));
            }
        }
        body.write(sb.toString().getBytes(charset));
    }

    private static Charset charset(MediaType contentType) {
        Charset charset = contentType == null ? null : contentType.charset();
        return charset == null ? StandardCharsets.UTF_8 : charset;
    }
}
