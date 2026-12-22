package com.example.compass;

import android.Manifest;
import android.content.pm.PackageManager;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import java.util.Locale;

/**
 * Главный экран приложения «Компас».
 *
 * Берёт направление с датчика вращения (TYPE_ROTATION_VECTOR), а если его нет —
 * считает вручную по акселерометру и магнитометру. Показывает сторону света
 * и координаты (широту/долготу) с геолокации, если есть разрешение.
 */
public class MainActivity extends AppCompatActivity implements SensorEventListener {

    /** Доля, на которую показание приближается к новому значению за одно событие (сглаживание дрожания). */
    private static final float SMOOTHING = 0.18f;

    /** Как часто запрашивать обновления координат. */
    private static final long LOCATION_UPDATE_INTERVAL_MS = 2000L;

    private SensorManager sensorManager;
    private Sensor rotationSensor;
    private Sensor accelerometerSensor;
    private Sensor magnetometerSensor;

    private boolean useRotationVector;

    private final float[] rotationMatrix = new float[9];
    private final float[] orientation = new float[3];
    private final float[] accelerometerValues = new float[3];
    private final float[] magnetometerValues = new float[3];
    private boolean hasAccelerometerValue;
    private boolean hasMagnetometerValue;

    private CompassView compassView;
    private View contentView;
    private View emptyStateView;
    private TextView directionTextView;
    private TextView coordinatesTextView;

    private String[] directionsFull;

    private boolean hasReading;
    private float smoothedAzimuth;
    private int lastShownSector = -1;

    private LocationManager locationManager;
    private LocationListener locationListener;

