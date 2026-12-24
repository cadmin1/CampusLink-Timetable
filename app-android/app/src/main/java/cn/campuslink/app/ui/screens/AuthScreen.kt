package cn.campuslink.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.campuslink.app.ui.AppViewModel
import cn.campuslink.app.ui.AuthScreenMode
import cn.campuslink.app.ui.UiState
import cn.campuslink.app.ui.theme.AppButton
import cn.campuslink.app.ui.theme.AppButtonKind
import cn.campuslink.app.ui.theme.AppCallout
import cn.campuslink.app.ui.theme.AppColor
import cn.campuslink.app.ui.theme.AppField
import cn.campuslink.app.ui.theme.AppSegmentedControl
import cn.campuslink.app.ui.theme.AppText
import cn.campuslink.app.ui.theme.AppTopBar
import cn.campuslink.app.ui.theme.CalloutKind
import cn.campuslink.app.ui.theme.PsyIconBadge
import cn.campuslink.app.ui.theme.Tok
import cn.campuslink.app.ui.theme.pressableClick

/**
 * 登录 / 注册（v3 彻底重构）。
 *
 * 设计要点：
 * - 色彩心理学：顶部柔和的雾蓝靛蓝品牌区建立「安全、可信赖」的第一印象；
 * - 伸缩布局：限最大内容宽度（560dp）居中，窄屏自适应、宽屏/平板不会拉成细长条；
 * - 字体排版：标题用字重与字号差建立层级，所有文字对比度 ≥ WCAG AA；
 * - 输入框一致性：账号与密码都使用统一的 56dp 等高容器、24dp 前导图标槽位、
 *   40dp 尾部动作槽位，彻底消除「密码框因为右侧 IconButton 比账号框高/大」的问题。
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
    var passwordVisible by remember { mutableStateOf(false) }

    val isRegister = mode == AuthScreenMode.REGISTER

    Column(
        Modifier
            .fillMaxSize()
            .background(AppColor.page())
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        AppTopBar(title = "", onBack = onClose)

        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .widthIn(max = 560.dp)
                    .padding(horizontal = Tok.Space.xl)
                    .padding(bottom = Tok.Space.xxl),
            ) {
                // ---------- 品牌身份区 ----------
                Spacer(Modifier.height(Tok.Space.md))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(56.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(AppColor.accent()),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Rounded.CloudDone,
                            contentDescription = null,
                            tint = AppColor.onAccent(),
                            modifier = Modifier.size(30.dp),
                        )
                    }
                    Spacer(Modifier.width(Tok.Space.lg))
                    Column {
                        Text(
                            if (isRegister) "创建校园账号" else "欢迎回来",
                            style = Tok.TypeScale.display.copy(fontSize = 24.sp, lineHeight = 30.sp),
                            color = AppText.primary(),
                            maxLines = 1,
                        )
                        Spacer(Modifier.height(Tok.Space.xxs))
                        Text(
                            "同步课表、待办与题库，换台设备接着用",
                            style = Tok.TypeScale.callout,
                            color = AppText.secondary(),
                        )
                    }
                }

                Spacer(Modifier.height(Tok.Space.xl))

                // ---------- 登录 / 注册分段切换 ----------
                AppSegmentedControl(
                    options = listOf("登录", "注册新账号"),
                    selectedIndex = if (isRegister) 1 else 0,
                    onSelect = { idx ->
                        vm.switchAuthMode(if (idx == 1) AuthScreenMode.REGISTER else AuthScreenMode.LOGIN)
                    },
                )

                Spacer(Modifier.height(Tok.Space.lg))

                // ---------- 表单卡片 ----------
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(Tok.Radii.lgShape)
                        .background(AppColor.surface())
                        .padding(Tok.Space.lg),
                ) {
                    Column {
                        AppField(
                            value = username,
                            onValueChange = { username = it },
                            label = "账号",
                            placeholder = if (isRegister) "4~64 位用户名" else "输入用户名",
                            leading = {
                                Icon(
                                    Icons.Rounded.Person,
                                    contentDescription = null,
                                    tint = AppText.tertiary(),
                                    modifier = Modifier.size(20.dp),
                                )
                            },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Text,
                                imeAction = ImeAction.Next,
                            ),
                        )
                        Spacer(Modifier.height(Tok.Space.md))
                        AppField(
                            value = password,
                            onValueChange = { password = it },
                            label = "密码",
                            placeholder = if (isRegister) "至少 8 位密码" else "输入密码",
                            leading = {
                                Icon(
                                    Icons.Rounded.Lock,
                                    contentDescription = null,
                                    tint = AppText.tertiary(),
                                    modifier = Modifier.size(20.dp),
                                )
                            },
                            visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Password,
                                imeAction = ImeAction.Done,
                            ),
                            trailing = {
                                // 限制在 40dp 槽位内，图标 20dp，不再用默认 48dp IconButton 撑大输入框
                                Box(
                                    Modifier
                                        .size(40.dp)
                                        .pressableClick(onClick = { passwordVisible = !passwordVisible }),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        if (passwordVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                        contentDescription = if (passwordVisible) "隐藏密码" else "显示密码",
                                        tint = AppText.secondary(),
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            },
                        )
                    }
                }

                if (state.busy) {
                    Spacer(Modifier.height(Tok.Space.md))
                    AppCallout(text = "正在连接云端，请稍候…", kind = CalloutKind.Info)
                }

                Spacer(Modifier.height(Tok.Space.xl))

                AppButton(
                    text = if (isRegister) "注册并登录" else "登录",
                    onClick = {
                        if (isRegister) vm.doRegister(username.trim(), password)
                        else vm.doLogin(username.trim(), password)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !state.busy && username.isNotBlank() && password.isNotBlank(),
                    loading = state.busy,
                )

                Spacer(Modifier.height(Tok.Space.lg))

                // ---------- 安全感说明（色彩心理学：降低注册焦虑） ----------
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(Tok.Radii.mdShape)
                        .background(AppColor.accentSubtle().copy(alpha = 0.55f))
                        .padding(Tok.Space.md),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Rounded.Shield,
                        contentDescription = null,
                        tint = AppColor.accent(),
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(Tok.Space.sm))
                    Text(
                        "账号仅用于云端备份，不需要绑定手机号，随时可退出。",
                        style = Tok.TypeScale.caption,
                        color = AppText.secondary(),
                        modifier = Modifier.weight(1f),
                    )
                }

                Spacer(Modifier.height(Tok.Space.lg))
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        "暂不登录，继续使用离线功能",
                        style = Tok.TypeScale.callout.copy(fontWeight = FontWeight.Medium),
                        color = AppColor.accent(),
                        modifier = Modifier
                            .pressableClick(onClick = onClose)
                            .padding(horizontal = Tok.Space.md, vertical = Tok.Space.sm),
                    )
                }
            }
        }
    }
}
