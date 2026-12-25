package com.astravydra.operfile;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import java.io.*;
import java.net.InetSocketAddress;
import java.security.*;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import javax.net.ssl.*;

public class Pairing {
    private final Context context;

    public Pairing(Context context) {
        this.context = context.getApplicationContext();
    }

    public boolean isPaired() {
        return savedFingerprint() != null;
    }

    /** Menyimpan sidik jari dari QR, lalu mengembalikan token. Null kalau QR salah. */
    public String[] saveFromQr(String content) {
        if (content != null) {
            String[] check = content.split("\\|");
            android.util.Log.d("OperFile", "Jumlah bagian: " + check.length
                    + (check.length == 4 ? ", alamat: " + check[3] : ""));
        }
        if (content == null
                || !content.matches("OPERFILE1\\|[0-9A-F]{64}\\|[0-9A-F]{32}\\|[0-9.,]+")) return null;
        String[] parts = content.split("\\|");
        context.getSharedPreferences("pairing", Context.MODE_PRIVATE).edit()
                .putString("laptopFingerprint", parts[1]).apply();
        return parts;
    }

    /** Mengirim token ke laptop. Mengembalikan IP yang menerimanya, atau null. */
    public String confirm(Iterable<String> laptopIps, String token) {
        for (String ip : laptopIps) {
            try (SSLSocket socket = connect(ip)) {
                DataOutputStream output = new DataOutputStream(socket.getOutputStream());
                DataInputStream input = new DataInputStream(socket.getInputStream());
                output.writeUTF("PAIR|" + token + "|" + android.os.Build.MODEL);
                output.flush();
                if (input.readBoolean()) return ip;
            } catch (Exception e) {
                android.util.Log.w("OperFile", "Bukan laptop yang dipairing: " + ip, e);
            }
        }
        return null;
    }

    public SSLSocket connect(String ip) throws Exception {
        SSLSocket socket = (SSLSocket) createContext().getSocketFactory().createSocket();
        try {
            socket.connect(new InetSocketAddress(ip, 5050), 5_000);
            socket.setSoTimeout(10_000);
            socket.startHandshake();
            socket.setSoTimeout(0);
            return socket;
        } catch (Exception e) {
            socket.close();
            throw e;
        }
    }

    public SSLServerSocket createServerSocket() throws Exception {
        SSLServerSocket server = (SSLServerSocket) createContext()
                .getServerSocketFactory().createServerSocket(5050);
        server.setNeedClientAuth(true);
        return server;
    }

    private String savedFingerprint() {
        return context.getSharedPreferences("pairing", Context.MODE_PRIVATE)
                .getString("laptopFingerprint", null);
    }

    private static String fingerprintOf(X509Certificate certificate) throws CertificateException {
        try {
            StringBuilder result = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-256").digest(certificate.getEncoded())) {
                result.append(String.format("%02X", b));
            }
            return result.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new CertificateException(e);
        }
    }

    private SSLContext createContext() throws Exception {
        KeyStore keyStore = KeyStore.getInstance("AndroidKeyStore");
        keyStore.load(null);
        synchronized (Pairing.class) {
            if (!keyStore.containsAlias("operfile_phone")) {
                KeyPairGenerator generator = KeyPairGenerator.getInstance(
                        KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore");
                generator.initialize(new KeyGenParameterSpec.Builder(
                        "operfile_phone", KeyProperties.PURPOSE_SIGN)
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
                String saved = savedFingerprint();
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

        SSLContext sslContext = SSLContext.getInstance("TLS");
        sslContext.init(keys.getKeyManagers(), new TrustManager[]{onlyPairedLaptop}, null);
        return sslContext;
    }
}
