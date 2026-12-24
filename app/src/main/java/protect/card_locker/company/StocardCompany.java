package protect.card_locker.company;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class StocardCompany {
    public final String id;
    public final String name;
    public final List<String> searchTerms;
    public final List<String> regions;
    public final String barcodeFormat;
    public final String keyboardType;
    public final String inputType;
    public final String formattingPattern;
    public final String website;
    public final String logo;
    public final Integer color;
    public final Integer minLength;
    public final Integer maxLength;
    public final String contentType;
    public final String category;
    final String normalizedSearch;

    StocardCompany(
            String id,
            String name,
            List<String> searchTerms,
            List<String> regions,
            String barcodeFormat,
            String keyboardType,
            String inputType,
            String formattingPattern,
            String website,
            String logo,
            Integer color,
            Integer minLength,
            Integer maxLength,
            String contentType,
            String category
    ) {
        this.id = id;
        this.name = name != null ? name.trim() : "";
        this.searchTerms = Collections.unmodifiableList(new ArrayList<>(searchTerms));
        this.regions = Collections.unmodifiableList(new ArrayList<>(regions));
        this.barcodeFormat = barcodeFormat;
        this.keyboardType = keyboardType;
        this.inputType = inputType;
        this.formattingPattern = formattingPattern;
        this.website = website;
        this.logo = logo;
        this.color = color;
        this.minLength = minLength;
        this.maxLength = maxLength;
        this.contentType = contentType;
        this.category = category != null ? category : "Другое";

        StringBuilder sb = new StringBuilder(StocardCompanyCatalog.normalizeSearch(this.name));
        for (String term : searchTerms) {
            if (term != null && !term.isEmpty()) {
                sb.append(' ').append(StocardCompanyCatalog.normalizeSearch(term));
            }
        }
        this.normalizedSearch = sb.toString();
    }

    public boolean matches(String normalizedQuery) {
        return normalizedQuery.isEmpty() || normalizedSearch.contains(normalizedQuery);
    }

    public int matchRank(String normalizedQuery) {
        if (normalizedQuery.isEmpty()) {
            return 0;
        }
        String normalizedName = StocardCompanyCatalog.normalizeSearch(name);
        if (normalizedName.startsWith(normalizedQuery)) {
            return 0;
        }
        if (normalizedName.contains(normalizedQuery)) {
            return 1;
        }
        return 2;
    }

    public boolean inRegion(String region) {
        return region == null || region.isEmpty() || "ALL".equals(region) || regions.contains(region);
    }

    public String regionsLabel() {
        return regions.isEmpty() ? "" : String.join(", ", regions);
    }
}
