package com.example.compass;

import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.constraintlayout.widget.Group;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

/**
 * Главный экран приложения «Компас».
 *
 * Берёт направление с датчика вращения (TYPE_ROTATION_VECTOR), а если его нет —
 * считает вручную по акселерометру и магнитометру. Если нет ни того, ни другого,
 * показывает пустое состояние с кнопкой «Проверить снова».
 */
public class MainActivity extends AppCompatActivity implements SensorEventListener {

    /** Доля, на которую показание приближается к новому значению за одно событие (сглаживание дрожания). */
    private static final float SMOOTHING = 0.18f;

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
    private Group compassGroup;
    private View screenView;
    private View emptyStateView;
    private View calibrationOverlay;
    private View calibrationCard;
    private OnBackPressedCallback calibrationBackCallback;
    private TextView degreesTextView;
    private TextView directionTextView;
    private TextView accuracyTextView;

    private String[] directionsFull;

    private boolean hasReading;
    private float smoothedAzimuth;
    private int lastShownDegrees = -1;
    private int lastShownSector = -1;
    private int lastShownAccuracy = Integer.MIN_VALUE;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_main);

        // Поля системных панелей добавляем только основному экрану, чтобы затемнение модального слоя было на весь экран.
        applySystemBarInsets(findViewById(R.id.screen));

        compassView = findViewById(R.id.compass);
        compassGroup = findViewById(R.id.compassGroup);
        screenView = findViewById(R.id.screen);
        emptyStateView = findViewById(R.id.emptyState);
        calibrationOverlay = findViewById(R.id.calibrationOverlay);
        calibrationCard = findViewById(R.id.calibrationCard);
        degreesTextView = findViewById(R.id.tvDegrees);
        directionTextView = findViewById(R.id.tvDirection);
        accuracyTextView = findViewById(R.id.tvAccuracy);

        directionsFull = getResources().getStringArray(R.array.directions_full);

        findViewById(R.id.btnCalibrate).setOnClickListener(v -> showCalibrationDialog());
        findViewById(R.id.btnRetry).setOnClickListener(v -> startSensors());
        findViewById(R.id.btnDialogDone).setOnClickListener(v -> hideCalibrationDialog());
        calibrationOverlay.setOnClickListener(v -> hideCalibrationDialog());

        calibrationBackCallback = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
                hideCalibrationDialog();
            }
        };
        getOnBackPressedDispatcher().addCallback(this, calibrationBackCallback);

        sensorManager = (SensorManager) getSystemService(SENSOR_SERVICE);
        findSensors();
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
    }

    @Override
    protected void onPause() {
        super.onPause();
        sensorManager.unregisterListener(this);
    }

    /** Подключает датчики и выбирает, что показать: компас или пустое состояние. */
    private void startSensors() {
        sensorManager.unregisterListener(this);
        findSensors();
        hasReading = false;
        hasAccelerometerValue = false;
        hasMagnetometerValue = false;
        lastShownDegrees = -1;
        lastShownSector = -1;
        lastShownAccuracy = Integer.MIN_VALUE;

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
        showLoadingState();
    }

    private void showEmptyState() {
        compassGroup.setVisibility(View.GONE);
        emptyStateView.setVisibility(View.VISIBLE);
        compassView.setContentDescription(getString(R.string.compass_description_empty));
    }

    private void showCompass() {
        emptyStateView.setVisibility(View.GONE);
        compassGroup.setVisibility(View.VISIBLE);
    }

    private void showLoadingState() {
        compassView.setAzimuth(0f);
        compassView.setContentDescription(getString(R.string.compass_description_empty));
        degreesTextView.setText(R.string.degrees_placeholder);
        directionTextView.setText(R.string.direction_loading);
        accuracyTextView.setText(R.string.accuracy_checking);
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

        updateCompass(azimuth, event.accuracy);
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
        if (sensor == null) {
            return;
        }
        int type = sensor.getType();
        boolean relevant = useRotationVector
                ? type == Sensor.TYPE_ROTATION_VECTOR
                : type == Sensor.TYPE_MAGNETIC_FIELD;
        if (relevant) {
            showAccuracy(accuracy);
        }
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

    private void updateCompass(float azimuth, int accuracy) {
        azimuth = ((azimuth % 360f) + 360f) % 360f;

        if (!hasReading) {
            smoothedAzimuth = azimuth;
            hasReading = true;
        } else {
            // Кратчайший путь между старым и новым углом, чтобы на 359° → 0° стрелка не крутилась через весь круг.
            float delta = ((azimuth - smoothedAzimuth + 540f) % 360f) - 180f;
            smoothedAzimuth = (smoothedAzimuth + delta * SMOOTHING + 360f) % 360f;
        }

        int degrees = Math.round(smoothedAzimuth) % 360;
        int sector = (int) Math.floor((degrees + 22.5f) / 45f) % 8;

        compassView.setAzimuth(smoothedAzimuth);

        if (degrees != lastShownDegrees || sector != lastShownSector) {
            lastShownDegrees = degrees;
            lastShownSector = sector;
            degreesTextView.setText(getString(R.string.degrees_format, degrees));
            directionTextView.setText(directionsFull[sector]);
            compassView.setContentDescription(
                    getString(R.string.compass_description, degrees, directionsFull[sector]));
        }

        showAccuracy(accuracy);
    }

    private void showAccuracy(int accuracy) {
        if (accuracy == lastShownAccuracy) {
            return;
        }
        lastShownAccuracy = accuracy;
        accuracyTextView.setText(accuracyMessage(accuracy));
    }

    private int accuracyMessage(int accuracy) {
        switch (accuracy) {
            case SensorManager.SENSOR_STATUS_ACCURACY_HIGH:
                return R.string.accuracy_high;
            case SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM:
                return R.string.accuracy_medium;
            case SensorManager.SENSOR_STATUS_ACCURACY_LOW:
                return R.string.accuracy_low;
            default:
                return R.string.accuracy_unreliable;
        }
    }

    /** Показывает модальный слой с инструкцией по калибровке. */
    private void showCalibrationDialog() {
        screenView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        calibrationOverlay.setVisibility(View.VISIBLE);
        calibrationCard.requestFocus();
        calibrationBackCallback.setEnabled(true);
    }

    /** Закрывает модальный слой и возвращает фокус на кнопку «Калибровать». */
    private void hideCalibrationDialog() {
        calibrationOverlay.setVisibility(View.GONE);
        screenView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        calibrationBackCallback.setEnabled(false);
        findViewById(R.id.btnCalibrate).requestFocus();
    }
}
