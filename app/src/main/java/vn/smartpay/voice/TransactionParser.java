package vn.smartpay.voice;

import java.text.Normalizer;
import java.util.Locale;
import java.util.OptionalLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class TransactionParser {
    private static final long NO_AMOUNT = 0;
    private static final long CONFLICT = -1;
    private static final Pattern MARKS = Pattern.compile("[\\p{M}\\p{Cf}]");
    private static final Pattern SPACES = Pattern.compile("[\\p{Z}\\s]+");
    private static final Pattern VERIFICATION = words(
            "(?:(?:smart|soft) *)?o[- ]?t[- ]?p[0-9]*|one[- ]time (?:password|code|passcode)|"
                    + "(?:verification|security|authentication) code|passcode|"
                    + "ma[- ](?:xac[- ](?:thuc|minh|nhan)|bao[- ]mat|dang[- ]nhap|"
                    + "kich[- ]hoat|(?:dung )?mot lan)|"
                    + "xac thuc giao dich");
    private static final Pattern DETAILS = words("(?:noi dung|dien giai|purpose|description)(?= *[:=])");
    private static final Pattern NON_TRANSACTION = words(
            "that bai|khong thanh cong|chua thanh cong|dang xu ly|cho xac nhan|"
                    + "(?:chua|se|sap|khong) (?:nhan|ghi co)|tu choi|"
                    + "yeu cau (?:nhan|chuyen) tien|khuyen mai|uu dai|voucher|ma giam gia|"
                    + "hoan tien|cashback|diem thuong|han muc|tong (?:so )?tien nhan|"
                    + "bao cao giao dich|tong hop giao dich");
    private static final Pattern CUE = words(
            "(bien dong so du|thay doi so du|so du thay doi|tang so du|"
                    + "balance change|balance variation)|"
                    + "(so du|sd|balance|so tien con lai|so tien kha dung)|"
                    + "(ghi no|tien ra|tru tien|rut tien|chi tieu|thanh toan|"
                    + "chuyen (?:tien|khoan) thanh cong|da (?:chuyen|gui)|"
                    + "money sent|debit(?:ed)?|spent|paid)|"
                    + "(nguoi nhan)|"
                    + "(nhan tien|tien nhan|(?:vua|da) nhan|nhan duoc|ghi co|tien vao|"
                    + "cong tien|tien duoc cong|giao dich co|phat sinh co|so tien co|"
                    + "received|credit(?:ed)?)");
    private static final Pattern CLAUSE_BREAK = Pattern.compile("[;!?|]|\\.(?![0-9])");
    private static final Pattern BALANCE_SUFFIX = Pattern.compile(
            " *(?:(?:la|trong) (?:so du|balance)|con lai)(?![\\p{L}\\p{N}])");
    private static final String DONG = "(?:vnd|dong(?! ho\\b)|d|₫)";
    private static final Pattern MONEY = Pattern.compile(
            "(?:(?<![+\\-])([+\\-]) *|(?<![\\p{L}\\p{N}.,+\\-]))"
                    + "([0-9]{1,3}([., ])[0-9]{3}(?:\\3[0-9]{3})*|[0-9]+) *"
                    + "(?:\\( *" + DONG + " *\\)|" + DONG + "(?![\\p{L}\\p{N}]))");
    private static final Pattern PARTIAL_NUMBER = Pattern.compile("[0-9][., ]+$");
    private static final Pattern GROUPING = Pattern.compile("[., ]");

    private TransactionParser() {
    }

    static boolean containsVerificationCode(String text) {
        return VERIFICATION.matcher(normalize(text)).find();
    }

    static OptionalLong incomingAmount(String title, String body) {
        String header = normalize(title);
        String message = normalize(body);
        if (VERIFICATION.matcher(header + " " + message).find()) {
            return OptionalLong.empty();
        }

        header = beforeDetails(header);
        message = beforeDetails(message);
        if (NON_TRANSACTION.matcher(header).find() || NON_TRANSACTION.matcher(message).find()) {
            return OptionalLong.empty();
        }

        Cue headerCue = lastCue(header, 0, header.length());
        if (headerCue == Cue.OUTGOING || headerCue == Cue.BENEFICIARY) {
            return OptionalLong.empty();
        }
        long headerAmount = scanAmount(header, Cue.NONE);
        long bodyAmount = scanAmount(message, headerCue);
        if (headerAmount == CONFLICT || bodyAmount == CONFLICT
                || (headerAmount > 0 && bodyAmount > 0 && headerAmount != bodyAmount)) {
            return OptionalLong.empty();
        }

        long amount = Math.max(headerAmount, bodyAmount);
        return amount > 0 ? OptionalLong.of(amount) : OptionalLong.empty();
    }

    private static long scanAmount(String field, Cue inheritedCue) {
        long incoming = NO_AMOUNT;
        int previousEnd = 0;
        Matcher money = MONEY.matcher(field);
        while (money.find()) {
            Cue cue = lastCue(field, previousEnd, money.start());
            if (cue == Cue.NONE && previousEnd == 0) {
                cue = inheritedCue;
            }
            previousEnd = money.end();

            if (cue == Cue.BALANCE
                    || BALANCE_SUFFIX.matcher(field).region(previousEnd, field.length()).lookingAt()) {
                continue;
            }
            String sign = money.group(1);
            if (cue == Cue.OUTGOING || cue == Cue.BENEFICIARY || "-".equals(sign)) {
                return CONFLICT;
            }
            if (cue != Cue.INCOMING && !"+".equals(sign)) {
                continue;
            }
            if (incoming > 0 || (sign == null
                    && PARTIAL_NUMBER.matcher(field).region(0, money.start()).find())) {
                return CONFLICT;
            }
            String digits = GROUPING.matcher(money.group(2)).replaceAll("");
            try {
                incoming = Long.parseLong(digits);
            } catch (NumberFormatException ignored) {
                return CONFLICT;
            }
            if (incoming == NO_AMOUNT) {
                return CONFLICT;
            }
        }
        return lastCue(field, previousEnd, field.length()) == Cue.OUTGOING ? CONFLICT : incoming;
    }

    private static Cue lastCue(String text, int start, int end) {
        Matcher cueMatcher = CUE.matcher(text).region(start, end).useTransparentBounds(true);
        Cue cue = Cue.NONE;
        int lastMatchEnd = start;
        while (cueMatcher.find()) {
            // "Số dư sau khi nhận tiền" still labels a balance. A later clause can change that.
            if ((cue == Cue.BALANCE || cue == Cue.OUTGOING || cue == Cue.BENEFICIARY)
                    && !CLAUSE_BREAK.matcher(text).region(lastMatchEnd, cueMatcher.start()).find()) {
                lastMatchEnd = cueMatcher.end();
                continue;
            }
            lastMatchEnd = cueMatcher.end();
            if (cueMatcher.group(1) != null) {
                cue = Cue.DELTA;
            } else if (cueMatcher.group(2) != null) {
                cue = Cue.BALANCE;
            } else if (cueMatcher.group(3) != null) {
                cue = Cue.OUTGOING;
            } else if (cueMatcher.group(4) != null) {
                cue = Cue.BENEFICIARY;
            } else {
                cue = Cue.INCOMING;
            }
        }
        return cue;
    }

    private static String beforeDetails(String field) {
        Matcher detailLabel = DETAILS.matcher(field);
        return detailLabel.find() ? field.substring(0, detailLabel.start()) : field;
    }

    private static String normalize(String value) {
        if (value == null) {
            return "";
        }
        String lowercase = Normalizer.normalize(value, Normalizer.Form.NFKD)
                .toLowerCase(Locale.ROOT).replace('đ', 'd').replace('−', '-');
        String plain = MARKS.matcher(lowercase).replaceAll("");
        return SPACES.matcher(plain).replaceAll(" ").trim();
    }

    private static Pattern words(String alternatives) {
        return Pattern.compile("(?<![\\p{L}\\p{N}])(?:" + alternatives + ")(?![\\p{L}\\p{N}])");
    }

    private enum Cue {
        NONE, DELTA, BALANCE, OUTGOING, BENEFICIARY, INCOMING
    }
}
