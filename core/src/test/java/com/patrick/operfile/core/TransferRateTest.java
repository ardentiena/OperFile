package com.patrick.operfile.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TransferRateTest {
    @Test
    void waitsForEnoughData() {
        TransferRate rate = new TransferRate();
        rate.add(0, 0);
        assertEquals("Menghitung...", rate.describe(100));
    }

    @Test
    void calculatesSpeedAndTimeLeft() {
        TransferRate rate = new TransferRate();
        rate.add(0, 0);
        rate.add(5_000_000, 1000);
        assertEquals("5,0 MB/s · sisa 3 dtk", rate.describe(20_000_000));
    }

    @Test
    void forgetsOldSamples() {
        TransferRate rate = new TransferRate();
        rate.add(0, 0);
        rate.add(1_000_000, 1000);
        rate.add(12_000_000, 4000);
        assertEquals(3_666_666, rate.bytesPerSecond());
    }
}
