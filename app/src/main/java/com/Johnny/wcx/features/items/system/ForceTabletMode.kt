package com.Johnny.wcx.features.items.system

import android.content.Context
import android.view.View
import android.view.ViewGroup
import androidx.compose.material3.Text
import androidx.core.view.isVisible
import com.Johnny.wcx.dexkit.abc.IResolveDex
import com.Johnny.wcx.dexkit.dsl.dexMethod
import com.Johnny.wcx.features.core.Feature
import com.Johnny.wcx.features.core.SwitchFeature
import com.Johnny.wcx.ui.content.AlertDialogContent
import com.Johnny.wcx.ui.content.Button
import com.Johnny.wcx.ui.content.TextButton
import com.Johnny.wcx.ui.utils.showComposeDialog
import com.Johnny.wcx.utils.WeLogger
import com.Johnny.wcx.utils.reflection.ClassLoaders
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.query.enums.MatchType
import java.lang.reflect.Modifier

@Feature(name = "强制平板模式", categories = ["系统与隐私"], description = "让微信将当前设备识别为平板")
object ForceTabletMode : SwitchFeature(), IResolveDex {

    private const val TABLET_HELPER = "inTabletEnv, isFoldableDevice, return false"
    private val methodIsTablet by dexMethod()
    private val methodOtherDeviceLoginButtonIsVisible by dexMethod()

    override fun resolveDex(dexKit: DexKitBridge) {
        val wrappers = dexKit.findMethod {
            matcher {
                modifiers = Modifier.STATIC
                paramCount = 0
                returnType("boolean")
                invokeMethods {
                    add {
                        usingEqStrings(TABLET_HELPER)
                        returnType("boolean")
                    }
                    matchType = MatchType.Contains
                }
            }
        }
        // 多处调用同一工具方法时，优先定位工具类自己的无参包装方法。
        val tablet = wrappers.singleOrNull() ?: wrappers.filter { wrapper ->
            wrapper.invokes.any { it.className == wrapper.className && TABLET_HELPER in it.usingStrings }
        }.singleOrNull() ?: error("平板环境判定未唯一匹配，静态无参候选 ${wrappers.size} 个")

        val bindings = dexKit.findMethod {
            matcher {
                usingEqStrings("loginAsOtherDeviceBtn")
                returnType("void")
            }
        }.filter { method ->
            method.paramCount > 0 && runCatching {
                val first = method.getMethodInstance(ClassLoaders.HOST).parameterTypes.first()
                View::class.java.isAssignableFrom(first)
            }.getOrDefault(false)
        }
        val binding = bindings.singleOrNull() ?: bindings.filter {
            it.paramCount == 2 && it.paramTypeNames[0] == "android.view.View" &&
                it.paramTypeNames[1].startsWith("androidx.lifecycle.")
        }.singleOrNull() ?: error("平板模式界面绑定未唯一匹配，视图候选 ${bindings.size} 个")

        methodIsTablet.setDescriptor(tablet)
        methodOtherDeviceLoginButtonIsVisible.setDescriptor(binding)
    }

    override fun onEnable() {
        val tablet = methodIsTablet.method
        val loginEntry = methodOtherDeviceLoginButtonIsVisible.method
        check(tablet.returnType == Boolean::class.javaPrimitiveType &&
            tablet.parameterCount == 0 && Modifier.isStatic(tablet.modifiers)) {
            "Tablet environment target has an incompatible signature"
        }
        check(loginEntry.returnType == Void.TYPE && loginEntry.parameterCount > 0 &&
            View::class.java.isAssignableFrom(loginEntry.parameterTypes[0])) {
            "Other-device login entry has an incompatible signature"
        }

        tablet.hookBefore {
            if (configuredEnabled) result = true
        }
        loginEntry.hookAfter {
            if (!configuredEnabled) return@hookAfter
            val view = args.firstOrNull() as? View ?: return@hookAfter
            // 新版传入整页根布局，旧版直接传按钮。只调整原生入口，不显示整个容器。
            val button = if (view is ViewGroup) {
                val id = view.resources.getIdentifier("loginAsOtherDeviceBtn", "id", view.context.packageName)
                if (id == 0) return@hookAfter
                view.findViewById<View>(id) ?: return@hookAfter
            } else view
            button.isVisible = true
        }
        WeLogger.i("ForceTabletMode", "hooks installed: tablet=${tablet.declaringClass.name}#${tablet.name}, " +
            "loginEntry=${loginEntry.declaringClass.name}#${loginEntry.name}")
    }

    override fun onBeforeToggle(newState: Boolean, context: Context): Boolean {
        if (newState) {
            showComposeDialog(context) {
                AlertDialogContent(
                    title = { Text(text = "警告") },
                    text = { Text(text = "此功能可能导致账号异常, 确定要启用吗?") },
                    confirmButton = {
                        Button(onClick = {
                            applyToggle(true)
                            onDismiss()
                        }) {
                            Text("确定")
                        }
                    },
                    dismissButton = {
                        TextButton(onDismiss) {
                            Text("取消")
                        }
                    }
                )
            }
            return false
        }

        return true
    }
}
