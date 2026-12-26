package com.astravydra.operfile;

import android.Manifest;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.widget.EditText;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.mlkit.vision.codescanner.GmsBarcodeScanning;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.CompletableFuture;

public class MainActivity extends AppCompatActivity implements FileReceiver.Listener {
    private TextView statusText;
    private EditText ipInput;
    private Pairing pairing;
    private LaptopFinder finder;
    private FileSender sender;
    private FileReceiver receiver;
    private volatile CompletableFuture<Boolean> pendingAnswer;

    private final ActivityResultLauncher<String> filePicker =
            registerForActivityResult(new ActivityResultContracts.GetContent(), fileUri -> {
                if (fileUri == null) return;
                String laptopIp = ipInput.getText().toString().trim();
                new Thread(() -> sender.send(fileUri, laptopIp)).start();
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.enableEdgeToEdge(getWindow());
        setContentView(R.layout.activity_main);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (view, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });

        statusText = findViewById(R.id.statusText);
        ipInput = findViewById(R.id.ipInput);
        pairing = new Pairing(this);
        finder = new LaptopFinder(this);
        sender = new FileSender(this, pairing, this::onStatus);
        receiver = new FileReceiver(this, pairing, this);

        findViewById(R.id.pickFileButton).setOnClickListener(view -> filePicker.launch("*/*"));
        findViewById(R.id.scanButton).setOnClickListener(view -> scanQr());
        findViewById(R.id.findButton).setOnClickListener(view -> {
            view.setEnabled(false);
            new Thread(() -> {
                findLaptops();
                runOnUiThread(() -> view.setEnabled(true));
            }).start();
        });
        findViewById(R.id.laptopsButton).setOnClickListener(view -> showSavedLaptops());

        if (Build.VERSION.SDK_INT >= 37
                && checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_LOCAL_NETWORK}, 1);
        }

        new Thread(receiver).start();
    }

    @Override
    public void onStatus(String message) {
        runOnUiThread(() -> statusText.setText(message));
    }

    @Override
    public boolean confirmFile(Protocol.FileInfo fileInfo) throws Exception {
        CompletableFuture<Boolean> answer = new CompletableFuture<>();
        pendingAnswer = answer;
        runOnUiThread(() -> {
            if (isDestroyed()) {
                answer.complete(false);
                return;
            }
            new AlertDialog.Builder(this)
                    .setMessage("Terima " + fileInfo.fileName() + " (" + fileInfo.sizeInBytes() + " byte)?")
                    .setPositiveButton("Terima", (dialog, which) -> answer.complete(true))
                    .setNegativeButton("Tolak", (dialog, which) -> answer.complete(false))
                    .setCancelable(false)
                    .show();
        });
        return answer.get();
    }

    private void scanQr() {
        GmsBarcodeScanning.getClient(this).startScan()
                .addOnSuccessListener(barcode -> {
                    String[] parts = pairing.parseQr(barcode.getRawValue());
                    if (parts == null) {
                        onStatus("Bukan QR OperFile");
                        return;
                    }
                    new Thread(() -> confirmPairing(parts)).start();
                })
                .addOnFailureListener(e -> onStatus("Scan gagal: " + e));
    }

    private void confirmPairing(String[] parts) {
        onStatus("Menghubungi laptop...");
        String ip = pairing.pair(parts[1], parts[2], parts[3].split(","));
        if (ip == null) {
            onStatus("Pairing belum terkonfirmasi, coba scan lagi");
            return;
        }
        onStatus("Pairing berhasil");
        runOnUiThread(() -> ipInput.setText(ip));
    }

    private void showSavedLaptops() {
        List<LaptopStore.Laptop> laptops = pairing.laptops();
        if (laptops.isEmpty()) {
            onStatus("Belum ada laptop tersimpan");
            return;
        }
        String[] labels = laptops.stream()
                .map(laptop -> laptop.name() + " (" + laptop.fingerprint().substring(0, 6) + ")")
                .toArray(String[]::new);

        new AlertDialog.Builder(this)
                .setTitle("Laptop tersimpan")
                .setItems(labels, (dialog, index) -> showLaptopActions(laptops.get(index)))
                .show();
    }

    private void showLaptopActions(LaptopStore.Laptop laptop) {
        new AlertDialog.Builder(this)
                .setTitle(laptop.name())
                .setMessage("Pakai laptop ini, atau hapus?")
                .setPositiveButton("Pakai", (dialog, which) -> ipInput.setText(laptop.lastAddress()))
                .setNegativeButton("Hapus", (dialog, which) -> new AlertDialog.Builder(this)
                        .setMessage("Hapus " + laptop.name() + "?")
                        .setPositiveButton("Hapus", (confirm, button) -> {
                            pairing.remove(laptop.fingerprint());
                            ipInput.setText("");
                            onStatus("Dihapus: " + laptop.name());
                        })
                        .setNegativeButton("Batal", null)
                        .show())
                .setNeutralButton("Batal", null)
                .show();
    }

    private void findLaptops() {
        onStatus("Mencari laptop...");
        try {
            Map<String, String> laptops = finder.find();
            runOnUiThread(() -> showLaptopList(laptops));
        } catch (IOException e) {
            onStatus("Pencarian gagal: " + e);
        }
    }

    private void showLaptopList(Map<String, String> laptops) {
        if (isDestroyed()) return;
        if (laptops.isEmpty()) {
            statusText.setText("Laptop tidak ditemukan");
            return;
        }
        List<String> addresses = new ArrayList<>(laptops.keySet());
        String[] labels = addresses.stream()
                .map(ip -> laptops.get(ip) + " (" + ip + ")")
                .toArray(String[]::new);

        new AlertDialog.Builder(this)
                .setTitle("Pilih laptop")
                .setItems(labels, (dialog, index) -> {
                    ipInput.setText(addresses.get(index));
                    statusText.setText("Dipilih: " + labels[index]);
                })
                .show();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (pendingAnswer != null) pendingAnswer.complete(false);
        receiver.stop();
    }
}