package com.nooelec.pushtuner.driver;

import android.hardware.usb.UsbDevice;

/**
 * Matches known RTL2832U USB Vendor/Product IDs including the Nooelec NESDR SMArt v4/v5.
 */
public final class KnownRtlDevices {
    private static final int[][] KNOWN_VID_PID = {
            {0x0bda, 0x2838}, // Nooelec NESDR SMArt v4/v5, Mini 2+, RTL-SDR Blog, Generic RTL2832U OEM
            {0x0bda, 0x2832}, // Generic RTL2832U
            {0x0ccd, 0x00a9},
            {0x0ccd, 0x00d7},
            {0x15f4, 0x0131},
            {0x1b80, 0xd393},
            {0x1d19, 0x1101},
            {0x1f4d, 0xb803}
    };

    private KnownRtlDevices() {}

    public static boolean isRtlSdr(UsbDevice device) {
        if (device == null) return false;
        return isRtlSdr(device.getVendorId(), device.getProductId());
    }

    public static boolean isRtlSdr(int vid, int pid) {
        for (int[] pair : KNOWN_VID_PID) {
            if (pair[0] == vid && pair[1] == pid) {
                return true;
            }
        }
        return false;
    }

    public static String friendlyName(UsbDevice device) {
        if (device == null) return "Unknown USB";
        String prod = device.getProductName();
        String mfg = device.getManufacturerName();
        if (prod != null && !prod.trim().isEmpty()) {
            return (mfg != null && !mfg.trim().isEmpty() && !prod.contains(mfg))
                    ? (mfg.trim() + " " + prod.trim()) : prod.trim();
        }
        if (device.getVendorId() == 0x0bda && device.getProductId() == 0x2838) {
            return "Nooelec NESDR SMArt (RTL2832U)";
        }
        return String.format("RTL-SDR %04X:%04X", device.getVendorId(), device.getProductId());
    }
}
