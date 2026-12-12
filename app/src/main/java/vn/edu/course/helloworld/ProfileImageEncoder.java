package vn.edu.course.helloworld;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.net.Uri;
import android.util.Base64;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** Normalize all eight EXIF orientations before resizing and stripping camera metadata. */
final class ProfileImageEncoder {
    private ProfileImageEncoder() {}
    static Bitmap orient(Bitmap image, int orientation) {
        Matrix matrix = new Matrix();
        switch (orientation) {
            case 2: matrix.setScale(-1, 1); break;
            case 3: matrix.setRotate(180); break;
            case 4: matrix.setScale(1, -1); break;
            case 5: matrix.setRotate(90); matrix.postScale(-1, 1); break;
            case 6: matrix.setRotate(90); break;
            case 7: matrix.setRotate(-90); matrix.postScale(-1, 1); break;
            case 8: matrix.setRotate(-90); break;
            default: return image;
        }
        return Bitmap.createBitmap(image, 0, 0, image.getWidth(), image.getHeight(), matrix, true);
    }
    static String compressImage(android.content.Context context, Uri uri, int maxDimension) throws IOException {
        Bitmap image = decodeSampledBitmap(context, uri, maxDimension);
        int orientation = android.media.ExifInterface.ORIENTATION_NORMAL;
        try (InputStream stream = context.getContentResolver().openInputStream(uri)) {
            if (stream != null) orientation = new android.media.ExifInterface(stream).getAttributeInt(
                    android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL);
        } catch (IOException ignored) { /* Formats without EXIF retain their decoded orientation. */ }
        Bitmap oriented = orient(image, orientation);
        if (oriented != image) { image.recycle(); image = oriented; }
        int width = image.getWidth();
        int height = image.getHeight();
        float scale = Math.min(1f, (float) maxDimension / Math.max(width, height));
        if (scale < 1f) {
            Bitmap resized = Bitmap.createScaledBitmap(image,
                    Math.max(1, Math.round(width * scale)),
                    Math.max(1, Math.round(height * scale)), true);
            image.recycle();
            image = resized;
        }

        ByteArrayOutputStream output = new ByteArrayOutputStream();
        int quality = 84;
        try {
            while (true) {
                output.reset();
                if (!image.compress(Bitmap.CompressFormat.JPEG, quality, output)) {
                    throw new IOException(context.getString(R.string.tv1_image_compress_failed));
                }
                if (output.size() <= 320_000) break;
                if (quality > 52) {
                    quality -= 8;
                    continue;
                }
                int nextWidth = Math.max(1, Math.round(image.getWidth() * 0.82f));
                int nextHeight = Math.max(1, Math.round(image.getHeight() * 0.82f));
                if (nextWidth == image.getWidth() && nextHeight == image.getHeight()) {
                    throw new IOException(context.getString(R.string.tv1_image_resize_failed));
                }
                Bitmap smaller = Bitmap.createScaledBitmap(
                        image, nextWidth, nextHeight, true);
                image.recycle();
                image = smaller;
                quality = 76;
            }
            return "data:image/jpeg;base64," + Base64.encodeToString(
                    output.toByteArray(), Base64.NO_WRAP);
        } finally {
            image.recycle();
        }
    }

    private static Bitmap decodeSampledBitmap(android.content.Context context, Uri uri, int maxDimension) throws IOException {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream stream = context.getContentResolver().openInputStream(uri)) {
            if (stream == null) throw new IOException(context.getString(R.string.tv1_image_open_failed));
            BitmapFactory.decodeStream(stream, null, bounds);
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw new IOException(context.getString(R.string.tv1_image_invalid));
        }

        int sampleSize = 1;
        while (Math.max(bounds.outWidth / sampleSize, bounds.outHeight / sampleSize)
                > maxDimension * 2) {
            sampleSize *= 2;
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sampleSize;
        try (InputStream stream = context.getContentResolver().openInputStream(uri)) {
            if (stream == null) throw new IOException(context.getString(R.string.tv1_image_open_failed));
            Bitmap bitmap = BitmapFactory.decodeStream(stream, null, options);
            if (bitmap == null) throw new IOException(context.getString(R.string.tv1_image_read_failed));
            return bitmap;
        }
    }

}
