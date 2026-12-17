package cn.campuslink.app.ui.screens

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import cn.campuslink.app.ui.AppViewModel
import cn.campuslink.app.ui.AuthScreenMode
import cn.campuslink.app.ui.UiState
import cn.campuslink.app.ui.theme.AppTextField
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import cn.campuslink.app.ui.theme.AppField
import cn.campuslink.app.ui.theme.AppButton
import cn.campuslink.app.ui.theme.AppTopBar
import cn.campuslink.app.ui.theme.AppColor
import cn.campuslink.app.ui.theme.AppText
import cn.campuslink.app.ui.theme.AppButtonKind
import cn.campuslink.app.ui.theme.Tok

/**
 * 登录 / 注册。
 *
 * 整屏流程而非 Tab 内嵌：登录是"为了云同步"的一次性动作，
 * 做完就该回到原来的页面，套在 Tab 里会挡住背后的内容。
 *
 * 账号只服务于云同步，账号对外不可见；
 * 界面上只显示注册时填的用户名（自动补的邮箱域名不展示）。
 */
@Composable
fun AuthScreen(
    vm: AppViewModel,
    state: UiState,
    mode: AuthScreenMode,
    onClose: () -> Unit,
) {
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }

    val isRegister = mode == AuthScreenMode.REGISTER

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        AppTopBar(title = if (isRegister) "注册" else "登录", onBack = onClose)

        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Tok.Space.page),
        ) {
            Spacer(Modifier.height(Tok.Space.sm))
            Text(
                if (isRegister) {
                    "注册后即可把课表同步到云端，换设备不丢。"
                } else {
                    "登录后可把课表同步到云端。"
                },
                style = Tok.TypeScale.callout,
                color = AppText.secondary(),
            )
            Spacer(Modifier.height(Tok.Space.xl))

            // 标签常驻在输入框上方。用 placeholder 顶替标签的话，
            // 一开始输入标签就消失 —— 填到第三个框时已经忘了在填什么。
            AppField(
                value = username,
                onValueChange = { username = it },
                label = "用户名",
                placeholder = if (isRegister) "4~64 位，登录用" else null,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(Tok.Space.lg))

            var passwordVisible by remember { mutableStateOf(false) }
            AppField(
                value = password,
                onValueChange = { password = it },
                label = "密码",
                placeholder = if (isRegister) "至少 8 位" else null,
                modifier = Modifier.fillMaxWidth(),
                visualTransformation = if (passwordVisible) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
                trailing = {
                    IconButton(onClick = { passwordVisible = !passwordVisible }) {
                        Icon(
                            if (passwordVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = if (passwordVisible) "隐藏密码" else "显示密码",
                            tint = AppText.secondary(),
                        )
                    }
                },
            )

            Spacer(Modifier.height(Tok.Space.xl))
            AppButton(
                text = if (isRegister) "注册并继续" else "登录",
                onClick = {
                    if (isRegister) {
                        vm.doRegister(username.trim(), password)
                    } else {
                        vm.doLogin(username.trim(), password)
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !state.busy &&
                    username.isNotBlank() &&
                    password.isNotBlank(),
                loading = state.busy,
            )

            Spacer(Modifier.height(Tok.Space.sm))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                AppButton(
                    text = if (isRegister) "已有账号？去登录" else "还没有账号？去注册",
                    kind = AppButtonKind.Text,
                    onClick = {
                        vm.switchAuthMode(
                            if (isRegister) AuthScreenMode.LOGIN else AuthScreenMode.REGISTER,
                        )
                    },
                )
            }

            Spacer(Modifier.height(Tok.Space.lg))
            Text(
                "不想注册也可以直接用：课表功能完全离线可用，不需要账号。",
                style = Tok.TypeScale.caption,
                color = AppText.tertiary(),
            )
            Spacer(Modifier.height(Tok.Space.xxl))
        }
    }
}
