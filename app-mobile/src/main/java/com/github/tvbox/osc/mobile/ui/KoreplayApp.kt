@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.github.tvbox.osc.mobile.ui

import android.graphics.drawable.ColorDrawable
import androidx.activity.ComponentActivity
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.tvbox.osc.mobile.MainActivity
import com.github.tvbox.osc.mobile.ui.settings.Disclaimer
import com.github.tvbox.osc.mobile.ui.settings.DisclaimerGate
import com.github.tvbox.osc.mobile.ui.theme.KoreplayTheme
import com.github.tvbox.osc.mobile.ui.theme.SystemBarIconApplier
import com.github.tvbox.osc.mobile.ui.theme.ThemeState
import com.github.tvbox.osc.mobile.ui.theme.isDark
import com.github.tvbox.osc.mobile.ui.tv.TvFocusIndication
import com.github.tvbox.osc.mobile.ui.tv.TvMode

/** 主题外壳：沉浸页声明栈顶优先，无声明跟随深浅模式 */
@Composable
fun KoreplayApp(onDecline: () -> Unit = {}) {
    val config by ThemeState.config.collectAsStateWithLifecycle()
    val dark = config.isDark()
    val context = LocalContext.current
    val activity = context as? MainActivity
    DisposableEffect(activity) {
        activity?.registerHomeUpdateUi()
        onDispose {}
    }
    val pluginManagerVisibleState = if (activity != null) {
        activity.pluginManagerVisible.collectAsStateWithLifecycle()
    } else {
        null
    }
    val pluginManagerVisible = pluginManagerVisibleState?.value == true
    val window = (context as? ComponentActivity)?.window
    LaunchedEffect(config.mode, config.darkStyle, dark) {
        ThemeState.syncAppNightMode(context, config.mode)
        window?.setBackgroundDrawable(ColorDrawable(ThemeState.launchBackgroundArgb(dark, config.darkStyle)))
    }
    val systemBarController = remember(window) {
        window?.let { WindowCompat.getInsetsController(it, it.decorView) }
    }
    SystemBarIconApplier(defaultLightIcons = dark) { lightStatusIcons, lightNavigationIcons ->
        systemBarController?.let { controller ->
            val darkStatusIcons = !lightStatusIcons
            val darkNavigationIcons = !lightNavigationIcons
            if (controller.isAppearanceLightStatusBars != darkStatusIcons) {
                controller.isAppearanceLightStatusBars = darkStatusIcons
            }
            if (controller.isAppearanceLightNavigationBars != darkNavigationIcons) {
                controller.isAppearanceLightNavigationBars = darkNavigationIcons
            }
        }
    }

    KoreplayTheme(config) {
        var accepted by remember { mutableStateOf(Disclaimer.isAccepted()) }
        if (accepted) {
            if (TvMode.enabled) {
                // TV: global D-pad focus highlight, larger type for 10-foot
                // viewing, and an initial focus target so the remote works
                // from the first press instead of starting nowhere.
                val density = LocalDensity.current
                val rootFocus = remember { FocusRequester() }
                LaunchedEffect(Unit) {
                    runCatching { rootFocus.requestFocus() }
                }
                CompositionLocalProvider(
                    LocalIndication provides TvFocusIndication,
                    LocalDensity provides Density(
                        density = density.density,
                        fontScale = density.fontScale * 1.25f,
                    ),
                ) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .focusRequester(rootFocus)
                            .focusGroup(),
                    ) {
                        MobileRoot()
                    }
                }
            } else {
                MobileRoot()
            }
            if (activity != null && pluginManagerVisible) {
                activity.PluginToolsContent()
            }
        } else {
            DisclaimerGate(
                onAccept = {
                    Disclaimer.accept()
                    accepted = true
                },
                onDecline = onDecline,
            )
        }
    }
}
