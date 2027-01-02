package com.astravydra.operfile;

import com.patrick.operfile.core.Protocol;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import java.io.*;
import java.net.InetSocketAddress;
import java.security.*;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.util.List;

import javax.net.ssl.*;

public class Pairing {
    private final Context context;
    private final LaptopStore laptopStore;
    public Pairing(Context context) {
        this.context = context.getApplicationContext();
        laptopStore = new LaptopStore(this.context);
    }
    public boolean isPaired() {
        return !laptopStore.list().isEmpty();
    }

    public List<LaptopStore.Laptop> laptops() {
        return laptopStore.list();
    }

    public void remove(String fingerprint) {
        laptopStore.remove(fingerprint);
    }

    public String[] parseQr(String content) {
        if (content == null || !content.matches(
                "OPERFILE1\\|[0-9A-F]{64}\\|[0-9A-F]{32}\\|[0-9.,]+")) return null;
        return content.split("\\|");
    }

    public String pair(String fingerprint, String token, String[] ips) throws Protocol.VersionMismatchException {
        for (String ip : ips) {
            try (SSLSocket socket = connect(ip, fingerprint)) {
                DataOutputStream output = new DataOutputStream(socket.getOutputStream());
                DataInputStream input = new DataInputStream(socket.getInputStream());
                Protocol.sendVersion(output, input);
                output.writeUTF("PAIR|" + token + "|" + android.os.Build.MODEL);
                output.flush();
                if (input.readBoolean()) {
                    String serverName = input.readUTF();
                    String name = nextName();
                    for (LaptopStore.Laptop saved : laptopStore.list()) {
                        if (saved.fingerprint().equals(fingerprint)
                                && !saved.name().matches("\\d+\\.\\d+\\.\\d+\\.\\d+.*")) name = saved.name();
                    }
                    for (LaptopStore.Laptop saved : laptopStore.list()) {
                        if (saved.fingerprint().equals(fingerprint)) name = saved.name();
                    }
                    laptopStore.save(new LaptopStore.Laptop(fingerprint, name, ip));
                    return ip;
                }
            } catch (Protocol.VersionMismatchException e){
                throw e;
            } catch (Exception e) {
                android.util.Log.w("OperFile", "Pairing gagal ke " + ip, e);
            }
        }
        return null;
    }

    private String nextName() {
        for (int number = 1; ; number++) {
            String name = String.format(java.util.Locale.ROOT, "Laptop %02d", number);
            if (laptopStore.list().stream().noneMatch(item -> item.name().equals(name))) return name;
        }
    }

    public synchronized void rename(String fingerprint, String newName) {
        for (LaptopStore.Laptop saved : laptopStore.list()) {
            if (saved.fingerprint().equals(fingerprint)) {
                laptopStore.save(new LaptopStore.Laptop(fingerprint, newName, saved.lastAddress()));
            }
        }
    }

    public synchronized void updateAddress(String fingerprint, String ip) {
        for (LaptopStore.Laptop saved : laptopStore.list()) {
            if (saved.fingerprint().equals(fingerprint)) {
                laptopStore.save(new LaptopStore.Laptop(fingerprint, saved.name(), ip));
            }
        }
    }

    public SSLSocket connect(String ip, String newFingerprint) throws Exception {
        SSLSocket socket = (SSLSocket) createContext(newFingerprint).getSocketFactory().createSocket();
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

    public synchronized void checkSender(X509Certificate certificate, String ip) throws Exception {
        String fingerprint = fingerprintOf(certificate);
        for (LaptopStore.Laptop laptop : laptopStore.list()) {
            if (laptop.fingerprint().equals(fingerprint)) {
                laptopStore.save(new LaptopStore.Laptop(fingerprint, laptop.name(), ip));
                return;
            }
        }
        throw new ErrorMessages.UserError("Laptop tak dikenal mencoba mengirim, sudah ditolak.");
    }
    public SSLServerSocket createServerSocket() throws Exception {
        SSLServerSocket server = (SSLServerSocket) createContext(null)
                .getServerSocketFactory().createServerSocket(5050);
        server.setNeedClientAuth(true);
        return server;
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

    private SSLContext createContext(String newFingerprint) throws Exception {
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
                String actual = fingerprintOf(chain[0]);
                boolean isTrusted = newFingerprint != null
                        ? newFingerprint.equals(actual)
                        : laptopStore.contains(actual);
                if (!isTrusted) throw new CertificateException("Laptop belum dipairing");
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
