package org.astravydra.operfile.desktop;

import javax.net.ssl.*;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.HexFormat;

public class Pairing {
    private final Path folder = Paths.get(System.getProperty("user.home"), ".operfile");
    private final Path phoneFile = folder.resolve("phone.txt");
    private String token;

    public synchronized String newQrContent() throws Exception {
        String password = password();
        String fingerprint = fingerprintOf(loadKeyStore(password).getCertificate("operfile"));
        byte[] randomBytes = new byte[16];
        new SecureRandom().nextBytes(randomBytes);
        token = HexFormat.of().withUpperCase().formatHex(randomBytes);
        return "OPERFILE1|" + fingerprint + "|" + token;
    }

    public synchronized void cancelToken() {
        token = null;
    }

    public synchronized boolean confirm(String receivedToken, String phoneFingerprint) throws IOException {
        if (token == null || !token.equals(receivedToken)) return false;
        Files.writeString(phoneFile, phoneFingerprint);
        token = null;
        return true;
    }

    public boolean isPaired(String fingerprint) throws IOException {
        return fingerprint.equals(readPhoneFingerprint());
    }

    public SSLServerSocket createServerSocket(int port) throws Exception {
        SSLServerSocket server = (SSLServerSocket) createContext()
                .getServerSocketFactory().createServerSocket(port);
        server.setNeedClientAuth(true);
        return server;
    }

    public SSLSocket createSocket() throws Exception {
        return (SSLSocket) createContext().getSocketFactory().createSocket();
    }

    public static String fingerprintOf(Certificate certificate) throws CertificateException {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(certificate.getEncoded());
            return HexFormat.of().withUpperCase().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new CertificateException(e);
        }
    }

    private String readPhoneFingerprint() throws IOException {
        return Files.exists(phoneFile) ? Files.readString(phoneFile).trim() : null;
    }

    private String password() {
        String password = System.getenv("OPERFILE_KEY_PASSWORD");
        if (password == null) throw new IllegalStateException("OPERFILE_KEY_PASSWORD belum diisi");
        return password;
    }

    private KeyStore loadKeyStore(String password) throws Exception {
        KeyStore keyStore = KeyStore.getInstance("PKCS12");
        try (InputStream input = Files.newInputStream(folder.resolve("laptop.p12"))) {
            keyStore.load(input, password.toCharArray());
        }
        return keyStore;
    }

    private SSLContext createContext() throws Exception {
        String password = password();
        KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(loadKeyStore(password), password.toCharArray());
        String phoneFingerprint = readPhoneFingerprint();

        X509TrustManager trust = new X509TrustManager() {
            @Override
            public void checkServerTrusted(X509Certificate[] chain, String type) throws CertificateException {
                if (phoneFingerprint == null || !phoneFingerprint.equals(fingerprintOf(chain[0]))) {
                    throw new CertificateException("HP tidak dikenal");
                }
            }
            @Override
            public void checkClientTrusted(X509Certificate[] chain, String type) {
                // diperiksa FileReceiver setelah handshake, supaya HP baru bisa pairing
            }
            @Override
            public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
            }
        };

        SSLContext context = SSLContext.getInstance("TLS");
        context.init(keys.getKeyManagers(), new TrustManager[]{trust}, null);
        return context;
    }
}
