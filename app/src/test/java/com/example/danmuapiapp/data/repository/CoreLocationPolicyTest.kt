package com.example.danmuapiapp.data.repository

import com.example.danmuapiapp.domain.model.RunMode
import org.junit.Assert.assertEquals
import org.junit.Test

class CoreLocationPolicyTest {
    @Test fun `Shizuku never selects root storage or root autostart`() {
        assertEquals(CorePresenceSource.NormalDir, corePresenceSourceFor(RunMode.Shizuku))
        assertEquals(false, shouldSyncRootAutoStartModeFlag(RunMode.Shizuku, true))
        assertEquals(true, shouldCloseRootShellSessionForMode(RunMode.Shizuku))
    }

    @Test
    fun `Normal mode core status should use normal directory`() {
        assertEquals(
            CorePresenceSource.NormalDir,
            corePresenceSourceFor(RunMode.Normal)
        )
    }

    @Test
    fun `Root mode core status should use root directory`() {
        assertEquals(
            CorePresenceSource.RootDir,
            corePresenceSourceFor(RunMode.Root)
        )
    }
}
