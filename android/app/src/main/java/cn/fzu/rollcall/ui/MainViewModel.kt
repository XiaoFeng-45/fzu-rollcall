package cn.fzu.rollcall.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import cn.fzu.rollcall.BuildConfig
import cn.fzu.rollcall.checkin.CheckinOutcome
import cn.fzu.rollcall.checkin.CheckinRepository
import cn.fzu.rollcall.data.AppConfig
import cn.fzu.rollcall.data.SecureStore
import cn.fzu.rollcall.data.WindowSettings
import cn.fzu.rollcall.data.parseWindowTimeOrNull
import cn.fzu.rollcall.data.validateWindowSettings
import cn.fzu.rollcall.location.LocationProvider
import cn.fzu.rollcall.location.LocationResult
import cn.fzu.rollcall.model.AccountConfig
import cn.fzu.rollcall.model.CheckinRecord
import cn.fzu.rollcall.model.PersistedSsoCookie
import cn.fzu.rollcall.model.TodayStatus
import cn.fzu.rollcall.model.VacationRange
import cn.fzu.rollcall.network.InteractiveAuthRequiredException
import cn.fzu.rollcall.network.NativeSmsSession
import cn.fzu.rollcall.network.SmsPrepareResult
import cn.fzu.rollcall.network.SmsSendResult
import cn.fzu.rollcall.network.SmsVerifyResult
import cn.fzu.rollcall.network.SsoLogin
import cn.fzu.rollcall.notify.LocalNotification
import cn.fzu.rollcall.notify.LocalNotifier
import cn.fzu.rollcall.work.SigninScheduler
import cn.fzu.rollcall.work.SigninWorker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.Locale

/**
 * 应用内混合短信认证交互状态（方案二原生弹窗优先 + 方案一内嵌官方页自动兜底）。
 */
sealed class SmsAuthUiState {
    data object Hidden : SmsAuthUiState()
    data class Preparing(val accountId: String, val accountName: String) : SmsAuthUiState()
    data class NativeSheet(
        val accountId: String,
        val accountName: String,
        val session: NativeSmsSession,
        val isSendingSms: Boolean = false,
        val isVerifying: Boolean = false,
        val cooldownSeconds: Int = 0,
        val smsSentNotice: String? = null,
        val errorMessage: String? = null,
    ) : SmsAuthUiState()

    data class EmbeddedWebView(
        val accountId: String,
        val accountName: String,
        val username: String,
        val password: String,
        val fallbackNotice: String? = null,
        val desktopMode: Boolean = false,
    ) : SmsAuthUiState()
}

/**
 * 主界面与设置页共享 ViewModel。
 *
 * 性能优化：
 * - 冷启动阶段不阻塞主线程解密 EncryptedSharedPreferences 或登记 AlarmManager；
 * - 账号凭据与调度器初始化全部在 Dispatchers.IO 异步预热，首帧立即可绘；
 * - 倒计时协程按需降频（仅在窗口开启前按 1 秒刷新，其余时段按 15 秒刷新）。
 */
