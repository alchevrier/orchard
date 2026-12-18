package com.orchard.backend

import com.orchard.backend.resource.MachineCapacityMonitor
import com.orchard.backend.resource.MachineCapacitySnapshot
import com.orchard.backend.resource.MachineResourceController
import com.orchard.backend.resource.MachineUsagePolicy
import com.orchard.backend.resource.ModelWorkPriority
import com.orchard.backend.resource.ModelResourceDemand
import com.orchard.backend.resource.ResourceAdmissionDecision
import com.orchard.backend.resource.TransientMachineUsagePolicyStore
import com.orchard.backend.resource.SystemMachineCapacityMonitor
import com.orchard.backend.resource.parseMacAvailableMemoryBytes
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class MachineResourceControllerTest {
    @Test
    fun macCapacityUsesReclaimableVmPagesInsteadOfJvmFreePages() {
        val directory = createTempDirectory("orchard-mac-capacity-test")
        try {
            val snapshot = SystemMachineCapacityMonitor(
                directory.resolve("missing-meminfo"),
                directory.resolve("missing-cgroup"),
                directory.resolve("missing-cgroup-root"),
                directory.resolve("missing-v1-root"),
                osName = "Mac OS X",
                macAvailableMemoryProbe = { 24_000_000_000 },
            ).snapshot()

            assertEquals(24_000_000_000, snapshot.availableMemoryBytes)
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun parsesMacFreeInactiveAndSpeculativePagesAsAvailable() {
        val vmStat = """
            Mach Virtual Memory Statistics: (page size of 16384 bytes)
            Pages free:                               100.
            Pages active:                             900.
            Pages inactive:                           200.
            Pages speculative:                         50.
            Pages wired down:                         300.
        """.trimIndent()

        assertEquals(350L * 16_384, parseMacAvailableMemoryBytes(vmStat))
    }

    @Test
    fun observesMostRestrictiveProcessCgroupV2Ancestor() {
        val directory = createTempDirectory("orchard-cgroup-test")
        try {
            val root = directory.resolve("cgroup")
            val parent = root.resolve("user.slice")
            val process = parent.resolve("orchard.service")
            Files.createDirectories(process)
            Files.writeString(directory.resolve("meminfo"), "MemTotal: 1000 kB\nMemAvailable: 900 kB\n")
            Files.writeString(directory.resolve("self-cgroup"), "0::/user.slice/orchard.service\n")
            Files.writeString(root.resolve("cgroup.controllers"), "memory cpu\n")
            Files.writeString(root.resolve("memory.max"), "max\n")
            Files.writeString(parent.resolve("memory.max"), "600000\n")
            Files.writeString(parent.resolve("memory.current"), "200000\n")
            Files.writeString(process.resolve("memory.max"), "800000\n")
            Files.writeString(process.resolve("memory.current"), "300000\n")

            val snapshot = SystemMachineCapacityMonitor(
                directory.resolve("meminfo"),
                directory.resolve("self-cgroup"),
                root,
                directory.resolve("v1-memory"),
            ).snapshot()

            assertEquals(600_000, snapshot.totalMemoryBytes)
            assertEquals(400_000, snapshot.availableMemoryBytes)
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun enforcesUserShareAndReleasesReservations() {
        val controller = controller(MachineUsagePolicy(20, 0, 4), total = 1_000, available = 900)

        val first = controller.tryAcquire(ModelResourceDemand(150, 1))
        val overShare = controller.tryAcquire(ModelResourceDemand(60, 1))
        first.lease?.close()
        val afterRelease = controller.tryAcquire(ModelResourceDemand(60, 1))

        assertEquals(ResourceAdmissionDecision.ADMITTED, first.evidence.decision)
        assertEquals(ResourceAdmissionDecision.POLICY_CAPACITY_EXCEEDED, overShare.evidence.decision)
        assertEquals(ResourceAdmissionDecision.ADMITTED, afterRelease.evidence.decision)
        afterRelease.lease?.close()
    }

    @Test
    fun liveAvailableCapacityOverridesTheoreticalUserShare() {
        val controller = controller(MachineUsagePolicy(100, 100, 4), total = 1_000, available = 250)

        val result = controller.tryAcquire(ModelResourceDemand(151, 1))

        assertEquals(ResourceAdmissionDecision.LIVE_CAPACITY_EXCEEDED, result.evidence.decision)
        assertEquals(250, result.evidence.capacity.availableMemoryBytes)
    }

    @Test
    fun cumulativeReservationsCannotExceedLiveAvailableMemory() {
        val controller = controller(MachineUsagePolicy(100, 0, 4), total = 2_000, available = 1_000)

        val first = controller.tryAcquire(ModelResourceDemand(600, 1))
        val second = controller.tryAcquire(ModelResourceDemand(600, 1))

        assertEquals(ResourceAdmissionDecision.ADMITTED, first.evidence.decision)
        assertEquals(ResourceAdmissionDecision.LIVE_CAPACITY_EXCEEDED, second.evidence.decision)
        first.lease?.close()
    }

    @Test
    fun waitingInteractiveAcquisitionPrecedesLaterBackgroundRetry() = runTest {
        val controller = controller(MachineUsagePolicy(100, 0, 1), total = 2_000, available = 2_000)
        val activeBackground = controller.tryAcquire(ModelResourceDemand(100, 1))
        val acquisitionOrder = mutableListOf<String>()

        val interactive = async(start = CoroutineStart.UNDISPATCHED) {
            controller.acquire(ModelResourceDemand(100, 1), ModelWorkPriority.INTERACTIVE).also {
                acquisitionOrder += "interactive"
            }
        }
        val backgroundRetry = async(start = CoroutineStart.UNDISPATCHED) {
            controller.acquire(ModelResourceDemand(100, 1), ModelWorkPriority.MAINTENANCE).also {
                acquisitionOrder += "background"
            }
        }

        assertFalse(interactive.isCompleted)
        assertFalse(backgroundRetry.isCompleted)
        activeBackground.lease?.close()

        val interactiveAdmission = interactive.await()
        assertEquals(ResourceAdmissionDecision.ADMITTED, interactiveAdmission.evidence.decision)
        assertEquals(listOf("interactive"), acquisitionOrder)
        assertFalse(backgroundRetry.isCompleted)

        interactiveAdmission.lease?.close()
        val backgroundAdmission = backgroundRetry.await()
        assertEquals(ResourceAdmissionDecision.ADMITTED, backgroundAdmission.evidence.decision)
        assertEquals(listOf("interactive", "background"), acquisitionOrder)
        backgroundAdmission.lease?.close()
    }

    @Test
    fun cancelledWaiterIsRemovedBeforeLeaseHandoff() = runTest {
        val controller = controller(MachineUsagePolicy(100, 0, 1), total = 2_000, available = 2_000)
        val activeBackground = controller.tryAcquire(ModelResourceDemand(100, 1))
        val cancelledInteractive = async(start = CoroutineStart.UNDISPATCHED) {
            controller.acquire(ModelResourceDemand(100, 1), ModelWorkPriority.INTERACTIVE)
        }
        val waitingMaintenance = async(start = CoroutineStart.UNDISPATCHED) {
            controller.acquire(ModelResourceDemand(100, 1), ModelWorkPriority.MAINTENANCE)
        }

        assertEquals(1, controller.configuration().queuedInteractiveRequests)
        assertEquals(1, controller.configuration().queuedMaintenanceRequests)
        cancelledInteractive.cancelAndJoin()
        assertEquals(0, controller.configuration().queuedInteractiveRequests)

        activeBackground.lease?.close()
        val maintenanceAdmission = waitingMaintenance.await()
        assertEquals(ResourceAdmissionDecision.ADMITTED, maintenanceAdmission.evidence.decision)
        maintenanceAdmission.lease?.close()
    }

    @Test
    fun priorityAgingEventuallyAdmitsMaintenanceWork() = runTest {
        val controller = controller(MachineUsagePolicy(100, 0, 1), total = 2_000, available = 2_000)
        val activeLease = controller.tryAcquire(ModelResourceDemand(100, 1))
        val maintenance = async(start = CoroutineStart.UNDISPATCHED) {
            controller.acquire(ModelResourceDemand(100, 1), ModelWorkPriority.MAINTENANCE)
        }
        val interactive = List(9) {
            async(start = CoroutineStart.UNDISPATCHED) {
                controller.acquire(ModelResourceDemand(100, 1), ModelWorkPriority.INTERACTIVE)
            }
        }

        activeLease.lease?.close()
        interactive.take(8).forEach { request -> request.await().lease?.close() }

        assertEquals(0, controller.configuration().queuedMaintenanceRequests)
        assertEquals(1, controller.configuration().queuedInteractiveRequests)
        maintenance.await().lease?.close()
        interactive.last().await().lease?.close()
    }

    @Test
    fun unavailableCpuTelemetryFailsClosed() {
        val controller = MachineResourceController(
            TransientMachineUsagePolicyStore(MachineUsagePolicy(100, 0, 4)),
            object : MachineCapacityMonitor {
                override fun snapshot() = MachineCapacitySnapshot(2_000, 2_000, 8, null)
            },
        )

        val result = controller.tryAcquire(ModelResourceDemand(100, 1))

        assertEquals(ResourceAdmissionDecision.TELEMETRY_UNAVAILABLE, result.evidence.decision)
    }

    private fun controller(
        policy: MachineUsagePolicy,
        total: Long,
        available: Long,
    ) = MachineResourceController(
        TransientMachineUsagePolicyStore(policy),
        object : MachineCapacityMonitor {
            override fun snapshot() = MachineCapacitySnapshot(total, available, 8, 0.0)
        },
    )
}
