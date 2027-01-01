package com.modulyard.platform.internal.web;

import com.modulyard.platform.Problem;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter;

/** Refuses a request with an empty place in a list of things, so that no module has to look for one. Lists of plain texts may have them, such as the cells of a table. */
@RestControllerAdvice
class WholeBodies extends RequestBodyAdviceAdapter {

    private record Part(Method read, Type type) {}

    /** The parts of a record that hold lists or other records. */
    private static final ClassValue<List<Part>> PARTS = new ClassValue<>() {
        @Override protected List<Part> computeValue(Class<?> c) {
            var parts = new ArrayList<Part>();
            for (var p : c.getRecordComponents()) {
                var raw = raw(p.getGenericType());
                if (raw == null || !raw.isRecord() && !Collection.class.isAssignableFrom(raw) && !Map.class.isAssignableFrom(raw)) continue;
                p.getAccessor().setAccessible(true);
                parts.add(new Part(p.getAccessor(), p.getGenericType()));
            }
            return List.copyOf(parts);
        }
    };

    private static Class<?> raw(Type type) {
        return type instanceof Class<?> c ? c : type instanceof ParameterizedType p ? (Class<?>) p.getRawType() : null;
    }

    @Override
    public boolean supports(MethodParameter parameter, Type type, Class<? extends HttpMessageConverter<?>> converter) { return true; }

    @Override
    public Object afterBodyRead(Object body, HttpInputMessage message, MethodParameter parameter, Type type, Class<? extends HttpMessageConverter<?>> converter) {
        look(type, body);
        return body;
    }

    private static void look(Type type, Object value) {
        if (value == null) return;
        var raw = raw(type);
        if (raw == null) return;
        if (raw.isRecord()) {
            for (var part : PARTS.get(raw)) {
                try {
                    look(part.type(), part.read().invoke(value));
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException(e);
                }
            }
        } else if (type instanceof ParameterizedType p) {
            var all = value instanceof Collection<?> c ? c : value instanceof Map<?, ?> m ? m.values() : List.of();
            var of = p.getActualTypeArguments()[p.getActualTypeArguments().length - 1];
            var thing = raw(of);
            if (thing == null || thing == String.class || thing == Object.class) return;
            for (var one : all) {
                if (one == null && value instanceof Collection<?>) throw Problem.invalid("One of the entries is empty. Fill it in or leave it out.");
                look(of, one);
            }
        }
    }
}
