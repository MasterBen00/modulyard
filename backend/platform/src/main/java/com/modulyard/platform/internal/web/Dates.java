package com.modulyard.platform.internal.web;

import com.modulyard.platform.Problem;
import java.time.LocalDate;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.converter.Converter;
import org.springframework.format.FormatterRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.deser.std.StdDeserializer;
import tools.jackson.databind.ext.javatime.deser.LocalDateDeserializer;
import tools.jackson.databind.module.SimpleModule;

/** A slip such as the year 20226 would make the app count day by day for thousands of years, so such a date is refused where it comes in. */
@Configuration
public class Dates implements WebMvcConfigurer {

    public static final int FIRST = 1800, LAST = 2200;
    public static final String WRONG = "Use a year between " + FIRST + " and " + LAST + ".";

    public static boolean fits(int year) { return year >= FIRST && year <= LAST; }

    private static LocalDate checked(LocalDate date) {
        if (date != null && !fits(date.getYear())) throw Problem.invalid(WRONG);
        return date;
    }

    /** In addresses. */
    @Override
    public void addFormatters(FormatterRegistry registry) {
        registry.addConverter(new Converter<String, LocalDate>() {
            @Override public LocalDate convert(String text) { return text.isBlank() ? null : checked(LocalDate.parse(text.strip())); }
        });
    }

    /** In what is sent. */
    @Bean
    JsonMapperBuilderCustomizer sensibleDates() {
        return builder -> builder.addModule(new SimpleModule("sensible dates").addDeserializer(LocalDate.class, new StdDeserializer<LocalDate>(LocalDate.class) {
            @Override public LocalDate deserialize(JsonParser parser, DeserializationContext context) { return checked(LocalDateDeserializer.INSTANCE.deserialize(parser, context)); }
        }));
    }
}
