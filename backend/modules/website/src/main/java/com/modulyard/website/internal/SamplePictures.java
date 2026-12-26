package com.modulyard.website.internal;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RadialGradientPaint;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import javax.imageio.ImageIO;

/** Draws the things a sample store sells, so it needs nobody else's photos. Everything stands on a floor at 34, between -50 and 50. */
final class SamplePictures {

    /** @param what the kind of thing; @param color its main colour, such as "#c8553d" */
    record Thing(String what, String color) {}

    private static final Color WOOD = new Color(0xc49a6c), DARK_WOOD = new Color(0x8a6343), METAL = new Color(0x3b4148), CREAM = new Color(0xf7f1e6), LEAF = new Color(0x5f8461);

    private SamplePictures() {}

    static byte[] product(Thing thing, int angle) {
        var image = new BufferedImage(900, 900, BufferedImage.TYPE_INT_RGB);
        var g = start(image, thing.color());
        // A second picture shows the same thing nearer.
        double zoom = angle == 0 ? 8.2 : 11.5;
        g.translate(450, angle == 0 ? 470 : 480);
        g.scale(angle == 0 ? zoom : -zoom, zoom);
        draw(g, thing);
        return png(image, g);
    }

    /** Several things beside each other on a long table. */
    static byte[] scene(List<Thing> things, String color) {
        var image = new BufferedImage(1600, 1000, BufferedImage.TYPE_INT_RGB);
        var g = start(image, color);
        g.setColor(shade(WOOD, 1.06));
        g.fill(new Rectangle2D.Double(0, 770, 1600, 60));
        g.setColor(shade(WOOD, .82));
        g.fill(new Rectangle2D.Double(0, 830, 1600, 14));
        double step = 1600.0 / things.size();
        for (int i = 0; i < things.size(); i++) {
            var before = g.getTransform();
            double zoom = i % 2 == 0 ? 6.6 : 5.4;
            g.translate(step * (i + .5), 775 - 34 * zoom);
            g.scale(zoom, zoom);
            draw(g, things.get(i));
            g.setTransform(before);
        }
        return png(image, g);
    }

    private static Graphics2D start(BufferedImage image, String color) {
        var g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        var c = Color.decode(color);
        g.setPaint(new GradientPaint(0, 0, mixed(c, Color.WHITE, .90), 0, image.getHeight(), mixed(c, new Color(0xe9e4dc), .80)));
        g.fillRect(0, 0, image.getWidth(), image.getHeight());
        return g;
    }

