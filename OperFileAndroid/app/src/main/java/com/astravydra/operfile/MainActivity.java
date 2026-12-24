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
                try (Socket laptopSocket = new Socket()) {
                    laptopSocket.connect(new InetSocketAddress(laptopIp, 5050), 5_000);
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
        new Thread(this::runReceiver).start();

        ipInput = findViewById(R.id.ipInput);
        findViewById(R.id.pickFileButton).setOnClickListener(view -> filePicker.launch("*/*"));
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

        try (ServerSocket server = new ServerSocket(5050)) {
            serverSocket = server;
            showStatus("Menunggu di port 5050");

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
        } catch (IOException e) {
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
}