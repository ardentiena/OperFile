package org.astravydra.operfile.desktop;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.*;
import java.util.*;

public class DeviceStore {
    public record Device(String fingerprint, String name, String lastAddress) {}

    private final Path file;

    public DeviceStore(Path file) {
        this.file = file;
    }

    public synchronized List<Device> list() throws IOException {
        Properties entries = load();
        List<Device> devices = new ArrayList<>();
        for (String fingerprint : entries.stringPropertyNames()) {
            devices.add(toDevice(fingerprint, entries.getProperty(fingerprint)));
        }
        devices.sort(Comparator.comparing(Device::name));
        return devices;
    }

    public synchronized Optional<Device> find(String fingerprint) throws IOException {
        String value = load().getProperty(fingerprint);
        return value == null ? Optional.empty() : Optional.of(toDevice(fingerprint, value));
    }

    public synchronized void save(Device device) throws IOException {
        Properties entries = load();
        entries.setProperty(device.fingerprint(), device.lastAddress() + "|" + device.name());
        write(entries);
    }

    public synchronized void remove(String fingerprint) throws IOException {
        Properties entries = load();
        entries.remove(fingerprint);
        write(entries);
    }

    private Device toDevice(String fingerprint, String value) {
        String[] parts = value.split("\\|", 2);
        String name = parts.length == 2 ? parts[1] : "Perangkat";
        return new Device(fingerprint, name, parts[0]);
    }

    private Properties load() throws IOException {
        Properties entries = new Properties();
        if (Files.exists(file)) {
            try (InputStream input = Files.newInputStream(file)) {
                entries.load(input);
            }
        }
        return entries;
    }

    private void write(Properties entries) throws IOException {
        Files.createDirectories(file.getParent());
        Path temporary = Files.createTempFile(file.getParent(), "devices-", ".tmp");
        try (OutputStream output = Files.newOutputStream(temporary)) {
            entries.store(output, "OperFile paired devices");
        }
        Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
    }
}
