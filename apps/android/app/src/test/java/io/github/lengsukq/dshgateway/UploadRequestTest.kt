package io.github.lengsukq.dshgateway

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class UploadRequestTest {
    @Test fun normalizesAcceptedMimeTypesAndDropsGarbage() {
        assertArrayEquals(
            arrayOf("application/pdf", "image/png"),
            UploadRequest.mimeTypes(arrayOf("application/pdf, image/png", "not a mime", "../x")),
        )
    }

    @Test fun mapsExtensionAcceptTypesAndFallsBackToAnyFile() {
        assertArrayEquals(arrayOf("image/jpeg"), UploadRequest.mimeTypes(arrayOf(".jpg")))
        assertArrayEquals(arrayOf("*/*"), UploadRequest.mimeTypes(emptyArray()))
        assertArrayEquals(arrayOf("*/*"), UploadRequest.mimeTypes(null))
    }

    @Test fun issuerSuppliedFilenameCannotEscapeItsStagingDirectory() {
        assertEquals("report.pdf", UploadStaging.safeName("../../report.pdf"))
        assertEquals("upload.bin", UploadStaging.safeName(""))
        assertEquals("a.txt", UploadStaging.safeName("dir\\a.txt"))
    }
}
