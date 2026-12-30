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
import cn.fzu.rollcall.model.SeatHistoryRecord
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
import cn.fzu.rollcall.seat.SeatActionType
import cn.fzu.rollcall.seat.SeatBooking
import cn.fzu.rollcall.seat.SeatClient
import cn.fzu.rollcall.seat.SeatInfo
import cn.fzu.rollcall.seat.SeatPendingEntry
import cn.fzu.rollcall.seat.SeatSafeException
import cn.fzu.rollcall.seat.SeatSafetyRules
import cn.fzu.rollcall.seat.SeatStore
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
 * 顶部功能模块模式：晚点名 / 学习中心（首页与历史页顶部切换胶囊共用）。
 */
enum class AppModuleMode {
    ROLLCALL,
    SEAT,
}

/**
 * 学习中心座位预约工作台界面状态。
 */
data class SeatWorkbenchUiState(
    val groupId: String = AccountConfig.GROUP_A,
    val accountId: String = AccountConfig.ID_PRIMARY,
    val action: SeatActionType = SeatActionType.RESERVE,
    val date: String = AppConfig.beijingToday().plusDays(SeatSafetyRules.BOOKING_ADVANCE_DAYS).toString(),
    val beginTime: String = "08:00",
    val endTime: String = "12:30",
    val selectedSeat: SeatInfo? = null,
    val selectedSeatSource: String = "",
    val catalogFloor: Int = 4,
    val catalogSeats: List<SeatInfo> = emptyList(),
    val catalogError: String? = null,
    val isCatalogLoading: Boolean = false,
    val favorites: List<SeatInfo> = emptyList(),
    val prioritySeats: List<SeatInfo> = emptyList(),
    val cancellableBookings: List<SeatBooking> = emptyList(),
    val selectedCancelBookingId: String = "",
    val makeupBookings: List<SeatBooking> = emptyList(),
    val selectedMakeupBookingId: String = "",
    val currentSlotBooking: SeatBooking? = null,
    val pendingByStudentId: Map<String, SeatPendingEntry> = emptyMap(),
    val isBusy: Boolean = false,
    val busyLabel: String = "",
    val previewTitle: String? = null,
    val previewBody: String? = null,
)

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
        val requireManualPhone: Boolean = false,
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
    private val seatStore = SeatStore(appContext)
    private val seatClient = SeatClient(secureStore, seatStore)

    private val defaultPrimary = AccountConfig(
        id = AccountConfig.ID_PRIMARY,
        displayName = AccountConfig.defaultDisplayName(AccountConfig.ID_PRIMARY),
    )

    private val _homeMode = MutableStateFlow(
        if (secureStore.getLastHomeMode() == "seat") AppModuleMode.SEAT else AppModuleMode.ROLLCALL,
    )
    val homeMode: StateFlow<AppModuleMode> = _homeMode.asStateFlow()

    private val _historyMode = MutableStateFlow(AppModuleMode.ROLLCALL)
    val historyMode: StateFlow<AppModuleMode> = _historyMode.asStateFlow()

    private val _groupAName = MutableStateFlow(secureStore.getGroupName(AccountConfig.GROUP_A))
    val groupAName: StateFlow<String> = _groupAName.asStateFlow()

    private val _groupBName = MutableStateFlow(secureStore.getGroupName(AccountConfig.GROUP_B))
    val groupBName: StateFlow<String> = _groupBName.asStateFlow()

    private val _currentAccountId = MutableStateFlow(AccountConfig.ID_PRIMARY)
    val currentAccountId: StateFlow<String> = _currentAccountId.asStateFlow()

    private val _accounts = MutableStateFlow(listOf(defaultPrimary))
    val accounts: StateFlow<List<AccountConfig>> = _accounts.asStateFlow()

    private val _visibleAccounts = MutableStateFlow(listOf(defaultPrimary))
    val visibleAccounts: StateFlow<List<AccountConfig>> = _visibleAccounts.asStateFlow()

    /** 仅暴露 A/B 两组主账号供晚点名签到模块使用（普通成员账号绝不参与晚点名）。 */
    val rollcallPrimaryAccounts: StateFlow<List<AccountConfig>> = _accounts
        .map { list -> list.filter { AccountConfig.isPrimaryId(it.id) } }
        .stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            listOf(defaultPrimary),
        )

    val enabledAccounts: StateFlow<List<AccountConfig>> = rollcallPrimaryAccounts
        .map { list -> list.filter { it.enabled } }
        .stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            listOf(defaultPrimary),
        )

    private val _seatUiState = MutableStateFlow(SeatWorkbenchUiState())
    val seatUiState: StateFlow<SeatWorkbenchUiState> = _seatUiState.asStateFlow()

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
    private var processingAutoPollJob: Job? = null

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

    val seatHistoryRecords: StateFlow<List<SeatHistoryRecord>> = repository.observeSeatHistory()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyList())

    init {
        viewModelScope.launch {
            LocalNotifier.popupEvents.collect { event ->
                _notificationPopup.value = event
            }
        }
        // 在后台线程异步预热加密存储、学习中心本机收藏与待核实表、通知渠道与链式单闹钟，避免阻塞首帧冷启动
        viewModelScope.launch(Dispatchers.IO) {
            val all = loadAllAccounts()
            val visible = secureStore.loadVisibleAccounts()
            val current = all.firstOrNull { it.id == _currentAccountId.value } ?: all.first()
            val favs = seatStore.listFavorites()
            val prios = seatStore.listPriority()
            val pendings = seatStore.listAllPending()
            _accounts.value = all
            _visibleAccounts.value = visible
            _referenceLocation.value = current
            _seatUiState.value = _seatUiState.value.copy(
                favorites = favs,
                prioritySeats = prios,
                pendingByStudentId = pendings,
            )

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

    fun setHomeMode(mode: AppModuleMode) {
        _homeMode.value = mode
        secureStore.setLastHomeMode(if (mode == AppModuleMode.SEAT) "seat" else "rollcall")
    }

    fun setHistoryMode(mode: AppModuleMode) {
        _historyMode.value = mode
    }

    fun groupDisplayName(groupId: String): String =
        if (groupId == AccountConfig.GROUP_B) _groupBName.value else _groupAName.value

    fun renameGroup(groupId: String, rawName: String) {
        secureStore.setGroupName(groupId, rawName)
        if (groupId == AccountConfig.GROUP_B) {
            _groupBName.value = secureStore.getGroupName(AccountConfig.GROUP_B)
        } else {
            _groupAName.value = secureStore.getGroupName(AccountConfig.GROUP_A)
        }
    }

    fun fullAccountLabel(account: AccountConfig): String {
        val gName = groupDisplayName(account.groupId)
        val aName = account.displayName.ifBlank { AccountConfig.defaultDisplayName(account.id) }
        return "$gName · $aName"
    }

    fun selectAccount(accountId: String) {
        if (!AccountConfig.isPrimaryId(accountId)) return
        processingAutoPollJob?.cancel()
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

    /** 供系统通知点击直达：切换到目标晚点名主账号并启动混合短信认证。 */
    fun selectAccountAndStartAuth(accountId: String) {
        if (AccountConfig.isPrimaryId(accountId)) {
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

                is SmsSendResult.NeedPhoneInput -> {
                    _smsAuthState.value = latest.copy(
                        isSendingSms = false,
                        requireManualPhone = true,
                        errorMessage = result.message,
                    )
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
            seatClient.invalidateToken(accountId)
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
        if (accountId == _currentAccountId.value && AccountConfig.isPrimaryId(accountId)) {
            refreshStatus()
        }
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
                if (status.state == CheckinRecord.STATE_SUCCESS) {
                    withContext(Dispatchers.IO) {
                        repository.syncConfirmedStatusIfProcessing(account.id, status.state)
                    }
                    processingAutoPollJob?.cancel()
                } else if (status.state == CheckinRecord.STATE_PROCESSING) {
                    scheduleProcessingStatusAutoPoll(account.id)
                }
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

    /** 学校短暂返回「处理中」时，静默只读复查状态（不重发签到），确认后自动更新为已签到。 */
    private fun scheduleProcessingStatusAutoPoll(accountId: String) {
        if (processingAutoPollJob?.isActive == true) return
        processingAutoPollJob = viewModelScope.launch {
            for (attempt in 0 until 4) {
                delay(3_000L)
                if (_currentAccountId.value != accountId) return@launch
                try {
                    val account = withContext(Dispatchers.IO) { secureStore.loadAccount(accountId) }
                    val status = repository.queryStatusOnly(account)
                    if (_currentAccountId.value != accountId) return@launch
                    _todayStatus.value = status
                    if (status.state == CheckinRecord.STATE_SUCCESS) {
                        withContext(Dispatchers.IO) {
                            repository.syncConfirmedStatusIfProcessing(accountId, status.state)
                        }
                        return@launch
                    }
                    if (status.state != CheckinRecord.STATE_PROCESSING) {
                        return@launch
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    return@launch
                }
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
                        val refreshed = repository.queryStatusOnly(account)
                        _todayStatus.value = refreshed
                        if (refreshed.state == CheckinRecord.STATE_SUCCESS) {
                            withContext(Dispatchers.IO) {
                                repository.syncConfirmedStatusIfProcessing(account.id, refreshed.state)
                            }
                        } else if (refreshed.state == CheckinRecord.STATE_PROCESSING) {
                            scheduleProcessingStatusAutoPoll(account.id)
                        }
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
        if (!AccountConfig.isPrimaryId(id)) return
        val updated = secureStore.loadAccount(id).copy(enabled = enabled)
        secureStore.saveAccount(updated)
        reloadAccountsState()
        rescheduleAsync()
    }

    fun saveAccount(config: AccountConfig): List<String> {
        val errors = if (config.isGroupPrimary) {
            AppConfig.validateCredentials(config)
        } else {
            buildList {
                if (config.username.isBlank() || config.password.isBlank()) {
                    add("学习中心成员账号请填写学号与密码。")
                }
            }
        }
        if (errors.isNotEmpty()) return errors
        val previous = secureStore.loadAccount(config.id)
        if (previous.username.isNotBlank() && previous.username != config.username) {
            secureStore.clearSsoCookies(config.id)
        }
        val normalized = if (config.isGroupPrimary) config else config.copy(enabled = false)
        secureStore.saveAccount(normalized)
        secureStore.setAccountAdded(config.id, true)
        repository.invalidateSessionToken(config.id)
        seatClient.invalidateToken(config.id)
        _authRequiredMessage.value = null
        reloadAccountsState()
        if (config.isGroupPrimary) {
            rescheduleAsync()
        }
        return emptyList()
    }

    fun nextAddableAccountIdInGroup(groupId: String): String? =
        AccountConfig.addableIdsForGroup(groupId).firstOrNull { !secureStore.isAccountAdded(it) }

    fun addAccountToGroup(groupId: String): String? {
        val id = nextAddableAccountIdInGroup(groupId) ?: return null
        val fresh = AccountConfig(
            id = id,
            displayName = AccountConfig.defaultDisplayName(id),
            enabled = false,
        )
        secureStore.saveAccount(fresh)
        secureStore.setAccountAdded(id, true)
        reloadAccountsState()
        return id
    }

    /** 弹窗填写完成后直接校验并创建分组账号，避免在列表中产生空白占位卡片。 */
    fun addAccountToGroupWithConfig(
        groupId: String,
        displayName: String,
        username: String,
        password: String,
    ): Pair<String?, List<String>> {
        val id = nextAddableAccountIdInGroup(groupId)
            ?: return null to listOf("该分组账号数量已达上限（最多 ${AccountConfig.MAX_ACCOUNTS_PER_GROUP} 个）。")
        val cleanUser = username.trim()
        if (cleanUser.isEmpty() || password.isBlank()) {
            return null to listOf("请填写学号与密码。")
        }
        val fresh = AccountConfig(
            id = id,
            displayName = displayName.trim().ifBlank { AccountConfig.defaultDisplayName(id) },
            username = cleanUser,
            password = password,
            enabled = false,
        )
        secureStore.saveAccount(fresh)
        secureStore.setAccountAdded(id, true)
        reloadAccountsState()
        return id to emptyList()
    }

    fun removeAccount(id: String): Boolean {
        if (AccountConfig.isPrimaryId(id) || id !in AccountConfig.ADDABLE_IDS) return false
        secureStore.clearAccount(id)
        secureStore.setAccountAdded(id, false)
        repository.invalidateSessionToken(id)
        seatClient.invalidateToken(id)
        reloadAccountsState()
        if (_seatUiState.value.accountId == id) {
            val fallback = AccountConfig.primaryIdForGroup(AccountConfig.groupOf(id))
            _seatUiState.value = _seatUiState.value.copy(
                accountId = fallback,
                selectedSeat = null,
                selectedSeatSource = "",
                cancellableBookings = emptyList(),
                selectedCancelBookingId = "",
                makeupBookings = emptyList(),
                selectedMakeupBookingId = "",
                currentSlotBooking = null,
            )
        }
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

    fun clearSeatHistory() {
        viewModelScope.launch {
            repository.clearSeatHistory()
        }
    }

    // ==================== 学习中心工作台业务编排 ====================

    fun selectSeatGroup(groupId: String) {
        val targetGroup = if (groupId == AccountConfig.GROUP_B) AccountConfig.GROUP_B else AccountConfig.GROUP_A
        val groupAccs = _visibleAccounts.value.filter { it.groupId == targetGroup }
        val nextAccId = groupAccs.firstOrNull()?.id ?: AccountConfig.primaryIdForGroup(targetGroup)
        _seatUiState.value = _seatUiState.value.copy(
            groupId = targetGroup,
            accountId = nextAccId,
            selectedSeat = null,
            selectedSeatSource = "",
            cancellableBookings = emptyList(),
            selectedCancelBookingId = "",
            makeupBookings = emptyList(),
            selectedMakeupBookingId = "",
            currentSlotBooking = null,
        )
    }

    fun selectSeatAccount(accountId: String) {
        if (accountId !in AccountConfig.ALL_IDS) return
        _seatUiState.value = _seatUiState.value.copy(
            groupId = AccountConfig.groupOf(accountId),
            accountId = accountId,
            selectedSeat = null,
            selectedSeatSource = "",
            cancellableBookings = emptyList(),
            selectedCancelBookingId = "",
            makeupBookings = emptyList(),
            selectedMakeupBookingId = "",
            currentSlotBooking = null,
        )
    }

    fun selectSeatAction(action: SeatActionType) {
        _seatUiState.value = _seatUiState.value.copy(action = action)
        when (action) {
            SeatActionType.CANCEL -> if (_seatUiState.value.cancellableBookings.isEmpty()) refreshCancellableBookings()
            SeatActionType.MAKEUP -> if (_seatUiState.value.makeupBookings.isEmpty()) refreshMakeupBookings()
            SeatActionType.SIGNIN -> refreshCurrentSlotBooking(signOut = false)
            SeatActionType.SIGNOUT -> refreshCurrentSlotBooking(signOut = true)
            SeatActionType.RESERVE -> Unit
        }
    }

    fun setSeatDate(date: String) {
        _seatUiState.value = _seatUiState.value.copy(
            date = date,
            selectedSeat = null,
            selectedSeatSource = "",
            catalogSeats = emptyList(),
            catalogError = null,
        )
    }

    fun setSeatTimeRange(begin: String, end: String) {
        val bMin = SeatSafetyRules.parseHalfHourMinutes(begin)
        val validEnds = SeatSafetyRules.validEndSlotsFor(begin)
        val finalEnd = when {
            end in validEnds -> end
            validEnds.isNotEmpty() -> {
                val target = (bMin + SeatSafetyRules.MAX_RESERVE_MINUTES).coerceAtMost(SeatSafetyRules.CLOSE_MINUTES)
                val targetStr = "%02d:%02d".format(target / 60, target % 60)
                if (targetStr in validEnds) targetStr else validEnds.last()
            }
            else -> end
        }
        _seatUiState.value = _seatUiState.value.copy(
            beginTime = begin,
            endTime = finalEnd,
            selectedSeat = null,
            selectedSeatSource = "",
            catalogSeats = emptyList(),
            catalogError = null,
        )
    }

    fun loadSeatCatalog(floor: Int) {
        val cur = _seatUiState.value
        val account = secureStore.loadAccount(cur.accountId)
        _seatUiState.value = cur.copy(
            catalogFloor = floor,
            catalogError = null,
            isCatalogLoading = true,
        )
        viewModelScope.launch {
            try {
                val list = withContext(Dispatchers.IO) {
                    seatClient.listSeatCatalog(account, cur.date, cur.beginTime, cur.endTime, floor)
                }
                _seatUiState.value = _seatUiState.value.copy(
                    catalogFloor = floor,
                    catalogSeats = list,
                    catalogError = null,
                    isCatalogLoading = false,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: InteractiveAuthRequiredException) {
                _seatUiState.value = _seatUiState.value.copy(
                    isCatalogLoading = false,
                    catalogError = "需要完成短信验证",
                )
                startInteractiveAuth(account.id)
            } catch (e: Exception) {
                val msg = e.message ?: "查询楼层空位失败"
                _seatUiState.value = _seatUiState.value.copy(
                    isCatalogLoading = false,
                    catalogError = msg,
                )
                _authToastEvents.tryEmit(msg)
            }
        }
    }

    fun pickLiveSeat(seat: SeatInfo) {
        _seatUiState.value = _seatUiState.value.copy(
            selectedSeat = seat,
            selectedSeatSource = "手动选定",
        )
    }

    fun resolveSeatByPriority() {
        val cur = _seatUiState.value
        if (cur.isBusy) return
        val account = secureStore.loadAccount(cur.accountId)
        _seatUiState.value = cur.copy(isBusy = true, busyLabel = "正在按优先级查找实时空位…")
        viewModelScope.launch {
            try {
                val chosen = withContext(Dispatchers.IO) {
                    seatClient.resolvePriority(account, cur.date, cur.beginTime, cur.endTime)
                }
                _seatUiState.value = _seatUiState.value.copy(
                    selectedSeat = chosen,
                    selectedSeatSource = "优先级命中",
                    isBusy = false,
                    busyLabel = "",
                )
                _authToastEvents.tryEmit("命中空位：${chosen.displayLabel}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: InteractiveAuthRequiredException) {
                _seatUiState.value = _seatUiState.value.copy(isBusy = false, busyLabel = "")
                startInteractiveAuth(account.id)
            } catch (e: Exception) {
                _seatUiState.value = _seatUiState.value.copy(isBusy = false, busyLabel = "")
                _authToastEvents.tryEmit(e.message ?: "按优先级查询空位失败")
            }
        }
    }

    fun toggleSeatFavorite(seat: SeatInfo) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val current = seatStore.listFavorites()
                val exists = current.any { it.id == seat.id && it.floor == seat.floor }
                val updated = if (exists) seatStore.removeFavorite(seat) else seatStore.addFavorite(seat)
                _seatUiState.value = _seatUiState.value.copy(favorites = updated)
                _authToastEvents.tryEmit(
                    if (exists) "已取消收藏 ${seat.displayLabel}" else "已收藏 ${seat.displayLabel}",
                )
            } catch (e: Exception) {
                _authToastEvents.tryEmit(e.message ?: "收藏操作失败")
            }
        }
    }

    fun addSeatToPriority(seat: SeatInfo) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val cur = seatStore.listPriority().toMutableList()
                if (cur.any { it.id == seat.id && it.floor == seat.floor }) return@launch
                cur.add(seat.copy(available = false))
                val saved = seatStore.savePriority(cur)
                _seatUiState.value = _seatUiState.value.copy(prioritySeats = saved)
                _authToastEvents.tryEmit("已加入优先级：${seat.displayLabel}")
            } catch (e: Exception) {
                _authToastEvents.tryEmit(e.message ?: "保存优先级失败")
            }
        }
    }

    fun movePrioritySeat(index: Int, delta: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            val cur = seatStore.listPriority().toMutableList()
            val target = index + delta
            if (index !in cur.indices || target !in cur.indices) return@launch
            val item = cur.removeAt(index)
            cur.add(target, item)
            val saved = seatStore.savePriority(cur)
            _seatUiState.value = _seatUiState.value.copy(prioritySeats = saved)
        }
    }

    fun removePrioritySeat(index: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            val cur = seatStore.listPriority().toMutableList()
            if (index !in cur.indices) return@launch
            cur.removeAt(index)
            val saved = seatStore.savePriority(cur)
            _seatUiState.value = _seatUiState.value.copy(prioritySeats = saved)
        }
    }

    fun refreshCancellableBookings() {
        val cur = _seatUiState.value
        val account = secureStore.loadAccount(cur.accountId)
        if (account.username.isBlank() || account.password.isBlank()) return
        _seatUiState.value = cur.copy(isBusy = true, busyLabel = "正在查询可取消预约…")
        viewModelScope.launch {
            try {
                val list = withContext(Dispatchers.IO) { seatClient.listCancellable(account) }
                _seatUiState.value = _seatUiState.value.copy(
                    cancellableBookings = list,
                    selectedCancelBookingId = list.firstOrNull()?.id.orEmpty(),
                    isBusy = false,
                    busyLabel = "",
                )
                if (list.isEmpty()) _authToastEvents.tryEmit("当前没有可取消的预约")
            } catch (e: CancellationException) {
                throw e
            } catch (e: InteractiveAuthRequiredException) {
                _seatUiState.value = _seatUiState.value.copy(isBusy = false, busyLabel = "")
                startInteractiveAuth(account.id)
            } catch (e: Exception) {
                _seatUiState.value = _seatUiState.value.copy(isBusy = false, busyLabel = "")
                _authToastEvents.tryEmit(e.message ?: "查询可取消预约失败")
            }
        }
    }

    fun selectCancelBooking(bookingId: String) {
        _seatUiState.value = _seatUiState.value.copy(selectedCancelBookingId = bookingId)
    }

    fun refreshMakeupBookings() {
        val cur = _seatUiState.value
        val account = secureStore.loadAccount(cur.accountId)
        if (account.username.isBlank() || account.password.isBlank()) return
        _seatUiState.value = cur.copy(isBusy = true, busyLabel = "正在查询可补签记录…")
        viewModelScope.launch {
            try {
                val list = withContext(Dispatchers.IO) { seatClient.listMakeupable(account) }
                _seatUiState.value = _seatUiState.value.copy(
                    makeupBookings = list,
                    selectedMakeupBookingId = list.firstOrNull()?.id.orEmpty(),
                    isBusy = false,
                    busyLabel = "",
                )
                if (list.isEmpty()) _authToastEvents.tryEmit("当前没有符合补签条件的记录")
            } catch (e: CancellationException) {
                throw e
            } catch (e: InteractiveAuthRequiredException) {
                _seatUiState.value = _seatUiState.value.copy(isBusy = false, busyLabel = "")
                startInteractiveAuth(account.id)
            } catch (e: Exception) {
                _seatUiState.value = _seatUiState.value.copy(isBusy = false, busyLabel = "")
                _authToastEvents.tryEmit(e.message ?: "查询补签记录失败")
            }
        }
    }

    fun selectMakeupBooking(bookingId: String) {
        _seatUiState.value = _seatUiState.value.copy(selectedMakeupBookingId = bookingId)
    }

    fun refreshCurrentSlotBooking(signOut: Boolean) {
        val cur = _seatUiState.value
        val account = secureStore.loadAccount(cur.accountId)
        if (account.username.isBlank() || account.password.isBlank()) {
            _seatUiState.value = cur.copy(currentSlotBooking = null)
            return
        }
        viewModelScope.launch {
            try {
                val matched = withContext(Dispatchers.IO) {
                    seatClient.findCurrentSlotBooking(account, signOut)
                }
                _seatUiState.value = _seatUiState.value.copy(currentSlotBooking = matched)
            } catch (_: Exception) {
                // 仅静默探测展示，真正预览或确认时再抛明确提示或触发短信认证
            }
        }
    }

    fun previewCurrentSeatAction() {
        val cur = _seatUiState.value
        if (cur.isBusy) return
        val account = secureStore.loadAccount(cur.accountId)
        _seatUiState.value = cur.copy(isBusy = true, busyLabel = "正在核验并生成只读预览…")
        viewModelScope.launch {
            try {
                val bookingId = when (cur.action) {
                    SeatActionType.CANCEL -> cur.selectedCancelBookingId
                    SeatActionType.MAKEUP -> cur.selectedMakeupBookingId
                    else -> ""
                }
                val result = withContext(Dispatchers.IO) {
                    seatClient.preview(
                        account = account,
                        action = cur.action,
                        date = cur.date,
                        begin = cur.beginTime,
                        end = cur.endTime,
                        floor = cur.selectedSeat?.floor.orEmpty(),
                        seatId = cur.selectedSeat?.id.orEmpty(),
                        bookingId = bookingId,
                    )
                }
                _seatUiState.value = _seatUiState.value.copy(
                    isBusy = false,
                    busyLabel = "",
                    previewTitle = "只读预览 · ${cur.action.label}",
                    previewBody = "账号：${fullAccountLabel(account)}（${account.username}）\n${result.message}",
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: InteractiveAuthRequiredException) {
                _seatUiState.value = _seatUiState.value.copy(isBusy = false, busyLabel = "")
                startInteractiveAuth(account.id)
            } catch (e: Exception) {
                _seatUiState.value = _seatUiState.value.copy(isBusy = false, busyLabel = "")
                _authToastEvents.tryEmit(e.message ?: "预览核验失败")
            }
        }
    }

    fun executeCurrentSeatAction() {
        val cur = _seatUiState.value
        if (cur.isBusy) return
        val account = secureStore.loadAccount(cur.accountId)
        val accLabel = fullAccountLabel(account)
        _seatUiState.value = cur.copy(isBusy = true, busyLabel = "正在向学校提交${cur.action.label}…")
        viewModelScope.launch {
            val bookingId = when (cur.action) {
                SeatActionType.CANCEL -> cur.selectedCancelBookingId
                SeatActionType.MAKEUP -> cur.selectedMakeupBookingId
                else -> ""
            }
            try {
                val result = withContext(Dispatchers.IO) {
                    seatClient.execute(
                        account = account,
                        accountDisplayLabel = accLabel,
                        action = cur.action,
                        date = cur.date,
                        begin = cur.beginTime,
                        end = cur.endTime,
                        floor = cur.selectedSeat?.floor.orEmpty(),
                        seatId = cur.selectedSeat?.id.orEmpty(),
                        bookingId = bookingId,
                    )
                }
                withContext(Dispatchers.IO) {
                    repository.recordSeatHistory(
                        SeatHistoryRecord(
                            date = AppConfig.beijingToday().toString(),
                            accountId = account.id,
                            accountLabel = accLabel,
                            actionType = cur.action.historyCode,
                            success = true,
                            detail = result.historyDetail,
                            createdAt = System.currentTimeMillis(),
                        ),
                    )
                }
                val updatedPending = withContext(Dispatchers.IO) { seatStore.listAllPending() }
                _seatUiState.value = _seatUiState.value.copy(
                    isBusy = false,
                    busyLabel = "",
                    pendingByStudentId = updatedPending,
                    selectedSeat = if (cur.action == SeatActionType.RESERVE) null else _seatUiState.value.selectedSeat,
                    selectedSeatSource = if (cur.action == SeatActionType.RESERVE) "" else _seatUiState.value.selectedSeatSource,
                )
                _authToastEvents.tryEmit("${cur.action.label}成功")
                if (cur.action == SeatActionType.CANCEL) refreshCancellableBookings()
                if (cur.action == SeatActionType.MAKEUP) refreshMakeupBookings()
            } catch (e: CancellationException) {
                throw e
            } catch (e: InteractiveAuthRequiredException) {
                _seatUiState.value = _seatUiState.value.copy(isBusy = false, busyLabel = "")
                startInteractiveAuth(account.id)
            } catch (e: Exception) {
                val updatedPending = withContext(Dispatchers.IO) { seatStore.listAllPending() }
                val errMsg = e.message ?: "${cur.action.label}未完成"
                if (e is SeatSafeException && errMsg.contains("未确认")) {
                    withContext(Dispatchers.IO) {
                        repository.recordSeatHistory(
                            SeatHistoryRecord(
                                date = AppConfig.beijingToday().toString(),
                                accountId = account.id,
                                accountLabel = accLabel,
                                actionType = cur.action.historyCode,
                                success = false,
                                detail = "结果待核实",
                                createdAt = System.currentTimeMillis(),
                            ),
                        )
                    }
                }
                _seatUiState.value = _seatUiState.value.copy(
                    isBusy = false,
                    busyLabel = "",
                    pendingByStudentId = updatedPending,
                )
                _authToastEvents.tryEmit(errMsg)
            }
        }
    }

    fun resolveSeatPending(studentId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            seatStore.clearPending(studentId)
            val updated = seatStore.listAllPending()
            _seatUiState.value = _seatUiState.value.copy(pendingByStudentId = updated)
            _authToastEvents.tryEmit("已解除待核实锁定")
        }
    }

    fun dismissSeatPreview() {
        _seatUiState.value = _seatUiState.value.copy(previewTitle = null, previewBody = null)
    }

    private fun loadAllAccounts(): List<AccountConfig> =
        AccountConfig.ALL_IDS.map { secureStore.loadAccount(it) }

    private fun reloadAccountsState() {
        _accounts.value = loadAllAccounts()
        _visibleAccounts.value = secureStore.loadVisibleAccounts()
        _referenceLocation.value = secureStore.loadAccount(_currentAccountId.value)
    }
}
