package com.astravydra.operfile;

import java.io.EOFException;
import java.io.IOException;
import java.net.BindException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLPeerUnverifiedException;

public class ErrorMessages {
    public static class UserError extends IOException {
        public UserError(String message) {
            super(message);
        }
    }

    public static String from(Exception error) {
        android.util.Log.w("OperFile", "OperFile error", error);

        if (error instanceof UserError) return error.getMessage();
        if (error instanceof SSLHandshakeException || error instanceof SSLPeerUnverifiedException) {
            return "Perangkat belum saling mengenal. Scan QR di laptop lagi.";
        }
        if (error instanceof SocketTimeoutException) {
            return "Laptop tidak merespons. Pastikan aplikasinya masih terbuka.";
        }
        if (error instanceof BindException) {
            return "OperFile mungkin sudah berjalan. Tutup aplikasi, lalu buka lagi.";
        }
        if (error instanceof EOFException || error instanceof SocketException
                || error instanceof SSLException) {
            return "Transfer terhenti. Mungkin dibatalkan di perangkat lain, atau jaringan terputus.";
        }
        if (error instanceof Protocol.CancelledException) {
            return "Dibatalkan oleh perangkat lain.";
        }
        return "Terjadi kesalahan. Coba lagi, dan cek ruang penyimpanan.";
    }
}
