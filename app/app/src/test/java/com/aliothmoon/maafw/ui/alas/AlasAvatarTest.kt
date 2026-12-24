package com.aliothmoon.maafw.ui.alas

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AlasAvatarTest {
    @Test fun `accept official and fork image headers with wrapped data`() {
        for (mime in listOf("image/png", "img/png", "image/jpeg", "image/webp")) {
            assertArrayEquals(byteArrayOf(1, 2, 3), embeddedAvatarBytes("data:$mime;base64,AQ\n ID"))
        }
    }

    @Test fun `unusable or external images fall back to the bundled avatar`() {
        for (href in listOf("https://example.org/avatar.png", "file:///icon.png", "data:image/svg+xml;base64,AQID",
            "data:image/png;base64,!", "data:image/png;base64,", "data:image/png;base64")) {
            assertNull(embeddedAvatarBytes(href))
        }
    }
}
