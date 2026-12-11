package com.ioniq.bluelink

import com.ioniq.bluelink.driver.BluelinkRegionDriver
import com.ioniq.bluelink.driver.HyundaiCanadaDriver
import com.ioniq.bluelink.driver.HyundaiEuropeDriver
import com.ioniq.bluelink.driver.HyundaiUsaDriver
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class BluelinkClient(
    private val store: BluelinkCredentialStore,
    private val drivers: Map<BluelinkRegion, BluelinkRegionDriver> = mapOf(
        BluelinkRegion.USA to HyundaiUsaDriver(),
        BluelinkRegion.CANADA to HyundaiCanadaDriver(),
        BluelinkRegion.EUROPE to HyundaiEuropeDriver()
    ),
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private val mutex = Mutex()

    private val _isConfigured = MutableStateFlow(store.isConfigured())
    val isConfigured: StateFlow<Boolean> = _isConfigured.asStateFlow()

    private val _region = MutableStateFlow(store.loadRegion())
    val region: StateFlow<BluelinkRegion> = _region.asStateFlow()

    private val _configuredEmail = MutableStateFlow(store.loadEmail())
    val configuredEmail: StateFlow<String?> = _configuredEmail.asStateFlow()

    private val _vehicles = MutableStateFlow(store.loadVehicles())
    val vehicles: StateFlow<List<BluelinkVehicle>> = _vehicles.asStateFlow()

    private val _selectedVehicle = MutableStateFlow(store.loadSelectedVehicle())
    val selectedVehicle: StateFlow<BluelinkVehicle?> = _selectedVehicle.asStateFlow()

    private val _otpChallenge = MutableStateFlow<BluelinkOtpChallenge?>(null)
    val otpChallenge: StateFlow<BluelinkOtpChallenge?> = _otpChallenge.asStateFlow()

    private val _authError = MutableStateFlow<String?>(null)
    val authError: StateFlow<String?> = _authError.asStateFlow()

    private val _latestSnapshot = MutableStateFlow<RemoteVehicleSnapshot?>(null)
    val latestSnapshot: StateFlow<RemoteVehicleSnapshot?> = _latestSnapshot.asStateFlow()

    private fun driverFor(r: BluelinkRegion): BluelinkRegionDriver =
        drivers[r] ?: error("No Bluelink driver registered for $r")

    suspend fun signIn(
        region: BluelinkRegion,
        email: String,
        password: String,
        pin: String
    ): Result<BluelinkAuthResult> = mutex.withLock {
        val effectiveEmail = email.trim().ifBlank { store.loadEmail().orEmpty() }
        val effectivePw = password.ifBlank { store.loadPassword().orEmpty() }
        val effectivePin = pin.trim().ifBlank { store.loadPin().orEmpty() }

        if (effectiveEmail.isBlank()) {
            return@withLock Result.failure(BluelinkException("Email is required"))
        }
        if (effectivePw.isBlank()) {
            return@withLock Result.failure(BluelinkException("Password is required"))
        }

        _authError.value = null
        _otpChallenge.value = null

        val deviceId = store.getOrCreateDeviceId()

        return@withLock runCatching {
            when (val res = driverFor(region).login(effectiveEmail, effectivePw, effectivePin, deviceId)) {
                is BluelinkAuthResult.Authenticated -> {
                    persistCredentials(region, effectiveEmail, effectivePw, effectivePin)
                    onAuthenticated(res)
                    res
                }
                is BluelinkAuthResult.OtpRequired -> {
                    persistCredentials(region, effectiveEmail, effectivePw, effectivePin)
                    _otpChallenge.value = res.challenge
                    res
                }
            }
        }.onFailure { handleException(it) }
    }

    private fun persistCredentials(region: BluelinkRegion, email: String, password: String, pin: String) {
        store.saveCredentials(region, email, password, pin)
        _region.value = region
        _configuredEmail.value = store.loadEmail()
        _isConfigured.value = store.isConfigured()
    }

    suspend fun sendOtp(notifyType: String): Result<Unit> = mutex.withLock {
        val challenge = _otpChallenge.value
            ?: return@withLock Result.failure(BluelinkException("No active OTP challenge"))
        val email = store.loadEmail()
            ?: return@withLock Result.failure(BluelinkException("Missing email"))
        val deviceId = store.getOrCreateDeviceId()
        return@withLock runCatching {
            driverFor(store.loadRegion()).requestOtp(email, challenge, notifyType, deviceId)
            _otpChallenge.value = challenge.copy(deliverySentTo = notifyType)
        }.onFailure { handleException(it) }
    }

    suspend fun verifyOtp(otpCode: String): Result<BluelinkAuthResult.Authenticated> = mutex.withLock {
        val challenge = _otpChallenge.value
            ?: return@withLock Result.failure(BluelinkException("No active OTP challenge"))
        val email = store.loadEmail().orEmpty()
        val pw = store.loadPassword().orEmpty()
        val pin = store.loadPin().orEmpty()
        val deviceId = store.getOrCreateDeviceId()
        return@withLock runCatching {
            val auth = driverFor(store.loadRegion())
                .verifyOtp(email, pw, pin, challenge, otpCode, deviceId)
            _otpChallenge.value = null
            _authError.value = null
            onAuthenticated(auth)
            auth
        }.onFailure { handleException(it) }
    }

    private fun onAuthenticated(auth: BluelinkAuthResult.Authenticated) {
        store.saveTokens(auth.tokens)
        store.saveVehicles(auth.vehicles)
        _vehicles.value = store.loadVehicles()
        _selectedVehicle.value = store.loadSelectedVehicle()
    }

    fun selectVehicle(vehicleId: String) {
        store.selectVehicle(vehicleId)
        _selectedVehicle.value = store.loadSelectedVehicle()
    }

    fun evaluateWakeGuard(auxSoc: Float?, auxVoltage: Float?): WakeCooldownGuard.Decision =
        WakeCooldownGuard.evaluate(
            nowMs = clock(),
            lastWakeMs = store.loadLastForceWakeMs(),
            auxSoc = auxSoc,
            auxVoltage = auxVoltage
        )

    fun recordExternalForceWake() {
        store.recordForceWake(clock())
    }

    suspend fun syncStatus(
        forceWake: Boolean,
        auxSoc: Float?,
        auxVoltage: Float?
    ): Result<RemoteVehicleSnapshot> = mutex.withLock {
        if (_authError.value != null) {
            return@withLock Result.failure(BluelinkException(_authError.value!!, isInvalidCredentials = true))
        }
        if (!store.isConfigured()) {
            return@withLock Result.failure(BluelinkException("Bluelink account not configured"))
        }
        if (forceWake) {
            when (val decision = evaluateWakeGuard(auxSoc, auxVoltage)) {
                is WakeCooldownGuard.Decision.CooldownActive ->
                    return@withLock Result.failure(BluelinkException("Wake cooldown active (${decision.remainingSeconds}s left)"))
                is WakeCooldownGuard.Decision.LowAuxBattery ->
                    return@withLock Result.failure(BluelinkException(decision.reason))
                WakeCooldownGuard.Decision.Allowed -> Unit
            }
        }

        return@withLock runCatching {
            val (tokens, vehicle) = ensureValidSessionLocked()
            val email = store.loadEmail().orEmpty()
            val pin = store.loadPin().orEmpty()
            if (forceWake) store.recordForceWake(clock())
            val snap = driverFor(store.loadRegion())
                .fetchVehicleStatus(email, pin, tokens, vehicle, forceRefresh = forceWake)
            _latestSnapshot.value = snap
            snap
        }.onFailure { handleException(it) }
    }

    suspend fun executeCommand(command: RemoteCommand): Result<String> = mutex.withLock {
        if (_authError.value != null) {
            return@withLock Result.failure(BluelinkException(_authError.value!!, isInvalidCredentials = true))
        }
        if (!store.isConfigured()) {
            return@withLock Result.failure(BluelinkException("Bluelink account not configured"))
        }
        return@withLock runCatching {
            val (tokens, vehicle) = ensureValidSessionLocked()
            val email = store.loadEmail().orEmpty()
            val pin = store.loadPin().orEmpty()
            driverFor(store.loadRegion()).executeCommand(email, pin, tokens, vehicle, command)
        }.onFailure { handleException(it) }
    }

    private suspend fun ensureValidSessionLocked(): Pair<BluelinkTokens, BluelinkVehicle> {
        val email = store.loadEmail() ?: throw BluelinkException("Missing Bluelink email")
        val pw = store.loadPassword() ?: throw BluelinkException("Missing Bluelink password")
        val pin = store.loadPin().orEmpty()
        val region = store.loadRegion()
        val driver = driverFor(region)
        val now = clock()

        var tokens = store.loadTokens()
        if (tokens == null) {
            when (val loginRes = driver.login(email, pw, pin, store.getOrCreateDeviceId())) {
                is BluelinkAuthResult.Authenticated -> {
                    onAuthenticated(loginRes)
                    tokens = loginRes.tokens
                }
                is BluelinkAuthResult.OtpRequired -> {
                    _otpChallenge.value = loginRes.challenge
                    throw BluelinkException("Bluelink OTP verification required in Settings")
                }
            }
        } else if (tokens.isExpired(now)) {
            tokens = driver.refreshTokens(email, pw, pin, tokens)
            store.saveTokens(tokens)
        }

        var vehicle = store.loadSelectedVehicle()
        if (vehicle == null) {
            val list = driver.listVehicles(email, tokens)
            store.saveVehicles(list)
            _vehicles.value = store.loadVehicles()
            vehicle = store.loadSelectedVehicle()
                ?: throw BluelinkException("No vehicles found on Bluelink account")
            _selectedVehicle.value = vehicle
        }
        return tokens to vehicle
    }

    private fun handleException(t: Throwable) {
        if (t is BluelinkException && t.isInvalidCredentials) {
            store.clearTokens()
            _authError.value = t.message ?: "Invalid Bluelink credentials — automatic retries paused"
        }
    }

    fun signOut() {
        store.clearAll()
        _isConfigured.value = false
        _configuredEmail.value = null
        _vehicles.value = emptyList()
        _selectedVehicle.value = null
        _otpChallenge.value = null
        _authError.value = null
        _latestSnapshot.value = null
    }
}