    private static byte[] png(BufferedImage image, Graphics2D g) {
        g.dispose();
        var out = new ByteArrayOutputStream();
        try {
            ImageIO.write(image, "png", out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    private static Color mixed(Color a, Color b, double part) { return new Color(mix(a.getRed(), b.getRed(), part), mix(a.getGreen(), b.getGreen(), part), mix(a.getBlue(), b.getBlue(), part)); }
    private static int mix(int a, int b, double part) { return (int) Math.clamp(Math.round(a + (b - a) * part), 0, 255); }
    private static Color shade(Color c, double by) { return by <= 1 ? mixed(c, Color.BLACK, 1 - by) : mixed(c, Color.WHITE, by - 1); }

    private static Shape box(double x, double y, double w, double h, double round) { return new RoundRectangle2D.Double(x, y, w, h, round, round); }
    private static Shape oval(double x, double y, double w, double h) { return new Ellipse2D.Double(x, y, w, h); }
    private static Shape form(double... at) {
        var p = new Path2D.Double();
        p.moveTo(at[0], at[1]);
        for (int i = 2; i < at.length; i += 6) p.curveTo(at[i], at[i + 1], at[i + 2], at[i + 3], at[i + 4], at[i + 5]);
        p.closePath();
        return p;
    }
    private static Shape corners(double... at) {
        var p = new Path2D.Double();
        p.moveTo(at[0], at[1]);
        for (int i = 2; i < at.length; i += 2) p.lineTo(at[i], at[i + 1]);
        p.closePath();
        return p;
    }

    /** Light from the left, darker on the right. */
    private static void solid(Graphics2D g, Shape s, Color c) {
        var b = s.getBounds2D();
        g.setPaint(new GradientPaint((float) b.getMinX(), 0, shade(c, 1.14), (float) b.getMaxX(), 0, shade(c, .84)));
        g.fill(s);
    }
    private static void flat(Graphics2D g, Shape s, Color c) {
        g.setPaint(c);
        g.fill(s);
    }
    private static void line(Graphics2D g, Shape s, Color c, double width) {
        g.setPaint(c);
        g.setStroke(new BasicStroke((float) width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(s);
    }
    private static void bar(Graphics2D g, double x, double y, double x2, double y2, Color c, double width) { line(g, new java.awt.geom.Line2D.Double(x, y, x2, y2), c, width); }
    private static void shadow(Graphics2D g, double width) {
        g.setPaint(new Color(60, 45, 30, 34));
        g.fill(oval(-width / 2, 31.5, width, 6));
        g.setPaint(new Color(60, 45, 30, 26));
        g.fill(oval(-width * .42, 32.4, width * .84, 4));
    }

    private static void leaves(Graphics2D g, double x, double y, double size) {
        for (int i = -3; i <= 3; i++) {
            var before = g.getTransform();
            g.translate(x, y);
            g.rotate(i * .32);
            bar(g, 0, 0, 0, -size * .75, shade(LEAF, .8), .8);
            solid(g, form(0, -size * .4, size * .24, -size * .6, size * .16, -size * .95, 0, -size * 1.1, -size * .16, -size * .95, -size * .24, -size * .6, 0, -size * .4), i % 2 == 0 ? LEAF : shade(LEAF, 1.18));
            g.setTransform(before);
        }
    }

    private static void draw(Graphics2D g, Thing thing) {
        var c = Color.decode(thing.color());
        switch (thing.what()) {
            case "LAMP" -> {
                g.setPaint(new RadialGradientPaint(0, -14, 40, new float[] {0, 1}, new Color[] {new Color(255, 224, 150, 120), new Color(255, 224, 150, 0)}));
                g.fill(oval(-40, -54, 80, 80));
                shadow(g, 40);
                solid(g, form(-9, 33, -16, 20, -10, 8, -3, 6, -1, 5, 1, 5, 3, 6, 10, 8, 16, 20, 9, 33), c);
                flat(g, box(-1.4, -4, 2.8, 12, 1), METAL);
                solid(g, corners(-13, -34, 13, -34, 22, -3, -22, -3), CREAM);
                flat(g, box(-22, -4.2, 44, 1.6, 1), shade(CREAM, .88));
            }
            case "FLOOR_LAMP" -> {
                shadow(g, 34);
                flat(g, oval(-13, 30, 26, 6), METAL);
                bar(g, 0, 32, 0, -34, METAL, 1.8);
                bar(g, 0, -34, 17, -38, METAL, 1.8);
                g.setPaint(new RadialGradientPaint(19, -24, 24, new float[] {0, 1}, new Color[] {new Color(255, 224, 150, 150), new Color(255, 224, 150, 0)}));
                g.fill(oval(-5, -48, 48, 48));
                solid(g, form(7, -26, 7, -44, 31, -44, 31, -26), c);
            }
            case "MUG" -> {
                shadow(g, 44);
                line(g, form(16, -4, 34, -8, 34, 20, 15, 20), shade(c, .86), 4.6);
                solid(g, form(-20, -14, -20, 10, -18, 33, -12, 33, -6, 34, 6, 34, 12, 33, 18, 33, 20, 10, 20, -14), c);
                flat(g, oval(-20, -18, 40, 8), shade(c, 1.2));
                flat(g, oval(-17.5, -16.8, 35, 5.8), new Color(0x5a3a28));
            }
            case "BOWL" -> {
                shadow(g, 56);
                solid(g, form(-31, -2, -28, 22, -12, 33, 0, 33, 12, 33, 28, 22, 31, -2), c);
                flat(g, oval(-31, -7, 62, 10), shade(c, 1.22));
                flat(g, oval(-28, -5.6, 56, 7.4), shade(c, .8));
            }
            case "KETTLE" -> {
                shadow(g, 50);
                line(g, form(-14, -16, -20, -42, 20, -42, 14, -16), DARK_WOOD, 3.4);
                solid(g, form(20, 8, 32, 4, 30, -10, 38, -14, 40, -10, 38, 8, 22, 22), shade(c, .9));
                solid(g, form(-23, 33, -28, 6, -18, -16, 0, -17, 18, -16, 28, 6, 23, 33), c);
                flat(g, oval(-12, -20, 24, 7), shade(c, 1.18));
                flat(g, oval(-3, -25, 6, 6), DARK_WOOD);
            }
            case "CUSHION" -> {
                shadow(g, 58);
                solid(g, form(-29, -25, -10, -20, 10, -20, 29, -25, 24, -8, 24, 14, 29, 32, 10, 28, -10, 28, -29, 32, -24, 14, -24, -8, -29, -25), c);
                for (int i = -2; i <= 2; i++) bar(g, -20, i * 9 + 3, 20, i * 9 + 3, shade(c, i % 2 == 0 ? 1.4 : 1.24), 1.8);
            }
            case "BLANKET" -> {
                shadow(g, 62);
                for (int i = 0; i < 4; i++) {
                    solid(g, box(-29, 22 - i * 11, 58, 11.5, 9), i % 2 == 0 ? c : shade(c, 1.35));
                    bar(g, -24, 28 - i * 11, 24, 28 - i * 11, shade(c, .78), .5);
                }
                for (int i = 0; i < 9; i++) bar(g, -24 + i * 1.5, 22, -24 + i * 1.5, 30, CREAM, .7);
            }
            case "CHAIR" -> {
                shadow(g, 48);
                bar(g, -16, 8, -20, 33, WOOD, 3);
                bar(g, 16, 8, 20, 33, WOOD, 3);
                bar(g, -9, 8, -10, 30, shade(WOOD, .8), 2.4);
                bar(g, 9, 8, 10, 30, shade(WOOD, .8), 2.4);
                solid(g, form(-20, 5, -23, -30, -12, -38, 0, -38, 12, -38, 23, -30, 20, 5), c);
                solid(g, box(-22, 1, 44, 9, 7), shade(c, .9));
            }
            case "TABLE" -> {
                shadow(g, 66);
                bar(g, -24, 2, -29, 33, shade(WOOD, .84), 3.4);
                bar(g, 24, 2, 29, 33, shade(WOOD, .84), 3.4);
                bar(g, 0, 2, 0, 30, shade(WOOD, .72), 3);
                solid(g, oval(-36, -8, 72, 15), WOOD);
                flat(g, oval(-36, -10, 72, 15), shade(WOOD, 1.16));
                solid(g, form(4, -4, 2, -16, 14, -16, 13, -4), c);
                leaves(g, 9, -12, 15);
            }
            case "VASE" -> {
                shadow(g, 34);
                leaves(g, 0, -4, 34);
                solid(g, form(-7, -10, -5, 0, -17, 6, -16, 18, -15, 28, -9, 33, 0, 33, 9, 33, 15, 28, 16, 18, 17, 6, 5, 0, 7, -10), c);
                flat(g, oval(-7, -12, 14, 4), shade(c, .72));
            }
            case "PLANT" -> {
                shadow(g, 36);
                leaves(g, 0, 8, 40);
                solid(g, corners(-17, 6, 17, 6, 13, 33, -13, 33), c);
                solid(g, box(-19, 2, 38, 8, 3), shade(c, 1.1));
            }
            case "CLOCK" -> {
                flat(g, oval(-29, -31, 62, 62), new Color(60, 45, 30, 30));
                solid(g, oval(-31, -34, 62, 62), c);
                flat(g, oval(-26, -29, 52, 52), CREAM);
                for (int i = 0; i < 12; i++) bar(g, Math.sin(i * Math.PI / 6) * 21, -3 - Math.cos(i * Math.PI / 6) * 21, Math.sin(i * Math.PI / 6) * 23, -3 - Math.cos(i * Math.PI / 6) * 23, METAL, i % 3 == 0 ? 1.6 : .8);
                bar(g, 0, -3, -9, -12, METAL, 2);
                bar(g, 0, -3, 12, -16, METAL, 1.4);
                flat(g, oval(-2, -5, 4, 4), c);
            }
            case "PRINT" -> {
                flat(g, box(-24, -36, 52, 70, 1), new Color(60, 45, 30, 30));
                flat(g, box(-26, -39, 52, 70, 1), DARK_WOOD);
                flat(g, box(-24, -37, 48, 66, 0), CREAM);
                var inside = new Rectangle2D.Double(-19, -32, 38, 56);
                flat(g, inside, shade(c, 1.62));
                var hills = new Area(oval(-34, 2, 50, 50));
                hills.intersect(new Area(inside));
                flat(g, oval(-3, -24, 17, 17), c);
                flat(g, hills, shade(c, .8));
                var more = new Area(oval(-6, 9, 52, 46));
                more.intersect(new Area(inside));
                flat(g, more, shade(c, 1.2));
            }
            case "NOTEBOOK" -> {
                shadow(g, 46);
                g.rotate(-.08);
                flat(g, box(-19, -29, 42, 62, 3), shade(CREAM, .9));
                solid(g, box(-22, -31, 42, 62, 3), c);
                flat(g, box(-22, -31, 7, 62, 3), shade(c, .74));
                flat(g, box(-8, -18, 21, 12, 1), CREAM);
                bar(g, 15, -31, 15, 31, shade(c, .6), 1.5);
            }
            case "CANDLE" -> {
                shadow(g, 38);
                flat(g, form(0, -19, -7, -25, -2, -31, 0, -38, 2, -31, 7, -25, 0, -19), new Color(0xf6b04a));
                bar(g, 0, -12, 0, -20, METAL, 1);
                solid(g, box(-18, -10, 36, 43, 6), c);
                flat(g, oval(-18, -14, 36, 8), CREAM);
                flat(g, box(-11, 6, 22, 15, 1), CREAM);
                bar(g, -6, 11, 6, 11, METAL, .8);
                bar(g, -4, 15, 4, 15, METAL, .6);
            }
            case "BAG" -> {
                shadow(g, 48);
                line(g, form(-11, -12, -12, -42, 12, -42, 11, -12), shade(c, .74), 2.8);
                solid(g, corners(-22, -14, 22, -14, 26, 33, -26, 33), c);
                flat(g, oval(-9, 2, 18, 18), shade(c, 1.5));
            }
            case "BOX" -> {
                shadow(g, 52);
                solid(g, box(-25, -28, 50, 61, 2), c);
                flat(g, box(-25, -12, 50, 20, 0), CREAM);
                bar(g, -14, -5, 14, -5, shade(c, .7), 2);
                bar(g, -9, 1, 9, 1, shade(c, .9), 1.2);
                for (int i = -1; i <= 1; i++) {
                    flat(g, oval(i * 14 - 5, 15, 10, 10), new Color(0xe3b878));
                    for (int j = 0; j < 3; j++) flat(g, oval(i * 14 - 2.6 + j * 2.2, 19 + j % 2 * 2, 1, 1), DARK_WOOD);
                }
            }
            case "BOTTLE" -> {
                shadow(g, 28);
                solid(g, form(-6, -26, -6, -14, -14, -12, -14, 0, -14, 14, -14, 33, -10, 33, -4, 34, 4, 34, 10, 33, 14, 33, 14, 14, 14, 0, 14, -12, 6, -14, 6, -26), c);
                flat(g, box(-7, -34, 14, 9, 3), METAL);
                flat(g, box(-14, 2, 28, 17, 0), CREAM);
                flat(g, oval(-5, 5, 10, 10), c);
            }
            case "SACK" -> {
                shadow(g, 54);
                solid(g, form(-20, -26, -30, -4, -28, 20, -24, 33, -8, 35, 8, 35, 24, 33, 28, 20, 30, -4, 20, -26), new Color(0xd9c29a));
                solid(g, form(-20, -26, -24, -34, -8, -36, 0, -35, 8, -36, 24, -34, 20, -26), new Color(0xcbb286));
                bar(g, -20, -26, 20, -26, c, 2.6);
                flat(g, box(-15, -10, 30, 24, 2), CREAM);
                flat(g, oval(-7, -5, 14, 14), c);
            }
            case "JAR" -> {
                shadow(g, 40);
                solid(g, box(-19, -18, 38, 51, 12), c);
                flat(g, box(-19, -2, 38, 20, 0), CREAM);
                bar(g, -10, 5, 10, 5, shade(c, .7), 1.8);
                bar(g, -6, 11, 6, 11, shade(c, .8), 1.2);
                solid(g, box(-17, -28, 34, 11, 4), METAL);
            }
            default -> {
                shadow(g, 40);
                solid(g, oval(-26, -20, 52, 52), c);
            }
        }
    }
}
