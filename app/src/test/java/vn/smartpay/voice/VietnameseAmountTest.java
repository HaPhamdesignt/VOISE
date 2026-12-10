package vn.smartpay.voice;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class VietnameseAmountTest {
    @Test
    public void readsGroupedAmountsAsVietnameseWords() {
        assertEquals("hai trăm năm mươi nghìn", VietnameseAmount.words(250_000));
        assertEquals("một triệu không trăm lẻ một", VietnameseAmount.words(1_000_001));
        assertEquals("một tỷ không trăm lẻ năm triệu không trăm hai mươi mốt nghìn không trăm mười lăm",
                VietnameseAmount.words(1_005_021_015));
    }

    @Test
    public void readsZeroAndFullPositiveLongRange() {
        assertEquals("không", VietnameseAmount.words(0));
        assertEquals("chín tỷ tỷ hai trăm hai mươi ba triệu tỷ ba trăm bảy mươi hai nghìn tỷ "
                        + "không trăm ba mươi sáu tỷ tám trăm năm mươi bốn triệu "
                        + "bảy trăm bảy mươi lăm nghìn tám trăm lẻ bảy",
                VietnameseAmount.words(Long.MAX_VALUE));
    }
}