class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val secureStore = SecureStore(appContext)
    private val repository = CheckinRepository(appContext, secureStore)
    private val locationProvider = LocationProvider(appContext)

    private val defaultPrimary = AccountConfig(
        id = AccountConfig.ID_PRIMARY,
        displayName = AccountConfig.defaultDisplayName(AccountConfig.ID_PRIMARY),
    )

    private val _currentAccountId = MutableStateFlow(AccountConfig.ID_PRIMARY)
    val currentAccountId: StateFlow<String> = _currentAccountId.asStateFlow()

    private val _accounts = MutableStateFlow(listOf(defaultPrimary))
    val accounts: StateFlow<List<AccountConfig>> = _accounts.asStateFlow()

    private val _visibleAccounts = MutableStateFlow(listOf(defaultPrimary))
    val visibleAccounts: StateFlow<List<AccountConfig>> = _visibleAccounts.asStateFlow()

    val enabledAccounts: StateFlow<List<AccountConfig>> = _visibleAccounts
        .map { list -> list.filter { it.enabled } }
        .stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            listOf(defaultPrimary),
        )

    private val _referenceLocation = MutableStateFlow(defaultPrimary)
    val referenceLocation: StateFlow<AccountConfig> = _referenceLocation.asStateFlow()

    private val _todayStatus = MutableStateFlow<TodayStatus?>(null)
    val todayStatus: StateFlow<TodayStatus?> = _todayStatus.asStateFlow()

    private val _statusError = MutableStateFlow<String?>(null)
    val statusError: StateFlow<String?> = _statusError.asStateFlow()

    private val _authRequiredMessage = MutableStateFlow<String?>(null)
    val authRequiredMessage: StateFlow<String?> = _authRequiredMessage.asStateFlow()

    private val _smsAuthState = MutableStateFlow<SmsAuthUiState>(SmsAuthUiState.Hidden)
    val smsAuthState: StateFlow<SmsAuthUiState> = _smsAuthState.asStateFlow()

    private val _authToastEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val authToastEvents: SharedFlow<String> = _authToastEvents.asSharedFlow()

    private var smsCooldownJob: Job? = null
    private var smsAuthJob: Job? = null

    private val _isRefreshingStatus = MutableStateFlow(false)
    val isRefreshingStatus: StateFlow<Boolean> = _isRefreshingStatus.asStateFlow()

    private val _lastOutcome = MutableStateFlow<CheckinOutcome?>(null)
    val lastOutcome: StateFlow<CheckinOutcome?> = _lastOutcome.asStateFlow()

    private val _lastOutcomeTimeMillis = MutableStateFlow<Long?>(null)
    val lastOutcomeTimeMillis: StateFlow<Long?> = _lastOutcomeTimeMillis.asStateFlow()

    private val _isSigningNow = MutableStateFlow(false)
    val isSigningNow: StateFlow<Boolean> = _isSigningNow.asStateFlow()

    private val _currentLocation = MutableStateFlow<LocationResult?>(null)
    val currentLocation: StateFlow<LocationResult?> = _currentLocation.asStateFlow()

    private val _isLocating = MutableStateFlow(false)
    val isLocating: StateFlow<Boolean> = _isLocating.asStateFlow()

    private val _amapApiKey = MutableStateFlow(
        secureStore.getAmapApiKey().ifBlank { BuildConfig.AMAP_API_KEY }.trim(),
    )
    val amapApiKey: StateFlow<String> = _amapApiKey.asStateFlow()

    private val locateMutex = Mutex()
    private val scheduleMutex = Mutex()

    private val _windowSettings = MutableStateFlow(secureStore.loadWindowSettings())
    val windowSettings: StateFlow<WindowSettings> = _windowSettings.asStateFlow()

    private val _windowValidationErrors = MutableStateFlow<List<String>>(emptyList())
    val windowValidationErrors: StateFlow<List<String>> = _windowValidationErrors.asStateFlow()

    private val _autoSignEnabled = MutableStateFlow(secureStore.getAutoSign())
    val autoSignEnabled: StateFlow<Boolean> = _autoSignEnabled.asStateFlow()

    private val _exactAlarmAvailable = MutableStateFlow(SigninScheduler.canScheduleExactAlarms(appContext))
    val exactAlarmAvailable: StateFlow<Boolean> = _exactAlarmAvailable.asStateFlow()

    private val _isDegradedToPeriodicWork = MutableStateFlow(SigninScheduler.isDegradedToPeriodicWork(appContext))
    val isDegradedToPeriodicWork: StateFlow<Boolean> = _isDegradedToPeriodicWork.asStateFlow()

    private val _localNotifyEnabled = MutableStateFlow(secureStore.getLocalNotifyEnabled())
    val localNotifyEnabled: StateFlow<Boolean> = _localNotifyEnabled.asStateFlow()

    private val _notificationPopup = MutableStateFlow<LocalNotification?>(null)
    val notificationPopup: StateFlow<LocalNotification?> = _notificationPopup.asStateFlow()

    private val _vacationRanges = MutableStateFlow(secureStore.loadVacation())
    val vacationRanges: StateFlow<List<VacationRange>> = _vacationRanges.asStateFlow()

    private val _vacationNotify = MutableStateFlow(secureStore.getVacationNotify())
    val vacationNotify: StateFlow<Boolean> = _vacationNotify.asStateFlow()

    private val _matchedVacation = MutableStateFlow(
        AppConfig.matchedVacationRange(_vacationRanges.value),
    )
    val matchedVacation: StateFlow<VacationRange?> = _matchedVacation.asStateFlow()

    private val _countdownText = MutableStateFlow(countdownText(AppConfig.beijingNow()))
    val countdownText: StateFlow<String> = _countdownText.asStateFlow()

    val historyRecords: StateFlow<List<CheckinRecord>> = repository.observeHistory()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyList())

    init {
        viewModelScope.launch {
            LocalNotifier.popupEvents.collect { event ->
                _notificationPopup.value = event
            }
        }
        // 在后台线程异步预热加密存储、通知渠道与精确闹钟，避免阻塞首帧冷启动
        viewModelScope.launch(Dispatchers.IO) {
            val all = loadAllAccounts()
            val visible = secureStore.loadVisibleAccounts()
            val current = all.firstOrNull { it.id == _currentAccountId.value } ?: all.first()
            _accounts.value = all
            _visibleAccounts.value = visible
            _referenceLocation.value = current

            SigninWorker.ensureNotificationChannel(appContext)
            repository.pruneExpiredHistory()
            if (_autoSignEnabled.value) {
                val allDoneToday = areAllConfiguredEnabledAccountsDoneToday()
                scheduleMutex.withLock {
                    SigninScheduler.scheduleNext(
                        context = appContext,
                        skipRemainingToday = allDoneToday,
                    )
                }
            }
            refreshSchedulerState()
        }
        startCountdownTicker()
    }

    private suspend fun areAllConfiguredEnabledAccountsDoneToday(): Boolean {
        val enabled = secureStore.getEnabledAccounts().filter { acc ->
            acc.token.isNotBlank() || (acc.username.isNotBlank() && acc.password.isNotBlank())
        }
        if (enabled.isEmpty()) return false
        return enabled.all { acc -> repository.getTodayConfirmedRecord(acc.id) != null }
    }

    private fun startCountdownTicker() {
        viewModelScope.launch {
            while (isActive) {
                val now = AppConfig.beijingNow()
                val text = countdownText(now)
                if (_countdownText.value != text) {
                    _countdownText.value = text
                }
                val vac = AppConfig.matchedVacationRange(_vacationRanges.value, now.toLocalDate())
                if (_matchedVacation.value != vac) {
                    _matchedVacation.value = vac
                }
                val nextDelayMs = if (text.startsWith("距窗口开启还剩")) 1_000L else 15_000L
                delay(nextDelayMs)
            }
        }
    }

    fun selectAccount(accountId: String) {
        if (accountId !in AccountConfig.ALL_IDS) return
        _currentAccountId.value = accountId
        val cached = _accounts.value.firstOrNull { it.id == accountId }
        if (cached != null) {
            _referenceLocation.value = cached
        }
        _todayStatus.value = null
        _statusError.value = null
        _authRequiredMessage.value = null
        refreshStatus()
    }

    /** 供系统通知点击直达：切换到目标账号并启动混合短信认证。 */
    fun selectAccountAndStartAuth(accountId: String) {
        if (accountId in AccountConfig.ALL_IDS) {
            _currentAccountId.value = accountId
        }
        startInteractiveAuth(accountId.takeIf { it in AccountConfig.ALL_IDS } ?: _currentAccountId.value)
    }

    fun isAccountTrusted(accountId: String): Boolean {
        val trustedAt = secureStore.getSsoTrustedAtMillis(accountId)
        if (trustedAt <= 0L) return false
        val fifteenDaysMs = 15L * 24L * 60L * 60L * 1000L
        return System.currentTimeMillis() - trustedAt < fifteenDaysMs
    }

    /**
     * 启动混合短信认证流程：优先探测原生直发短信弹窗（方案二）；若触发滑块/图形风控或无法直发，
     * 自动无缝切入内嵌学校官方认证页（方案一）。
     */
    fun startInteractiveAuth(
        accountId: String = _currentAccountId.value,
        preferWebView: Boolean = false,
    ) {
        smsAuthJob?.cancel()
        smsCooldownJob?.cancel()
        smsAuthJob = viewModelScope.launch {
            val account = withContext(Dispatchers.IO) { secureStore.loadAccount(accountId) }
            val displayName = account.displayName.ifBlank { AccountConfig.defaultDisplayName(accountId) }
            if (preferWebView) {
                _smsAuthState.value = SmsAuthUiState.EmbeddedWebView(
                    accountId = account.id,
                    accountName = displayName,
                    username = account.username,
                    password = account.password,
                )
                return@launch
            }

            _smsAuthState.value = SmsAuthUiState.Preparing(account.id, displayName)
            val prepareResult = try {
                withContext(Dispatchers.IO) {
                    SsoLogin.prepareNativeSmsSession(
                        username = account.username,
                        password = account.password,
                        persistedCookies = secureStore.loadSsoCookies(account.id),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                SmsPrepareResult.RequiresWebView("请通过学校官方认证页完成验证")
            }

            when (prepareResult) {
                is SmsPrepareResult.AlreadyAuthenticated -> {
                    finishInteractiveAuth(
                        accountId = account.id,
                        token = prepareResult.token,
                        cookies = prepareResult.cookies,
                        toastText = "认证有效，已自动刷新状态",
                    )
                }

                is SmsPrepareResult.ReadyForNativeSms -> {
                    _smsAuthState.value = SmsAuthUiState.NativeSheet(
                        accountId = account.id,
                        accountName = displayName,
                        session = prepareResult.session,
                    )
                }

                is SmsPrepareResult.RequiresWebView -> {
                    _smsAuthState.value = SmsAuthUiState.EmbeddedWebView(
                        accountId = account.id,
                        accountName = displayName,
                        username = account.username,
                        password = account.password,
                        fallbackNotice = prepareResult.reason,
                    )
                }
            }
        }
    }

    /** 方案二：在原生弹窗中请求发送短信验证码；遇到 412 风控或失败时自动切入官方认证页。 */
    fun sendNativeSms(phoneInput: String) {
        val current = _smsAuthState.value as? SmsAuthUiState.NativeSheet ?: return
        if (current.isSendingSms || current.cooldownSeconds > 0) return

        _smsAuthState.value = current.copy(isSendingSms = true, errorMessage = null)
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                SsoLogin.sendNativeSmsCode(current.session, phoneInput)
            }
            val latest = _smsAuthState.value as? SmsAuthUiState.NativeSheet ?: return@launch
            when (result) {
                is SmsSendResult.Sent -> {
                    _smsAuthState.value = latest.copy(
                        isSendingSms = false,
                        cooldownSeconds = result.cooldownSeconds,
                        smsSentNotice = "验证码已发送",
                        errorMessage = null,
                    )
                    startSmsCooldownTicker(result.cooldownSeconds)
                }

                is SmsSendResult.RateLimited -> {
                    _smsAuthState.value = latest.copy(
                        isSendingSms = false,
                        cooldownSeconds = result.remainingSeconds,
                        errorMessage = result.message,
                    )
                    if (result.remainingSeconds > 0) {
                        startSmsCooldownTicker(result.remainingSeconds)
                    }
                }

                is SmsSendResult.Error -> {
                    _smsAuthState.value = latest.copy(
                        isSendingSms = false,
                        errorMessage = result.message,
                    )
                }

                is SmsSendResult.RequiresWebView -> {
                    switchAuthToWebView(fallbackNotice = result.reason)
                }
            }
        }
    }

    /** 方案二：提交 6 位验证码；验证码错误提示重输，其余异常自动切入官方认证页。 */
    fun verifyNativeSms(code: String, phoneInput: String, trustDevice: Boolean) {
        val current = _smsAuthState.value as? SmsAuthUiState.NativeSheet ?: return
        if (current.isVerifying) return

        _smsAuthState.value = current.copy(isVerifying = true, errorMessage = null)
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                SsoLogin.verifyNativeSmsCode(
                    session = current.session,
                    smsCode = code,
                    phoneInput = phoneInput,
                    trustDevice = trustDevice,
                )
            }
            val latest = _smsAuthState.value as? SmsAuthUiState.NativeSheet ?: return@launch
            when (result) {
                is SmsVerifyResult.Success -> {
                    finishInteractiveAuth(
                        accountId = latest.accountId,
                        token = result.token,
                        cookies = result.cookies,
                        toastText = "短信认证成功，已保存凭证",
                    )
                }

                is SmsVerifyResult.WrongCode -> {
                    _smsAuthState.value = latest.copy(
                        isVerifying = false,
                        errorMessage = result.message,
                    )
                }

                is SmsVerifyResult.RequiresWebView -> {
                    switchAuthToWebView(fallbackNotice = result.reason)
                }
            }
        }
    }

    /** 从原生弹窗手动或自动切入方案一内嵌官方认证页。 */
    fun switchAuthToWebView(fallbackNotice: String? = null) {
        smsCooldownJob?.cancel()
        val targetId = when (val cur = _smsAuthState.value) {
            is SmsAuthUiState.NativeSheet -> cur.accountId
            is SmsAuthUiState.Preparing -> cur.accountId
            is SmsAuthUiState.EmbeddedWebView -> cur.accountId
            SmsAuthUiState.Hidden -> _currentAccountId.value
        }
        viewModelScope.launch {
            val account = withContext(Dispatchers.IO) { secureStore.loadAccount(targetId) }
            val displayName = account.displayName.ifBlank { AccountConfig.defaultDisplayName(targetId) }
            _smsAuthState.value = SmsAuthUiState.EmbeddedWebView(
                accountId = account.id,
                accountName = displayName,
                username = account.username,
                password = account.password,
                fallbackNotice = fallbackNotice,
                desktopMode = false,
            )
        }
    }

    /** 切换内嵌官方认证页的手机版 / 电脑版模式。 */
    fun toggleAuthWebViewDesktopMode() {
        val current = _smsAuthState.value as? SmsAuthUiState.EmbeddedWebView ?: return
        _smsAuthState.value = current.copy(desktopMode = !current.desktopMode)
    }

    /** 方案一内嵌官方认证页捕获到免登 Token 后的自动回填处理。 */
    fun completeWebViewAuth(accountId: String, token: String, rawSsoCookies: String?) {
        viewModelScope.launch {
            val cookies = SsoLogin.parseWebViewCookieString(rawSsoCookies)
            finishInteractiveAuth(
                accountId = accountId,
                token = token,
                cookies = cookies,
                toastText = "认证成功，已保存凭证并刷新状态",
            )
        }
    }

    fun dismissInteractiveAuth() {
        smsAuthJob?.cancel()
        smsCooldownJob?.cancel()
        _smsAuthState.value = SmsAuthUiState.Hidden
    }

    private fun startSmsCooldownTicker(initialSeconds: Int) {
        smsCooldownJob?.cancel()
        smsCooldownJob = viewModelScope.launch {
            var remaining = initialSeconds
            while (remaining > 0 && isActive) {
                delay(1_000L)
                remaining -= 1
                val cur = _smsAuthState.value as? SmsAuthUiState.NativeSheet ?: break
                _smsAuthState.value = cur.copy(cooldownSeconds = remaining)
            }
        }
    }

    private suspend fun finishInteractiveAuth(
        accountId: String,
        token: String,
        cookies: List<PersistedSsoCookie>,
        toastText: String,
    ) {
        smsCooldownJob?.cancel()
        withContext(Dispatchers.IO) {
            repository.applyInteractiveAuthSuccess(accountId, token, cookies)
            val all = loadAllAccounts()
            val visible = secureStore.loadVisibleAccounts()
            _accounts.value = all
            _visibleAccounts.value = visible
            if (accountId == _currentAccountId.value) {
                all.firstOrNull { it.id == accountId }?.let { _referenceLocation.value = it }
            }
        }
        _authRequiredMessage.value = null
        _statusError.value = null
        if (_lastOutcome.value is CheckinOutcome.AuthRequired) {
            _lastOutcome.value = null
        }
        _smsAuthState.value = SmsAuthUiState.Hidden
        _authToastEvents.tryEmit(toastText)
        refreshStatus()
    }

    fun refreshSchedulerState() {
        _exactAlarmAvailable.value = SigninScheduler.canScheduleExactAlarms(appContext)
        _isDegradedToPeriodicWork.value = SigninScheduler.isDegradedToPeriodicWork(appContext)
    }

    private fun rescheduleAsync() {
        viewModelScope.launch(Dispatchers.IO) {
            scheduleMutex.withLock {
                SigninScheduler.reschedule(appContext)
            }
            refreshSchedulerState()
        }
    }

    fun refreshStatus() {
        if (_isRefreshingStatus.value) return
        viewModelScope.launch {
            _isRefreshingStatus.value = true
            _statusError.value = null
            _authRequiredMessage.value = null
            try {
                val account = withContext(Dispatchers.IO) {
                    secureStore.loadAccount(_currentAccountId.value)
                }
                _referenceLocation.value = account
                val status = repository.queryStatusOnly(account)
                _todayStatus.value = status
            } catch (e: CancellationException) {
                throw e
            } catch (e: InteractiveAuthRequiredException) {
                _authRequiredMessage.value = e.message ?: "需要完成短信验证"
                _statusError.value = null
            } catch (e: Exception) {
                _statusError.value = e.message ?: "状态查询失败，请打开智汇福大核实。"
            } finally {
                _isRefreshingStatus.value = false
            }
        }
    }

    fun refreshLocation() {
        viewModelScope.launch { requestFreshLocation() }
    }

    suspend fun requestFreshLocation(): LocationResult = locateMutex.withLock {
        _isLocating.value = true
        try {
            val result = try {
                locationProvider.getCurrentLocation()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                LocationResult.Unavailable("定位过程出错，请重试")
            }
            _currentLocation.value = result
            result
        } finally {
            _isLocating.value = false
        }
    }

    fun saveAmapApiKey(rawKey: String) {
        val trimmed = rawKey.trim()
        secureStore.setAmapApiKey(trimmed)
        _amapApiKey.value = trimmed.ifBlank { BuildConfig.AMAP_API_KEY.trim() }
    }

    private fun hasConfiguredCoordinates(account: AccountConfig): Boolean {
        return account.longitude.isFinite() && account.latitude.isFinite() &&
            !(account.longitude == 0.0 && account.latitude == 0.0)
    }

    fun signNow() {
        if (_isSigningNow.value) return
        viewModelScope.launch {
            _isSigningNow.value = true
            try {
                val account = withContext(Dispatchers.IO) {
                    secureStore.loadAccount(_currentAccountId.value)
                }
                _referenceLocation.value = account

                val vac = repository.checkVacationToday()
                _matchedVacation.value = vac
                if (vac != null) {
                    _lastOutcome.value = repository.recordVacationSkipped(account.id, vac)
                    _lastOutcomeTimeMillis.value = System.currentTimeMillis()
                    return@launch
                }

                val now = AppConfig.beijingNow()
                val window = _windowSettings.value
                if (!isInWindow(now)) {
                    val msg = "不在 ${window.startTime}–${window.endTime} 窗口（${countdownText(now)}）"
                    _lastOutcome.value = CheckinOutcome.Skipped(msg)
                    _lastOutcomeTimeMillis.value = System.currentTimeMillis()
                    return@launch
                }

                if (!hasConfiguredCoordinates(account)) {
                    _lastOutcome.value =
                        CheckinOutcome.Failed("请先在位置设置中配置签到坐标")
                    _lastOutcomeTimeMillis.value = System.currentTimeMillis()
                    return@launch
                }
                val coords = account.longitude to account.latitude

                val outcome = repository.runCheckin(account, coords)
                _lastOutcome.value = outcome
                _lastOutcomeTimeMillis.value = System.currentTimeMillis()
                if (outcome is CheckinOutcome.AuthRequired) {
                    _authRequiredMessage.value = outcome.message
                }

                if (outcome is CheckinOutcome.Success || outcome is CheckinOutcome.AlreadyDone) {
                    if (_autoSignEnabled.value) {
                        viewModelScope.launch(Dispatchers.IO) {
                            if (areAllConfiguredEnabledAccountsDoneToday()) {
                                scheduleMutex.withLock {
                                    SigninScheduler.scheduleNext(
                                        context = appContext,
                                        skipRemainingToday = true,
                                    )
                                }
                            }
                        }
                    }
                    try {
                        _todayStatus.value = repository.queryStatusOnly(account)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // 已有最新签到结果，状态刷新失败不覆盖 outcome
                    }
                }
            } finally {
                _isSigningNow.value = false
            }
        }
    }

    fun isInWindow(now: ZonedDateTime = AppConfig.beijingNow()): Boolean {
        val window = _windowSettings.value
        val start = parseWindowTimeOrNull(window.startTime) ?: LocalTime.of(21, 35)
        val end = parseWindowTimeOrNull(window.endTime) ?: LocalTime.of(23, 59)
        val nowBeijing = now.withZoneSameInstant(AppConfig.ZONE_BEIJING)
        val startMin = start.hour * 60 + start.minute
        val endMin = end.hour * 60 + end.minute
        val currentMin = nowBeijing.hour * 60 + nowBeijing.minute
        return startMin <= endMin && currentMin in startMin..endMin
    }

    fun countdownText(now: ZonedDateTime): String {
        val window = _windowSettings.value
        val start = parseWindowTimeOrNull(window.startTime) ?: LocalTime.of(21, 35)
        val end = parseWindowTimeOrNull(window.endTime) ?: LocalTime.of(23, 59)
        val nowBeijing = now.withZoneSameInstant(AppConfig.ZONE_BEIJING)
        val startDateTime = nowBeijing
            .withHour(start.hour)
            .withMinute(start.minute)
            .withSecond(0)
            .withNano(0)
        val startMin = start.hour * 60 + start.minute
        val endMin = end.hour * 60 + end.minute
        val currentMin = nowBeijing.hour * 60 + nowBeijing.minute

        return when {
            nowBeijing.isBefore(startDateTime) -> {
                val millis = Duration.between(nowBeijing, startDateTime).toMillis().coerceAtLeast(0L)
                val totalSeconds = (millis + 999L) / 1000L
                val hours = totalSeconds / 3600L
                val minutes = (totalSeconds % 3600L) / 60L
                val seconds = totalSeconds % 60L
                String.format(Locale.US, "距窗口开启还剩 %02d:%02d:%02d", hours, minutes, seconds)
            }
            startMin <= endMin && currentMin in startMin..endMin ->
                "签到窗口进行中，${window.endTime} 结束"
            else ->
                "今日窗口已结束"
        }
    }

    fun setAutoSignEnabled(enabled: Boolean) {
        secureStore.setAutoSign(enabled)
        _autoSignEnabled.value = enabled
        rescheduleAsync()
    }

    fun setAccountEnabled(id: String, enabled: Boolean) {
        if (id !in AccountConfig.ALL_IDS) return
        val updated = secureStore.loadAccount(id).copy(enabled = enabled)
        secureStore.saveAccount(updated)
        reloadAccountsState()
        rescheduleAsync()
    }

    fun saveAccount(config: AccountConfig): List<String> {
        val errors = AppConfig.validateCredentials(config)
        if (errors.isNotEmpty()) return errors
        val previous = secureStore.loadAccount(config.id)
        if (previous.username.isNotBlank() && previous.username != config.username) {
            secureStore.clearSsoCookies(config.id)
        }
        secureStore.saveAccount(config)
        secureStore.setAccountAdded(config.id, true)
        repository.invalidateSessionToken(config.id)
        _authRequiredMessage.value = null
        reloadAccountsState()
        rescheduleAsync()
        return emptyList()
    }

    fun nextAddableAccountId(): String? =
        AccountConfig.ADDABLE_IDS.firstOrNull { !secureStore.isAccountAdded(it) }

    fun addAccount(): String? {
        val id = nextAddableAccountId() ?: return null
        secureStore.setAccountAdded(id, true)
        reloadAccountsState()
        _currentAccountId.value = id
        _referenceLocation.value = secureStore.loadAccount(id)
        _todayStatus.value = null
        _statusError.value = null
        return id
    }

    fun removeAccount(id: String): Boolean {
        if (id == AccountConfig.ID_PRIMARY || id !in AccountConfig.ADDABLE_IDS) return false
        secureStore.clearAccount(id)
        secureStore.setAccountAdded(id, false)
        repository.invalidateSessionToken(id)
        reloadAccountsState()
        if (_currentAccountId.value == id) {
            selectAccount(AccountConfig.ID_PRIMARY)
        }
        rescheduleAsync()
        return true
    }

    fun setWindowSettings(s: WindowSettings): List<String> {
        val normalized = s.copy(
            startTime = s.startTime.trim(),
            endTime = s.endTime.trim(),
        )
        val errors = validateWindowSettings(normalized)
        _windowValidationErrors.value = errors
        if (errors.isNotEmpty()) return errors

        secureStore.saveWindowSettings(normalized)
        _windowSettings.value = normalized
        _countdownText.value = countdownText(AppConfig.beijingNow())
        rescheduleAsync()
        return emptyList()
    }

    fun setReferenceLocation(
        longitude: Double,
        latitude: Double,
        actualLocation: String,
    ): List<String> {
        return setReferenceLocationForAccount(
            accountId = _currentAccountId.value,
            longitude = longitude,
            latitude = latitude,
            actualLocation = actualLocation,
        )
    }

    fun setReferenceLocationForAccount(
        accountId: String,
        longitude: Double,
        latitude: Double,
        actualLocation: String,
    ): List<String> {
        val errors = AppConfig.validateReferenceLocation(longitude, latitude, actualLocation)
        if (errors.isNotEmpty()) return errors
        val targetId = if (accountId in AccountConfig.ALL_IDS) accountId else AccountConfig.ID_PRIMARY
        val current = secureStore.loadAccount(targetId)
        val updated = current.copy(
            longitude = longitude,
            latitude = latitude,
            actualLocation = actualLocation.trim(),
        )
        secureStore.saveAccount(updated)
        reloadAccountsState()
        return emptyList()
    }

    fun setLocalNotifyEnabled(enabled: Boolean) {
        secureStore.setLocalNotifyEnabled(enabled)
        _localNotifyEnabled.value = enabled
        if (enabled) {
            LocalNotifier.ensureChannels(appContext)
        }
    }

    fun sendTestNotification() {
        LocalNotifier.notify(
            context = appContext,
            title = "晚点名助手",
            body = "通知已就绪，签到结果将在此提醒。",
            popup = true,
        )
    }

    fun dismissNotificationPopup() {
        _notificationPopup.value = null
    }

    fun saveVacation(ranges: List<VacationRange>, notify: Boolean): List<String> {
        val errors = AppConfig.validateVacationRanges(ranges)
        if (errors.isNotEmpty()) return errors
        secureStore.saveVacation(ranges)
        secureStore.setVacationNotify(notify)
        _vacationRanges.value = ranges
        _vacationNotify.value = notify
        _matchedVacation.value = AppConfig.matchedVacationRange(ranges)
        return emptyList()
    }

    fun clearHistory() {
        viewModelScope.launch {
            repository.clearHistory()
        }
    }

    private fun loadAllAccounts(): List<AccountConfig> =
        AccountConfig.ALL_IDS.map { secureStore.loadAccount(it) }

    private fun reloadAccountsState() {
        _accounts.value = loadAllAccounts()
        _visibleAccounts.value = secureStore.loadVisibleAccounts()
        _referenceLocation.value = secureStore.loadAccount(_currentAccountId.value)
    }
}
