package com.nooelec.pushtuner.model;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Persists custom push-button presets and radio settings in SharedPreferences.
 */
public final class PresetStore {
    private static final String PREFS_NAME = "nooelec_push_tuner_prefs";
    private static final String KEY_BANKS_JSON = "custom_banks_v1";
    private static final String KEY_LAST_FREQ = "last_freq_hz";
    private static final String KEY_LAST_MODE = "last_mode";
    private static final String KEY_LAST_STEP = "last_step_hz";
    private static final String KEY_LAST_BANK = "last_bank_idx";
    private static final String KEY_SQUELCH_DB = "squelch_db";
    private static final String KEY_MANUAL_GAIN = "manual_gain";
    private static final String KEY_GAIN_TENTH_DB = "gain_tenth_db";
    private static final String KEY_PPM = "ppm_corr";
    private static final String KEY_DIRECT_POLICY = "direct_policy";
    private static final String KEY_BIAS_TEE = "bias_tee";
    private static final String KEY_RTL_TCP_HOST = "rtl_tcp_host";
    private static final String KEY_RTL_TCP_PORT = "rtl_tcp_port";
    private static final String KEY_SHOW_SPECTRUM = "show_spectrum";

    private final SharedPreferences prefs;

    public PresetStore(Context context) {
        this.prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public List<PresetBank> loadBanks() {
        List<PresetBank> defaults = PresetBank.createDefaultBanks();
        String json = prefs.getString(KEY_BANKS_JSON, null);
        if (json == null || json.isEmpty()) {
            return defaults;
        }
        try {
            return deserializeBanks(json, defaults);
        } catch (Exception e) {
            return defaults;
        }
    }

    public void saveBanks(List<PresetBank> banks) {
        try {
            prefs.edit().putString(KEY_BANKS_JSON, serializeBanks(banks)).apply();
        } catch (JSONException ignored) {
        }
    }

    public static String serializeBanks(List<PresetBank> banks) throws JSONException {
        JSONObject root = new JSONObject();
        for (PresetBank bank : banks) {
            JSONArray arr = new JSONArray();
            for (PresetChannel ch : bank.channels) {
                JSONObject o = new JSONObject();
                o.put("label", ch.label);
                o.put("freqHz", ch.freqHz);
                o.put("mode", ch.mode.name());
                o.put("stepHz", ch.stepHz);
                arr.put(o);
            }
            root.put(bank.id, arr);
        }
        return root.toString();
    }

    public static List<PresetBank> deserializeBanks(String json, List<PresetBank> defaults) throws JSONException {
        JSONObject root = new JSONObject(json);
        List<PresetBank> result = new ArrayList<>();
        for (PresetBank def : defaults) {
            JSONArray arr = root.optJSONArray(def.id);
            if (arr == null || arr.length() == 0) {
                result.add(def);
                continue;
            }
            List<PresetChannel> loaded = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                loaded.add(new PresetChannel(
                        o.optString("label", "CH " + (i + 1)),
                        o.optLong("freqHz", 100_000_000L),
                        DemodMode.fromName(o.optString("mode", def.defaultMode.name())),
                        o.optLong("stepHz", def.defaultStepHz)
                ));
            }
            result.add(new PresetBank(def.id, def.shortName, def.fullName,
                    def.defaultMode, def.defaultStepHz, def.minFreqHz, def.maxFreqHz, loaded));
        }
        return result;
    }

    public void resetBanksToDefault() {
        prefs.edit().remove(KEY_BANKS_JSON).apply();
    }

    public long getLastFreqHz() { return prefs.getLong(KEY_LAST_FREQ, 101_100_000L); }
    public DemodMode getLastMode() { return DemodMode.fromName(prefs.getString(KEY_LAST_MODE, "WFM")); }
    public long getLastStepHz() { return prefs.getLong(KEY_LAST_STEP, 200_000L); }
    public int getLastBankIndex() { return prefs.getInt(KEY_LAST_BANK, 0); }
    public float getSquelchDb() { return prefs.getFloat(KEY_SQUELCH_DB, -65f); }
    public boolean isManualGain() { return prefs.getBoolean(KEY_MANUAL_GAIN, false); }
    public int getGainTenthDb() { return prefs.getInt(KEY_GAIN_TENTH_DB, 297); }
    public int getPpm() { return prefs.getInt(KEY_PPM, 0); }
    public int getDirectPolicyOrdinal() { return prefs.getInt(KEY_DIRECT_POLICY, 0); }
    public boolean isBiasTee() { return prefs.getBoolean(KEY_BIAS_TEE, false); }
    public String getRtlTcpHost() { return prefs.getString(KEY_RTL_TCP_HOST, "127.0.0.1"); }
    public int getRtlTcpPort() { return prefs.getInt(KEY_RTL_TCP_PORT, 1234); }
    public boolean isShowSpectrum() { return prefs.getBoolean(KEY_SHOW_SPECTRUM, true); }

    public void saveTuningState(long freqHz, DemodMode mode, long stepHz, int bankIndex) {
        prefs.edit()
                .putLong(KEY_LAST_FREQ, freqHz)
                .putString(KEY_LAST_MODE, mode.name())
                .putLong(KEY_LAST_STEP, stepHz)
                .putInt(KEY_LAST_BANK, bankIndex)
                .apply();
    }

    public void saveSquelchDb(float db) {
        prefs.edit().putFloat(KEY_SQUELCH_DB, db).apply();
    }

    public void saveRfSettings(boolean manualGain, int gainTenthDb, int ppm,
                               int directPolicyOrd, boolean biasTee,
                               String rtlTcpHost, int rtlTcpPort) {
        prefs.edit()
                .putBoolean(KEY_MANUAL_GAIN, manualGain)
                .putInt(KEY_GAIN_TENTH_DB, gainTenthDb)
                .putInt(KEY_PPM, ppm)
                .putInt(KEY_DIRECT_POLICY, directPolicyOrd)
                .putBoolean(KEY_BIAS_TEE, biasTee)
                .putString(KEY_RTL_TCP_HOST, rtlTcpHost)
                .putInt(KEY_RTL_TCP_PORT, rtlTcpPort)
                .apply();
    }

    public void saveShowSpectrum(boolean show) {
        prefs.edit().putBoolean(KEY_SHOW_SPECTRUM, show).apply();
    }
}
