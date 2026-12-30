package com.astravydra.operfile;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.*;

public class LaptopStore {
    public record Laptop(String fingerprint, String name, String lastAddress) {}
    private final SharedPreferences preferences;
    public LaptopStore(Context context) {
        preferences = context.getSharedPreferences("laptops", Context.MODE_PRIVATE);
    }
    public List<Laptop> list() {
        List<Laptop> laptops = new ArrayList<>();
        for (String fingerprint : preferences.getAll().keySet()) {
            String[] parts = preferences.getString(fingerprint, "").split("\\|", 2);
            laptops.add(new Laptop(fingerprint, parts.length == 2 ? parts[1] : "Laptop", parts[0]));
        }
        laptops.sort(Comparator.comparing(Laptop::name));
        return laptops;
    }
    public boolean contains(String fingerprint) {
        return preferences.contains(fingerprint);
    }
    public void save(Laptop laptop) {
        preferences.edit()
                .putString(laptop.fingerprint(), laptop.lastAddress() + "|" + laptop.name()).apply();
    }
    public void remove(String fingerprint) {
        preferences.edit().remove(fingerprint).apply();
    }
}
