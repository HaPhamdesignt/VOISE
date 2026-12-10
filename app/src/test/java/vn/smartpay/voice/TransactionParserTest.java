package vn.smartpay.voice;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.OptionalLong;
import org.junit.Test;

public class TransactionParserTest {
    // These examples are synthetic. They exercise formats, independent of the installed app.
    @Test
    public void findsAmountsInExamplesForTheFiveSources() {
        assertIncoming(35_000, "ZaloPay", "Bạn đã nhận 35.000đ từ Ví A.");
        assertIncoming(120_000, "MoMo", "Bạn vừa nhận được 120.000 ₫ từ Ví B.");
        assertIncoming(800_000, "TPBank", "TK ***123 +800,000 VND; SD 2,000,000 VND");
        assertIncoming(250_000, "Vietcombank", "TK ***234 thay đổi +250,000VND. Số dư 4,050,000VND");
        assertIncoming(75_000, "VietinBank", "TK ***345 ghi có: 75.000 VNĐ; SD: 1.000.000 VNĐ");
    }

    @Test
    public void recognizesTitleAndCurrencyVariants() {
        assertIncoming(1_234_567, "Nhận tiền thành công", "1\u202f234\u00a0567 đồng từ Ví A");
        assertIncoming(250_000, "Ghi có 250.000 ₫", "Ghi có 250.000 ₫");
        assertIncoming(250_000, "Biến động số dư", "+250.000 (VND)");
        assertIncoming(250_000, null, "TIEN VAO 250.000 VND");
        assertIncoming(100, "Số dư: 1.000đ", "Bạn vừa nhận được 100đ");
    }

    @Test
    public void ignoresOutflowsAndBalanceOnlyNotifications() {
        assertRejected("Biến động số dư", "TK ***123 -800,000 VND; SD 2,000,000 VND");
        assertRejected("Biến động số dư", "TK ***123 −800,000 VND; SD 2,000,000 VND");
        assertRejected("Thông báo số dư", "Số dư tài khoản: +4.120.000đ");
        assertRejected("Số dư hiện tại", "+4.120.000đ");
        assertRejected("Nhận tiền", "Số dư: 99.000đ");
        assertRejected("Nhận tiền", "Bạn đã nhận tiền. Số dư: 99.000 đồng");
        assertRejected("Số dư sau khi nhận tiền", "250.000đ");
        assertRejected("Nhận tiền", "Số dư sau khi nhận tiền: 250.000đ");
        assertRejected("Nhận tiền", "250.000đ là số dư hiện tại");
        assertRejected("Chuyển khoản", "Người nhận được 150.000đ");
        assertRejected("Thanh toán thành công", "+88.000đ");
        assertRejected("Ghi có 100.000đ", "Trừ tiền: 150.000đ");
        assertIncoming(100_000, "Biến động số dư", "SD: 120.000đ; TK ghi có 100.000đ");
        assertIncoming(100_000, "Ghi có", "100.000đ; số dư +200.000đ");
        assertIncoming(100_000, "Thông báo", "Số dư đã đổi. Bạn vừa nhận 100.000đ");
        assertIncoming(100_000, "Ghi có", "100.000đ. Người nhận: Ví A");
    }

    @Test
    public void rejectsVerificationMessagesEvenWhenTheyIncludeMoney() {
        assertRejected("MÃ XÁC THỰC", "+100.000đ");
        assertRejected("Ma xac", "thuc 123456 cho giao dịch ghi có 100.000 VND");
        assertRejected("Nhận tiền", "+150.000đ. Nội dung: SmartOTP123456");
        assertRejected("Ghi có", "100.000đ. O\u200bTP: 123456");
        assertRejected("one-time code", "+88.000đ");
        assertRejected("Mã xác nhận", "+88.000đ");
        assertTrue(TransactionParser.containsVerificationCode("Mã-đăng-nhập"));
        assertTrue(TransactionParser.containsVerificationCode("O-T-P"));
        assertFalse(TransactionParser.containsVerificationCode("Mã giao dịch: DEMO"));
        assertFalse(TransactionParser.containsVerificationCode(null));
    }

    @Test
    public void ignoresUnsuccessfulAndAmbiguousMessages() {
        assertRejected("Ghi có", "100.000đ. Giao dịch đang xử lý");
        assertRejected("Thông báo", "Bạn chưa nhận được 100.000đ");
        assertRejected("Thông báo", "Bạn sẽ nhận được 100.000đ");
        assertRejected("Thông báo", "Ưu đãi +100.000đ");
        assertRejected("Tiền vào", "Tổng số tiền nhận +100.000đ");
        assertRejected("Nhận tiền", "250.000đ. Tiền vào: 30.000đ");
        assertRejected("Nhận tiền 250.000đ", "+300.000đ");
        assertIncoming(100_000, "Ghi có", "100.000đ, nội dung: thanh toán tiền hàng");
    }

    @Test
    public void doesNotReadPartialNumbers() {
        assertRejected("Nhận tiền", "1,234.56 VND");
        assertRejected("Nhận tiền", "1.234,56 VND");
        assertRejected("Nhận tiền", "1,234.567 VND");
        assertRejected("Nhận tiền", "1 234,56 VND");
        assertRejected("Nhận tiền", "100.000 USD");
        assertRejected("Nhận tiền", "100.000 đồng hồ");
        assertRejected("Nhận tiền", "+9223372036854775808 VND");
        assertRejected("Nhận tiền", "+0đ");
        assertRejected(null, null);
    }

    private static void assertIncoming(long amount, String title, String body) {
        assertEquals(body, OptionalLong.of(amount), TransactionParser.incomingAmount(title, body));
    }

    private static void assertRejected(String title, String body) {
        assertFalse(body, TransactionParser.incomingAmount(title, body).isPresent());
    }
}
