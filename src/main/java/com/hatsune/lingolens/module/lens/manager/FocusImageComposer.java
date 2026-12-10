package com.hatsune.lingolens.module.lens.manager;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Base64;
import java.util.List;

/**
 * Builds the two images sent for a user-circled "focus" recognition: the full
 * frame with a red outline around the circled area (for context and so the
 * model knows where to look), and a padded crop of that area (for detail).
 */
@Slf4j
@Component
public class FocusImageComposer {

    /** Smallest focus side, in 0-1000 units, so a tiny tap still yields a usable crop. */
    static final int MIN_REGION_SIDE = 60;

    private static final double CROP_PADDING_RATIO = 0.2D;
    private static final int MAX_FULL_EDGE = 1024;
    private static final int MAX_CROP_EDGE = 768;

    /**
     * @param ymin top edge, 0-1000 of image height
     * @param xmin left edge, 0-1000 of image width
     * @param ymax bottom edge, 0-1000 of image height
     * @param xmax right edge, 0-1000 of image width
     */
    public record FocusRegion(int ymin, int xmin, int ymax, int xmax) {

        /**
         * Parses [ymin,xmin,ymax,xmax] in 0-1000 units, clamping into range and
         * enforcing a minimum size. Returns null when the value is unusable.
         */
        public static FocusRegion of(List<Integer> box) {
            if (box == null || box.size() != 4 || box.stream().anyMatch(value -> value == null)) {
                return null;
            }
            int ymin = clamp(Math.min(box.get(0), box.get(2)));
            int ymax = clamp(Math.max(box.get(0), box.get(2)));
            int xmin = clamp(Math.min(box.get(1), box.get(3)));
            int xmax = clamp(Math.max(box.get(1), box.get(3)));
            int[] vertical = ensureMinSide(ymin, ymax);
            int[] horizontal = ensureMinSide(xmin, xmax);
            return new FocusRegion(vertical[0], horizontal[0], vertical[1], horizontal[1]);
        }

        public boolean containsPoint(double x1000, double y1000, double tolerance) {
            double padX = (xmax - xmin) * tolerance;
            double padY = (ymax - ymin) * tolerance;
            return x1000 >= xmin - padX && x1000 <= xmax + padX
                    && y1000 >= ymin - padY && y1000 <= ymax + padY;
        }

        /**
         * Clips a 0-1000 box to this region expanded by tolerance on each side.
         * Falls back to the region when the clipped box would be empty.
         */
        public List<Integer> clipBox2d(double boxYmin, double boxXmin, double boxYmax, double boxXmax,
                                       double tolerance) {
            double padX = (xmax - xmin) * tolerance;
            double padY = (ymax - ymin) * tolerance;
            int top = (int) Math.round(Math.max(Math.min(boxYmin, boxYmax), ymin - padY));
            int left = (int) Math.round(Math.max(Math.min(boxXmin, boxXmax), xmin - padX));
            int bottom = (int) Math.round(Math.min(Math.max(boxYmin, boxYmax), ymax + padY));
            int right = (int) Math.round(Math.min(Math.max(boxXmin, boxXmax), xmax + padX));
            if (bottom - top < 1 || right - left < 1) {
                return toBox2d();
            }
            return List.of(clamp(top), clamp(left), clamp(bottom), clamp(right));
        }

        public List<Integer> toBox2d() {
            return List.of(ymin, xmin, ymax, xmax);
        }

        private static int clamp(int value) {
            return Math.max(0, Math.min(1000, value));
        }

        private static int[] ensureMinSide(int min, int max) {
            if (max - min >= MIN_REGION_SIDE) {
                return new int[]{min, max};
            }
            int center = (min + max) / 2;
            int start = Math.max(0, Math.min(1000 - MIN_REGION_SIDE, center - MIN_REGION_SIDE / 2));
            return new int[]{start, start + MIN_REGION_SIDE};
        }
    }

    /**
     * @param annotatedDataUrl full frame with the red outline, as a JPEG data URL
     * @param cropDataUrl      padded crop of the circled area, as a JPEG data URL
     */
    public record FocusImages(String annotatedDataUrl, String cropDataUrl) {
    }

    /**
     * Returns null when the source cannot be decoded, so callers can fall back
     * to a normal scan instead of failing.
     */
    public FocusImages compose(byte[] sourceBytes, FocusRegion region) {
        return compose(sourceBytes, region, null);
    }

