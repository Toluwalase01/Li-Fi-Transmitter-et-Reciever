package com.bb.morsetx;

import android.Manifest;
import android.content.pm.PackageManager;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.SeekBar;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.GridLayoutManager;

import com.bb.morsetx.databinding.ActivityMainBinding;
import com.google.android.material.tabs.TabLayout;

import java.util.ArrayList;
import java.util.List;

public class MainActivity extends AppCompatActivity {

    private static final int PERM_CAMERA = 100;

    private ActivityMainBinding b;
    private MorseEncoder encoder;
    private TorchController torch;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());

    private boolean transmitting = false;

    // ── Reference table data ──────────────────────────────────
    private static final String[] LETTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ".split("");
    private static final String[] NUMBERS = "0123456789".split("");
    private static final String[] LETTER_CODES = {
        ".-","-...","-.-.","-..",".","..-.","--.","....","...",".---","-.-",".-..","--",
        "-.","---",".--.","--.-",".-.","...","-","..-","...-",".--","-..-","-.--","--.."
    };
    private static final String[] NUMBER_CODES = {
        "-----",".----","..---","...--","....-",".....","-....","--...","---.","----."
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        b = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());

        encoder = new MorseEncoder(100);

        setupInput();
        setupSpeedSlider();
        setupButtons();
        setupTabs();
        requestCameraPermission();
    }

    // ── Permission ────────────────────────────────────────────
    private void requestCameraPermission() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED) {
            initTorch();
        } else {
            ActivityCompat.requestPermissions(this,
                    new String[]{Manifest.permission.CAMERA}, PERM_CAMERA);
        }
    }

    @Override
    public void onRequestPermissionsResult(int req, @NonNull String[] perms, @NonNull int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (req == PERM_CAMERA && res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) {
            initTorch();
        } else {
            setLog("⚠ Camera permission denied — torch unavailable");
            Toast.makeText(this, "Camera permission needed for torch", Toast.LENGTH_LONG).show();
        }
    }

    private void initTorch() {
        torch = new TorchController(this);
        if (!torch.isTorchSupported()) {
            setLog("⚠ No rear flash found on this device");
            return;
        }
        torch.setCallback(new TorchController.TorchCallback() {
            @Override public void onTorchStateChanged(boolean on) {
                uiHandler.post(() -> updateTorchIndicator(on));
            }
            @Override public void onCharStart(char c, String morse) {
                uiHandler.post(() -> {
                    b.tvCurChar.setText(String.valueOf(c));
                    b.tvCurMorse.setText(morse);
                    setLog("→ " + c + "  " + morse);
                });
            }
            @Override public void onProgress(int percent) {
                uiHandler.post(() -> b.progressBar.setProgress(percent));
            }
            @Override public void onComplete() {
                uiHandler.post(() -> onTransmitDone(false));
            }
            @Override public void onError(String message) {
                uiHandler.post(() -> {
                    setLog("✗ " + message);
                    onTransmitDone(true);
                });
            }
        });

        setLog("✓ Torch ready. Type a message and tap TRANSMIT.");
        updateTxButton();
    }

    // ── Input ─────────────────────────────────────────────────
    private void setupInput() {
        b.etMessage.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int st, int c, int a) {}
            @Override public void onTextChanged(CharSequence s, int st, int b2, int c) {}
            @Override public void afterTextChanged(Editable s) {
                // Filter: allow only A-Z, 0-9, space
                String raw = s.toString();
                String clean = raw.toUpperCase().replaceAll("[^A-Z0-9 ]", "");
                if (!raw.equals(clean)) {
                    b.etMessage.removeTextChangedListener(this);
                    b.etMessage.setText(clean);
                    b.etMessage.setSelection(clean.length());
                    b.etMessage.addTextChangedListener(this);
                }
                b.tvMorsePreview.setText(MorseEncoder.getPreview(clean));
                updateTxButton();
            }
        });
    }

    // ── Speed slider ──────────────────────────────────────────
    private void setupSpeedSlider() {
        b.seekDotSpeed.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int val, boolean user) {
                // Snap to multiples of 10
                int snapped = Math.round(val / 10f) * 10;
                encoder.setUnitMs(snapped);
                b.tvDotVal.setText(String.valueOf(snapped));
                int wpm = Math.round(1200f / snapped);
                b.tvWpm.setText(wpm + " WPM");
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        // Trigger once to set initial labels
        b.seekDotSpeed.setProgress(100);
    }

    // ── Buttons ───────────────────────────────────────────────
    private void setupButtons() {
        b.btnTransmit.setOnClickListener(v -> startTransmit());
        b.btnStop.setOnClickListener(v -> stopTransmit());
    }

    private void startTransmit() {
        if (torch == null || !torch.isTorchSupported()) {
            Toast.makeText(this, "Torch not available", Toast.LENGTH_SHORT).show();
            return;
        }
        String msg = b.etMessage.getText().toString().trim();
        if (msg.isEmpty()) return;

        transmitting = true;
        b.btnTransmit.setEnabled(false);
        b.btnStop.setEnabled(true);
        b.progressBar.setProgress(0);
        b.tvCurChar.setText("▶");
        b.tvCurMorse.setText("");
        setStatus("Transmitting...", true);
        setLog("Starting: " + msg);

        List<TorchPulse> pulses = encoder.encode(msg);
        torch.transmit(pulses);
    }

    private void stopTransmit() {
        if (torch != null) torch.stop();
        onTransmitDone(true);
    }

    private void onTransmitDone(boolean stopped) {
        transmitting = false;
        b.btnTransmit.setEnabled(true);
        b.btnStop.setEnabled(false);
        b.progressBar.setProgress(0);
        b.tvCurChar.setText(stopped ? "■" : "✓");
        b.tvCurMorse.setText("");
        updateTorchIndicator(false);
        if (stopped) {
            setStatus("Stopped", false);
            setLog("✗ Transmission stopped");
        } else {
            setStatus("Done", false);
            setLog("✓ Transmission complete");
        }
    }

    // ── Reference tabs ────────────────────────────────────────
    private void setupTabs() {
        b.tabLayout.addTab(b.tabLayout.newTab().setText("A–Z"));
        b.tabLayout.addTab(b.tabLayout.newTab().setText("0–9"));

        showLetterTable();

        b.tabLayout.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override public void onTabSelected(TabLayout.Tab tab) {
                if (tab.getPosition() == 0) showLetterTable();
                else showNumberTable();
            }
            @Override public void onTabUnselected(TabLayout.Tab tab) {}
            @Override public void onTabReselected(TabLayout.Tab tab) {}
        });
    }

    private void showLetterTable() {
        List<String[]> data = new ArrayList<>();
        for (int i = 0; i < LETTERS.length; i++) {
            data.add(new String[]{LETTERS[i], LETTER_CODES[i]});
        }
        setTable(data);
    }

    private void showNumberTable() {
        List<String[]> data = new ArrayList<>();
        for (int i = 0; i < NUMBERS.length; i++) {
            data.add(new String[]{NUMBERS[i], NUMBER_CODES[i]});
        }
        setTable(data);
    }

    private void setTable(List<String[]> data) {
        MorseAdapter adapter = new MorseAdapter(data, ch -> {
            String cur = b.etMessage.getText().toString();
            b.etMessage.setText(cur + ch);
            b.etMessage.setSelection(b.etMessage.getText().length());
        });
        b.rvMorse.setLayoutManager(new GridLayoutManager(this, 4));
        b.rvMorse.setAdapter(adapter);
    }

    // ── UI helpers ────────────────────────────────────────────
    private void updateTorchIndicator(boolean on) {
        if (on) {
            b.tvTorchFlash.setText("● TORCH ON");
            b.tvTorchFlash.setTextColor(0xFF8B6000);
            b.tvTorchFlash.setBackground(
                    ContextCompat.getDrawable(this, R.drawable.torch_on_bg));
            b.tvTorchStatus.setText("● TORCH ON");
            b.tvTorchStatus.setTextColor(0xFFF5A623);
        } else {
            b.tvTorchFlash.setText("● TORCH OFF");
            b.tvTorchFlash.setTextColor(0xFF7A7A9A);
            b.tvTorchFlash.setBackground(
                    ContextCompat.getDrawable(this, R.drawable.input_bg));
            b.tvTorchStatus.setText("● TORCH OFF");
            b.tvTorchStatus.setTextColor(0xFF7A7A9A);
        }
    }

    private void setStatus(String text, boolean active) {
        b.tvStatus.setText(text);
        b.tvStatus.setTextColor(active ? 0xFFF5A623 : 0xFF7A7A9A);
        b.statusDot.setBackgroundColor(active ? 0xFFF5A623 : 0xFF7A7A9A);
    }

    private void setLog(String msg) {
        b.tvLog.setText(msg);
    }

    private void updateTxButton() {
        String msg = b.etMessage.getText().toString().trim();
        b.btnTransmit.setEnabled(!transmitting && !msg.isEmpty()
                && torch != null && torch.isTorchSupported());
    }

    // ── Lifecycle ─────────────────────────────────────────────
    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (torch != null) torch.release();
    }

    @Override
    protected void onPause() {
        super.onPause();
        // Always stop transmission when app goes to background
        if (transmitting && torch != null) {
            torch.stop();
        }
    }
}
