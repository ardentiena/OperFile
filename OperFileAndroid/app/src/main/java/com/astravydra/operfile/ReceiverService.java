package com.astravydra.operfile;

import com.patrick.operfile.core.Protocol;

import android.app.*;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.IBinder;

import androidx.core.app.NotificationCompat;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.*;

public class ReceiverService extends Service implements FileReceiver.Listener {
    public interface Ui {
        void onStatus(String message);
        void onProgress(int percent);
        void onRunningChanged(boolean isRunning);
        void onFileStarted(String name, long size);
        void onApproval(String id, String description, String details);
        void onReceived(boolean hasFile, Uri single, String location, String summary);
    }

    private FileReceiver receiver;
    private static final String STOP = "stop", ACCEPT = "accept", REJECT = "reject";
    private static final int STATUS_ID = 1, REQUEST_ID = 2;
    private static volatile ReceiverService instance;
    private static volatile Ui ui;
    private static volatile String lastStatus = "Penerimaan mati";
    private static volatile int lastProgress = -1;
    private static volatile long lastFileSize;
    private static volatile Uri lastUri;
    private static volatile boolean hasFile;
    private static volatile String lastLocation;
    private static volatile String lastSummary;
    private static volatile String lastFileName = "";
    private volatile CompletableFuture<Boolean> pendingAnswer;
    private volatile String pendingId;
    private volatile String pendingText;
    private volatile String pendingDetails;

    public static void attach(Ui newUi) {
        ui = newUi;
        newUi.onStatus(lastStatus);
        newUi.onFileStarted(lastFileName, lastFileSize);
        newUi.onReceived(hasFile, lastUri, lastLocation, lastSummary);
        newUi.onProgress(lastProgress);
        newUi.onRunningChanged(instance != null);
        ReceiverService service = instance;
        if (service != null && service.pendingText != null) {
            newUi.onApproval(service.pendingId, service.pendingText, service.pendingDetails);
        }
    }

    public static void detach() {
        ui = null;
    }

    public static boolean isRunning() {
        return instance != null;
    }

    public static void cancelTransfer() {
        ReceiverService service = instance;
        if (service != null) new Thread(service.receiver::cancel).start();
    }

    public static void answer(String id, boolean isAccepted) {
        ReceiverService service = instance;
        if (service == null) return;
        CompletableFuture<Boolean> pending = service.pendingAnswer;
        if (pending != null && id.equals(service.pendingId)) pending.complete(isAccepted);
    }

    @Override
    public void onReceived(Uri single, String location, String summary) {
        lastSummary = summary;
        lastUri = single;
        lastLocation = location;
        hasFile = true;
        Ui current = ui;
        if (current != null) current.onReceived(true, single, location, summary);
    }

    @Override
    public void onFileStarted(String name, long size) {
        lastFileName = name;
        hasFile = false;
        lastFileSize = size;
        hasFile = false;
        Ui current = ui;
        if (current != null){
            current.onFileStarted(name, size);
            current.onReceived(false, null, null, null);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (action == null) {
            startReceiving();
        } else if (STOP.equals(action) || receiver == null) {
            stopSelf();
        } else {
            CompletableFuture<Boolean> answer = pendingAnswer;
            if (answer != null && Objects.equals(intent.getStringExtra("id"), pendingId)) {
                answer.complete(ACCEPT.equals(action));
            }
        }
        return START_NOT_STICKY;
    }

    private void startReceiving() {
        if (receiver != null) return;
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(
                "status", "Status penerimaan", NotificationManager.IMPORTANCE_LOW));
        manager.createNotificationChannel(new NotificationChannel(
                "incoming", "File masuk", NotificationManager.IMPORTANCE_HIGH));

        instance = this;
        startForeground(STATUS_ID, statusNotification("Memulai..."),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);

        receiver = new FileReceiver(this, new Pairing(this), this);
        new Thread(receiver).start();
        if (ui != null) ui.onRunningChanged(true);
    }

    private Notification statusNotification(String message) {
        return new NotificationCompat.Builder(this, "status")
                .setSmallIcon(R.drawable.ic_stat_operfile)
                .setColor(getColor(R.color.of_primary))
                .setContentTitle("OperFile")
                .setContentText(message)
                .setContentIntent(openAppIntent())
                .addAction(0, "Matikan", serviceIntent(STOP, ""))
                .setOngoing(true)
                .build();
    }

    private PendingIntent serviceIntent(String action, String id) {
        Intent intent = new Intent(this, ReceiverService.class).setAction(action).putExtra("id", id);
        return PendingIntent.getService(this, 0, intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private NotificationCompat.Action answerAction(String label, String action) {
        return new NotificationCompat.Action.Builder(0, label, serviceIntent(action, pendingId))
                .setAuthenticationRequired(true)
                .build();
    }

    private PendingIntent openAppIntent() {
        Intent intent = new Intent(this, MainActivity.class)
                .setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE);
    }

    @Override
    public boolean confirmFile(Protocol.FileInfo summary, List<Protocol.FileInfo> files)
            throws Exception {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (!manager.areNotificationsEnabled()) {
            onStatus("Izinkan notifikasi supaya bisa menerima file");
            return false;
        }
        CompletableFuture<Boolean> answer = new CompletableFuture<>();
        pendingId = UUID.randomUUID().toString();
        pendingAnswer = answer;
        String description = summary.fileName() + " ("
                + Protocol.formatSize(summary.sizeInBytes()) + ")";
        StringBuilder details = new StringBuilder();
        if (files.size() > 1) {
            for (Protocol.FileInfo file : files) {
                details.append(file.fileName())
                        .append(" (").append(Protocol.formatSize(file.sizeInBytes())).append(")\n");
            }
        }

        manager.notify(REQUEST_ID, new NotificationCompat.Builder(this, "incoming")
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("Terima file?")
                .setContentText(description)
                .setContentIntent(openAppIntent())
                .addAction(answerAction("Terima", ACCEPT))
                .addAction(answerAction("Tolak", REJECT))
                .setOngoing(true)
                .build());
        pendingDetails = details.toString();
        pendingText = description;
        if (ui != null) ui.onApproval(pendingId, pendingText, pendingDetails);
        try {
            boolean isAccepted = answer.get(60, TimeUnit.SECONDS);
            if (!isAccepted) onStatus("Anda menolak file masuk");
            return isAccepted;
        } catch (TimeoutException noAnswer) {
            onStatus("Permintaan file kedaluwarsa karena tidak dijawab");
            return false;
        } finally {
            manager.cancel(REQUEST_ID);
            pendingAnswer = null;
            pendingText = null;
            if (ui != null) ui.onApproval(null, null, null);
        }
    }

    @Override
    public void onStatus(String message) {
        if (instance != this) return;
        lastStatus = message;
        getSystemService(NotificationManager.class).notify(STATUS_ID, statusNotification(message));
        Ui current = ui;
        if (current != null) current.onStatus(message);
    }

    @Override
    public void onProgress(int percent) {
        lastProgress = percent;
        Ui current = ui;
        if (current != null) current.onProgress(percent);
    }

    @Override
    public void onDestroy() {
        instance = null;
        lastStatus = "Penerimaan mati";
        lastProgress = -1;
        if (pendingAnswer != null) pendingAnswer.complete(false);
        if (receiver != null) {
            FileReceiver stopping = receiver;
            new Thread(() -> {
                stopping.cancel();
                stopping.stop();
            }).start();
        }
        Ui current = ui;
        if (current != null) {
            current.onStatus(lastStatus);
            current.onProgress(-1);
            current.onRunningChanged(false);
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}