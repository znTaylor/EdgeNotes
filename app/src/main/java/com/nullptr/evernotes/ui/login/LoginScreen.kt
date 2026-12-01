package com.nullptr.evernotes.ui.login

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nullptr.evernotes.AppContainer
import com.nullptr.evernotes.R
import com.nullptr.evernotes.data.LocalWorkspaceRules
import com.nullptr.evernotes.data.LoginResult
import com.nullptr.evernotes.data.LoginStep
import com.nullptr.evernotes.data.api.MfaChallenge
import com.nullptr.evernotes.data.sync.describe
import com.nullptr.evernotes.i18n.AppI18n
import com.nullptr.evernotes.i18n.LocalAppLanguage
import com.nullptr.evernotes.i18n.ResolvedLanguage
import com.nullptr.evernotes.i18n.tr
import com.nullptr.evernotes.ui.common.ModernSecureTextField
import com.nullptr.evernotes.ui.common.ModernTextField
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal data class LoginFormState(
    val step: LoginStep = LoginStep.ChooseMode,
    val busy: Boolean = false,
    val error: String? = null,
    val mfa: Pair<String, MfaChallenge>? = null,
    val code: String = "",
    val useRecoveryCode: Boolean = false,
)

internal class LoginFormController(
    private val scope: CoroutineScope,
    initialState: LoginFormState = LoginFormState(),
    private val onStateChanged: (LoginFormState) -> Unit = {},
) {
    var state: LoginFormState = initialState
        private set
    var actionToken: Long = 0L
        private set
    private var activeJob: Job? = null

    private fun updateState(transform: LoginFormState.() -> LoginFormState) {
        state = state.transform()
        onStateChanged(state)
    }

    fun selectCloudMode() {
        if (state.busy) return
        updateState { copy(step = LoginStep.CloudForm, error = null) }
    }

    private fun cancelActiveAuthAction() {
        actionToken++
        activeJob?.cancel()
        activeJob = null
    }

    private fun resetMfaAndCancel(nextStep: LoginStep = state.step) {
        cancelActiveAuthAction()
        updateState {
            copy(
                step = nextStep,
                busy = false,
                error = null,
                mfa = null,
                code = "",
                useRecoveryCode = false,
            )
        }
    }

    fun backToModeChoice() = resetMfaAndCancel(nextStep = LoginStep.ChooseMode)

    fun cancelMfa() = resetMfaAndCancel()

    fun setCode(value: String) {
        updateState { copy(code = value) }
    }

    fun setUseRecoveryCode(value: Boolean) {
        updateState { copy(useRecoveryCode = value) }
    }

    fun setError(message: String?) {
        updateState { copy(error = message) }
    }

    fun clearCode() {
        updateState { copy(code = "") }
    }

    fun setMfaIfActive(token: Long, challenge: Pair<String, MfaChallenge>) {
        if (actionToken == token) {
            updateState { copy(mfa = challenge) }
        }
    }

    fun launchAuthAction(
        onError: (Exception) -> String,
        block: suspend (token: Long) -> Unit,
    ): Job? {
        if (state.busy) return null
        val token = ++actionToken
        updateState { copy(busy = true, error = null) }
        val job = scope.launch {
            try {
                block(token)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (actionToken == token) {
                    updateState { copy(error = onError(e)) }
                }
            } finally {
                if (actionToken == token) {
                    activeJob = null
                    updateState { copy(busy = false) }
                }
            }
        }
        if (actionToken == token && job.isActive) {
            activeJob = job
        }
        return job
    }
}

internal enum class CloudFormBackAction {
    CancelMfa,
    NavigateBackToSettings,
    BackToModeChoice,
    SystemDefault,
}

internal fun resolveCloudFormBackAction(
    directCloudLogin: Boolean,
    hasMfaChallenge: Boolean,
    hasNavigateBack: Boolean,
): CloudFormBackAction = when {
    hasMfaChallenge -> CloudFormBackAction.CancelMfa
    directCloudLogin && hasNavigateBack -> CloudFormBackAction.NavigateBackToSettings
    directCloudLogin -> CloudFormBackAction.SystemDefault
    else -> CloudFormBackAction.BackToModeChoice
}

