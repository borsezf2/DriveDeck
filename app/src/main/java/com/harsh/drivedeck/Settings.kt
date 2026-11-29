package com.harsh.drivedeck

import android.content.Context
import android.content.SharedPreferences

/** All user settings, backed by SharedPreferences. */
class Settings(context: Context) {
    val sp: SharedPreferences = context.getSharedPreferences("drivedeck", Context.MODE_PRIVATE)

    private fun b(k: String, d: Boolean) = sp.getBoolean(k, d)
    private fun i(k: String, d: Int) = sp.getInt(k, d)
    private fun f(k: String, d: Float) = sp.getFloat(k, d)
    private fun s(k: String, d: String?) = sp.getString(k, d)
    fun put(k: String, v: Any?) {
        val e = sp.edit()
        when (v) {
            null -> e.remove(k)
            is Boolean -> e.putBoolean(k, v)
            is Int -> e.putInt(k, v)
            is Long -> e.putLong(k, v)
            is Float -> e.putFloat(k, v)
            is Double -> e.putFloat(k, v.toFloat())
            is String -> e.putString(k, v)
        }
        e.apply()
    }

    // ---- setup / home
    var setupDone get() = b("setup_done", false); set(v) = put("setup_done", v)
    var homeLayout get() = s("home_layout", null); set(v) = put("home_layout", v)
    var dock: List<String>
        get() = s("dock", "")!!.split("|").filter { it.isNotBlank() }
        set(v) = put("dock", v.joinToString("|"))
    var dockInit get() = b("dock_init", false); set(v) = put("dock_init", v)
    var hiddenApps: Set<String>
        get() = s("hidden_apps", "")!!.split("|").filter { it.isNotBlank() }.toSet()
        set(v) = put("hidden_apps", v.joinToString("|"))
    var startApp get() = s("start_app", null); set(v) = put("start_app", v)

    // ---- display & power
    var nightMode get() = i("night_mode", 0); set(v) = put("night_mode", v)        // 0 auto, 1 on, 2 off
    var nightBrightness get() = i("night_bright", 25); set(v) = put("night_bright", v)
    var clock24 get() = b("clock24", false); set(v) = put("clock24", v)
    var hideBars get() = b("hide_bars", true); set(v) = put("hide_bars", v)
    var keepOn get() = i("keep_on", 0); set(v) = put("keep_on", v)                // 0 charging, 1 always, 2 never
    var wakeOnCharge get() = b("wake_charge", true); set(v) = put("wake_charge", v)
    var sleepAfterMin get() = i("sleep_after", 1); set(v) = put("sleep_after", v)
    var accent get() = i("accent", 0); set(v) = put("accent", v)

    // ---- driving
    var speedCorrection get() = i("speed_corr", 3); set(v) = put("speed_corr", v)   // % added to GPS speed

    // ---- road sensing
    var sensing get() = b("sensing", true); set(v) = put("sensing", v)
    var alertDistance get() = i("alert_dist", 80); set(v) = put("alert_dist", v)
    var stretchAlert get() = b("alert_stretch", true); set(v) = put("alert_stretch", v)
    var alertTypes: Set<String>
        get() = s("alert_types", "bump|hole|rough|water|work|rail")!!.split("|").filter { it.isNotBlank() }.toSet()
        set(v) = put("alert_types", v.joinToString("|"))
    var alertStyle get() = i("alert_style", 2); set(v) = put("alert_style", v)     // 0 banner, 1 +beep, 2 +voice
    var onlyConfirmedAlerts get() = b("alert_confirmed", true); set(v) = put("alert_confirmed", v)
    var autoDetect get() = b("auto_detect", true); set(v) = put("auto_detect", v)
    var sensitivity get() = i("sensitivity", 55); set(v) = put("sensitivity", v)    // 0..100
    var autoTuned get() = f("autotune_thr", -1f); set(v) = put("autotune_thr", v)
    var minSpeed get() = i("min_speed", 10); set(v) = put("min_speed", v)
    var vehicle get() = i("vehicle", 0); set(v) = put("vehicle", v)                 // 0 hatch soft,1 sedan,2 suv firm,3 two-wheeler
    var ignoreNoise get() = b("ignore_noise", true); set(v) = put("ignore_noise", v)
    var clusterRadius get() = i("cluster_r", 15); set(v) = put("cluster_r", v)
    var confirmHits get() = i("confirm_hits", 3); set(v) = put("confirm_hits", v)
    var fadeMisses get() = i("fade_misses", 5); set(v) = put("fade_misses", v)
    var recordRaw get() = b("record_raw", true); set(v) = put("record_raw", v)
    var sampleRate get() = i("sample_rate", 100); set(v) = put("sample_rate", v)
    var keepRawDays get() = i("keep_raw", 90); set(v) = put("keep_raw", v)
    var heatLimit get() = i("heat_limit", 45); set(v) = put("heat_limit", v)

