package dev.ctrlspace.gendox.gendoxcoreapi.services;

import com.amazonaws.services.s3.AmazonS3;
import com.amazonaws.services.s3.model.GetObjectMetadataRequest;
import com.amazonaws.services.s3.model.ObjectMetadata;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DownloadChecksumTest {

    @Test
    void onlyAMatchingWholeFileChecksumCanReplaceADownload() {
        DownloadService downloads = mock(DownloadService.class, CALLS_REAL_METHODS);
        AmazonS3 s3 = mock(AmazonS3.class);
        ReflectionTestUtils.setField(downloads, "s3", s3);
        String url = "s3://bucket/dir/book.pdf";
        String expected = "00".repeat(32);
        assertFalse(downloads.matchesChecksum("file:/tmp/book.pdf", expected));
        verifyNoInteractions(s3);

        ObjectMetadata metadata = new ObjectMetadata();
        when(s3.getObjectMetadata(any(GetObjectMetadataRequest.class))).thenReturn(metadata);
        assertFalse(downloads.matchesChecksum(url, expected));
        String checksum = Base64.getEncoder().encodeToString(new byte[32]);
        metadata.setHeader("x-amz-checksum-sha256", checksum + "-2");
        assertFalse(downloads.matchesChecksum(url, expected));
        metadata.setHeader("x-amz-checksum-sha256", checksum);
        assertFalse(downloads.matchesChecksum(url, "ff".repeat(32)));
        assertTrue(downloads.matchesChecksum(url, expected));
    }
}
