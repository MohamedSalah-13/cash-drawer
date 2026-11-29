package com.hamza.cashdrawer.app;

import com.hamza.icons.IconDrawing;
import com.hamza.icons.IconSet;
import com.hamza.icons.fx.AppIcons;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;

/**
 * The program's icon - a till with its drawer out - drawn at each size by app-icons rather than shipped as one picture.
 *
 * <p>The installer's script runs {@code AppIcon <file.ico>} to write the icon the launcher and the Setup carry. The
 * windows' icons are PNGs in the program's resources, written by {@code AppIcon --window <app module folder>} when the
 * drawing changes; a test fails while they and the drawing differ.
 */
public final class AppIcon {

    /** The drawing, on a grid of 32 units a side. */
    public static final IconDrawing DRAWING = IconDrawing.grid(32, AppIcon::paint);

    /** Where the windows' icons are, under the app module, with {@code %d} for the size. */
    static final String WINDOW_ICONS = "src/main/resources/com/hamza/cashdrawer/app/icons/icon-%d.png";

    /** Loaded on first use: the icon writer runs before the PNGs exist, and needs no window. */
    private static final class Windows {
        static final AppIcons ICONS =
                AppIcons.load(AppIcon.class::getResourceAsStream, "/com/hamza/cashdrawer/app/icons/icon-%d.png");
    }

    private AppIcon() {
    }

    private static void paint(Graphics2D g, int size) {
        g.setColor(new Color(0x2E, 0x7D, 0x32));
        g.fillRoundRect(4, 5, 24, 13, 5, 5);
        g.setColor(new Color(0xF5, 0xF5, 0xF5));
        g.fillRoundRect(2, 18, 28, 10, 4, 4);
        g.setColor(new Color(0x1B, 0x5E, 0x20));
        g.setStroke(new BasicStroke(1.6f));
        g.drawRoundRect(2, 18, 28, 10, 4, 4);
        g.fillRoundRect(12, 22, 8, 3, 2, 2);
        g.setColor(Color.WHITE);
        g.fillRect(8, 9, 16, 4);
    }

    /** The icon at one size: the tray's. */
    public static BufferedImage draw(int size) {
        return DRAWING.render(size);
    }

    /** The tray's icon when something the program does has stopped: the same, with a red mark in its corner. */
    public static BufferedImage drawWarning(int size) {
        BufferedImage image = draw(size);
        Graphics2D g = image.createGraphics();
        try {
            g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
            double side = size * 0.46;
            double at = size - side;
            g.setColor(Color.WHITE);
            g.fill(new java.awt.geom.Ellipse2D.Double(at - size * 0.04, 0, side + size * 0.04, side + size * 0.04));
            g.setColor(new Color(0xC6, 0x28, 0x28));
            g.fill(new java.awt.geom.Ellipse2D.Double(at, size * 0.02, side, side));
        } finally {
            g.dispose();
        }
        return image;
    }

    /** The icons the windows carry, loaded from the resources. */
    public static AppIcons windows() {
        return Windows.ICONS;
    }

    /** The PNGs the windows' icons are read from, for writing or checking against the drawing. */
    static IconSet windowIcons() {
        return IconSet.of(DRAWING).pngs(WINDOW_ICONS);
    }

    /** Writes a Windows icon at the usual sizes. */
    public static void writeIco(Path file) throws IOException {
        Path absolute = file.toAbsolutePath();
        IconSet.of(DRAWING).ico(absolute.getFileName().toString()).write(absolute.getParent());
    }

    public static void main(String[] args) throws IOException {
        if (args.length == 2 && "--window".equals(args[0])) {
            windowIcons().write(Path.of(args[1])).forEach(System.out::println);
        } else if (args.length == 1) {
            writeIco(Path.of(args[0]));
        } else {
            System.err.println("Usage: AppIcon <file.ico>  |  AppIcon --window <app module folder>");
            System.exit(2);
        }
    }
}
