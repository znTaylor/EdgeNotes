package com.nullptr.evernotes.ui.login

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import com.nullptr.evernotes.data.LoginResult
import com.nullptr.evernotes.data.api.MfaChallenge
import com.nullptr.evernotes.data.sync.describe
import com.nullptr.evernotes.ui.common.ModernSecureTextField
import com.nullptr.evernotes.ui.common.ModernTextField
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class LoginViewModel(private val container: AppContainer) : ViewModel() {
    var baseUrl by mutableStateOf(container.sessions.lastBaseUrl.orEmpty())
    var username by mutableStateOf(container.sessions.lastUsername ?: "admin")
    val password = TextFieldState()
    var code by mutableStateOf("")
    var useRecoveryCode by mutableStateOf(false)
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf(container.sessionEndedReason.value)
        private set
    var mfa by mutableStateOf<Pair<String, MfaChallenge>?>(null)
        private set

    init {
        container.consumeSessionEndedReason()
    }

    fun submit() {
        if (busy) return
        val pending = mfa
        if (pending == null && (baseUrl.isBlank() || username.isBlank() || password.text.isEmpty())) {
            error = "请填写服务器地址、用户名和密码"
            return
        }
        if (pending != null && code.isBlank()) {
            error = if (useRecoveryCode) "请输入恢复码" else "请输入 6 位验证码"
            return
        }
        busy = true
        error = null
        viewModelScope.launch {
            try {
                if (pending == null) {
                    when (val result = container.auth.login(baseUrl, username, password.text.toString())) {
                        is LoginResult.Success -> onLoggedIn()
                        is LoginResult.NeedsMfa -> mfa = result.baseUrl to result.challenge
                    }
                } else {
                    container.auth.completeMfa(pending.first, pending.second, code, useRecoveryCode, username)
                    onLoggedIn()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = when {
                    e is com.nullptr.evernotes.data.api.ApiException && e.status == 401 && pending == null -> "用户名或密码错误"
                    e is com.nullptr.evernotes.data.api.ApiException && e.status == 401 -> "验证码错误或已过期"
                    e is com.nullptr.evernotes.data.api.ApiException && e.status == 429 ->
                        "尝试次数过多，请 ${e.retryAfterSeconds ?: 60} 秒后再试"
                    else -> describe(e)
                }
            } finally {
                busy = false
            }
        }
    }

    fun cancelMfa() {
        mfa = null
        code = ""
        error = null
    }

    private fun onLoggedIn() {
        password.clearText()
        code = ""
        container.sync.requestSync(0)
    }
}

@Composable
fun LoginScreen(vm: LoginViewModel) {
    var showPassword by remember { mutableStateOf(false) }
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
            Spacer(Modifier.height(16.dp))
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
                        contentDescription = "EdgeNotes 图标",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.requiredSize(108.dp),
                    )
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("EdgeNotes", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                Text(
                    "连接你自己部署的 EdgeEver 服务",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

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
                            label = "服务器地址",
                            placeholder = "https://notes.example.com",
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                            supportingText = if (vm.baseUrl.trim().startsWith("http://", ignoreCase = true)) {
                                "http:// 不加密，密码和笔记可能被同一网络中的他人看到。建议使用 https://"
                            } else null,
                        )
                        ModernTextField(
                            value = vm.username,
                            onValueChange = { vm.username = it },
                            label = "用户名",
                            placeholder = "admin",
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        )
                        ModernSecureTextField(
                            state = vm.password,
                            label = "密码",
                            placeholder = "输入登录密码",
                            textObfuscationMode = if (showPassword) TextObfuscationMode.Visible else TextObfuscationMode.RevealLastTyped,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                            onKeyboardAction = { vm.submit() },
                            trailingIcon = {
                                IconButton(onClick = { showPassword = !showPassword }) {
                                    Icon(
                                        if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                        contentDescription = if (showPassword) "隐藏密码" else "显示密码",
                                    )
                                }
                            },
                        )
                    } else {
                        Text("两步验证", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (vm.useRecoveryCode) "输入一个未使用过的恢复码。" else "输入身份验证器应用中的 6 位验证码。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        ModernTextField(
                            value = vm.code,
                            onValueChange = { vm.code = it },
                            label = if (vm.useRecoveryCode) "恢复码" else "6 位验证码",
                            placeholder = if (vm.useRecoveryCode) "例如 XXXX-XXXX" else "000000",
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = if (vm.useRecoveryCode) KeyboardType.Ascii else KeyboardType.NumberPassword,
                                imeAction = ImeAction.Done,
                            ),
                        )
                        Row {
                            TextButton(onClick = { vm.useRecoveryCode = !vm.useRecoveryCode; vm.code = "" }) {
                                Text(if (vm.useRecoveryCode) "改用验证码" else "改用恢复码")
                            }
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = vm::cancelMfa) { Text("返回") }
                        }
                    }

                    vm.error?.let {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = it,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                    }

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
                            Text(if (mfa == null) "登录" else "验证", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            Text(
                "管理员默认用户名为 admin。登录后笔记会缓存到本机，离线也能查看和编辑。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 12.dp),
            )
        }
    }
}
