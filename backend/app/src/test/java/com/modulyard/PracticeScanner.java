package com.modulyard;

import com.modulyard.platform.ScannedText;
import java.awt.image.BufferedImage;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/** Stands in for text recognition, which is not on every computer. It is there only while a test says what it finds. */
@Component
@Primary
class PracticeScanner implements ScannedText {

    static volatile String finds;

    @Override public boolean ready() { return finds != null; }
    @Override public String read(BufferedImage picture) { return finds; }
}
