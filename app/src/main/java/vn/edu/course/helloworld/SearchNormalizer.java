package vn.edu.course.helloworld;

import java.text.Normalizer;
import java.util.Locale;

final class SearchNormalizer {
    private SearchNormalizer() { }

    static String normalize(String value) {
        if (value == null) return "";
        return Normalizer.normalize(value, Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .replace('đ', 'd')
                .replace('Đ', 'D')
                .toLowerCase(Locale.ROOT)
                .trim();
    }
}
