package protect.card_locker.company;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import androidx.test.core.app.ApplicationProvider;

import com.google.zxing.BarcodeFormat;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.io.InputStream;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
public class StocardCompanyCatalogTest {

    @Test
    public void goldAppleHasOfficialLimeGreenLogoBackground() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        StocardCompany goldApple = StocardCompanyCatalog.findById(context, "1037");
        assertNotNull(goldApple);
        assertEquals("Золотое Яблоко", goldApple.name);
        assertNotNull(goldApple.logo);
        assertNotNull(goldApple.color);
        assertEquals(0xFFDCFF00, (int) goldApple.color);
        try (InputStream in = context.getAssets().open("company_logos/" + goldApple.logo)) {
            Bitmap bitmap = BitmapFactory.decodeStream(in);
            assertNotNull(bitmap);
            int corner = bitmap.getPixel(0, 0);
            assertTrue("Gold Apple logo corner must be lime green, got " + Integer.toHexString(corner),
                    android.graphics.Color.green(corner) > 235 && android.graphics.Color.red(corner) > 180 && android.graphics.Color.blue(corner) < 60);
        }
    }

    @Test
    public void catalogLoadsCompaniesLogosAndValidationRules() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        List<StocardCompany> all = StocardCompanyCatalog.get(context);

        assertTrue("Expected thousands of visible companies, got " + all.size(), all.size() >= 7000);
        assertTrue(StocardCompanyCatalog.getRegionCounts(context).get("RU") >= 1200);

        List<StocardCompany> filtered = StocardCompanyCatalog.filter(all, "пятерочка", "RU", "RU");
        StocardCompany pyaterochka = null;
        for (StocardCompany company : filtered) {
            if ("Пятёрочка".equals(company.name)) {
                pyaterochka = company;
                break;
            }
        }
        assertNotNull("Search by normalized 'пятерочка' should find 'Пятёрочка'", pyaterochka);
        assertEquals("EAN_13", pyaterochka.barcodeFormat);
        assertEquals("NUMERIC", pyaterochka.keyboardType);
        assertNotNull(pyaterochka.logo);
        assertNotNull(pyaterochka.color);
        assertNotNull(pyaterochka.minLength);
        assertNotNull(pyaterochka.maxLength);
        assertTrue(pyaterochka.maxLength >= pyaterochka.minLength);

        assertSameCompany(pyaterochka, StocardCompanyCatalog.findById(context, pyaterochka.id));

        try (InputStream in = context.getAssets().open("company_logos/" + pyaterochka.logo)) {
            Bitmap bitmap = BitmapFactory.decodeStream(in);
            assertNotNull(bitmap);
            assertTrue(bitmap.getWidth() > 0);
        }

        List<StocardCompany> bySynonym = StocardCompanyCatalog.filter(all, "Леруа", "RU", "RU");
        assertTrue(bySynonym.stream().anyMatch(c -> "Лемана ПРО".equals(c.name)));

        List<StocardCompany> ruOnly = StocardCompanyCatalog.filter(all, "", "RU", null);
        assertFalse(ruOnly.isEmpty());
        for (StocardCompany company : ruOnly) {
            assertTrue(company.regions.contains("RU"));
        }

        assertNull(StocardCompanyCatalog.findById(context, "definitely-missing-provider-id"));
    }

    @Test
    public void barcodeFormatsAreMappedToSupportedCatimaFormats() {
        assertEquals(BarcodeFormat.EAN_13, StocardBarcodeMapper.fromStocardName("EAN_13").format());
        assertEquals(BarcodeFormat.CODE_128, StocardBarcodeMapper.fromStocardName("GS1_128").format());
        assertEquals(BarcodeFormat.QR_CODE, StocardBarcodeMapper.fromStocardName("QR_CODE").format());
        assertEquals(BarcodeFormat.ITF, StocardBarcodeMapper.fromStocardName("ITF").format());
        assertEquals(BarcodeFormat.CODE_128, StocardBarcodeMapper.fromStocardName("RSS_DATABAR_EXPANDED").format());
        assertEquals(BarcodeFormat.CODE_128, StocardBarcodeMapper.fromStocardName("unknown-format").format());
        assertEquals(BarcodeFormat.CODE_128, StocardBarcodeMapper.fromStocardName(null).format());
    }

    private static void assertSameCompany(StocardCompany expected, StocardCompany actual) {
        assertNotNull(actual);
        assertEquals(expected.id, actual.id);
        assertEquals(expected.name, actual.name);
    }
}
