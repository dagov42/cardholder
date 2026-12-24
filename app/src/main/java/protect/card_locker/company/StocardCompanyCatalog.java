package protect.card_locker.company;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class StocardCompanyCatalog {
    public static final String ASSET_NAME = "stocard_companies.json";
    public static final String REGION_ALL = "ALL";
    private static final Comparator<StocardCompany> NAME_COMPARATOR = (a, b) -> {
        int c = a.name.compareToIgnoreCase(b.name);
        return c != 0 ? c : a.id.compareTo(b.id);
    };

    private static volatile List<StocardCompany> cachedCompanies;
    private static volatile Map<String, StocardCompany> cachedById;
    private static volatile Map<String, Integer> cachedRegionCounts;
    private static volatile Map<String, String> cachedCategoryByNormName;
    private static volatile Map<String, String> cachedCategoryById;

    private StocardCompanyCatalog() {
    }

    public static synchronized List<StocardCompany> get(Context context) {
        if (cachedCompanies == null) {
            Map<String, String> categoryByNormName = new HashMap<>();
            List<StocardCompany> loaded = load(context.getApplicationContext());
            for (StocardCompany c : loaded) {
                String key = normalizeSearch(c.name);
                if (!categoryByNormName.containsKey(key)) {
                    categoryByNormName.put(key, c.category);
                }
            }
            Map<String, StocardCompany> byId = new HashMap<>();
            Map<String, Integer> regionCounts = new HashMap<>();
            for (StocardCompany company : loaded) {
                byId.put(company.id, company);
                for (String region : company.regions) {
                    regionCounts.put(region, regionCounts.getOrDefault(region, 0) + 1);
                }
            }
            cachedById = byId;
            cachedRegionCounts = regionCounts;
            cachedCategoryByNormName = categoryByNormName;
            cachedCategoryById = new HashMap<>();
            for (StocardCompany c : loaded) {
                cachedCategoryById.put(c.id, c.category);
            }
            cachedCompanies = loaded;
        }
        return cachedCompanies;
    }

    public static String categoryForCompanyId(Context context, String id) {
        get(context);
        if (id == null || cachedCategoryById == null) {
            return null;
        }
        return cachedCategoryById.get(id);
    }

    public static String categoryByExactStoreName(Context context, String storeName) {
        get(context);
        if (cachedCategoryByNormName == null || storeName == null) {
            return null;
        }
        return cachedCategoryByNormName.get(normalizeSearch(storeName));
    }

    public static String categoryByPartialStoreName(Context context, String storeName) {
        get(context);
        if (cachedCategoryByNormName == null || storeName == null) {
            return null;
        }
        String key = normalizeSearch(storeName);
        if (key.isEmpty()) {
            return null;
        }
        String bestName = null;
        String bestCat = null;
        for (Map.Entry<String, String> entry : cachedCategoryByNormName.entrySet()) {
            String candidate = entry.getKey();
            if (candidate.length() >= 5 && key.contains(candidate)) {
                if (bestName == null || candidate.length() > bestName.length()) {
                    bestName = candidate;
                    bestCat = entry.getValue();
                }
            }
        }
        return bestCat;
    }

    public static StocardCompany findById(Context context, String id) {
        get(context);
        return id == null ? null : cachedById.get(id);
    }

    public static Map<String, Integer> getRegionCounts(Context context) {
        get(context);
        return Collections.unmodifiableMap(cachedRegionCounts);
    }

    public static String preferredRegion(Context context) {
        Locale locale;
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
            locale = context.getResources().getConfiguration().getLocales().get(0);
        } else {
            locale = context.getResources().getConfiguration().locale;
        }
        if (locale == null) {
            locale = Locale.getDefault();
        }
        String country = locale.getCountry();
        if ((country == null || country.isEmpty()) && "ru".equals(locale.getLanguage())) {
            country = "RU";
        }
        if (country == null || country.isEmpty()) {
            return "RU";
        }
        country = country.toUpperCase(Locale.ROOT);
        get(context);
        Integer count = cachedRegionCounts.get(country);
        return count != null && count >= 20 ? country : REGION_ALL;
    }

    public static String selectedRegion(Context context) {
        String stored = new protect.card_locker.preferences.Settings(context).getStoreRegion();
        if (stored != null && stored.length() == 2) {
            return stored;
        }
        String preferred = preferredRegion(context);
        if (preferred != null && preferred.length() == 2) {
            return preferred;
        }
        return "RU";
    }

    public static List<String> regionOptions(Context context) {
        Map<String, Integer> counts = getRegionCounts(context);
        List<Map.Entry<String, Integer>> sorted = new ArrayList<>(counts.entrySet());
        sorted.sort((a, b) -> {
            int c = Integer.compare(b.getValue(), a.getValue());
            return c != 0 ? c : a.getKey().compareTo(b.getKey());
        });
        List<String> options = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : sorted) {
            if (entry.getValue() >= 5) {
                options.add(entry.getKey());
            }
        }
        return options;
    }

    public static List<StocardCompany> filter(
            List<StocardCompany> source,
            String query,
            String region,
            String priorityRegion
    ) {
        String normalizedQuery = normalizeSearch(query);
        List<StocardCompany> result = new ArrayList<>();
        for (StocardCompany company : source) {
            if (company.inRegion(region) && company.matches(normalizedQuery)) {
                result.add(company);
            }
        }
        result.sort((a, b) -> {
            if (priorityRegion != null && !priorityRegion.isEmpty() && !REGION_ALL.equals(priorityRegion)) {
                boolean aPriority = a.regions.contains(priorityRegion);
                boolean bPriority = b.regions.contains(priorityRegion);
                if (aPriority != bPriority) {
                    return aPriority ? -1 : 1;
                }
            }
            int rankDiff = Integer.compare(a.matchRank(normalizedQuery), b.matchRank(normalizedQuery));
            if (rankDiff != 0) {
                return rankDiff;
            }
            return NAME_COMPARATOR.compare(a, b);
        });
        return result;
    }

    public static String normalizeSearch(String value) {
        if (value == null) {
            return "";
        }
        String lower = value.toLowerCase(Locale.ROOT).replace('ё', 'е');
        StringBuilder sb = new StringBuilder(lower.length());
        boolean lastSpace = true;
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (c == '\'' || c == '\u2019' || c == '`' || c == '\u00B4') {
                continue;
            }
            boolean separator = Character.isWhitespace(c)
                    || c == '-' || c == '\u2013' || c == '\u2014' || c == '\u2212'
                    || c == '"' || c == '\u00AB' || c == '\u00BB' || c == '\u201C' || c == '\u201D'
                    || c == '(' || c == ')' || c == '[' || c == ']' || c == '/' || c == '\\';
            if (separator) {
                if (!lastSpace) {
                    sb.append(' ');
                    lastSpace = true;
                }
            } else {
                sb.append(c);
                lastSpace = false;
            }
        }
        int len = sb.length();
        if (len > 0 && sb.charAt(len - 1) == ' ') {
            sb.setLength(len - 1);
        }
        return sb.toString();
    }

    private static List<StocardCompany> load(Context context) {
        List<StocardCompany> companies = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                context.getAssets().open(ASSET_NAME), StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder(2 * 1024 * 1024);
            char[] buffer = new char[8192];
            int read;
            while ((read = reader.read(buffer)) != -1) {
                sb.append(buffer, 0, read);
            }
            Map<String, String> categoriesMap = new HashMap<>();
            try (BufferedReader catReader = new BufferedReader(new InputStreamReader(
                    context.getAssets().open("company_categories.json"), StandardCharsets.UTF_8))) {
                StringBuilder csb = new StringBuilder();
                char[] cbuf = new char[8192];
                int cread;
                while ((cread = catReader.read(cbuf)) != -1) {
                    csb.append(cbuf, 0, cread);
                }
                JSONObject catObj = new JSONObject(csb.toString());
                java.util.Iterator<String> keys = catObj.keys();
                while (keys.hasNext()) {
                    String k = keys.next();
                    categoriesMap.put(k, catObj.getString(k));
                }
            } catch (IOException | JSONException e) {
                throw new IllegalStateException("Failed to load company categories asset", e);
            }

            JSONArray array = new JSONArray(sb.toString());
            for (int i = 0; i < array.length(); i++) {
                JSONObject obj = array.getJSONObject(i);
                Integer color = obj.has("color") && !obj.isNull("color") ? obj.getInt("color") : null;
                Integer minLength = obj.has("minLength") && !obj.isNull("minLength") ? obj.getInt("minLength") : null;
                Integer maxLength = obj.has("maxLength") && !obj.isNull("maxLength") ? obj.getInt("maxLength") : null;
                companies.add(new StocardCompany(
                        obj.getString("id"),
                        obj.getString("name"),
                        jsonStrings(obj.optJSONArray("searchTerms")),
                        jsonStrings(obj.optJSONArray("regions")),
                        obj.optString("barcodeFormat", "CODE_128"),
                        obj.optString("keyboardType", "ALL"),
                        obj.optString("inputType", "BARCODE_SCANNER"),
                        obj.has("formattingPattern") ? obj.optString("formattingPattern", null) : null,
                        obj.has("website") ? obj.optString("website", null) : null,
                        obj.has("logo") ? obj.optString("logo", null) : null,
                        color,
                        minLength,
                        maxLength,
                        obj.optString("contentType", "NO_RESTRICTIONS"),
                        categoriesMap.getOrDefault(obj.getString("id"), "Другое")
                ));
            }
        } catch (IOException | JSONException e) {
            throw new IllegalStateException("Failed to load Stocard company catalog", e);
        }
        return Collections.unmodifiableList(companies);
    }

    private static List<String> jsonStrings(JSONArray array) {
        if (array == null) {
            return Collections.emptyList();
        }
        List<String> values = new ArrayList<>(array.length());
        for (int i = 0; i < array.length(); i++) {
            String value = array.optString(i, "");
            if (!value.isEmpty()) {
                values.add(value);
            }
        }
        return values;
    }
}
