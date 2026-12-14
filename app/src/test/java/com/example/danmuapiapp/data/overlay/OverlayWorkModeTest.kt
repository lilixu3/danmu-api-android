package com.example.danmuapiapp.data.overlay

import android.content.SharedPreferences
import com.example.danmuapiapp.data.overlay.OverlayWorkMode.Lsposed
import com.example.danmuapiapp.data.overlay.OverlayWorkMode.Normal
import com.example.danmuapiapp.data.overlay.OverlayWorkMode.Root
import com.example.danmuapiapp.data.service.VideoShellInjectionRemoteConfig
import com.example.danmuapiapp.domain.model.RunMode
import com.example.danmuapiapp.xposed.OverlayRuntimePreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

class OverlayWorkModeTest {
    private val normal = OverlayEnvironment(RunMode.Normal, false)
    private val root = OverlayEnvironment(RunMode.Root, false)

    @Test fun firstVisitAndLegacySettingsFollowTheCurrentRuntime() {
        assertEquals(Normal, normal.resolve(null, null))
        assertEquals(Root, root.resolve(null, null))
        assertEquals(Normal, normal.resolve(Root, null))
        assertEquals(Root, root.resolve(Normal, null))
        assertTrue(Normal.usesSystemWindow)
        assertTrue(Root.usesSystemWindow)
        assertFalse(Lsposed.usesSystemWindow)
    }

    @Test fun activationTakesPriorityAndDeactivationRestoresTheRuntimeDefault() {
        for (runtime in listOf(normal, root)) {
            val active = runtime.copy(lsposedActive = true)
            assertEquals(Lsposed, active.resolve(null, null))
            assertEquals(Lsposed, active.resolve(Normal, runtime.defaultMode))
            assertEquals(runtime.defaultMode, runtime.resolve(Lsposed, Lsposed))
        }
        assertEquals(Normal, normal.resolve(Root, Root))
        assertEquals(Root, root.resolve(Normal, Normal))
    }

    @Test fun refreshKeepsAnExplicitChoiceOnlyWhileEligible() {
        assertEquals(Normal, root.resolve(Normal, Root))
        assertEquals(Normal, root.copy(lsposedActive = true).resolve(Normal, Lsposed))
        assertEquals(Root, root.copy(lsposedActive = true).resolve(Root, Lsposed))
        assertEquals(Lsposed, normal.copy(lsposedActive = true).resolve(Root, Lsposed))
        assertEquals(Normal, normal.resolve(Lsposed, Normal))
    }

    @Test fun manualPermissionsAloneNeverCountAsRootAuthorization() {
        val granted = OverlayPermissions(true, true, true)
        val denied = RootOverlayAuthorization.Result(granted, "denied")
        assertFalse(denied.ready)
        assertTrue(denied.copy(rootGranted = true).ready)
        assertFalse(denied.copy(rootGranted = true, permissions = granted.copy(window = false)).ready)
    }

    @Test fun shellAndSystemPackagesDoNotSatisfyThePlayerScopeRequirement() {
        val scope = OverlayConfig.nativeHosts + setOf("android", "com.android.systemui", "app.module")
        assertTrue(VideoShellInjectionRemoteConfig.scopedPlayers(scope, "app.module").isEmpty())
        assertEquals(setOf(FILMLY), VideoShellInjectionRemoteConfig.scopedPlayers(scope + FILMLY, "app.module"))
    }

    @Test fun injectedPlayerUsesThePublishedPortAndPreservesAnExplicitEmptyToken() {
        val values = mapOf("core_port" to 18222, "core_token" to "")
        val type = SharedPreferences::class.java
        val remote = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args ->
            val key = args!![0] as String
            when (method.name) {
                "contains" -> key in values
                "getInt", "getString" -> values[key] ?: args[1]
                else -> error(method.name)
            }
        } as SharedPreferences
        val runtime = OverlayRuntimePreferences(remote)
        assertEquals(18222, runtime.getInt("port", 9321))
        assertTrue(runtime.contains("token"))
        assertEquals("", runtime.getString("token", null))
    }
}
