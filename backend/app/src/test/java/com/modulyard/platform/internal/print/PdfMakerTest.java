package com.modulyard.platform.internal.print;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class PdfMakerTest {

    @Test
    void aPageForPdfLoadsNothingFromOutside() {
        for (var start : List.of("<!doctype html><html lang=\"en\">", "<!DOCTYPE html><html><head>", "\n <!doctype html>\n<html><head>", ""))
            // Before everything that could load something, and where the browser still reads it.
            assertThat(PdfMaker.alone(start + "<p>Hello</p><img src=\"http://files:9000/\">")).startsWith(start + PdfMaker.ALONE);
    }
}
