package com.astravydra.operfile;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.*;

import androidx.core.app.NotificationCompat;

import com.patrick.operfile.core.TransferRate;

import java.util.ArrayList;
import java.util.List;

public class SendService extends Service {
    public interface Ui {
        void onStatus(String message);
        void onSendProgress(int percent);
        void onSendFileStarted(String name, long size);
        void onSent(String summary);
    }

    private static final String CANCEL = "cancel";
    private static final int SENDING_ID = 3, RESULT_ID = 4;
    private static volatile SendService instance;
    private static volatile Ui ui;
    private static volatile String lastStatus;
    private static volatile int lastProgress = -1;
    private static volatile long lastFileSize;
    private static volatile String lastFileName = "";
    private static volatile String lastSummary;

    private volatile FileSender sender;
    private PowerManager.WakeLock wakeLock;
    private TransferRate rate = new TransferRate();
    private long lastNotified;

    static void start(Context context, List<Uri> uris, boolean isFolder,
                      String fingerprint, String manualIp) {
        ClipData clip = ClipData.newRawUri("files", uris.get(0));
        for (int i = 1; i < uris.size(); i++) clip.addItem(new ClipData.Item(uris.get(i)));
        Intent intent = new Intent(context, SendService.class)
                .putExtra("folder", isFolder)
                .putExtra("fingerprint", fingerprint)
                .putExtra("ip", manualIp);
        intent.setClipData(clip);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | (isFolder ? Intent.FLAG_GRANT_PREFIX_URI_PERMISSION : 0));
        context.startForegroundService(intent);
    }

    static void attach(Ui newUi) {
        ui = newUi;
        if (instance == null) {
            if (lastSummary != null) newUi.onSent(lastSummary);
            newUi.onSendProgress(-1);
            return;
        }
        newUi.onStatus(lastStatus);
        newUi.onSendFileStarted(lastFileName, lastFileSize);
        newUi.onSendProgress(lastProgress);
    }

    static void detach() {
        ui = null;
    }

    static void cancel() {
        SendService service = instance;
        FileSender current = service == null ? null : service.sender;
        if (current != null) new Thread(current::cancel).start();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && CANCEL.equals(intent.getAction())) {
            cancel();
            if (sender == null) stopSelf();
            return START_NOT_STICKY;
        }
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(
                "sending", "Pengiriman", NotificationManager.IMPORTANCE_LOW));
        startForeground(SENDING_ID, notification("Menyiapkan...", 0, true),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);

        if (sender != null) {
            onStatus("Masih mengirim. File baru tidak dikirim, coba lagi setelah selesai.");
            return START_NOT_STICKY;
        }
        if (intent == null || intent.getClipData() == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        begin(intent);
        return START_NOT_STICKY;
    }

    private void begin(Intent intent) {
        List<Uri> uris = new ArrayList<>();
        ClipData clip = intent.getClipData();
        for (int i = 0; i < clip.getItemCount(); i++) uris.add(clip.getItemAt(i).getUri());

        Pairing pairing = new Pairing(this);
        String fingerprint = intent.getStringExtra("fingerprint");
        LaptopStore.Laptop laptop = pairing.laptops().stream()
                .filter(item -> item.fingerprint().equals(fingerprint))
                .findFirst().orElse(null);
        if (laptop == null) {
            onStatus("Pilih perangkat tujuan lagi. Laptop tidak ditemukan.");
            stopSelf();
            return;
        }
        boolean isFolder = intent.getBooleanExtra("folder", false);
        String manualIp = intent.getStringExtra("ip");

        instance = this;
        sender = new FileSender(this, pairing, this::onStatus, this::onProgress, this::onFileStarted,
                this::onSent);
        lastSummary = null;
        wakeLock = getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "OperFile:send");
        wakeLock.acquire(2 * 60 * 60 * 1000L);

        FileSender current = sender;
        new Thread(() -> {
            if (isFolder) current.sendFolder(uris.get(0), laptop, manualIp);
            else current.send(uris, laptop, manualIp);
            new Handler(Looper.getMainLooper()).post(this::finishSending);
        }).start();
    }

    private void onStatus(String message) {
        lastStatus = message;
        Ui current = ui;
        if (current != null) current.onStatus(message);
    }

    private void onSent(String summary) {
        lastSummary = summary;
        Ui current = ui;
        if (current != null) current.onSent(summary);
    }

    private void onFileStarted(String name, long size) {
        lastFileName = name;
        lastFileSize = size;
        rate = new TransferRate();
        Ui current = ui;
        if (current != null) current.onSendFileStarted(name, size);
    }

    private void onProgress(int percent) {
        lastProgress = percent;
        Ui current = ui;
        if (current != null) current.onSendProgress(percent);
        if (percent < 0) return;

        long now = SystemClock.elapsedRealtime();
        rate.add(lastFileSize / 100 * percent, now);
        if (now - lastNotified < 500) return;
        lastNotified = now;
        getSystemService(NotificationManager.class)
                .notify(SENDING_ID, notification(rate.describe(lastFileSize), percent, false));
    }

    private Notification notification(String text, int percent, boolean isIndeterminate) {
        PendingIntent cancelIntent = PendingIntent.getService(this, 1,
                new Intent(this, SendService.class).setAction(CANCEL),
                PendingIntent.FLAG_IMMUTABLE);
        return builder(text)
                .setProgress(100, percent, isIndeterminate)
                .addAction(0, "Batal", cancelIntent)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build();
    }

    private NotificationCompat.Builder builder(String text) {
        Intent open = new Intent(this, MainActivity.class)
                .setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return new NotificationCompat.Builder(this, "sending")
                .setSmallIcon(android.R.drawable.stat_sys_upload)
                .setColor(getColor(R.color.of_primary))
                .setContentTitle("OperFile")
                .setContentText(text)
                .setContentIntent(PendingIntent.getActivity(this, 0, open,
                        PendingIntent.FLAG_IMMUTABLE));
    }

    private void finishSending() {
        getSystemService(NotificationManager.class).notify(RESULT_ID,
                builder(lastStatus)
                        .setSmallIcon(android.R.drawable.stat_sys_upload_done)
                        .setAutoCancel(true)
                        .build());
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        cancel();
        instance = null;
        sender = null;
        lastProgress = -1;
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}