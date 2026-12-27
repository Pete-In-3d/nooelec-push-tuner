package com.nooelec.pushtuner.driver;

import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;

import java.io.IOException;

/**
 * Android USB Host implementation of UsbTransport for RTL2832U dongles
 * such as the Nooelec NESDR SMArt v5 over USB-C OTG.
 */
public final class AndroidUsbTransport implements UsbTransport {
    private final UsbDeviceConnection connection;
    private final UsbInterface usbInterface;
    private final UsbEndpoint bulkInEndpoint;

    private AndroidUsbTransport(UsbDeviceConnection connection,
                                UsbInterface usbInterface,
                                UsbEndpoint bulkInEndpoint) {
        this.connection = connection;
        this.usbInterface = usbInterface;
        this.bulkInEndpoint = bulkInEndpoint;
    }

    public static AndroidUsbTransport open(UsbManager usbManager, UsbDevice device) throws IOException {
        if (device == null) {
            throw new IOException("No USB device selected");
        }
        UsbDeviceConnection conn = usbManager.openDevice(device);
        if (conn == null) {
            throw new IOException("Failed to open USB device (permission denied or disconnected)");
        }

        UsbInterface iface = null;
        UsbEndpoint inEp = null;
        for (int i = 0; i < device.getInterfaceCount(); i++) {
            UsbInterface candidate = device.getInterface(i);
            for (int e = 0; e < candidate.getEndpointCount(); e++) {
                UsbEndpoint ep = candidate.getEndpoint(e);
                if (ep.getType() == UsbConstants.USB_ENDPOINT_XFER_BULK
                        && ep.getDirection() == UsbConstants.USB_DIR_IN) {
                    iface = candidate;
                    inEp = ep;
                    break;
                }
            }
            if (iface != null) {
                break;
            }
        }

        if (iface == null || inEp == null) {
            conn.close();
            throw new IOException("RTL2832U bulk IN endpoint not found on USB device");
        }

        if (!conn.claimInterface(iface, true)) {
            conn.close();
            throw new IOException("Could not claim USB interface 0 on RTL-SDR dongle");
        }

        return new AndroidUsbTransport(conn, iface, inEp);
    }

    @Override
    public int controlTransfer(int requestType, int request, int value, int index,
                               byte[] buffer, int length, int timeoutMs) {
        return connection.controlTransfer(requestType, request, value, index, buffer, length, timeoutMs);
    }

    @Override
    public int bulkTransfer(byte[] buffer, int length, int timeoutMs) {
        return connection.bulkTransfer(bulkInEndpoint, buffer, length, timeoutMs);
    }

    @Override
    public void close() {
        try {
            connection.releaseInterface(usbInterface);
        } catch (Throwable ignored) {
        }
        try {
            connection.close();
        } catch (Throwable ignored) {
        }
    }
}
