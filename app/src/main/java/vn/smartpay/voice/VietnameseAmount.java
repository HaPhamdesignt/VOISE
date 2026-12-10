package vn.smartpay.voice;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class VietnameseAmount {
    private static final String[] DIGITS = {
            "không", "một", "hai", "ba", "bốn", "năm", "sáu", "bảy", "tám", "chín"
    };
    private static final String[] SCALES = {
            "", " nghìn", " triệu", " tỷ", " nghìn tỷ", " triệu tỷ", " tỷ tỷ"
    };

    private VietnameseAmount() {}

    static String words(long amount) {
        if (amount < 0) throw new IllegalArgumentException("Amount must be non-negative");
        if (amount == 0) return DIGITS[0];

        List<String> groups = new ArrayList<>();
        int scale = 0;
        while (amount > 0) {
            int group = (int) (amount % 1000);
            amount /= 1000;
            if (group != 0) groups.add(groupWords(group, amount > 0) + SCALES[scale]);
            scale++;
        }
        Collections.reverse(groups);
        return String.join(" ", groups);
    }

    private static String groupWords(int group, boolean hasHigherGroup) {
        int hundreds = group / 100;
        int tens = group / 10 % 10;
        int units = group % 10;
        List<String> words = new ArrayList<>();
        if (hundreds > 0 || hasHigherGroup) words.add(DIGITS[hundreds] + " trăm");

        if (tens > 1) {
            words.add(DIGITS[tens] + " mươi");
        } else if (tens == 1) {
            words.add("mười");
        } else if (units > 0 && !words.isEmpty()) {
            words.add("lẻ");
        }

        if (units == 1 && tens > 1) {
            words.add("mốt");
        } else if (units == 5 && tens > 0) {
            words.add("lăm");
        } else if (units > 0) {
            words.add(DIGITS[units]);
        }
        return String.join(" ", words);
    }
}
