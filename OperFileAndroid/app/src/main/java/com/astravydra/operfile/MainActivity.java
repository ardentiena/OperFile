package com.astravydra.operfile;

import android.os.Bundle;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import java.io.*;
import java.net.*;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;
import java.nio.file.Files;

import android.database.Cursor;
import android.provider.OpenableColumns;
import android.widget.EditText;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;

import android.content.Context;
import android.net.wifi.WifiManager;
import java.nio.charset.StandardCharsets;
import java.util.*;

import android.content.SharedPreferences;
import javax.net.ssl.*;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;

import com.google.mlkit.vision.codescanner.GmsBarcodeScanning;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.spec.ECGenParameterSpec;

import android.Manifest;
import android.content.pm.PackageManager;
import android.os.Build;

public class MainActivity extends AppCompatActivity {
    private TextView statusText;
    private volatile ServerSocket serverSocket;
    private volatile CompletableFuture<Boolean> pendingAnswer;
    private EditText ipInput;

    private final ActivityResultLauncher<String> filePicker =
            registerForActivityResult(new ActivityResultContracts.GetContent(), fileUri ->{
               if(fileUri == null) return;
               String laptopIp = ipInput.getText().toString().trim();
               new Thread(() -> sendToLaptop(fileUri, laptopIp)).start();
            });

    private void sendToLaptop(Uri fileUri, String laptopIp) {
        try {
            Path outgoingFolder = Files.createDirectories(getCacheDir().toPath().resolve("outgoing"));
            Path fileToSend = outgoingFolder.resolve(readDisplayName(fileUri));
            try {
                try (InputStream pickedFile = getContentResolver().openInputStream(fileUri)) {
                    Files.copy(pickedFile, fileToSend, StandardCopyOption.REPLACE_EXISTING);
                }
                try (Socket laptopSocket = connectToLaptop(laptopIp)) {
                    DataOutputStream networkOutput = new DataOutputStream(laptopSocket.getOutputStream());
                    DataInputStream networkInput = new DataInputStream(laptopSocket.getInputStream());

                    showStatus("Menunggu persetujuan laptop...");
                    Protocol.sendFileInfo(fileToSend, networkOutput);
                    if (!networkInput.readBoolean()) {
                        showStatus("Ditolak laptop");
                        return;
                    }
                    Protocol.sendFileContent(fileToSend, networkOutput);
                    if (networkInput.readBoolean()) showStatus("Terkirim");
                }
            } finally {
                Files.deleteIfExists(fileToSend);
            }
        } catch (Exception e) {
            showStatus("Gagal mengirim: " + e);
        }
    }

