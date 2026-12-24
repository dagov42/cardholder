package protect.card_locker.company;

import com.google.zxing.BarcodeFormat;

import protect.card_locker.CatimaBarcode;

public final class StocardBarcodeMapper {
    private StocardBarcodeMapper() {
    }

    public static CatimaBarcode fromStocardName(String stocardFormat) {
        if (stocardFormat == null || stocardFormat.isEmpty()) {
            return CatimaBarcode.fromBarcode(BarcodeFormat.CODE_128);
        }
        String mapped = "GS1_128".equals(stocardFormat) ? "CODE_128" : stocardFormat;
        for (BarcodeFormat format : CatimaBarcode.barcodeFormats) {
            if (format.name().equals(mapped)) {
                return CatimaBarcode.fromBarcode(format);
            }
        }
        return CatimaBarcode.fromBarcode(BarcodeFormat.CODE_128);
    }
}
