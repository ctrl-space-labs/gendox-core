package dev.ctrlspace.gendox.gendoxcoreapi.utils;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ImageUtilsPageScaleTest {

    @Test
    void standardPagesKeepTheirResolution() {
        assertEquals(2560d / 600, ImageUtils.pageScale(600, 840, 2560));
        assertEquals(1024d / 600, ImageUtils.pageScale(840, 600, 1024));
    }

    @Test
    void panoramicPagesHaveABoundedRaster() {
        double scale = ImageUtils.pageScale(100, 100000, 2560);
        assertTrue(100 * scale * 100000 * scale <= 16_000_001);
        assertThrows(IllegalArgumentException.class, () -> ImageUtils.pageScale(0, 100, 2560));
    }
}