    /**
     * @param deviceCropBytes optional crop of the region cut on the device from
     *                        the original higher-resolution frame; used instead
     *                        of cropping the (smaller) uploaded image when it
     *                        decodes
     */
    public FocusImages compose(byte[] sourceBytes, FocusRegion region, byte[] deviceCropBytes) {
        if (sourceBytes == null || sourceBytes.length == 0 || region == null) {
            return null;
        }
        try {
            BufferedImage source = ImageIO.read(new ByteArrayInputStream(sourceBytes));
            if (source == null) {
                return null;
            }
            BufferedImage deviceCrop = decodeOrNull(deviceCropBytes);
            BufferedImage crop = deviceCrop != null
                    ? fitWithin(deviceCrop, MAX_CROP_EDGE)
                    : crop(source, region);
            return new FocusImages(
                    toJpegDataUrl(annotate(source, region)),
                    toJpegDataUrl(crop));
        } catch (Exception e) {
            log.warn("lens focus image compose failed", e);
            return null;
        }
    }

    BufferedImage annotate(BufferedImage source, FocusRegion region) {
        double scale = Math.min(1D, (double) MAX_FULL_EDGE / Math.max(source.getWidth(), source.getHeight()));
        int width = Math.max(1, (int) Math.round(source.getWidth() * scale));
        int height = Math.max(1, (int) Math.round(source.getHeight() * scale));
        BufferedImage annotated = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = annotated.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.drawImage(source, 0, 0, width, height, null);
            float stroke = Math.max(3F, Math.max(width, height) / 160F);
            graphics.setStroke(new BasicStroke(stroke));
            graphics.setColor(new Color(255, 32, 32));
            int left = (int) Math.round(region.xmin() / 1000D * width);
            int top = (int) Math.round(region.ymin() / 1000D * height);
            int right = (int) Math.round(region.xmax() / 1000D * width);
            int bottom = (int) Math.round(region.ymax() / 1000D * height);
            graphics.drawOval(left, top, Math.max(1, right - left), Math.max(1, bottom - top));
        } finally {
            graphics.dispose();
        }
        return annotated;
    }

    BufferedImage crop(BufferedImage source, FocusRegion region) {
        int sourceWidth = source.getWidth();
        int sourceHeight = source.getHeight();
        double padX = (region.xmax() - region.xmin()) * CROP_PADDING_RATIO;
        double padY = (region.ymax() - region.ymin()) * CROP_PADDING_RATIO;
        int left = clampPixel((region.xmin() - padX) / 1000D * sourceWidth, sourceWidth);
        int top = clampPixel((region.ymin() - padY) / 1000D * sourceHeight, sourceHeight);
        int right = clampPixel((region.xmax() + padX) / 1000D * sourceWidth, sourceWidth);
        int bottom = clampPixel((region.ymax() + padY) / 1000D * sourceHeight, sourceHeight);
        int cropWidth = Math.max(1, right - left);
        int cropHeight = Math.max(1, bottom - top);
        double scale = (double) MAX_CROP_EDGE / Math.max(cropWidth, cropHeight);
        int width = Math.max(1, (int) Math.round(cropWidth * scale));
        int height = Math.max(1, (int) Math.round(cropHeight * scale));
        BufferedImage cropped = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = cropped.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            graphics.drawImage(source,
                    0, 0, width, height,
                    left, top, left + cropWidth, top + cropHeight,
                    null);
        } finally {
            graphics.dispose();
        }
        return cropped;
    }

    private static BufferedImage decodeOrNull(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return null;
        }
        try {
            return ImageIO.read(new ByteArrayInputStream(bytes));
        } catch (Exception e) {
            return null;
        }
    }

    /** Downscales so the long edge is at most maxEdge; never upscales. */
    static BufferedImage fitWithin(BufferedImage image, int maxEdge) {
        double scale = Math.min(1D, (double) maxEdge / Math.max(image.getWidth(), image.getHeight()));
        int width = Math.max(1, (int) Math.round(image.getWidth() * scale));
        int height = Math.max(1, (int) Math.round(image.getHeight() * scale));
        BufferedImage fitted = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = fitted.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            graphics.drawImage(image, 0, 0, width, height, null);
        } finally {
            graphics.dispose();
        }
        return fitted;
    }

    private static int clampPixel(double value, int limit) {
        return (int) Math.max(0, Math.min(limit, Math.round(value)));
    }

    private static String toJpegDataUrl(BufferedImage image) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(image, "jpg", output);
        return "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(output.toByteArray());
    }
}
