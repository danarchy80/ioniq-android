package com.ioniq.bluelink

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class BluelinkCredentialStore(
    private val prefs: SharedPreferences
) {
    companion object {
        private const val KEY_REGION = "bl_region"
        private const val KEY_EMAIL = "bl_email"
        private const val KEY_PASSWORD = "bl_password"
        private const val KEY_PIN = "bl_pin"
        private const val KEY_DEVICE_ID = "bl_device_id"
        private const val KEY_TOKENS_JSON = "bl_tokens_json"
        private const val KEY_VEHICLES_JSON = "bl_vehicles_json"
        private const val KEY_SELECTED_VEHICLE_ID = "bl_selected_vehicle_id"
        private const val KEY_LAST_FORCE_WAKE_MS = "bl_last_force_wake_ms"
    }

    fun getOrCreateDeviceId(): String {
        val existing = prefs.getString(KEY_DEVICE_ID, null)?.takeIf { it.isNotBlank() }
        if (existing != null) return existing
        val created = UUID.randomUUID().toString()
        prefs.edit().putString(KEY_DEVICE_ID, created).apply()
        return created
    }

    fun saveCredentials(region: BluelinkRegion, email: String, password: String, pin: String) {
        val trimmedEmail = email.trim()
        val effectivePassword = password.ifBlank { loadPassword() ?: "" }
        val effectivePin = pin.trim().ifBlank { loadPin() ?: "" }
        prefs.edit()
            .putString(KEY_REGION, region.name)
            .putString(KEY_EMAIL, trimmedEmail)
            .putString(KEY_PASSWORD, effectivePassword)
            .putString(KEY_PIN, effectivePin)
            .apply()
    }

    fun isConfigured(): Boolean =
        !loadEmail().isNullOrBlank() && !loadPassword().isNullOrBlank()

    fun loadRegion(): BluelinkRegion =
        BluelinkRegion.fromStorage(prefs.getString(KEY_REGION, null))

    fun loadEmail(): String? = prefs.getString(KEY_EMAIL, null)?.takeIf { it.isNotBlank() }
    fun loadPassword(): String? = prefs.getString(KEY_PASSWORD, null)?.takeIf { it.isNotBlank() }
    fun loadPin(): String? = prefs.getString(KEY_PIN, null)?.takeIf { it.isNotBlank() }

    fun saveTokens(tokens: BluelinkTokens) {
        val obj = JSONObject().apply {
            put("accessToken", tokens.accessToken)
            put("refreshToken", tokens.refreshToken)
            put("expiresAtEpochMs", tokens.expiresAtEpochMs)
            put("deviceId", tokens.deviceId)
            if (tokens.cciAccessToken != null) put("cciAccessToken", tokens.cciAccessToken)
            if (tokens.nonCcsToken != null) put("nonCcsToken", tokens.nonCcsToken)
            if (tokens.exchangeableToken != null) put("exchangeableToken", tokens.exchangeableToken)
            if (tokens.exchangeableRefreshToken != null) put("exchangeableRefreshToken", tokens.exchangeableRefreshToken)
            if (tokens.nonCcsRefreshToken != null) put("nonCcsRefreshToken", tokens.nonCcsRefreshToken)
        }
        prefs.edit().putString(KEY_TOKENS_JSON, obj.toString()).apply()
    }

    fun loadTokens(): BluelinkTokens? {
        val raw = prefs.getString(KEY_TOKENS_JSON, null) ?: return null
        return runCatching {
            val obj = JSONObject(raw)
            BluelinkTokens(
                accessToken = obj.getString("accessToken"),
                refreshToken = obj.optString("refreshToken", ""),
                expiresAtEpochMs = obj.getLong("expiresAtEpochMs"),
                deviceId = obj.optString("deviceId", getOrCreateDeviceId()),
                cciAccessToken = obj.optString("cciAccessToken", "").ifBlank { null },
                nonCcsToken = obj.optString("nonCcsToken", "").ifBlank { null },
                exchangeableToken = obj.optString("exchangeableToken", "").ifBlank { null },
                exchangeableRefreshToken = obj.optString("exchangeableRefreshToken", "").ifBlank { null },
                nonCcsRefreshToken = obj.optString("nonCcsRefreshToken", "").ifBlank { null }
            )
        }.getOrNull()
    }

    fun clearTokens() {
        prefs.edit().putString(KEY_TOKENS_JSON, null).apply()
    }

    fun saveVehicles(vehicles: List<BluelinkVehicle>) {
        val arr = JSONArray()
        vehicles.forEach { v ->
            arr.put(JSONObject().apply {
                put("id", v.id)
                put("vin", v.vin)
                put("nickname", v.nickname)
                if (v.model != null) put("model", v.model)
                put("generation", v.generation)
                put("ccs2ProtocolSupport", v.ccs2ProtocolSupport)
            })
        }
        val currentSelected = prefs.getString(KEY_SELECTED_VEHICLE_ID, null)
        val nextSelected = vehicles.firstOrNull { it.id == currentSelected }?.id
            ?: vehicles.firstOrNull()?.id
        prefs.edit()
            .putString(KEY_VEHICLES_JSON, arr.toString())
            .putString(KEY_SELECTED_VEHICLE_ID, nextSelected)
            .apply()
    }

    fun loadVehicles(): List<BluelinkVehicle> {
        val raw = prefs.getString(KEY_VEHICLES_JSON, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        BluelinkVehicle(
                            id = o.getString("id"),
                            vin = o.optString("vin", ""),
                            nickname = o.optString("nickname", "Vehicle"),
                            model = o.optString("model", "").ifBlank { null },
                            generation = o.optString("generation", "3"),
                            ccs2ProtocolSupport = o.optInt("ccs2ProtocolSupport", 0)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun selectVehicle(vehicleId: String) {
        prefs.edit().putString(KEY_SELECTED_VEHICLE_ID, vehicleId).apply()
    }

    fun loadSelectedVehicle(): BluelinkVehicle? {
        val list = loadVehicles()
        val selectedId = prefs.getString(KEY_SELECTED_VEHICLE_ID, null)
        return list.firstOrNull { it.id == selectedId } ?: list.firstOrNull()
    }

    fun loadLastForceWakeMs(): Long = prefs.getLong(KEY_LAST_FORCE_WAKE_MS, 0L)

    fun recordForceWake(epochMs: Long) {
        prefs.edit().putLong(KEY_LAST_FORCE_WAKE_MS, epochMs).apply()
    }

    fun clearAll() {
        val preservedWake = loadLastForceWakeMs()
        prefs.edit().clear().putLong(KEY_LAST_FORCE_WAKE_MS, preservedWake).apply()
    }
}