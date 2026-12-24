package protect.card_locker.company;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.widget.Toolbar;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.card.MaterialCardView;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import protect.card_locker.CatimaAppCompatActivity;
import protect.card_locker.R;
import protect.card_locker.SimpleTextWatcher;
import protect.card_locker.Utils;

public class CompanyPickerActivity extends CatimaAppCompatActivity {
    public static final String EXTRA_COMPANY_ID = "companyId";
    public static final String EXTRA_COMPANY_NAME = "companyName";
    public static final String EXTRA_COMPANY_CATEGORY = "companyCategory";
    public static final String EXTRA_BARCODE_FORMAT = "barcodeFormat";
    public static final String EXTRA_KEYBOARD_TYPE = "keyboardType";
    public static final String EXTRA_CONTENT_TYPE = "contentType";
    public static final String EXTRA_MIN_LENGTH = "minLength";
    public static final String EXTRA_MAX_LENGTH = "maxLength";
    public static final String EXTRA_LOGO = "logo";
    public static final String EXTRA_COLOR = "color";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newFixedThreadPool(3);
    private final LruCache<String, Bitmap> logoCache = new LruCache<String, Bitmap>(16 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap bitmap) {
            return bitmap.getByteCount();
        }
    };

    private CompanyAdapter adapter;
    private EditText searchInput;
    private ProgressBar loadingProgress;
    private TextView emptyView;

    private List<StocardCompany> allCompanies = new ArrayList<>();
    private String storeRegion;
    private androidx.appcompat.widget.Toolbar toolbar;
    private int filterGeneration = 0;

    private final Runnable filterRunnable = this::runFilterAsync;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_company_picker);
        toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        enableToolbarBackButton();

        searchInput = findViewById(R.id.searchInput);
        loadingProgress = findViewById(R.id.loadingProgress);
        emptyView = findViewById(R.id.emptyView);
        storeRegion = StocardCompanyCatalog.selectedRegion(this);
        RecyclerView recyclerView = findViewById(R.id.companiesRecyclerView);
        recyclerView.setLayoutManager(new LinearLayoutManager(this));
        adapter = new CompanyAdapter(company -> returnCompany(company));
        recyclerView.setAdapter(adapter);

        searchInput.addTextChangedListener(new SimpleTextWatcher() {
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                scheduleFilter();
            }
        });

        executor.execute(() -> {
            List<StocardCompany> loaded = StocardCompanyCatalog.get(this);
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                allCompanies = loaded;
                storeRegion = StocardCompanyCatalog.selectedRegion(CompanyPickerActivity.this);
                loadingProgress.setVisibility(View.GONE);
                runFilterAsync();
            });
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        String current = StocardCompanyCatalog.selectedRegion(this);
        if (!current.equals(storeRegion)) {
            storeRegion = current;
            runFilterAsync();
        }
        if (getSupportActionBar() != null && storeRegion != null) {
            getSupportActionBar().setSubtitle(getString(R.string.store_region_label, storeRegion));
        }
    }

    private void scheduleFilter() {
        mainHandler.removeCallbacks(filterRunnable);
        mainHandler.postDelayed(filterRunnable, 100);
    }

    private void runFilterAsync() {
        if (allCompanies.isEmpty()) {
            return;
        }
        final int generation = ++filterGeneration;
        final String query = searchInput.getText().toString();
        executor.execute(() -> {
            List<StocardCompany> filtered = StocardCompanyCatalog.filter(
                    allCompanies, query, storeRegion, storeRegion);
            mainHandler.post(() -> {
                if (generation != filterGeneration || isFinishing() || isDestroyed()) {
                    return;
                }
                adapter.submitList(filtered);
                emptyView.setVisibility(filtered.isEmpty() ? View.VISIBLE : View.GONE);
            });
        });
    }

    private void returnCompany(StocardCompany company) {
        Intent data = new Intent();
        data.putExtra(EXTRA_COMPANY_ID, company.id);
        data.putExtra(EXTRA_COMPANY_NAME, company.name);
        data.putExtra(EXTRA_COMPANY_CATEGORY, company.category);
        data.putExtra(EXTRA_BARCODE_FORMAT, company.barcodeFormat);
        data.putExtra(EXTRA_KEYBOARD_TYPE, company.keyboardType);
        data.putExtra(EXTRA_CONTENT_TYPE, company.contentType);
        data.putExtra(EXTRA_MIN_LENGTH, company.minLength != null ? company.minLength : -1);
        data.putExtra(EXTRA_MAX_LENGTH, company.maxLength != null ? company.maxLength : -1);
        if (company.logo != null) {
            data.putExtra(EXTRA_LOGO, company.logo);
        }
        if (company.color != null) {
            data.putExtra(EXTRA_COLOR, company.color.intValue());
        }
        setResult(RESULT_OK, data);
        finish();
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull android.view.MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    protected void onDestroy() {
        mainHandler.removeCallbacks(filterRunnable);
        executor.shutdownNow();
        super.onDestroy();
    }

    private final class CompanyAdapter extends RecyclerView.Adapter<CompanyViewHolder> {
        interface OnCompanyClickListener {
            void onClick(StocardCompany company);
        }

        private final OnCompanyClickListener listener;
        private List<StocardCompany> items = new ArrayList<>();

        CompanyAdapter(OnCompanyClickListener listener) {
            this.listener = listener;
        }

        void submitList(List<StocardCompany> newItems) {
            items = newItems;
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public CompanyViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_company, parent, false);
            return new CompanyViewHolder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull CompanyViewHolder holder, int position) {
            StocardCompany company = items.get(position);
            holder.name.setText(company.name);
            String regions = company.regionsLabel();
            holder.details.setText(regions.isEmpty() ? company.category : company.category + " · " + regions);
            holder.itemView.setOnClickListener(v -> listener.onClick(company));
            bindLogo(holder.logo, company);
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        private void bindLogo(ImageView imageView, StocardCompany company) {
            imageView.setTag(company.id);
            imageView.setImageResource(R.drawable.ic_storefront_24);
            imageView.setBackgroundColor(Color.WHITE);
            if (imageView.getParent() instanceof MaterialCardView) {
                ((MaterialCardView) imageView.getParent()).setCardBackgroundColor(Color.WHITE);
            }
            if (company.logo == null) {
                return;
            }
            Bitmap cached = logoCache.get(company.logo);
            if (cached != null) {
                applyLogoBitmap(imageView, cached);
                return;
            }
            final String logoFile = company.logo;
            executor.execute(() -> {
                if (Thread.currentThread().isInterrupted()) {
                    return;
                }
                Bitmap decoded = null;
                try (InputStream in = getAssets().open("company_logos/" + logoFile)) {
                    decoded = BitmapFactory.decodeStream(in);
                } catch (IOException ignored) {
                }
                if (decoded != null) {
                    final Bitmap bitmap = decoded;
                    logoCache.put(logoFile, bitmap);
                    mainHandler.post(() -> {
                        if (company.id.equals(imageView.getTag())) {
                            applyLogoBitmap(imageView, bitmap);
                        }
                    });
                }
            });
        }

        private void applyLogoBitmap(ImageView imageView, Bitmap bitmap) {
            imageView.setImageBitmap(bitmap);
            Integer logoBg = Utils.getLogoBackgroundColor(bitmap);
            int bg = logoBg != null ? logoBg.intValue() : Color.WHITE;
            imageView.setBackgroundColor(bg);
            if (imageView.getParent() instanceof MaterialCardView) {
                ((MaterialCardView) imageView.getParent()).setCardBackgroundColor(bg);
            }
        }
    }

    private static final class CompanyViewHolder extends RecyclerView.ViewHolder {
        final ImageView logo;
        final TextView name;
        final TextView details;

        CompanyViewHolder(View itemView) {
            super(itemView);
            logo = itemView.findViewById(R.id.companyLogo);
            name = itemView.findViewById(R.id.companyName);
            details = itemView.findViewById(R.id.companyDetails);
        }
    }
}
