package vn.edu.course.helloworld;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.Nullable;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;

public class QrCodeView extends View {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private BitMatrix matrix;

    public QrCodeView(Context context) {
        super(context);
        createMatrix();
    }

    public QrCodeView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        createMatrix();
    }

    public QrCodeView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        createMatrix();
    }

    private void createMatrix() {
        setContent("https://zolo.app");
    }

    public void setContent(String content) {
        try {
            matrix = new QRCodeWriter().encode(
                    content,
                    BarcodeFormat.QR_CODE,
                    41,
                    41
            );
        } catch (WriterException ignored) {
            matrix = null;
        }
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawColor(Color.WHITE);
        if (matrix == null) {
            return;
        }
        float cell = Math.min((float) getWidth() / matrix.getWidth(),
                (float) getHeight() / matrix.getHeight());
        float left = (getWidth() - cell * matrix.getWidth()) / 2f;
        float top = (getHeight() - cell * matrix.getHeight()) / 2f;
        paint.setColor(Color.rgb(37, 37, 55));
        for (int y = 0; y < matrix.getHeight(); y++) {
            for (int x = 0; x < matrix.getWidth(); x++) {
                if (matrix.get(x, y)) {
                    canvas.drawRect(left + x * cell, top + y * cell,
                            left + (x + 1) * cell, top + (y + 1) * cell, paint);
                }
            }
        }
    }
}
