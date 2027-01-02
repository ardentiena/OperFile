package com.patrick.operfile.core;

import java.util.Arrays;

/**
 * Jenis pesan status. Hanya awal pesan yang diperiksa, sehingga nama file atau
 * nama perangkat di dalam pesan tidak mengubah warnanya.
 */
public enum StatusKind {
    IDLE, BUSY, SUCCESS, WARNING, ERROR;

    public static StatusKind of(String message) {
        if (message.matches("(?s)[0-9]+ file (terkirim|tersimpan).*")
                || startsWithAny(message, "Pairing berhasil", "Dihapus:", "Nama diubah:")) return SUCCESS;
        if (startsWithAny(message, "Menghubungi ", "Menunggu persetujuan ", "Mencari ", "Mengirim ",
                "Menerima ", "Sedang pairing", "Menyiapkan")) return BUSY;
        if (startsWithAny(message, "Siap ", "Penerimaan mati", "Anda menolak")) return IDLE;
        if (startsWithAny(message, "Belum ", "Dibatalkan", "Masih mengirim", "Maksimal", "Folder kosong",
                "Hanya file", "Izinkan notifikasi", "Permintaan file", "Pilih perangkat", "Nama tidak boleh")) {
            return WARNING;
        }
        return ERROR;
    }

    /** Saran singkat di bawah pesan status. Kosong jika pesan utama sudah cukup jelas. */
    public static String hint(String message) {
        StatusKind kind = of(message);
        if (kind == BUSY) return "Mohon tunggu, jangan tutup aplikasi";
        if (kind == WARNING && message.startsWith("Dibatalkan")) return "Transfer tidak dilanjutkan";
        if (kind != ERROR) return "";
        if (startsWithAny(message, "Ditolak atau")) return "Kirim ulang, lalu pilih Terima di perangkat tujuan";
        if (startsWithAny(message, "Ruang ", "Ditolak. Ruang")) {
            return "Kosongkan ruang penyimpanan, lalu coba lagi";
        }
        if (startsWithAny(message, "Tidak bisa menjangkau", "Tidak bisa terhubung", "Transfer terhenti",
                "Koneksi terputus")) return "Pastikan HP dan laptop terhubung ke Wi-Fi yang sama";
        return "Silakan coba lagi";
    }

    private static boolean startsWithAny(String message, String... prefixes) {
        return Arrays.stream(prefixes).anyMatch(message::startsWith);
    }
}
