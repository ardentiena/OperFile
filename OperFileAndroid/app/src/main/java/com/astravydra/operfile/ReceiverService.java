package com.astravydra.operfile;

import android.app.*;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.IBinder;

import androidx.core.app.NotificationCompat;

import java.util.UUID;
import java.util.concurrent.*;

public class ReceiverService extends Service implements FileReceiver.Listener {
    public interface Ui {
        void onStatus(String message);
        void onProgress(int percent);
        void onRunningChanged(boolean isRunning);
    }

    private static final String STOP = "stop", ACCEPT = "accept", REJECT = "reject";
    private static final int STATUS_ID = 1, REQUEST_ID = 2;

    private static volatile ReceiverService instance;
    private static volatile Ui ui;
    private static volatile String lastStatus = "Penerimaan mati";
    private static volatile int lastProgress = -1;

    private FileReceiver receiver;
    private volatile CompletableFuture<Boolean> pendingAnswer;
    private volatile String pendingId;

    public static void attach(Ui newUi) {
        ui = newUi;
        newUi.onStatus(lastStatus);
        newUi.onProgress(lastProgress);
        newUi.onRunningChanged(instance != null);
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

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (action == null) {
            startReceiving();
        } else if (STOP.equals(action) || receiver == null) {
            stopSelf();
        } else {
            CompletableFuture<Boolean> answer = pendingAnswer;
            if (answer != null && intent.getStringExtra("id").equals(pendingId)) {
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
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("OperFile")
                .setContentText(message)
                .setContentIntent(PendingIntent.getActivity(this, 0,
                        new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE))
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

    @Override
    public boolean confirmFile(Protocol.FileInfo fileInfo) throws Exception {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (!manager.areNotificationsEnabled()) {
            onStatus("Izinkan notifikasi supaya bisa menerima file");
            return false;
        }
        CompletableFuture<Boolean> answer = new CompletableFuture<>();
        pendingId = UUID.randomUUID().toString();
        pendingAnswer = answer;

        manager.notify(REQUEST_ID, new NotificationCompat.Builder(this, "incoming")
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("Terima file?")
                .setContentText(fileInfo.fileName() + " (" + fileInfo.sizeInBytes() + " byte)")
                .addAction(answerAction("Terima", ACCEPT))
                .addAction(answerAction("Tolak", REJECT))
                .setOngoing(true)
                .build());
        try {
            return answer.get(60, TimeUnit.SECONDS);
        } catch (TimeoutException noAnswer) {
            return false;
        } finally {
            manager.cancel(REQUEST_ID);
            pendingAnswer = null;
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
