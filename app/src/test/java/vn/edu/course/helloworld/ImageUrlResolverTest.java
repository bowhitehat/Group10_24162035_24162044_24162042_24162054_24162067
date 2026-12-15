package vn.edu.course.helloworld;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertFalse;

public class ImageUrlResolverTest {
    private static final String UPLOAD =
            "/uploads/1-cover-73562b79-c111-43bb-836e-14edc8099090.jpg";
    private static final String USB_API = "http://127.0.0.1:3000/api/v1";

    @Test
    public void loadsEmulatorUploadsThroughThePhoneBackend() {
        assertEquals("http://127.0.0.1:3000" + UPLOAD,
                ImageUrlResolver.resolve("http://10.0.2.2:3000" + UPLOAD, USB_API));
    }

    @Test
    public void supportsLanChangesAndRelativeUploads() {
        String api = "https://192.168.1.50:3443/api/v1/";
        String expected = "https://192.168.1.50:3443" + UPLOAD;
        assertEquals(expected, ImageUrlResolver.resolve("http://127.0.0.1:3000" + UPLOAD, api));
        assertEquals(expected, ImageUrlResolver.resolve("http://172.20.1.5:3000" + UPLOAD, api));
        assertEquals(expected, ImageUrlResolver.resolve(UPLOAD, api));
    }

    @Test
    public void preservesExternalImagesAndTheirSignedQueries() {
        String url = "https://images.example.com" + UPLOAD + "?signature=abc%2F123";
        assertEquals(url, ImageUrlResolver.resolve(url, USB_API));
        String localExternal = "http://192.168.1.6:9000/uploads/photo.jpg";
        assertEquals(localExternal, ImageUrlResolver.resolve(localExternal, USB_API));
    }

    @Test
    public void authenticatesOnlyProfileUploadsOnTheExactApiOrigin() {
        String api = "https://api.example.com/api/v1";
        assertTrue(ImageUrlResolver.isAuthenticatedProfile("https://api.example.com" + UPLOAD, api));
        assertTrue(ImageUrlResolver.isAuthenticatedProfile("https://api.example.com:443" + UPLOAD, api));
        assertFalse(ImageUrlResolver.isAuthenticatedProfile("https://other.example.com" + UPLOAD, api));
        assertFalse(ImageUrlResolver.isAuthenticatedProfile("http://api.example.com" + UPLOAD, api));
        assertFalse(ImageUrlResolver.isAuthenticatedProfile("https://api.example.com:444" + UPLOAD, api));
        assertFalse(ImageUrlResolver.isAuthenticatedProfile("https://user@api.example.com" + UPLOAD, api));
        assertFalse(ImageUrlResolver.isAuthenticatedProfile("https://api.example.com/redirect", api));
        assertFalse(ImageUrlResolver.isAuthenticatedProfile(null, api));
    }

    @Test
    public void rejectsInvalidOrNonHttpImages() {
        assertNull(ImageUrlResolver.resolve(null, USB_API));
        assertNull(ImageUrlResolver.resolve("", USB_API));
        assertNull(ImageUrlResolver.resolve("not a url", USB_API));
        assertNull(ImageUrlResolver.resolve("file:///sdcard/photo.jpg", USB_API));
        assertNull(ImageUrlResolver.resolve("//example.com/photo.jpg", USB_API));
    }
}