internal fun resolveCloudFormBackLabel(
    directCloudLogin: Boolean,
    hasMfaChallenge: Boolean,
    hasNavigateBack: Boolean,
    lang: ResolvedLanguage = AppI18n.current(),
): String = when {
    hasMfaChallenge -> if (lang.isEnglish) "Back to Sign In" else "返回登录"
    directCloudLogin && hasNavigateBack -> if (lang.isEnglish) "Back to Settings" else "返回设置"
    else -> if (lang.isEnglish) "Back to Mode Selection" else "返回选择模式"
}

class LoginViewModel(
    private val container: AppContainer,
    val directCloudLogin: Boolean = false,
) : ViewModel() {
    var baseUrl by mutableStateOf(container.sessions.lastBaseUrl.orEmpty())
    var username by mutableStateOf(container.sessions.lastUsername ?: "admin")
    val password = TextFieldState()

    private val controller: LoginFormController
    private var uiState by mutableStateOf(LoginFormState())

    val step: LoginStep get() = uiState.step
    val busy: Boolean get() = uiState.busy
    val error: String? get() = uiState.error
    val mfa: Pair<String, MfaChallenge>? get() = uiState.mfa
    var code: String
        get() = uiState.code
        set(value) = controller.setCode(value)
    var useRecoveryCode: Boolean
        get() = uiState.useRecoveryCode
        set(value) = controller.setUseRecoveryCode(value)

    init {
        val endedReason = container.sessionEndedReason.value
        val initialStep = LocalWorkspaceRules.resolveInitialLoginStep(
            hasSessionEndedReason = endedReason != null,
            directCloudLogin = directCloudLogin,
        )
        container.consumeSessionEndedReason()
        val initial = LoginFormState(step = initialStep, error = endedReason)
        uiState = initial
        controller = LoginFormController(
            scope = viewModelScope,
            initialState = initial,
            onStateChanged = { uiState = it },
        )
    }

    fun selectCloudMode() = controller.selectCloudMode()

    fun backToModeChoice() = controller.backToModeChoice()

    fun enterLocalMode() {
        controller.launchAuthAction(onError = ::describe) {
            container.auth.enterLocalMode()
        }
    }

    fun submit() {
        if (busy) return
        val pending = mfa
        if (pending == null && (baseUrl.isBlank() || username.isBlank() || password.text.isEmpty())) {
            controller.setError(AppI18n.t("请填写服务器地址、用户名和密码", "Please enter the server URL, username, and password"))
            return
        }
        if (pending != null && code.isBlank()) {
            controller.setError(
                if (useRecoveryCode) AppI18n.t("请输入恢复码", "Please enter a recovery code")
                else AppI18n.t("请输入 6 位验证码", "Please enter the 6-digit verification code"),
            )
            return
        }
        controller.launchAuthAction(
            onError = { e ->
                when {
                    e is com.nullptr.evernotes.data.api.ApiException && e.status == 401 && pending == null ->
                        AppI18n.t("用户名或密码错误", "Incorrect username or password")
                    e is com.nullptr.evernotes.data.api.ApiException && e.status == 401 ->
                        AppI18n.t("验证码错误或已过期", "Invalid or expired verification code")
                    e is com.nullptr.evernotes.data.api.ApiException && e.status == 429 -> {
                        val waitSec = e.retryAfterSeconds ?: 60
                        AppI18n.t("尝试次数过多，请 $waitSec 秒后再试", "Too many attempts. Please try again in ${waitSec}s")
                    }
                    else -> describe(e)
                }
            },
        ) { token ->
            if (pending == null) {
                when (val result = container.auth.login(baseUrl, username, password.text.toString())) {
                    is LoginResult.Success -> if (controller.actionToken == token) onLoggedIn()
                    is LoginResult.NeedsMfa -> controller.setMfaIfActive(token, result.baseUrl to result.challenge)
                }
            } else {
                container.auth.completeMfa(pending.first, pending.second, code, useRecoveryCode, username)
                if (controller.actionToken == token) onLoggedIn()
            }
        }
    }

    fun cancelMfa() = controller.cancelMfa()

    private fun onLoggedIn() {
        password.clearText()
        controller.clearCode()
        container.sync.requestSync(0)
    }
}

