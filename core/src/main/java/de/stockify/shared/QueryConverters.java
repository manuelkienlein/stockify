package de.stockify.shared;

import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.ext.ParamConverter;
import jakarta.ws.rs.ext.ParamConverterProvider;
import jakarta.ws.rs.ext.Provider;
import java.lang.annotation.Annotation;
import java.lang.reflect.Type;
import java.util.Arrays;
import java.util.function.Function;

/** An invalid flag (notably preview) must never be treated as false. */
@Provider
public final class QueryConverters implements ParamConverterProvider {
    @Override
    public <T> ParamConverter<T> getConverter(Class<T> type, Type generic, Annotation[] annotations) {
        for (var annotation : annotations) {
            if (!(annotation instanceof QueryParam query)) continue;
            if (type == boolean.class) return converter(query.value(), value -> {
                if (!"true".equalsIgnoreCase(value) && !"false".equalsIgnoreCase(value)) {
                    throw new IllegalArgumentException();
                }
                return Boolean.valueOf(value);
            });
            if (type == int.class) return converter(query.value(), Integer::valueOf);
            if (type.isEnum()) {
                var constants = type.getEnumConstants();
                return converter(query.value(), value -> Arrays.stream(constants)
                        .filter(item -> ((Enum<?>) item).name().equals(value))
                        .findFirst().orElseThrow(IllegalArgumentException::new));
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static <T> ParamConverter<T> converter(String name, Function<String, ?> parse) {
        return new ParamConverter<>() {
            public T fromString(String value) {
                try {
                    return (T) parse.apply(value);
                } catch (IllegalArgumentException invalid) {
                    throw ApiProblem.badRequest("Invalid query parameter: " + name + ".");
                }
            }

            public String toString(T value) {
                return value.toString();
            }
        };
    }
}
