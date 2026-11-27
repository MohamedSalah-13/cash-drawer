package com.hamza.cashdrawer.app;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * The program's icon - a till with its drawer out - drawn at each size rather than shipped as a picture. The installer's
 * script runs {@link #main} to write the {@code .ico} the launcher and the Setup carry.
 */
public final class AppIcon {

    private static final int[] ICO_SIZES = {16, 24, 32, 48, 64, 256};

    private AppIcon() {
    }

    public static BufferedImage draw(int size) {
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.scale(size / 32.0, size / 32.0);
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
        g.dispose();
        return image;
    }

    /** Writes a Windows icon of every size, each a PNG inside. */
    public static void writeIco(Path file) throws IOException {
        List<byte[]> pictures = new ArrayList<>();
        for (int size : ICO_SIZES) {
            ByteArrayOutputStream png = new ByteArrayOutputStream();
            ImageIO.write(draw(size), "png", png);
            pictures.add(png.toByteArray());
        }
        int offset = 6 + 16 * ICO_SIZES.length;
        ByteBuffer out = ByteBuffer.allocate(offset + pictures.stream().mapToInt(p -> p.length).sum())
                .order(ByteOrder.LITTLE_ENDIAN);
        out.putShort((short) 0).putShort((short) 1).putShort((short) ICO_SIZES.length);
        for (int i = 0; i < ICO_SIZES.length; i++) {
            byte side = (byte) (ICO_SIZES[i] >= 256 ? 0 : ICO_SIZES[i]);
            out.put(side).put(side).put((byte) 0).put((byte) 0);
            out.putShort((short) 1).putShort((short) 32);
            out.putInt(pictures.get(i).length).putInt(offset);
            offset += pictures.get(i).length;
        }
        pictures.forEach(out::put);
        Files.write(file, out.array());
    }

    public static void main(String[] args) throws IOException {
        if (args.length != 1) {
            System.err.println("Usage: AppIcon <file.ico>");
            System.exit(2);
        }
        writeIco(Path.of(args[0]));
    }
}