    private final ActivityResultLauncher<String[]> locationPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), result -> {
                boolean granted =
                        Boolean.TRUE.equals(result.get(Manifest.permission.ACCESS_FINE_LOCATION))
                                || Boolean.TRUE.equals(result.get(Manifest.permission.ACCESS_COARSE_LOCATION));
                if (granted) {
                    startLocationUpdates();
                } else {
                    coordinatesTextView.setText(R.string.coordinates_no_permission);
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_main);

        applySystemBarInsets(findViewById(R.id.screen));

        compassView = findViewById(R.id.compass);
        contentView = findViewById(R.id.content);
        emptyStateView = findViewById(R.id.emptyState);
        directionTextView = findViewById(R.id.tvDirection);
        coordinatesTextView = findViewById(R.id.tvCoordinates);

        directionsFull = getResources().getStringArray(R.array.directions_full);

        findViewById(R.id.btnRetry).setOnClickListener(v -> startSensors());

        sensorManager = (SensorManager) getSystemService(SENSOR_SERVICE);
        locationManager = (LocationManager) getSystemService(LOCATION_SERVICE);
        locationListener = new LocationListener() {
            @Override
            public void onLocationChanged(@NonNull Location location) {
                showLocation(location);
            }
        };

        findSensors();

        if (!hasLocationPermission()) {
            locationPermissionLauncher.launch(new String[]{
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
            });
        }
    }

    /** Запрашивает датчики заново — это же делает кнопка «Проверить снова» в пустом состоянии. */
    private void findSensors() {
        rotationSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
        accelerometerSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        magnetometerSensor = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD);
    }

    /** Экран рисуется под системными панелями, поэтому добавляем их отступы как поля. */
    private void applySystemBarInsets(View screen) {
        ViewCompat.setOnApplyWindowInsetsListener(screen, (view, windowInsets) -> {
            Insets insets = windowInsets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            view.setPadding(insets.left, insets.top, insets.right, insets.bottom);
            return windowInsets;
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        startSensors();
        if (hasLocationPermission()) {
            startLocationUpdates();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        sensorManager.unregisterListener(this);
        if (locationManager != null) {
            locationManager.removeUpdates(locationListener);
        }
    }

    /** Подключает датчики и выбирает, что показать: компас или пустое состояние. */
    private void startSensors() {
        sensorManager.unregisterListener(this);
        findSensors();
        hasReading = false;
        hasAccelerometerValue = false;
        hasMagnetometerValue = false;
        lastShownSector = -1;

        if (rotationSensor != null) {
            // Основной путь: готовый вектор ориентации.
            useRotationVector = true;
            sensorManager.registerListener(this, rotationSensor, SensorManager.SENSOR_DELAY_UI);
        } else if (accelerometerSensor != null && magnetometerSensor != null) {
            // Запасной путь: считаем ориентацию по двум датчикам.
            useRotationVector = false;
            sensorManager.registerListener(this, accelerometerSensor, SensorManager.SENSOR_DELAY_UI);
            sensorManager.registerListener(this, magnetometerSensor, SensorManager.SENSOR_DELAY_UI);
        } else {
            showEmptyState();
            return;
        }

        showCompass();
        compassView.setAzimuth(0f);
        directionTextView.setText(R.string.direction_placeholder);
    }

    private void showEmptyState() {
        contentView.setVisibility(View.GONE);
        emptyStateView.setVisibility(View.VISIBLE);
        compassView.setContentDescription(getString(R.string.compass_description_empty));
    }

    private void showCompass() {
        emptyStateView.setVisibility(View.GONE);
        contentView.setVisibility(View.VISIBLE);
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        int type = event.sensor.getType();
        float azimuth;

        if (useRotationVector) {
            if (type != Sensor.TYPE_ROTATION_VECTOR) {
                return;
            }
            SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values);
            azimuth = azimuthFromRotationMatrix();
        } else {
            if (type == Sensor.TYPE_ACCELEROMETER) {
                System.arraycopy(event.values, 0, accelerometerValues, 0, 3);
                hasAccelerometerValue = true;
                return;
            } else if (type == Sensor.TYPE_MAGNETIC_FIELD) {
                System.arraycopy(event.values, 0, magnetometerValues, 0, 3);
                hasMagnetometerValue = true;
            } else {
                return;
            }

            if (!hasAccelerometerValue || !hasMagnetometerValue) {
                return;
            }
            if (!SensorManager.getRotationMatrix(rotationMatrix, null, accelerometerValues, magnetometerValues)) {
                return;
            }
            azimuth = azimuthFromRotationMatrix();
        }

        updateCompass(azimuth);
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
        // Точность датчика на экране не показываем.
    }

    /** Переводит матрицу поворота в азимут: 0° — север, 90° — восток. */
    private float azimuthFromRotationMatrix() {
        SensorManager.getOrientation(rotationMatrix, orientation);
        float azimuth = (float) Math.toDegrees(orientation[0]);
        if (azimuth < 0f) {
            azimuth += 360f;
        }
        return azimuth;
    }

    private void updateCompass(float azimuth) {
        azimuth = ((azimuth % 360f) + 360f) % 360f;

        if (!hasReading) {
            smoothedAzimuth = azimuth;
            hasReading = true;
        } else {
            // Кратчайший путь между старым и новым углом, чтобы на 359° → 0° стрелка не крутилась через весь круг.
            float delta = ((azimuth - smoothedAzimuth + 540f) % 360f) - 180f;
            smoothedAzimuth = (smoothedAzimuth + delta * SMOOTHING + 360f) % 360f;
        }

        compassView.setAzimuth(smoothedAzimuth);

        int degrees = Math.round(smoothedAzimuth) % 360;
        int sector = (int) Math.floor((degrees + 22.5f) / 45f) % 8;

        if (sector != lastShownSector) {
            lastShownSector = sector;
            String direction = directionsFull[sector];
            directionTextView.setText(direction);
            compassView.setContentDescription(
                    getString(R.string.compass_description, degrees, direction));
        }
    }

    private boolean hasLocationPermission() {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED
                || ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void startLocationUpdates() {
        if (locationManager == null || !hasLocationPermission()) {
            return;
        }
        try {
            Location bestLast = null;

            if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                locationManager.requestLocationUpdates(
                        LocationManager.GPS_PROVIDER,
                        LOCATION_UPDATE_INTERVAL_MS,
                        0f,
                        locationListener,
                        Looper.getMainLooper());
                bestLast = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER);
            }

            if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                locationManager.requestLocationUpdates(
                        LocationManager.NETWORK_PROVIDER,
                        LOCATION_UPDATE_INTERVAL_MS,
                        0f,
                        locationListener,
                        Looper.getMainLooper());
                Location networkLast = locationManager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER);
                if (networkLast != null && (bestLast == null || networkLast.getTime() > bestLast.getTime())) {
                    bestLast = networkLast;
                }
            }

            if (bestLast != null) {
                showLocation(bestLast);
            }
        } catch (SecurityException ignored) {
            // Разрешение могли отозвать между проверкой и запросом.
        }
    }

    private void showLocation(Location location) {
        String latitude = formatCoordinate(location.getLatitude(), 'N', 'S');
        String longitude = formatCoordinate(location.getLongitude(), 'E', 'W');
        coordinatesTextView.setText(getString(R.string.coordinates_format, latitude + ", " + longitude));
    }

    private String formatCoordinate(double value, char positive, char negative) {
        char hemisphere = value >= 0 ? positive : negative;
        return String.format(Locale.US, "%.4f° %c", Math.abs(value), hemisphere);
    }
}