    private String readDisplayName(Uri fileUri) throws IOException{
        try(Cursor cursor = getContentResolver().query(
                fileUri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)){
            if(cursor == null || !cursor.moveToFirst()) throw new IOException("Nama file tidak terbaca");
            return Paths.get(cursor.getString(0)).getFileName().toString();
        }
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
        if (Build.VERSION.SDK_INT >= 37
                && checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_LOCAL_NETWORK}, 1);
        }
        new Thread(this::runReceiver).start();

        ipInput = findViewById(R.id.ipInput);
        findViewById(R.id.pickFileButton).setOnClickListener(view -> filePicker.launch("*/*"));
        
        findViewById(R.id.findButton).setOnClickListener(view -> {
            view.setEnabled(false);
            new Thread(() -> {
                findLaptops();
                runOnUiThread(() -> view.setEnabled(true));
            }).start();
        });

        findViewById(R.id.scanButton).setOnClickListener(view ->
                GmsBarcodeScanning.getClient(this).startScan()
                        .addOnSuccessListener(barcode -> {
                            String content = barcode.getRawValue();
                            if (content == null || !content.matches("OPERFILE1\\|[0-9A-F]{64}\\|[0-9A-F]{32}")) {
                                showStatus("Bukan QR OperFile");
                                return;
                            }
                            String[] parts = content.split("\\|");
                            getSharedPreferences("pairing", MODE_PRIVATE).edit()
                                    .putString("laptopFingerprint", parts[1]).apply();
                            new Thread(() -> confirmPairing(parts[2])).start();
                        })
                        .addOnFailureListener(e -> showStatus("Scan gagal: " + e)));
    }

    private Map<String, String> discoverLaptops() throws IOException {
        WifiManager wifi = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        WifiManager.MulticastLock lock = wifi.createMulticastLock("operfile");
        lock.acquire();

        Map<String, String> laptops = new LinkedHashMap<>();
        try (DatagramSocket socket = new DatagramSocket(5051)) {
            socket.setSoTimeout(1000);
            long stopTime = System.currentTimeMillis() + 6000;

            while (System.currentTimeMillis() < stopTime) {
                DatagramPacket packet = new DatagramPacket(new byte[512], 512);
                try {
                    socket.receive(packet);
                } catch (SocketTimeoutException noMessageYet) {
                    continue;
                }
                String[] parts = new String(packet.getData(), 0, packet.getLength(),
                        StandardCharsets.UTF_8).split("\\|");
                if (parts.length == 3 && parts[0].equals("OPERFILE")) {
                    laptops.put(packet.getAddress().getHostAddress(), parts[1]);
                }
            }
        } finally {
            lock.release();
        }
        return laptops;
    }

    private void confirmPairing(String token) {
        showStatus("Menghubungi laptop...");
        try {
            for (String ip : discoverLaptops().keySet()) {
                try (SSLSocket socket = connectToLaptop(ip)) {
                    DataOutputStream output = new DataOutputStream(socket.getOutputStream());
                    DataInputStream input = new DataInputStream(socket.getInputStream());
                    output.writeUTF("PAIR|" + token);
                    output.flush();
                    if (input.readBoolean()) {
                        showStatus("Pairing berhasil");
                        runOnUiThread(() -> ipInput.setText(ip));
                        return;
                    }
                } catch (Exception e) {
                    android.util.Log.w("OperFile", "Bukan laptop yang dipairing: " + ip, e);
                }
            }
            showStatus("Pairing belum terkonfirmasi, coba scan lagi");
        } catch (IOException e) {
            showStatus("Pairing gagal: " + e);
        }
    }

    private void findLaptops() {
        showStatus("Mencari laptop...");
        WifiManager wifi = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        WifiManager.MulticastLock lock = wifi.createMulticastLock("operfile");
        lock.acquire();

        Map<String, String> laptops = new LinkedHashMap<>();
        try (DatagramSocket socket = new DatagramSocket(5051)) {
            socket.setSoTimeout(1000);
            long stopTime = System.currentTimeMillis() + 6000;

            while (System.currentTimeMillis() < stopTime) {
                DatagramPacket packet = new DatagramPacket(new byte[512], 512);
                try {
                    socket.receive(packet);
                } catch (SocketTimeoutException noMessageYet) {
                    continue;
                }
                String[] parts = new String(packet.getData(), 0, packet.getLength(),
                        StandardCharsets.UTF_8).split("\\|");
                if (parts.length == 3 && parts[0].equals("OPERFILE")) {
                    laptops.put(packet.getAddress().getHostAddress(), parts[1]);
                }
            }
        } catch (IOException e) {
            showStatus("Pencarian gagal: " + e);
            return;
        } finally {
            lock.release();
        }
        runOnUiThread(() -> showLaptopList(laptops));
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

    private void saveToDownloads(Path receivedFile) throws IOException {
        ContentResolver resolver = getContentResolver();

        ContentValues fileDetails = new ContentValues();
        fileDetails.put(MediaStore.Downloads.DISPLAY_NAME, receivedFile.getFileName().toString());
        fileDetails.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/OperFile");
        fileDetails.put(MediaStore.Downloads.IS_PENDING, 1);

        Uri downloadUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, fileDetails);
        if (downloadUri == null) throw new IOException("Gagal membuat file di Download");

        try (OutputStream downloadOutput = resolver.openOutputStream(downloadUri)) {
            if (downloadOutput == null) throw new IOException("Gagal membuka file di Download");
            Files.copy(receivedFile, downloadOutput);
        } catch (IOException e) {
            resolver.delete(downloadUri, null, null);
            throw e;
        }

        ContentValues finishedState = new ContentValues();
        finishedState.put(MediaStore.Downloads.IS_PENDING, 0);
        resolver.update(downloadUri, finishedState, null, null);
    }

    private void runReceiver() {
        Path temporaryFolder = getCacheDir().toPath();

        try (SSLServerSocket server = (SSLServerSocket) createTlsContext()
                .getServerSocketFactory().createServerSocket(5050)) {
            server.setNeedClientAuth(true);
            serverSocket = server;
            showStatus("Menunggu di port 5050");
            new Thread(new PhoneAnnouncer(server)).start();

            while (!server.isClosed()) {
                try (Socket senderSocket = server.accept()) {
                    senderSocket.setSoTimeout(30_000);
                    DataInputStream networkInput = new DataInputStream(senderSocket.getInputStream());
                    DataOutputStream networkOutput = new DataOutputStream(senderSocket.getOutputStream());

                    Protocol.FileInfo fileInfo = Protocol.readFileInfo(networkInput);
                    boolean isAccepted = askUser(fileInfo);
                    networkOutput.writeBoolean(isAccepted);

                    if (isAccepted) {
                        Path temporaryFile = Protocol.receiveFileContent(networkInput, temporaryFolder, fileInfo);
                        try {
                            saveToDownloads(temporaryFile);
                        } finally {
                            Files.deleteIfExists(temporaryFile);
                        }
                        networkOutput.writeBoolean(true);
                        showStatus("Tersimpan di Download/OperFile: " + fileInfo.fileName());
                    } else {
                        showStatus("Ditolak");
                    }
                } catch (Exception e) {
                    if (!server.isClosed()) showStatus("Transfer gagal: " + e);
                }
            }
        } catch (Exception e) {
            showStatus("Tidak bisa membuka port: " + e);
        }
    }

    private boolean askUser(Protocol.FileInfo fileInfo) throws Exception {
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

    private void showStatus(String message) {
        runOnUiThread(() -> statusText.setText(message));
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (pendingAnswer != null) pendingAnswer.complete(false);
        try {
            if (serverSocket != null) serverSocket.close();
        } catch (IOException ignored) {
        }
    }

    private String fingerprintOf(X509Certificate certificate) throws CertificateException {
        try {
            StringBuilder result = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-256").digest(certificate.getEncoded())) {
                result.append(String.format("%02X", b));
            }
            return result.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new CertificateException(e);
        }
    }

    private SSLSocket connectToLaptop(String laptopIp) throws Exception {
        SSLSocket socket = (SSLSocket) createTlsContext().getSocketFactory().createSocket();
        try {
            socket.connect(new InetSocketAddress(laptopIp, 5050), 5_000);
            socket.setSoTimeout(10_000);
            socket.startHandshake();
            socket.setSoTimeout(0);
            return socket;
        } catch (Exception e) {
            socket.close();
            throw e;
        }
    }

    private boolean confirmFingerprint(String fingerprint) throws Exception {
        CompletableFuture<Boolean> answer = new CompletableFuture<>();
        runOnUiThread(() -> {
            if (isDestroyed()) {
                answer.complete(false);
                return;
            }
            new AlertDialog.Builder(this)
                    .setTitle("Sama dengan di laptop?")
                    .setMessage(fingerprint)
                    .setPositiveButton("Sama", (dialog, which) -> answer.complete(true))
                    .setNegativeButton("Beda", (dialog, which) -> answer.complete(false))
                    .setCancelable(false)
                    .show();
        });
        return answer.get();
    }

    private SSLContext createTlsContext() throws Exception {
        KeyStore keyStore = KeyStore.getInstance("AndroidKeyStore");
        keyStore.load(null);
        synchronized (MainActivity.class) {
            if (!keyStore.containsAlias("operfile_phone")) {
                KeyPairGenerator generator = KeyPairGenerator.getInstance(
                        KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore");
                generator.initialize(new KeyGenParameterSpec.Builder("operfile_phone", KeyProperties.PURPOSE_SIGN)
                        .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                        .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256,
                                KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512)
                        .build());
                generator.generateKeyPair();
            }
        }
        KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(keyStore, null);

        X509TrustManager onlyPairedLaptop = new X509TrustManager() {
            private void verify(X509Certificate[] chain) throws CertificateException {
                String saved = getSharedPreferences("pairing", MODE_PRIVATE)
                        .getString("laptopFingerprint", null);
                if (saved == null || !saved.equals(fingerprintOf(chain[0]))) {
                    throw new CertificateException("Laptop belum dipairing");
                }
            }
            @Override
            public void checkServerTrusted(X509Certificate[] chain, String type) throws CertificateException {
                verify(chain);
            }
            @Override
            public void checkClientTrusted(X509Certificate[] chain, String type) throws CertificateException {
                verify(chain);
            }
            @Override
            public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
            }
        };

        SSLContext context = SSLContext.getInstance("TLS");
        context.init(keys.getKeyManagers(), new TrustManager[]{onlyPairedLaptop}, null);
        return context;
    }
}