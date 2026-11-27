package vn.edu.course.helloworld;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Build;

import java.io.IOException;
import java.io.InputStream;

final class StickerBitmapProcessor {
    static final int INPUT_EDGE = 1536;
    static final int OUTPUT_EDGE = 512;

    private StickerBitmapProcessor() { }

    static Bitmap decode(Context context, Uri uri) throws IOException {
        Bitmap bitmap;
        if (Build.VERSION.SDK_INT >= 28) {
            bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.getContentResolver(), uri),
                    (decoder, info, source) -> {
                        decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                        int width = info.getSize().getWidth(), height = info.getSize().getHeight();
                        float scale = Math.min(1f, INPUT_EDGE / (float) Math.max(width, height));
                        decoder.setTargetSize(Math.max(1, Math.round(width * scale)), Math.max(1, Math.round(height * scale)));
                    });
        } else {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            try (InputStream input = context.getContentResolver().openInputStream(uri)) { BitmapFactory.decodeStream(input, null, options); }
            if (options.outWidth <= 0 || options.outHeight <= 0) throw new IOException("Invalid image");
            options.inJustDecodeBounds = false;
            options.inSampleSize = 1;
            while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > INPUT_EDGE) options.inSampleSize *= 2;
            options.inPreferredConfig = Bitmap.Config.ARGB_8888;
            try (InputStream input = context.getContentResolver().openInputStream(uri)) { bitmap = BitmapFactory.decodeStream(input, null, options); }
            int orientation = ExifInterface.ORIENTATION_NORMAL;
            try (InputStream input = context.getContentResolver().openInputStream(uri)) {
                orientation = new ExifInterface(input).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            } catch (IOException ignored) { /* Formats without EXIF use the decoded orientation. */ }
            if (bitmap != null) {
                Matrix transform = new Matrix();
                switch (orientation) {
                    case ExifInterface.ORIENTATION_FLIP_HORIZONTAL: transform.setScale(-1, 1); break;
                    case ExifInterface.ORIENTATION_ROTATE_180: transform.setRotate(180); break;
                    case ExifInterface.ORIENTATION_FLIP_VERTICAL: transform.setScale(1, -1); break;
                    case ExifInterface.ORIENTATION_TRANSPOSE: transform.setRotate(90); transform.postScale(-1, 1); break;
                    case ExifInterface.ORIENTATION_ROTATE_90: transform.setRotate(90); break;
                    case ExifInterface.ORIENTATION_TRANSVERSE: transform.setRotate(270); transform.postScale(-1, 1); break;
                    case ExifInterface.ORIENTATION_ROTATE_270: transform.setRotate(270); break;
                    default: break;
                }
                if (!transform.isIdentity()) bitmap = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), transform, true);
            }
        }
        if (bitmap == null || bitmap.getWidth() < 32 || bitmap.getHeight() < 32) throw new IOException("Image too small");
        return bitmap;
    }

    static Bitmap prepare(Bitmap foreground, boolean outline) {
        int width = foreground.getWidth(), height = foreground.getHeight();
        int[] pixels = new int[width * height];
        foreground.getPixels(pixels, 0, width, 0, 0, width, height);
        int left = width, top = height, right = -1, bottom = -1, visible = 0, transparent = 0;
        for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
            int alpha = Color.alpha(pixels[y * width + x]);
            if (alpha < 16) transparent++;
            if (alpha > 32) {
                visible++; left = Math.min(left, x); top = Math.min(top, y);
                right = Math.max(right, x); bottom = Math.max(bottom, y);
            }
        }
        if (visible < 16 || right < left || transparent < pixels.length / 100) {
            throw new IllegalArgumentException("NO_SUBJECT");
        }
        Bitmap cropped = Bitmap.createBitmap(foreground, left, top, right - left + 1, bottom - top + 1);
        float scale = 448f / Math.max(cropped.getWidth(), cropped.getHeight());
        Bitmap scaled = Bitmap.createScaledBitmap(cropped, Math.max(1, Math.round(cropped.getWidth() * scale)),
                Math.max(1, Math.round(cropped.getHeight() * scale)), true);
        Bitmap output = Bitmap.createBitmap(OUTPUT_EDGE, OUTPUT_EDGE, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(output);
        float x = (OUTPUT_EDGE - scaled.getWidth()) / 2f, y = (OUTPUT_EDGE - scaled.getHeight()) / 2f;
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        if (outline) {
            Bitmap alpha = scaled.extractAlpha();
            paint.setColor(Color.WHITE);
            for (int angle = 0; angle < 360; angle += 15) {
                double radians = Math.toRadians(angle);
                canvas.drawBitmap(alpha, x + (float) Math.cos(radians) * 6, y + (float) Math.sin(radians) * 6, paint);
            }
        }
        canvas.drawBitmap(scaled, x, y, paint);
        return output;
    }
}
