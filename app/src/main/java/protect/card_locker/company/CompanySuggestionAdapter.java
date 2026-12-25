package protect.card_locker.company;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.util.LruCache;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Filter;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.cardview.widget.CardView;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import protect.card_locker.R;
import protect.card_locker.Utils;

/**
 * Dropdown suggestions for the store name input. Displays logo and company name,
 * filtered by the selected store region. Filter execution is suppressed programmatically
 * while an explicit suggestion selection is being applied.
 */
public class CompanySuggestionAdapter extends ArrayAdapter<StocardCompany> {
    public static final int MAX_SUGGESTIONS = 6;

    private final List<StocardCompany> items = new ArrayList<>();
    private final LruCache<String, Bitmap> logoCache = new LruCache<String, Bitmap>(8 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap bitmap) {
            return bitmap.getByteCount();
        }
    };
    private volatile boolean suppressFilter = false;

    private final Filter suggestionFilter = new Filter() {
        @Override
        protected FilterResults performFiltering(CharSequence constraint) {
            List<StocardCompany> filtered = new ArrayList<>();
            if (!suppressFilter) {
                String q = constraint != null ? constraint.toString().trim() : "";
                if (!q.isEmpty()) {
                    Context ctx = getContext().getApplicationContext();
                    String region = StocardCompanyCatalog.selectedRegion(ctx);
                    List<StocardCompany> all = StocardCompanyCatalog.get(ctx);
                    List<StocardCompany> matches = StocardCompanyCatalog.filter(all, q, region, region);
                    int limit = Math.min(MAX_SUGGESTIONS, matches.size());
                    filtered.addAll(matches.subList(0, limit));
                }
            }
            FilterResults results = new FilterResults();
            results.values = filtered;
            results.count = filtered.size();
            return results;
        }

        @Override
        protected void publishResults(CharSequence constraint, FilterResults results) {
            items.clear();
            if (!suppressFilter && results != null && results.values instanceof List) {
                //noinspection unchecked
                items.addAll((List<StocardCompany>) results.values);
                notifyDataSetChanged();
            } else {
                notifyDataSetInvalidated();
            }
        }
    };

    public CompanySuggestionAdapter(@NonNull Context context) {
        super(context, R.layout.item_company_suggestion, new ArrayList<>());
    }

    public void setSuppressFilter(boolean suppress) {
        suppressFilter = suppress;
        if (suppress) {
            items.clear();
            notifyDataSetInvalidated();
        }
    }

    @Override
    public int getCount() {
        return items.size();
    }

    @Nullable
    @Override
    public StocardCompany getItem(int position) {
        if (position < 0 || position >= items.size()) {
            return null;
        }
        return items.get(position);
    }

    @Override
    public long getItemId(int position) {
        return position;
    }

    @NonNull
    @Override
    public Filter getFilter() {
        return suggestionFilter;
    }

    @NonNull
    @Override
    public View getView(int position, @Nullable View convertView, @NonNull ViewGroup parent) {
        View view = convertView;
        if (view == null) {
            view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_company_suggestion, parent, false);
        }
        StocardCompany company = getItem(position);
        TextView nameView = view.findViewById(R.id.suggestionName);
        ImageView logoView = view.findViewById(R.id.suggestionLogo);
        View logoCard = view.findViewById(R.id.suggestionLogoCard);
        if (company == null) {
            nameView.setText("");
            logoView.setImageDrawable(null);
            return view;
        }
        nameView.setText(company.name);
        bindLogo(logoView, logoCard, company);
        return view;
    }

    private void bindLogo(ImageView logoView, View logoCard, StocardCompany company) {
        logoView.setTag(company.logo);
        Bitmap cached = company.logo != null ? logoCache.get(company.logo) : null;
        if (cached != null) {
            applyLogo(logoView, logoCard, cached);
            return;
        }
        logoView.setImageDrawable(null);
        if (company.logo == null || company.logo.isEmpty()) {
            return;
        }
        Bitmap decoded;
        try (InputStream in = getContext().getAssets().open("company_logos/" + company.logo)) {
            decoded = BitmapFactory.decodeStream(in);
        } catch (Exception e) {
            decoded = null;
        }
        if (decoded != null) {
            logoCache.put(company.logo, decoded);
            if (company.logo.equals(logoView.getTag())) {
                applyLogo(logoView, logoCard, decoded);
            }
        }
    }

    private static void applyLogo(ImageView logoView, View logoCard, Bitmap bitmap) {
        logoView.setImageBitmap(bitmap);
        Integer logoBg = Utils.getLogoBackgroundColor(bitmap);
        int bg = logoBg != null ? logoBg.intValue() : Color.WHITE;
        logoView.setBackgroundColor(bg);
        if (logoCard instanceof CardView) {
            ((CardView) logoCard).setCardBackgroundColor(bg);
        }
    }

    public static Intent toSelectionIntent(StocardCompany company) {
        Intent data = new Intent();
        data.putExtra(CompanyPickerActivity.EXTRA_COMPANY_ID, company.id);
        data.putExtra(CompanyPickerActivity.EXTRA_COMPANY_NAME, company.name);
        data.putExtra(CompanyPickerActivity.EXTRA_COMPANY_CATEGORY, company.category);
        data.putExtra(CompanyPickerActivity.EXTRA_BARCODE_FORMAT, company.barcodeFormat);
        data.putExtra(CompanyPickerActivity.EXTRA_KEYBOARD_TYPE, company.keyboardType);
        data.putExtra(CompanyPickerActivity.EXTRA_CONTENT_TYPE, company.contentType);
        data.putExtra(CompanyPickerActivity.EXTRA_MIN_LENGTH, company.minLength != null ? company.minLength : -1);
        data.putExtra(CompanyPickerActivity.EXTRA_MAX_LENGTH, company.maxLength != null ? company.maxLength : -1);
        if (company.logo != null) {
            data.putExtra(CompanyPickerActivity.EXTRA_LOGO, company.logo);
        }
        if (company.color != null) {
            data.putExtra(CompanyPickerActivity.EXTRA_COLOR, company.color.intValue());
        }
        return data;
    }
}
