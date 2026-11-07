package vn.edu.course.helloworld;

import java.util.regex.Pattern;

final class AccountValidator {

    private static final Pattern EMAIL = Pattern.compile(
            "^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$"
    );

    private AccountValidator() {
    }

    static boolean isValid(String account) {
        if (account == null) {
            return false;
        }
        String value = account.trim();
        if (EMAIL.matcher(value).matches()) {
            return true;
        }
        String digits = value.replaceAll("[^0-9]", "");
        return digits.length() >= 9 && digits.length() <= 12;
    }
}
