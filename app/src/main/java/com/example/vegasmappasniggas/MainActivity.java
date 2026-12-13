package com.example.vegasmappasniggas;

import android.Manifest;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.location.Criteria;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.preference.PreferenceManager;
import android.provider.MediaStore;
import android.view.MotionEvent;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.google.android.material.navigationrail.NavigationRailView;

import org.osmdroid.config.Configuration;
import org.osmdroid.tileprovider.tilesource.XYTileSource;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.Marker;

import java.io.OutputStream;
import java.util.ArrayDeque;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity implements LocationListener {
    private MapView map;
    private Marker marker;
    private SwipeRefreshLayout swipeRefreshLayout;
    private TextView bestprovider, longitude, latitude, archivaldata, text_network, text_gps;
    private LocationManager locationManager;
    private Location lastLocation;
    private boolean listening;
    private boolean locationPermissionAsked;
    private boolean resumed;
    private final ArrayDeque<String> history = new ArrayDeque<>();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable statusTask = new Runnable() {
        @Override public void run() {
            updateStatus();
            if (resumed) handler.postDelayed(this, 2000);
        }
    };

    private final ActivityResultLauncher<String[]> locationPermissions = registerForActivityResult(
            new ActivityResultContracts.RequestMultiplePermissions(), result -> {
                if (hasLocationPermission() && resumed) startLocationUpdates();
                else if (!hasLocationPermission()) toast("Brak uprawnienia do lokalizacji.");
                updateStatus();
            });
    private final ActivityResultLauncher<String> storagePermission = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), granted -> {
                if (granted) saveMap();
                else toast("Brak uprawnienia do zapisu obrazu.");
            });

    @Override public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Context ctx = getApplicationContext();
        Configuration.getInstance().load(ctx, PreferenceManager.getDefaultSharedPreferences(ctx));
        Configuration.getInstance().setUserAgentValue(getPackageName());
        setContentView(R.layout.activity_main);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root), (view, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });

        bestprovider = findViewById(R.id.bestprovider);
        longitude = findViewById(R.id.longitude);
        latitude = findViewById(R.id.latitude);
        archivaldata = findViewById(R.id.archival_data);
        text_network = findViewById(R.id.text_network);
        text_gps = findViewById(R.id.text_gps);
        swipeRefreshLayout = findViewById(R.id.refreshLayout);
        locationManager = (LocationManager) getSystemService(LOCATION_SERVICE);
        map = findViewById(R.id.map);

        XYTileSource cyclOSM = new XYTileSource(
                "CyclOSM", 0, 20, 256, ".png",
                new String[]{
                        "https://a.tile-cyclosm.openstreetmap.fr/cyclosm/",
                        "https://b.tile-cyclosm.openstreetmap.fr/cyclosm/",
                        "https://c.tile-cyclosm.openstreetmap.fr/cyclosm/"
                }, "© OpenStreetMap contributors, CyclOSM");
        map.setTileSource(cyclOSM);
        map.setMultiTouchControls(true);
        map.getController().setZoom(15.0);
        GeoPoint point = new GeoPoint(32.0800, 34.7800);
        map.getController().setCenter(point);
        marker = new Marker(map);
        marker.setPosition(point);
        marker.setTitle("Pozycja początkowa (oczekiwanie na GPS)");
        marker.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM);
        marker.setIcon(ContextCompat.getDrawable(this, R.drawable.marker));
        map.getOverlays().add(marker);
        map.invalidate();

        map.setOnTouchListener((v, event) -> {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE)
                v.getParent().requestDisallowInterceptTouchEvent(true);
            else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL)
                v.getParent().requestDisallowInterceptTouchEvent(false);
            return false;
        });
        swipeRefreshLayout.setOnRefreshListener(() -> {
            updateStatus();
            if (hasLocationPermission()) startLocationUpdates();
            else requestLocationPermission();
            swipeRefreshLayout.setRefreshing(false);
        });

        NavigationRailView rail = findViewById(R.id.navigation_rail);
        rail.setOnItemSelectedListener(item -> {
            int id = item.getItemId();
            if (id == R.id.action_sms) sendSms();
            else if (id == R.id.action_save) saveMap();
            else if (id == R.id.action_share) shareLocation();
            return false;
        });
        updateStatus();
    }

    private boolean hasFineLocation() {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }
    private boolean hasLocationPermission() {
        return hasFineLocation() || ContextCompat.checkSelfPermission(this,
                Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }
    private void requestLocationPermission() {
        locationPermissionAsked = true;
        locationPermissions.launch(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION});
    }

    @SuppressWarnings("deprecation")
    private void startLocationUpdates() {
        if (!hasLocationPermission() || locationManager == null) return;
        stopLocationUpdates();
        Criteria criteria = new Criteria();
        criteria.setAccuracy(hasFineLocation() ? Criteria.ACCURACY_FINE : Criteria.ACCURACY_COARSE);
        String bp = locationManager.getBestProvider(criteria, true);
        bestprovider.setText("Best provider: " + (bp == null ? "brak" : bp));
        if (bp == null) return;
        try {
            Location known = locationManager.getLastKnownLocation(bp);
            if (known != null && (lastLocation == null || known.getTime() > lastLocation.getTime())) {
                updateMap(known);
            }
            locationManager.requestLocationUpdates(bp, 1000L, 1f, this);
            listening = true;
        } catch (SecurityException | IllegalArgumentException e) {
            bestprovider.setText("Best provider: niedostępny");
        }
    }
    private void stopLocationUpdates() {
        if (listening && locationManager != null) locationManager.removeUpdates(this);
        listening = false;
    }

    @Override public void onLocationChanged(@NonNull Location location) {
        updateMap(location);
        updateStatus();
    }
    @Override public void onProviderEnabled(@NonNull String provider) {
        updateStatus();
        if (resumed) startLocationUpdates();
    }
    @Override public void onProviderDisabled(@NonNull String provider) {
        updateStatus();
        if (resumed) startLocationUpdates();
    }
    @Override public void onStatusChanged(String provider, int status, Bundle extras) { }

    private void updateMap(Location location) {
        lastLocation = new Location(location);
        double lat = location.getLatitude(), lon = location.getLongitude();
        latitude.setText(String.format(Locale.US, "Latitude: %.7f", lat));
        longitude.setText(String.format(Locale.US, "Longitude: %.7f", lon));
        String entry = String.format(Locale.US, "%.7f : %.7f", lat, lon);
        if (!entry.equals(history.peekFirst())) {
            history.addFirst(entry);
            if (history.size() > 200) history.removeLast();
            archivaldata.setText(android.text.TextUtils.join("\n", history));
        }
        GeoPoint point = new GeoPoint(lat, lon);
        marker.setPosition(point);
        marker.setTitle("Moja pozycja");
        marker.setSnippet(entry);
        map.getController().setCenter(point);
        map.invalidate();
    }

    private void updateStatus() {
        boolean gps = locationManager != null && locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER);
        ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        Network network = cm == null ? null : cm.getActiveNetwork();
        NetworkCapabilities caps = network == null ? null : cm.getNetworkCapabilities(network);
        boolean internet = caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        text_gps.setText(gps ? "GPS ON" : "GPS OFF");
        text_gps.setTextColor(gps ? 0xFF16803A : Color.RED);
        text_network.setText(internet ? "Internet ON" : "Internet OFF");
        text_network.setTextColor(internet ? 0xFF16803A : Color.RED);
        if (resumed && !listening && gps && hasLocationPermission()) startLocationUpdates();
    }

    private String coordinates() {
        if (lastLocation == null) {
            toast("Poczekaj na odczyt lokalizacji.");
            return null;
        }
        double lat = lastLocation.getLatitude(), lon = lastLocation.getLongitude();
        return String.format(Locale.US, "Latitude: %.7f\nLongitude: %.7f\nhttps://www.openstreetmap.org/?mlat=%.7f&mlon=%.7f#map=15/%.7f/%.7f",
                lat, lon, lat, lon, lat, lon);
    }
    private void sendSms() {
        String text = coordinates();
        if (text == null) return;
        Intent intent = new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:"));
        intent.putExtra("sms_body", text);
        try { startActivity(intent); }
        catch (android.content.ActivityNotFoundException e) { toast("Brak aplikacji SMS."); }
    }
    private void shareLocation() {
        String text = coordinates();
        if (text == null) return;
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType("text/plain");
        intent.putExtra(Intent.EXTRA_TEXT, text);
        startActivity(Intent.createChooser(intent, "Udostępnij wyniki"));
    }

    private void saveMap() {
        if (Build.VERSION.SDK_INT <= 28 && ContextCompat.checkSelfPermission(this,
                Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE);
            return;
        }
        if (map.getWidth() == 0 || map.getHeight() == 0) { toast("Mapa nie jest jeszcze gotowa."); return; }
        Bitmap bitmap = Bitmap.createBitmap(map.getWidth(), map.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        map.draw(canvas);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setTextSize(14 * getResources().getDisplayMetrics().scaledDensity);
        String credit = "© OpenStreetMap contributors, CyclOSM";
        paint.setColor(Color.WHITE);
        canvas.drawRect(0, bitmap.getHeight() - paint.getTextSize() - 8,
                Math.min(bitmap.getWidth(), paint.measureText(credit) + 10), bitmap.getHeight(), paint);
        paint.setColor(Color.BLACK);
        canvas.drawText(credit, 4, bitmap.getHeight() - 5, paint);
        executor.execute(() -> {
            Uri uri = null;
            try {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Images.Media.DISPLAY_NAME, "GPSMap_" + System.currentTimeMillis() + ".png");
                values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
                if (Build.VERSION.SDK_INT >= 29) {
                    values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/GpsMaps");
                    values.put(MediaStore.Images.Media.IS_PENDING, 1);
                }
                uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                if (uri == null) throw new IllegalStateException("Nie utworzono pliku");
                try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                    if (out == null || !bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
                        throw new IllegalStateException("Nie zapisano obrazu");
                }
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues ready = new ContentValues();
                    ready.put(MediaStore.Images.Media.IS_PENDING, 0);
                    getContentResolver().update(uri, ready, null, null);
                }
                runOnUiThread(() -> toast("Zapisano mapę w galerii."));
            } catch (Exception e) {
                if (uri != null) getContentResolver().delete(uri, null, null);
                runOnUiThread(() -> toast("Błąd zapisu mapy: " + e.getMessage()));
            } finally { bitmap.recycle(); }
        });
    }

    private void toast(String text) { Toast.makeText(this, text, Toast.LENGTH_SHORT).show(); }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        map.onResume();
        if (hasLocationPermission()) startLocationUpdates();
        else if (!locationPermissionAsked) requestLocationPermission();
        handler.post(statusTask);
    }
    @Override protected void onPause() {
        resumed = false;
        handler.removeCallbacks(statusTask);
        stopLocationUpdates();
        map.onPause();
        super.onPause();
    }
    @Override protected void onDestroy() {
        executor.shutdown();
        map.onDetach();
        super.onDestroy();
    }
}
