package org.astravydra.operfile.desktop;

import com.patrick.operfile.core.Protocol;

import javax.net.ssl.SSLException;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLPeerUnverifiedException;
import java.io.EOFException;
import java.io.IOException;
import java.net.BindException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.file.AccessDeniedException;
import java.util.logging.Level;
import java.util.logging.Logger;

public class ErrorMessages {
    private static final Logger LOGGER = Logger.getLogger("OperFile");

    /** Error yang pesannya sudah ditulis untuk pengguna. */
    public static class UserError extends IOException {
        public UserError(String message) {
            super(message);
        }
    }

    public static String from(Exception error) {
        LOGGER.log(Level.WARNING, "OperFile error", error);

        if (error instanceof Protocol.VersionMismatchException) {
            return "Versi aplikasi berbeda. Perbarui OperFile di laptop dan HP.";
        }
        if (error instanceof Protocol.CancelledException) {
            return "Dibatalkan oleh perangkat lain.";
        }
        if (error instanceof UserError) return error.getMessage();
        if (error instanceof SSLHandshakeException || error instanceof SSLPeerUnverifiedException) {
            return "Perangkat belum saling mengenal. Lakukan pairing ulang dengan QR.";
        }
        if (error instanceof SocketTimeoutException) {
            return "Perangkat tidak merespons. Pastikan aplikasinya masih terbuka.";
        }
        if (error instanceof BindException) {
            return "OperFile mungkin sudah berjalan. Tutup yang lain, lalu buka lagi.";
        }
        if (error instanceof java.net.ConnectException || error instanceof java.net.NoRouteToHostException
                || error instanceof java.net.UnknownHostException) {
            return "Tidak bisa terhubung. Pastikan satu Wi-Fi dan aplikasi tujuan terbuka.";
        }
        String detail = String.valueOf(error.getMessage());
        if (detail.contains("ENOSPC") || detail.contains("No space left") || detail.contains("not enough space")) {
            return "Ruang penyimpanan penuh. Kosongkan ruang lalu coba lagi.";
        }
        if (error instanceof java.io.FileNotFoundException || error instanceof java.nio.file.NoSuchFileException) {
            return "File tidak ditemukan atau tidak bisa dibaca. Pilih file lagi.";
        }
        if (error instanceof EOFException || error instanceof SocketException
                || error instanceof SSLException) {
            return "Transfer terhenti. Mungkin dibatalkan di perangkat lain, atau jaringan terputus.";
        }
        if (error instanceof AccessDeniedException) {
            return "Tidak bisa menulis ke folder itu. Pilih folder lain.";
        }
        if (error instanceof IllegalStateException && detail.contains("OPERFILE_KEY_PASSWORD")) {
            return detail;
        }
        if (error.getClass() == IOException.class && error.getMessage() != null) {
            return "Gagal memproses file: " + error.getMessage();
        }
        return "Terjadi kesalahan tak terduga (" + error.getClass().getSimpleName() + "). Coba lagi.";
    }
}
