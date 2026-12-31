package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import tools.jackson.databind.json.JsonMapper;

/** Writes down what every address takes and answers, so that web/check-answers.mjs can compare it with what the screens expect. */
class WebAnswersTest extends IntegrationTest {

    @Autowired @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping routes;
    @Autowired JsonMapper json;

    @Test
    void everyAddressSaysWhatItTakesAndAnswers() throws Exception {
        var all = new TreeMap<String, Object>();
        routes.getHandlerMethods().forEach((info, handler) -> {
            if (!handler.getBeanType().getName().startsWith("com.modulyard.")) return;
            var one = new LinkedHashMap<String, Object>();
            one.put("answers", shape(handler.getMethod().getGenericReturnType(), List.of()));
            for (var p : handler.getMethodParameters()) if (p.hasParameterAnnotation(RequestBody.class)) one.put("takes", shape(p.getGenericParameterType(), List.of()));
            for (var path : info.getPatternValues()) for (var method : info.getMethodsCondition().getMethods()) all.put(method + " " + path, one);
        });
        assertThat(all).hasSizeGreaterThan(100);
        Files.writeString(Path.of("target/answers.json"), json.writeValueAsString(all));
    }

    /** A map of names for a record, a list with one shape for a list, and a word for the rest. */
    private static Object shape(Type type, List<Type> inside) {
        if (inside.contains(type)) return "any";
        if (type instanceof ParameterizedType p) {
            var raw = (Class<?>) p.getRawType();
            var last = p.getActualTypeArguments()[p.getActualTypeArguments().length - 1];
            if (raw == Optional.class || raw == ResponseEntity.class) return shape(last, inside);
            if (Collection.class.isAssignableFrom(raw)) return List.of(shape(last, inside));
            if (Map.class.isAssignableFrom(raw)) return Map.of("*", shape(last, inside));
            return "any";
        }
        if (!(type instanceof Class<?> c)) return "any";
        if (c.isArray()) return c == byte[].class ? "any" : List.of(shape(c.getComponentType(), inside));
        if (c.isRecord()) {
            var deeper = new java.util.ArrayList<>(inside);
            deeper.add(type);
            var parts = new LinkedHashMap<String, Object>();
            for (var part : c.getRecordComponents()) {
                var name = part.getAnnotation(com.fasterxml.jackson.annotation.JsonProperty.class);
                parts.put(name != null && !name.value().isEmpty() ? name.value() : part.getName(), shape(part.getGenericType(), deeper));
            }
            return parts;
        }
        if (c == boolean.class || c == Boolean.class) return "boolean";
        if (c == int.class || c == Integer.class || c == long.class || c == Long.class || c == double.class || c == Double.class || c == short.class) return "number";
        if (c == String.class || c.isEnum() || c == java.util.UUID.class || c == java.math.BigDecimal.class || c.getName().startsWith("java.time.")) return "string";
        return "any";
    }
}
