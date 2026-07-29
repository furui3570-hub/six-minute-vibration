package com.codex.sixminutevibration;

import android.Manifest;
import android.app.Activity;
import android.app.AlarmManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {
    private static final int REQUEST_NOTIFICATIONS = 10;
    private TextView statusView;
    private boolean pendingStart;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildSimpleUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateStatus(isRunning());
    }

    private void buildSimpleUi() {
        int pad = dp(24);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(pad, pad, pad, pad);
        root.setBackgroundColor(Color.rgb(248, 250, 252));

        TextView title = new TextView(this);
        title.setText("\u5341\u5206\u949f\u94c3\u58f0");
        title.setTextColor(Color.rgb(15, 23, 42));
        title.setTextSize(28);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        root.addView(title, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView hint = new TextView(this);
        hint.setText("\u6bcf 10 \u5206\u949f\u54cd\u94c3 10 \u79d2");
        hint.setTextColor(Color.rgb(71, 85, 105));
        hint.setTextSize(17);
        hint.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams hintParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        hintParams.setMargins(0, dp(8), 0, dp(28));
        root.addView(hint, hintParams);

        statusView = new TextView(this);
        statusView.setTextSize(18);
        statusView.setGravity(Gravity.CENTER);
        statusView.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        statusParams.setMargins(0, 0, 0, dp(28));
        root.addView(statusView, statusParams);

        Button startButton = new Button(this);
        startButton.setText("\u5f00\u59cb");
        startButton.setTextSize(22);
        startButton.setAllCaps(false);
        startButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                requestNotificationPermissionThenStart();
            }
        });
        root.addView(startButton, buttonParams());

        Button stopButton = new Button(this);
        stopButton.setText("\u7ed3\u675f");
        stopButton.setTextSize(22);
        stopButton.setAllCaps(false);
        stopButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                stopReminder();
            }
        });
        LinearLayout.LayoutParams stopParams = buttonParams();
        stopParams.setMargins(0, dp(16), 0, 0);
        root.addView(stopButton, stopParams);

        setContentView(root);
        updateStatus(isRunning());
    }

    private LinearLayout.LayoutParams buttonParams() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(64));
    }

    private void requestNotificationPermissionThenStart() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            pendingStart = true;
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQUEST_NOTIFICATIONS);
            return;
        }
        startReminder();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_NOTIFICATIONS && pendingStart) {
            pendingStart = false;
            startReminder();
        }
    }

    private void startReminder() {
        Intent intent = new Intent(this, VibrationService.class);
        intent.setAction(VibrationService.ACTION_START);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent);
        } else {
            startService(intent);
        }
        setRunning(true);
        updateStatus(true);
        Toast.makeText(this, "\u5df2\u5f00\u59cb", Toast.LENGTH_SHORT).show();
        requestReliabilityAccessIfNeeded();
    }

    private void stopReminder() {
        Intent intent = new Intent(this, VibrationService.class);
        intent.setAction(VibrationService.ACTION_STOP);
        startService(intent);
        setRunning(false);
        updateStatus(false);
        Toast.makeText(this, "\u5df2\u7ed3\u675f", Toast.LENGTH_SHORT).show();
    }

    private void requestReliabilityAccessIfNeeded() {
        if (requestExactAlarmAccessIfNeeded()) {
            return;
        }
        requestBatteryOptimizationExemptionIfNeeded();
    }

    private boolean requestExactAlarmAccessIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                || state().getBoolean("asked_exact_alarm", false)) {
            return false;
        }

        AlarmManager alarmManager = (AlarmManager) getSystemService(ALARM_SERVICE);
        if (alarmManager == null || alarmManager.canScheduleExactAlarms()) {
            return false;
        }

        state().edit().putBoolean("asked_exact_alarm", true).apply();
        Toast.makeText(this,
                "\u4e3a\u4e86\u66f4\u7a33\u5b9a\uff0c\u8bf7\u5141\u8bb8\u7cbe\u786e\u95f9\u949f",
                Toast.LENGTH_LONG).show();
        Intent intent = new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM);
        intent.setData(Uri.parse("package:" + getPackageName()));
        try {
            startActivity(intent);
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    private void requestBatteryOptimizationExemptionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M
                || state().getBoolean("asked_battery", false)) {
            return;
        }

        PowerManager powerManager = (PowerManager) getSystemService(POWER_SERVICE);
        if (powerManager == null || powerManager.isIgnoringBatteryOptimizations(getPackageName())) {
            return;
        }

        state().edit().putBoolean("asked_battery", true).apply();
        Toast.makeText(this,
                "\u4e3a\u4e86\u66f4\u7a33\u5b9a\uff0c\u8bf7\u5141\u8bb8\u4e0d\u9650\u5236\u7535\u6c60",
                Toast.LENGTH_LONG).show();
        Intent intent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
        intent.setData(Uri.parse("package:" + getPackageName()));
        try {
            startActivity(intent);
        } catch (Exception ignored) {
        }
    }

    private boolean isRunning() {
        return state().getBoolean("running", false);
    }

    private void setRunning(boolean running) {
        state().edit().putBoolean("running", running).apply();
    }

    private SharedPreferences state() {
        return getSharedPreferences("timer_state", MODE_PRIVATE);
    }

    private void updateStatus(boolean running) {
        if (statusView == null) {
            return;
        }
        statusView.setText(running
                ? "\u72b6\u6001\uff1a\u8fd0\u884c\u4e2d"
                : "\u72b6\u6001\uff1a\u5df2\u505c\u6b62");
        statusView.setTextColor(running ? Color.rgb(22, 101, 52) : Color.rgb(100, 116, 139));
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
