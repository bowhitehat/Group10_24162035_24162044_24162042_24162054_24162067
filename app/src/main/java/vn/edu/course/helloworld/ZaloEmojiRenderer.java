package vn.edu.course.helloworld;

import android.graphics.drawable.BitmapDrawable;
import android.text.Editable;
import android.text.Selection;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.style.ImageSpan;
import android.widget.EditText;
import android.widget.TextView;

import java.io.IOException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Images are local; TEXT messages retain stable, backwards-readable tokens. */
final class ZaloEmojiRenderer {
    private static final Pattern TOKEN = Pattern.compile("\\[zalo:([0-9]{2}_[0-9]{2})\\]");

    private ZaloEmojiRenderer() { }

    static CharSequence render(TextView view, CharSequence text) {
        if (text == null) return "";
        Matcher matcher = TOKEN.matcher(text);
        if (!matcher.find()) return text;
        SpannableString result = new SpannableString(text);
        try {
            ZaloEmojiCatalog catalog = ZaloEmojiCatalog.get(view.getContext());
            do {
                ZaloEmojiCatalog.Entry entry = catalog.find(matcher.group(1));
                if (entry == null) continue; // Unknown IDs remain readable text.
                BitmapDrawable image = new BitmapDrawable(view.getResources(), catalog.bitmap(entry));
                int size = Math.round(view.getTextSize() * 1.35f);
                image.setBounds(0, 0, size, size);
                result.setSpan(new ImageSpan(image, ImageSpan.ALIGN_BOTTOM), matcher.start(), matcher.end(),
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            } while (matcher.find());
        } catch (IOException unavailable) {
            // Preserve the payload if a local asset is missing; never lose the message.
        }
        return result;
    }

    static void insert(EditText input, ZaloEmojiCatalog.Entry entry) {
        Editable text = input.getText();
        int start = input.getSelectionStart(), end = input.getSelectionEnd();
        if (start < 0 || end < 0) start = end = text.length();
        int left = Math.min(start, end), right = Math.max(start, end);
        CharSequence token = render(input, entry.token());
        text.replace(left, right, token);
        Selection.setSelection(text, left + token.length());
    }
}
