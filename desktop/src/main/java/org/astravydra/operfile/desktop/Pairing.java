package org.astravydra.operfile.desktop;

import javax.net.ssl.*;
import java.io.*;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.nio.file.*;
import java.security.*;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.*;

public class Pairing {
    private final Path folder = Paths.get(System.getProperty("user.home"), ".operfile");
    private final DeviceStore store = new DeviceStore(folder.resolve("devices.properties"));
    private String token;
    private long tokenExpiresAt;

    static final Duration TOKEN_LIFETIME = Duration.ofMinutes(1);

    public synchronized String newQrContent() throws Exception {
        String password = password();
        String fingerprint = fingerprintOf(loadKeyStore(password).getCertificate("operfile"));
        byte[] randomBytes = new byte[16];
        new SecureRandom().nextBytes(randomBytes);
        token = HexFormat.of().withUpperCase().formatHex(randomBytes);
        tokenExpiresAt = System.nanoTime() + TOKEN_LIFETIME.toNanos();
        System.out.println("Alamat di QR: [" + localAddresses() + "]");
        return "OPERFILE1|" + fingerprint + "|" + token + "|" + localAddresses();
    }

    private String localAddresses() throws SocketException {
        List<String> addresses = new ArrayList<>();
        for (NetworkInterface network : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            if (!network.isUp() || network.isLoopback()) continue;
            for (InetAddress address : Collections.list(network.getInetAddresses())) {
                if (address instanceof Inet4Address && address.isSiteLocalAddress()) {
                    addresses.add(address.getHostAddress());
                }
            }
        }
        return String.join(",", addresses);
    }

    public synchronized void cancelToken() {
        token = null;
    }

    public synchronized boolean confirm(String receivedToken, DeviceStore.Device device) throws IOException {
        boolean isExpired = System.nanoTime() - tokenExpiresAt > 0;
        if (token == null || isExpired || !token.equals(receivedToken)) return false;
        String name = store.find(device.fingerprint()).map(DeviceStore.Device::name)
                .filter(saved -> !saved.matches("\\d+\\.\\d+\\.\\d+\\.\\d+.*"))
                .orElse(null);
        for (int number = 1; name == null; number++) {
            String candidate = String.format(Locale.ROOT, "Phone %02d", number);
            if (store.list().stream().noneMatch(item -> item.name().equals(candidate))) name = candidate;
        }
        store.save(new DeviceStore.Device(device.fingerprint(), name, device.lastAddress()));
        token = null;
        return true;
    }

    public synchronized void rename(String fingerprint, String newName) throws IOException {
        Optional<DeviceStore.Device> saved = store.find(fingerprint);
        if (saved.isPresent()) {
            store.save(new DeviceStore.Device(fingerprint, newName, saved.get().lastAddress()));
        }
    }

    public boolean isPaired(String fingerprint) throws IOException {
        return store.find(fingerprint).isPresent();
    }

    public synchronized void updateAddress(String fingerprint, String address) throws IOException {
        Optional<DeviceStore.Device> saved = store.find(fingerprint);
        if (saved.isPresent()) {
            store.save(new DeviceStore.Device(fingerprint, saved.get().name(), address));
        }
    }

    public SSLServerSocket createServerSocket(int port) throws Exception {
        SSLServerSocket server = (SSLServerSocket) createContext(null)
                .getServerSocketFactory().createServerSocket(port);
        server.setNeedClientAuth(true);
        return server;
    }

    public SSLSocket createSocket(String fingerprint) throws Exception {
        return (SSLSocket) createContext(fingerprint).getSocketFactory().createSocket();
    }

    public static String fingerprintOf(Certificate certificate) throws CertificateException {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(certificate.getEncoded());
            return HexFormat.of().withUpperCase().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new CertificateException(e);
        }
    }

    private synchronized String password() throws Exception {
        Path keyFile = folder.resolve("laptop.p12");
        Path passwordFile = folder.resolve("key.password");
        if (Files.exists(keyFile)) {
            if (Files.exists(passwordFile)) return Files.readString(passwordFile).trim();
            String configured = System.getenv("OPERFILE_KEY_PASSWORD");
            if (configured != null) return configured;
            throw new IllegalStateException("Password kunci lama tidak ditemukan. Isi OPERFILE_KEY_PASSWORD");
        }
        Files.createDirectories(folder);
        byte[] random = new byte[32];
        new SecureRandom().nextBytes(random);
        String generated = HexFormat.of().formatHex(random);
        Files.writeString(passwordFile, generated);
        createKey(keyFile, generated);
        return generated;
    }

    private void createKey(Path keyFile, String password) throws Exception {
        ProcessBuilder builder = new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                "-genkeypair", "-alias", "operfile",
                "-keyalg", "EC", "-groupname", "secp256r1",
                "-validity", "3650", "-dname", "CN=OperFile Laptop",
                "-storetype", "PKCS12", "-keystore", keyFile.toString(),
                "-storepass:env", "OPERFILE_NEW_PASSWORD");
        builder.environment().put("OPERFILE_NEW_PASSWORD", password);
        builder.redirectErrorStream(true);
        Process process = builder.start();
        String output = new String(process.getInputStream().readAllBytes());
        if (process.waitFor() != 0) throw new IOException("Gagal membuat kunci: " + output);
    }

    private KeyStore loadKeyStore(String password) throws Exception {
        KeyStore keyStore = KeyStore.getInstance("PKCS12");
        try (InputStream input = Files.newInputStream(folder.resolve("laptop.p12"))) {
            keyStore.load(input, password.toCharArray());
        }
        return keyStore;
    }

    private SSLContext createContext(String expected) throws Exception {
        String password = password();
        KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(loadKeyStore(password), password.toCharArray());

        X509TrustManager trust = new X509TrustManager() {
            @Override
            public void checkServerTrusted(X509Certificate[] chain, String type) throws CertificateException {
                String actual = fingerprintOf(chain[0]);
                try {
                    if (!actual.equals(expected) || !isPaired(actual)) {
                        throw new CertificateException("Bukan perangkat yang dipilih");
                    }
                } catch (IOException e) {
                    throw new CertificateException(e);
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

    public List<DeviceStore.Device> devices() throws IOException {
        return store.list();
    }

    public void remove(String fingerprint) throws IOException {
        store.remove(fingerprint);
    }
}
