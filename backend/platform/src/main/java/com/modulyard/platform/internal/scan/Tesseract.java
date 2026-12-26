package com.modulyard.platform.internal.scan;

import com.modulyard.platform.ScannedText;
import java.awt.Color;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import javax.imageio.ImageIO;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Tesseract, an open program for text recognition, as its own process. It only ever sees a picture that we unpacked and drew again. */
@Component
class Tesseract implements ScannedText {

    private static final int LONGEST_SIDE = 5_000, SECONDS = 90;
    private final String command;
    /** It takes a whole processor, so only two at once. */
    private final Semaphore places = new Semaphore(2);
    /** Null until somebody asked, empty when it is not installed. */
    private volatile String languages;

    Tesseract(@Value("${modulyard.text-recognition:tesseract}") String command) { this.command = command; }

    @Override public boolean ready() { return !languages().isEmpty(); }

    private String languages() {
        if (languages != null) return languages;
        String found = "";
        try {
            var list = run(command, "--list-langs");
            // "osd" finds the direction of a page and is no language. English last: the others know its letters too.
            found = list.lines().skip(1).map(String::strip).filter(l -> l.matches("[A-Za-z_]{3,20}") && !l.equals("osd")).sorted((a, b) -> a.equals("eng") ? 1 : b.equals("eng") ? -1 : a.compareTo(b)).collect(Collectors.joining("+"));
        } catch (IOException e) {
            LoggerFactory.getLogger(Tesseract.class).info("No text recognition here: {}", e.getMessage());
        }
        return languages = found;
    }

    @Override
    public String read(BufferedImage picture) throws IOException {
        if (!ready()) throw new IOException("Text recognition is not installed.");
        var file = Files.createTempFile("scan", ".png");
        try {
            ImageIO.write(plain(picture), "png", file.toFile());
            // 1: also finds pages that lie on their side. When it is not sure, only the usual direction is tried.
            var text = run(command, file.toString(), "stdout", "-l", languages(), "--psm", "1");
            return text.isBlank() ? run(command, file.toString(), "stdout", "-l", languages(), "--psm", "3").strip() : text.strip();
        } finally {
            Files.deleteIfExists(file);
        }
    }

    /** Grey on white, and not larger than is useful. */
    private static BufferedImage plain(BufferedImage from) {
        double scale = Math.min(1, LONGEST_SIDE / (double) Math.max(from.getWidth(), from.getHeight()));
        var to = new BufferedImage(Math.max(1, (int) (from.getWidth() * scale)), Math.max(1, (int) (from.getHeight() * scale)), BufferedImage.TYPE_BYTE_GRAY);
        var g = to.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, to.getWidth(), to.getHeight());
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.drawImage(from, 0, 0, to.getWidth(), to.getHeight(), null);
        g.dispose();
        return to;
    }

    private String run(String... words) throws IOException {
        var out = Files.createTempFile("scan", ".txt");
        Process process = null;
        boolean placed = false;
        try {
            places.acquire();
            placed = true;
            var builder = new ProcessBuilder(List.of(words)).redirectOutput(out.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD);
            builder.environment().put("OMP_THREAD_LIMIT", "1");
            process = builder.start();
            process.getOutputStream().close();
            if (!process.waitFor(SECONDS, TimeUnit.SECONDS)) throw new IOException("Reading this picture takes too long.");
            if (process.exitValue() != 0) throw new IOException("Text recognition stopped with code " + process.exitValue() + ".");
            return Files.readString(out, StandardCharsets.UTF_8);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Text recognition was stopped.");
        } finally {
            if (process != null) process.destroyForcibly();
            if (placed) places.release();
            Files.deleteIfExists(out);
        }
    }
}
