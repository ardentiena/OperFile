package com.astravydra.operfile;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.patrick.operfile.core.Protocol;

import android.Manifest;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.IntentCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.mlkit.vision.codescanner.GmsBarcodeScanning;
import com.patrick.operfile.core.TransferRate;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.*;

public class MainActivity extends AppCompatActivity implements ReceiverService.Ui, SendService.Ui {
    private static class Meter {
        long size;
        TransferRate rate = new TransferRate();
        boolean isDone;
    }

    private TextView statusText;
    private EditText ipInput;
    private Pairing pairing;
    private String selectedFingerprint;
    private AlertDialog approvalDialog;
    private boolean isIpVisible;
    private final Meter sendMeter = new Meter();
    private final Meter receiveMeter = new Meter();
    private final ActivityResultLauncher<String> filePicker =
            registerForActivityResult(new ActivityResultContracts.GetMultipleContents(), uris -> {
                if (uris.isEmpty()) return;
                String manualIp = ipInput.getText().toString().trim();
                SendService.start(this, uris, false, selectedFingerprint, manualIp);
            });
    private final ActivityResultLauncher<android.net.Uri> folderPicker =
            registerForActivityResult(new ActivityResultContracts.OpenDocumentTree(), tree -> {
                if (tree == null) return;
                String manualIp = ipInput.getText().toString().trim();
                SendService.start(this, List.of(tree), true, selectedFingerprint, manualIp);
            });

    @Override
    public void onFileStarted(String name, long size) {
        startMeter(receiveMeter, name, size);
    }

    @Override
    public void onSendFileStarted(String name, long size) {
        startMeter(sendMeter, name, size);
    }

    @Override
    public void onSent(String summary) {
        runOnUiThread(() -> showDone(sendMeter, summary));
    }

    private void startMeter(Meter meter, String name, long size) {
        runOnUiThread(() -> {
            meter.size = size;
            meter.rate = new TransferRate();
            showActive(meter, name);
        });
    }

    private void showActive(Meter meter, String name) {
        meter.isDone = false;
        boolean isSend = meter == sendMeter;
        ((TextView) findViewById(isSend ? R.id.sendFileName : R.id.receiveFileName)).setText(name);
        ((TextView) findViewById(isSend ? R.id.sendRateText : R.id.receiveRateText)).setText("");
        setCardMode(isSend, android.view.View.VISIBLE);
        if (!isSend) {
            findViewById(R.id.openButton).setVisibility(android.view.View.GONE);
            findViewById(R.id.locationButton).setVisibility(android.view.View.GONE);
        }
    }

    private void showDone(Meter meter, String summary) {
        meter.isDone = true;
        boolean isSend = meter == sendMeter;
        ((TextView) findViewById(isSend ? R.id.sendFileName : R.id.receiveFileName)).setText(summary);
        ((TextView) findViewById(isSend ? R.id.sendTitle : R.id.receiveTitle))
                .setText(isSend ? "✓ Terkirim" : "✓ Diterima");
        setCardMode(isSend, android.view.View.GONE);
        findViewById(isSend ? R.id.sendProgressBox : R.id.receiveProgressBox)
                .setVisibility(android.view.View.VISIBLE);
    }

    private void setCardMode(boolean isSend, int visibility) {
        findViewById(isSend ? R.id.sendProgressBar : R.id.receiveProgressBar).setVisibility(visibility);
        findViewById(isSend ? R.id.sendCancelButton : R.id.receiveCancelButton).setVisibility(visibility);
        findViewById(isSend ? R.id.sendRateText : R.id.receiveRateText).setVisibility(visibility);
        if (visibility == android.view.View.VISIBLE) {
            ((TextView) findViewById(isSend ? R.id.sendTitle : R.id.receiveTitle))
                    .setText(isSend ? "↑ Mengirim" : "↓ Menerima");
        }
    }

    private void showRate(int percent, Meter meter, int textId) {
        runOnUiThread(() -> {
            if (percent < 0 || meter.size <= 0) return;
            meter.rate.add(meter.size / 100 * percent, android.os.SystemClock.elapsedRealtime());
            ((TextView) findViewById(textId)).setText(percent + "% • " + meter.rate.describe(meter.size));
        });
    }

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

        if (savedInstanceState != null) selectedFingerprint = savedInstanceState.getString("selected");

