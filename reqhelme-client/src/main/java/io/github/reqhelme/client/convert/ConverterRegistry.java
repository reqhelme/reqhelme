package io.github.reqhelme.client.convert;

import io.github.reqhelme.client.http.MediaType;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.ServiceLoader;
import java.util.Set;

/**
 * Immutable ordered list of converters with selection logic. Built once per client; per-request
 * overrides create a cheap derived registry with the override converters first.
 */
public final class ConverterRegistry {

    private final List<BodyConverter> converters;

    private ConverterRegistry(List<BodyConverter> converters) {
        this.converters = List.copyOf(converters);
    }

    public static ConverterRegistry of(List<BodyConverter> converters) {
        return new ConverterRegistry(converters);
    }

    /**
     * Default converter list: {@code byte[]}, {@code String}, form data, then converters discovered
     * via {@link BodyConverterProvider} (e.g. Jackson 3 JSON when {@code reqhelme-jackson} is present).
     */
    public static List<BodyConverter> defaults(boolean discover) {
        List<BodyConverter> list = new ArrayList<>(4);
        list.add(ByteArrayConverter.INSTANCE);
        list.add(StringConverter.INSTANCE);
        list.add(FormConverter.INSTANCE);
        if (discover) {
            list.addAll(Discovered.CONVERTERS);
        }
        return list;
    }

    public List<BodyConverter> converters() {
        return converters;
    }

    /** A registry with {@code first} placed before the existing converters. */
    public ConverterRegistry withFirst(List<BodyConverter> first) {
        if (first.isEmpty()) {
            return this;
        }
        List<BodyConverter> combined = new ArrayList<>(first.size() + converters.size());
        combined.addAll(first);
        combined.addAll(converters);
        return new ConverterRegistry(combined);
    }

    /** First converter able to read {@code type} from {@code contentType}, or {@code null}. */
    public BodyConverter findReader(Type type, MediaType contentType) {
        for (BodyConverter converter : converters) {
            if (converter.canRead(type, contentType)) {
                return converter;
            }
        }
        return null;
    }

    /**
     * Selects a writer and the concrete content type.
     *
     * @param requested explicitly requested content type or {@code null}
     * @return selection, or {@code null} if no converter is eligible
     */
    public WriteSelection findWriter(Type type, MediaType requested) {
        for (BodyConverter converter : converters) {
            if (converter.canWrite(type, requested)) {
                MediaType contentType = requested != null ? requested : converter.defaultContentType(type);
                return new WriteSelection(converter, contentType);
            }
        }
        return null;
    }

    /** Media types readable for {@code type}, in converter order, de-duplicated (used for a default Accept header). */
    public List<MediaType> readableMediaTypes(Type type) {
        Set<MediaType> result = new LinkedHashSet<>();
        for (BodyConverter converter : converters) {
            if (converter.canRead(type, null)) {
                result.addAll(converter.supportedMediaTypes(type));
            }
        }
        return List.copyOf(result);
    }

    /** Chosen writer and content type. */
    public record WriteSelection(BodyConverter converter, MediaType contentType) {
    }

    private static final class Discovered {
        static final List<BodyConverter> CONVERTERS = load();

        private static List<BodyConverter> load() {
            List<BodyConverterProvider> providers = new ArrayList<>();
            ServiceLoader.load(BodyConverterProvider.class, ConverterRegistry.class.getClassLoader())
                    .forEach(providers::add);
            providers.sort(Comparator.comparingInt(BodyConverterProvider::order));
            List<BodyConverter> converters = new ArrayList<>(providers.size());
            for (BodyConverterProvider provider : providers) {
                converters.add(provider.create());
            }
            return List.copyOf(converters);
        }
    }
}