    // ---- voice helper
    var voiceHelper get() = b("voice_helper", true); set(v) = put("voice_helper", v)
    var askAfterJerk get() = b("ask_jerk", true); set(v) = put("ask_jerk", v)
    var askAfterPass get() = b("ask_pass", true); set(v) = put("ask_pass", v)
    var askGone get() = b("ask_gone", true); set(v) = put("ask_gone", v)
    var majorOnlyAlerts get() = b("major_only", true); set(v) = put("major_only", v)
    var headingUp get() = b("heading_up", true); set(v) = put("heading_up", v)

    // ---- alerts: what
    /** 0 off, 1 any size, 2 medium & big, 3 big only. Defaults follow the older settings. */
    fun typeLevel(t: String): Int = i("at_$t", when (t) {
        HazardType.BUMP, HazardType.HOLE -> if (t !in alertTypes) 0 else if (majorOnlyAlerts) 2 else 1
        HazardType.ROUGH, HazardType.RUMBLE -> if (majorOnlyAlerts || t !in alertTypes) 0 else 1
        HazardType.OTHER -> 0
        else -> if (t in alertTypes) 1 else 0
    })
    fun setTypeLevel(t: String, v: Int) = put("at_$t", v)
    fun typeDist(t: String) = i("ad_$t", 0)          // 0 = use the main distance
    fun setTypeDist(t: String, v: Int) = put("ad_$t", v)
    var mineAlways get() = b("alert_mine", true); set(v) = put("alert_mine", v)
    var alertTrust get() = i("alert_trust", if (onlyConfirmedAlerts) 2 else 3); set(v) = put("alert_trust", v)   // 0 mine only,1 confirmed,2 +seen twice,3 any likely
    var alertHeadsUp get() = b("alert_headsup", true); set(v) = put("alert_headsup", v)
    // ---- alerts: when
    var warnSeconds get() = i("alert_secs", 5); set(v) = put("alert_secs", v)
    var alertReminder get() = i("alert_remind", 1); set(v) = put("alert_remind", v)  // 0 off, 1 beep, 2 say "now"
    var combineNear get() = b("alert_combine", true); set(v) = put("alert_combine", v)
    var alertMinSpeed get() = i("alert_minspd", 5); set(v) = put("alert_minspd", v)
    var quietInCalls get() = b("alert_calls", true); set(v) = put("alert_calls", v)
    // ---- alerts: look & sound
    var alertBanner get() = b("alert_banner", true); set(v) = put("alert_banner", v)
    var alertBeep get() = b("alert_beep", alertStyle >= 1); set(v) = put("alert_beep", v)
    var alertVoice get() = b("alert_voice", alertStyle >= 2); set(v) = put("alert_voice", v)
    var bannerSize get() = i("banner_size", 1); set(v) = put("banner_size", v)     // compact, normal, large
    var bannerPos get() = i("banner_pos", 0); set(v) = put("banner_pos", v)        // top, middle, bottom
    var bannerColor get() = i("banner_color", 0); set(v) = put("banner_color", v)  // by size, always orange
    var beepSound get() = i("beep_sound", 1); set(v) = put("beep_sound", v)        // soft, double, urgent, match size
    var voiceWording get() = i("voice_wording", 2); set(v) = put("voice_wording", v)
    var voiceRate get() = i("voice_rate", 1); set(v) = put("voice_rate", v)
    var alertVolume get() = i("alert_vol", 90); set(v) = put("alert_vol", v)
    var duckMusic get() = b("alert_duck", true); set(v) = put("alert_duck", v)
    var sayHazardSize get() = b("alert_size_word", true); set(v) = put("alert_size_word", v)

    // ---- calibration (device-frame unit vectors)
    fun getVec(k: String): FloatArray? {
        val v = s(k, null) ?: return null
        val p = v.split(",").mapNotNull { it.toFloatOrNull() }
        return if (p.size == 3) p.toFloatArray() else null
    }
    fun setVec(k: String, v: FloatArray?) = put(k, v?.joinToString(","))
    var upVec get() = getVec("cal_up"); set(v) = setVec("cal_up", v)
    var fwdVec get() = getVec("cal_fwd"); set(v) = setVec("cal_fwd", v)
    var fwdSamples get() = i("cal_fwd_n", 0); set(v) = put("cal_fwd_n", v)

    // ---- OBD
    var obdAddress get() = s("obd_address", null); set(v) = put("obd_address", v)
    var obdShow: Set<String>
        get() = s("obd_show", "rpm|coolant|volts|load")!!.split("|").filter { it.isNotBlank() }.toSet()
        set(v) = put("obd_show", v.joinToString("|"))
    fun obdAlert(key: String, d: Float) = f("obd_alert_$key", d)
    fun setObdAlert(key: String, v: Float) = put("obd_alert_$key", v)

    // ---- trip
    var tripMeters get() = f("trip_m", 0f).toDouble(); set(v) = put("trip_m", v)
}