        findViewById(R.id.scanButton).setOnClickListener(view -> scanQr());
        findViewById(R.id.sendButton).setOnClickListener(view -> chooseLaptop("Kirim ke", laptop -> {
            selectedFingerprint = laptop.fingerprint();
            filePicker.launch("*/*");
        }));
        findViewById(R.id.laptopsButton).setOnClickListener(view ->
                chooseLaptop("Laptop tersimpan", this::showLaptopActions));
        findViewById(R.id.advancedButton).setOnClickListener(view -> ipInput.setVisibility(
                ipInput.getVisibility() == android.view.View.GONE
                        ? android.view.View.VISIBLE : android.view.View.GONE));
        findViewById(R.id.ipToggle).setOnClickListener(view -> {
            isIpVisible = !isIpVisible;
            showIp();
        });
        findViewById(R.id.sendCancelButton).setOnClickListener(view -> SendService.cancel());
        findViewById(R.id.receiveCancelButton).setOnClickListener(view ->
                ReceiverService.cancelTransfer());
        findViewById(R.id.sendFolderButton).setOnClickListener(view -> chooseLaptop("Kirim ke", laptop -> {
            selectedFingerprint = laptop.fingerprint();
            folderPicker.launch(null);
        }));

        java.util.List<String> permissions = new java.util.ArrayList<>();
        if (Build.VERSION.SDK_INT >= 33) permissions.add(Manifest.permission.POST_NOTIFICATIONS);
        if (Build.VERSION.SDK_INT >= 37) permissions.add(Manifest.permission.ACCESS_LOCAL_NETWORK);
        if (!permissions.isEmpty()) requestPermissions(permissions.toArray(new String[0]), 1);

        findViewById(R.id.receiveButton).setOnClickListener(view -> {
            Intent service = new Intent(this, ReceiverService.class);
            if (ReceiverService.isRunning()) stopService(service);
            else startForegroundService(service);
        });
        if (savedInstanceState == null) {
            startForegroundService(new Intent(this, ReceiverService.class));
        }

