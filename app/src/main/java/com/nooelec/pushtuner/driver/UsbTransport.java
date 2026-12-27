package com.nooelec.pushtuner.driver;

/**
 * Low-level USB transport abstraction so the RTL2832U + R820T2 driver
 * can run on Android UsbDeviceConnection as well as unit-test mocks.
 */
public interface UsbTransport {
    int CTRL_IN = 0xC0;   // LIBUSB_REQUEST_TYPE_VENDOR | LIBUSB_ENDPOINT_IN
    int CTRL_OUT = 0x40;  // LIBUSB_REQUEST_TYPE_VENDOR | LIBUSB_ENDPOINT_OUT

    int controlTransfer(int requestType, int request, int value, int index,
                        byte[] buffer, int length, int timeoutMs);

    int bulkTransfer(byte[] buffer, int length, int timeoutMs);

    void close();
}
