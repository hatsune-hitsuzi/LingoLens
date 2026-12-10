package com.hatsune.lingolens.module.lens.manager;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FocusImageComposerTest {

    private final FocusImageComposer composer = new FocusImageComposer();

    @Test
    void regionClampsSwapsAndEnforcesMinimumSize() {
        FocusImageComposer.FocusRegion region = FocusImageComposer.FocusRegion.of(Arrays.asList(900, 1200, -50, 990));

        assertNotNull(region);
        assertEquals(0, region.ymin());
        assertEquals(900, region.ymax());
        assertEquals(1000 - FocusImageComposer.MIN_REGION_SIDE, region.xmin());
        assertEquals(1000, region.xmax());
    }

    @Test
    void regionRejectsMalformedInput() {
        assertNull(FocusImageComposer.FocusRegion.of(null));
        assertNull(FocusImageComposer.FocusRegion.of(List.of(1, 2, 3)));
        assertNull(FocusImageComposer.FocusRegion.of(Arrays.asList(1, null, 3, 4)));
    }

    @Test
    void regionContainsPointWithTolerance() {
        FocusImageComposer.FocusRegion region = FocusImageComposer.FocusRegion.of(List.of(400, 400, 600, 600));

        assertTrue(region.containsPoint(500, 500, 0));
        assertTrue(region.containsPoint(620, 500, 0.15));
        assertFalse(region.containsPoint(700, 500, 0.15));
    }

    @Test
    void composeProducesDecodableAnnotatedFrameAndZoomedCrop() throws Exception {
        byte[] source = jpeg(1600, 900);
        FocusImageComposer.FocusRegion region = FocusImageComposer.FocusRegion.of(List.of(300, 400, 500, 600));

        FocusImageComposer.FocusImages images = composer.compose(source, region);

        assertNotNull(images);
        BufferedImage annotated = decode(images.annotatedDataUrl());
        BufferedImage crop = decode(images.cropDataUrl());
        assertEquals(1024, annotated.getWidth());
        assertEquals(576, annotated.getHeight());
        assertEquals(768, Math.max(crop.getWidth(), crop.getHeight()));
        // Region spans 320x180 source pixels; 20% padding each side keeps the 16:9 shape.
        assertEquals(16D / 9D, (double) crop.getWidth() / crop.getHeight(), 0.05D);
    }

    @Test
    void annotateDrawsRedOutlineOnTheRegionEdge() throws Exception {
        BufferedImage source = ImageIO.read(new ByteArrayInputStream(jpeg(1000, 1000)));
        FocusImageComposer.FocusRegion region = FocusImageComposer.FocusRegion.of(List.of(200, 200, 800, 800));

        BufferedImage annotated = composer.annotate(source, region);

        Color edge = new Color(annotated.getRGB(500, 200));
        assertTrue(edge.getRed() > 200 && edge.getGreen() < 100, "outline top should be red, was " + edge);
        Color center = new Color(annotated.getRGB(500, 500));
        assertTrue(center.getRed() < 100, "outline must not fill the object, was " + center);
    }

    @Test
    void composeReturnsNullForUndecodableBytes() {
        FocusImageComposer.FocusRegion region = FocusImageComposer.FocusRegion.of(List.of(0, 0, 500, 500));

        assertNull(composer.compose(new byte[]{1, 2, 3}, region));
        assertNull(composer.compose(null, region));
    }

    private static byte[] jpeg(int width, int height) throws Exception {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D graphics = image.createGraphics();
        graphics.setColor(new Color(30, 60, 90));
        graphics.fillRect(0, 0, width, height);
        graphics.dispose();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(image, "jpg", output);
        return output.toByteArray();
    }

    private static BufferedImage decode(String dataUrl) throws Exception {
        assertTrue(dataUrl.startsWith("data:image/jpeg;base64,"));
        byte[] bytes = Base64.getDecoder().decode(dataUrl.substring(dataUrl.indexOf(',') + 1));
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
        assertNotNull(image);
        return image;
    }
    @Test
    void composeUsesDecodableDeviceCropInsteadOfCroppingTheUpload() throws Exception {
        FocusImageComposer.FocusRegion region = FocusImageComposer.FocusRegion.of(List.of(300, 400, 500, 600));

        FocusImageComposer.FocusImages images = composer.compose(jpeg(1600, 900), region, jpeg(500, 400));

        BufferedImage crop = decode(images.cropDataUrl());
        // The device crop is used as-is (never upscaled), not re-cut from the upload.
        assertEquals(500, crop.getWidth());
        assertEquals(400, crop.getHeight());
    }

    @Test
    void composeDownscalesLargeDeviceCropAndIgnoresUndecodableOne() throws Exception {
        FocusImageComposer.FocusRegion region = FocusImageComposer.FocusRegion.of(List.of(300, 400, 500, 600));

        BufferedImage large = decode(composer.compose(jpeg(1600, 900), region, jpeg(2000, 1000)).cropDataUrl());
        BufferedImage fallback = decode(composer.compose(jpeg(1600, 900), region, new byte[]{9, 9}).cropDataUrl());

        assertEquals(768, large.getWidth());
        assertEquals(384, large.getHeight());
        assertEquals(768, Math.max(fallback.getWidth(), fallback.getHeight()));
    }
}
