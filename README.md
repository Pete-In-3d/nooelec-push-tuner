# Nooelec Push Tuner (Android — Samsung Galaxy S25 Ultra)

Easy, thumb-friendly **push-button SDR radio tuner** built specifically for the **Nooelec NESDR SMArt v5 (RTL2832U + R820T2)** over USB-C OTG on the Samsung Galaxy S25 Ultra (Android 15).

## Highlights
- **Direct Built-In USB-C OTG Driver (No Root, No Separate Driver App)**:
  - Native Android USB Host driver for **RTL2832U + R820T / R820T2 / R828D** (`0x0bda:0x2838`, `0x0bda:0x2832`).
  - **Automatic HF Direct Sampling (Q-Branch)** for Nooelec NESDR SMArt v5 when tuning below **24 MHz** (100 kHz – 24 MHz HF/AM/Shortwave/WWV), and automatic **R820T2 Quadrature** tuning from **24 MHz – 1.75 GHz**.
  - Optional **RTL-TCP** client and built-in **Demo RF Simulator** so you can test every button before plugging in the dongle.
- **Easy Push-Button Tuning**:
  - **8 Curated Banks × 12 Giant Push Buttons (96 presets)**: `FAVS`, `FM`, `NOAA WX`, `AIR`, `GMRS`, `HAM`, `MARINE`, `HF/CB`.
  - **Hold any button to program** (classic car-radio hold-to-save current frequency, or custom edit name/frequency/mode).
  - **Thumb-zone deck**: big `−` / `+` step buttons with press-and-hold smooth repeat, `◀◀ SEEK` / `SEEK ▶▶` auto-scanner, step size pills (`1k` to `1M`), squelch slider, mute toggle, and **giant Direct Frequency Keypad** (tap the frequency readout or `⌨ 123`).
  - **Compact Live RF Mini-Spectrum + LED S-Meter**: tap any signal peak on the spectrum to jump straight to it (can also be hidden in Settings for even bigger buttons).
- **Real-Time Multi-Mode DSP Engine (960 kSPS -> 48 kHz Audio)**:
  - **WFM** (with 75 µs US broadcast de-emphasis), **NFM**, **AM** (with AGC), **USB**, and **LSB** (Weaver sideband demodulator).
  - Background **Foreground Audio Service** so listening continues with the S25 Ultra screen off.

## Installing on Samsung Galaxy S25 Ultra
1. Transfer `dist/NooelecPushTuner.apk` to your S25 Ultra (via USB cable, Quick Share, Google Drive, or `adb install -r dist/NooelecPushTuner.apk`).
2. Tap the APK in Samsung **My Files** and allow installing unknown apps for My Files if prompted.
3. Plug your **Nooelec NESDR SMArt v5** into your S25 Ultra using a **USB-C to USB-A OTG adapter** (with an antenna connected to the SMA port).
4. Tap **OK** when Android asks for USB permission — the app automatically initializes the R820T2 tuner and starts playing live RF!

## Building & Testing from Source
```bash
./run-tests.sh
./build-apk.sh
```

## License
GNU General Public License v3.0 (GPL-3.0). The RTL2832U and R820T2 register protocols are derived from [osmocom/rtl-sdr](https://github.com/osmocom/rtl-sdr) (GPLv2+).