        if(savedInstanceState == null) handleShare(getIntent());
    }

    @Override
    public void onStatus(String message) {
        runOnUiThread(() -> {
            statusText.setText(message);
            styleStatus(message);
        });
    }

    private void styleStatus(String message) {
        String text = message == null ? "" : message.toLowerCase();
        boolean isError = !text.contains("tidak cukup") && containsAny(text, "tidak bisa",
                "tidak merespons", "gagal", "ditolak", "terputus", "terhenti", "kesalahan",
                "versi aplikasi", "saling mengenal", "dikenal", "tidak didukung", "bukan qr");
        boolean isWarning = !isError && containsAny(text, "tidak cukup", "belum", "dibatalkan",
                "masih mengirim", "sedang pairing", "maksimal", "folder kosong", "hanya file");

        int icon = isError ? R.drawable.ic_cross : isWarning ? R.drawable.ic_alert : R.drawable.ic_check;
        int color = isError ? R.color.of_danger : isWarning ? R.color.of_warning : R.color.of_success;
        int background = isError ? R.color.of_danger_bg
                : isWarning ? R.color.of_warning_bg : R.color.of_success_bg;

        android.widget.ImageView image = findViewById(R.id.statusIcon);
        image.setImageResource(icon);
        image.setImageTintList(android.content.res.ColorStateList.valueOf(getColor(color)));
        ((com.google.android.material.card.MaterialCardView) findViewById(R.id.statusCard))
                .setCardBackgroundColor(getColor(background));
    }

    private boolean containsAny(String text, String... words) {
        return Arrays.stream(words).anyMatch(text::contains);
    }

    @Override
    protected void onStart() {
        super.onStart();
        ReceiverService.attach(this);
        SendService.attach(this);
        showIp();
    }

    private void showIp() {
        ((TextView) findViewById(R.id.ipText))
                .setText("IP HP: " + (isIpVisible ? localIp() : "•••.•••.•••.•••"));
        ((android.widget.ImageButton) findViewById(R.id.ipToggle))
                .setImageResource(isIpVisible ? R.drawable.ic_eye_off : R.drawable.ic_eye);
    }

    private String localIp() {
        try {
            for (NetworkInterface net : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!net.getName().startsWith("wlan")) continue;
                for (InetAddress address : Collections.list(net.getInetAddresses())) {
                    if (address instanceof Inet4Address) return address.getHostAddress();
                }
            }
        } catch (SocketException e) {
            return "tidak tersedia";
        }
        return "tidak tersambung";
    }

    @Override
    protected void onStop() {
        if(approvalDialog != null) approvalDialog.dismiss();
        ReceiverService.detach();
        SendService.detach();
        super.onStop();
    }

    @Override
    public void onRunningChanged(boolean isRunning) {
        runOnUiThread(() -> {
            ((TextView) findViewById(R.id.receiveButton))
                    .setText(isRunning ? "Matikan Penerimaan" : "Nyalakan Penerimaan");
            ((TextView) findViewById(R.id.receiverTitle))
                    .setText(isRunning ? "Penerimaan Aktif" : "Penerimaan Mati");
            findViewById(R.id.receiverDot).setBackgroundTintList(android.content.res.ColorStateList
                    .valueOf(getColor(isRunning ? R.color.of_success : R.color.of_danger)));
        });
    }

    @Override
    public void onApproval(String id, String description, String details) {
        runOnUiThread(() -> {
            if (approvalDialog != null) approvalDialog.dismiss();
            approvalDialog = null;
            if (id == null || isDestroyed()) return;
            AlertDialog.Builder builder = new MaterialAlertDialogBuilder(this)
                    .setTitle("Terima file?")
                    .setMessage(description)
                    .setPositiveButton("Terima", (dialog, which) -> ReceiverService.answer(id, true))
                    .setNegativeButton("Tolak", (dialog, which) -> ReceiverService.answer(id, false))
                    .setCancelable(false);
            if (!details.isEmpty()) builder.setView(detailsView(details));
            approvalDialog = builder.show();
        });
    }

    @Override
    public void onReceived(boolean hasFile, android.net.Uri single, String location, String summary) {
        runOnUiThread(() -> {
            if (hasFile) showDone(receiveMeter, summary);
            android.view.View open = findViewById(R.id.openButton);
            android.view.View folder = findViewById(R.id.locationButton);
            open.setVisibility(hasFile && single != null ? android.view.View.VISIBLE : android.view.View.GONE);
            folder.setVisibility(hasFile ? android.view.View.VISIBLE : android.view.View.GONE);
            open.setOnClickListener(view -> tryOpen(new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(single, getContentResolver().getType(single))
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)));
            folder.setOnClickListener(view -> tryOpen(new Intent(Intent.ACTION_VIEW).setDataAndType(
                    android.provider.DocumentsContract.buildDocumentUri(
                            "com.android.externalstorage.documents", "primary:" + location),
                    android.provider.DocumentsContract.Document.MIME_TYPE_DIR)));
        });
    }

    private void tryOpen(Intent intent) {
        try {
            startActivity(intent);
        } catch (android.content.ActivityNotFoundException | SecurityException e) {
            startActivity(new Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS));
        }
    }

    private android.view.View detailsView(String details) {
        int padding = (int) (24 * getResources().getDisplayMetrics().density);
        int height = (int) (250 * getResources().getDisplayMetrics().density);

        TextView list = new TextView(this);
        list.setText(details);
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(list);
        scroll.setVisibility(android.view.View.GONE);

        TextView toggle = new TextView(this);
        toggle.setText("Lihat detail ▾");
        toggle.setPadding(0, padding / 2, 0, padding / 2);
        toggle.setOnClickListener(view -> {
            boolean isHidden = scroll.getVisibility() == android.view.View.GONE;
            scroll.setVisibility(isHidden ? android.view.View.VISIBLE : android.view.View.GONE);
            toggle.setText(isHidden ? "Sembunyikan detail ▴" : "Lihat detail ▾");
        });

        android.widget.LinearLayout layout = new android.widget.LinearLayout(this);
        layout.setOrientation(android.widget.LinearLayout.VERTICAL);
        layout.setPadding(padding, 0, padding, 0);
        layout.addView(toggle);
        layout.addView(scroll, new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, height));
        return layout;
    }

    @Override
    public void onProgress(int percent) {
        showProgress(percent, R.id.receiveProgressBox, R.id.receiveProgressBar);
        showRate(percent, receiveMeter, R.id.receiveRateText);
    }

    @Override
    public void onSendProgress(int percent) {
        showProgress(percent, R.id.sendProgressBox, R.id.sendProgressBar);
        showRate(percent, sendMeter, R.id.sendRateText);
    }

    private void showProgress(int percent, int boxId, int barId) {
        runOnUiThread(() -> {
            Meter meter = boxId == R.id.sendProgressBox ? sendMeter : receiveMeter;
            if (percent == -1) {
                if (!meter.isDone) findViewById(boxId).setVisibility(android.view.View.GONE);
                return;
            }
            if (meter.isDone) showActive(meter, "");
            findViewById(boxId).setVisibility(android.view.View.VISIBLE);
            ProgressBar bar = findViewById(barId);
            bar.setIndeterminate(percent == -2);
            if (percent >= 0) {
                int shown = (int) Math.round(100 * Math.pow(percent / 100.0, 1.5));
                bar.setProgress(shown, true);
            }
        });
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
                .addOnFailureListener(e -> onStatus(ErrorMessages.from(e)));
    }

    private void confirmPairing(String[] parts) {
        runOnUiThread(() -> setPairingBusy(true));
        onStatus("Sedang pairing, jangan tutup QR di laptop...");
        try {
            String ip = pairing.pair(parts[1], parts[2], parts[3].split(","));
            onStatus(ip == null ? "Pairing belum terkonfirmasi, coba scan lagi" : "Pairing berhasil");
        } catch (Protocol.VersionMismatchException e) {
            onStatus(ErrorMessages.from(e));
        } finally {
            runOnUiThread(() -> setPairingBusy(false));
        }
    }

    private void setPairingBusy(boolean isBusy) {
        int visibility = isBusy ? android.view.View.VISIBLE : android.view.View.GONE;
        findViewById(R.id.pairingSpinner).setVisibility(visibility);
        findViewById(R.id.pairingText).setVisibility(visibility);
        findViewById(R.id.scanButton).setEnabled(!isBusy);
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("selected", selectedFingerprint);
    }

    private void chooseLaptop(String title, java.util.function.Consumer<LaptopStore.Laptop> onChosen) {
        List<LaptopStore.Laptop> laptops = pairing.laptops();
        if (laptops.isEmpty()) {
            onStatus("Belum ada laptop. Scan QR dulu.");
            return;
        }
        String[] names = laptops.stream().map(LaptopStore.Laptop::name).toArray(String[]::new);
        new MaterialAlertDialogBuilder(this)
                .setTitle(title)
                .setItems(names, (dialog, index) -> onChosen.accept(laptops.get(index)))
                .show();
    }

    private void showLaptopActions(LaptopStore.Laptop laptop) {
        new MaterialAlertDialogBuilder(this)
                .setTitle(laptop.name())
                .setMessage("IP terakhir: " + laptop.lastAddress()
                        + "\nID: " + laptop.fingerprint().substring(0, 6))
                .setPositiveButton("Ubah Nama", (dialog, which) -> showRename(laptop))
                .setNegativeButton("Hapus", (dialog, which) -> new MaterialAlertDialogBuilder(this)
                        .setMessage("Hapus " + laptop.name() + "?")
                        .setPositiveButton("Hapus", (confirm, button) -> {
                            pairing.remove(laptop.fingerprint());
                            onStatus("Dihapus: " + laptop.name());
                        })
                        .setNegativeButton("Batal", null)
                        .show())
                .setNeutralButton("Tutup", null)
                .show();
    }

    private void showRename(LaptopStore.Laptop laptop) {
        EditText nameInput = new EditText(this);
        nameInput.setSingleLine();
        nameInput.setText(laptop.name());
        new MaterialAlertDialogBuilder(this)
                .setTitle("Nama baru")
                .setView(nameInput)
                .setPositiveButton("Simpan", (dialog, which) -> {
                    String newName = nameInput.getText().toString().trim();
                    if (newName.isEmpty()) {
                        onStatus("Nama tidak boleh kosong");
                        return;
                    }
                    pairing.rename(laptop.fingerprint(), newName);
                    onStatus("Nama diubah: " + newName);
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private void handleShare(Intent intent) {
        String action = intent.getAction();
        List<android.net.Uri> shared = new ArrayList<>();
        if (Intent.ACTION_SEND.equals(action)) {
            android.net.Uri uri = IntentCompat.getParcelableExtra(
                    intent, Intent.EXTRA_STREAM, android.net.Uri.class);
            if (uri != null) shared.add(uri);
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(action)) {
            List<android.net.Uri> uris = IntentCompat.getParcelableArrayListExtra(
                    intent, Intent.EXTRA_STREAM, android.net.Uri.class);
            if (uris != null) shared.addAll(uris);
        } else {
            return;
        }
        shared.removeIf(uri -> uri == null || !"content".equals(uri.getScheme()));
        if (shared.isEmpty()) {
            onStatus("Hanya file yang bisa dikirim");
            return;
        }
        chooseLaptop("Kirim " + shared.size() + " file ke", laptop ->
                SendService.start(this, shared, false, laptop.fingerprint(),
                        ipInput.getText().toString().trim()));
    }
}