package com.modulyard.platform.connections;

import com.google.i18n.phonenumbers.NumberParseException;
import com.google.i18n.phonenumbers.PhoneNumberUtil;
import com.google.i18n.phonenumbers.PhoneNumberUtil.PhoneNumberFormat;

/** People write numbers in many ways. Services want them in one way. */
public final class PhoneNumbers {

    private PhoneNumbers() {}

    /** @param country two letters, for numbers written without the code of a country @return such as +8801712345678, or null when this is no number that can be called */
    public static String international(String written, String country) {
        if (written == null || written.isBlank()) return null;
        var all = PhoneNumberUtil.getInstance();
        try {
            var number = all.parse(written.strip(), country);
            return all.isValidNumber(number) ? all.format(number, PhoneNumberFormat.E164) : null;
        } catch (NumberParseException e) {
            return null;
        }
    }
}
