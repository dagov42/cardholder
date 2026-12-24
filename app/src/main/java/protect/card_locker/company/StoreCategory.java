package protect.card_locker.company;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Color;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import protect.card_locker.DBHelper;
import protect.card_locker.Group;
import protect.card_locker.LoyaltyCard;

public final class StoreCategory {
    public static final String OTHER = "Другое";

    public static final List<String> LABELS = Collections.unmodifiableList(Arrays.asList(
            "Супермаркеты",
            "Аптеки и здоровье",
            "Одежда и обувь",
            "Дом и ремонт",
            "Электроника и связь",
            "Кафе и рестораны",
            "АЗС и авто",
            "Транспорт и путешествия",
            "Красота и косметика",
            "Спорт и фитнес",
            "Развлечения и хобби",
            "Детские товары",
            "Зоомагазины",
            OTHER
    ));

    private static final int[] COLORS = {
            0xFF2E7D32, // Супермаркеты
            0xFFC62828, // Аптеки и здоровье
            0xFF5E35B1, // Одежда и обувь
            0xFF6D4C41, // Дом и ремонт
            0xFF1565C0, // Электроника и связь
            0xFFEF6C00, // Кафе и рестораны
            0xFF37474F, // АЗС и авто
            0xFF0277BD, // Транспорт и путешествия
            0xFFAD1457, // Красота и косметика
            0xFF00897B, // Спорт и фитнес
            0xFFF9A825, // Развлечения и хобби
            0xFFEC407A, // Детские товары
            0xFF7B1FA2, // Зоомагазины
            0xFF757575  // Другое
    };

    private static final String PREFS_NAME = "store_categories_prefs";
    private static final String PREF_MIGRATED = "store_categories_migrated_v1";

    private static final List<KeywordRule> KEYWORD_RULES = Arrays.asList(
            new KeywordRule("Аптеки и здоровье", "аптек|фармац|фарм|оптик|стоматол|зубн|клиник|медцентр|лаборатор|здоровье|аптека|pharm|apteka|chemist"),
            new KeywordRule("Зоомагазины", "зоо|питомц|petshop|pet shop"),
            new KeywordRule("Детские товары", "детск|игрушк|малыш|акушер|детский мир|kids|baby"),
            new KeywordRule("Кафе и рестораны", "пицц|бургер|ресторан|кафе|кофейн|кофе|пекарн|кондитер|суши|кулинари|столов|фастфуд|шашлык|шаурм|coffee|cafe|pizza|sushi|restaurant"),
            new KeywordRule("АЗС и авто", "азс|заправк|топлив|лукойл|lukoil|газпромнефть|запчаст|автотовар|автосервис|шины|шинсервис|шиномонтаж|автомойк|автоаксессуар"),
            new KeywordRule("Электроника и связь", "электроник|техник|смартфон|компьютер|телефон|связь|мегафон|билайн|мтс|теле2|эльдорадо|м\\.видео|ситилинк|phone|electronics"),
            new KeywordRule("Красота и косметика", "косметик|парфюм|красот|маникюр|парикмахер|салон красоты|барбер|makeup|beauty|cosmetic"),
            new KeywordRule("Транспорт и путешествия", "авиа|аэропорт|поезд|ржд|такси|туры|турагент|путешеств|отель|гостиниц|travel|airlines|hotel"),
            new KeywordRule("Спорт и фитнес", "(?<![а-яёa-z])спорт|фитнес|тренажер|бассейн|хоккей|футбол|велосипед|велом|охот|рыбал|sport|fitness"),
            new KeywordRule("Дом и ремонт", "мебел|интерьер|ремонт|строй|хозтовар|посуд|текстиль|сантехник|инструмент|садов|дачн|цветы|цветоч|букет|leroy|хофф|hoff|икея|ikea|максидом|лемана"),
            new KeywordRule("Одежда и обувь", "одежд|обув|туфел|сумк|ювелир|золот|часов|белье|бельё|джинс|бутик|fashion|shoes|jeans"),
            new KeywordRule("Супермаркеты", "супермаркет|гипермаркет|продукт|гастроном|универсам|supermarket|grocery"),
            new KeywordRule("Развлечения и хобби", "кино|театр|музей|книг|канцеляр|хобби|настольн|cinema|book|hobby")
    );

    private StoreCategory() {
    }

    private static final class KeywordRule {
        final String label;
        final Pattern pattern;

