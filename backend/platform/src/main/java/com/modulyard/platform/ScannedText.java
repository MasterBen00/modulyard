package com.modulyard.platform;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import javax.imageio.ImageIO;

/** Reads the words in a picture, on this server and without sending it anywhere. It can take many seconds and make mistakes. */
public interface ScannedText {

    /** More than any phone makes. Unpacking a picture costs memory for every dot. */
    long MOST_DOTS = 60_000_000;

    /** Whether text recognition is installed here. */
    boolean ready();

    /** @return the words line by line, or an empty text when there are none */
    String read(BufferedImage picture) throws IOException;

    default String read(byte[] picture) throws IOException { return read(picture(picture)); }

    /** Unpacks a PNG, JPEG or GIF after looking at its size. */
    static BufferedImage picture(byte[] content) throws IOException {
        try (var in = ImageIO.createImageInputStream(new ByteArrayInputStream(content))) {
            var readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) throw new IOException("This picture cannot be read.");
            var reader = readers.next();
            try {
                reader.setInput(in, true, true);
                if ((long) reader.getWidth(0) * reader.getHeight(0) > MOST_DOTS) throw new IOException("This picture is too large to read.");
                return reader.read(0);
            } catch (RuntimeException broken) {
                throw new IOException("This picture is broken.");
            } finally {
                reader.dispose();
            }
        }
    }
}