@Composable
fun LoginScreen(vm: LoginViewModel, onNavigateBack: (() -> Unit)? = null) {
    val lang = LocalAppLanguage.current
    var showPassword by remember { mutableStateOf(false) }
    val backAction = resolveCloudFormBackAction(
        directCloudLogin = vm.directCloudLogin,
        hasMfaChallenge = vm.mfa != null,
        hasNavigateBack = onNavigateBack != null,
    )
    val backLabel = resolveCloudFormBackLabel(
        directCloudLogin = vm.directCloudLogin,
        hasMfaChallenge = vm.mfa != null,
        hasNavigateBack = onNavigateBack != null,
        lang = lang,
    )
    val handleCloudBack: () -> Unit = {
        when (backAction) {
            CloudFormBackAction.CancelMfa -> vm.cancelMfa()
            CloudFormBackAction.NavigateBackToSettings -> onNavigateBack?.invoke()
            CloudFormBackAction.BackToModeChoice -> vm.backToModeChoice()
            CloudFormBackAction.SystemDefault -> Unit
        }
    }

    BackHandler(
        enabled = vm.step == LoginStep.CloudForm && backAction != CloudFormBackAction.SystemDefault,
        onBack = handleCloudBack,
    )

    Scaffold { padding ->
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 28.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            val showTopBack = vm.step == LoginStep.CloudForm && backAction != CloudFormBackAction.SystemDefault
            if (showTopBack) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    IconButton(onClick = handleCloudBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = backLabel)
                    }
                    Text(
                        text = backLabel,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = handleCloudBack)
                            .padding(horizontal = 6.dp, vertical = 8.dp),
                    )
                }
            } else {
                Spacer(Modifier.height(16.dp))
            }
            Surface(
                shape = RoundedCornerShape(20.dp),
                shadowElevation = 4.dp,
                border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                modifier = Modifier
                    .size(72.dp)
                    .clip(RoundedCornerShape(20.dp)),
            ) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                    Image(
                        painter = painterResource(R.drawable.ic_launcher_background),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.requiredSize(108.dp),
                    )
                    Image(
                        painter = painterResource(R.drawable.ic_launcher_foreground),
                        contentDescription = tr("EdgeNotes 图标", "EdgeNotes icon"),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.requiredSize(108.dp),
                    )
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("EdgeNotes", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                Text(
                    if (vm.step == LoginStep.ChooseMode) {
                        tr("选择你的笔记存储方式", "Choose how to store your notes")
                    } else {
                        tr("连接你自己部署的 EdgeEver 服务", "Connect to your self-hosted EdgeEver server")
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (vm.step == LoginStep.ChooseMode) {
                ModeOptionCard(
                    icon = Icons.Default.Smartphone,
                    title = tr("本地模式（纯本机存储）", "Local Mode (On-Device Storage)"),
                    subtitle = tr(
                        "无需服务器和账号，笔记与图片仅保存在本机，随时可在设置中切换",
                        "No server or account needed. Notes and images stay on this device; switch anytime in Settings.",
                    ),
                    busy = vm.busy,
                    enabled = !vm.busy,
                    onClick = vm::enterLocalMode,
                )
                ModeOptionCard(
                    icon = Icons.Default.Cloud,
                    title = tr("连接 Cloudflare（EdgeEver 服务）", "Connect to Cloudflare (EdgeEver)"),
                    subtitle = tr(
                        "连接自建 EdgeEver 实例，支持多设备同步、AI 助手、语音速记与公开分享",
                        "Connect a self-hosted EdgeEver instance for multi-device sync, AI assistant, voice notes, and public sharing.",
                    ),
                    busy = false,
                    enabled = !vm.busy,
                    onClick = vm::selectCloudMode,
                )
                vm.error?.let { LoginErrorBanner(it) }
            } else {
                val mfa = vm.mfa
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        if (mfa == null) {
                            ModernTextField(
                                value = vm.baseUrl,
                                onValueChange = { vm.baseUrl = it },
                                label = tr("服务器地址", "Server URL"),
                                placeholder = "https://notes.example.com",
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                                supportingText = if (vm.baseUrl.trim().startsWith("http://", ignoreCase = true)) {
                                    tr(
                                        "http:// 不加密，密码和笔记可能被同一网络中的他人看到。建议使用 https://",
                                        "http:// is unencrypted—others on the same network may see your password and notes. Use https:// instead.",
                                    )
                                } else null,
                            )
                            ModernTextField(
                                value = vm.username,
                                onValueChange = { vm.username = it },
                                label = tr("用户名", "Username"),
                                placeholder = "admin",
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                            )
                            ModernSecureTextField(
                                state = vm.password,
                                label = tr("密码", "Password"),
                                placeholder = tr("输入登录密码", "Enter password"),
                                textObfuscationMode = if (showPassword) TextObfuscationMode.Visible else TextObfuscationMode.RevealLastTyped,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                                onKeyboardAction = { vm.submit() },
                                trailingIcon = {
                                    IconButton(onClick = { showPassword = !showPassword }) {
                                        Icon(
                                            if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                            contentDescription = if (showPassword) tr("隐藏密码", "Hide password") else tr("显示密码", "Show password"),
                                        )
                                    }
                                },
                            )
                        } else {
                            Text(tr("两步验证", "Two-Factor Authentication"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(
                                if (vm.useRecoveryCode) {
                                    tr("输入一个未使用过的恢复码。", "Enter an unused recovery code.")
                                } else {
                                    tr("输入身份验证器应用中的 6 位验证码。", "Enter the 6-digit code from your authenticator app.")
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            ModernTextField(
                                value = vm.code,
                                onValueChange = { vm.code = it },
                                label = if (vm.useRecoveryCode) tr("恢复码", "Recovery Code") else tr("6 位验证码", "6-Digit Code"),
                                placeholder = if (vm.useRecoveryCode) tr("例如 XXXX-XXXX", "e.g. XXXX-XXXX") else "000000",
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = if (vm.useRecoveryCode) KeyboardType.Ascii else KeyboardType.NumberPassword,
                                    imeAction = ImeAction.Done,
                                ),
                            )
                            Row {
                                TextButton(onClick = { vm.useRecoveryCode = !vm.useRecoveryCode; vm.code = "" }) {
                                    Text(if (vm.useRecoveryCode) tr("改用验证码", "Use authenticator code") else tr("改用恢复码", "Use recovery code"))
                                }
                                Spacer(Modifier.weight(1f))
                                TextButton(onClick = vm::cancelMfa) { Text(tr("返回", "Back")) }
                            }
                        }

                        vm.error?.let { LoginErrorBanner(it) }

                        Button(
                            onClick = vm::submit,
                            enabled = !vm.busy,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp),
                        ) {
                            if (vm.busy) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                            } else {
                                Text(if (mfa == null) tr("登录", "Sign In") else tr("验证", "Verify"), fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }

                Text(
                    tr(
                        "管理员默认用户名为 admin。登录后笔记会缓存到本机，离线也能查看和编辑。",
                        "Default admin username is admin. After signing in, notes are cached locally for offline viewing and editing.",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 12.dp),
                )

                if (!vm.directCloudLogin) {
                    TextButton(onClick = vm::enterLocalMode, enabled = !vm.busy) {
                        Text(tr("或先使用本地模式", "Or start in Local Mode"))
                    }
                }
            }
        }
    }
}

@Composable
private fun ModeOptionCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    busy: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.padding(18.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (busy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                )
            } else {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun LoginErrorBanner(message: String) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = message,
            color = MaterialTheme.colorScheme.onErrorContainer,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }
}
