package vn.edu.course.helloworld;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import android.util.Base64;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** Decode a bounded image, honor EXIF orientation, crop square and omit original metadata. */
final class SpaceIconImage {
    private SpaceIconImage() {}

    static String encode(Context context, Uri uri) throws IOException {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream stream = context.getContentResolver().openInputStream(uri)) {
            BitmapFactory.decodeStream(stream, null, bounds);
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0
                || (long) bounds.outWidth * bounds.outHeight > 200_000_000L)
            throw new IOException("Không thể đọc ảnh đã chọn");
        int orientation = ExifInterface.ORIENTATION_NORMAL;
        try (InputStream stream = context.getContentResolver().openInputStream(uri)) {
            if (stream != null) orientation = new ExifInterface(stream)
                    .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
        } catch (IOException ignored) { /* Some supported image formats have no EXIF. */ }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = 1;
        while (bounds.outWidth / options.inSampleSize > 1024 || bounds.outHeight / options.inSampleSize > 1024)
            options.inSampleSize *= 2;
        Bitmap image;
        try (InputStream stream = context.getContentResolver().openInputStream(uri)) {
            image = BitmapFactory.decodeStream(stream, null, options);
        }
        if (image == null) throw new IOException("Không thể đọc ảnh đã chọn");
        try {
            Matrix transform = new Matrix();
            switch (orientation) {
                case 2: transform.setScale(-1, 1); break;
                case 3: transform.setRotate(180); break;
                case 4: transform.setScale(1, -1); break;
                case 5: transform.setRotate(90); transform.postScale(-1, 1); break;
                case 6: transform.setRotate(90); break;
                case 7: transform.setRotate(-90); transform.postScale(-1, 1); break;
                case 8: transform.setRotate(-90); break;
                default: break;
            }
            Bitmap oriented = Bitmap.createBitmap(image, 0, 0, image.getWidth(), image.getHeight(), transform, true);
            if (oriented != image) { image.recycle(); image = oriented; }
            int side = Math.min(image.getWidth(), image.getHeight());
            Bitmap square = Bitmap.createBitmap(image, (image.getWidth() - side) / 2,
                    (image.getHeight() - side) / 2, side, side);
            if (square != image) { image.recycle(); image = square; }
            if (side > 512) {
                Bitmap smaller = Bitmap.createScaledBitmap(image, 512, 512, true);
                image.recycle(); image = smaller;
            }
            if (image.hasAlpha()) {
                Bitmap opaque = Bitmap.createBitmap(image.getWidth(), image.getHeight(), Bitmap.Config.ARGB_8888);
                android.graphics.Canvas canvas = new android.graphics.Canvas(opaque);
                canvas.drawColor(android.graphics.Color.WHITE);
                canvas.drawBitmap(image, 0, 0, null);
                image.recycle(); image = opaque;
            }
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            for (int quality = 84; quality >= 36; quality -= 8) {
                output.reset();
                if (!image.compress(Bitmap.CompressFormat.JPEG, quality, output))
                    throw new IOException("Không thể nén ảnh");
                if (output.size() <= 320_000)
                    return "data:image/jpeg;base64," + Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP);
            }
            throw new IOException("Ảnh quá lớn, hãy chọn ảnh khác");
        } finally { image.recycle(); }
    }
}