        KeywordRule(String label, String regex) {
            this.label = label;
            this.pattern = Pattern.compile(regex, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        }
    }

    public static boolean isCategory(@Nullable String label) {
        return label != null && LABELS.contains(label);
    }

    public static int indexOf(String label) {
        int i = LABELS.indexOf(label);
        return i >= 0 ? i : LABELS.size() - 1;
    }

    public static int colorFor(@Nullable String label) {
        int idx = indexOf(label == null ? OTHER : label);
        return COLORS[idx % COLORS.length];
    }

    @Nullable
    public static String inferForStoreName(Context context, @Nullable String storeName) {
        if (storeName == null) {
            return null;
        }
        String trimmed = storeName.trim();
        if (trimmed.isEmpty()) {
            return null;
        }

        String exact = StocardCompanyCatalog.categoryByExactStoreName(context, trimmed);
        if (exact != null) {
            return exact;
        }

        String lower = trimmed.toLowerCase(Locale.ROOT).replace('ё', 'е');
        for (KeywordRule rule : KEYWORD_RULES) {
            if (rule.pattern.matcher(lower).find()) {
                return rule.label;
            }
        }

        String partial = StocardCompanyCatalog.categoryByPartialStoreName(context, trimmed);
        if (partial != null) {
            return partial;
        }
        return OTHER;
    }

    public static Group ensureGroup(SQLiteDatabase db, String label) {
        if (!isCategory(label)) {
            label = OTHER;
        }
        Group existing = DBHelper.getGroup(db, label);
        int orderIndex = indexOf(label);
        if (existing == null) {
            DBHelper.insertGroup(db, label);
            ContentValues cv = new ContentValues();
            cv.put(DBHelper.LoyaltyCardDbGroups.ORDER, orderIndex);
            db.update(DBHelper.LoyaltyCardDbGroups.TABLE, cv,
                    DBHelper.LoyaltyCardDbGroups.ID + " = ?", new String[]{label});
        } else if (existing.order != orderIndex) {
            ContentValues cv = new ContentValues();
            cv.put(DBHelper.LoyaltyCardDbGroups.ORDER, orderIndex);
            db.update(DBHelper.LoyaltyCardDbGroups.TABLE, cv,
                    DBHelper.LoyaltyCardDbGroups.ID + " = ?", new String[]{label});
        }
        return new Group(label, orderIndex);
    }

    @Nullable
    public static String categoryForCard(SQLiteDatabase db, int cardId) {
        List<Group> groups = DBHelper.getLoyaltyCardGroups(db, cardId);
        for (Group g : groups) {
            if (isCategory(g._id)) {
                return g._id;
            }
        }
        return null;
    }

    public static void applyCategoryToCard(SQLiteDatabase db, int cardId, String label) {
        if (!isCategory(label)) {
            label = OTHER;
        }
        Group catGroup = ensureGroup(db, label);
        List<Group> current = DBHelper.getLoyaltyCardGroups(db, cardId);
        List<Group> merged = new ArrayList<>();
        for (Group g : current) {
            if (!isCategory(g._id)) {
                merged.add(g);
            }
        }
        merged.add(catGroup);
        DBHelper.setLoyaltyCardGroups(db, cardId, merged);
    }

    public static void migrateExistingCards(Context context, SQLiteDatabase db) {
        migrateExistingCards(context, db, false);
    }

    public static void migrateExistingCards(Context context, SQLiteDatabase db, boolean force) {
        SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        if (!force && prefs.getBoolean(PREF_MIGRATED, false)) {
            return;
        }

        List<LoyaltyCard> toCategorize = new ArrayList<>();
        try (Cursor cursor = DBHelper.getLoyaltyCardCursor(db, DBHelper.LoyaltyCardArchiveFilter.All)) {
            while (cursor.moveToNext()) {
                try {
                    LoyaltyCard card = LoyaltyCard.fromCursor(context, cursor);
                    toCategorize.add(card);
                } catch (Exception ignored) {
                }
            }
        }

        db.beginTransaction();
        try {
            for (LoyaltyCard card : toCategorize) {
                if (categoryForCard(db, card.id) == null) {
                    String label = inferForStoreName(context, card.store);
                    applyCategoryToCard(db, card.id, label != null ? label : OTHER);
                }
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        prefs.edit().putBoolean(PREF_MIGRATED, true).apply();
    }
}
